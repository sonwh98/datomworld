# R3 Review Prompt: `star3-2b` — Verify Final 3 R2 Fixes

The engineer has completed R3 fixes for all 3 remaining R2 items.
Read:
1. `collab/dao-star/1798484693000-engineer-star3-2b-tex-lowering-r3.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test` → 82 tests, 1,453 assertions, 0 failures, 0 errors; `git diff --check` clean.

## Scope Note for Item 2
`star3-2b` is strictly scoped to `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc`. Per `dao.star.v3.md`, Layer 1 World (`compile-world` and `(:world (compile ...))`) MUST remain 100% logical and unsnapped, while `yang.gui/compile` attaches `:physical-placements` whenever `:dpi-scale` is provided in `opts` or `capabilities`. Downstream GPU renderer consumption (`yang.postgraphics.wgpu`) is scheduled in the subsequent integration slice (`star3-2f`), outside `star3-2b`'s file scope.

## Verify All 3 Remaining Items
1. **Item 2:** `:draw/text` ops carrying non-zero `:rotation`, `:path`, `:transform`, or `:skew` are excluded from axis-aligned baseline/pixel snapping in `physical-placements`, while `compile` attaches `:physical-placements` for `:dpi-scale` in `opts` or `capabilities` and keeps Layer 1 World strictly logical.
2. **Item 4:** Memoized rich-text components summarize without speculative `:shape-text` (shaping once at resolved width `50.0`, never `:unbounded`, and replaying cleanly on cache hit), and contribution maps are handled BEFORE the generic non-vector fallback (`25.0` `:auto` grid column).
3. **Item 6:** `weight-bin` / `allocate-flex` reject non-finite weights/dimensions and overflowing `basis * shrink` (`1e308 * 10`) with guaranteed termination + diagnostic, and GUI `row-layout` / `grid-layout` propagate allocator diagnostics cleanly for `[[:px 1e9] [:px 1]]` without throwing or silently dropping children.

## Output Format
If all 3 items are resolved with zero remaining `BLOCKER` or `MAJOR` issues within `star3-2b`'s scope, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list the exact remaining items with file:line references.
