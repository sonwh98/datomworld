Completed-GMT: 2026-12-26 05:50:00 GMT
Completed-Local: 2026-12-26 12:50:00 +07

# DaoStream & Protocol Engineer Review — P4-R6 Round-2 Verification

All seven findings are resolved in the current tree; none is blocking. The evidence is static tracing only: nothing was executed or modified, and I did not re-run the 20 tests / 513 assertions.

Branch `feat/p4-r6-video` @ `cc1771b37`, uncommitted. Reviewed hashes, unchanged from start to finish:
- `video.cljc` `90b9544304b0`
- `media.cljc` `506a62fdafc3`
- `video_test.cljc` `7a0f4cce7599`
- `media_test.cljc` `93dfca23436f`

No tests were weakened, and `git diff --check` is clean.

## Verification of the 7 findings

| # | Round-1 finding | Status | Code | Regression |
|---|---|---|---|---|
| 1 | P1 `publish-descriptor!` ignored append outcome | Resolved | `video.cljc:801-833` | `video_test.cljc:719-740` |
| 2 | P1 queue never retired, so `:drop-newest` and `:wait-bounded` stalled | Resolved | `cancel-decode` `:1054-1071`, `retire-frame` `:1366-1389`, `release-lease` `:1392-1417`, `retire-expired` `:1420-1467` | `:743-821`, both policies |
| 3 | P2 decoder bound was advisory | Resolved for the reported paths; strict mode is opt-in (note 1) | `:935-956`, `:1007`, `:1026-1031`, `:1160-1175`, `:1545-1550` | `:824-889` |
| 4 | P2 request `:color-facts` overrode descriptor facts | Resolved | `:136-154`, `:1176-1210` | `:892-927` |
| 5 | P2 `select-sample` was partial and host-divergent | Resolved; validation runs before `(<= p target-pts)` on every host | `:1477-1504` | `:930-953` |
| 6 | P2 `:premultiplied-in` honored only on `:encode-srgb` | Resolved; both replays now produce the right plan or a typed refusal | `:377-397`, `:444-478`, `:691-706`; `media.cljc:84-101` | `media_test.cljc:362-422` |
| 7 | P2 `:shader` and `:operations` output spaces were undeclared | Resolved; they are declared alternatives with output spaces | `media.cljc:213-242` | `media_test.cljc:425-448` |

Notes on two of the rows:
- **Finding 2:** my Round-1 replay now succeeds. After `retire-expired` the queue is empty, `:used-bytes` is 0, and the next frame is admitted under both policies.
- **Finding 6:** the new `:premultiplied-in` requirement matches the fixture schema already at HEAD (`tools/p3-fixtures/lib/video.clj:697,716`), so it breaks no fixture.

## New notes (all P3)

1. **Reservation strictness is opt-in.** With `:require-reservation?` false (the default, `video.cljc:885,1163-1169`), a completion for a never-reserved key is still admitted while decoders are below capacity. Evicted, cancelled, drained and at-capacity completions are refused in every pool.
   - The default is defensible for undecoded external imports, but `create-pool`'s docstring (`:840-845`) does not mention it or `:max-aborted-decodes`.
   - The aborted-key fence is a bounded ring, default `4×max-decoders` (`:935-946`). A late completion arriving after that many later aborts is admitted again in default pools.
2. **`retire-expired` now reclaims frames, which changes retention.**
   - An expired last lease drops the frame regardless of `:end-us` (`:1438-1443`); unleased frames are swept only when a numeric `:end-us` has passed (`:1447-1455`).
   - Frames enqueued without `:end-us` (allowed, and common in the tests) are never swept. Liveness under `:drop-newest` and `:wait-bounded` therefore still depends on the contributor supplying `:end-us` or calling `retire-frame`.
   - The `:end-us` sweep can remove the frame `select-sample` would still return for repeat within `:max-age-us` (`:1512-1533`). A consumer that needs repeat must pin the frame with a lease. This needs an Architect ruling.
   - The unleased sweep path has no regression test; both `retire-expired` call sites exercise only the lease path (`video_test.cljc:184,754`).
3. **CLJD portability of the new test.** `with-redefs` at `video_test.cljc:735` is ungated; ClojureDart lacks it. The namespace is not on a CLJD lane yet, so this is prospective. Gate it as `test/yang/clojure_callsite_test.cljc:2140-2142` does.
4. **Docstrings lag the code.** `plan-conversion` (`media.cljc:166-167`) still reads as if `:shader` is additive. `enqueue-frame` does not list `:decode-not-reserved`.

## Round-1 P3s still open (unchanged, non-blocking)

- **Queue eviction:** `:drop-oldest` still flushes the queue when leased bytes pin the budget (`video.cljc:1120-1140`).
- **Lease snapshot:** it still omits `:ownership` and carries a stale `:state :active` (`:1329-1342`). The 2-arity `local-bytes` still skips expiry (`:1353-1354`).
- **Lease-token locality:** it is still convention-based (`:998`, `:1238`, `:1380`).
- **Fail-closed heuristics:** the D5 detector is still a spelling blocklist (`:271-294`), and an explicit `:hdr-tier` still overrides PQ/HLG inference (`:309-312`).
- **Input totality:** non-numeric `now-us` still throws (`:1312`, `:1426`). Request `:timescale` still overrides the sample's (`:1515`). `:byte-size` is still unchecked (`:1225-1232`).
- **Doc drift:** §3.3 versus `publish-descriptor!` is still unaddressed (`:809-833`).

VERDICT: APPROVE-WITH-NOTES
