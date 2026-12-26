Completed-GMT: 2026-12-26 04:45:24 GMT  
Completed-Local: 2026-12-26 11:45:24 Asia/Ho_Chi_Minh

## Round-3 findings

**P1 — Bilateral limit enforcement remains incomplete**

- `remote.cljc:426–452` — Buffer-to-texture copies bypass the negotiated byte limit when transfer size derives from image extent and row pitch. Reproduced successful execution of a 272-byte copy under a 64-byte limit. Compute the actual pitched transfer size for both texture-copy directions.
- `remote.cljc:1402–1417,1642–1652,1814–1818` — Client in-flight accounting loses submissions between transport acknowledgement and observation of dispatch facts. Reproduced a second client submission accepted while the device retained one outstanding submission under `:max-in-flight 1`. Maintain continuous reservations through completion.
- `remote.cljc:1727–1743,1820–1841` — Device-assigned request IDs prevent client residency reconciliation. Reproduced successful release, validation failure, and execution rejection leaving phantom client residency with zero device resources. Correlate requestless submissions with their assigned IDs.

## Verification summary

| Fix | Result |
|---|---|
| Bilateral `:max-in-flight` enforcement | **FAIL** |
| Readback and explicit-size buffer copy ranges | PASS |
| Pitched texture-copy ranges | **FAIL** |
| Bilateral residency and rollback | **FAIL** |
| Negotiated BC compression and shader-f16 | PASS |
| Non-map rejection and channel expiry | PASS |

**Test discrepancy:** Two JVM runs passed **19 tests / 446 assertions** with zero failures or errors. The reported 20 tests / 545 assertions were not present in the specified worktree. CLJD compilation was not independently rerun under the read-only constraint.

No files edited.

COMMIT SIGN-OFF: REJECT