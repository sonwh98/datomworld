**Completed-GMT:** 2026-12-29T23:30:49Z  
**Completed-Local:** 2026-12-30T06:30:49+0700  
**Coding-Agent:** Codex  
**Session-ID:** `01a2c401-a898-7572-8efe-9670e0f230c1`

Verified revision propagation through the published HTML shell, SSE patches, and `409` reprojections. In Node.js, the emitted adapter correctly dropped a complete revision 1 POST pair after applying revision 2. Both JVM suites passed with **22 tests, 769 assertions, zero failures or errors**. `git diff --check` passed.

**MAJOR — An incomplete response bypasses the revision guard.** At EOF, the adapter applies buffered elements even if their revision-bearing signals frame never arrived. I reproduced this in Node.js: a delayed response containing only the older elements frame replaced the revision 2 DOM while focus state and `lastAppliedRevision` stayed at revision 2. Discard incomplete ordinary pairs at EOF and require a valid revision before morphing. The explicit stale-subscribe recovery frame already has its own handler. Add an EOF-between-frames regression. [router.cljc:399](/Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc:399) · [router.cljc:463](/Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc:463)

**REQUEST_CHANGES**