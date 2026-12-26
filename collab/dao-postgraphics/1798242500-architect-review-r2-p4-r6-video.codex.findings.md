Completed-GMT: 2026-12-26 04:43:45 GMT  
Completed-Local: 2026-12-26 11:43:45 Asia/Ho_Chi_Minh

## Remaining findings

| Severity | Location | Evidence and required correction |
|---|---|---|
| P1 | `src/cljc/dao/video.cljc:369–371,448–529` | Delivered transfer consistency remains incomplete. `:delivered-transfer :linear` with `[:chroma-upsample :matrix]` succeeds and emits an sRGB transfer decode. Reject contradictory delivered transfer and ownership facts to prevent double conversion. |
| P1 | `src/cljc/dao/video.cljc:434–445` | Sequential conversion history is canonicalized before validation. Reproduced acceptance of `[:transfer :matrix :chroma-upsample]`. Validate declared sequential ordering before converting to a set. |
| P1 | `src/cljc/dao/video.cljc:889–898` | A reserved decoder slot survives `:sample-leased` refusal. Reproduced `:active-decoders 1` after rejected completion with a one-decoder pool. Retire the reservation on terminal refusal or reject the reservation upfront. |
| P2 | `src/cljc/yang/postgraphics/wgpu/media.cljc:142–145` | `plan-conversion` ignores Tier 3 declarations in its options map. Reproduced `:ok` with `{:hdr-tier :tier-3}`. Inspect original options or reject unsupported option keys. |

## Round-2 verification

- **Passed** — Closed descriptor schema and local payload isolation.
- **Passed** — Leased frame immutability and post-eviction residency accounting.
- **Passed** — Unknown owner rejection and missing matrix prerequisites.
- **Passed** — Original Tier 3 masking and enqueue bypass regressions.
- **Passed** — Unmodified lease cadence compatibility.
- **Passed** — Bounded retirement history, drain cleanup and timescale-aware freshness.
- **Passed** — No native ABI changes. Reader conditional ordering complies.

The two scoped JVM test namespaces passed **13 tests / 255 assertions / 0 failures**. I could not independently reproduce the reported 21-test aggregate. Additional adversarial probes exposed the remaining findings above.

Read-only review completed without edits.

COMMIT SIGN-OFF: REJECT