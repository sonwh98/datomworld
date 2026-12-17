import {knot, lighting, checkerPixel} from './geometry.mjs';
const element = id => document.getElementById(id);
const identity = [1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1];
const attributes = ['float32x3','float32x2','float32x3','float32x4'].map((format, shaderLocation) =>
  ({format, shaderLocation, offset: [0,12,20,32][shaderLocation]}));
const buffers = [{arrayStride: 48, attributes}];
const multiply = (a,b) => b.map((_,i) => {
  const row = i % 4, column = i - row;
  return [0,1,2,3].reduce((sum,k) => sum + a[4*k+row]*b[column+k],0);
});
function quad(x,y,w,h,color=[1,1,1,1]) {
  // Top-first atlas rows, Cartesian positions. The top edge is y+h.
  return new Float32Array([[0,0],[0,1],[1,1],[0,0],[1,1],[1,0]].flatMap(([u,v]) =>
    [x+w*u,y+h-h*v,0,u,v,0,0,1,...color]));
}

// Edge-colored distance field for the block letters P1. For each stroke
// the median of (dx, dy, min(dx,dy)) is the signed box distance inside.
function atlas(x,y) {
  const strokes = [[12,10,13,60],[12,10,42,12],[42,10,12,35],[12,33,42,12],
                   [77,10,13,60],[65,17,13,10],[65,59,37,11]];
  let best = -Infinity, channels;
  for (const [left,top,w,h] of strokes) {
    const dx = Math.min(x-left,left+w-x), dy = Math.min(y-top,top+h-y);
    const distance = Math.min(dx,dy);
    if (distance > best) {
      best = distance;
      channels = [dx,dy,distance];
    }
  }
  return [...channels.map(v => 255*(0.5+v/16)),255];
}

async function start() {
  const payload = await (await fetch('/modules')).json();
  const adapter = await navigator.gpu?.requestAdapter();
  if (!adapter) throw new Error('Open this loopback URL in Chrome with WebGPU enabled.');
  const device = await adapter.requestDevice();
  element('adapter').textContent = [adapter.info.vendor,adapter.info.architecture].join(' · ');
  const modules = new Map(), live = new Map(payload.live), frozen = new Map(payload.frozen);
  const errors = [];
  for (const [id,code] of payload.shaders) {
    const module = device.createShaderModule({label:id,code});
    const info = await module.getCompilationInfo();
    const digest = await crypto.subtle.digest('SHA-256',new TextEncoder().encode(code));
    const hash = Array.from(new Uint8Array(digest),x=>x.toString(16).padStart(2,'0')).join('');
    const failures = info.messages.filter(m=>m.type==='error').map(m=>m.message);
    if (hash !== frozen.get(id) || hash !== live.get(id)) failures.push('SHA-256 drift');
    const row = document.querySelector('tbody').insertRow();
    row.insertCell().textContent = id;
    const status = row.insertCell();
    status.textContent = failures.length ? 'FAIL' : 'PASS';
    status.className = failures.length ? 'fail' : 'pass';
    row.insertCell().textContent = hash;
    if (failures.length) errors.push(id+' '+failures.join('\n'));
    else modules.set(id,module);
  }
  element('status').textContent = modules.size + '/12 modules verified';
  if (errors.length || modules.size!==12) throw new Error(errors.join('\n') || 'Incomplete corpus');
  device.pushErrorScope('validation');
  const queue = device.queue;
  function buffer(values,usage=GPUBufferUsage.UNIFORM) {
    const data = values instanceof Float32Array ? values : new Float32Array(values);
    const result = device.createBuffer({size:data.byteLength, usage:usage|GPUBufferUsage.COPY_DST});
    queue.writeBuffer(result,0,data);
    return result;
  }
  const uniform = values => ({buffer:buffer(values)});
  const storage = values => ({buffer:buffer(values,GPUBufferUsage.STORAGE)});
  const geometry = values => buffer(values,GPUBufferUsage.VERTEX);
  const surface = id => {
    const context = element(id).getContext('webgpu');
    context.configure({device,format:'rgba8unorm',viewFormats:['rgba8unorm-srgb'],
      usage:GPUTextureUsage.RENDER_ATTACHMENT|GPUTextureUsage.COPY_SRC|GPUTextureUsage.COPY_DST});
    return context;
  };
  const main = surface('scene'), ao = surface('ao'), bloom = surface('bloom'), shadow = surface('shadow');
  const size = [960,600];
  function target(format,extent=size) {
    return device.createTexture({size:extent,format,usage:GPUTextureUsage.RENDER_ATTACHMENT |
      GPUTextureUsage.TEXTURE_BINDING | GPUTextureUsage.COPY_SRC});
  }
  function image(width,height,pixel) {
    const data = new Uint8ClampedArray(width*height*4);
    for(let y=0;y<height;y++) for(let x=0;x<width;x++) data.set(pixel(x+0.5,y+0.5),4*(y*width+x));
    const texture = device.createTexture({size:[width,height],format:'rgba8unorm',viewFormats:['rgba8unorm-srgb'],
      usage:GPUTextureUsage.TEXTURE_BINDING|GPUTextureUsage.COPY_DST});
    queue.writeTexture({texture},data,{bytesPerRow:width*4},[width,height]);
    return texture;
  }
  const checker = image(1024,128,checkerPixel);
  const glyph = image(114,80,atlas);
  const sampler = device.createSampler({magFilter:'linear',minFilter:'linear'});
  const formats = ['rgba8unorm','rgba8unorm-srgb','rgba16float'];
  const colors = formats.map(format=>target(format));
  const depth = target('depth32float');
  const stencil = device.createTexture({format:'depth24plus-stencil8',size,usage:GPUTextureUsage.RENDER_ATTACHMENT});
  const highlights = target('rgba16float',[320,200]), horizontal = target('rgba16float',[320,200]);
  const blur = target('rgba16float',[320,200]);
  const meshes = knot(), tube = geometry(meshes);
  const matrices = uniform(new Float32Array(48));
  const lights = storage(lighting);
  const pipelines = new Map();
  function pipeline(name,entryPoint,format,options={}) {
    const key = JSON.stringify([name,entryPoint,format,options]);
    if (!pipelines.has(key)) {
      const module = modules.get(name);
      pipelines.set(key,device.createRenderPipeline({label:key,layout:'auto',
        vertex:{module,entryPoint:'vs_main',buffers:name.startsWith('post')?[]:buffers},
        fragment:{module,entryPoint,targets:[{format,...options.color}]},
        depthStencil:options.depthStencil}));
    }
    return pipelines.get(key);
  }
  function draw(pass,pipe,groups,vertices,count=6) {
    pass.setPipeline(pipe);
    groups.forEach((resources,index)=>{
      const entries = [];
      resources.forEach((resource,binding)=>{if(resource) entries.push({binding,resource});});
      pass.setBindGroup(index,device.createBindGroup({layout:pipe.getBindGroupLayout(index),entries}));
    });
    if (vertices) pass.setVertexBuffer(0,vertices);
    pass.draw(vertices?count:3);
  }
  const panel = geometry(quad(28,28,166,104));
  const lettering = geometry(quad(54,40,114,80));
  const mask = geometry(quad(28,28,157,104));
  const screen = [2/960,0,0,0, 0,2/600,0,0, 0,0,1,0, -1,-1,0,1];
  const params = new Float32Array(48);
  params.set(screen);
  params.set([28,28,166,104, 22,22,22,22],16);
  const rect = uniform(params);
  params.set([0.02,0.03,0.06,1, 1,16,0,3],28);
  const text = uniform(params);
  const paints = new Float32Array(280);
  paints.set([28,28,194,132]);
  new Uint32Array(paints.buffer).set([0,0,1,2],4);
  paints.set([0.09,0.21,0.87,1,0,0,0,0, 0.02,0.8,0.53,1,1],12);
  const gradient = storage(paints);
  function overlay(encoder,canvas) {
    const format='rgba8unorm-srgb';
    const pass=encoder.beginRenderPass({colorAttachments:[{view:canvas.createView({format}),loadOp:'load',storeOp:'store'}],
      depthStencilAttachment:{view:stencil.createView(),depthReadOnly:true,stencilLoadOp:'clear',stencilStoreOp:'discard',stencilClearValue:0}});
    pass.setStencilReference(1);
    const ui = (entry,write=false) => {
      const face = write ? {compare:'always',passOp:'replace'} : {compare:'equal'};
      const blend = {srcFactor:'one',dstFactor:'one-minus-src-alpha'};
      return pipeline('ui',entry,format,{color:{writeMask:write?0:15,blend:{color:blend,alpha:blend}},
        depthStencil:{format:'depth24plus-stencil8',depthWriteEnabled:false,depthCompare:'always',
          stencilFront:face,stencilBack:face,stencilWriteMask:write?255:0}});
    };
    draw(pass,ui('fs_stencil',true),[[rect]],mask);
    draw(pass,ui('fs_gradient'),[[rect],[],[gradient]],panel);
    draw(pass,ui('fs_msdf'),[[text],[glyph.createView(),sampler]],lettering);
    pass.end();
  }
  const receiver = geometry(quad(-1,-1,2,2,[0.21,0.74,0.65,1]));
  const receiverMatrices = uniform([...identity,...identity,...identity]);
  const shadowData = [false,true].map(reverse=>{
    const data = new Float32Array(84);
    new Uint32Array(data.buffer)[0]=1;
    data.set([1.25,0,0,0, 0,1.25,0,0, 0,0,1,0, 0,0,reverse?0.001:0.999,1, 50,0],4);
    return storage(data);
  });
  const paramsFor = options => uniform([...identity,...identity,...options]);
  const extract = paramsFor([0.38,0,0,0]), exposure = paramsFor([1.25,0.42,0,0]);
  const projections = payload.depth.map(({projection,inverse}) => ({
    projection, ssao: uniform([...inverse,...projection,0.85,0.015,3,0])
  }));
  function render(angle) {
    const mode=element('depth').selectedIndex, output=element('output').selectedIndex;
    const {compare,clear}=payload.depth[mode], {projection,ssao}=projections[mode];
    const c=Math.cos(angle), s=Math.sin(angle), tilt=0.42;
    const ct=Math.cos(tilt), st=Math.sin(tilt);
    const rotation=multiply([1,0,0,0,0,ct,st,0,0,-st,ct,0,0,0,0,1],
                            [c,0,-s,0,0,1,0,0,s,0,c,0,0,0,0,1]);
    const model=rotation.slice();
    model[14]=-10;
    const inverse=rotation.map((_,i)=>rotation[(i%4)*4+Math.floor(i/4)]);
    inverse.splice(12,3,...inverse.slice(8,11).map(v=>10*v));
    queue.writeBuffer(matrices.buffer,0,new Float32Array([...multiply(projection,model),...model,...inverse]));
    const encoder=device.createCommandEncoder();
    const canvas=main.getCurrentTexture(), color=colors[output];
    const begin=(texture,extra={})=>encoder.beginRenderPass({colorAttachments:[{view:texture.createView(),
      clearValue:output===0?[0.08,0.12,0.18,1]:[0.007,0.014,0.027,1],loadOp:'clear',storeOp:'store'}],...extra});
    const pass=begin(color,{depthStencilAttachment:{view:depth.createView(),depthLoadOp:'clear',depthStoreOp:'store',depthClearValue:clear}});
    if (element('mesh').checked) {
      const name=['mesh-manual','mesh-attachment','mesh-linear'][output];
      const pipe=pipeline(name,'fs_main',formats[output],{depthStencil:{format:'depth32float',depthCompare:compare,depthWriteEnabled:true}});
      draw(pass,pipe,[[matrices],[checker.createView({format:output===0?'rgba8unorm':'rgba8unorm-srgb'}),sampler],[lights]],tube,meshes.length/12);
    }
    pass.end();
    function fullscreen(destination,entry,groups,name='post') {
      const pass=begin(destination);
      draw(pass,pipeline(name,entry,destination.format),groups);
      pass.end();
    }
    const surfaces = {main:canvas};
    const previews=element('post').checked;
    if(previews) {
      surfaces.ao=ao.getCurrentTexture();
      surfaces.bloom=bloom.getCurrentTexture();
      fullscreen(surfaces.ao,'fs_ssao',[[ssao],[null,depth.createView()]],mode?'post-reverse':'post');
      fullscreen(highlights,'fs_bloom_extract_r1',[[extract],[color.createView()]]);
      fullscreen(horizontal,'fs_blur5_x_r1',[[],[highlights.createView()]]);
      fullscreen(blur,'fs_blur5_y_r1',[[],[horizontal.createView()]]);
      fullscreen(surfaces.bloom,'fs_taa_init',[[],[blur.createView()]]);
    }
    if(output===2) {
      const inputs=[color.createView()];
      if(previews) inputs.push(null,blur.createView());
      fullscreen(canvas,previews?'fs_tonemap_reinhard_bloom_r1':'fs_tonemap_reinhard_r1',[[exposure],inputs],'post-reverse');
    } else encoder.copyTextureToTexture({texture:color},{texture:canvas},size);
    if(element('cascade').checked) {
      surfaces.cascade=shadow.getCurrentTexture();
      const pass=begin(surfaces.cascade);
      draw(pass,pipeline(mode?'cascades-reverse':'cascades','fs_shadowed','rgba8unorm'),
           [[receiverMatrices],Array(4).fill(depth.createView()),[shadowData[mode]]],receiver);
      pass.end();
    }
    if(element('ui').checked) overlay(encoder,canvas);
    queue.submit([encoder.finish()]);
    return surfaces;
  }

  async function checkPixels(name,texture) {
    const {width,height}=texture;
    const stride=Math.ceil(width*4/256)*256;
    const readback=device.createBuffer({size:stride*height,usage:GPUBufferUsage.MAP_READ|GPUBufferUsage.COPY_DST});
    const encoder=device.createCommandEncoder();
    encoder.copyTextureToBuffer({texture},{buffer:readback,bytesPerRow:stride},[width,height]);
    queue.submit([encoder.finish()]);
    await readback.mapAsync(GPUMapMode.READ);
    try {
      const bytes=new Uint8Array(readback.getMappedRange());
      const at=(x,y)=>y*stride+4*x;
      // Reject uniformly cleared textures, including white AO and turquoise shadows.
      let count=0;
      for(let y=0;y<height;y++) for(let x=0;x<width;x++) {
        if(name==='main' && (x<240 || x>=720 || y<100 || y>=500)) continue;
        const i=at(x,y);
        if(Math.abs(bytes[i]-bytes[0])+Math.abs(bytes[i+1]-bytes[1])+
           Math.abs(bytes[i+2]-bytes[2])>24) count++;
      }
      if(count < (name==='ao'?10:500)) throw new Error('Blank '+name+' viewport');
      if(name==='main') {
        // Sample the white top stroke and empty lower half of P.
        const white=y=>bytes[at(86,y)]>235 && bytes[at(86,y)+1]>235 && bytes[at(86,y)+2]>235;
        if(!white(496) || white(544)) throw new Error('P1 glyph orientation failed');
      }
      return [name,count];
    } finally {
      readback.unmap();
      readback.destroy();
    }
  }
  const counts=[];
  for(const mode of [0,1]) for(const output of [0,1,2]) {
    element('depth').selectedIndex=mode;
    element('output').selectedIndex=output;
    const surfaces=render(0.45);
    // Issue every copy before the browser retires the current canvas textures.
    const pixels=await Promise.all(Object.entries(surfaces).map(([name,texture])=>checkPixels(name,texture)));
    if(pixels.length!==4) throw new Error('Missing preview surface');
    counts.push(Object.fromEntries(pixels));
  }
  const validation=await device.popErrorScope();
  if(validation) throw new Error(validation.message);
  element('depth').selectedIndex=0;
  let paused=false, angle=0.45, previous=performance.now(), last=previous, frames=0;
  element('pause').onclick=()=>{
    paused=!paused;
    element('pause').textContent=paused?'Resume rotation':'Pause rotation';
  };
  const refresh=()=>{
    for(const id of ['ao','bloom','shadow']) element(id).closest('figure').hidden=!element(id==='shadow'?'cascade':'post').checked;
    render(angle);
  };
  document.querySelectorAll('input,select').forEach(control=>control.onchange=refresh);
  function tick(now) {
    if(!paused) {
      angle+=Math.min(80,now-previous)*0.00038;
      render(angle);
      frames++;
    }
    if(now-last>750) {
      element('fps').textContent=paused?'Paused':Math.round(1000*frames/(now-last))+' fps';
      last=now;
      frames=0;
    }
    previous=now;
    requestAnimationFrame(tick);
  }
  device.onuncapturederror=e=>{element('error').textContent=e.error.message;};
  requestAnimationFrame(tick);
  return {compiled:'12/12',hashes:'12/12',nonBlankPixels:counts};
}

window.p1Smoke=start().catch(error=>{
  element('status').textContent='Validation failed';
  element('error').textContent=error.message;
  throw error;
});
