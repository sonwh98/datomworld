Completed-GMT: 2026-12-26 05:41:52 GMT  
Completed-Local: 2026-12-26 12:41:52 Asia/Ho_Chi_Minh

## Round-6 findings

| Severity | Location | Evidence and required correction |
|---|---|---|
| P1 | `src/cljc/dao/video.cljc:1007,1162–1169` | A canceled decode can consume a subsequent reservation for the same sample key. Reproduced with `:require-reservation? true`. The stale completion succeeds, stores old bytes, and the legitimate completion receives `:decode-not-reserved`. Introduce reservation identity distinct from sample identity. |
| P1 | `src/cljc/dao/video.cljc:1243,1283–1294` | `:wait-bounded` releases the reservation before returning `:wait`. With strict reservations enabled, retiring the blocking frame and retrying at the prescribed time produces `:decode-not-reserved`. Preserve retry eligibility through the bounded wait. |
| P1 | `src/cljc/yang/postgraphics/wgpu/media.cljc:68–74` | The re-encoded sRGB branch repeats a completed `:unpremultiply`. Reproduced with an accepted history ending in `[:encode-srgb :premultiply :unpremultiply]`. Respect completed conversion history or refuse contradictory ownership. |

## Verification results

| Check | Verdict |
|---|---|
| Typed stream append refusals | Passed |
| Frame retirement and queue reclamation | Passed |
| Decoder reservation enforcement | Partial |
| Descriptor source color protection | Passed |
| Selection request validation | Passed on JVM |
| Premultiplication domain handling | Partial |
| Mutually exclusive shader and operations output spaces | Passed |
| Round-5 duplicate reservation and capacity invariants | Passed across all three policies |
| `native/jolt-wgpu/` untouched | Confirmed |

The requested command completed successfully.

**20 tests / 513 assertions / 0 failures / 0 errors.**

Independent regression probes reproduced all three findings. CLJS execution was not independently verified. No source files were edited.

COMMIT SIGN-OFF: REJECT