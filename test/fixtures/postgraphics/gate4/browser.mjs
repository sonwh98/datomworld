// Gate 4 real-WebGPU harness (p1 pattern): a headless Chrome page that
// encodes the canonical command shape of one portal frame onto a WebGPU
// device and reads root pixels back. Reads {frames: [...]} as JSON on stdin,
// writes {adapter, validated, samples} as JSON on stdout. Each frame carries
// the programs, resource puts and render steps of its linked plan (see
// dao.postgraphics.gate4-fixture/tier4-wire); the device-layer vocabulary
// (usage flags, binding kinds, blend and depth states) is mapped exactly as
// src/cljs/dao/nao/wgpu/web/encode.cljs maps it. The root attachment is a
// plain sRGB texture pre-filled with the sentinel, since the root composite
// step loads rather than clears.
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

// The page evaluates these declarations by source: the usage and stage
// tables as a string, the helpers as function declarations.
const TABLES = `
const TEXTURE_USAGE = {
  'copy-src': GPUTextureUsage.COPY_SRC, 'copy-dst': GPUTextureUsage.COPY_DST,
  sampled: GPUTextureUsage.TEXTURE_BINDING, 'storage-binding': GPUTextureUsage.STORAGE_BINDING,
  'render-attachment': GPUTextureUsage.RENDER_ATTACHMENT
};
const BUFFER_USAGE = {
  'map-read': GPUBufferUsage.MAP_READ, 'copy-src': GPUBufferUsage.COPY_SRC,
  'copy-dst': GPUBufferUsage.COPY_DST, index: GPUBufferUsage.INDEX, vertex: GPUBufferUsage.VERTEX,
  uniform: GPUBufferUsage.UNIFORM, storage: GPUBufferUsage.STORAGE
};
const STAGES = {vertex: GPUShaderStage.VERTEX, fragment: GPUShaderStage.FRAGMENT, compute: GPUShaderStage.COMPUTE};
`;

function key(id) { return JSON.stringify(id); }

function flags(names, table) { return names.reduce((out, name) => out | table[name], 0); }

function bytes(text) { return text ? Uint8Array.from(atob(text), c => c.charCodeAt(0)) : null; }

function fields(m, mapping) {
  return Object.entries(mapping).reduce(
    (out, [from, to]) => m[from] === undefined ? out : {...out, [to]: m[from]}, {});
}

function groupLayouts(device, bindings) {
  const groups = new Map();
  for (const [[group, binding], kind, stages, opts] of bindings) {
    if (!groups.has(group)) groups.set(group, []);
    const visibility = flags(stages, STAGES);
    const entry = {binding, visibility};
    if (kind === 'uniform' || kind === 'storage' || kind === 'read-only-storage') {
      entry.buffer = {type: kind, ...(opts['min-size'] ? {minBindingSize: opts['min-size']} : {})};
    } else if (kind === 'sampler') {
      entry.sampler = {type: opts.kind};
    } else if (kind === 'texture') {
      entry.texture = {sampleType: opts.sample, viewDimension: opts.dim, multisampled: false};
    } else {
      throw new Error('Unsupported binding kind ' + kind);
    }
    groups.get(group).push(entry);
  }
  return [...groups.keys()].sort((a, b) => a - b).map(group => device.createBindGroupLayout({
    entries: groups.get(group).sort((a, b) => a.binding - b.binding)
  }));
}

function targetState(desc) {
  return {
    format: desc.format,
    ...(desc['write-mask'] ? {writeMask: desc['write-mask']} : {}),
    ...(desc.blend ? {blend: {
      color: fields(desc.blend.color, {operation: 'operation', 'src-factor': 'srcFactor', 'dst-factor': 'dstFactor'}),
      alpha: fields(desc.blend.alpha, {operation: 'operation', 'src-factor': 'srcFactor', 'dst-factor': 'dstFactor'})
    }} : {})
  };
}

async function runFrame(device, frame) {
  const objects = new Map();
  const modules = new Map();
  const layouts = new Map();
  const pipelines = new Map();
  for (const program of frame.programs) {
    const module = device.createShaderModule({label: program.id, code: program.wgsl});
    const {messages} = await module.getCompilationInfo();
    const errors = messages.filter(message => message.type === 'error');
    if (errors.length) throw new Error(program.id + ': ' + errors.map(e => e.message).join('\n'));
    modules.set(program.id, module);
    layouts.set(program.id, {
      bindings: program.bindings,
      groups: groupLayouts(device, program.bindings),
      vertex: program.vertex.map(v => ({
        arrayStride: v.stride, stepMode: v.step,
        attributes: v.attrs.map(([shaderLocation, offset, format]) => ({shaderLocation, offset, format}))
      }))
    });
  }
  const [width, height] = frame.surface.extent;
  const root = device.createTexture({
    size: [width, height], format: frame.surface.format,
    usage: GPUTextureUsage.RENDER_ATTACHMENT | GPUTextureUsage.COPY_SRC | GPUTextureUsage.COPY_DST
  });
  objects.set('surface', root);
  // The sentinel pre-fill: the root composite step loads whatever precedes it.
  const fill = new Uint8Array(width * height * 4);
  for (let i = 0; i < width * height; i++) fill.set(frame.surface.sentinel, i * 4);
  device.queue.writeTexture({texture: root}, fill, {bytesPerRow: width * 4}, [width, height]);
  for (const resource of frame.resources) {
    if (resource.kind === 'texture') {
      const texture = device.createTexture({
        size: resource.extent, format: resource.format, mipLevelCount: resource.mips,
        sampleCount: resource.samples, usage: flags(resource.usage, TEXTURE_USAGE)
      });
      objects.set(key(resource.id), texture);
      if (resource.data) {
        device.queue.writeTexture({texture}, bytes(resource.data), {
          bytesPerRow: resource.layout['bytes-per-row'], rowsPerImage: resource.layout['rows-per-image']
        }, resource.extent);
      }
    } else {
      const data = bytes(resource.data);
      const buffer = device.createBuffer({size: resource.size, usage: flags(resource.usage, BUFFER_USAGE)});
      if (data) device.queue.writeBuffer(buffer, 0, data);
      objects.set(key(resource.id), buffer);
    }
  }
  const view = target => (target === 'surface' ? root : objects.get(key(target))).createView();
  device.pushErrorScope('validation');
  device.pushErrorScope('out-of-memory');
  const encoder = device.createCommandEncoder();
  const descriptions = new Map(frame.resources.filter(r => r.kind === 'texture').map(r => [key(r.id), r]));
  for (const step of frame.steps) {
    const extent = step.colors.length
      ? (step.colors[0].target === 'surface' ? [width, height] : descriptions.get(key(step.colors[0].target)).extent)
      : descriptions.get(key(step['depth-stencil'].target)).extent;
    const [w, h] = extent;
    const pass = encoder.beginRenderPass({
      colorAttachments: step.colors.map(color => ({
        view: view(color.target), loadOp: color.load, storeOp: color.store,
        clearValue: color.clear || [0, 0, 0, 0]
      })),
      ...(!step['depth-stencil'] ? {} : {depthStencilAttachment: {
        view: view(step['depth-stencil'].target), depthLoadOp: step['depth-stencil']['depth-load'],
        depthClearValue: step['depth-stencil']['depth-clear'], depthStoreOp: step['depth-stencil']['depth-store']
      }})
    });
    for (const op of step.ops) {
      const spec = layouts.get(op.program);
      const signature = key([op.program, op.state, op.entry]);
      if (!pipelines.has(signature)) {
        const stage = entry => ({module: modules.get(op.program), entryPoint: entry});
        const state = op.state || {};
        pipelines.set(signature, await device.createRenderPipelineAsync({
          layout: device.createPipelineLayout({bindGroupLayouts: spec.groups}),
          vertex: {...stage(op.entry.vertex), buffers: spec.vertex},
          primitive: fields(state, {topology: 'topology', cull: 'cullMode', 'front-face': 'frontFace'}),
          multisample: {count: 1},
          ...(op.entry.fragment ? {fragment: {
            ...stage(op.entry.fragment), targets: (state.targets || []).map(targetState)
          }} : {}),
          ...(state['depth-stencil'] ? {depthStencil: fields(state['depth-stencil'], {
            format: 'format', compare: 'depthCompare', 'write?': 'depthWriteEnabled'
          })} : {})
        }));
      }
      const pipeline = pipelines.get(signature);
      pass.setPipeline(pipeline);
      // One bind group per declared group, every declared slot bound from the op.
      const supplied = new Map((op.bind || []).map(([slot, ref]) => [key(slot), ref]));
      const groups = new Map();
      for (const [slot, kind] of spec.bindings) {
        if (!groups.has(slot[0])) groups.set(slot[0], []);
        groups.get(slot[0]).push([slot, kind]);
      }
      for (const [group, declarations] of groups) {
        const entries = declarations.sort((a, b) => a[0][1] - b[0][1]).map(([slot, kind]) => {
          const ref = supplied.get(key(slot));
          if (!ref) throw new Error(op.program + ': binding ' + key(slot) + ' not supplied');
          if (kind === 'sampler') {
            return {binding: slot[1], resource: device.createSampler(fields(ref.sampler, {
              'min': 'minFilter', mag: 'magFilter', mipmap: 'mipmapFilter',
              'address-u': 'addressModeU', 'address-v': 'addressModeV', 'address-w': 'addressModeW'}))};
          }
          if (kind === 'texture') return {binding: slot[1], resource: view(ref.resource)};
          if (kind === 'uniform' || kind === 'storage' || kind === 'read-only-storage') {
            return {binding: slot[1], resource: {buffer: objects.get(key(ref.resource))}};
          }
          throw new Error('Unsupported binding kind ' + kind);
        });
        pass.setBindGroup(group, device.createBindGroup({
          layout: pipeline.getBindGroupLayout(group), entries
        }));
      }
      for (const [slot, ref] of op.vertices || []) pass.setVertexBuffer(slot, objects.get(key(ref)));
      if (op.index) pass.setIndexBuffer(objects.get(key(op.index.resource)), op.index.format);
      const [vx, vy, vw, vh, n, f] = op.viewport || [0, 0, w, h, 0, 1];
      const [sx, sy, sw, sh] = op.scissor || [0, 0, w, h];
      pass.setViewport(vx, vy, vw, vh, n, f);
      pass.setScissorRect(sx, sy, sw, sh);
      const draw = op.draw;
      if (draw['indexed?']) pass.drawIndexed(draw.count, draw.instances || 1, draw.first || 0, draw['base-vertex'] || 0, draw['first-instance'] || 0);
      else pass.draw(draw.count, draw.instances || 1, draw.first || 0, draw['first-instance'] || 0);
    }
    pass.end();
  }
  const stride = Math.ceil(width * 4 / 256) * 256;
  const readback = device.createBuffer({size: stride * height, usage: GPUBufferUsage.COPY_DST | GPUBufferUsage.MAP_READ});
  encoder.copyTextureToBuffer({texture: root}, {buffer: readback, bytesPerRow: stride}, [width, height]);
  device.queue.submit([encoder.finish()]);
  const memory = await device.popErrorScope();
  if (memory) throw new Error(frame.label + ': ' + memory.message);
  const error = await device.popErrorScope();
  if (error) throw new Error(frame.label + ': ' + error.message);
  await readback.mapAsync(GPUMapMode.READ);
  const mapped = new Uint8Array(readback.getMappedRange());
  const pixel = (x, y) => {
    const start = stride * y + x * 4;
    return [...mapped.subarray(start, start + 4)];
  };
  // "all" probes answer every root pixel row-major (diagnostics only).
  const pixels = frame.probes === 'all'
    ? Array.from({length: height}, (_, y) => Array.from({length: width}, (_, x) => pixel(x, y)))
    : frame.probes.map(([x, y]) => pixel(x, y));
  readback.unmap();
  return {label: frame.label, pixels};
}

async function runPilot({frames}) {
  const adapter = await navigator.gpu.requestAdapter();
  if (!adapter) throw new Error('WebGPU adapter unavailable');
  const device = await adapter.requestDevice();
  try {
    const samples = [];
    for (const frame of frames) samples.push(await runFrame(device, frame));
    return {adapter: {vendor: adapter.info.vendor, architecture: adapter.info.architecture},
            validated: frames.length, samples};
  } finally {
    device.destroy();
  }
}

const fixture = readFileSync(0, 'utf8');
const root = mkdtempSync(join(tmpdir(), 'gate4-webgpu-'));
const page = join(root, 'pilot.html');
writeFileSync(page, '<!doctype html><title>Gate 4 WebGPU</title>');
const url = pathToFileURL(page).href;
const chromePath = process.env.POSTGRAPHICS_CHROME ||
  (process.platform === 'darwin'
    ? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
    : 'google-chrome');
const chrome = spawn(chromePath, [
  '--headless', '--enable-unsafe-webgpu', '--no-first-run', '--disable-background-networking',
  '--remote-debugging-pipe', '--user-data-dir=' + join(root, 'profile'), url
], {stdio: ['ignore', 'ignore', 'inherit', 'pipe', 'pipe']});
const pending = new Map();
let next = 0;
let incoming = '';
const exited = once(chrome, 'exit');
const stopped = new Promise((_, reject) => {
  chrome.once('error', reject);
  chrome.once('exit', code => reject(new Error('Chrome exited: ' + code)));
});
chrome.stdio[3].on('error', () => {}); // Browser exit rejects outstanding requests.
chrome.stdio[4].setEncoding('utf8').on('data', chunk => {
  incoming += chunk;
  const messages = incoming.split('\0');
  incoming = messages.pop();
  for (const raw of messages) {
    const {id, result, error} = JSON.parse(raw);
    const action = pending.get(id);
    if (!action) continue;
    pending.delete(id);
    if (error) action.reject(new Error(error.message));
    else action.resolve(result);
  }
});
const send = (method, params = {}, sessionId) => new Promise((resolve, reject) => {
  const id = ++next;
  pending.set(id, {resolve, reject});
  chrome.stdio[3].write(JSON.stringify({id, method, params, sessionId}) + '\0');
});
const timer = setTimeout(() => chrome.kill(), 60000);
try {
  const run = async () => {
    let target;
    for (let attempt = 0; !target && attempt < 100; attempt++) {
      const {targetInfos} = await send('Target.getTargets');
      target = targetInfos.find(info => info.url === url);
      if (!target) await new Promise(resolve => setTimeout(resolve, 50));
    }
    if (!target) throw new Error('Missing pilot page');
    const {sessionId} = await send('Target.attachToTarget', {targetId: target.targetId, flatten: true});
    // A target can appear before the initial navigation commits.
    for (let i = 0; i < 200; i++) {
      const state = await send('Runtime.evaluate', {
        expression: 'document.readyState === "complete" && location.href === ' + JSON.stringify(url)
      }, sessionId).catch(error => {
        if (!error.message.includes('context')) throw error;
      });
      if (state?.result.value) break;
      await new Promise(resolve => setTimeout(resolve, 50));
    }
    const pilot = TABLES + [key, flags, bytes, fields, groupLayouts, targetState, runFrame, runPilot]
      .map(fn => fn.toString()).join('\n');
    const evaluated = await send('Runtime.evaluate', {
      expression: '(async () => {\n' + pilot + '\ntry { return {ok: await runPilot(' + fixture + ')}; }'
        + ' catch (error) { return {error: {message: String(error && error.message), stack: String(error && error.stack)}}; }\n})()',
      awaitPromise: true, returnByValue: true
    }, sessionId);
    if (evaluated.exceptionDetails) {
      throw new Error('pilot: ' + (evaluated.exceptionDetails.exception?.description
        || evaluated.exceptionDetails.text) + ' ' + (evaluated.result?.description || ''));
    }
    if (evaluated.result.value?.error) throw new Error(evaluated.result.value.error.message + '\n' + evaluated.result.value.error.stack);
    return evaluated.result.value.ok;
  };
  console.log(JSON.stringify(await Promise.race([run(), stopped])));
} finally {
  clearTimeout(timer);
  chrome.kill();
  await exited.catch(() => {});
  rmSync(root, {recursive: true, force: true});
}
