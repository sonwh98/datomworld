# Second-opinion adversarial review — Track 4 `feat/p4-r7-engine-readiness`

Role: Independent cross-family reviewer (Gemini Neon High). READ-ONLY except your findings file.

## Context
Worktree: /Users/sto/workspace/datomworld-p4-r7-readiness, branch feat/p4-r7-engine-readiness (baseline f9a2075de). Uncommitted working diff modifies:
- src/cljc/dao/engine.cljc
- src/cljc/yang/postgraphics/wgpu/compute.cljc
- test/dao/engine_test.cljc

This is the P4-R7 engine readiness round (`dao.engine` deterministic simulation contract: exact/visual modes, checkpoint verification, A/B buffer custody, fair compute scheduling) in its 5th codex review round. History of findings (all in the worktree's collab/dao-postgraphics/, read the latest at minimum):
- R2 REJECT: exact-mode backend switching bypassed physical restore; post-submission rejection left rev stale; mock-fact lacked correlation.
- R3 REJECT: GPU readers could bind CPU-only revision (residency omitted from physical match); terminal event type couldn't establish compute submission / buffer reuse (quarantine needed).
- R4 REJECT: CPU-only open granted GPU access to tick 0 (`make-custody` unconditionally `:gpu-resident? true`); optional `:compute-submitted?`/`:write-failed?` evidence defaults still permitted stale retries.
- Current state (after R10 fix): CPU-only opens start without GPU residency; terminal-failure branch requires BOTH evidence flags for a `:wgpu` failure, omitted/partial -> quarantine (`:failed-write` + `:halted-quarantine`); CPU failures always free unchanged; tests extended accordingly.

Orchestrator verification: `clojure -M:test -n dao.engine-test` -> 29 tests / 663 assertions / 0 failures, clj-kondo 0/0, cljstyle exit 0, native ABI diff 0.

## Task
Independently review the diff (git -C worktree diff f9a2075de) for correctness and regressions, adversarially probing for remaining gaps in:
1. Custody/residency invariants: can a GPU reader/lease/dispatch still bind a buffer that lacks physical GPU residency (any path — recovery, switch, restore, checkpoint replay, lease, reader registration)? Can CPU-only access leak to GPU? Can a refused registration/lease mutate custody?
2. Failure handling: for every combination of compute/readback outcome (validation-failed refused, execution-failed reject, readback refusal, parity rejection, lost) is the physical revision / quarantine / unreadable state correct such that no stale retry and no premature reuse is possible? Any case where evidence is misclassified or a target is freed with stale custody?
3. The four-case table from R4 and the new omitted/partial-evidence cases — do the tests genuinely assert them? Any vacuous/weakened assertions?
4. `yang.postgraphics.wgpu.compute` changes — scheduler/custody consistency, any portability issue (`.cljc` reader conditionals `:cljd` before `:clj`), no OS branches.
5. Anything all prior reviews missed.
You may run `clojure -M:test -n dao.engine-test` in the worktree to confirm (do not modify files).

Write findings to collab/dao-postgraphics/1798329000-reviewer-second-opinion-track4.gemini-4-neon-high.findings.md inside /Users/sto/workspace/datomworld-p4-r7-readiness. Conclude with `SECOND OPINION: CLEAN` or `SECOND OPINION: ISSUES` (severity-ranked).
