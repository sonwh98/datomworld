Created-GMT: 2026-11-29 07:25:00 GMT
Created-Local: 2026-11-29 14:25:00 +07
Coding-Agent: deepseek
Session-ID: de9cc5de-458f-4bd1-a6c1-1dc509b92175
# Task: confirm the P0 ledger fix — submission-id positivity (worktree /Users/sto/workspace/datomworld-pt-p0fix, uncommitted)

Role: Review. Author: codex gpt-6.1-sol (independent family). You flagged the original defect
(first :submission-id = 0, pre-increment ingress counter, terminal.cljc:128-136) during the W1
review.

Review the working-tree diff vs HEAD (two files: terminal.cljc, terminal_async_accounting_test.cljc).
Verify:
1. Every allocated :submission-id is positive (1-based) and monotonic within a generation.
2. The id is EQUAL across the submit effect, the pending submission, and the acknowledged
   outcome, including retry/recovery (the reviewer-demanded regression present?).
3. Synchronous legacy accounting preserved (terminal-test unchanged suite green — author
   reports 11/38; the docstring documents the legacy zero-based ingress count split from the
   new positive async counter — judge whether that split is spec-consistent with
   dao.postgraphics.wgpu.md:134/:86 positivity or whether the sync path ALSO needs positive ids).
4. Exhaustion guard present.
5. Run yourself: timeout 120 clojure -M:test -n dao.postgraphics.terminal-async-accounting-test
   and -n dao.postgraphics.terminal-test (zsh -ic, cd the worktree). Report counts.

Verdict: APPROVE (commit+merge) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
