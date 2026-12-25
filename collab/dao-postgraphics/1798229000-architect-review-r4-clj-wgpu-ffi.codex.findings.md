Completed-GMT: 2026-12-25 20:07:53 GMT  
Completed-Local: 2026-12-26 03:07:53 Asia/Ho_Chi_Minh

# Lead System Architect — Round-4 Verification

**The Round-3 physical retention defect is resolved.** The additional hardening passes its regression suite, with one remaining failure-path issue.

## 1. Verification results

| Change | Verdict | Evidence |
|---|---|---|
| Physical diagnostic retention | **PASS** | `earth_moon_host.cljc:285-291` |
| Terminal GPU failure detection | **PASS** | `earth_moon_host.cljc:209-213,429-434,519-525` |
| Maximum pending age | **PASS** | `earth_moon_host.cljc:464-473,551-560` |
| Current-frame readback failure | **PASS with note** | `earth_moon_host.cljc:629-639,658-664` |
| Nested native close handling | **PASS** | `native.clj:217-237` |
| Bounded retirement drain and retry | **PASS** | `native.clj:239-253` |

### Independent physical-retention probe

After injecting 1,000 diagnostic facts through the actual implementation:

| Measurement | Result |
|---|---|
| Collection type | `clojure.lang.PersistentVector` |
| Retained count | 16 |
| Retained indices | 984–999 |
| `SubVector` backing retention | Eliminated |

The strengthened regression at `test/datomworld/demo/earth_moon_host_test.cljc:516-521` correctly protects this fix.

I also independently verified that a simulated native `-2` close followed by 1,024 unsuccessful drain iterations returns a transport error, preserves the retired context, and succeeds on retry with exactly one native close invocation.

## 2. Remaining finding

### P2 — Deferred readback failure can be settled twice

**Locations**

- `src/cljc/datomworld/demo/earth_moon_host.cljc:629-636,658-664,672-679`
- `src/clj/datomworld/demo/earth_moon_jvm.clj:136-143,205,234-237`

The current-frame readback failure branch calls `settle!` and then `on-render-failure` inside the surrounding `try`.

The JVM failure handler intentionally throws when `:throw-on-failure?` is true, which is the default. The surrounding catch intercepts that exception and repeats both failure settlement and failure notification.

I reproduced this using the actual JVM failure handler:

| Measurement | Expected | Observed |
|---|---:|---:|
| Originating failure settlement calls | 1 | 2 |
| Failure-handler invocations | 1 | 2 |

The session's pending-request check prevents a second state transition, and the JVM still exits with an error. However, duplicate failure facts can enter Boundary 1, and installed failure handlers can execute twice.

**Recommended correction:** Move failure notification outside the exception-catching scope responsible for GPU progress, or otherwise ensure failure settlement occurs exactly once. Add a regression using a throwing failure handler.

## 3. Regression results

**29 tests · 4,432 assertions · 0 failures · 0 errors**

The independent physical-retention and bounded-drain probes also passed. Live native tests skipped because `JOLT_WGPU_LIBRARY` was unset. Flutter and browser execution were outside this localized verification.

## 4. Final disposition

No remaining P0 or P1 findings were identified. The original retention blocker is closed, and the native lifecycle hardening is satisfactory.

I authorize the commit with the duplicate failure-notification issue recorded as a localized follow-up. It affects an already-failing shutdown path and does not compromise successful rendering, resource revision tracking or native retirement recovery.

No files were edited, staged or committed.

COMMIT SIGN-OFF: APPROVE-WITH-NOTES