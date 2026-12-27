Codex Lead System Architect verified 22 tests / 462 assertions and closed 4 of the 8 items, leaving 2 P1s and 3 P2s (+ 1 unused binding warning `s3` at `engine_test.cljc:1301`). Read `collab/dao-postgraphics/1798267500-architect-review-p4-r7-engine-readiness.codex.findings.md` first and fix all of them cleanly in `/Users/sto/workspace/datomworld-p4-r7-readiness` (do NOT commit/merge/push):

1. **P1 #1 (`engine.cljc:822-846, 1240, 1303`) — Gate GPU dispatch on readable custody & preserve `:needs-restore` until explicit host confirmation**:
   - In `submit-tick`, when backend is `:wgpu`, check that the active read buffer's custody state is `:readable` (NOT `:needs-restore`!); refuse with `{:event :dao.engine/refused :reason :buffer-needs-restore ...}` if `:needs-restore`!
   - Do NOT auto-call `confirm-restore` inside `replay-from-checkpoint` or `switch-backend` (preserve `:needs-restore` until an explicit `confirm-restore` call; update any replay/switch test that uses `:wgpu` to explicitly call `confirm-restore` before dispatching `:wgpu` steps, while `:cpu` replay works directly from checkpoint `:values`!).
2. **P1 #2 (`engine.cljc:907-921`) — Failed readback must reconcile physical buffer revisions**:
   - Distinguish pre-submission refusal (`:refused` / `:dao.nao.wgpu/refused`, where physical buffer revision did NOT advance) from post-submission readback failure (`:readback-failed` / `:dao.nao.wgpu/readback-failed`, where the compute pass ALREADY committed and advanced the physical buffer's revision on the boundary!).
   - On post-submission `:readback-failed`, advance/record the physical buffer's `:buffer-revision` (or mark it `:needs-restore` / advance its physical revision counter so a fresh retry emits `:expected-revision` matching the boundary's updated revision instead of `:stale`!). Add a mock-backed retry regression test proving that after a `:readback-failed` completion, a fresh retry against `dao.nao.wgpu.mock` succeeds without `:stale`!
3. **P2 #1 (`engine.cljc:772-780, 969-1020`) — Same-generation replay must NOT overwrite authoritative `:inputs`**:
   - When replaying a retained tick on the same generation whose output digest matches (e.g. `:wind` `1.0` vs `1.000000001` producing identical f32 output), ALSO check `(= inputs (:inputs retained))`: if digest differs, keep emitting `:replay-digest-mismatch` (preserving existing tests); if digest matches but `:inputs` differs, reject with `:replay-inputs-mismatch` instead of overwriting the retained authoritative `:inputs`!
4. **P2 #2 (`engine.cljc:332-339, 681-682, 808-820`) — Finite default history budgets & reject `:max-published < 2`**:
   - Give `:max-retained-ticks` and `:max-published` sensible finite defaults (e.g. `1024`) instead of `nil` so ordinary stages are bounded by default!
   - Reject `:max-published < 2` at `open-stage` (since tick 0 / initial checkpoint already occupies 1 entry, `:max-published 1` permanently wedges tick 1!).
5. **P2 #3 (`engine_test.cljc:1450-1465`) — Integration test must consume actual mock readback evidence & test failed-readback retry**:
   - In `r7-integration-compile-enqueue-schedule-turn-mock-execution`, supply deterministic mock readback bytes, consume the correlated readback evidence from the mock boundary (verifying actual bytes/digest rather than synthesizing success independently of mock evidence), and exercise both successful publication and failed-readback retry against the mock!
6. **Lint cleanup (`engine_test.cljc:1301`)**: Fix the unused binding `s3` warning (`_s3` or assert on `s3`).

Report exact file/line changes.
