Completed-GMT: 2026-12-26 04:36:11 GMT  
Completed-Local: 2026-12-26 11:36:11 Asia/Ho_Chi_Minh

## Round-2 findings

**P1 — Negotiated limits remain bypassable**

- `remote.cljc:209–425` — `:max-in-flight` is advertised but unenforced. Reproduced two outstanding submissions with a negotiated maximum of one.
- `remote.cljc:183–190,380–389,412–416` — Range validation remains incomplete. Reproduced successful readback at offset 128 with a negotiated 64-byte maximum after renegotiation. Copy validation also checks size alone. Enforce complete u64 ranges on both ingress paths.
- `remote.cljc:304–309,1567`; `remote_test.cljc:775–789` — Residency enforcement remains device-only. The test explicitly expects client acceptance of an over-limit submission, contradicting the requested bilateral enforcement.

**P1 — Negotiated features incorrectly refused**

- `remote.cljc:315–318,399–400` — BC compression and shader-f16 checks unconditionally report missing features. Reproduced `:capability-refused` on both client and device despite successfully negotiating `:texture-compression-bc`.

**P2 — Malformed submissions break timeout handling**

- `remote.cljc:1207–1215,1293–1297,1598–1607` — Reproduced `submit!` accepting `42`, followed by `NullPointerException` during channel expiry because its in-flight epoch is nil. Reject malformed submissions before registering them.

## Verification summary

| Fix | Result |
|---|---|
| Handshake correlation and replay protection | PASS |
| Epoch-scoped uncertainty | PASS for tested recovery paths |
| Negotiated capability enforcement | **FAIL** |
| Distinguishable physical IDs | PASS |
| Declarative submit policy | PASS |
| Lost-session invalidation and facts gaps | PASS |
| Malformed-command totality | **FAIL** |
| Canonical parity and Layer 3 isolation | PASS |

**Test discrepancy:** The specified worktree and branch contain 17 tests with 410 assertions. Two independent JVM runs passed with zero failures or errors. The reported 18 tests and 509 assertions could not be reproduced.

Read-only verification completed. No files edited.

COMMIT SIGN-OFF: REJECT