import {execFileSync, spawnSync} from 'node:child_process';
import {createHash} from 'node:crypto';
import {mkdtempSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {checkerPixel, knot, lighting} from './p1_geometry.mjs';

const output = execFileSync('clojure', [
  '-Sdeps', '{:aliases {:p1 {:extra-paths ["test"]}}}', '-M:p1', 'demo/p1_shaders_demo.clj'
], {encoding: 'utf8'});
const {shaders, live, frozen, depth} = JSON.parse(output.trim().split('\n').at(-1));
const expected = new Map(frozen);
const emitted = new Map(live);
if (new Map(shaders).size !== 12 || expected.size !== 12) throw new Error('Incomplete P1 corpus');
const root = mkdtempSync(join(tmpdir(), 'p1-metal-'));
const write = (name,data) => writeFileSync(join(root,name),data);
try {
  for (const [name,code] of shaders) {
    const hash = createHash('sha256').update(code).digest('hex');
    if (hash !== expected.get(name) || hash !== emitted.get(name)) throw new Error('Shader drift: '+name);
    write(name+'.wgsl',code);
  }
  console.error('P1 live WGSL hashes 12/12');
  write('camera.txt',depth.map(({compare,clear,projection,inverse}) =>
    [compare,clear,...projection,...inverse].join(' ')).join('\n'));
  write('vertices.bin',knot());
  write('lights.bin',new Float32Array(lighting));
  const checker = new Uint8Array(1024*128*4);
  for(let y=0;y<128;y++) for(let x=0;x<1024;x++) checker.set(checkerPixel(x,y),4*(1024*y+x));
  write('checker.bin',checker);
  const result = spawnSync('cargo',['run','--manifest-path','native/jolt-wgpu/Cargo.toml',
    '--locked','--bin','p1-shaders-mac-demo','--',...process.argv.slice(2)],
    {stdio:'inherit',env:{...process.env,P1_BUNDLE:root}});
  if (result.error) throw result.error;
  process.exitCode = result.status ?? 1;
} finally {
  rmSync(root,{recursive:true,force:true});
}
