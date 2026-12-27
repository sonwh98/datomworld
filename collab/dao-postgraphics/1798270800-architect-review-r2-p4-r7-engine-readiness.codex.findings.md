# Round-2 Lead System Architect Review

**Branch** `feat/p4-r7-engine-readiness`  
**Baseline** `f9a2075de`

## Independent verification

| Check | Result |
|---|---|
| JVM engine tests | PASS — 24 tests, 532 assertions |
| clj-kondo | PASS — 0 errors, 0 warnings |
| cljstyle | PASS |
| Native Jolt-WGPU unchanged | PASS |
| `git diff --check` | PASS |
| Additional adversarial probes | **FAIL** |

## Round-1 finding disposition

| Finding | Status |
|---|---|
| P1 #1 — Restore custody | **Partial** |
| P1 #2 — Physical revision reconciliation | **Partial** |
| P2 #1 — Authoritative replay inputs | Resolved |
| P2 #2 — Finite history budgets | Resolved |
| P2 #3 — Correlated mock integration | **Partial** |

## Remaining findings

### P1 — Exact-mode backend switching bypasses physical restore

[engine.cljc:465–474](src/cljc/dao/engine.cljc#L465), [1323–1326](src/cljc/dao/engine.cljc#L1323)

Independently reproduced the following sequence.

1. Recover the WGPU device into epoch 2.
2. Switch to CPU in exact mode.
3. Complete one CPU tick without physical upload.
4. Switch back to WGPU.
5. Submit tick 2.

The engine emitted:

```clojure
{:event :dao.engine/step-dispatched
 :backend :wgpu
 :read-buffer :buf/b
 :tick 2}
```

CPU completion marks the buffer readable, and exact-mode switching preserves that custody without establishing GPU residency.

**Required fix:** Require evidence of physical residency before GPU dispatch following CPU execution.

### P1 — Post-submission rejection still permits stale retries

[engine.cljc:920–945](src/cljc/dao/engine.cljc#L920), [962–1011](src/cljc/dao/engine.cljc#L962), [engine_test.cljc:1673–1686](test/dao/engine_test.cljc#L1673)

The explicit `:readback-failed` path reconciles revisions correctly. Two independently reproduced paths still fail.

| Scenario | Engine revision | Mock retry |
|---|---|---|
| Rejected readback forwarded as its actual `:execution-failed` event | `[1 0]` | `:stale` |
| Successful readback rejected for parity violation | `[1 0]` | `:stale` |

Both occur after the compute pass advances the physical revision to `[2 0]`.

The integration test manually translates the mock failure into `:readback-failed`. The parity-rejection path independently demonstrates the remaining custody defect.

**Required fix:** Reconcile physical revisions for every confirmed submission, independently of whether its result qualifies for publication.

### P2 — Integration test does not enforce result correlation

[engine_test.cljc:149–153](test/dao/engine_test.cljc#L149), [1635–1656](test/dao/engine_test.cljc#L1635)

The test now consumes actual mock bytes. However, `mock-fact` selects evidence solely by event type.

I performed an in-memory mutation that changed every returned `:readback-ready` fact to an incorrect request and epoch.

```clojure
{:dao.nao.wgpu/request [999 0]
 :dao.nao.wgpu/epoch 999}
```

The integration test still passed **38 assertions, 0 failures, 0 errors**.

**Required fix:** Match evidence against the scheduled request and fencing epoch before constructing the engine completion fact. Add negative correlation coverage.

## Verdict

**0 P0 · 2 P1 · 1 P2**

The replay-input and history-budget fixes are verified. Physical custody, retry consistency, and result correlation remain incomplete despite the green standard suite.

Jolt execution and native GPU behavior remain unverified. No files were edited.

**COMMIT SIGN-OFF: REJECT**