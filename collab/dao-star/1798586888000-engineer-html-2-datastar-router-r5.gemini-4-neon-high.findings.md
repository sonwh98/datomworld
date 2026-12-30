Completed the R5 monotonic projection revision fix strictly within [router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc) and [router_test.cljc](file:///Users/sto/workspace/datomworld-html-2/test/yang/html/router_test.cljc).

### Summary of R5 Fix
- **Server monotonic `"daoProjectionRevision"`** ([init-session](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2216-L2218), [render-snapshot](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2597-L2612), [render-sse-events](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2667-L2673)):
  - Added `:projection-revision` to session state (starting at `0`, incremented monotonically on every rendered/published snapshot) and included `"daoProjectionRevision"` in `:signals` across initial HTML5 shell (`data-signals`), SSE subscription patches, and `409` stale POST reprojections.
- **Adapter stale-pair rejection before DOM morph or signal merge** ([adapter-script-source](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L196-L433), [boot](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L583-L591)):
  - Tracked `state.lastAppliedRevision` (seeded from initial shell `data-signals.daoProjectionRevision` or `-1`) and added `extractProjectionRevision`.
  - When a response stream's `datastar-patch-signals` frame arrives with a numeric `daoProjectionRevision < state.lastAppliedRevision`, the entire `(elements, signals)` pair is discarded (`p.pendingElements = null`, `p.droppedStalePairs++`) **before** touching the DOM or merging signals, preventing any delayed older POST response from rolling back a newer SSE subscription patch.
- **Regression tests** ([router_test.cljc](file:///Users/sto/workspace/datomworld-html-2/test/yang/html/router_test.cljc#L1103-L1127)):
  - Added Clojure regression assertions verifying monotonic `"daoProjectionRevision"` (`1` → `2`) across initial HTML shell, SSE patches, and `409` stale reprojections.
  - Verified the exact inverse-interleaving scenario in Node.js (older POST elements rev 1 → complete newer SSE pair rev 2 with `daoFocusId: "new"` → delayed older POST signals rev 1 with `daoFocusId: "old"`), confirming DOM and `daoFocusId` stay strictly at rev 2 (`"new"`) with `droppedStalePairs === 1`.

### Verification Results
- `clojure -M:test -n yang.html.router-test -n yang.html-test`: **Ran 22 tests containing 769 assertions. 0 failures, 0 errors.**
  - `yang.html.router-test`: **10 tests, 293 assertions, 0 failures, 0 errors.**
  - `yang.html-test`: **12 tests, 476 assertions, 0 failures, 0 errors.**
- Node.js inverse-interleaving behavioral regression test against emitted `adapter-script-source`: **NODE-R5-MONOTONIC-REV-OK** (exit 0).
- `git diff --check`: **exit 0**; zero untracked `.jolt/` files and zero tracked files modified.

### Completion Metadata
- **Completed-GMT:** 2026-12-29T23:29:43Z
- **Completed-Local:** 2026-12-30T06:29:43+0700
- **Coding-Agent:** Antigravity (Gemini)
- **Session-ID:** `deaaf0c4-c595-4297-bc1d-129550040404`
