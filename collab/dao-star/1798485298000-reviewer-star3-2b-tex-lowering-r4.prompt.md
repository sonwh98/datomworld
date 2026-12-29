# R4 Review Prompt: `star3-2b` — Verify Final 2 R3 Fixes

The engineer has completed R4 fixes for both remaining R3 items.
Read:
1. `collab/dao-star/1798485103000-engineer-star3-2b-tex-lowering-r4.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test` → 82 tests, 1,466 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify both items from your R3 review:
1. **Item 4:** `compile-memo` writes `[::intrinsic ...]` entries ONLY when `expanded-memo?` is true (never storing constrained compile widths as intrinsic summaries); regression test warming a memoized rich-text component in `[:px 10]` and reusing `:cache-out` in an `:auto` column produces `25.0` (matching the cold compile).
2. **Item 6:** `rescale-direction-weights` + `max-active-w` division handle extreme finite weights cleanly: two `:grow 1e308` children (target `20`) → `[10.0 10.0]`, two positive subnormal `:grow 1e-320` children (target `20`) → `[10.0 10.0]`, and unrepresentable extreme ratios `[1e308, 1e-320]` propagate `:dao.gui.layout/numeric-range` through both `layout/allocate-flex` and `yang.gui/compile`.

## Output Format
If both items are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
