| Finding | Status | Fix and pinning test |
|---|---|---|
| Infinite dash offset on direct Canvas2D submission | **CLOSED** | `web/canvas.cljs:430` rejects a non-finite offset before acquiring the context at `:445` or blitting at `:462`. `submit-software-refuses-invalid-dash-offset-before-blitting` supplies `[1 2]` and `##Inf` directly and checks the rejection reason, message and empty canvas call log (`web/canvas_test.cljs:464`). |

- **Projective matrices — correctly refused before the blit.** `web/canvas.cljs:417–419` checks the active overlay’s model matrix and each stencil clip’s matrix. `submit-software-refuses-projective-overlay-matrices-before-blitting` exercises a draw, transformed text and a clip.
- **Mesh and non-empty instances — correctly refused before the blit.** `web/canvas.cljs:422` catches the op-only mesh kind. The capability check at `:442` covers the usual mesh and non-empty instances. `submit-software-refuses-direct-mesh-2d-before-blitting` and `submit-software-refuses-mesh-2d-and-instances-with-wgpu-unsupported` check the empty call log.
- **Invalid circle radius — correctly refused before the blit.** `web/canvas.cljs:424` requires a finite, positive radius. `submit-software-refuses-invalid-circle-radius-before-blitting` covers NaN, infinity, zero and a negative radius for both circle kinds.

### Findings by severity

- **MINOR · Round-7b regression, merge-gating.** `bin/compile-shaders.sh:36` can store a relative `work` path. For example, with `CHECK_BUNDLE=1 TMPDIR=.` and the script invoked from a directory outside the repository, `mktemp` creates the directory under the caller’s working directory. After `cd "$ROOT"` at `:43`, both the compiler output at `:51` and the exit trap at `:41` resolve that path under the repository root. The check can fail on a matching bundle and leave its temporary directory behind. Resolve the temporary parent to an absolute path before calling `mktemp`. Pin this with a check-mode invocation from outside the repository using relative `TMPDIR`.
- **MINOR · Predates the fix rounds, ledger only.** A directly supplied malformed path can still throw after the blit. For example, `[:line-to 4]` reaches `(nth seg 2)` at `web/canvas.cljs:244` after `putImageData` at `:462`. I confirmed the same ordering and unchecked access at `3932e691`. Normal lowering validates segment arity at `lowering.cljc:543`. Reusing `check-path-segments!` during direct-submission preflight would close this case.

**Verdict — CHANGES REQUESTED** for merging into `master`. The Canvas dash-offset finding and the three companion refusals are closed. The remaining merge-gating correction is the shader checker’s temporary path.

This was a read-only source review. I relied on the supplied final-tree verification and did not execute either edge case or rerun suites.

---
Session-ID: codex thread 01a2645d-c97e-7693-9571-f3d99cbc7239
Usage: {"input_tokens": 1087327, "cached_input_tokens": 944896, "cache_write_input_tokens": 0, "output_tokens": 5344, "reasoning_output_tokens": 255}
