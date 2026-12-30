Applied all 3 R3 fixes and added their regression tests; waiting for the required and full Clojure test suites to finish.
Completed-GMT: 2026-12-29 23:18:59 GMT
Completed-Local: 2026-12-30 06:18:59 +07
Coding-Agent: agy
Session-ID: `094ff38d-eb12-4a55-8de5-10dad2211d01`

All 3 R3 surgical items are resolved strictly within the 4 owned files.

### 1–3 Fix Mapping

1. **[MAJOR · Item 1] Validate `:rows` type before numeric comparison** — [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/dao/gui/layout.cljc#L1568-L1586), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L875-L915)
   - Removed the redundant pre-check in `extent-index?` that ran `(<= (:rows root) capacity)` before `valid-index-node-shallow?` checked `(integer? (:rows root))`. Every numeric comparison in `valid-index-node-shallow?` and `extent-index?` is now strictly guarded by type predicates first.
   - Added `{:root {:rows :bad :ticks 1 :stride 1} :capacity 32 :spacing 0 :estimated? false}` to the malformed-index regression tests across `extent-index?`, `update-extent`, `total-extent`, `offset-of`, `index-at-offset`, and both 4-arity and 5-arity `window`.

2. **[MAJOR · Item 2] Reject ambiguous same-origin text placements even on in-order branch** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3796-L3888), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L586-L606)
   - Added font-size/ascent consistency bounds and optional `:node-id` checks in `text-entry-matches?`.
   - Updated `consume-text-placement` to scan ALL unclaimed matching entries FIRST (before taking the in-order branch) and fall back cleanly to unsnapped placement whenever more than one distinct `[px-bounds px-baseline]` matches the same `(text, origin)` — making placement resolution 100% order-independent.
   - Added a repeated-text regression fixture with identical origin and reversed entries (`[baseline 24, baseline 12]` vs `[baseline 12, baseline 24]`) confirming both orders fall back identically to unsnapped.

3. **[MAJOR · Item 3] Convert caller-supplied `:clip-bounds` & `:clip` transforms once at public `lower-ui-node` boundary** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3891-L3918), [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L4170-L4185), [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L4462-L4488), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L609-L648)
   - Added pure `scale-clip-bounds` and `scale-clip-desc` (scaling `:bounds`, `:scissor-bounds`, `:radii`, `:parent-clip`, and right-multiplying `:inv-transform` by `scale(1/s, 1/s, 1)`) invoked ONCE at the public `lower-ui-node` boundary when activating `:physical-placements`, keeping inherited clips and `:surface-extent` in physical coordinates throughout traversal without double-scaling.
   - Added direct `lower-ui-node` and `:ui/group` regression tests at `2×` with caller-supplied `:clip-bounds [0 0 5 5]` and `:clip` descriptor alongside a snapped rect at `[6 6 10 10]`, verifying `[0.0 0.0 10.0 10.0]` physical bounds, `:inv-transform` round-trip, and `[2.0 2.0 8.0 8.0]` group intersection.

### Verification
- **Required R3 Clojure suite** (`dao.gui.layout-integration-test`, `dao.star.wgpu-ui-stream-test`): **26 tests, 914 assertions, 0 failures, 0 errors**.
- **Full layout & GUI regression suite** (`dao.gui.layout-integration-test`, `dao.gui.layout-tex-test`, `dao.gui.layout-lowering-test`, `dao.gui.layout-index-test`, `dao.star.wgpu-ui-stream-test`, `yang.gui-test`, `dao.gui.interaction-test`): **137 tests, 3658 assertions, 0 failures, 0 errors**.
- **`git diff --check`**: exit `0`; `.jolt/` clean; changes confined strictly to `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`, and `test/dao/gui/layout_integration_test.cljc`.
