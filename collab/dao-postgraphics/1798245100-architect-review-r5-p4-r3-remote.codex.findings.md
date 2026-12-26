Completed-GMT: 2026-12-26 05:02:52 GMT  
Completed-Local: 2026-12-26 12:02:52 Asia/Ho_Chi_Minh

## Round-5 findings

**P1 — Cross-epoch request correlation corrupts residency**

- `remote.cljc:1534–1537,1558–1562,1632–1645` — Pending operations are correlated solely by request ID. Reproduced an epoch-1 stale submission followed by a valid epoch-2 submission sharing request `[1 0]`. The stale refusal removed the fresh reservation. Device residency was `#{:a}`, client residency was `#{}`, and the client admitted another resource under `:max-resources 1`. Scope correlation to the originating epoch and request.

**P1 — Conflicting duplicate prematurely retires outstanding work**

- `remote.cljc:2087–2100` — A validation refusal for a reused request ID removes the original submission from `:device-pending`. Reproduced client admission of a third outstanding submission under `:max-in-flight 2` while the device correctly refused it. Retire only the submission identified by the corresponding terminal evidence.

## Verification summary

| Requested regression | Result |
|---|---|
| Resident extent and format authority | PASS |
| Completed duplicate acknowledgement retirement | PASS |
| Pipelined requestless release and fresh put | PASS |
| Cross-epoch request-ID reuse | **FAIL** |
| Conflicting duplicate during outstanding execution | **FAIL** |

**JVM suite confirmed:** 23 tests, 535 assertions, zero failures or errors.

All three round-four reproductions are fixed. The additional probes expose remaining request-correlation defects affecting bilateral enforcement and cross-epoch isolation.

Read-only verification completed. No files edited.

COMMIT SIGN-OFF: REJECT