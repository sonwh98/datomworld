# Round 5 Lead System Architect review

Reviewed the working tree of `feat/p4-r7-engine-readiness` against HEAD `f9a2075de` across `dao/engine.cljc`, `yang/postgraphics/wgpu/compute.cljc` and `test/dao/engine_test.cljc`. P1-A is closed. P1-B remains open.

## P1-B — Unknown flag values still allow stale retries

[Failure handling](../../src/cljc/dao/engine.cljc#L982) · [Regression suite](../../test/dao/engine_test.cljc#L1840)

`contains?` accepts a key whose value is `nil`. The subsequent boolean conversions interpret `nil` as a definite negative and any keyword as a definite positive. A host constructing both keys from lookups can therefore release B without knowing whether compute submitted or the write failed.

I ran the epoch 1 mock through the failing request, forwarded its actual terminal status with the pending engine correlation, and varied the two evidence values. For each admitted retry I compiled a fresh compute pass using B's custody revision and its successor against the same post-failure mock.

| Failing request | compute-submitted? | write-failed? | Released B revision | Mock retry |
|---|---|---|---|---|
| Readback [7 0] validation-failed | nil | false | [1 0] | refused, stale |
| Readback [7 0] reject | nil | false | [1 0] | refused, stale |
| Compute [6 0] reject | false | nil | [1 0] | refused, stale |
| Compute [6 0] validation-failed | :unknown | false | [2 0] | refused, stale |

The readback cases lose an actual advance to [2 0]. Compute rejection releases a failed write. Compute validation failure invents an advance. All four leave the engine running and admit another dispatch.

Require both WGPU values to be booleans before resolving a failure. Route missing, nil and other non-boolean values through the existing quarantine path. Add regression assertions for no same-epoch dispatch in these cases. Preserve explicit false and the CPU retry path.

**Passing controls.** For each of the four failures, omitting either key or both halted in quarantine. With both booleans derived from the compute request's submitted and execution-failed facts, compute rejection quarantined and the other three retries completed.

## P1-A — CPU-only initial custody fixed

[Initial custody](../../src/cljc/dao/engine.cljc#L399) · [Regression](../../test/dao/engine_test.cljc#L1740)

I tested explicit CPU and requested WGPU with device availability both true and false, withholding exact parity at open. All four selected CPU, refused a tick-zero GPU reader without state changes and granted a CPU buffer lease. With the lease held, switching to exact WGPU blocked dispatch until confirmation. After confirmation, reader registration and dispatch succeeded. A separate CPU failure without evidence retried through publication in each case.

## Verification

- JVM `dao.engine-test` passed 29 tests and 663 assertions with zero failures or errors.
- clj-kondo reported zero errors and warnings. cljstyle passed on all three files.
- `git diff --check f9a2075de` passed. The native Jolt-WGPU diff was empty.
- Independent probes used the deterministic JVM mock. Jolt and physical GPU execution remain unverified.

COMMIT SIGN-OFF: REJECT
