Completed-GMT: 2026-12-27 20:04:07 GMT
Completed-Local: 2026-12-28 03:04:07 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2b901-42c5-7f23-a22f-ec9c4ee54d65

**HOLD — R1 #5 and #8 are resolved. R1 #6 remains open.**

| Severity | File:line | Issue | Required fix |
|---|---|---|---|
| High | [policies.cljc:497](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/policies.cljc:497) | When a command trap’s root exists only in an interaction path and has indexed metadata, reconciliation uses a singleton path and loses its ancestors. A newly trapped outer geometry ancestor then takes focus from the active inner command trap. The reducer probe produced `[:inner :outer]` and moved focus to `:outer-button`. | Resolve the full root-to-owner prefix for path-only command roots before computing dependencies. Test the inverse of the supplied case, with the inner command trap already active when the outer geometry trap appears. |
| High | [policies.cljc:452](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/policies.cljc:452) | When a command trap and a geometry trap share an ID, the next geometry frame collapses both entries into the command trap. Popping the command then leaves an empty stack even though the geometry trap is still presented. | Preserve both lifecycles during reconciliation, or handle the shared ID explicitly so popping the command leaves the presented geometry trap active. |

The three R3 tests passed locally with **19 assertions**. Two additional reducer probes reproduced the failures above. `git diff --check` passed. No files were edited, and the supplied 333-test suite was not rerun.
