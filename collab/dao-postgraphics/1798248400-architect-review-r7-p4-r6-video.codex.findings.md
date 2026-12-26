Completed-GMT: 2026-12-26 05:55:14 GMT  
Completed-Local: 2026-12-26 12:55:14 Asia/Ho_Chi_Minh

## Remaining findings

| Severity | Location | Evidence and required correction |
|---|---|---|
| P1 | `src/cljc/dao/video.cljc:1116–1118,1214–1226` | Default pools still accept stale completions without `:reservation-id`. Reproduced cancellation followed by same-key reservation, stale bytes accepted, and legitimate completion refused. Require matching identity whenever an active reservation exists. Preserve optional direct admission for genuinely unreserved samples. |
| P1 | `src/cljc/dao/video.cljc:546–561` | Unordered `:completed-steps` sets containing both `:encode-srgb` and `:unpremultiply` are assumed to represent post-encode unpremultiplication. Two valid sequential histories with identical sets require different remaining operations. Reject ambiguous unordered histories with `:unknown-conversion-ownership`. |

## Round-7 verification

| Fix | Verdict |
|---|---|
| Reservation identity under strict mode | **Passed** |
| Stale identified completion preserves replacement reservation | **Passed** |
| Bounded wait preserves reservation and permits retry | **Passed** |
| Post-encode unpremultiply in sequential histories | **Passed** |
| Round-5 decoder accounting invariants | **Passed** |
| `native/jolt-wgpu/` untouched | **Confirmed** |

The requested JVM command completed successfully.

**20 tests / 554 assertions / 0 failures / 0 errors.**

All three original Round-6 counterexamples are resolved. Independent probes exposed the two remaining ownership gaps above.

Read-only review completed without source edits.

COMMIT SIGN-OFF: REJECT