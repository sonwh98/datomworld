# Browser lane after U7 and wgpu 31

2026-12-25 · `feat/browser-lane-run` · tested `460745fd6db0c2e1b6e92731949706cb0ff19200`

Both demo commands exited 0 on macOS arm64, Chrome 159.0.8154.113. **Real GPU**. P2 recorded `{:vendor "apple", :architecture "metal-3", :device "", :description "", :fallback? false}`. P1 displayed `APPLE · METAL-3` on the repeat capture. Both used the shipped `--headless --enable-unsafe-webgpu` with temporary profiles. No added flags or forced SwiftShader. Chrome logged allocator and CVDisplayLink warnings on both runs. [Raw logs and all eight Chrome files](1798180000000-engineer-browser-lane.evidence/) preserve the output.

**Hold baseline.** The pixel gates passed. Only four of eight Chrome files match the historical D2 SHA-256 pins. No source, fixture, tolerance or pin changed. Searches under `test/fixtures` and `bench` found the P1 shader freeze and P2 reference inputs, but no separate frozen Chrome demo output set. The comparisons below distinguish earlier file pins from later reference checks.

## P2 stream and fixtures

`bb demo:p2-chrome --headless` first exited 1 during compilation in the fresh worktree. Verbatim excerpts from [the initial log](1798180000000-engineer-browser-lane.evidence/browser-p2-preflight.log.txt) follow.

```text
The required JS dependency "@noble/hashes/blake3.js" is not available, it was required by "dao/host/hash.cljc".
Error: Command failed: clojure -M:cljs -m shadow.cljs.devtools.cli release p2-chrome
Error while executing task: demo:p2-chrome
```

Installed the locked dependencies with `npm ci --offline --ignore-scripts --no-audit --no-fund` and reran unchanged. Neither CLI prints literal PASS/FAIL lines. P2 success lines verbatim follow.

```text
[:p2-chrome] Build completed. (87 files, 42 compiled, 0 warnings, 9.80s)
build/p2-headless/smoke.edn :segment/blake3-f0de94f3c8c3918e7f43c9901f4aa5569ed4964b42eddddc62bb84fc7e9132c5
P2 WebGPU stream smoke demo http://127.0.0.1:51913/
build/p2-chrome/smoke.edn
```

[smoke.edn](1798180000000-engineer-browser-lane.evidence/smoke.edn) records the 48×32 quad, identical mock and Chrome presentation geometry, and a maximum channel error of 0 against RGBA [64 128 191 255]. The surface probe exercised full credit, outdated generation 1, stale refusal and recovery at generation 2. The deliberate invalid WGSL dispatch produced the expected `:dao.nao.wgpu/validation-failed` without submission.

All seven command histories match both the local headless peer and [the later piecewise sRGB record, §6](1797720100000-engineer-p3-piecewise-srgb.glm-5.4.findings.md). Each fixture matches that record’s maximum error. Errors are channel steps out of 255, with a limit of 2. The headless peer scored zero against each reference. Fox comparisons use the fixture masks. BLAKE3 covers the whole raw pixel buffer, including unsampled pixels. The EDN contains the full history addresses.

| Probe | Samples | Chrome vs reference | Chrome vs peer | History | Pixel BLAKE3 vs current peer | Chrome pixel BLAKE3 |
|---|---:|---:|---:|---|---|---|
| smoke | 1536 | 0 | — | match | no mock readback | `35246b045dffe31ae6cbcb21442458c807021fad6c92bd9ab4ec9407b9067dff` |
| nv12-bt709-sdr-full/f0 | 2304 | 0 | 0 | match | match | `e45264851c97704dfaa13da6c6ed4d8ff02422bebaee423e9f32df449dfd4c50` |
| p010-bt709-sdr-padded/f0 | 2304 | 0 | 0 | match | match | `bedaf4e2e4787934692d3402ff196291d495635a6afd630b293d04b0bdb1aaaf` |
| nested-stencil/curved-text | 3520 | 0 | 0 | match | match | `9b4ebadda2353659d6bffbbf46b4c05cc27cf764b0a1cb04b50b5ac0e6714646` |
| yuv-3d-hud/sdr | 4608 | 1 | 1 | match | mismatch | `7ed3a05c30e931d5e064643d4d500c4acde90c7f0b7af85d668d59c6f83ed884` |
| fox-body/walk-tick-7 | 1411 | 2 | 2 | match | mismatch | `560d8b78e2575e681e2fb6e54a8ef7cfb8dd60939776061216ff2ba73dd4083d` |
| fox-body/walk-tick-9 | 1321 | 1 | 1 | match | mismatch | `6fe77a80bb27c905c015835123d2c6f290d4fa1515f64def2775108539f4fa77` |

### File checksums

[Wave D2 SHA-256 pins](1797567747000-engineer-p2-wave-d2-exit-minimal.gpt-6.findings.md) predate the sRGB change. The later record documents changed B and C programs and gives histories and deltas. It does not establish new PNG byte pins. The three differing Chrome PNGs are B’s two poses and C. Checksums alone cannot identify the cause of every byte difference. The peer files below come from the JVM step that P2 runs before launching Chrome.

| File under build | D2 comparison | Observed SHA-256 | D2 SHA-256 |
|---|---|---|---|
| p2-chrome/fox-body-walk-tick-7.png | mismatch | `9e63601957fb987597d6829da6d92ef3c80db259de8a45dee7fab1cde7b936ab` | `75ebccbc0fd7b64853615e72fc5d2f1eefdf141e3c848f6c68073c057487838f` |
| p2-chrome/fox-body-walk-tick-9.png | mismatch | `a2905004026003ba32577d144b1678c76a28d480f579896b934fa9fbf4cbf381` | `88b7f94d467072330b9e55b8d0d5b771f046f6ef44f16b220c106a8cd4ccf413` |
| p2-chrome/nested-stencil.png | match | `caf5cab428258e683c062dc0be9a92ae59ec6bc190e36c057867a8b1f13e10c0` | `caf5cab428258e683c062dc0be9a92ae59ec6bc190e36c057867a8b1f13e10c0` |
| p2-chrome/nv12-bt709-sdr-full.png | match | `c18c8e955f3f29cdc14ad2735e71b155f335629dd56d4867c014c91a53aa298c` | `c18c8e955f3f29cdc14ad2735e71b155f335629dd56d4867c014c91a53aa298c` |
| p2-chrome/p010-bt709-sdr-padded.png | match | `881f0334af9e3006ee22baa0724c2a1f87640950ff92cebf7ec301b1afc4f360` | `881f0334af9e3006ee22baa0724c2a1f87640950ff92cebf7ec301b1afc4f360` |
| p2-chrome/smoke.edn | mismatch | `a2f98f18183f6afe16da631b40872518567f534f4239fb4b5834b29053b732f4` | `bdc22c5d457a9b92620d45e76696ef0317b8cf7e2e0aaae3c2e2806bcc5f0e94` |
| p2-chrome/smoke.png | match | `c39d3bfcdc1023a912f8b669e721bda4a36b4d7f0724c24703a69a3d520a6cf1` | `c39d3bfcdc1023a912f8b669e721bda4a36b4d7f0724c24703a69a3d520a6cf1` |
| p2-chrome/yuv-3d-hud.png | mismatch | `359d2a691c0ad6de88116fc29a5c44c19da68f5d1868c0db9f708ca28e7a2e96` | `5b3d76019ae1855e5ca7e26b50bcb0371893117118765294231c2963a22789db` |
| p2-headless/fox-body-walk-tick-7.png | match | `ed84c0ee9d6c0f0fb315f05790889305ecc07e3946b14bc7fc34d62cf2da91f5` | `ed84c0ee9d6c0f0fb315f05790889305ecc07e3946b14bc7fc34d62cf2da91f5` |
| p2-headless/fox-body-walk-tick-9.png | match | `1f2db1f8d71021cd027c890134f09db0fde3d138f2e69e06c1543d34239506cb` | `1f2db1f8d71021cd027c890134f09db0fde3d138f2e69e06c1543d34239506cb` |
| p2-headless/media-inputs.edn | mismatch | `eda9ac4d9bc1f23a95fa1e051c604e3ca813b483d67d6ae050ea57c9fee7bc1e` | `5b7abe381cb9d16ed74a523716efe5941d72e4af4e8c8376add69d69cc5716ce` |
| p2-headless/nested-stencil.png | match | `1e19719e1967adcec36514f5fa45a186c716c7fa14a305d5bd27a8072fb6bd6c` | `1e19719e1967adcec36514f5fa45a186c716c7fa14a305d5bd27a8072fb6bd6c` |
| p2-headless/nv12-bt709-sdr-full.png | match | `31e0154b7e3a90d134693db74195007a41b22d3ad078fbb20a2705642c68755a` | `31e0154b7e3a90d134693db74195007a41b22d3ad078fbb20a2705642c68755a` |
| p2-headless/p010-bt709-sdr-padded.png | match | `7d490f5c1eddf909beb9a8ad5d0640b23dc3e827c5fd33487da72a0f8bd91438` | `7d490f5c1eddf909beb9a8ad5d0640b23dc3e827c5fd33487da72a0f8bd91438` |
| p2-headless/smoke.edn | mismatch | `3c32df810a8b214b1eee9b5a266fe248779c020db582fbafdee80a2d1c16f365` | `68d15950fc1352ba079d699fca14bdbc9a0089371cbc9aeed34fcdbe851907eb` |
| p2-headless/yuv-3d-hud.png | match | `4898a8287bab2544579e11b6d271aec9f51fe86d8c60b1bbc8133a34a67405d1` | `4898a8287bab2544579e11b6d271aec9f51fe86d8c60b1bbc8133a34a67405d1` |

## P1 shader demo

`bb demo:p1-shaders --headless` emitted JSON only for the results, with no EDN or PNG. Verbatim result line follows.

```json
{"compiled":"12/12","hashes":"12/12","nonBlankPixels":[{"main":110726,"ao":604,"bloom":12808,"cascade":8109},{"main":110726,"ao":604,"bloom":10116,"cascade":8109},{"main":115044,"ao":604,"bloom":10174,"cascade":8109},{"main":110726,"ao":604,"bloom":12808,"cascade":8109},{"main":110726,"ao":604,"bloom":10116,"cascade":8109},{"main":115044,"ao":604,"bloom":10174,"cascade":8109}]}
```

For the literal PASS rows, a second run served the same page locally. A temporary copy of `test/fixtures/postgraphics/p1/browser.mjs` read the adapter label and `tbody.innerText` after `window.p1Smoke` resolved. All six readbacks repeated exactly. Each PASS below means compilation succeeded and the browser SHA-256 matched both the live hash and [the current freeze](../../test/fixtures/postgraphics/p1/hashes.edn). The [sRGB findings](1797720100000-engineer-p3-piecewise-srgb.glm-5.4.findings.md) document the intentional replacement of nine older shader pins. Verbatim page rows follow.

```text
mesh-manual	PASS	03f6ee78f6ac04972f8035b47568460dd90db11678b06096b539e0ecfd306ad6
mesh-attachment	PASS	e77f97ad91767269d20e9fa56e270feddb72e5230619ca7a0a2d90706696b402
mesh-linear	PASS	c114455faa3bcec2925a5010dbd6b4a904395cf804792ff4d8e140720e28997e
mesh-depth	PASS	6e19b2f4e288378942b906d4038d9fe28c37e4a13d19ac5a6b2b9d9fada586d5
mesh-unlit	PASS	4cfec36bd14db5cab6dcf95295123c56cb02b5cf18231793f2a78b72c8f46786
mesh-unlit-depth	PASS	fa4d9ba18ca8d19778cd4fd5da7516d548885477c0a7583414ca90ae7023b0df
ui	PASS	7ee95028ed7f2abdc3248047911908d51fb7526698cd499fb683df3bb92f223a
ui-straight	PASS	29197af745d973d75d1bec46569cbf2c01b4fa8d738d538e0f943601b875bd4e
cascades	PASS	610e8e61435e21042c6b7641ad54973f26992aeb6dd5127c71a0e8b1eaf2a2db
cascades-reverse	PASS	06d7f99b8d9aa7191b728ed99cd7a33a95c1f6b14c5e5a08de65b01a2d34f2fd
post	PASS	dab8bafbf712a437ef6aa6d785d0d78450ef26ba92f9a9d23fb138d1fdfbdd2b
post-reverse	PASS	aba4fb98db8333a68810d699ab41ba42ac138941671bb8cdebdeefbdb0012b2d
```

Each row below applies to both Standard-Z and Reverse-Z. All 24 counts match [the earlier Chrome demo](1797321046236-graphics-engineer-p1-shared-shaders.findings.md). The demo also checked P glyph orientation and WebGPU validation. It requires at least 10 differing pixels for AO and 500 for each other viewport.

| Output | Main | AO | Bloom | Cascade | Standard-Z | Reverse-Z |
|---|---:|---:|---:|---:|---|---|
| Manual | 110726 | 604 | 12808 | 8109 | match | match |
| Attachment | 110726 | 604 | 10116 | 8109 | match | match |
| HDR | 115044 | 604 | 10174 | 8109 | match | match |

## Scope of the U7 follow-up

These commands establish Chrome WebGPU stream and surface behavior for the P2 demo and shader compilation, hash parity and nonblank previews for P1 on this host. P1 counts do not establish full pixel identity. P2 tolerance checks do not establish byte identity. Neither command runs the U7 canvas-only shell test suites (web, canvas, feature and GPU tests), the P3 replay matrix or the native wgpu 31 backend. Those remain separate from this result. No cross-device, onscreen presentation or performance claim follows.
