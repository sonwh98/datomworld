# Round 6 Lead System Architect review

Reviewed the working tree of `feat/p4-r7-engine-readiness` against `f9a2075de` across [engine](../../src/cljc/dao/engine.cljc), [compute scheduler](../../src/cljc/yang/postgraphics/wgpu/compute.cljc) and [engine tests](../../test/dao/engine_test.cljc). No blocking findings or regressions observed.

## P1-B closed — Unknown evidence prevents reuse

[apply-result-fact](../../src/cljc/dao/engine.cljc#L974) checks both evidence values with `boolean?` before releasing a WGPU target. Only explicit false for `:write-failed?` and a boolean submission flag permit release. The pending backend determines whether these checks apply. [Regression coverage](../../test/dao/engine_test.cljc#L2087) exercises both refusal and execution failure.

I independently forwarded the epoch 1 mock’s actual terminal status with the pending engine correlation. All four prior counterexamples cleared the pending step, kept publication unchanged and halted with B quarantined for `:failed-write` at [1 0]. Same-epoch reset, retry and late corrected evidence left the state unchanged.

| Failing request | Submitted / write failed supplied | Observed terminal | Control with mock-derived flags |
|---|---|---|---|
| Readback [7 0] validation-failed | nil / false | refused | true / false, retry from [2 0] published |
| Readback [7 0] reject | nil / false | execution-failed | true / false, retry from [2 0] published |
| Compute [6 0] reject | false / nil | execution-failed | false / true, quarantined |
| Compute [6 0] validation-failed | :unknown / false | refused | false / false, retry from [1 0] published |

For each failure I checked 98 quarantine combinations drawn from omitted, nil, :unknown, "false", 0, 1, [], {}, true and false, excluding the two releasable pairs. All 392 checks passed. A foreign request ID left each pending step intact. All four original cases blocked dispatch after epoch 2 recovery until restore confirmation, then published tick 1 without a stale refusal. The three safe controls reused their respective post-failure mocks. All 100 CPU flag combinations retried through publication.

## P1-A remains closed

With exact parity withheld, explicit CPU and requested WGPU each selected CPU with device availability both true and false. All four refused a tick-zero GPU reader without mutation and granted a CPU buffer lease. With that lease held, switching to exact WGPU blocked dispatch until restore confirmation, then allowed reader registration and dispatch.

## Verification

- JVM `dao.engine-test` passed 30 tests and 916 assertions with zero failures or errors.
- clj-kondo reported zero errors and warnings. cljstyle passed on all three files.
- `git diff --check f9a2075de` passed. The native Jolt-WGPU diff was empty.
- Probes used the deterministic JVM mock and supplied reference readback bytes. Jolt and physical GPU execution remain unverified.

COMMIT SIGN-OFF: APPROVE
