Completed-GMT: 2026-12-26 05:12:45 GMT
Completed-Local: 2026-12-26 12:12:45 +07

# DaoStream & Protocol Engineer Review — P4-R6 `dao.video` & Media Conversion (final)

Branch `feat/p4-r6-video` @ `cc1771b37`, uncommitted. All four scoped files were read in full, plus the contracts they call into (`dao.stream`, `dao.stream.memory-log`, `dao.host.bytes`, `dao.nao.wgpu.word`, `shaders.media`, §3.3 and D5 of v11).

- **Evidence type:** static traces only; nothing was executed or modified, per the brief. Each P1/P2 has replay inputs to reproduce.
- **Reviewed tree:** `video.cljc` `96c71eb678d5`, `media.cljc` `4d215cc53c51`, `video_test.cljc` `9cb50911076a`, `media_test.cljc` `34167384e4ce`. Hashes were unchanged from start to finish.

## P1

**1. P1 | `src/cljc/dao/video.cljc:717-728` | `publish-descriptor!` reports `:status :ok` for every append outcome | Map `:dao.stream/outcome` to a refusal**
- `stream/append!` has a closed outcome set (`ok`, `full`, `closed`, `invalid-value`, `refused`, `transport-error`), and `publish-descriptor!` ignores it.
- Every other `append!` caller branches on the outcome (`yang/stage.cljc:53-59`, `earth_moon_session.cljc:42-44`).
- Replay: close a memory-log handle, then publish a valid descriptor. Result is `{:status :ok ... :append-result {:dao.stream/outcome :dao.stream/closed}}`.

**2. P1 | `src/cljc/dao/video.cljc:820-830, 953, 1162-1169, 1183-1190` | Queued frames are never retired, so `:drop-newest` and `:wait-bounded` stall permanently | Add a per-frame retire and a reservation abort**
- `garbage-collect-frame` keeps any frame still in `:queue`. `release-lease` and `retire-expired` therefore free nothing, and only `:drop-oldest` eviction or `drain-pool` removes a queued frame.
- Once `:queue` holds `max-queue` frames, every new sample is `:dropped`, or `:wait` then `:deadline-exceeded`, forever. The `:wait` can never be satisfied, because no operation on this single-writer pool frees a slot.
- The same applies to a reservation whose decode never completes: there is no `cancel-decode`, so those two policies lose `max-decoders` for good.
- Replay with `{:max-decoders 2 :max-queue 1 :max-leases 1 :max-bytes 2048 :policy :drop-newest}`: enqueue f1, lease it, `retire-expired` past expiry, enqueue f2. F2 is dropped on every retry; `:wait-bounded` behaves the same.

## P2

**3. P2 | `src/cljc/dao/video.cljc:877-889, 912-919, 1035-1054` | The decoder bound is advisory | Refuse completion for unreserved keys**
- `enqueue-frame` admits any valid frame. `finish-in-flight` is a no-op when the key is not in `:in-flight`.
- A decode evicted by `:drop-oldest` still lands in the queue on completion, and a late completion after `drain-pool` is admitted too.
- Replay with `{:max-decoders 1 :policy :drop-oldest}`: `begin-decode` k1, then `begin-decode` k2, which reports `:dropped [k1]`. Enqueueing a valid frame for k1 returns `:ok` while k2 stays reserved.

**4. P2 | `src/cljc/dao/video.cljc:999-1002, 1038-1040` | Request `:color-facts` silently override the descriptor's source facts | Let `:color-facts` add only delivered facts**
- The merged map drives conversion, while the frame separately stores the unmerged `:descriptor`. The published semantic record can then disagree with the lease the compiler plans from.
- Replay: a BT.709/SDR/NV12 descriptor with `:color-facts {:transfer :pq :primaries :bt2020}` is admitted, and the stored facts read `:bt2020`/PQ with `:hdr-tier :sdr`.
- This is the same fail-closed class as the r2/r3 delivered-facts findings.

**5. P2 | `src/cljc/dao/video.cljc:1201-1207, 1231-1235` | `select-sample` validates nothing and diverges by host | Validate the request first**
- A missing `:target-pts` throws on the JVM when frames are resident, but returns `:delayed-sample` on CLJS, because `p <= null` is false there.
- A wrong `:stream` or `:generation` is also reported as `:delayed-sample`, so a malformed request looks like video that is merely late.

**6. P2 | `src/cljc/yang/postgraphics/wgpu/media.cljc:68-85` | `:premultiplied-in` is honored only on the `:encode-srgb` branch | Refuse or honor it elsewhere**
- The standard branch never emits `:unpremultiply`, and `:premultiplied-in` is optional in `validate-color-facts`.
- Replay A: `:rgba8unorm`, `:transfer :srgb`, `:alpha :premultiplied`, `:premultiplied-in :encoded-domain`, completed `[:range-expand :chroma-reconstruct :matrix-convert]`. The plan is `[:transfer-decode :luminance-normalize :primary-convert]`, so the declared fact is ignored.
- Replay B: `:premultiplied` with `:encode-srgb` completed and no `:premultiplied-in`. The plan assumes the linear domain and emits `[:transfer-decode]`; adding `:encoded-domain` flips it to three steps.

**7. P2 (graphics lane) | `src/cljc/yang/postgraphics/wgpu/media.cljc:190-210`; `shaders/media.cljc:55, 90-91, 104` | `:shader` is not a lowering of `:operations` | Declare them alternatives with their output spaces**
- `:operations` targets linear premultiplied working space.
- The attached fused shader writes display-encoded `rgba8unorm` (opaque path is plain `clamp(rgb)`).
- The plan carries both with no marker, so an executor can double-convert or feed encoded 8-bit data to a linear compositor.

## P3

- **P3 | `video.cljc:958-978, 1062-1073`** — Under `:drop-oldest`, when leased frames pin the byte budget, eviction still empties the whole queue before returning `:byte-budget-exhausted`. `:dropped` also lists leased keys that are still resident. Pre-check evictable bytes.
- **P3 | `video.cljc:1121-1134, 1143-1155`; `media.cljc:177`** — The lease drops `:ownership`, so `plan-conversion` re-defaults to `:provider`. `:state :active` never reflects a later release. The 2-arity `local-bytes` skips the expiry check.
- **P3 | `video.cljc:1117-1119, 859, 1030, 174-177`** — Lease ids are per-pool sequential, so two pools both mint `:lease/video-1`. `:sample-leased` refusals embed lease ids under `:active-leases`. String or symbol tokens pass `:stream` and `:clock`.
- **P3 | `video.cljc:255-278, 293-296`; `media.cljc:155-178`** — D5 detection is a spelling blocklist: `:effects #{:bloom}` on a lease is planned as `:ok`. An explicit `:hdr-tier :sdr` or `:tier-1` overrides PQ/HLG inference. Reject unknown keys.
- **P3 | `video.cljc:1104, 1179, 893, 1077, 1212-1214, 1017-1024`** — Non-numeric `now-us` throws in `acquire-lease`, `retire-expired` and `:wait-bounded`, against "prefer total functions". Request `:timescale` and `:mode` override the sample's declared ones. `:byte-size` is never checked against `local-bytes`.
- **P3 | `video.cljc:713-728, 336-337`** — Doc drift: §3.3 says "the sample descriptor stays with the media provider", yet `publish-descriptor!` accepts any `dao.stream` handle. §3.3's example has no `:pixel-format`, which `validate-descriptor` requires.

## Verified

- **Checklist 1, local-only isolation:** holds.
  - Every retained key and value type is validated, including nested `:clock`.
  - Nothing is appended on refusal.
  - Plans and cadence results carry `:lease`, so `contains-local-only?` flags them.
- **Checklist 2, bounds:** residency, lease, in-flight and retired-history bounds hold, and `:used-bytes` is recomputed after each transition. The expiry boundary (`expires-us` inclusive) is consistent across `acquire-lease`, `local-bytes`, `retire-expired` and `cadence`. The liveness gap is finding 2.
- **Checklist 3:** unknown owner and step refusals, sequential ordering, delivered-transfer decode, options Tier 3 refusal and the r1–r5 fixes are all present.
- **Hygiene:** no tests were weakened, no native or ABI changes, `:cljd`-first reader conditional, `git diff --check` clean.
- **Test coverage:** none of the finding 1–7 paths has a regression.

VERDICT: REJECT
