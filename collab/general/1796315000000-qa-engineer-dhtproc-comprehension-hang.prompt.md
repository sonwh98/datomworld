Created-GMT: 2026-12-05 12:0x GMT
Created-Local: 2026-12-05 19:0x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (the failures cluster there: run5c + run7; green in run6b and isolated runs)
Task-ID: 1796315000000-qa-engineer-dhtproc-comprehension-hang

# Task: attribute the INTERMITTENT filtered-comprehension hang (dht_process_test.clj:1314)

Role: QA, TDD and Verification Engineer

## Evidence of record — this row is FLAKY, ~50% under nightly load

`yin.repl.dht-process-test/prompt-returns-after-filtered-comprehension-assignment-test`:
- run5c (20261203-1349): FAILED (row :1305, same hang)
- run6b (20261205-0536): slow tier red=0 — row PASSED
- run7 (20261205-1717): FAILED ×2 (:1314 hang + :1317 no output):
  `expected (:exited bug) actual false` — the comprehension session hung on
  the filtered comprehension submission and never exited; no `[4, 16, 36, 64, 100]`
  output captured.
- Isolated countersign runs (2× at 3cce6c0a, 1× at f7a61a0d): PASSED every time.

The test's own docstring names it: "THE BUG: the comprehension session never
exited; it hung on the filtered comprehension submission." So the test asserts
post-fix behavior; the hang is the bug resurfacing intermittently.

## Mission (attribute the intermittency)

1. Fresh worktree at `origin/master`. Run the namespace 6-10 times in a loop
   on the host, both unloaded and under synthetic load, and record the
   pass/fail sequence — establish the flake rate and whether load is the
   trigger.
2. When it hangs: capture WHERE. The session is a real `yin.repl.main`
   child process over the dht loopback path; on hang, dump the child's
   stack (jstack <child-pid>) and the parent's wait state. Identify whether
   the hang is (i) the REPL's comprehension evaluation deadlocking (e.g. a
   lazy-seq/agent/future interaction on the filtered comprehension path),
   (ii) a prompt/read-line race after the comprehension submission, or
   (iii) a dht transport stall unrelated to comprehension.
3. Classify: (c) production defect — intermittent deadlock/hang in the REPL
   comprehension path (expected; STOP with the stack evidence and the causal
   mechanism — route the fix to the yin.repl seat), or (d) test timing
   (if the test's wait timeout is simply too short under load — say so with
   the measured distribution; a timeout bump would be (a)-scope).
4. Fix authority: (d)-timeout only, within `test/yin/repl/dht_process_test.clj`.
   (c) → STOP, findings with stacks.

## Verification (scoped only)

The pass/fail loop evidence; the captured hang stack; rc per run.

## Deliverables

Branch `fix/dhtproc-hang-timeout` if (d); findings
`collab/general/1796315000000-qa-engineer-dhtproc-comprehension-hang.codex-gpt-6.1-terra.findings.md`.
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
