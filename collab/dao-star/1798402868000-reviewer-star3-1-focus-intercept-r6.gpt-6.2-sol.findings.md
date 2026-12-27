Completed-GMT: 2026-12-27 20:22:21 GMT
Completed-Local: 2026-12-28 03:22:21 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2b901-42c5-7f23-a22f-ec9c4ee54d65

**HOLD.** R6 fixes the reported replacement-priority bug when the incoming modal has a focusable control. It introduces a regression when the incoming modal has none on its first frame.

| Severity | File:line | Issue | Required fix |
|---|---|---|---|
| Medium | [policies.cljc:563](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/policies.cljc:563), [event.cljc:703](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event.cljc:703) | Replacing a modal with one that has no eligible target takes the `:pushed` branch and leaves focus on the removed modal’s control. In a reducer probe, focus stayed on `:old-button` even after the replacement presented its default control on the next frame. | Clear stale focus when an incoming modal has no eligible target and the old focus is outside it. Verify that the next frame assigns the incoming default when it becomes available. |

Five focused tests passed locally with **47 assertions**, and `git diff --check` passed. No files were edited. The supplied 337-test suite was not rerun.
