# Task: Final Earth/Moon Boundary 2 Symmetry — Web Primary `dao.nao.wgpu`, Delete Obsolete `earth_moon_runner.cljc`, Smoke Test Path & Kondo Cleanup

You are continuing inside `/Users/sto/workspace/datomworld-earth-moon-effects` on branch `feat/earth-moon-web-flutter-effect-boundary` (already containing verified Boundary 1 + Boundary 2 native/Flutter Metal work).

## User-Approved Scope (3 Exact Tasks)

### Task 1 — Make `dao.nao.wgpu` Primary on Web (`src/cljs/datomworld/demo/earth_moon.cljs`)
- Keep `dao.postgraphics.web/postgraphics-widget` strictly as the **no-WebGPU Canvas2D fallback** when `(and (exists? js/navigator) (.-gpu js/navigator))` is falsy.
- When `navigator.gpu` **is** present:
  - Mount a plain `<canvas>` element (same responsive frame styling + `install-canvas!` listener/`ResizeObserver` setup).
  - Open the GPU stream through **`dao.nao.wgpu/open-stream`** (NOT `dao.nao.wgpu.web/open-stream` directly) with `{:identity :earth-moon :facts facts-writer :surfaces {:main canvas}}`.
  - Wait asynchronously for `:dao.nao.wgpu/ready` via `facts-writer` before calling `earth_moon_batch_core/install-program!`, uploading textures, and presenting frames. Handle `:dao.nao.wgpu/lost` / `:refused` cleanly without uncaught rejections, and close `stream/close!` cleanly on `:earth-moon/close` / unmount.
  - Convert loaded `js/Image` textures and the 2D ring `<canvas>` to RGBA bytes (`getImageData` via an offscreen 2D canvas) into `{:width w :height h :data-bytes uint8-array}` for `earth_moon_batch_core/textures!`.
  - Submit frames via `earth_moon_batch_core` (`configure!`, `put-depth!`, `install-program!`, `present-frame!`) using a browser callback/fact-driven `send` (no blocking spin!). Check how `dao.nao.wgpu.web` delivers `:dispatched`/`:submitted`/`:completed`/`:refused` facts and make sure `send` does not stall the browser event loop or leak pending state.
  - Update `main-view` prose to accurately describe `earth-moon-session` (`dao.stream`) + `dao.nao.wgpu` (`dao.nao.wgpu.web` WebGPU primary, Canvas2D fallback when WebGPU is unavailable).

### Task 2 — Delete Obsolete `src/cljc/datomworld/demo/earth_moon_runner.cljc`
- Move pure `ring-darkness` (and its tiny `abs-d` helper) into `src/cljc/datomworld/demo/earth_moon_scene.cljc`.
- Update `src/cljc/datomworld/demo/earth_moon_mac.cljc`, `src/cljs/datomworld/demo/earth_moon.cljs`, and `src/cljd/datomworld/demo/earth_moon.cljd` to call `scene/ring-darkness` and remove **all** `earth-moon-runner` requires.
- Update `test/datomworld/demo/earth_moon_input_test.cljc` to remove its `earth-moon-runner` require/references while preserving equivalent input coverage directly against `earth-moon-input` / `earth-moon-session`.
- Delete `src/cljc/datomworld/demo/earth_moon_runner.cljc` and verify `git grep earth-moon-runner src/ test/ demo/` returns **0 hits**.

### Task 3 — Move `native_smoke_test.cljd` & Clean `kondo` Warnings
- Move `test/cljd/dao/nao/wgpu/native_smoke_test.cljd` → `test/dao/nao/wgpu/native_smoke_test.cljd` (matching `test/dao/postgraphics/flutter_cljd_test.cljd`) so `bb src/dev/cljd_agg.clj --only dao.nao.wgpu.native-smoke-test` works directly without any temporary `-Sdeps` override; remove the empty `test/cljd/` directory.
- Inspect `clj -M:kondo --lint` on all touched Clojure files and clean up unused-binding / unused-form warnings in our own files (do NOT reformat untouched lines in `src/cljs/dao/postgraphics/web.cljs`).

## Hard Boundaries
- Keep `dao.postgraphics.web` and `dao.postgraphics.flutter` intact (needed for no-WGPU fallback and other demos/tests).
- Do **NOT** modify `src/cljs/dao/nao/wgpu/web.cljs`, `src/jolt/dao/nao/wgpu/native.jolt`, `src/cljd/dao/postgraphics/flutter.cljd`, `native/`, `pubspec.yaml`, or `bb.edn`.
- Do **NOT** commit or push. Leave changes cleanly in the worktree for cross-family review.

## Required Verification (Run All & Report Exact Outputs)
1. `git grep earth-moon-runner src/ test/ demo/` (must return 0 hits).
2. `cljstyle check` on touched Clojure files (excluding `src/cljs/dao/postgraphics/web.cljs` pre-existing layout) and `clj -M:kondo --lint` (confirm `0 errors` and report remaining warnings).
3. JVM:
   `clj -M:test -n dao.nao.wgpu.open-gpu-test -n dao.nao.wgpu.batch-abi-test -n dao.nao.wgpu.boundary-test -n datomworld.demo.earth-moon-session-test -n datomworld.demo.earth-moon-input-test -n datomworld.demo.earth-moon-scene-test -n datomworld.demo.earth-moon-mac-test`
4. CLJS Node (with JDK 21 and `datomworld.demo.earth-moon` preloaded):
   `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(datomworld[.]demo[.]earth-moon-(session|input|scene)|dao[.]nao[.]wgpu[.](open-gpu|web|boundary))-test$", :devtools {:preloads [datomworld.demo.earth-moon]}, :output-to "target/boundary2-final-tests.js"}'`
5. CLJD aggregate (WITHOUT any `-Sdeps` override! Unset proxy vars!):
   - Without dylib (clean skip):
     `bb src/dev/cljd_agg.clj --only dao.nao.wgpu.open-gpu-test,dao.nao.wgpu.native-smoke-test,datomworld.demo.earth-moon-session-test,datomworld.demo.earth-moon-input-test,datomworld.demo.earth-moon-scene-test,datomworld.demo.earth-moon-mac-test`
   - With prebuilt dylib (`JOLT_WGPU_LIBRARY="/Users/sto/workspace/datomworld/build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib"`):
     `bb src/dev/cljd_agg.clj --only dao.nao.wgpu.native-smoke-test`
6. CLJD demo compile + Dart analysis:
   - `clj -M:clojuredart:cljd compile --offline datomworld.demo.earth-moon`
   - `dart --suppress-analytics analyze --no-fatal-warnings lib/cljd-out/datomworld/demo/earth-moon.dart`
7. `git diff --check` and `git status -sb`.
8. Write concise findings to `/Users/sto/workspace/datomworld-earth-moon-effects/collab/dao-postgraphics/1798221609-engineer-web-wgpu-and-runner-delete.findings.md`. Be explicit if live browser WebGPU rendering was not executed (never fabricate browser test results).
