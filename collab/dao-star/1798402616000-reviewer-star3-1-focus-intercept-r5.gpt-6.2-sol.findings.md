Completed-GMT: 2026-12-27 20:17:58 GMT
Completed-Local: 2026-12-28 03:17:58 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2b901-42c5-7f23-a22f-ec9c4ee54d65

**HOLD.** The R4 finding is resolved. I reproduced the original sequence and confirmed that the inner geometry trap takes focus above the same-ID outer command trap. Dismissing the inner trap restores focus to the outer scope.

| Severity | File:line | Issue | Required fix |
|---|---|---|---|
| Medium | [policies.cljc:558](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/policies.cljc:558) | R5 introduces a focus regression when one frame dismisses a modal and opens a new sibling modal. The reducer treats the transition as a dismissal, so the outgoing modal’s restore ID can override the incoming modal’s `:focus/default?`. A reducer probe focused `:replacement-secondary` instead of `:replacement-default`. | Initialize focus when a newly presented sibling modal replaces the outgoing modal. Reserve restoration for dismissal that exposes a surviving scope, including the same-ID command case. |

Four focused trap tests passed locally with **40 assertions**. `git diff --check` passed. No files were edited, and the supplied 336-test suite was not rerun.
