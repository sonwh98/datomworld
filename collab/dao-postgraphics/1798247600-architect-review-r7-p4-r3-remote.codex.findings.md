Completed-GMT: 2026-12-26 05:48:14 GMT  
Completed-Local: 2026-12-26 12:48:14 Asia/Ho_Chi_Minh

## Round-7 findings

**P1 — Same-epoch transport recovery loses residency**

- `remote.cljc:1597–1616,1640–1654,1792–1820` — Idle transport loss clears settled residency even though the executing-device epoch remains unchanged. Reproduced same-epoch rebind with one resident resource under `:max-resources 1`. The client admitted a second resource, which the device refused. Preserve or explicitly reconcile epoch-scoped residency before reopening admission.

**P1 — Pending handshake resurrects a disconnected session**

- `remote.cljc:1597–1619,1840–1853` — Transport loss leaves `:pending-handshake` intact. Reproduced a delayed negotiation reply restoring `:negotiated` and allowing compilation after the facts reader closed. Invalidate outstanding handshakes on terminal transport loss and require fresh negotiation over a healthy channel.

## Independent verification

| Check | Result |
|---|---|
| Idle transport-loss regression | PASS |
| Queued command across reconnect | PASS |
| Non-u32 epoch reservation cleanup | PASS |
| Round-6 request correlation regressions | PASS |
| `native/jolt-wgpu/` unchanged against `cc1771b37` | PASS |

| JVM suite | Tests | Assertions | Failures | Errors |
|---|---:|---:|---:|---:|
| `clj -M:test -n dao.nao.wgpu.remote-test` | 28 | 663 | 0 | 0 |
| Broader WGPU regression suite | 112 | 2,830 | 0 | 0 |

All three submitted regressions pass. The two additional recovery scenarios remain blocking.

Read-only verification completed. No source files edited.

COMMIT SIGN-OFF: REJECT