# Round 3 Lead System Architect review

Reviewed the working tree on `feat/p4-r7-engine-readiness` against `f9a2075de`. Two P1 issues remain. The Round 2 P2 is resolved.

## P1 — GPU readers can still bind a CPU-only revision

[Physical matching](../../src/cljc/dao/engine.cljc#L515), [reader registration](../../src/cljc/dao/engine.cljc#L585), [exact switching](../../src/cljc/dao/engine.cljc#L1347)

The original active-buffer dispatch probe now passes. After epoch 2 recovery and one CPU tick, WGPU submission refuses with `:buffer-needs-restore` until confirmation. The GPU-written round trip also passes.

An independent probe kept a historical revision alive across the switch.

1. Recover an exact WGPU stage into epoch 2 and switch to CPU.
2. Run tick 1 and acquire a lease on `[:field/dust 1]`. Run CPU tick 2 with that lease held.
3. Switch to WGPU and confirm the active restore on `:buf/a`.
4. Call `register-submitted-reader` for `[:field/dust 1]`.

The engine returned `{:status :ok, :buffer :buf/b, :buffer-epoch 2, :buffer-revision [2 0]}` while B still had `:gpu-resident? false`. Only A was restored. The physical match checks epoch, revision, tick and readability but omits residency. A GPU reader can therefore consume absent or stale bytes.

Require residency for GPU reader registration and any lease that promises GPU backing. Preserve immutable CPU access. Add the pinned historical case and verify the refusal leaves custody unchanged.

## P1 — Terminal event type cannot establish compute submission or buffer reuse

[Release](../../src/cljc/dao/engine.cljc#L478), [failure classification](../../src/cljc/dao/engine.cljc#L936), [mock outcomes](../../src/cljc/dao/nao/wgpu/mock.cljc#L47), [failed writes](../../src/cljc/dao/nao/wgpu/boundary.cljc#L1194)

The parity rejection and actual readback `:execution-failed` regressions pass. The engine still assumes every `:refused` precedes the write and every other definite failure advances it. The compute and readback commands fail independently.

I executed the test batch through the failing command, selected its actual terminal fact by event, request and epoch, and forwarded its status with the pending engine correlation. I resubmitted tick 1 and compiled a fresh pass using the retry state's B revision and its successor.

| Mock override in epoch 1 | Terminal event | Engine B | Retry |
|---|---|---|---|
| Compute [6 0] validation-failed | refused | [1 0] | completed |
| Readback [7 0] validation-failed | refused | [1 0] | **stale** |
| Readback [7 0] reject | execution-failed | [2 0] | completed |
| Compute [6 0] reject | execution-failed | [2 0] | **stale** |

For the refused readback, compute had already submitted. A control retry against the same mock at [2 0] completed. For compute rejection, the boundary marks failed writes unreadable. Both [1 0] and [2 0] returned stale, yet the engine freed B for reuse.

Track correlated compute submission and failed-write validity separately from the readback outcome. Preserve the advanced revision on readback refusal. Keep unreadable targets out of circulation until restored or replaced. Cover both failures with retries derived from custody.

## P2 — Mock evidence correlation resolved

[Selector](../../test/dao/engine_test.cljc#L149) and [integration coverage](../../test/dao/engine_test.cljc#L1764) match event, request and epoch. Independent readback probes accepted [7 0] at epoch 1 and rejected a wrong request alone, a wrong epoch alone and both together.

## Verification

- JVM `dao.engine-test` via the cached test classpath passed 26 tests and 574 assertions with zero failures or errors.
- clj-kondo reported zero errors and warnings. cljstyle passed on all three changed source and test files.
- `git diff --check f9a2075de` passed. The native Jolt-WGPU diff was empty.
- Probes ran in memory against the JVM and deterministic mock. Jolt and physical GPU execution remain unverified.

**COMMIT SIGN-OFF: REJECT**
