## Round-3 architectural verification

Three blocking defects remain despite the targeted regression coverage.

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `composer_flow.cljc:222–254,425,544–559,699` | **Shared lease does not serialize independent arbiters.** Two arbiters using the same writer ID and shared lease can simultaneously reserve separate local slots and execute against the same request fence. `acquire-lease!` checks identity without atomically reserving the shared slot. Omitted leases also silently create independent cells. Require shared reservation and epoch fencing across arbiter instances. |
| **P1** | `composer_flow.cljc:132–145,322–330,832–837` | **Duplicate-attempt protection depends on bounded history retention.** With `:history-bytes 1`, the attempt record is discarded. Resubmitting the same attempt passes because the high-water comparison rejects only strictly older IDs. Reject equality independently of retained history. |
| **P1** | `composer_flow.cljc:1184,1501–1511,1590–1600` | **Generation bounds remain bypassable through egress.** The complete output log is charged after append. Repeated evicting device-fact inputs can generate unbounded outputs while an open tick prevents rotation. Enforce output admission limits and preserve lifecycle progress under pressure. |
| **P2** | `composer_flow.cljc:463–469` | **Refusal reporting depends on retained diagnostics.** When an oversized refusal is discarded, `newly-refused` can return an earlier refusal or a generic reason. Return the committed decision independently of history retention. |

### Six-fix verification

| Round-2 fix | Verdict |
|---|---|
| Shared boundary-enforced writer lease | **Partial** |
| Canonical device identity after loss/close | **Pass** |
| Complete device-fact ingress accounting | **Pass** |
| Hard history and generation byte limits | **Partial** |
| Nil and mismatched display attempt validation | **Pass** |
| Retryable closing state during busy teardown | **Pass** |

The reported **53 tests / 877 assertions / 0 failures** cover the targeted regressions but omit the counterexamples above. Read-only verification completed without editing files or independently rerunning the suite.

COMMIT SIGN-OFF: REJECT