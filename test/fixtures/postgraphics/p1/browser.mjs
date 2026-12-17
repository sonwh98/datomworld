import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

async function runPilot({ shaders, frames, pixels }) {
  const adapter = await navigator.gpu.requestAdapter();
  if (!adapter) throw new Error('WebGPU adapter unavailable');
  const device = await adapter.requestDevice();
  try {
    const modules = new Map();
    for (const [label, code] of shaders) {
      const module = device.createShaderModule({label, code});
      const {messages} = await module.getCompilationInfo();
      const errors = messages.filter(message => message.type === 'error');
      if (errors.length) {
        throw new Error(label + ': ' + errors.map(e => e.message).join('\n'));
      }
      modules.set(label, module);
    }
    const buffer = (values, usage) => {
      const data = new Float32Array(values);
      const result = device.createBuffer({size: data.byteLength, usage: usage | GPUBufferUsage.COPY_DST});
      device.queue.writeBuffer(result, 0, data);
      return result;
    };
    const attributes = [
      {shaderLocation: 0, offset: 0, format: 'float32x3'},
      {shaderLocation: 1, offset: 12, format: 'float32x2'},
      {shaderLocation: 2, offset: 20, format: 'float32x3'},
      {shaderLocation: 3, offset: 32, format: 'float32x4'}
    ];
    for (const fragment of ['fs_fill', 'fs_image', 'fs_msdf', 'fs_stencil', 'fs_gradient']) {
      const module = modules.get('ui');
      const entryPoint = fragment === 'fs_image' ? 'vs_instanced' : 'vs_main';
      const pipeline = await device.createRenderPipelineAsync({
        layout: 'auto',
        vertex: {module, entryPoint, buffers: [{arrayStride: 48, attributes}]},
        fragment: {module, entryPoint: fragment, targets: [{format: 'rgba8unorm'}]}
      });
      if (entryPoint === 'vs_instanced') pipeline.getBindGroupLayout(3);
    }
    const sampler = device.createSampler();
    const size = [8, 8];
    const depth = device.createTexture({
      size, format: 'depth32float', usage: GPUTextureUsage.RENDER_ATTACHMENT
    });
    const depthView = depth.createView();
    const samples = [];
    for (const {shader, format, compare, clear, matrices, vertices, lighting, texture} of frames) {
      device.pushErrorScope('validation');
      const vertex = buffer(vertices, GPUBufferUsage.VERTEX);
      const lit = !shader.includes('unlit');
      const depthInput = shader.endsWith('depth');
      const module = modules.get(shader);
      const encoder = device.createCommandEncoder();
      const extent = [texture.length / 4, 1];
      const input = device.createTexture({
        size: extent,
        format: depthInput ? 'depth32float' : shader === 'mesh-linear' ? 'rgba8unorm-srgb' : 'rgba8unorm',
        usage: GPUTextureUsage.TEXTURE_BINDING |
          (depthInput ? GPUTextureUsage.RENDER_ATTACHMENT : GPUTextureUsage.COPY_DST)
      });
      const picture = input.createView();
      if (depthInput) {
        encoder.beginRenderPass({colorAttachments: [], depthStencilAttachment: {
          view: picture, depthClearValue: 0.375, depthLoadOp: 'clear', depthStoreOp: 'store'
        }}).end();
      } else {
        device.queue.writeTexture({texture: input}, new Uint8Array(texture), {}, extent);
      }
      const fragment = GPUShaderStage.FRAGMENT;
      const layouts = [
        [{binding: 0, visibility: GPUShaderStage.VERTEX, buffer: {type: 'uniform'}}],
        [{binding: 0, visibility: fragment, texture: {sampleType: depthInput ? 'depth' : 'float'}},
         {binding: 1, visibility: fragment, sampler: {type: 'non-filtering'}}]
      ];
      if (lit) layouts.push([{binding: 0, visibility: fragment, buffer: {type: 'read-only-storage'}}]);
      const layout = device.createPipelineLayout({
        bindGroupLayouts: layouts.map(entries => device.createBindGroupLayout({entries}))
      });
      const pipeline = await device.createRenderPipelineAsync({
        layout,
        vertex: {module, entryPoint: 'vs_main', buffers: [{arrayStride: 48, attributes}]},
        fragment: {module, entryPoint: 'fs_main', targets: [{format}]},
        depthStencil: {format: 'depth32float', depthCompare: compare, depthWriteEnabled: true}
      });
      const uniform = buffer(matrices, GPUBufferUsage.UNIFORM);
      const hdr = format === 'rgba16float';
      const entries = [[{buffer: uniform}], [picture, sampler]];
      if (lit) entries.push([{buffer: buffer(lighting, GPUBufferUsage.STORAGE)}]);
      const groups = entries.map((values, slot) => device.createBindGroup({
        layout: pipeline.getBindGroupLayout(slot),
        entries: values.map((resource, binding) => ({binding, resource}))
      }));
      const color = device.createTexture({
        size, format, usage: GPUTextureUsage.RENDER_ATTACHMENT | GPUTextureUsage.COPY_SRC
      });
      const stride = 256;
      const readback = device.createBuffer({
        size: stride * size[1], usage: GPUBufferUsage.COPY_DST | GPUBufferUsage.MAP_READ
      });
      const pass = encoder.beginRenderPass({
        colorAttachments: [{
          view: color.createView(), loadOp: 'clear', clearValue: [0, 0, 0, 1], storeOp: 'store'
        }],
        depthStencilAttachment: {
          view: depthView, depthClearValue: clear, depthLoadOp: 'clear', depthStoreOp: 'discard'
        }
      });
      pass.setPipeline(pipeline);
      pass.setVertexBuffer(0, vertex);
      groups.forEach((group, slot) => pass.setBindGroup(slot, group));
      for (let first = 0; first < vertices.length / 12; first += 3) pass.draw(3, 1, first);
      pass.end();
      encoder.copyTextureToBuffer({texture: color}, {buffer: readback, bytesPerRow: stride}, size);
      device.queue.submit([encoder.finish()]);
      const error = await device.popErrorScope();
      if (error) throw new Error(error.message);
      await readback.mapAsync(GPUMapMode.READ);
      const mapped = readback.getMappedRange();
      const bytes = new Uint8Array(mapped);
      const floats = new DataView(mapped);
      samples.push({shader, format, compare, pixels: pixels.map(([x, y]) => {
        const start = stride * y + x * (hdr ? 8 : 4);
        if (hdr) return [0, 2, 4, 6].map(offset => floats.getFloat16(start + offset, true));
        return [...bytes.subarray(start, start + 4)];
      })});
      readback.unmap();
      readback.destroy();
      color.destroy();
      uniform.destroy();
    }
    return {adapter: {vendor: adapter.info.vendor, architecture: adapter.info.architecture},
            validated: modules.size, samples};
  } finally {
    device.destroy();
  }
}

const demo = process.argv[2];
const fixture = demo ? null : readFileSync(0, 'utf8');
const root = mkdtempSync(join(tmpdir(), 'p1-webgpu-'));
const page = join(root, 'pilot.html');
writeFileSync(page, '<!doctype html><title>P1 WebGPU</title>');
const url = demo || pathToFileURL(page).href;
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
const timer = setTimeout(() => chrome.kill(), 25000);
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
    const evaluated = await send('Runtime.evaluate', {
      expression: demo ? 'window.p1Smoke' : '(' + runPilot.toString() + ')(' + fixture + ')',
      awaitPromise: true, returnByValue: true
    }, sessionId);
    if (evaluated.exceptionDetails) throw new Error(evaluated.result.description);
    if (demo && evaluated.result.value?.nonBlankPixels?.length !== 6) {
      throw new Error('Missing demo readback');
    }
    return evaluated.result.value;
  };
  console.log(JSON.stringify(await Promise.race([run(), stopped])));
} finally {
  clearTimeout(timer);
  chrome.kill();
  await exited.catch(() => {});
  rmSync(root, {recursive: true, force: true});
}
