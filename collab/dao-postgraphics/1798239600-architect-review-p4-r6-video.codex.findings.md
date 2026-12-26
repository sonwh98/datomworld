Completed-GMT: 2026-12-25 22:53:37 GMT  
Completed-Local: 2026-12-26 05:53:37 Asia/Ho_Chi_Minh

## Findings

| Severity | Location | Evidence and required correction |
|---|---|---|
| P1 | `src/cljc/dao/video.cljc:421,450` | Semantic isolation fails. A lease token and decoded payload embedded in `:clock` successfully reached the semantic log. Validate every retained field against a closed semantic schema. |
| P1 | `src/cljc/dao/video.cljc:665–679` | Replacing a leased sample silently changes the bytes returned to its existing lease. Reject replacement while leased or maintain immutable, separately accounted frame versions. |
| P1 | `src/cljc/dao/video.cljc:660–691` | Eviction uses stale replacement accounting. Reproduced 12 resident bytes under an 8-byte limit, with only 8 recorded. Recompute residency and queue membership after eviction. |
| P1 | `src/cljc/dao/video.cljc:332`; `src/cljc/yang/postgraphics/wgpu/media.cljc:39–57,84–87` | Conversion ownership fails open. `:ownership :bogus` succeeds, and `[:matrix]` permits subsequent chroma reconstruction. Validate recognized owners, delivered color facts and conversion prerequisites before planning. |
| P1 | `src/cljc/dao/video.cljc:206,631` | D5 refusal is bypassable. Top-level `:hdr-tier :tier-3` on enqueue succeeds, and `:hdr-tier :tier-2` masks `:tier 3`. Inspect all original request declarations before projection or merging. |
| P1 | `src/cljc/yang/postgraphics/wgpu/media.cljc:21`; `test/yang/postgraphics/wgpu/media_test.cljc:266–268` | An unmodified `dao.video` lease causes cadence to throw because expiry is an integer while WGPU expects a word pair. The integration test manually replaces expiry, masking the incompatibility. Normalize at the boundary and test the actual grant. |
| P2 | `src/cljc/dao/video.cljc:794,815,869` | `:retired-leases` grows indefinitely, including across drains. Remove or bound retirement history. |
| P2 | `src/cljc/dao/video.cljc:838–839` | Live sample age compares PTS ticks directly against microseconds. Convert using the declared timescale before enforcing freshness. |

## Verified

- Canonical `[stream generation pts]` sample keys and explicit pressure policies are present.
- Recognized completed matrix and transfer steps are skipped on the tested paths.
- No changes under `native/jolt-wgpu/`. Reader conditional ordering complies.
- JVM tests passed **13 tests, 191 assertions**. Additional adversarial probes reproduced the blocking defects above.
- Review remained read-only. CLJS and CLJD runtime execution was not verified.

COMMIT SIGN-OFF: REJECT