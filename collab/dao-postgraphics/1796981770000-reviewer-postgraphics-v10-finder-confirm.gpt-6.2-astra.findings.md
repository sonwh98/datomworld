| Finding | Status | Fix and pinning test |
|---|---|---|
| A · Dash period overflow | **CLOSED** | `validation.cljc:104` sums the effective pattern in caller order and rejects overflow. Both production `dash-phase` callers are safe from **period overflow**. Direct stroke expansion validates at `path.cljc:669` before the call at `:687`. Canvas preflights at `web/canvas.cljs:418` before the blit at `:453`. A directly supplied lowered frame can still throw after the blit for an invalid **offset**, as detailed below. Pinned by `dash-period-overflow-is-rejected-at-frame-validation` for even and odd patterns and `submit-software-refuses-overflowing-dash-period-before-blitting` for direct submission. |
| B · Zero instances | **CLOSED** | `web/canvas.cljs:267` elides an explicitly empty instance vector before painting. An ordinary image with no `:instances` key still reaches the painter. `screen-space-dashes-under-nonuniform-scale` checks both the absence of a placeholder paint call and the pixel inside its rectangle. |
| C · Near-singular clip | **CLOSED** | `web/canvas.cljs:166` begins a fresh path, then clips to that empty path when the clip matrix meets the shared singularity threshold. `screen-space-dashes-under-nonuniform-scale` pops the transform before drawing a visible fill, so the call trace and pixel assertion specifically exercise the **clip’s** matrix. |
| D · Missing XR color view | **CLOSED** | `web/gpu.cljs:162` rejects a missing `:view`. The eager eye preflight at `web/gpu.cljs:355` precedes encoder creation. `unclipped-xr-eye-defaults-to-depth24plus` removes each attachment from the right eye in turn and checks for `-8`, `:right`, and an unchanged GPU log. |

### New finding

**MAJOR — A directly submitted dashed stroke can still reject after Canvas has blitted.** The round-5 preflight at `web/canvas.cljs:418` checks only `:stroke-dash`. Give the direct-submission test’s lowered stroke `:stroke-dash [1 2]` and `:stroke-dash-offset ##Inf`. It passes preflight, reaches `putImageData` at `web/canvas.cljs:453`, then calls `dash-phase` at `web/canvas.cljs:230`. The finite-offset guard at `path.cljc:657` throws after the canvas has changed and before the painter restores its context. Normal frame lowering already rejects this input at `lowering.cljc:461`.

**Stop-rule classification — merge-gating regression from rounds 1–5.** At `3932e691` Canvas assigned the scaled offset directly. The merge-gate fixes introduced the throwing normalization call during painting. Reuse the finite-offset check in Canvas preflight and extend `submit-software-refuses-overflowing-dash-period-before-blitting` with a valid pattern and infinite offset. Its existing empty-call-log assertion would catch the current failure.

### Verdict

**CHANGES REQUESTED** for merging into `master`. All four round-5 findings are closed. The remaining change is to reject the invalid offset before direct Canvas submission alters the frame.

I traced the failure from source and relied on the supplied suite results, including the final Dart run. I did not execute the counterexample or rerun suites.

---
Session-ID: codex thread 01a2645d-c97e-7693-9571-f3d99cbc7239
Usage: {"input_tokens": 709098, "cached_input_tokens": 584192, "cache_write_input_tokens": 0, "output_tokens": 4197, "reasoning_output_tokens": 153}
