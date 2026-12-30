Completed the R6 EOF incomplete-pair discard fix strictly within [router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc) and [router_test.cljc](file:///Users/sto/workspace/datomworld-html-2/test/yang/html/router_test.cljc).

### Summary of R6 Fix
- **Discard incomplete buffered elements at EOF & require a valid revision before morphing ordinary patches** ([adapter-script-source](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L337-L485)):
  - Added `droppedIncompletePairs: 0` to `createStreamPairer`.
  - In `dispatchSseFrame` (`datastar-patch-signals`), guarded ordinary buffered elements with `const hasValidRev = typeof rev === 'number' && Number.isFinite(rev); if (buffered && !hasValidRev) { p.droppedIncompletePairs++; return true; }` so no ordinary patch can morph the DOM without a valid revision (while `[data-dao-stale="true"]` recovery frames continue using their explicit handler).
  - In `consumeSseResponse` at EOF, replaced the unconditional flush with discarding any remaining `pairer.pendingElements` (`pairer.pendingElements = null; pairer.awaitingSignals = false; state.awaitingSignals = false; pairer.droppedIncompletePairs++`).
- **Regression verification** ([router_test.cljc](file:///Users/sto/workspace/datomworld-html-2/test/yang/html/router_test.cljc#L1125-L1128)):
  - Added assertion for `droppedIncompletePairs` in the Clojure test suite.
  - Verified the exact EOF-between-frames scenario in Node.js: applied complete rev 2 pair (`<div>REV-2-DOM</div>`, `daoFocusId: "new"`), fed a truncated rev 1 POST response containing only `datastar-patch-elements` followed by EOF, and also fed an ordinary pair lacking `daoProjectionRevision`, confirming DOM and `daoFocusId` remain at rev 2 with `droppedIncompletePairs === 1` each, while explicit `[data-dao-stale="true"]` recovery still applies and stops reconnects.

### Verification Results
- `clojure -M:test -n yang.html.router-test -n yang.html-test`: **Ran 22 tests containing 770 assertions. 0 failures, 0 errors.**
  - `yang.html.router-test`: **10 tests, 294 assertions, 0 failures, 0 errors.**
  - `yang.html-test`: **12 tests, 476 assertions, 0 failures, 0 errors.**
- Node.js EOF-between-frames behavioral regression test against emitted `adapter-script-source`: **NODE-R6-EOF-DISCARD-OK** (exit 0).
- `git diff --check`: **exit 0**; `.jolt/` clean and zero tracked files modified.

### Completion Metadata
- **Completed-GMT:** 2026-12-30T04:30:20Z
- **Completed-Local:** 2026-12-30T11:30:20+0700
- **Coding-Agent:** Antigravity (Gemini)
- **Session-ID:** `deaaf0c4-c595-4297-bc1d-129550040404`
