Independent cross-family CONFIRM review of the R7 continuation on `feat/earth-moon-flow-dsl` in `/Users/sto/workspace/datomworld-earth-moon-flow` against `f9a2075de`.
READ-ONLY except your findings file. Do NOT commit/merge/push.

Context: the round went through many codex review cycles; the GLM-5.4 R7 fix died mid-edit on a balance error; a codex (gpt-6.3-astra) continuation round completed it. The codex-authored continuation claims to fix all three Round-7 findings from collab/dao-postgraphics/1798353000-architect-review-r7-earth-moon-flow-dsl.codex.findings.md:
- P1 surface handoff during supersession can strand old reads or throw after successful transfer (complete supersessions before exposing a handoff point or explicitly transfer unfinished work; test all three positions with outstanding reads).
- P1 retirement can win before the unconditional dispatch increment (atomically claim dispatch only while live, CAS retry; exit without touching cursor/interpreter if retired; barrier test).
- P2 closed owner handles pass the preflight check (check for an ended ring at newest cursor before transfer without appending a probe event; reject before retiring the predecessor).
Verification claimed: 7 JVM namespaces 81 tests / 5,150 assertions / 0 failures; clj-kondo 0/0; cljstyle exit 0; git diff --check exit 0; native diff empty; Dart host compilation exit 0 + 20 Dart host tests passed. Orchestrator re-ran JVM 81/5,150, kondo, cljstyle, ABI.

Please read collab/dao-postgraphics/1798361000-fix-r7-continuation.codex.findings.md and the diff vs f9a2075de (src/cljc/datomworld/demo/earth_moon_host.cljc, earth_moon_vm.cljc, test/datomworld/demo/earth_moon_host_test.cljc). Adversarially verify:
1. P1 surface-handoff: all three handoff positions (surface fact, first supersession, last supersession) with outstanding reads; each replacement dispatched once; no stranded pending IDs; no throw after successful transfer.
2. P1 atomic dispatch claim: preemption after read without cursor/retirement atom change; retired state cannot dispatch; barrier test; only receiver handles request 1.
3. P2 closed owner: closed ring at newest cursor refused before retiring predecessor, distinct from released attachments; no probe event appended.
4. No regression in the previously fixed areas (nested pump depth counter, reply!/asset-reply! guards, boot-flow! non-owner attachments + liveness probe, exchange! guards, cursor advance inside fence); CLJD reader-conditionals intact (no bare #?(:clj ...)); no vacuous tests.
Conclude `CONFIRM: CLEAN` or `CONFIRM: ISSUES` (severity-ranked). Write findings to collab/dao-postgraphics/1798365000-reviewer-confirm-r7-earth-moon-flow-dsl.gemini-4-neon-high.findings.md inside the worktree.
