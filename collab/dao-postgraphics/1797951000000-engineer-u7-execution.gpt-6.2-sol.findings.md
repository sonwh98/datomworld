# U7 execution held at the Mac pixel guard

Branch `feat/u7-retirement` started at `c237f7d6697238aa76cf4a5f6bf7e9895c26ab7f`. Owner ratification covers the seven owner deletions. The exact pixel stop condition fired during the first driver rewrite, before changing transport. Keep the baseline. This WIP is unsuitable for cutover.

## Mac evidence

Built with `bb build:jolt-wgpu`, the CMake jolt-file wrapper and `bb assets:earth-moon-rgba`. Ran `bb demo:earth-moon-mac --frames 3 --auto-close` on Darwin arm64. The initial procedural fixture gave 29.171492204899778 for lit red. Real textures are required for this comparison. The first real run was fully occluded but had the same readback as the following visible run.

Original driver with Homebrew Jolt

```
LAYOUT PASS actual= 1
EARTH_MOON_DUMPS gpu=/tmp/earth-moon-gpu-tick0.ppm cpu=/tmp/earth-moon-cpu-tick0.ppm
EARTH_MOON_READBACK tick=0 lit=[28.971046770601337 38.32739420935412 56.84409799554566] shadow=[1.5217391304347827 6.978260869565218 19.934782608695652] hemisphere=PASS texture-tint=PASS
EARTH_MOON_MAC frames=3 presented=3 skipped=0 occluded=0 avg-present-ms=100.33333333333333 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
```

Homebrew Jolt lacked the two-argument `jolt.ffi/find-symbol` for the Yang dependency. Both runs below used the verified Chez fork at `45fe5194b76c25bb94175b9eb3bff122916c82a8`.

Trial in `demo/earth_moon_mac.jolt` and `src/cljc/datomworld/demo/earth_moon_mac.cljc` replaced the native mesh source and substitutions with `yang.postgraphics.wgpu.shaders.mesh/emit` using `:image :srgb-unorm` for the plain texture and `:target :srgb-unorm` for formats 1 and 2, `:srgb-target` otherwise. The lighting flag remained in the packed block. Layout 1, geometry, uploads and oracle were unchanged.

```
LAYOUT PASS actual= 1
EARTH_MOON_DUMPS gpu=/tmp/earth-moon-gpu-tick0.ppm cpu=/tmp/earth-moon-cpu-tick0.ppm
EARTH_MOON_READBACK tick=0 lit=[27.356347438752785 37.10022271714922 56.84632516703786] shadow=[1.5217391304347827 6.978260869565218 19.934782608695652] hemisphere=PASS texture-tint=PASS
EARTH_MOON_MAC frames=3 presented=3 skipped=0 occluded=0 avg-present-ms=251.33333333333334 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
```

Restored driver on the same pinned runtime

```
LAYOUT PASS actual= 1
EARTH_MOON_DUMPS gpu=/tmp/earth-moon-gpu-tick0.ppm cpu=/tmp/earth-moon-cpu-tick0.ppm
EARTH_MOON_READBACK tick=0 lit=[28.971046770601337 38.32739420935412 56.84409799554566] shadow=[1.5217391304347827 6.978260869565218 19.934782608695652] hemisphere=PASS texture-tint=PASS
EARTH_MOON_MAC frames=3 presented=1 skipped=2 occluded=2 avg-present-ms=15042.0 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
```

All three lit channels changed despite the built-in PASS verdict. Shadow matched exactly. Comparing the 800×600 GPU P3 PPMs found 23,101 different pixels and a maximum absolute channel delta of 9. The original and restored files both hashed to `f761703cde01b2db31555572cac5e7125cb6c7683189cdf458954377aaa46b41` (SHA-256). Trial hash was `42d4481901e9467e0908eac97988291388b42bd316cd30dba92ed7721edb8414`.

The frozen shader decodes the product of sampled and vertex RGB. Yang decodes separately before multiplying and also changes the transfer implementation. The controlled trial isolates the shader change but does not attribute the delta to one expression. Resolving these semantics requires a decision before cutover. No thresholds, shaders or §9 criteria were modified in the retained work.

## Retained changes and gates

- `d507eca3` moved the SDL event readers to `dao.sdl3.events` with only `dao.host.bytes` as a project dependency. A new independent byte fixture checks timestamp, signed dimensions, motion, buttons and DPI. The Mac trial was reverted. No command transport migration was retained.
- Zero of 21 delete, 3 test-delete and 7 owner-delete paths removed. All five native WGSL files and the old decoder remain reachable. One of 28 rewrites retained. Zero of 15 test migrations applied. The manifest has an empty `test_replacements` map and per-file evidence notes.
- JVM stage, flow, pipe, seq, SDL events, Earth/Moon Mac, window resize and windowed skip suites passed 99 tests and 884 assertions. `clj -M demo/postgraphics_input_check.cljc` passed including SDL extraction and stubbed driver checks. These checks ran during the trial.
- `clj ./bin/analyze-deps.clj` reported one self-edge in unchanged `dao.stream.flow` from its CLJS require-macros. No new cycle. The restored graph shows SDL events depending only on host bytes and Mac still depending on the old binary module.
- `bb test:cljs` compiled the Node REPL (278 files, zero warnings) and launched the compiled test bundle. The run began before the new SDL fixture was added. At the hold checkpoint it had reached `dao.space.query.published-bounded-test` without a reported failure. No full Node suite pass claimed.
- No ANTLR or Latte sources changed. Full retirement rebuild, migrated peer tests, shader removal and old-wire closure remain open.
- `python3 tools/u7-retirement-audit.py --audit c237f7d66 d507eca3` verified both baseline pow inventories and refused all 31 remaining paths before LOC reporting. The dry run projected 12,746 gross deleted lines and one binary. Actual changed-file LOC counted independently for this code range was 62 before and 114 after (+52, 70 insertions and 18 deletions, excluding this report). No retirement savings claimed.

## Additional review inventory

The execution-time search included namespace references, legacy flags, native exports, shader paths and bundle names outside manifest rows. These are candidate references, including probes and benchmark baselines. Each still needs individual disposition.

```
bench/postgraphics/p0_game.cljc
bench/postgraphics/p0_sparse.cljc
bench/postgraphics/p0_w2.cljc
bench/postgraphics/p2_w2.cljc
demo/earth_moon_android.jolt
demo/earth_moon_ios.jolt
demo/earth_moon_mac.jolt
demo/postgraphics_input.cljc
demo/postgraphics_input.jolt
demo/postgraphics_input_check.cljc
demo/postgraphics_mac.jolt
native/jolt-wgpu/probes/w0a_capability_matrix.rs
native/jolt-wgpu/probes/win32_demo.rs
src/cljc/datomworld/demo/earth_moon_mac.cljc
src/cljd/datomworld/demo/earth_moon.cljd
src/cljd/datomworld/demo/solar_system.cljd
src/cljd/datomworld/demo/voxel.cljd
src/cljs/datomworld/demo/solar_system.cljs
src/dev/jolt_j2_lane.clj
test/dao/gui/interaction_test.cljc
test/dao/host/number_jolt_test.jolt
test/datomworld/demo/earth_moon_mac_test.cljc
test/datomworld/demo/window_resize_test.clj
test/datomworld/demo/windowed_skip_test.clj
tools/chez-android/live-encode.clj
tools/chez-ios-sim/registration.c
tools/chez-ios-sim/runtime-gates.ss
tools/earth-moon-android/render.clj
tools/earth-moon-app/build.sh
tools/earth-moon-app/encode.clj
tools/earth-moon-app/main.c
tools/earth-moon-ios-app/probe.clj
tools/earth-moon-ios-app/probe.sh
tools/earth-moon-ios-app/toolchain.sh
tools/earth-moon-ios/build.sh
tools/earth-moon-ios/main.c
tools/earth-moon-launcher-app/build.sh
tools/earth-moon-launcher-app/native/jolt_wgpu_abi.h
tools/earth-moon-launcher-app/native/relay_protocol.h
tools/earth-moon-launcher-app/native/relay_stub.c
tools/earth-moon-linux/render.clj
tools/earth-moon-windows/render.clj
tools/earth-moon-windows/run.ps1
tools/jolt-wgpu-build.sh
```
