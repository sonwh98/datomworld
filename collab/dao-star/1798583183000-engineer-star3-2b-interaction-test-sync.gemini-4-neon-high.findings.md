Running the full 8-namespace test suite and `git diff --check` now; I will report the results once it finishes.
Reconciled [interaction_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/interaction_test.cljc) with `star3-2b` canonical layout output. Changes are strictly bounded to [interaction_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/interaction_test.cljc); no edits to `src/cljc/dao/gui/layout.cljc` or `src/cljc/yang/gui.cljc` were needed.

### Summary of Changes

1. **Portable numeric equality (`Long` vs `Double`, 14 of 15 failures):**
   - Added pure, 4-runtime-portable `num=` in [interaction_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/interaction_test.cljc#L289-L301), which checks exact structural equality while comparing numbers with `==` (exact numeric value, no tolerance weakening).
   - Updated the `Long`/`Double` comparison sites in `constrained-layouts`, `aspect-ratio-controls-layout-size`, `lowers-shaped-and-themed-widgets`, and `spatial-surface-children-use-loose-constraints` to use `num=`.

2. **Grid track sizing spec check (`interaction_test.cljc:314`, 1 of 15 failures):**
   - Checked against [dao.gui.v2.md](file:///Users/sto/workspace/datomworld-star3-2b/docs/design/dao.gui.v2.md#L120-L155) §3.1 (*2D CSS-Grid-class track sizing* and *Bounded flex/grid allocation*).
   - For `[:gui/grid {:width 101 :gap 2 :columns [[:px 10] :auto [:minmax [:px 7] [:fr 1]] [:fr 2]]} tile tile tile tile]` (each `tile` is `20×10`):
     - Fixed `[:px 10]` = `10`, `:auto` = `20`, and 3 gaps = `6`, leaving `65` for `[:minmax [:px 7] [:fr 1]]` and `[:fr 2]`.
     - Under CSS Grid track sizing, `65 × 1/3 = 21.666667 ≥ 7` (minimum `7px` is not binding), so flexible space splits `1:2` into `21.666667` (at `x = 34`) and `43.333333` (at `x = 57.666667`), summing to exact `101.0`.
     - The pre-TeX expectation (`35.0` / `30.0`) came from an old bug that checked `(= :fr (first spec))` and therefore gave `[:minmax [:px 7] [:fr 1]]` an intrinsic base of `20` *plus* `1/3` of the remaining `45`.
   - Updated the expectation in [interaction_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/interaction_test.cljc#L329-L336) to the spec-authoritative `star3-2b` result with an explanatory comment.

### Verification

- `clojure -M:test -n dao.gui.interaction-test`: **45 tests, 373 assertions, 0 failures, 0 errors**.
- `clojure -M:test -n dao.gui.interaction-test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test -n dao.gui.runtime-test -n dao.gui.event.star3-1-policy-test -n dao.star.wgpu-ui-stream-test`: **177 tests, 2451 assertions, 0 failures, 0 errors**.
- `git diff --check`: **exit 0** (only `test/dao/gui/interaction_test.cljc` modified).
