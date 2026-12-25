# Task: Final Boundary 2 Symmetry — `earth_moon.cljs` Direct WebGPU via `dao.nao.wgpu`, Smoke Test Path, & Kondo Cleanup

You are continuing inside `/Users/sto/workspace/datomworld-earth-moon-effects` on branch `feat/earth-moon-web-flutter-effect-boundary` (already containing verified Boundary 1 + Boundary 2 native/Flutter Metal work).

## Goals (3 Small, Exact Tasks)
1. **Wire `src/cljs/datomworld/demo/earth_moon.cljs` directly to `dao.nao.wgpu` (`dao.nao.wgpu.web`) + `earth_moon_batch_core.cljc` when `navigator.gpu` is available**:
   - Check `(and (exists? js/navigator) (.-gpu js/navigator))` at mount/start time.
   - **WebGPU path (`navigator.gpu` present)**:
     - Mount a plain `<canvas>` element (reusing the same responsive style + `install-canvas!` listener/observer setup).
     - Open the GPU stream through **`dao.nao.wgpu/open-stream`** (NOT `dao.nao.wgpu.web/open-stream` directly!) with `{:identity :earth-moon :facts facts-writer :surfaces {:main canvas}}`.
     - Wait asynchronously for `:dao.nao.wgpu/ready` via the `facts-writer` before calling `earth_moon_batch_core/install-program!`, uploading textures, and presenting frames. Handle `:dao.nao.wgpu/lost` / `:refused` cleanly without throwing uncaught rejections, and close `stream/close!` cleanly on `:earth-moon/close` / unmount.
     - Convert loaded `js/Image` textures and the 2D ring `<canvas>` to RGBA bytes (`getImageData` via an offscreen 2D canvas) into `{:width w :height h :data-bytes uint8-array}` for `earth_moon_batch_core/textures!`.
     - Submit frames via `earth_moon_batch_core` (`configure!`, `put-depth!`, `install-program!`, `present-frame!`) using a browser callback/fact-driven `send` (no blocking spin!). Check how `dao.nao.wgpu.web` delivers `:dispatched`/`:submitted`/`:completed`/`:refused` facts and make sure `send` respects browser async completion without stalling the event loop or leaking pending state.
   - **Canvas2D fallback (`navigator.gpu` absent)**:
     - Keep `dao.postgraphics.web/postgraphics-widget` strictly as the fallback branch when WebGPU is unavailable (so non-WebGPU browsers and Node test preloads keep working cleanly).
   - Update `main-view` prose to accurately describe `earth-moon-session` (`dao.stream`) + `dao.nao.wgpu` (`dao.nao.wgpu.web` WebGPU, Canvas2D fallback when WebGPU is unavailable).
2. **Move `native_smoke_test.cljd` to the canonical test directory**:
   - Move `test/cljd/dao/nao/wgpu/native_smoke_test.cljd` → `test/dao/nao/wgpu/native_smoke_test.cljd` (matching `test/dao/postgraphics/flutter_cljd_test.cljd`) so `bb src/dev/cljd_agg.clj --only dao.nao.wgpu.native-smoke-test` works directly without any temporary `-Sdeps` override.
   - Remove the empty `test/cljd/` directory.
3. **Clean up unused-binding `kondo` warnings introduced by our files**:
   - Inspect `clj -M:kondo --lint` on our touched files (`src/cljc/dao/nao/wgpu.cljc`, `src/cljc/dao/nao/wgpu/boundary.cljc`, `src/cljc/datomworld/demo/earth_moon_batch_core.cljc`, `src/cljd/dao/nao/wgpu/native.cljd`, `src/cljd/datomworld/demo/earth_moon.cljd`, `src/cljs/datomworld/demo/earth_moon.cljs`, `src/jolt/datomworld/demo/earth_moon_batch.jolt`, `test/dao/nao/wgpu/native_smoke_test.cljd`) and fix all unused-binding / unused-form warnings in our own code cleanly (do not touch unrelated pre-existing files or formatting of untouched lines in `src/cljs/dao/postgraphics/web.cljs`).

## Hard Boundaries
- Do **NOT** modify `src/cljs/dao/nao/wgpu/web.cljs`, `src/jolt/dao/nao/wgpu/native.jolt`, `src/cljd/dao/postgraphics/flutter.cljd`, `native/`, `pubspec.yaml`, or `bb.edn`.
- Do **NOT** commit or push. Leave changes cleanly in the worktree for cross-family review.

## Required Verification (Run All & Report Exact Outputs)
1. `cljstyle check` on touched Clojure files (`src/cljc/datomworld/demo/earth_moon_batch_core.cljc`, `src/cljd/dao/nao/wgpu/native.cljd`, `src/cljd/datomworld/demo/earth_moon.cljd`, `src/cljs/datomworld/demo/earth_moon.cljs`, `src/jolt/datomworld/demo/earth_moon_batch.jolt`, `test/dao/nao/wgpu/native_smoke_test.cljd`) and `clj -M:kondo --lint` (confirm `0 errors` and report remaining warnings if any).
2. JVM: `clj -M:test -n dao.nao.wgpu.open-gpu-test -n dao.nao.wgpu.batch-abi-test -n dao.nao.wgpu.boundary-test -n datomworld.demo.earth-moon-session-test -n datomworld.demo.earth-moon-mac-test`
3. CLJS Node (with JDK 21 and `datomworld.demo.earth-moon` preloaded):
   `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(datomworld[.]demo[.]earth-moon-session|dao[.]nao[.]wgpu[.](open-gpu|web|boundary))-test$", :devtools {:preloads [datomworld.demo.earth-moon]}, :output-to "target/boundary2-final-tests.js"}'`
4. CLJD aggregate (WITHOUT any `-Sdeps` override! Unset proxy vars!):
   - Without dylib (verifies clean skip): `bb src/dev/cljd_agg.clj --only dao.nao.wgpu.open-gpu-test,dao.nao.wgpu.native-smoke-test,datomworld.demo.earth-moon-session-test,datomworld.demo.earth-moon-mac-test`
   - With prebuilt dylib (`JOLT_WGPU_LIBRARY="/Users/sto/workspace/datomworld/build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib"`): `bb src/dev/cljd_agg.clj --only dao.nao.wgpu.native-smoke-test`
5. Also note: check whether headless Chrome WebGPU (`demo/p2_server.mjs` style or quick Playwright/Chrome load) is worth checking OR honestly note if browser WebGPU execution wasn't run in this pass — never fabricate browser execution!
6. `git diff --check` and `git status -sb`.
7. Write concise findings to `/Users/sto/workspace/datomworld-earth-moon-effects/collab/dao-postgraphics/1798221246-engineer-web-direct-wgpu.findings.md`.
