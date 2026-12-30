Applied the O(1) pre-indexed placement lookup in `draw2d.cljc` and added the linear-scaling and wildcard regression tests; waiting for the test suites to finish.
Required R4 suite passed (27 tests, 928 assertions, 0 failures, 0 errors). Waiting for the broader layout/GUI regression suite to finish.
Completed-GMT: 2026-12-29 23:23:14 GMT
Completed-Local: 2026-12-30 06:23:14 +07
Coding-Agent: agy
Session-ID: `094ff38d-eb12-4a55-8de5-10dad2211d01`

Completed the R4 O(1) pre-indexed placement lookup fix strictly within the 4 owned files.

### Summary of Changes

- **O(1) Pre-Indexed Text & Rect Placement Lookup** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3635-L3685), [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3800-L3935)
  - Added `index-text-placements` and `index-rect-placements` inside `normalize-physical-placements`, pre-indexing aligned `:texts` once in `O(N)` by `[px0 py0 (:text e)]` (including `[px0 py0 nil]` for entries omitting `:text`) and `:rects` once in `O(N)` by `[kind px-bounds]`.
  - Updated `consume-text-placement` to consult only the `[exp-px0 exp-py0 node-text]` and `[exp-px0 exp-py0 nil]` buckets (avoiding full-vector scans and avoiding a redundant second `text-entry-matches?` call on the in-order branch), preserving exact order-independent ambiguity detection across conflicting `[px-bounds px-baseline]` candidates.
  - Updated `consume-rect-placement`'s out-of-order fallback to look up only the `[expected-kind expected-bounds]` bucket in `O(1)`.
- **Instrumented O(N) & Wildcard Regression Tests** — [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L608-L671)
  - Added `text-placement-matching-is-linear-not-quadratic` measuring candidate checks across 100 and 200 distinct in-order text draws (asserting `<= 2 * N` checks and linear scaling `<= 2.1×` instead of quadratic `O(N^2)`).
  - Added wildcard (`:text nil`) matching and ambiguity conflict assertions alongside the retained reversed-entry same-origin ambiguity test.

### Verification
- **Required R4 Clojure suite** (`dao.gui.layout-integration-test`, `dao.star.wgpu-ui-stream-test`): **27 tests, 928 assertions, 0 failures, 0 errors**.
- **Full layout & GUI regression suite** (`dao.gui.layout-integration-test`, `dao.gui.layout-tex-test`, `dao.gui.layout-lowering-test`, `dao.gui.layout-index-test`, `dao.star.wgpu-ui-stream-test`, `yang.gui-test`, `dao.gui.interaction-test`): **138 tests, 3672 assertions, 0 failures, 0 errors**.
- **`git diff --check`**: exit `0`; `.jolt/` clean; changes confined strictly to `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`, and `test/dao/gui/layout_integration_test.cljc`.
