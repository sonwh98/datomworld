Completed-GMT: 2026-12-18 22:14:40 GMT
Completed-Local: 2026-12-19 05:14:40 +07 (Indochina Time)
Coding-Agent: Codex (GPT-6)
# Wave D2 exit-demo-minimal engineering findings

**Exit demos pass. P2 sign-off remains open.** The D2 worktree starts at the merged D1 base `195b9287d6e23a03ec7f1862705590407e517f8c`. The demos use an original browser WebGPU writer and the portable `dao.postgraphics.wgpu.terminal` adapter. The subnamespace allows Jolt to resolve the portable adapter alongside its existing native `dao.postgraphics.wgpu` namespace.

## Browser stream and peer evidence

- The host prepares bindings and pipelines before acquiring the canvas texture. One synchronous append acquires, encodes and submits within any legal browser task. The smoke trace also samples an inline texture upload staged in the same submit.
- Chrome demonstrated full presentation credit, expiry of generation 1 before dispatch, refusal of a late pass for generation 1, and browser handoff after configuration of generation 2. An invalid WGSL program produced `:dispatched` followed by `:execution-failed` with `:validation-failed` detail. The request settled as an execution failure.
- Chrome and the mock read the same sealed command stream through independent cursors and append to the same facts stream using distinct device identities. Independent terminal observers produced the same frozen geometry publication. The portable adapter joins device, epoch, request, attempt, surface, generation and milestone. Tests cover mismatched and duplicate facts and invalidation of frozen work on an outdated generation.
- Chrome 159.0.8154.110, macOS arm64, Apple Metal 3 adapter. WebGPU maximum 2D texture dimension 8192 and maximum buffer size 268435456. Presentation evidence is browser handoff. The PNGs come from device readback.

## Visual evidence

Chrome and headless replay agreed on the canonical command address for each workload. Values below are maximum absolute SDR channel deltas on the checked pixels. The headless-to-oracle delta was 0 for all rows.

| Workload | Scope | Pixels checked | Chrome ↔ CPU | Chrome ↔ headless |
|---|---|---:|---:|---:|
| A | Two nested stencil clips and outlined text along a path, using the embedded glyph atlas | 3520 | 0/255 | 0/255 |
| B | Fixture fox body, walk tick 7, GPU vertex skinning and metallic-roughness shading using base-color and ORM maps | 1411 | 2/255 | 2/255 |
| B | Same fox body, walk tick 9 | 1321 | 1/255 | 1/255 |
| C | Fixture NV12 and P010 in one linear-light SDR stage with depth-tested geometry and a translucent HUD | 4608 | 1/255 | 1/255 |
| C support | NV12 BT.709 SDR full-range fixture frame 0, raw-plane conversion | 2304 | 0/255 | 0/255 |
| C support | P010 BT.709 SDR padded fixture frame 0, raw-plane conversion | 2304 | 0/255 | 0/255 |

For B the offline skin golden drives the CPU reference, while the browser and the headless peer separately skin the source glTF body. The sample mask is derived from reference geometry and excludes raster edges and nearest-texel ties. The two poses have distinct PNG and pixel digests. B uses the body primitive and its core metallic-roughness maps. C authors a minimal depth scene and HUD around the two pinned SDR plane samples. Full fixture scene, additional materials, HDR crossover, near-plane and shadow coverage are unverified. Cross-host native parity remains open for P3.

The P3 manifest addresses reproduced as `blake3-543da8545c78ef4a9c4f323f33a390a0a7b02b4748c38b1163061e6cc55a71ba` for glTF and `blake3-ae2e88466b87d002e90a481a9d1862021dea68f0357a17644c040eabeb669dd4` for video. The loader-free validator reported 2,935 checks with 30 failures in the preparation-tool file and revision pins. Every fixture-content and semantic group passed. The tool files and fixture files match the D1 base.

## Admission and encode

- CLJS Sparse/UI and Game reference admission drivers, release build on Node v25.6.1 at 120 Hz, 200 warmup and 10,000 measured `:spin` frames each. Sparse p95 **1.268375 ms** against 1.5 ms with 20 independent full recomputations. Game p95 **1.700917 ms** against 2.0 ms. Raw EDN under `build/p2-admission/results/`.
- Jolt rows 6 and 8 remain open. No qualified P2-Pre r3 quiet-host captures were available in the worktree or Jupiter copies checked. The Jupiter perf checkout's Game file has the same SHA-256 as the older checked-in result.
- `bb bench:p2-w2` compares the frozen layout-2 encoder with canonical command bytes on the same warmed legacy admitted record mix and invokes an independent Rust reader. The reader compared 1,000 draws, including argument counts, program and resource IDs, slice sizes, offsets, viewport and scissor, and light ranges. The canonical arm includes translation at the old packing seam. This is the reference encode path for the benchmark. The default runs 200 warmup frames and three paired 2,000-frame runs and checks both p95 bounds.
- The Jolt/Chez pilot used two warmup and five measured frames per arm. Canonical p95 **1,044.922 ms** against **187.820 ms** for the matching baseline, or **5.56×**. Both pilot bounds failed. The default steady-state capture remains open. The prototype needs a lower-cost canonical encode path before it can qualify. GC is separate in the EDN. The timed path ends at contiguous bytes. FFI/GPU wait is absent from this route. End-to-end frame time remains unmeasured.

## Gates

- G0 local JVM, 70 tests and 595 assertions with zero failures across boundary, command, composer, terminal and import closure. The optimized Chrome build completed with zero warnings.
- G1 Jupiter isolated checkout `~/ci/datomworld-d2-g1.8RN539/checkout` for `dao.nao`, `dao.postgraphics` and `yang.postgraphics`. JVM 789 tests and 58,783 assertions passed. Dart 804 tests passed. The repaired Node setup ran 863 tests and 59,265 assertions. Its one failure was the existing P1 Chrome readback test because Jupiter lacks the Chrome executable. The remaining Jupiter Node tests passed. The P1 browser test passed on the local Chrome rerun alongside the D2 Node regressions, 70 tests and 606 assertions total. Both tests of the final portable terminal namespace also passed in the targeted Jupiter Dart rerun.
- Chez Jolt focused D1 boundary, command and composer verification passed 67 tests and 554 assertions. After the portable namespace adjustment, the terminal correlation suite passed 2 tests and 13 assertions on Jolt.
- G2 selection returned exit 2 because the demo tasks and browser build add wide changes to `bb.edn` and `shadow-cljs.edn`. Full tri-host qualification remains open.
- Independent cross-family review, orchestrator demo rerun and owner sign-off remain open.

## Artifact pins

Run `bb demo:p2-chrome --headless` and `bb demo:p2-headless` from the worktree root. The smoke stream's canonical history is `:segment/blake3-f0de94f3c8c3918e7f43c9901f4aa5569ed4964b42eddddc62bb84fc7e9132c5`.

| Artifact | SHA-256 |
|---|---|
| `build/p2-chrome/smoke.edn` | `bdc22c5d457a9b92620d45e76696ef0317b8cf7e2e0aaae3c2e2806bcc5f0e94` |
| `build/p2-headless/smoke.edn` | `68d15950fc1352ba079d699fca14bdbc9a0089371cbc9aeed34fcdbe851907eb` |
| `build/p2-headless/media-inputs.edn` | `5b7abe381cb9d16ed74a523716efe5941d72e4af4e8c8376add69d69cc5716ce` |
| `build/p2-chrome/fox-body-walk-tick-7.png` | `75ebccbc0fd7b64853615e72fc5d2f1eefdf141e3c848f6c68073c057487838f` |
| `build/p2-chrome/fox-body-walk-tick-9.png` | `88b7f94d467072330b9e55b8d0d5b771f046f6ef44f16b220c106a8cd4ccf413` |
| `build/p2-chrome/nested-stencil.png` | `caf5cab428258e683c062dc0be9a92ae59ec6bc190e36c057867a8b1f13e10c0` |
| `build/p2-chrome/nv12-bt709-sdr-full.png` | `c18c8e955f3f29cdc14ad2735e71b155f335629dd56d4867c014c91a53aa298c` |
| `build/p2-chrome/p010-bt709-sdr-padded.png` | `881f0334af9e3006ee22baa0724c2a1f87640950ff92cebf7ec301b1afc4f360` |
| `build/p2-chrome/smoke.png` | `c39d3bfcdc1023a912f8b669e721bda4a36b4d7f0724c24703a69a3d520a6cf1` |
| `build/p2-chrome/yuv-3d-hud.png` | `5b3d76019ae1855e5ca7e26b50bcb0371893117118765294231c2963a22789db` |
| `build/p2-headless/fox-body-walk-tick-7.png` | `ed84c0ee9d6c0f0fb315f05790889305ecc07e3946b14bc7fc34d62cf2da91f5` |
| `build/p2-headless/fox-body-walk-tick-9.png` | `1f2db1f8d71021cd027c890134f09db0fde3d138f2e69e06c1543d34239506cb` |
| `build/p2-headless/nested-stencil.png` | `1e19719e1967adcec36514f5fa45a186c716c7fa14a305d5bd27a8072fb6bd6c` |
| `build/p2-headless/nv12-bt709-sdr-full.png` | `31e0154b7e3a90d134693db74195007a41b22d3ad078fbb20a2705642c68755a` |
| `build/p2-headless/p010-bt709-sdr-padded.png` | `7d490f5c1eddf909beb9a8ad5d0640b23dc3e827c5fd33487da72a0f8bd91438` |
| `build/p2-headless/yuv-3d-hud.png` | `4898a8287bab2544579e11b6d271aec9f51fe86d8c60b1bbc8133a34a67405d1` |
| `build/p2-admission/results/game-cljs-spin.edn` | `b59dc0bc7a1d5491880b2659a5823930db77563e3256b90e9a281a657e8b7d0c` |
| `build/p2-admission/results/sparse-cljs-spin.edn` | `4aa275ef690641fd10de53b3bf21b0c8efca85439a57dd40d512c0641c51e869` |
| `build/p2-w2/results.edn` | `b5e0e4e3d32529676392752a396329d5ef3d45352e7673458b50ef7c68a0c8c2` |
| `build/p2-w2/canonical.cbor` | `29f53382bf35b04fde92b5b658df8cfcd7223dcf6a35a4d4636399158f26830f` |
| `build/p2-w2/baseline.bin` | `a7844a1767e585f22ea112dbf81caf5ac1a599864852a0bafa0a24c06b0d15d8` |
| `build/p2-w2/pilot.log` | `392dedc78fd9e548a68519eca22e51792b9e828e48d4af617616c862cd662272` |
