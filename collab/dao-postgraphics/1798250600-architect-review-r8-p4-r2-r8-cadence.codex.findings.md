## Round-8 architectural verification

**Independent test execution passed:** 66 tests, 1,113 assertions, 0 failures, 0 errors. Verified `native/jolt-wgpu/` remains unchanged against `cc1771b37`.

All three original Round-7 counterexamples now pass. Three additional P1 defects were independently reproduced.

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `composer_flow.cljc:2108–2121,2397–2409` | **Coalesced releases lose their cursor high-water mark.** An inactive release at position 2 was coalesced. After regranting the token, replaying that same position incorrectly revoked the new grant. Preserve the release cursor across coalescing, pumping and rotation. |
| **P1** | `composer_flow.cljc:1643–1665,2087–2091` | **Guaranteed settlement bypasses hard byte limits.** With `:generation-bytes 2048`, a valid pending-attempt drop carrying a 100,000-character reason was accepted. Measured generation occupancy reached **200,393 bytes**, exceeding the combined 6,144-byte hard and control allowance. Reserve bounded settlement capacity and compact or reject oversized evidence before retention. |
| **P1** | `composer_flow.cljc:2157–2161`, `composer.cljc:400–404` | **Uncorrelated success can settle an undispatched attempt.** Publishing `[:outcome 1 {:attempt-id [1 0] :result :ok}]` cleared the pending attempt and emitted `:settled` with zero device submissions. Permit nil correlation only for an explicitly authorized pre-handoff drop. |

### Round-7 remediation status

| Finding | Verification |
|---|---|
| Stale release followed by valid release | **Original reproduction resolved** |
| Mandatory authored-plan handoff | **Original reproduction resolved** |
| Settlement after successful presentation under saturation | **Original reproduction resolved** |

The revised implementation restores the previously missing handoffs, but bounded residency, release replay safety and causal settlement remain incomplete.

Read-only verification completed. No source or test files edited.

COMMIT SIGN-OFF: REJECT