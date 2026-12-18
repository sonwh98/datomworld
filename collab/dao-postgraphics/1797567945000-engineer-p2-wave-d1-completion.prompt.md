Created-GMT: 2026-12-18 04:25:45 GMT
Created-Local: 2026-12-18 11:25:45 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: resume of codex thread 01a2874c-1309-7d11-baee-158dd55e8077 (-m gpt-6.2-sol)
# Task: Wave D1 COMPLETION — close the deletion gate, commit, push (round 2 of 2)
Role: Frontend & Graphics Engineer (continuation of your own partial round)
Implementers:
- Status-Event: 2026-12-18 11:24 +07 | Model: gpt-6.2-sol | Status: active | Rationale: round 1 delivered core + focused verification (JVM 134/Node 37/Dart 37/Jolt 88) but left the atomic cutover open; resuming same thread by state
- Model: gpt-6.2-sol | Assigned: 2026-12-18 11:25 +07 | Status: active | Rationale: completion round — this is round 2; if it cannot close the gate, report honest partial again (orchestrator escalates after 2 incomplete rounds)

## Your round-1 state (read first)
- Your findings: `collab/dao-postgraphics/1797564472000-engineer-p2-wave-d1-cutover.gpt-6.findings.md` (in THIS worktree) — the Slice B custody parity checklist, schema/caller checklist, and §5.1 invariant-to-test matrix enumerate EXACTLY what is open. Close those items; do not re-derive.
- Governing contract: `docs/design/dao.nao.wgpu.md` (master, ratified) + brief `1797564472000-engineer-p2-wave-d1-cutover.prompt.md` + owner errata `1797564968315` (Unit-1 gate = 4-runtime mock custody parity on §5.1 invariants + migrated B/C suites + Jolt 8-suite + CPU-oracle parity; NO browser-leg dependency).
- Worktree `/Users/sto/workspace/datomworld-p2-wave-d1` @ base `2eea763c`, branch `feat/postgraphics-v11-p2-wave-d1`. Core (command/boundary/mock/composer/material callers) already on disk uncommitted.

## Completion scope (close the gate, then commit)
1. **Finish the open parity items** from your three checklists: pending + acceptance-unknown consumer schedules; command-variant goldens + render-pass golden; pipeline-signature collision negatives; import command-byte equivalence; full transitive/pending/suspended reader cases in the §5.1 matrix; workload-level CPU-oracle pixel parity for the retargeted command sequences (use the accepted P3 fixtures; ≤2/255 SDR).
2. **Coverage-before-deletion**: every deleted legacy behavior must have a migrated equivalent test GREEN first. Then delete `schema.cljc`, `custodian.cljc`, the batch-mock entry path, and their legacy tests IN THIS SAME UNIT. Relocate manifest validators to Layer-1 per the contract. Re-point `test/yang/postgraphics/dependency_test.clj`.
3. **Focused verification** (targeted, NOT full suites — full gates are the orchestrator's remote chain): the migrated `dao.nao` + `yang.postgraphics` namespaces on JVM/Node/Dart + pinned Jolt 8-suite, all green; Cargo probe compiles. Report exact counts.
4. **Commit** on the branch (format.md, e.g. `feat(nao-wgpu): atomic stream cutover — command/boundary/mock, migrated custody, legacy wire retired`), **push** `origin feat/postgraphics-v11-p2-wave-d1`. Do NOT merge/push master.
5. **Complete findings** → `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797567945000-engineer-p2-wave-d1-completion.gpt-6.2-sol.findings.md`: standard Completed header (actual thread id); the three checklists with every row CLOSED (or explicitly deferred-with-reason); §5.1 invariant-to-test matrix complete; focused-test counts; deletion manifest (files removed + their migrated coverage); attestation greps (no `:dao.stream.wgpu/*`, no `deprecated-until`, u64 pairs present).

## Rules
No new design — implement the ratified contract. If a parity item is genuinely blocked, mark it deferred-with-reason in findings (do NOT fake closure or delete uncovered legacy). Two-round limit: this is round 2; honest partial beats false completion. Suite-scale runs stay remote (orchestrator fires them); you run focused/targeted only.
