Completed-GMT: 2026-12-11 09:05:28 GMT  
Completed-Local: 2026-12-11 16:05:28 Asia/Ho_Chi_Minh

Fixed all five round-4 items. The changes are unstaged and uncommitted on top of round 3.

1. **Bundle check.** `CHECK_BUNDLE=1` compares the rebuilt bundle and generated stamp with the existing files. A stamp mismatch prints a diff naming the affected entries and exits 1. Normal build mode still updates the stamp.
2. **Dash phase.** `dash-phase` coerces both arguments to doubles and rejects non-finite offsets and non-finite or non-positive periods. Added the portable `dash-phase-validates-period-and-uses-floating-point` test, including the largest signed 64-bit integer offset.
3. **Shared singular-transform predicate.** Replaced the native renderer’s private copy with the existing shared predicate at both call sites.
4. **Canvas2D parity.** Both painters skip near-singular transforms before issuing paint commands. Extended `screen-space-dashes-under-nonuniform-scale` with command checks for fills and transformed glyphs, a screen-space text control, and a Chrome pixel check.
5. **XR coverage.** Extended `unclipped-xr-eye-defaults-to-depth24plus` to verify that a missing depth view returns `-8` before any GPU effects.

### Verification

| Check | Actual result |
|---|---|
| `git diff --check` | Passed |
| `git diff --quiet -- native/; echo $?` | `0`. Comparison against `3746f1b0` also returned `0`. |
| `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` | `0` |
| Requested `cljstyle check` | Passed |
| Requested `clj -M:kondo --lint` | 0 errors, 4 baseline warnings |
| `bb test:sub:clj dao.postgraphics` | 14 namespaces, 329 tests, 52,926 assertions, 0 failures, 0 errors |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 399 tests, 53,437 assertions, 0 failures, 0 errors |
| Jolt dispatcher check | Exit 1. The sandbox reported `metal found no adapters`. |
| Jolt runner, nine requested namespaces | 258 tests, 52,561 assertions, 0 failures, 0 errors, 0 load failures |
| Headless Chrome | 48 tests, 296 assertions, all passed |
| `CHECK_BUNDLE=1 bin/compile-shaders.sh` | Exit 0 with both checksums unchanged. A stale stamp in a worktree-local copy exited 1, named `src/shaders/simple_mesh.vert`, and preserved both copied files. |

SHA-256 before and after the successful check:

- Bundle `06237a7f65dc3b3868ee710f083fd73e9ae27bf83c60fabbf9fc4a741eec92d2`
- Stamp `7d4cc2877696b224814c41dc9d0234fa93a69b8d00ef7a0c8dfbf438f83f80bb`

Dart execution remains with the orchestrator. The `:stencil-clip-post` check order and `.jolt/` were left untouched.

### Files changed in round 4

- `bin/compile-shaders.sh`
- `src/cljc/dao/postgraphics/path.cljc`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
- `src/cljs/dao/postgraphics/web/canvas.cljs`
- `test/dao/postgraphics/path_test.cljc`
- `test/dao/postgraphics/web/canvas_test.cljs`
- `test/dao/postgraphics/web/gpu_test.cljs`

---
Session-ID: codex thread 01a26314-55cd-7963-aa67-57ca83433e0f
Usage: {"input_tokens": 28733991, "cached_input_tokens": 28166272, "cache_write_input_tokens": 0, "output_tokens": 60739, "reasoning_output_tokens": 12610}
