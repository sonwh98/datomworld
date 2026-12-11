Completed-GMT: 2026-12-11 09:46:46 GMT  
Completed-Local: 2026-12-11 16:46:46 Asia/Ho_Chi_Minh

Canvas2D now checks the identified refusal conditions before `putImageData`. The shared validators are unchanged.

| Refusal | Preflight and regression coverage |
|---|---|
| Invalid dash period or offset | Kept the pattern validator and added the finite-offset check before painting. Added `submit-software-refuses-invalid-dash-offset-before-blitting`. |
| Non-affine draw or stencil-clip matrix | Runs the existing affine checks before painting. Added `submit-software-refuses-projective-overlay-matrices-before-blitting`, covering a 2D draw, transformed text, and a clip on a visible draw. |
| Non-empty instances or `:draw/mesh-2d` | `renderer/frame-supported?` already refuses non-empty instances and mesh draws with the usual top-level kind. Moved the nested-op mesh fallback into preflight for direct submissions. Added `submit-software-refuses-direct-mesh-2d-before-blitting` and extended the existing capability test. |
| Negative circle radius | Preflight catches a finite negative radius before Canvas’s `arc` can throw. Added `submit-software-refuses-negative-circle-radius-before-blitting`. |

The regression tests assert the refusal reason and an unchanged canvas call log.

| Verification | Actual result |
|---|---|
| `git diff --check` | Passed |
| `git diff --quiet -- native/; echo $?` | `0`. Comparison against `3746f1b0` also returned `0`. |
| `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` | `0` |
| `git status --short` | Same file inventory. A concurrent design-document edit appeared during verification and was left in place. |
| Requested `cljstyle check` | Passed |
| Requested `clj -M:kondo --lint` | 0 errors, 4 baseline warnings |
| `bb test:sub:clj dao.postgraphics` | 14 namespaces, 330 tests, 52,930 assertions, 0 failures, 0 errors |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 405 tests, 53,465 assertions, 0 failures, 0 errors |
| Headless Chrome, both browser test namespaces | 53 tests, 322 assertions, all passed |

Dart execution remains with the orchestrator.

**Files changed in round 7**

- [src/cljs/dao/postgraphics/web/canvas.cljs](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljs/dao/postgraphics/web/canvas.cljs:406)
- [test/dao/postgraphics/web/canvas_test.cljs](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/dao/postgraphics/web/canvas_test.cljs:464)

---
Session-ID: codex thread 01a26314-55cd-7963-aa67-57ca83433e0f
Usage: {"input_tokens": 55267055, "cached_input_tokens": 54321024, "cache_write_input_tokens": 0, "output_tokens": 85026, "reasoning_output_tokens": 20140}
