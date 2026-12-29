```text
Completed-GMT: 2026-12-28 19:09:36 GMT
Completed-Local: 2026-12-29 02:09:36 +07
Coding-Agent: agy
Session-ID: pending
```

All **3 surgical R3 items** have been resolved strictly within [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc), [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc), and [layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc).

### Item-by-Item Mapping (1–3)

1. **MAJOR · Item 2 (Rotated/path-positioned text exclusion & placement contract):**
   - Updated `compose-device-entries` in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc) so `:draw/text` ops carrying non-zero `:rotation`, `:path`, `:transform`, or `:skew` are marked `:axis-aligned? false` and excluded from physical pixel-grid and baseline snapping.
   - Updated `compile` in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc) to attach `:physical-placements` whenever `:dpi-scale` is provided in either `opts` or `capabilities`, while keeping `compile-world` and `(:world (compile ...))` 100% logical and unsnapped.
   - Added regression assertions in `fractional-dpi-ties-to-even-snapping` ([layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc)) verifying rotated text (`{:rotation 0.25}`) and path-positioned text (`{:path [[0 0] [40 0]]}`) are unsnapped while axis-aligned text baselines snap across all 7 scales and both `opts` and `capabilities` `:dpi-scale`.

2. **MAJOR · Item 4 (Memoized component intrinsic summaries & contribution map dispatch):**
   - Reordered `intrinsic-width-summary` in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc) so contribution maps (`{:flow ... :width ...}`) are handled BEFORE the generic non-vector fallback.
   - Extended `expand-for-intrinsic`, `intrinsic-width-summary`, `compile-node`, and `compile-memo` with `::expanded-memo` and `::cached-memo-summary` (storing constraint-independent `[::intrinsic ...]` summaries in `::cache-out` alongside exact cache entries), so memoized rich-text components summarize without speculative `:shape-text`, invoke the component once on cold miss (shaping once at the resolved width), and hit cache with zero component/shaper calls on replay.
   - Added regression tests in `instrumented-width-dependent-directed-sizing` ([layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc)) for (a) a memoized rich-text component in a 50-unit row shaping once at `50.0` (never `:unbounded`) and replaying cleanly on warm hit, and (b) a component returning a 25-unit contribution map sizing an `:auto` grid column to `25.0`.

3. **MAJOR · Item 6 (`weight-bin` non-finite termination & GUI allocator diagnostic propagation):**
   - Hardened `weight-bin`, `bag-add`, `bag-remove`, `flex-item-error`, and `allocate-flex` in [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc) to reject non-finite weights/dimensions (`##Inf`, `##-Inf`, `##NaN`), negative dimensions, and overflowing `basis * shrink` products (`1e308 * 10`) before binning, with bounded bin-loop guards guaranteeing termination and clean `:dao.gui.layout/numeric-range` diagnostics.
   - Updated `flex-row-layout`, `flex-column-layout`, and `grid-layout` in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc) to check allocator/packing diagnostics and empty placements before indexing, falling back deterministically without throwing or silently dropping children while propagating normalized diagnostics via `layout-diagnostics` into `:diagnostics`.
   - Added regression tests in `bounded-flex-freezing-and-redistribution` ([layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc)) for `+Infinity` grow weight, `NaN` grow weight, overflowing `1e308 * 10` shrink, GUI grid `[[:px 1e9] [:px 1]]`, and equivalent GUI row.

### Verification

- **Required suite:** `clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test`
  ```text
  Ran 82 tests containing 1453 assertions.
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
