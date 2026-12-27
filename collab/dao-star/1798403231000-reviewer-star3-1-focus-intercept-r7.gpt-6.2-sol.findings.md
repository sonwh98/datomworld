Completed-GMT: 2026-12-27 20:28:13 GMT
Completed-Local: 2026-12-28 03:28:13 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2b901-42c5-7f23-a22f-ec9c4ee54d65

**CONFIRM: CLEAN** for the R7 review scope.

An empty replacement modal clears stale focus and emits an explicit clear request. When its controls appear, focus moves to its `:focus/default?` control. An additional reducer probe confirmed that focus stays clear across consecutive empty frames and then falls back to the first eligible in-modal control when no default is declared.

Six focused tests passed locally with **54 assertions**. `git diff --check` passed. No files were edited, and the supplied 338-test suite was not rerun.
