Completed-GMT: 2026-12-27 20:10:48 GMT
Completed-Local: 2026-12-28 03:10:48 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2b901-42c5-7f23-a22f-ec9c4ee54d65

**HOLD.** Both original R3 reproductions are fixed. A related shared-ID case still lets an outer trap keep focus when an inner modal opens.

| Severity | File:line | Issue | Required fix |
|---|---|---|---|
| High | [policies.cljc:475](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/policies.cljc:475), [policies.cljc:562](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/policies.cljc:562) | When an outer command trap and an inner geometry trap share an ID but have different roots, reconciliation skips their structural dependency. A reducer probe left the outer command trap on top and focus on `:outer-button`. Dismissal also compares bare IDs, which would suppress restoration when the inner geometry trap disappears and the same-ID command survives. | Order distinct roots by ancestry even when they share an ID. Use source-aware identity for dismissal as well as push detection. Add a regression that opens and dismisses the inner modal. |

The two R4 tests passed locally with **20 assertions**, and `git diff --check` passed. No files were edited. The supplied 335-test suite was not rerun.
