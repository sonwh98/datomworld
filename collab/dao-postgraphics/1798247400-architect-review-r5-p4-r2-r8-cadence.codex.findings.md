## Round-5 architectural verification

**Independent test execution passed:** 59 tests, 965 assertions, 0 failures, 0 errors. Verified `native/jolt-wgpu/` is unchanged against `cc1771b37`.

Two P1 defects remain, both reproduced through independent runtime probes.

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `composer_flow.cljc:1603–1614,1953–1955,1967–1976,2224,2484` | **Control overflow introduces unbounded residency.** With an open tick and hard limits of 4 events / 1,024 bytes, 100 releases and 100 explicit gaps retained 102 lifecycle entries and 202 outputs. Control overflow reached 300 events / 41,331 bytes, while generation residency reported only 4 events / 134 bytes. Bound control retention independently, include it in residency metrics, and provide a safe rotation or abort path under sustained pressure. |
| **P1** | `composer_flow.cljc:1542–1546,2018–2026,2313–2315` | **Complete-retention device gaps can still bypass freezing.** With `:device-retention :complete`, an exhausted generation rejects `[:facts 1 {:kind :gap}]` with `:generation-exhausted`. The composer remained unfrozen and a sibling physics submission succeeded. Classify explicit device gaps as mandatory control evidence and fence authority independently of ordinary fact admission. |

### Round-4 remediation status

| Finding | Verification |
|---|---|
| Shared freeze and recovery enforcement | **Resolved** |
| Stale teardown authority | **Resolved** |
| Cross-arbiter attempt deduplication | **Resolved** |
| Control evidence and bounded lifecycle progress | **Partial** |

The original Round-4 counterexamples now pass. The two additional pressure scenarios prevent architectural approval under §4.2.

Read-only verification completed. No source or test files edited.

COMMIT SIGN-OFF: REJECT