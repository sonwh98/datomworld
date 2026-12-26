## Round-4 architectural verification

**Independent test execution passed:** 55 tests, 877 assertions, 0 failures, 0 errors. `native/jolt-wgpu/` remains untouched.

Additional runtime probes reproduced four blocking defects.

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `composer_flow.cljc:699–708,894–908` | **Freeze remains arbiter-local.** After freezing one arbiter, a sibling sharing its writer ID and lease successfully submitted physics commands. Enforce freeze and recovery through the shared lease. |
| **P1** | `composer_flow.cljc:315–355,1248–1268` | **Stale teardown bypasses epoch fencing.** An epoch-4 arbiter successfully reserved teardown and permanently closed the shared epoch-5 lease. Validate epoch, stream, request fence and closed state before teardown reservation. |
| **P1** | `composer_flow.cljc:479–485,619–620,1035–1037` | **Attempt deduplication remains arbiter-local.** Reopening an arbiter against the current shared device allowed attempt `[1 0]` to present successfully twice, using requests `[2 0]` and `[3 0]`. Move the attempt high-water mark into shared epoch authority. |
| **P1** | `composer_flow.cljc:1323–1363,1733,1830–1849` | **Egress admission silently discards correctness-critical outputs.** With `:generation-bytes 8`, an explicit device gap froze the composer while leaving the arbiter unfrozen. Separately, two candidate events during an open tick with `:generation-events 2` exhausted the generation and blocked `:loss`. Preserve control evidence and reserve lifecycle progress independently of output capacity. |

### Round-3 remediation status

| Finding | Verification |
|---|---|
| Shared-lease serialization | Partial — concurrent submission serialization works, fencing remains incomplete |
| Duplicate protection independent of history | Partial — passes within one arbiter |
| Hard egress bounds and lifecycle progress | Partial — bounds enforced, control delivery compromised |
| Exact refusal reporting | **Resolved** |

Read-only review completed. No source or test files modified.

COMMIT SIGN-OFF: REJECT