| # | Status | Fix on the working tree | Test that pins the finding |
|---|---|---|---|
| 1 | CLOSED | `web/gpu/draw.cljs:386,428,457,565` carries the dispatched plan into the mesh, line and post pipelines and sets the active stencil reference. `wgpu_renderer.cljc:72` gates clipped post draws. | `clipped-triangle-line-and-post-encode-stencil-state`, `clipped-triangle-line-and-post-pixels`, `stencil-clipped-post-requires-explicit-capability` |
| 2 | CLOSED | `web/xr.cljs:255,267` requests a stencil-capable layer and reports the texture’s actual format. `web/gpu.cljs:156,351` checks every required eye inside `:ready`, before creating the encoder. | `native-xr-eye-depth-stencil-contract`, `unclipped-xr-eye-defaults-to-depth24plus`, `xr-eye-preflight-waits-for-webgpu-readiness` |
| 3 | CLOSED | `lowering.cljc:566` skips validation only for an identical snapshot. `lowering.cljc:882` allocates the memo per validation call. | `atlas-validation-is-scoped-to-the-snapshot-object`, `repeated-text-draws-reuse-atlas-validation` |
| 4 | CLOSED | `validation.cljc:196` requires a supplied `:atlas/ascent` to be finite. | `atlas-ascent-must-be-finite` |
| 5 | CLOSED | `web/canvas.cljs:210` resets the transform after constructing a screen-space path and before applying the pen, dash lengths and phase. | `screen-space-dashes-under-nonuniform-scale` checks horizontal and vertical strokes, including browser pixels. |
| 6 | CLOSED | `path.cljc:636,652,687` reduces the finite offset by descending binary multiples of the period. | `large-dash-offset-preserves-first-visible-interval` checks both signs. `dash-phase-validates-period-and-uses-floating-point` covers argument validation and coercion. |

### New findings

- **MAJOR — An overflowing dash period passes frame validation and can fail after Canvas has painted.** `validation.cljc:103` accepts `[1.0e308 1.0e308]` because both entries are finite and their infinite sum passes the minimum-period check. `web/canvas.cljs:448` blits the frame before painting overlays. The stroke then reaches `web/canvas.cljs:227`, where `dash-phase` rejects the sum. This can leave earlier draws visible and bypass the matching context restore at `web/canvas.cljs:336`. Require the effective period, including odd-pattern doubling, to be finite in `check-dash-pattern!`. Pin rejection at frame validation for both even and odd overflow cases.
- **MAJOR — Canvas can paint one image for zero instances.** `wgpu_renderer.cljc:100` treats `:instances []` as requiring no instancing capability. `web/canvas.cljs:265` likewise passes it through, then the image branch at `web/canvas.cljs:307` paints the resource once. WebGPU elides that draw at `web/gpu/draw.cljs:53`, and `wgpu_renderer_test.cljc:3253` explicitly identifies it as a valid no-op. This is an existing discrepancy in the painter touched by the fix. Elide an explicitly empty instance vector before painting and pin it with a visible image or placeholder on Canvas.
- **MAJOR — A near-singular stencil clip can expose pixels on Canvas.** `web/canvas.cljs:160` transforms and traces the clip even when `web/gpu/draw.cljs:204` emits zero stencil vertices for the same clip matrix. For example, an oriented rectangle of width `4.0e13` under X scale `1.0e-13` still covers four screen pixels. Screen-space text inside that clip has no glyph model matrix (`lowering.cljc:1946`), so the new painter guard does not elide it. Canvas can show text where WebGPU masks the whole draw. Intersect the Canvas clip with an empty path for a singular clip matrix and test a visible draw with an independent model matrix.
- **MINOR — XR preflight accepts an eye target missing its color view.** `web/gpu.cljs:154` checks the target and depth attachment, but a custom provider can supply a valid `:depth-view` and omit `:view`. `web/gpu.cljs:283` then opens a pass with zero color attachments, and `web/gpu/draw.cljs:561` skips ordinary 2D color draws. Reject a missing `:view` for a default XR eye during preflight. Extend the right-eye test to assert rejection before encoder creation.

### Remaining checks

- I found no in-tree host wrongly refused by the capability change. The browser widget merges WebGPU’s advertised flag with device facts. Direct WebGPU submission uses the same flag. Canvas, Flutter and the shared command renderer have no implementation requiring the opt-in. A nil map still passes the shortcut for other draws.
- The atlas volatile is local to one synchronous validation traversal. Concurrent validations have separate memos. It retains at most one entry per distinct snapshot in that call. Identity lookup is linear, so a frame with *n* distinct snapshots takes up to quadratic lookup work.
- For finite binary64 operands, even the smallest positive subnormal and largest finite offset require at most 2,098 doublings. Overflow of the last doubled divisor terminates the loop. I found no regression in the remainder itself and no test pairing those two extremes.
- In `bin/compile-shaders.sh:48`, a bundle mismatch exits before the bundle move. At line 63, a stale or missing stamp exits before the stamp move. Check-mode success also bypasses both moves. The exit trap at line 37 removes the temporary directory on either mismatch and on success. I independently matched all four recorded SHA-256 values.

**Verdict — CHANGES REQUESTED** for merging into `master`. All six original findings are closed. The dash-period validation hole permits partial presentation, and the two Canvas elision discrepancies produce visible differences on valid frames.

This was a read-only source review against `3932e691`. I ran no suite or shader compiler and did not independently observe the in-flight reruns, Dart on the latest changes, or an XR hardware run.

---
Session-ID: codex thread 01a2645d-c97e-7693-9571-f3d99cbc7239
Usage: {"input_tokens": 406852, "cached_input_tokens": 352896, "cache_write_input_tokens": 0, "output_tokens": 2942, "reasoning_output_tokens": 108}
