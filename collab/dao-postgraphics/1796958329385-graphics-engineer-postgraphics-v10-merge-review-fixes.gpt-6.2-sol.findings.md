<!-- Promoted from the codex stdout log by the orchestrator. Role: graphics engineer (fixer). Model: gpt-6.2-sol. Thread: 01a26314-55cd-7963-aa67-57ca83433e0f. Subject: fixes for astra findings 1, 2, 4, 5, 6 on fix/postgraphics-v10-merge-review. -->
I’ll read the independent review and repository rules, then fix the five in-scope findings and run the requested verification.

The five fixes are in place. Jolt’s built-in `rem` also lost the phase at the review’s test offset, so the shared path code now computes the remainder with exact binary subtractions. I’ll verify the encoder commands and check actual pixels in Chrome.

Chrome passed the inside/outside pixel checks for the triangle, line, and fullscreen post draw, plus the horizontal and vertical Canvas2D dash checks. The JVM lane passed all 324 tests. The Node and Jolt lanes are still running.

Completed-GMT: 2026-12-11 03:18:51 GMT  
Completed-Local: 2026-12-11 10:18:51 Asia/Ho_Chi_Minh

Fixed findings 1, 2, 4, 5, and 6. The edits are unstaged and uncommitted on `fix/postgraphics-v10-merge-review`.

| Finding | Fix and regression coverage |
|---|---|
| **1 — WebGPU stencil draws** | Mesh, line, and fullscreen post encoders keep the dispatched stencil mode and set the active stencil reference. Removed the lowering guard that blocked clipped post draws. Added command-stream assertions and Chrome pixel readback inside and outside the clip for all three draw types. [draw.cljs](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljs/dao/postgraphics/web/gpu/draw.cljs:380) · [lowering.cljc](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljc/dao/postgraphics/lowering.cljc:1273) · [tests](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/dao/postgraphics/web/gpu_test.cljs:1085) |
| **2 — XR attachments** | The built-in presenter requests `depth24plus-stencil8` and reports the actual texture format. Preflight rejects clipped eyes with a missing format, a depth-only format, or a missing depth view before encoding either eye. Added tests for the presenter contract, successful stereo submission, and zero GPU effects on refusal. [xr.cljs](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljs/dao/postgraphics/web/xr.cljs:255) · [gpu.cljs](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljs/dao/postgraphics/web/gpu.cljs:143) · [test](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/dao/postgraphics/web/gpu_test.cljs:1154) |
| **4 — Atlas ascent** | A supplied ascent must be finite before normalization. Added rejection tests for a string and NaN. [validation.cljc](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljc/dao/postgraphics/validation.cljc:196) · [test](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/dao/postgraphics/font_test.cljc:92) |
| **5 — Canvas2D screen-space strokes** | Canvas2D transforms the path before applying stroke width, dash lengths, and offset in pixels. Added command and pixel checks for horizontal and vertical strokes under scale `[2 1]`. [canvas.cljs](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljs/dao/postgraphics/web/canvas.cljs:209) · [test](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/dao/postgraphics/web/canvas_test.cljs:449) |
| **6 — Large dash offsets** | Computes the floating-point remainder with exact binary subtractions, then normalizes negative remainders. Added shared assertions for the first visible intervals at `1.0e20` and `-1.0e20`. [path.cljc](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljc/dao/postgraphics/path.cljc:636) · [test](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/dao/postgraphics/path_test.cljc:341) |

The [v10 spec](/Users/sto/workspace/wt-postgraphics-v10-mergefix/docs/design/dao.postgraphics.v10.md:182) now describes dash normalization, Canvas2D screen-space stroke units, stencil coverage and XR attachment requirements, and finite atlas ascent.

| Verification | Result |
|---|---|
| `git diff --check`, `cljstyle fix` on edited source and test files, `cljstyle check` on postgraphics source and test directories | Passed |
| `clj -M:kondo --lint` | CLJ/CLJS scope had 0 errors and 4 warnings. Including ClojureDart source yielded 10 errors and 7 warnings. All 10 errors matched the baseline from `HEAD`. |
| `bb test:sub:clj dao.postgraphics` | 324 tests, 52,897 assertions, 0 failures, 0 errors |
| `bb test:sub:cljs dao.postgraphics` | 392 tests, 53,386 assertions, 0 failures, 0 errors |
| `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj` with the requested nine namespaces and layout-2 library | 253 tests, 52,532 assertions, 0 failures, 0 errors, 0 load failures |
| Headless Chrome, WebGPU and Canvas2D test namespaces | 46 tests, 270 assertions, 0 failures, 0 errors |

Finding 3 remains on hold for the Architect. Dart tests were skipped as requested. Independent reviewer confirmation is pending. The supplied branch was at `3746f1b0`, a documentation-only commit directly above `3932e691`. Jolt generated an extra cache entry during verification. I moved it out of the worktree, and the tracked cache entry is unchanged.
