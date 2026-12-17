import {createServer} from 'node:http';
import {readFileSync} from 'node:fs';
import {execFileSync, spawn} from 'node:child_process';
import {once} from 'node:events';

const args = process.argv.slice(2);
if (args.length && (args.length !== 1 || args[0] !== '--headless')) {
  throw new Error('Usage: bb demo:p1-shaders [--headless]');
}
const headless = args.length === 1;
const output = execFileSync('clojure', [
  '-Sdeps', '{:aliases {:p1 {:extra-paths ["test"]}}}', '-M:p1', 'demo/p1_shaders_demo.clj'
], {encoding: 'utf8'});
const payload = JSON.parse(output.trim().split('\n').at(-1));
const routes = new Map([
  ['/', ['text/html', readFileSync('demo/p1_shaders.html')]],
  ['/geometry.mjs', ['text/javascript', readFileSync('demo/p1_geometry.mjs')]],
  ['/scene.js', ['text/javascript', readFileSync('demo/p1_scene.js')]],
  ['/modules', ['application/json', JSON.stringify(payload)]]
]);
const server = createServer((request, response) => {
  const route = routes.get(request.url);
  if (!route) return response.writeHead(404).end();
  response.writeHead(200, {'Content-Type': route[0] + '; charset=utf-8', 'Cache-Control': 'no-store'});
  response.end(route[1]);
});
server.listen(0, '127.0.0.1');
await once(server, 'listening');
const url = 'http://127.0.0.1:' + server.address().port + '/';
console.log('P1 WebGPU spot-check', url);
if (headless) {
  try {
    const child = spawn(process.execPath, ['test/fixtures/postgraphics/p1/browser.mjs', url], {stdio: 'inherit'});
    const [code] = await once(child, 'exit');
    process.exitCode = code ?? 1;
  } finally {
    server.close();
    server.closeAllConnections();
  }
}
