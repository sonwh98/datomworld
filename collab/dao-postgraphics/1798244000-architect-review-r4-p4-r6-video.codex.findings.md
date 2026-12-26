Completed-GMT: 2026-12-26 04:53:43 GMT  
Completed-Local: 2026-12-26 11:53:43 Asia/Ho_Chi_Minh

## Remaining finding

**P1 | `src/cljc/dao/video.cljc:855–860,901–907`** — Duplicate decoder reservations leak capacity. `begin-decode` accepts the same sample key twice. `finish-in-flight` removes every matching reservation but decrements `:active-decoders` only once.

Reproduced with a two-decoder pool. After both terminal refusals, `:active-decoders` remains `1` while `:in-flight` is empty. The next two distinct decode requests yield `:ok` and `:dropped`.

Reject duplicate in-flight reservations upfront or retire exactly one reservation per completion. Add a regression asserting that `:active-decoders` equals `(count :in-flight)`.

## Round-4 verification

| Fix | Verdict |
|---|---|
| Delivered-space and transfer compatibility | **Passed** |
| PQ source re-encoded to sRGB uses sRGB decode | **Passed** |
| Early terminal refusal retires decoder reservations | **Partial** — single-reservation cases pass, duplicate reservations leak |

**JVM tests reproduced exactly — 13 tests, 322 assertions, 0 failures, 0 errors.**

All three original Round-3 reproductions are resolved. The remaining decoder accounting defect blocks architectural sign-off.

Read-only verification completed without edits.

COMMIT SIGN-OFF: REJECT