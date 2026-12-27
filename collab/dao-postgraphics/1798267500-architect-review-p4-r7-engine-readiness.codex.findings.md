# Lead System Architect review

**Branch** `feat/p4-r7-engine-readiness`  
**Baseline** `f9a2075de`

## Independent verification

| Check | Result |
|---|---|
| `git diff f9a2075de` | Reviewed all three files |
| `clojure -M:test -n dao.engine-test` | PASS — 22 tests, 462 assertions, 0 failures, 0 errors |
| `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | PASS — unchanged |
| `git diff --check f9a2075de` | PASS |

## Findings

**0 P0 · 2 P1 · 3 P2**

### P1 — Restore obligation can be bypassed

[engine.cljc:822–846](src/cljc/dao/engine.cljc#L822), [1240](src/cljc/dao/engine.cljc#L1240), [1303](src/cljc/dao/engine.cljc#L1303)

`submit-tick` never checks whether the active read buffer is readable. I independently reproduced a WGPU dispatch immediately following device recovery.

```clojure
:buffer-state :needs-restore
:event        :dao.engine/step-dispatched
:read-buffer  :buf/a
:backend      :wgpu
```

Additionally, `replay-from-checkpoint` and `switch-backend` call `confirm-restore` internally without physical upload evidence. Even an empty replay emits `:restore-confirmed`.

**Required fix:** Gate GPU dispatch on readable custody. Preserve the restore obligation until explicit host confirmation, including across replay and backend transitions.

### P1 — Failed readback leaves physical buffer revisions inconsistent

[engine.cljc:907–921](src/cljc/dao/engine.cljc#L907), [boundary.cljc:1353–1359](src/cljc/dao/nao/wgpu/boundary.cljc#L1353)

A successful compute submission advances the boundary's physical buffer revision. A subsequent readback failure frees the engine's write buffer without reconciling that revision.

I reproduced this using the new integration fixture with a rejected readback followed by a fresh-request retry of the compute pass. The mock boundary returned `:dao.nao.wgpu/refused` with `:reason :stale`.

**Required fix:** Distinguish pre-submission refusal from post-submission readback failure. Reconcile physical revisions or require reconstruction before reuse. Add a mock-backed retry regression.

### P2 — Same-generation replay can overwrite authoritative inputs

[engine.cljc:772–780](src/cljc/dao/engine.cljc#L772), [969–1020](src/cljc/dao/engine.cljc#L969)

The input equality check applies only across generations. Same-generation replay relies exclusively on the output digest.

I reproduced successful replay with `:wind` changed from `1.0` to `1.000000001`. Both produce identical binary32 output, and the altered input replaces the retained authoritative input.

**Required fix:** Enforce retained input continuity for every generation while preserving the existing digest-mismatch diagnostic where applicable.

### P2 — History remains unbounded by default

[engine.cljc:332–339](src/cljc/dao/engine.cljc#L332), [681–682](src/cljc/dao/engine.cljc#L681), [808–820](src/cljc/dao/engine.cljc#L808)

Both limits default to `nil`, leaving ordinary stages vulnerable to the original unbounded-growth condition.

Additionally, `:max-published 1` passes validation but permanently backpressures tick 1 because the initial checkpoint already consumes the entire budget. Independently reproduced.

**Required fix:** Establish finite defaults or require an explicit bounded configuration. Reject publication budgets below two.

### P2 — Integration test synthesizes engine success independently of mock evidence

[engine_test.cljc:1450–1465](test/dao/engine_test.cljc#L1450)

The scheduler-to-mock path is exercised successfully. However, the test ignores returned readback bytes, computes the expected result independently on CPU, and constructs a successful completion fact manually.

The test can therefore pass despite incorrect readback content or broken result correlation.

**Required fix:** Supply deterministic mock readback bytes, consume the correlated evidence, and exercise both successful publication and failed-readback retry.

## Original eight-note disposition

| # | Readiness item | Assessment |
|---|---|---|
| 1 | Revision-keyed custody pins | Closed |
| 2 | Terminal refusal mapping | Partial — retry revision inconsistency |
| 3 | Explicit restore custody | Open |
| 4 | Cross-generation input continuity | Closed for cross-generation replay |
| 5 | Bounded history | Partial |
| 6 | Scheduler validation and epoch fencing | Closed |
| 7 | Jolt Scheme hoisting | Closed by static inspection |
| 8 | Compiler–scheduler–mock integration | Partial |

Jolt execution and native GPU behavior remain unverified. The JVM suite is green, but the additional probes demonstrate correctness gaps outside its coverage.

No files were edited.

**COMMIT SIGN-OFF: REJECT**