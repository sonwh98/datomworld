Completed-GMT: 2026-12-11 02:48:57 GMT
Completed-Local: 2026-12-11 09:48:57 Asia/Ho_Chi_Minh (+07)

## 1. Decision

**Use (c): keep the digest-keyed cache, bound it, and evict with a pin check. Count the bound in frames, not bytes or entries.**

This is a reading-only decision; I ran nothing. Line numbers are at `3932e691`.

**Scope (question 5).** Three buffer classes are per-frame uploads and become "transient":

- the uniform arena (`wgpu_renderer.cljc:1914`);
- the lighting arena (`:1769`);
- instance chunk storage (`:1625`).

Instance storage has the same defect today: it is keyed on the instance vector and is never destroyed. These three move out of `:static-buffers` into `:transient-buffers {digest → {:res/id :bytes :last-used-frame :state}}`. They never keep CPU bytes, because the next frame recomputes them. Today the default retention mode also keeps a CPU copy of every distinct payload.

Vertex and index buffers do not share the defect for static content, which is bounded by what the scene holds. They do share it where the cache key carries a transform: `:screen-aa` 2D paths and clip paths under non-translation transforms. One case needs no transform at all: `:draw3d/mesh` geometry is keyed on `:model-m` although its bytes come from the op alone (`:1260-1262`). An animated mesh therefore re-uploads identical vertices every frame. Fix that key in this round. Record the transform-baked geometry as a follow-up; it needs a byte-bounded geometry cache, which is a different mechanism.

The XR uniform arena (`:1691`) is a one-slot ring: it is rewritten every frame and destroyed on growth without a pin check. Replace it with the transient arena so the pin rule has no exception.

**Rules.**

1. **Write once.** A transient buffer is created and written exactly once, before the first submission that binds it. It is never rewritten.
2. **Pins follow the command stream.** Every frame that binds a transient buffer adds its id to that frame's `:res-ids`, including a frame that only hits the digest and uploads nothing. This is the route `used-tex-ids` already uses (`:3029`).
3. **Reap.** An entry is destroyed when it is unpinned and has not been bound for `:transient-grace-frames` encodes (default 4). The pass runs at the end of every `encode-frame` and at every retirement event.
4. **Un-retired work.** Reap destroys precede the frame's submit in its effect list, so `(last effects)` is still the submit. They are not frame resources: their acks are consumed by the ledger and never fail or wipe a frame.

The grace matters because events are drained before the next frame is encoded. Destroying on unpin alone would re-mint the arena of a static scene whenever a completion lands first.

**Pinning rule (question 2).** A transient buffer may be destroyed only when no pending submission and no un-retired submission binds it.

- **Fenced:** un-retired means listed in `:in-flight-fenced` with `submission-seq` above `:completed-watermark`.
- **Unfenced:** it means listed in `:in-flight-unfenced`, which clears only when a blocking drain answers `:wgpu/ok`. A drain error or an `:acceptance-unknown` submit leaves it pinned.
- **Reuse:** there is none to guard. A later frame may bind an in-flight buffer with the same digest, because neither frame writes it.
- **Device loss, terminal reset, a new `:wgpu/ready` epoch, XR session loss:** these unpin everything at once.

When un-retired submissions that bind transient buffers would exceed `:transient-inflight-frames` (default 16):

| Host model | Behaviour |
|---|---|
| `:gpu-completion-events true` | Nothing. Completions retire them, and each watermark runs the reap. |
| false, `:blocking-drain true` | A blocking drain follows the triggering frame's `:wgpu/frame-submitted` (reuse `request-drain`). Reap on `:wgpu/ok`. |
| false, `:blocking-drain false` | A frame that would mint a new transient buffer is rejected with `:wgpu/resource-budget-exceeded` and `:budget :transient-buffers`, with zero effects. Frames that only re-bind pinned buffers still present. |

**Accounting (question 3).** No, and no byte cap. The §3.2 ledger reconciles with the native texture budget and drives texture admission, so arena traffic must never evict a texture. Arena size is set by frame content, so a byte cap would have to exceed the largest legitimate frame and would then hold that much stale data. The cap is in frames: live transient buffers are those bound by pending or un-retired submissions plus those bound in the last 4 encodes. Keep `:bytes` on each entry for tests and telemetry only.

**Failure orders (question 4).**

| Event | Effect |
|---|---|
| destroy `:wgpu/ok` | Entry removed. |
| destroy `:wgpu/error` | Entry stays as `:destroy-failed`, still counted, never retried or referenced again. |
| create or write `:wgpu/error` on a transient buffer | Entry dropped, no destroy (its frame cannot have been submitted). |
| device lost, terminal reset, new epoch, XR session lost, transport loss | `discard-resources` clears the ledger with no effects; acks from the old epoch are ignored. |
| `wipe-non-texture-caches` | Ledger untouched. |
| Context teardown | Nothing. The host frees everything. |

## 2. Alternatives rejected

- **(a) Ring of K buffers.**
  - It has no notion of content, so a static scene rewrites an arena every frame.
  - Reusing a slot needs a free-slot policy for when every slot is pinned, which is the same drain-or-refuse branch plus a new admission suspension.
  - Capacity growth and per-draw instance chunks do not fit fixed slots.
  - Any overflow still needs pin-aware retirement, so it is a superset of (c).
  - This is the design in `dao.postgraphics.wgpu.md` §5.3, and `xr-uniform-buffer` implements it. It is safe only by same-queue ordering, which the v10 pin rule supersedes.
- **(b) Destroy as soon as unpinned.** Its retirement hook is kept. On its own it re-mints static content whenever a completion lands before the next encode, and nothing bounds un-retired submissions on unfenced hosts.
- **Destroying pinned buffers early.** `wgpu.md` §3.1 permits it because wgpu keeps submitted commands alive. The v10 pin rule and your acceptance criterion forbid it.
- **A byte budget for arenas.** See accounting above.

## 3. Invariants the fix must hold

1. Each transient id gets exactly one `:wgpu/create-buffer` and one `:wgpu/write-buffer`, both before the first submit that binds it.
2. A submission's `:res-ids` contains every transient buffer its command stream binds.
3. No `:wgpu/destroy-resource` is emitted for a buffer that is pending or un-retired, or that is inside the grace window.
4. Transient entries hold no `:bytes` in either retention mode.
5. Reap destroys are excluded from the frame's `:request-ids`; their acks never roll back a frame.
6. Live transient buffers never exceed (bound by pending or un-retired submissions) + (bound in the last `grace` encodes).
7. `discard-resources` clears the ledger with zero effects. The wipe leaves it alone.
8. Static vertex and index buffers are unchanged, except that the `:draw3d/mesh` key excludes `:model-m`.
9. No new effect kinds and no host change. The Jolt host already implements `:wgpu/destroy-resource` and blocking poll.
10. Pure `.cljc`: no `case` on sets, no new reader conditionals.

## 4. Acceptance criteria

Tests go in `wgpu_renderer_test.cljc` unless noted.

1. **Bounded count.** `v10-transient-arena-bounded-across-frames`: fenced rig, 256 frames with distinct payloads, each submission retired. Live transient buffers never exceed 4, the same at frame 16 and at 256. `:static-buffers` holds no arena entries.
2. **No destroy while in flight.** `v10-transient-arena-pinned-until-retired`: six distinct frames, nothing retired, one with a delayed submit ack. No destroy for any arena id while its submission is pending or un-retired. After retiring submissions 1–4 and encoding one more frame, destroys exist for exactly the arenas of 1–3 and for none of 4–6.
3. **No reuse.** `v10-transient-write-once`: across N frames, every transient id has exactly one write, issued before the first submit that binds it.
4. **Digest hit repins.** `v10-transient-digest-hit-repins-without-upload`: the same frame twice. Frame 2 emits no create or write for the arena, and its `:res-ids` contains the arena id. The arena survives retirement of frame 1 alone and is destroyed exactly once after frame 2 retires and 4 encodes pass.
5. **Unfenced drain.** `v10-transient-unfenced-drains-at-inflight-cap`: unfenced rig with `:transient-inflight-frames 3`, ten distinct frames, no manual retirement. A `{:effect :wgpu/poll :wait? true}` follows the fourth frame's submit. Live transient buffers stay at or below 7.
6. **Neither fence nor drain.** `v10-transient-neither-fence-nor-drain-refuses`: same rig with `:blocking-drain false`. Frames 1–3 present. Frame 4, with a new payload, is rejected with `:budget :transient-buffers` and zero effects. A frame that re-submits frame 1's content presents.
7. **Instance storage.** `v10-instance-storage-is-transient`: 32 frames with distinct `:instances`. Storage buffers are bounded the same way, and none is destroyed while pinned.
8. **Destroy error.** `v10-transient-destroy-error-stays-charged`: with `:fail` on the destroy request, the entry stays `:destroy-failed` and counted, there is no second destroy for that id, and the frame carrying the destroy still presents without a wipe.
9. **Upload error.** `v10-transient-upload-error-drops-entry`: with `:fail` on the arena write, the entry is gone, no destroy is emitted for that id, and the next frame mints a new id.
10. **Device lost.** `v10-transient-device-lost-clears-without-destroy`: after device loss the ledger is empty and no destroy was emitted. A late `:wgpu/ok` from the old epoch is a no-op, and epoch 2 re-mints.
11. **Mesh key.** `v10-mesh-geometry-key-ignores-model-matrix`: 64 frames of one `:draw3d/mesh` with a different `:model-m` each frame produce one vertex buffer, created and written once.
12. **XR.**
    - `xr-10000-frame-lifecycle-soak` adds `:transient-buffers` to `xr-soak-retained` (`:1989`) and stays flat.
    - New `xr-uniform-arena-is-transient`, with a changing pose: no write targets an arena id already bound by an un-retired submission.
    - `xr-uniform-buffer` no longer exists.
13. **Mock parity.** `mock/destroy-of-in-flight-buffer-is-rejected`:
    - The mock answers -7 to a destroy for a buffer bound by a submission newer than its retired watermark, or not yet drained on an unfenced rig.
    - It answers -7 to a write on a buffer that any earlier submit bound.
    - `mock/retire-submission` (`mock_wgpu.cljc:82`) returns the host state carrying that watermark.
14. **Lanes.** JVM, CLJS and Jolt are green. Dart runs post-push. Update the `:static-buffers` key assertion at `wgpu_renderer_test.cljc:3238`.

## 5. Spec amendments needed in `dao.postgraphics.v10.md`

1. **§3.2, new item 4, "Transient upload buffers":** scope, write-once, pins, grace reap, the three host-model behaviours, failure orders, and no CPU retention.
2. **§3.2.1:** move `[:storage 17 :instances chunk-key]`, `[:storage 17 :lighting light-key]` and the uniform arena to `:transient-buffers`. Limit the zero-retention sentence to static buffers.
3. **§3.2.2.3:** `pinned` includes every transient buffer a frame binds.
4. **§2.2.2 and §2.2.3:** each retirement event runs the reap. Add the unfenced drain trigger and the neither-host refusal.
5. **Rejection vocabulary:** `:wgpu/resource-budget-exceeded` gains `:budget :transient-buffers`.
6. **Geometry key:** `:draw3d/mesh` geometry is keyed by its op only. Record transform-baked geometry as an open follow-up.
7. **§7:** a verification row for the tests above.
8. **`dao.postgraphics.wgpu.md`:** mark §5.3 "one buffer, held across frames" as superseded. In §3.1, point transient buffers at v10 and leave the geometry cache open.

This record is also saved in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cosmic-teapot.md`.
