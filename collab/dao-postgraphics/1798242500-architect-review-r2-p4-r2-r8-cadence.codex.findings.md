## Round-2 architectural verification

**P1 blockers remain.** The revised implementation resolves several Round-1 findings, but recovery, ownership, and bounded residency still have correctness gaps.

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `composer_flow.cljc:321–327,376–394` | **Canonical ownership remains bypassable.** Two arbiters opened from the same original immutable device value can independently claim different writers. `claim-writer!` checks arbiter-local identity. Require a shared, boundary-enforced lease and test independent opens against the same host. |
| **P1** | `composer_flow.cljc:536–539,707–723` | **Device loss can make recovery impossible.** `delivered` removes `::writer` from a lost or closed device, but `reconcile!` retrieves the canonical device ID exclusively from that removed lease. A valid replacement then fails with `:device-mismatch`. Preserve canonical identity independently of lease validity. |
| **P1** | `composer_flow.cljc:83–86,1016,1234–1256` | **Complete device-fact generations bypass ingress limits.** `finite-streams` excludes the device-fact channel even when configured with `:device-retention :complete`. Unpumped facts can accumulate without generation accounting or admission limits. |
| **P1** | `composer_flow.cljc:123–138,1185–1192,1235–1256` | **Byte limits are not hard bounds.** History windows always retain their newest item regardless of size. Generation admission checks existing occupancy before charging the incoming payload. A single oversized record can exceed either budget arbitrarily. |
| **P1** | `composer_flow.cljc:273–276,659–668` | **Display attempt validation remains bypassable.** A nil `attempt-id` skips `attempt-refusal` entirely. Additionally, the closed-plan path renumbers supplied commands without verifying their embedded attempt against the selection. Require a valid, matching attempt before reservation. |
| **P2** | `composer_flow.cljc:832–839,1604–1613` | **Concurrent close can report success without teardown.** An occupied slot returns `:teardown :busy`, yet `close!` marks the session closed and returns the Flow outcome independently. Preserve a retryable closing state until teardown settles. |

### Verified improvements

- **PASS** — Device execution moved outside retryable atom transitions.
- **PASS** — Boundary-derived receipts and explicit uncertain-handoff classification.
- **PASS** — Deferred linking and final request-address-correlation assignment for the normal display path.
- **PASS** — Ordinary loss preserves stage fencing and generation rotation resets sequence tracking together.
- **PASS** — Canonical minimum charging for snapshots, fragments, and Flow ring payloads.
- **PASS** — The revised soak checks actual mock presentation evidence, generation rotations, and boundary-proven teardown.

The reported **47 tests / 805 assertions / 0 failures** do not cover the blocking counterexamples above. This was a read-only source verification. I did not independently rerun the suite or modify files.

COMMIT SIGN-OFF: REJECT