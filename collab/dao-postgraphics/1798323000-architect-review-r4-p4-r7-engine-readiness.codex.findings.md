# Round 4 Lead System Architect review

Reviewed the working tree on `feat/p4-r7-engine-readiness` against `f9a2075de` across the engine, WGPU compute scheduler and engine tests. Both Round 3 fixes pass their new regression cases. Two P1 paths remain open.

## P1-A — A CPU-only open grants GPU access to tick 0

[Initial custody](../../src/cljc/dao/engine.cljc#L399) · [Stage initialization](../../src/cljc/dao/engine.cljc#L730) · [Exact switch](../../src/cljc/dao/engine.cljc#L1397)

The pinned historical probe passed. After epoch 2 recovery, two CPU ticks with tick 1 pinned, and restoration of A alone, registration on B refused without changing state. The immutable lease returned the original values. Registration on restored A succeeded.

A separate probe opened `base-stage` with `initial-particles` and `{:wgpu-available? false}`. The selected backend was CPU. With no upload or restore confirmation, two independent calls from that initial state exposed the problem.

- Registering a submitted reader on `[:field/dust 0]` returned `:ok` on A at epoch 1, revision `[1 0]`.
- Switching to WGPU with exact parity available and submitting tick 1 immediately emitted `:dao.engine/step-dispatched` reading A.

`make-custody` unconditionally sets A's `:gpu-resident?` to true. Both consumers trust it. Initialize CPU-only opens without GPU residency, preserve CPU leases, and require confirmation before GPU use. The [existing pin test](../../test/dao/engine_test.cljc#L581) relies on GPU registration from a CPU open. Establish residency explicitly in its positive fixture and cover the unavailable-device case separately.

## P1-B — Optional evidence still permits a stale retry

[Public contract](../../src/cljc/dao/engine.cljc#L929) · [Status defaults](../../src/cljc/dao/engine.cljc#L975) · [Regression cases](../../test/dao/engine_test.cljc#L1800)

I ran each failing batch through its actual terminal request in epoch 1. For the explicit path I derived the flags from the compute request's submitted and execution-failed facts. For the other path I forwarded the same terminal event and pending engine correlation without the optional flags. Each retry compiled a fresh compute pass using B's custody revision and its successor against the same post-failure mock.

| Failure | With compute evidence | Without evidence |
|---|---|---|
| Compute [6 0] validation-failed | [1 0], completed | [1 0], completed |
| Readback [7 0] validation-failed | [2 0], completed | [1 0], **stale** |
| Readback [7 0] reject | [2 0], completed | halted in quarantine |
| Compute [6 0] reject | halted in quarantine | halted in quarantine |

The two validation failures both emit `:dao.nao.wgpu/refused`. The default assumes compute never submitted, even when request [6 0] already advanced B. The engine releases B with stale custody and accepts the retry. The readback rejection also unnecessarily halts a valid write when evidence is absent.

Require correlated compute evidence before releasing an ambiguous WGPU failure, or retain the target in a safe state until the outcome is known. Test omitted and partial evidence alongside the explicit cases. Keep definite CPU failures retryable. Update the failure docstring to describe quarantine.

## Verification

- JVM `dao.engine-test` on the cached test classpath passed 28 tests and 628 assertions with zero failures or errors, including epoch recovery after compute rejection.
- clj-kondo reported zero errors and warnings. cljstyle passed on all three files.
- `git diff --check f9a2075de` passed. The native Jolt-WGPU diff was empty.
- Independent probes ran in memory on the JVM with the deterministic mock. Jolt and physical GPU execution remain unverified.

**COMMIT SIGN-OFF: REJECT**
