Created-GMT: 2026-11-29 07:12:00 GMT
Created-Local: 2026-11-29 14:12:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: P0 ledger fix — submission-id positivity in terminal.cljc

Role: Clojure engineer (small owed ledger fix)

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 14:12 +07 | Status: active | Rationale: darkstar codex pool available per owner; authored terminal.cljc's async accounting in P0 slice 1

## Working directory

Git worktree /Users/sto/workspace/datomworld-pt-p0fix (detached at origin/master 5216f1d2).
Run `mise trust` if bb/clojure complain.

## The ledger defect (from the W1 deepseek review)

The first submission's `:submission-id` is `0`, violating r4 §3.2/§3.1 positivity
("positive portable safe integer allocated by the terminal", dao.postgraphics.wgpu.md:134, :86).
Root cause: `src/cljc/dao/postgraphics/terminal.cljc:128-136` — the pending submission takes
its id from the pre-increment ingress counter (only the top-level counter increments).
Confirmed live: submit effect `{:submission-id 0 :req/id 6}` while the terminal's own counter
reads 1.

## Fix scope (files you may edit)

- `src/cljc/dao/postgraphics/terminal.cljc` — allocate the submission id from a dedicated
  monotonically-increasing positive counter (1-based, never 0, never reused within a
  generation; reuse/extend the existing counter discipline — read the file first and pick the
  minimal change consistent with its style).
- `test/dao/postgraphics/terminal_async_accounting_test.cljc` — add the regression: every
  allocated `:submission-id` is positive, and the id is EQUAL across the submit effect, the
  pending submission record, and the acknowledged outcome (including a retry/recovery
  scenario). Do not weaken existing assertions.

Do NOT touch: anything else. No dependency changes (STOP and report if one is needed).

## Gates (report exact commands + counts)

1. `timeout 120 clojure -M:test -n dao.postgraphics.terminal-async-accounting-test` — green
   with the new regression (expect >= 11 tests).
2. `timeout 120 clojure -M:test -n dao.postgraphics.terminal-test` — still green.
3. `timeout 120 clojure -M:test -n dao.postgraphics.wgpu-renderer-test` — still green
   (it consumes submission ids via the async path).
4. grep the repo for other `:submission-id` consumers and confirm none assumes 0-based ids
   (report the grep and what you found).

FOREGROUND only, explicit timeouts. Report: the diff summary, exact counts, and confirmation
of the grep.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
