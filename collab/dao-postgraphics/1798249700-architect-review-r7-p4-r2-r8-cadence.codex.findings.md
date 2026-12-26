## Round-7 architectural verification

**Independent test execution passed:** 63 tests, 1,080 assertions, 0 failures, 0 errors. Verified `native/jolt-wgpu/` remains unchanged against `cc1771b37`.

Both original Round-6 counterexamples now pass. Three additional P1 defects were independently reproduced.

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `composer_flow.cljc:2067–2078,2131–2135,2287–2298` | **Release coalescing can discard a genuine release.** After releasing and regranting `:credit`, publishing a stale release at position 1 followed by a valid release at position 2 in one batch left the grant active. Pending-release tracking must account for cursor positions before treating subsequent releases as redundant. |
| **P1** | `composer_flow.cljc:1634–1654,1670–1676` | **Mandatory plan handoff can disappear silently.** With `:generation-events 10`, `:generation-bytes 2048`, the standard display fixture admitted attempt `[1 0]` but emitted no `:authored-plan`. The attempt remained pending after rotation, and another pump returned no output. Reserve output capacity before committing admission or preserve the exact pending handoff. |
| **P1** | `composer_flow.cljc:2340–2345,2638–2674` | **Control exhaustion after device execution strands successful submissions.** Under saturated control capacity, `dispatch!` successfully presented attempt `[1 0]` before throwing `:control-budget-exhausted` on `:dispatched`. Retry returned `:duplicate-attempt`, leaving the composer pending. Reserve settlement capacity before handoff or retain resumable settlement evidence without replaying device work. |

### Round-6 remediation status

| Finding | Verification |
|---|---|
| Active release following 100 unrelated releases | **Resolved for original reproduction** |
| Exhausted complete-retention gap and epoch recovery | **Resolved for original reproduction** |
| Lossless lifecycle and plan handoff under pressure | **Unresolved** |

The remaining defects violate reliable ownership transitions and exactly-once handoff settlement under §4.2.

Read-only verification completed. No source or test files edited.

COMMIT SIGN-OFF: REJECT