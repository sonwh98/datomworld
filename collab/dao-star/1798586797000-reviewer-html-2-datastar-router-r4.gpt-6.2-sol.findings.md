**Completed-GMT:** 2026-12-29T23:27:43Z  
**Completed-Local:** 2026-12-30T06:27:43+0700  
**Coding-Agent:** Codex  
**Session-ID:** `01a2c401-a898-7572-8efe-9670e0f230c1`

Verified the frozen append inputs and current-tick lease check, exchange-grant joining and cleanup, IME pairing retirement, and decoded-map and query bounds. Both JVM suites passed with **22 tests, 758 assertions, zero failures or errors**. `git diff --check` passed.

**MAJOR — A delayed POST response can roll back a newer subscription patch.** Per-response pairing now keeps elements and signals together, but complete pairs still apply in arrival order. I ran the emitted module in Node.js with an older POST elements frame, a complete newer SSE pair, and then the older POST signals frame. The adapter changed `daoFocusId` from `new` back to `old`. The same branch replaces the DOM before merging those older signals. Include a monotonic projection revision on subscription patches and POST reprojections, and reject older pairs before applying either frame. Add the inverse interleaving to the adapter regression. [router.cljc:377](/Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc:377) · [router.cljc:3624](/Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc:3624)

**REQUEST_CHANGES**