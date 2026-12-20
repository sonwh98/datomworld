import {createServer} from 'node:http';
import {spawn, execFileSync} from 'node:child_process';
import {once} from 'node:events';
import {createReadStream, mkdirSync, mkdtempSync, rmSync, writeFileSync} from 'node:fs';
import {arch, hostname, platform, release, tmpdir} from 'node:os';
import {join} from 'node:path';

// The P2 browser demo. `--headless` runs it without a window and collects the
// report. `--headless --replay DIR` replays instead: the page fetches the U1
// batches and manifest that dao.postgraphics.p3-replay emitted into DIR,
// replays each through the same browser handler and DIR/chrome.json receives
// the captures. The emitted bytes are served unchanged; nothing is built or
// reinterpreted here.
const headless = process.argv.includes('--headless');
const replayIndex = process.argv.indexOf('--replay');
const replay = replayIndex < 0 ? null : process.argv[replayIndex + 1];
// Every replay capture records the machine it ran on; the comparator checks a
// same-hardware claim against these fingerprints, not against the operator.
const host = {node: hostname(), machine: arch(), system: platform() + ' ' + release()};
if (replayIndex >= 0 && (!headless || !replay || replay.startsWith('--'))) {
  throw new Error('--replay requires --headless and the directory containing the emitted U1 batches');
}
execFileSync('clojure', ['-M:cljs', '-m', 'shadow.cljs.devtools.cli', 'release', 'p2-chrome'],
             {stdio: 'inherit'});

if (!replay) {
  execFileSync('clojure', ['-Sdeps', '{:aliases {:p2 {:extra-paths ["src/dev"]}}}',
    '-M:p2', '-m', 'dao.postgraphics.p2-headless'], {stdio: 'inherit'});
}

let receiveReport;
const report = new Promise(resolve => { receiveReport = resolve; });
const server = createServer((req, res) => {
  if (req.url === '/') {
    res.writeHead(200, {'Content-Type': 'text/html; charset=utf-8'});
    res.end('<!doctype html><html lang="en"><meta charset="utf-8"><title>P2 WebGPU stream</title>' +
      '<style>body{font:16px system-ui;margin:2rem;background:#171a20;color:#eceef2}' +
      'main{display:grid;grid-template-columns:repeat(auto-fit,minmax(17rem,1fr));gap:1.5rem}' +
      'figure{margin:0}img{width:100%;image-rendering:pixelated}figcaption{margin-top:.5rem}' +
      'pre{overflow:auto}canvas{image-rendering:pixelated;width:9rem}</style>' +
      '<h1>Postgraphics P2</h1><canvas id="preview" width="48" height="32"></canvas>' +
      '<main id="artifacts"></main><details><summary>Command and fact evidence</summary>' +
      '<pre id="result">Waiting for WebGPU</pre></details>' +
      '<script>window.p2Headless=' + headless + ';window.p3Replay=' + Boolean(replay) +
      '</script><script src="/js/main.js"></script></html>');
    return;
  }
  if (headless && req.method === 'POST' && req.url === '/result') {
    const chunks = [];
    let bytes = 0;
    req.on('data', chunk => {
      bytes += chunk.length;
      if (bytes > 1024 * 1024) req.destroy();
      else chunks.push(chunk);
    });
    req.on('end', () => {
      res.writeHead(204).end();
      receiveReport(Buffer.concat(chunks).toString('utf8'));
    });
    return;
  }
  if (replay && /^\/p3-replay\/(manifest\.json|[a-z0-9-]+\.dwgb)$/.test(req.url)) {
    const file = createReadStream(join(replay, req.url.split('/').pop()));
    file.on('error', () => res.writeHead(404).end());
    file.on('open', () => {
      res.writeHead(200, {'Content-Type': 'application/octet-stream'});
      file.pipe(res);
    });
    return;
  }
  if (!replay && req.url === '/media-inputs.edn') {
    res.writeHead(200, {'Content-Type': 'application/edn; charset=utf-8'});
    createReadStream('build/p2-headless/media-inputs.edn').pipe(res);
    return;
  }
  if (!/^\/js\/[a-z\d_.-]+\.js$/i.test(req.url)) {
    res.writeHead(404).end();
    return;
  }
  const file = createReadStream('build/p2-chrome' + req.url);
  file.on('error', () => res.writeHead(404).end());
  file.on('open', () => {
    res.writeHead(200, {'Content-Type': 'text/javascript'});
    file.pipe(res);
  });
});
server.listen(0, '127.0.0.1');
await once(server, 'listening');
const url = 'http://127.0.0.1:' + server.address().port + '/';
console.log('P2 WebGPU stream smoke demo', url);

if (headless) {
  const profile = mkdtempSync(join(tmpdir(), 'datom-p2-chrome-'));
  const chrome = process.env.CHROME || (process.platform === 'darwin'
    ? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome' : 'google-chrome');
  const child = spawn(chrome, ['--headless', '--enable-unsafe-webgpu', '--no-first-run',
    '--no-default-browser-check', '--disable-background-networking', '--user-data-dir=' + profile, url],
    {stdio: ['ignore', 'ignore', 'inherit']});
  const exited = once(child, 'exit');
  let timeout;
  try {
    const result = await Promise.race([
      report,
      exited.then(([code]) => { throw new Error('Chrome exited (' + code + ')'); }),
      new Promise((_, reject) => {
        timeout = setTimeout(() => reject(new Error('Chrome smoke deadline expired')), 30000);
      })
    ]);
    const {status, edn, artifacts, replay: rows} = JSON.parse(result);
    if (status !== 'ok') throw new Error(edn);
    if (replay) {
      writeFileSync(join(replay, 'chrome.json'), JSON.stringify(rows.map(row => ({...row, host}))));
      console.log(join(replay, 'chrome.json'));
    } else {
      mkdirSync('build/p2-chrome', {recursive: true});
      writeFileSync('build/p2-chrome/smoke.edn', edn);
      for (const [name, data] of artifacts) {
        if (!/^[a-z\d-]+$/.test(name)) throw new Error('Invalid artifact name');
        writeFileSync('build/p2-chrome/' + name + '.png', Buffer.from(data, 'base64'));
      }
      console.log('build/p2-chrome/smoke.edn');
    }
  } finally {
    clearTimeout(timeout);
    child.kill();
    await exited.catch(() => {});
    server.close();
    server.closeAllConnections();
    rmSync(profile, {recursive: true, force: true});
  }
}
