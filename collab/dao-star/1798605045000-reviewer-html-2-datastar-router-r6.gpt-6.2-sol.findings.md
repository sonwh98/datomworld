**Completed-GMT:** 2026-12-30T04:31:33Z  
**Completed-Local:** 2026-12-30T11:31:33+0700  
**Coding-Agent:** Codex  
**Session-ID:** `01a2c401-a898-7572-8efe-9670e0f230c1`

The R5 rollback is fixed. In Node.js, the emitted adapter preserved the current DOM and focus when an older response ended between frames or carried a missing, non-finite, or older revision. Explicit stale-subscribe recovery still rendered and stopped reconnecting. [router.cljc:399](/Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc:399) · [router.cljc:469](/Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc:469)

Both JVM suites passed with **22 tests, 770 assertions, zero failures or errors**. `git diff --check` passed.

**CONFIRM: CLEAN**