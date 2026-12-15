Created-GMT: 2026-12-14 19:02:00 GMT
Created-Local: 2026-12-15 02:02:00 +0700 (ICT, Asia/Bangkok)

# Task: review follow-up — agy transient-boundary patch (mob leader)
Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: glm-5.4 | Assigned: 2026-12-15 02:02:00 +0700 | Status: active | Rationale: resume the round-2 reviewer session (80f122d0-b406-43a3-b858-4b92f7a4fa2a) — family-independent from the new Gemini author, and it holds the round-2 evidence context.

Resume your session for a NEW change scope in a DIFFERENT worktree:
/Users/sto/workspace/datomworld-yinvm-mob-agy (branch transient-boundary-agy, base 0c0c96e4).
READ-ONLY again: do not edit, create, commit, or revert anything.

## What you are reviewing

A three-lane mob tested whether the round-2 transient hot-loop compute win (2.2–4.3×) can
survive effects once boundaries are made cheap. The leader patch (gemini-4-carbon-high via agy)
implements M1 inline effect ops / M2 O(1) park-resume round-trips (IEditableCollection-only
snapshots) / M3 selective freeze in
`src/cljc/yin/vm/debruijn/register.cljc` and `src/cljc/yin/vm/debruijn/stack.cljc`
(git diff, 1,306 lines) plus a NEW test file `test/yin/vm/debruijn/transient_boundary_test.cljc`.

- Mob record with reconciled numbers: `collab/yin-vm/1797274652000-mob-record-transient-boundary.md`
- Patch under review: `collab/yin-vm/1797261830000-engineer-transient-boundary-mob.agy.candidate.patch`
- Raw sweep CSVs (orchestrator-run, serial): `collab/yin-vm/transient-boundary-mob-sweeps/agy/{agy-jvm,agy-node,agy-dart}.log`
- Original contract: `collab/yin-vm/1797261830000-engineer-transient-boundary-mob.agy.prompt.md`
- Round-2 baseline you reviewed: worktree /Users/sto/workspace/datomworld-yinvm-transient
  (evidence under its collab/yin-vm/1797247858000-…r2.evidence/ and findings)

Orchestrator verification already done (do NOT re-run test suites or benchmarks): the patch
passes register-test 29/116, stack-effects-test 30/203, and both harness verify probes in this
worktree; every median in the mob record was computed from the raw CSVs by the orchestrator;
semantic control rows track the round-2 baseline within 1–5%.

## Review questions (adversarial; cite file:line or raw-data evidence)

1. **§3 invariants on the REAL patch**: zero escaping transients (returned state, continuation
   payloads, wait-set/parked/store entries, ex-data); multi-shot call/cc resumed 2+ times from
   the SAME capture; E/frames never transient; step/run equivalence preserved (IVM/step +
   step1 untouched?). Inspect the diff line by line.
2. **Mechanism fidelity**: is M2 actually O(1) on every boundary path (no hidden `into []`,
   no subvec/array-map snapshots, no per-instruction materialization)? Is any effect op still
   falling back to step1 on a hot path?
3. **Correctness holes the focused tests might miss**: register ids that are sparse or
   non-integer (the qwen lane's exact bug — dense-window nth); fuel-exit mid-effect; :park
   inside :current-continuation; resume into a segment whose window size differs from capture.
4. **The one W5 miss**: agy Node register W5 7.100 ms vs baseline 6.393 ms (0.90×). Data or
   plausible mechanism for why Node register W5 stayed below 1 while Dart/JVM cleared?
5. **Landing readiness**: is this patch safe to merge to master as an optimization with known
   JVM compute parity-ish (0.82–0.92×), or does anything (correctness, portability, test
   coverage) block it?

Do not re-run benchmarks or suites. Static analysis + raw-data cross-checks only.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report actionable findings as:
P0-P3 | file:line | evidence | concrete fix
State "No actionable findings" when appropriate. Close with an explicit statement of whether
the patch is ready to commit, and any conditions.
