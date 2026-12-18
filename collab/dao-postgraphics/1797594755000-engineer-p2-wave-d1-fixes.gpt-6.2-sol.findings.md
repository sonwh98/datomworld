Completed-GMT: 2026-12-18 12:01:58 GMT
Completed-Local: 2026-12-18 19:01:58 +07 (Indochina Time)
Coding-Agent: codex (gpt-6.2-sol)
Session-ID: 01a2874c-1309-7d11-baee-158dd55e8077
# Wave D1 cross-family review fixes

All nine assigned findings are covered by regressions. Commit `c2878486d01f46aaa6514a4cb30ffe408a712eeb` was pushed to `origin/feat/postgraphics-v11-p2-wave-d1`.

The scope is the eight P2 findings and Qwen P3-1 assigned in the fix brief. All nine regression tests below are in `dao.nao.wgpu.boundary-test`. The last column shows the zero-failure boundary/composer evidence recomputed after the final access-scope adjustment. JVM also included command, word, material, and both transitive audits in that rerun.

| Review item | Fix and reproduced regression | Final verification |
|---|---|---|
| Qwen P2-1 | `failed-program-and-surface-creates-release-only-after-destroy` injects two distinct program failures and two surface-configuration failures. Unpublished realized rows are quarantined before retirement, destroy effects wait for the certified prefix, and confirmed destruction debits the charges. | JVM 74 / Node 61 / Dart 61 / Jolt 61 |
| Qwen P2-2 | `one-step-refuses-read-plus-write-aliases` covers the compute read-only-storage/storage alias and render sampled/storage-texture alias. Both return correlated validation refusals before dispatch. Separate image subresources continue to work, as pinned by `planar-bindings-and-authored-mip-order`. | JVM 74 / Node 61 / Dart 61 / Jolt 61 |
| Qwen P2-3 | `two-ops-cannot-collapse-the-same-write-revision` refuses two writes to the same backing in one step. It accepts explicit consecutive revisions across two ordered steps. | JVM 74 / Node 61 / Dart 61 / Jolt 61 |
| Qwen P2-4 | `texture-creation-dimension-bounds-view-dimensions` refuses six layers for a declared `:2d` texture, malformed cube and cube-array extents, and an incompatible array view. Creation dimension survives publication and participates in exact restoration. | JVM 74 / Node 61 / Dart 61 / Jolt 61 |
| Qwen P2-5 | `depth-and-stencil-clear-loads-require-their-quantities` verifies each independent clear field and checks that the valid command still dispatches. | JVM 74 / Node 61 / Dart 61 / Jolt 61 |
| Qwen P2-6 | `retired-readback-cancel-and-failure-drop-staging` covers cancellation after completion, execution failure before and after completion, and inert late success. Staging and the pending stub are released once settled. Pre-retirement cancellation and explicit unmap or delivery blockers still retain staging until their proof. | JVM 74 / Node 61 / Dart 61 / Jolt 61 |
| Qwen P2-7 | `recovering-mock-handle-closes-current-epoch` opens an ingress, injects loss/ready into its host-owned state, then closes through the original handle. The close receipt uses the recovered epoch and the original handle refuses later appends. | JVM 74 / Node 61 / Dart 61 / Jolt 61 |
| DeepSeek P2-1 | `multisampled-target-refuses-patch-and-inline-upload` checks the same valid payload and pitch through both paths against a four-sample texture. Both return validation refusal, with the ledger intact and no executable work. | JVM 74 / Node 61 / Dart 61 / Jolt 61 |
| Qwen P3-1 | `refused-request-replays-and-cannot-be-reused` reproduces the stale-readback refusal, original-refusal replay, same-ID corrected-command conflict, fresh-ID dispatch, and replay of a host pre-dispatch refusal. | JVM 74 / Node 61 / Dart 61 / Jolt 61 |

In the final D1 matrix, this closes new review cases for invariants 1 (close), 2 (preflight and receipt-only refusal), 3 and 5 (failed create charges), 4 and 11 (readback custody), and 7 (intra-step revisions). The original four-runtime trace goldens passed without changes.

The related composer assertions compare custody apart from the bounded receipt history. The wrong-provider check now probes a fresh request and logical ID so it reaches provider validation.

## §5.1 documentation note

Under the reviewer's reading of §2 and §5.1 invariant 2, an ordered, well-formed current-epoch append that returns `:dao.stream/ok` with a device refusal consumes its request and stores its digest and disposition. “Zero effect” applies to GPU work, allocations, and committed custody. Replaying the same digest returns the refusal again without effects. A conflicting digest refuses, and stale-epoch/floor evidence and `:invalid-value`, `:full`, and `:closed` leave the receipt history unchanged. The implementation and tests adopt that reading. The ratified design text was left for the separate doc row.

## Verification

| Lane | Focused graphics run | Final access-scope confirmation |
|---|---|---|
| JVM | 255 tests, 2,293 assertions | 74 tests, 644 assertions |
| Node | 220 tests, 1,532 assertions | 61 tests, 525 assertions |
| Dart | 220 tests | 61 tests |
| Jolt `45fe5194b76c25bb94175b9eb3bff122916c82a8` | 233 tests, 1,575 assertions | 61 tests, 525 assertions |

The plane oracle ran with the accepted P3 fixture worktree and again measured **0/255** on all seven NV12/P010 SDR samples. clj-kondo, staged whitespace checks and both JVM transitive namespace audits passed. Attestation greps found no `:dao.stream.wgpu/*`, `deprecated-until`, batch entry, or live require of the deleted implementation. Requests, sequences, revisions and wide offsets still use checked u64 pairs.

The other non-blocking P3 observations in the reviews were outside this fix brief. The dimension-view compatibility policy and the P3-1 receipt semantics above are explicit for re-review.
