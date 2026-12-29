# R4 Fix Prompt: `star3-2b` — Resolve Final 2 Tiny R3 Items

Codex (`gpt-6.2-sol`) confirmed Item 2 is completely resolved. Only **2 tiny items** remain in `collab/dao-star/1798485016000-reviewer-star3-2b-tex-lowering-r3.gpt-6.2-sol.findings.md`. Fix both cleanly in `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc`:

1. **MAJOR · Item 4 (Do not cache constrained compile widths as intrinsic summaries, `yang/gui.cljc:873, 2704`):**
   - When a memoized component is compiled directly under a fixed constraint (without running intrinsic expansion), do NOT store its constrained result width under the `[::intrinsic ...]` cache key! Only store genuine intrinsic summaries computed from intrinsic expansion.
   - Add a regression test that warms the cache by compiling a memoized rich-text component in a 10-unit fixed column, then reuses that cache in an `:auto` column, asserting the `:auto` column resolves to `25.0` (matching the cold compile, NOT `10.0`).

2. **MAJOR · Item 6 (Prevent finite weight sum / subnormal reciprocal overflow, `layout.cljc:761`, `yang/gui.cljc:778`):**
   - In `allocate-flex` (`layout.cljc`), either normalize active weights by `max-weight` before summing/dividing OR explicitly reject unsupported extreme weight magnitudes (e.g., `> 1e9` or positive subnormals `< 1e-9` that would overflow sum or reciprocal scale) with a `:dao.gui.layout/numeric-range` diagnostic — and ensure that diagnostic is NOT filtered out by GUI lowering (`yang/gui.cljc:778`)!
   - Even better: reject extreme weights outside `(0, 1e9]` / `[1e-9, 1e9]` (or normalize AND check finite sum & finite reciprocal scale, emitting `:dao.gui.layout/numeric-range` on any overflow) so two children with `:grow 1e308` and target `20` as well as positive subnormal weights (`1e-320`) either produce exact `[10.0 10.0]` via scale-invariant normalization OR return `:dao.gui.layout/numeric-range` propagated all the way to the GUI caller!
   - Add regression tests for two children with `:grow 1e308` (target `20`) and positive subnormal `:grow 1e-320` (target `20`), verifying clean behavior (no `[0.0 0.0]` silent underfull drop, no Infinity/NaN).

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly in `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc`.
4. Report exact test counts and a concise 1–2 mapping.
