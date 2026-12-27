# Round 8 Lead System Architect review

Reviewed the working tree of `feat/p4-r7-engine-readiness` against `f9a2075de`. The six original cases pass. Extended JVM probes found one unsafe buffer reuse and three additional gaps. The first two concern recovery and replay across the full branch. I have not attributed their introduction to R13.

## P1 — A late retirement can free a live reader after epoch recovery

[Registration and retirement](../../src/cljc/dao/engine.cljc#L625-L675) identify a submission by [[field-id tick] reader-id]. Recovery reuses the checkpoint key. The registration response includes the epoch, but retirement takes no epoch or unique registration token.

1. Open exact WGPU with two buffers in epoch 1. Register :display on [:field/dust 0] and complete tick 1.
2. Recover to epoch 2, confirm restore, register :display again on [:field/dust 0], then complete tick 1. A remains pinned.
3. Deliver the old retirement for [:field/dust 0] and :display. I observed can-reuse-buffer? on A change from false to true. The next submission immediately selected A for tick 2 while the epoch-2 reader was still live.

This violates [the reuse rule](../../docs/design/dao.postgraphics.v11.md#L208). Return a unique registration token and require it at retirement before touching either published or custody state. Cover a late old completion followed by the genuine completion. Epoch alone would leave same-epoch re-registration vulnerable to duplicate retirement.

## P2 — Replay drops a surviving CPU lease

[Publication](../../src/cljc/dao/engine.cljc#L1119-L1153) replaces the entry with an empty lease set. Complete tick 1 from checkpoint 0, acquire :cpu on tick 1, recover to epoch 2 and confirm. The lease survives recovery. Replaying identical tick 1 clears it. Completing and verifying tick 2 then prunes tick 1, and release returns :unknown-revision. This loses retention bookkeeping even though a consumer may still have immutable values. Preserve outstanding leases on identical republication and keep distinct content identities separate or block replacement while leased. Test through prune and release.

## P2 — Stale restore evidence does not reliably quarantine

The [restore contract](../../src/cljc/dao/engine.cljc#L1346-L1364) promises quarantine on mismatch. After a physical patch to [2 0], I reported [7 0] and compiled with that revision. The mock refused the compute pass with :stale. Forwarding the correlated :dao.nao.wgpu/refused with :reason :stale, :compute-submitted? false and :write-failed? false left the stage :running, the target reusable and the next dispatch admitted. [Failure handling](../../src/cljc/dao/engine.cljc#L969-L1046) ignores the refusal reason. Missing evidence happens to quarantine. Definite non-submission protects against this write but cannot reconcile the stale read. Route correlated stale revision refusals to quarantine or explicit resynchronization and test the engine transition with both flags supplied. The existing [negative control](../../test/dao/engine_test.cljc#L1834-L1844) stops at the mock.

## P3 — Explicit nil silently confirms a restore

[confirm-restore](../../src/cljc/dao/engine.cljc#L1378-L1388) uses some? for both presence and validity. After one CPU tick and a patch of B to [2 0], {:restored-revision nil} returned :restore-confirmed with [1 0]. Distinguish omission from a supplied invalid value and leave restore pending for explicit nil. The [0 0] test covers only a non-nil invalid pair.

## Original findings and design judgment

- P1-1 passed across different ticks. Retiring tick 0 against a tick-2 reader after tick 3 left state unchanged and tick 4 backpressured with :buffers-pinned.
- P1-2 passed at recovery. Both checkpoint and non-checkpoint published GPU reader sets cleared and the CPU lease remained until replay.
- P1-3 passed for honest reports. Separate logical and physical revisions preserve exact-mode continuity without inventing a device loss. In independent mock passes after 1 through 6 CPU ticks, both ping-pong directions wrote [2 0]. Logical revisions coincided at one tick and failed :stale at 2 through 6. Keep the split and optional host report, with the validation and failure handling above.
- P2-1 passed for both loss spellings in both fields. Foreign requests left state unchanged. Matched facts cleared pending work, quarantined B with :device-lost and halted.
- P2-2 passed in both modes with missing, false and available capability. Exact switching to CPU after loss refused with :quarantine-requires-epoch-recovery.
- P3-1 now checks [custody :pins](../../test/dao/engine_test.cljc#L658). The separate suggestion to derive positive failure flags from mock facts remains optional test hardening.

## Verification

Independent JVM run using the existing cached test classpath passed 34 tests and 1,153 assertions with zero failures or errors. Additional probes ran in memory using the engine-test fixtures and mock. git diff --check f9a2075de passed. The tracked diff covers engine, compute and engine tests only. Dart and Node results are supplied by the worker. I did not rerun those hosts or exercise physical GPU hardware.

COMMIT SIGN-OFF: REJECT
