<!-- Promoted from the codex stdout log by the orchestrator. Role: graphics engineer (fixer). Model: gpt-6.2-sol. Thread: 01a26314-55cd-7963-aa67-57ca83433e0f. Subject: round 3 on fix/postgraphics-v10-merge-review@4148cad9. -->
I’ll read the review and adjudication, then make the six targeted fixes. I’ll verify that the native sources and the rebuilt bundle stay byte-identical.

The shader rebuild matched the existing bundle byte for byte, and all four stamp entries verified. Headless Chrome passed 48 tests, including the large dash offsets, singular-transform pixels, and clipped WebGPU post draw.

Completed-GMT: 2026-12-11 04:25:10 GMT  
Completed-Local: 2026-12-11 11:25:10 Asia/Ho_Chi_Minh

Completed all six round-3 items. The edits are unstaged and uncommitted. `native/` matches `3746f1b0`, and the shader bundle matches `4148cad9` byte for byte.

| Item | Resolution and regression coverage |
|---|---|
| 1. Stencil-clipped post draws | Added `:stencil-clip-post`. Only browser WebGPU advertises it, and only explicit `true` enables it. `stencil-clipped-post-requires-explicit-capability` covers absent and false flags on layout 2, explicit opt-in, and unchanged admission for unclipped post draws. v10 §4.3 documents the native wire-format conflict. |
| 2. Bundle freshness | The build script generates the stamp after a successful compile. It hashes both sources, the JSON spec, and the bundle. Including the spec serves the freshness check because it maps entry names to source files. `.gitattributes` pins LF for the four text files and marks the bundle binary. `flutter-mesh-bundle-source-stamp-is-current` resolves paths through the Dart package URI and accepts CRLF in the stamp. A standalone Dart smoke check verified all four hashes from a subdirectory with both LF and CRLF stamps. |
| 3. XR preflight | Moved attachment preflight into `:ready`, before command encoder creation. Kept the `depth24plus` default for unclipped passes and documented it in the provider options. A null depth texture now reaches preflight and returns `-8`. Added `xr-eye-preflight-waits-for-webgpu-readiness` and `unclipped-xr-eye-defaults-to-depth24plus`, and extended `native-xr-eye-depth-stencil-contract`. |
| 4. Canvas2D strokes | Singular transforms elide strokes, and Canvas2D uses the shared dash phase before setting `lineDashOffset`. Extended `screen-space-dashes-under-nonuniform-scale` with command and pixel cases for a singular transform and offsets `1.0e20` and `1.0e39`. |
| 5. Infinite dash offsets | Dash phase validation rejects both infinities before remainder calculation. Added `direct-stroke-expansion-refuses-infinite-dash-offsets`, which passed on JVM, CLJS, and Jolt. |
| 6. Depth-remap citations | Corrected the WebGPU vertex shader citation and described the native probe as a colour-based depth-ordering check. |

### Verification

| Command or check | Actual result |
|---|---|
| `git diff --check` | Passed |
| `git diff --quiet -- native/; echo $?` | `0` |
| `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` | `0` |
| Requested `cljstyle check` | Passed |
| Requested `clj -M:kondo --lint` | 0 errors, 4 baseline warnings, exit 2 |
| `bb test:sub:clj dao.postgraphics` | 14 namespaces, 328 tests, 52,914 assertions, 0 failures, 0 errors |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 398 tests, 53,421 assertions, 0 failures, 0 errors |
| Jolt dispatcher check | Exit 1 with `metal found no adapters` in the sandbox |
| Jolt runner, nine requested namespaces | 257 tests, 52,549 assertions, 0 failures, 0 errors, 0 load failures |
| `CHECK_BUNDLE=1` with `bin/compile-shaders.sh` | Rebuilt candidate matched the existing bundle. All four stamp entries verified. |
| Headless Chrome | 48 tests, 291 assertions, all passed |

Chrome ran the Shadow browser build for the WebGPU and Canvas2D test namespaces with this command, using a worktree-local profile.

```sh
verification="$PWD/build/phase5-round3-verification"
"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" \
  --headless --user-data-dir="$verification/chrome-profile" \
  --disable-crash-reporter --enable-unsafe-webgpu --virtual-time-budget=15000 \
  --dump-dom "file://$verification/chrome-tests/index.html"
```

### Changed files

- Build and spec — `.gitattributes`, `bin/compile-shaders.sh`, `assets/shaders/simple_mesh.shaderbundle.sha256`, `docs/design/dao.postgraphics.v10.md`
- Shared rendering — `src/cljc/dao/postgraphics/{math,path,wgpu_renderer}.cljc`
- Browser rendering — `src/cljs/dao/postgraphics/web/{canvas,gpu,xr}.cljs`, `src/cljs/dao/postgraphics/web/gpu/draw.cljs`
- Tests — `test/dao/postgraphics/{flutter_test.cljd,path_test.cljc,wgpu_renderer_test.cljc}`, `test/dao/postgraphics/web/{canvas_test,gpu_test}.cljs`

The two pre-existing untracked `.jolt/` cache entries were left alone. The Dart lane and the macOS Flutter-GPU demo run stayed with the orchestrator.
