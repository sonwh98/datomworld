Round-3 Lead System Architect read-only review of `feat/p4-r7-engine-readiness` in `/Users/sto/workspace/datomworld-p4-r7-readiness` against `f9a2075de`.
Do NOT edit any files.

All 2 P1s and 1 P2 from your Round-2 review (`1798270800-architect-review-r2-p4-r7-engine-readiness.codex.findings.md`) have been fixed:
1. P1 #1 (exact-mode backend switching bypassed physical restore): engine now requires evidence of physical GPU residency before GPU dispatch following CPU execution (exact-mode switch / confirm-restore path); new regression test `r7-regression-exact-mode-switch-requires-gpu-residency` (engine_test around line 1598) covers the reproduced sequence (recover to epoch 2 -> switch CPU -> CPU tick -> switch WGPU -> submit refuses until confirm-restore; plus GPU-written-buffer round-trip stays resident).
2. P1 #2 (post-submission rejection left physical revision at [1 0] -> stale retry): physical revisions are reconciled for every confirmed submission independently of publication; new regression `r7-regression-parity-rejection-reconciles-physical-revision` (around 1661); the integration failed-readback block now forwards the mock's ACTUAL `:dao.nao.wgpu/execution-failed` event (not a manual `:readback-failed` translation), correlated to the rb request/epoch (~1819-1830); retry succeeds without `:stale`.
3. P2 #3 (mock-fact selected evidence by event type only): `mock-fact` now takes `[traces event request epoch]` and matches all three; all call sites updated; negative correlation coverage re-stamps every `:readback-ready` fact to request [999 0] epoch 999 and asserts `mock-fact` returns nil (~1764-1781).

Verification run green by the orchestrator:
- `clojure -M:test -n dao.engine-test`: 26 tests, 574 assertions, 0 failures, 0 errors (baseline was 24/532; +2 deftests).
- `clj-kondo`: errors: 0, warnings: 0.
- `cljstyle check` on both files: exit 0.
- `git diff --exit-code f9a2075de -- native/jolt-wgpu/`: exit 0.

Please inspect the diff vs `f9a2075de` (src/cljc/dao/engine.cljc, src/cljc/yang/postgraphics/wgpu/compute.cljc, test/dao/engine_test.cljc), independently verify all 3 findings are resolved with zero regressions (including your own adversarial probes), and conclude with `COMMIT SIGN-OFF: APPROVE` or `COMMIT SIGN-OFF: REJECT`. Write the findings to `collab/dao-postgraphics/1798313000-architect-review-r3-p4-r7-engine-readiness.codex.findings.md` (that path is allowed; read-only otherwise).
