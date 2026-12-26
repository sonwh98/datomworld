Completed-GMT: 2026-12-26 04:55:46 GMT  
Completed-Local: 2026-12-26 11:55:46 Asia/Ho_Chi_Minh

## Round-4 findings

**P1 — Pitched-copy limit bypass**

- `remote.cljc:231–252,545–549` — When step extent is omitted, capability validation trusts the texture reference’s extent, while execution derives the full texture extent. Reproduced a 272-byte transfer completing under a 64-byte negotiated limit using reference extent `[4 1 1]` and resident extent `[4 2 1]`. Align extent resolution with the executing boundary.

**P1 — Duplicate submissions leak reservations**

- `remote.cljc:1571–1586,1924–1925` — A successful duplicate acknowledgement produces no new terminal facts. Reproduced a completed command replay leaving `:pending-submissions #{[1 0]}` indefinitely, blocking fresh work under `:max-in-flight 1` despite zero device-pending submissions. Explicitly reconcile duplicate acknowledgements.

**P1 — Pipelined residency reconciliation diverges**

- `remote.cljc:1927–1939,2021–2031` — A requestless release followed by a fresh put of the same logical ID before pumping loses client residency when the earlier release settles. Reproduced one resident device resource, empty client `:bound-resources`, and client acceptance of another resource under `:max-resources 1`. Reconcile pending operations in request order per resource.

## Verification summary

| Requested regression | Result |
|---|---|
| Explicit 272-byte pitched copies, both directions | PASS |
| Post-ack/pre-facts reservation | PASS |
| Requestless sequential release and failure rollback | PASS |
| Additional adversarial cases above | **FAIL** |

**JVM suite confirmed:** 22 tests, 499 assertions, zero failures or errors. All three original reproductions are fixed, but the additional probes expose remaining violations of the same invariants.

Read-only verification completed. No files edited.

COMMIT SIGN-OFF: REJECT