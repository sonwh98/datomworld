Created-GMT: 2026-12-03 03:4x GMT
Created-Local: 2026-12-03 10:4x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (the red reproduced there, isolated)
Task-ID: 1796106000000-qa-engineer-dht-process-reader-462

# Task: attribute and fix the dht-process loopback reader red (1F, reproduced isolated)

Role: QA, TDD and Verification Engineer

## Evidence of record

`clojure -M:test -n yin.repl.dht-process-test` on jupiter at master `d3fb4565`
(isolated, unloaded) → Ran 5 tests / 143 assertions / **1 failure**:

```
FAIL in (separate-jvm-processes-exchange-content-over-loopback) (dht_process_test.clj:462)
plain Clojure in this JVM loads the same index over UDP and the reader's host functions answer the same
expected: #{[answer] [4242]}   (the reader-d host-function answers)
actual:   reader-d stayed fetch-only listening; no [answer] row recorded
```

Also seen in the nightly (run-id 20261203-03, same namespace red).

## Prime suspect (bisect this first)

`guile/repl-dw` merged the jolt-guile backend INTO the yin.repl launchers
(`20dbfe76` merge; relay note `collab/jolt/1795937400000-guile-repl-launcher-relay.md`:
"`bb yin-repl --backend jolt-guile` consumes the Guile executable exported by
`bb bootstrap:jolt`; the launcher checks child identity and dispatches to the
fork's source-backed memory-store session"). This test spawns REAL
`yin.repl.main` reader processes through those launchers — the reader-d
behavior change is the first-order suspect. Bisect: run the failing test at
the pre-merge head (checkout `20dbfe76`~1's parent, i.e. before
`fix/closure-drift-p4` lineage landed — find the exact pre-guile-launcher
head via `git log --oneline -- src/clj/yin/repl/host/ src/clj/yin/repl.cljc`)
vs at `d3fb4565`.

## Mission

1. Fresh worktree at `origin/master` (`bb gen:antlr`).
2. Reproduce isolated (should, per above), capture reader-d's full stdout —
   what does it do after `listening`? Does the [answer] fetch reach it and
   stall (payload mismatch? memory-store session missing the index? child
   identity check rejecting the plain-Clojure reader?).
3. Bisect per the suspect line. Classify: (a) stale golden — ONLY if the
   launcher contract legitimately changed what a plain-Clojure reader answers
   (cite the contract lines); (b) pin drift; (c) production regression from
   the guile-launcher merge (STOP, findings with the exact causal commit);
   (d) environment.
4. Fix authority: (a) only, within `test/yin/repl/dht_process_test.clj`.
   (c) → findings only; the fix routes back to the guile seat.

## Verification (scoped only)

Isolated rc before/after each probe; the bisect arm's rc; kondo clean if you
edit.

## Deliverables

Branch `fix/dhtproc-462` if (a); findings
`collab/general/1796106000000-qa-engineer-dht-process-reader-462.codex-gpt-6.1-terra.findings.md`.
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
