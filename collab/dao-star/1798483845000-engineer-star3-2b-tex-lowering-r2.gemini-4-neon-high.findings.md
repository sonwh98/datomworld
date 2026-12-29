```text
Completed-GMT: 2026-12-28 19:02:19 GMT
Completed-Local: 2026-12-29 02:02:19 +07
Coding-Agent: agy
Session-ID: pending
```

All **10 R2 review findings** (1 BLOCKER, 8 MAJOR, 1 MINOR) have been resolved strictly within [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc), [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc), and [layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc).

### Item-by-Item Mapping (Findings 1–10)

1. **BLOCKER — Editor `:cap-height` leak into Layer 1 World:**
   - Added `project-interaction-shape` allowlist (`:width`, `:height`, `:carets`, `:lines` with `:range :y :width :height :carets`) in `shaped-text` ([gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc)) and added `stage3-excluded-meta-keys` defense-in-depth to `world-sanitize-value`.
   - Added a `:gui/text-input` with pinned `:cap-height` to `cyclic-sizing-and-stage-boundary-negative-contract` in [layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc), asserting exact allowlisted shape/line keys and zero leakage anywhere in the World.
2. **MAJOR — DPI snapping production caller & shared-edge 1px seam:**
   - Added canonical `add-coord` (exact micro-unit addition for `1e-6` layout units so `0.1 + 4.3` composes to exact `4.4`) and updated `snap-edge-span`, `snap-rect`, and `snap-device-geometry` in [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc) to compose shared canonical boundaries first and snap each distinct boundary once.
   - Added production physical placement caller `physical-placements` in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc) (also wired into `compile` via optional `:dpi-scale` under `:physical-placements` without mutating logical measurement or Layer 1 World).
   - Added tests in `fractional-dpi-ties-to-even-snapping` covering `[0.1, 0.1 + 4.3]` + `[4.4, ...]` at `1.25×` (both meeting at pixel `6`), nested translations, text baselines, non-axis-aligned transforms, and all **7 scales** (`1.0, 1.25, 1.5, 1.75, 2.0, 2.25, 2.5`).
3. **MAJOR — Grid columns losing intrinsic widths:**
   - Updated `track-needs-intrinsic?` in [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc) to take `[spec available]`: skips definite `:px` and bounded `:fr` tracks with definite minimums, while computing intrinsic widths for `:auto`, `[:minmax a b]` (`a != b`), and unbounded `:fr` tracks. Wired through `grid-layout` and `primitive-intrinsic-width` in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc).
   - Added regression tests for root `[[:fr 1]]` (`20.0`) and `[[:minmax 10 25]]` (`20.0`, plus clamping `4 -> 10.0` and `40 -> 25.0`).
4. **MAJOR — Speculative `:shape-text` / crash on nested function components:**
   - Added `expand-for-intrinsic` (`::expanded-component` reusable semantic subtrees) and explicit numeric `:pref-width` + `:unresolved?` propagation in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc), deferring `:shape-text` until final resolved widths and eliminating `nil` arithmetic crashes.
   - Added regression fixtures for a function component returning `:gui/rich-text` directly in a row and nested inside a `:gui/button` in a row (verifying 1 component invocation and 1 `:shape-text` call).
5. **MAJOR — Cross-axis stretch breaking paragraph twice through `:transform` wrapper:**
   - Added `propagate-meta` in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc) and wired it through `:transform`, `:clip`, `:gui/scroll`, `viewport-3d`, `world-anchor`, `diegetic-3d`, `foreign-surface`, `virtual-layout`, and all flex/grid/stack/button/v1 containers so `::shapes` never drops across wrappers.
   - Added stretched grid cell + `:transform {:translate [4 2]}` rich-text fixture confirming exactly 1 `:shape-text` call at width `40.0`.
6. **MAJOR — Flex allocator weight cancellation & packing range diagnostic crash:**
   - Replaced additive/subtractive slope tracking in `solve-grow-bounded` / `solve-shrink-bounded` with a pure power-of-1024 scale-bucketed `weight-bag` (`weight-bin`, `bag-add`, `bag-remove`, `bag-sum`) and normalized small/large active weights in `pack-allocated-states` ([layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc)).
   - Guarded placement indexing in `pack-allocated-states` against packing range diagnostics (`:dao.gui.layout/numeric-range`).
   - Added regression tests for `[1e8, 1e-9, 1e-9]` with maxima `[10, 20, :unbounded]` and target `15` (`[10.0 2.5 2.5]`) and for bases `[1e9, 1]` with target `1e9` (clean `:dao.gui.layout/numeric-range` diagnostic).
7. **MAJOR — Plain `:text` discarding pinned descent:**
   - Updated `:text` in [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc) so when pinned `:ascent` and `:descent`/`:depth` are both present, natural height derives from `ascent + descent + declared-leading` before `BoxConstraints`, preserving raw `:height` as fallback when the metric pair is absent.
   - Added regression test verifying `{:height 30 :ascent 12 :descent 3}` yields `(12.0, 3.0)` (and `(14.0, 5.0)` with `:leading 4`).
8. **MAJOR — Optical centering safety, baseline precedence & single-line editor consistency:**
   - Added `valid-cap-height?` (`finite-number?`, strictly positive, `<= ascent`) in [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc) across `text-box-metrics`, `paragraph-box-metrics`, `cap-height-center-offset`, and `cross-align-offset`, falling back cleanly to typographic centering on invalid values (`##Inf`, `##-Inf`, `##NaN`, `<= 0`, `> ascent`).
   - Updated `button-layout` so `:cross-align :baseline` always takes precedence over `:alignment :center` and optical centering, and wired shared `layout/cross-align-offset` vertical placement into single-line `:gui/text-input` in `shaped-text` ([gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc)).
   - Added regression tests for `##Inf`/`##-Inf`/`##NaN`/`0`/`-2`/`25` cap-heights, button with `:alignment :center` + `:cross-align :baseline`, and single-line `:gui/text-input` with `:cross-align :center` and `:cross-align :baseline`.
9. **MAJOR — Remove all hidden `volatile!` mutation:**
   - Removed all `volatile!` / `vswap!` usage from [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc): pure `reduce` in `emit-placed-children`, pure immutable `::diagnostics` / `::cache-out` / `::memo-reads` threading via `propagate-meta` and `advance-ctx`, immutable `*memo-guard*` for undeclared `read-atom` checks, and `:diagnostics` returned directly by both `measure-layout` and `compile`.
   - Verified zero `volatile!`, `vswap!`, `(atom `, `array-map`, or `transient` occurrences across both [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc) and [gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc).
10. **MINOR — Main-axis alignment edge-case fixtures:**
    - Added empty (`0` items), singleton (`1` item), and overflow / negative-slack (preserving rigid `:gap` and reporting `:dao.gui.layout/overfull`) fixtures across all 6 `:main-align` modes in `primitive-lowering-main-align-and-wrap`.

### Verification

- **Required suite:** `clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test`
  ```text
  Ran 82 tests containing 1378 assertions.
  0 failures, 0 errors.
  ```
- **Additional GUI regression suite:** `clojure -M:test -n dao.star.wgpu-ui-stream-test -n dao.gui.event.star3-1-policy-test -n dao.gui.runtime-test`
  ```text
  Ran 50 tests containing 612 assertions.
  0 failures, 0 errors.
  ```
- **Purity check:** `grep -n "volatile!\|vswap!\|(atom \|array-map\|transient" src/cljc/dao/gui/layout.cljc src/cljc/yang/gui.cljc` → `PURITY_CLEAN` (0 matches).
- **`git diff --check`:** exited `0`.
- **Modified code files:** `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, `test/dao/gui/layout_lowering_test.cljc`.
