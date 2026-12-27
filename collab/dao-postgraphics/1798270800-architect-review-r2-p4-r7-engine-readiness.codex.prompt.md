Round-2 Lead System Architect read-only review of `feat/p4-r7-engine-readiness` in `/Users/sto/workspace/datomworld-p4-r7-readiness` against `f9a2075de`.
Do NOT edit any files.

All 2 P1s and 3 P2s from your Round-1 review (`1798267500-architect-review-p4-r7-engine-readiness.codex.findings.md`) have been fixed:
1. P1 #1 (`engine.cljc`): `submit-tick` gates `:wgpu` dispatch on `:readable` custody (refusing `:buffer-needs-restore` when `:needs-restore`), and `replay-from-checkpoint` / `switch-backend` no longer auto-confirm restore.
2. P1 #2 (`engine.cljc`): Post-submission readback failures reconcile the physical buffer's `:revision` counter (distinct from pre-submission refusal), enabling clean fresh retry against `dao.nao.wgpu.mock` without `:stale`.
3. P2 #1 (`engine.cljc`): Same-generation replay checks `(:inputs retained)` even when output digest matches, rejecting altered inputs with `:replay-inputs-mismatch` without overwriting authoritative inputs.
4. P2 #2 (`engine.cljc`): Finite defaults for `:max-retained-ticks` / `:max-published` (and rejects `:max-published < 2`).
5. P2 #3 (`engine_test.cljc`): End-to-end integration test consumes actual correlated mock readback bytes (and tests both successful publication and failed-readback retry without `:stale`), plus fixed unused binding `s3`.

Verification already run green:
- `clojure -M:test -n dao.engine-test`: **24 tests, 532 assertions, 0 failures, 0 errors**.
- `clj-kondo`: `errors: 0, warnings: 0`.
- `cljstyle check`: exit 0.
- `git diff --exit-code f9a2075de -- native/jolt-wgpu/`: exit 0.

Please inspect the diff, independently verify all 5 findings are resolved with zero regressions, and conclude with `COMMIT SIGN-OFF: APPROVE` or `COMMIT SIGN-OFF: REJECT`.
