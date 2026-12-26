Completed-GMT: 2026-12-26 04:49:28 GMT  
Completed-Local: 2026-12-26 11:49:28 Asia/Ho_Chi_Minh

## Remaining findings

| Severity | Location | Evidence and required correction |
|---|---|---|
| P1 | `src/cljc/dao/video.cljc:515–554` | Contradictory `:delivered-space :srgb` and `:delivered-transfer :pq` still pass validation when the source transfer is PQ. Reject incompatible delivered-space and transfer combinations. |
| P1 | `src/cljc/yang/postgraphics/wgpu/media.cljc:109–111` | A PQ source re-encoded by the provider to sRGB correctly declares `:encode-srgb` and `:delivered-transfer :srgb`, yet the compiler emits `{:op :transfer-decode :transfer :pq}`. Decode using the delivered transfer. |
| P1 | `src/cljc/dao/video.cljc:944–949` | Early Tier 3 and invalid-descriptor refusals retain reserved decoder slots. Reproduced both with `:max-decoders 1`, leaving the next valid decode dropped. Retire reservations on every terminal refusal with an identifiable sample key. |

## Round-3 verification

| Fix | Verdict |
|---|---|
| Delivered transfer consistency | **Partial** — original regression fixed, contradictory and re-encoded cases remain |
| Sequential ordering and duplicate rejection | **Passed** |
| Decoder retirement on `:sample-leased` | **Passed** — other terminal refusal paths remain incomplete |
| Tier 3 HDR inspection in options | **Passed** — all four requested declarations refused |

Scoped JVM execution passed **13 tests / 289 assertions / 0 failures**. The reported 21-test aggregate was not independently reproduced. Additional adversarial probes confirmed all three findings.

Read-only verification completed without edits.

COMMIT SIGN-OFF: REJECT