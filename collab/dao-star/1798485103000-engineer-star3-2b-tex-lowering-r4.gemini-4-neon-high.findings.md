```text
Completed-GMT: 2026-12-28 19:14:20 GMT
Completed-Local: 2026-12-29 02:14:20 +07
Coding-Agent: agy
Session-ID: pending
```

Both **R4 items** have been resolved cleanly within [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc), [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc), and [layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc).

### Item-by-Item Mapping (1–2)

1. **MAJOR · Item 4 (Do not cache constrained compile widths as intrinsic summaries):**
   - Updated `compile-memo` in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc) to write `[::intrinsic ...]` entries ONLY when `expanded-memo?` is true (i.e., genuine intrinsic expansion occurred), never storing constrained compile widths under `[::intrinsic ...]`.
   - Added a regression test in `instrumented-width-dependent-directed-sizing` ([layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc)) that warms the cache by compiling a memoized rich-text component (`25.0` intrinsic width) in a `[:px 10]` fixed column and then reuses `:cache-out` in an `:auto` column, asserting identical World output and `[39.0 15.0]` extent (`25.0` `:auto` column + `4.0` gap + `10.0` column, matching the cold compile).

2. **MAJOR · Item 6 (Prevent finite weight sum & subnormal reciprocal overflow):**
   - Added `rescale-direction-weights` (and precomputed `:shrink-w` on normalized flex items) plus finite `total-w` / `lam0` / `lam-star` guards in `solve-grow-bounded`, `solve-shrink-bounded`, and `allocate-flex`, and replaced reciprocal scaling in `pack-allocated-states` with `max-active-w` division (`(/ w max-active-w)`) in [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc). Extreme uniform weights (`1e308` and positive subnormal `1e-320`) normalize scale-invariantly to exact `[10.0 10.0]`, while unrepresentable extreme ratios (`[1e308, 1e-320]`) emit `:dao.gui.layout/numeric-range` propagated all the way through GUI `:diagnostics`.
   - Added regression tests in `bounded-flex-freezing-and-redistribution` ([layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc)) for two `:grow 1e308` children (target `20` → `[10.0 10.0]`), two `:grow 1e-320` children (target `20` → `[10.0 10.0]`), and mixed `[1e308, 1e-320]` propagating `:dao.gui.layout/numeric-range` through both `layout/allocate-flex` and `yang.gui/compile`.

### Verification

- **Required suite:** `clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test`
  ```text
  Ran 82 tests containing 1466 assertions.
  0 failures, 0 errors.
  ```
- **Additional GUI regression suite:** `clojure -M:test -n dao.star.wgpu-ui-stream-test -n dao.gui.event.star3-1-policy-test -n dao.gui.runtime-test`
  ```text
  Ran 50 tests containing 612 assertions.
  0 failures, 0 errors.
  ```
- **Purity check:** `grep -n "volatile!\|vswap!\|(atom \|array-map\|transient" src/cljc/dao/gui/layout.cljc src/cljc/yang/gui.cljc` → `PURITY_CLEAN`.
- **`git diff --check`:** exited `0`.
- **Modified code files:** `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, `test/dao/gui/layout_lowering_test.cljc`.
