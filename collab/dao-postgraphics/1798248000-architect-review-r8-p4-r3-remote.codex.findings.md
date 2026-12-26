Completed-GMT: 2026-12-26 05:51:52 GMT  
Completed-Local: 2026-12-26 12:51:52 Asia/Ho_Chi_Minh

## Round-8 findings

**P1 — Fresh handshake can reopen a terminally disconnected session**

- `remote.cljc:1634–1649,1739–1764,1791–1803` — Invalidating the pending handshake correctly prevents delayed-reply resurrection. However, a fresh negotiation on the same channel succeeds while its facts reader remains closed. Independently reproduced compilation admission, successful submission, and device resource allocation before the next facts poll returned the session to `:lost`. Require a healthy replacement transport before restoring negotiation after terminal loss.

## Verification summary

| Check | Result |
|---|---|
| Same-epoch residency and watermark preservation | PASS |
| New-epoch residency reset | PASS |
| Delayed handshake invalidation | PASS |
| Fresh handshake on terminally disconnected transport | **FAIL** |
| `native/jolt-wgpu/` unchanged against `cc1771b37` | PASS |

| Independent JVM suite | Tests | Assertions | Failures | Errors |
|---|---:|---:|---:|---:|
| `clj -M:test -n dao.nao.wgpu.remote-test` | 30 | 715 | 0 | 0 |
| Broader WGPU regression suite | 114 | 2,882 | 0 | 0 |

Both exact Round-7 reproductions are fixed. The remaining transport-health bypass prevents architectural sign-off.

Read-only verification completed. No source files edited.

COMMIT SIGN-OFF: REJECT