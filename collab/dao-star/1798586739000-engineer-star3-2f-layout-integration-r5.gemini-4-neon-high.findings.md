Applied the exact-text-before-wildcard tie-breaker and added the two-draw reversed-order regression test; waiting for the test run to finish.
Completed-GMT: 2026-12-29 23:27:00 GMT
Completed-Local: 2026-12-30 06:27:00 +07
Coding-Agent: agy
Session-ID: `094ff38d-eb12-4a55-8de5-10dad2211d01`

Completed the R5 tie-breaker fix strictly within the 4 owned files.

### Summary of Changes
- **Claim exact-text entry before wildcard when geometry agrees** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3903-L3945)
  - Retained both the exact `[exp-px0 exp-py0 node-text]` and wildcard `[exp-px0 exp-py0 nil]` buckets in the ambiguity check (`distinct-placements`).
  - When all matching unclaimed candidates agree on `[px-bounds px-baseline]`, selected `preferred = (if (seq exact-matches) exact-matches wild-matches)` so exact-text entries are always claimed before wildcards regardless of sidecar order.
- **Two-draw reversed-order regression test** — [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L628-L666)
  - Added the exact two-draw (`"A"` then `"B"`) regression verifying `[wild(12), exact-A(12), exact-B(14)]` and `[exact-A(12), wild(12), exact-B(14)]` yield identical results (`A` snaps to `12`, `B` degrades cleanly to unsnapped in both orders).

### Verification
- `clojure -M:test -n dao.gui.layout-integration-test -n dao.star.wgpu-ui-stream-test`: **27 tests, 937 assertions, 0 failures, 0 errors**.
- `git diff --check`: exit `0`; `.jolt/` clean; changes strictly within the 4 owned files.
