# Design: `dao.postgraphics` v10 — Cross-Platform Layout-2 Parity, GPU Retirement, 2D/3D Core & Typography

**Status:** Approved (Revision 7 — Lead System Architect Sign-Off; Phase 5 lighting convention ratified 2026-12-11)
**Scope:** Portable core (`src/cljc/dao/postgraphics/`), host-boundary algebraic-effect handlers (`src/jolt/dao/postgraphics/`, `src/cljs/dao/postgraphics/`, `src/cljd/dao/postgraphics/`), and native GPU interpreter (`native/jolt-wgpu/`)
**Targets:** All runtimes (CLJ, CLJS/Web, CLJD/Flutter, Jolt) and platforms (macOS, iOS, Android, Windows, Linux, Web)

## 1. Architectural Invariant & Boundary Contract

`dao.postgraphics` is a single runtime- and OS-agnostic rendering core whose platform differences terminate strictly behind the host boundary via algebraic effects.

1. **Pure portable core (`src/cljc/dao/postgraphics/`):**
   - `validation.cljc`, `lowering.cljc`, `path.cljc`, `font.cljc`, `binary.cljc`, `wgsl.cljc`, `wgpu_renderer.cljc`, `mock_wgpu.cljc`.
   - Zero FFI, zero OS or GPU-driver conditionals, zero blocking I/O, zero native pointers, numeric surface slots, or handle bytes in portable state.
   - Consumes frame op vectors and correlated inbound event maps (`:wgpu/ready`, `:wgpu/surface-reconfigured`, `:wgpu/surface-detached`, `:wgpu/frame-submitted`, `:wgpu/frame-presented`, `:wgpu/submission-completed`, `:wgpu/atlas-lost`, `:wgpu/device-lost`, `:wgpu/ok`, `:wgpu/error`, `:wgpu/unsupported`) and emits pure algebraic effect maps (`:wgpu/*`).
2. **Host-boundary ownership, epoch acquisition & correlation:**
   - **Device readiness is independent of surface configuration.** On `:wgpu/ready`, `wgpu_renderer/handle-event` sets `:ready? true`, `:device-epoch`, and `:capabilities` and creates **zero** surfaces (preserving legacy single-step bootstrap only under `:legacy-mock` when `:width`/`:height`/`:surface-epoch` are explicitly bundled on `:wgpu/ready`).
   - **Pre-attach device epoch:** Add optional C symbol `uint32_t jolt_wgpu_device_epoch(int64_t ctx)` in `native/jolt-wgpu/src/lib.rs` returning `c.epoch` immediately after `jolt_wgpu_create_context`. On older native libraries lacking that symbol, the host adapter maintains a host-owned monotonic `device-epoch` counter and translates native poll `device_epoch` values for that context to the host epoch on every inbound event.
   - **Host-owned surface & slot registry (single per-context dispatcher serialized with poll consumption):** Portable renderer state and portable effects reference surfaces exclusively by logical `:surface/id` and use the single canonical epoch key `:surface-epoch` (never `:surface/epoch`). The host adapter owns the logical `:surface/id <-> {:slot u32, :platform-handle ..., :generation u64}` table and **serializes every same-context call capable of producing `kind = 2`—including `attach`, `resize`, `detach`, and `submit` (`context.rs:583`, `surface.rs:419`)—under one per-context host dispatcher**, making `pre-drain -> control -> post-drain` indivisible with respect to `submit` and all other surface-control calls:
     - **Pre-control poll drain:** Inside the serialized dispatcher, before invoking any native `attach`, `resize`, or `detach`, the host drains all already-queued native poll records (`c_poll(ctx, 0, ...)`) and delivers them first under the **pre-call** surface registry. Any previously queued unsolicited `kind = 2` reconfiguration (including one enqueued by an earlier `submit`) is therefore delivered with `:req/id nil` under the old logical `:surface/id` and `:surface-epoch` before the control call mutates slot state.
     - **Attach & Resize (`:wgpu/attach-surface`, `:wgpu/resize`):** Native `attach`/`resize` return `0` and synchronously enqueue a native `kind = 2` (`surface-reconfigured`) poll record with `req_id = 0` (`context.rs:389`). The host does **not** synthesize a duplicate event from the `0` return; before releasing the dispatcher, it immediately drains `c_poll(ctx, 0, ...)`, matches the newly enqueued `kind = 2` record for `(slot, surface_epoch)` **once**, attaches `:req/id`, `:device-epoch`, `:surface/id`, `:surface-epoch`, `:width`, `:height`, and `:surface-format`, and delivers `:wgpu/surface-reconfigured` before any subsequent `submit`, `detach`, or slot reuse can execute. Any `kind = 2` record observed outside a control call is forwarded with `:req/id nil` as an unsolicited reconfiguration.
     - **Detach (`:wgpu/detach-surface`):** Because pre-control polling inside the serialized dispatcher already drained any prior `kind = 2` records for the detaching surface, native `detach` (`context.rs:352`) clears attachments and returns `0` with no pending configuration record left behind. The host then releases the slot mapping, emits a correlated `{:event :wgpu/surface-detached :req/id req-id :device-epoch epoch :surface/id sid :surface-epoch se}` (never `:wgpu/surface-reconfigured`), and only then permits slot reuse with an incremented `:surface-epoch`.
     - **Outbound frame slot injection:** On `:wgpu/submit-frame` (dispatched through the same per-context serializer), the host looks up `slot` for `:surface/id` and inserts the 6-byte `0x1b` (`SURFACE_SLOT`) selector at byte 12 of the layout-2 command buffer whenever `slot != 0`.
   - **Correlated host outcomes:** Synchronous native error codes (`-1..-99`) are translated by the host into `{:event :wgpu/error :req/id ... :device-epoch ... :code ... :disposition <:rejected|:acceptance-unknown> :message ...}` (or `:wgpu/unsupported` for missing capability/feature). Non-submit errors and submit errors on `:irrevocable-submit-acceptance true` carry `:disposition :rejected`; any negative submit return under the legacy profile (`:irrevocable-submit-acceptance false`) carries `:disposition :acceptance-unknown`.
3. **Canonical vertex, uniform, and per-kind bind-group ABI:**
   - **Vertex format (`Packed12F`, 48 bytes/vertex):** `@location(0) position: vec3<f32>` (0), `@location(1) uv: vec2<f32>` (12), `@location(2) normal: vec3<f32>` (20), `@location(3) color: vec4<f32>` (32).
   - **Per-draw uniform slice (`@group(0) @binding(0)`, dynamic offset):** Fixed **192 bytes**, aligned to negotiated `min_uniform_buffer_offset_alignment`.
   - **Authoritative Per-Kind Active Bind Groups & Legal Opcodes (matching `context.rs:810–830`):**

   | Pipeline Kind | Shader | `@group(0)` (192B Uniform, op `8`) | `@group(1)` | `@group(2)` |
   | --- | --- | --- | --- | --- |
   | `0` (`FILL_2D`) | Custom WGSL | `Matrices` | None (no op `9`) | None (no op `10`) |
   | `1` (`IMAGE_2D`) | Custom WGSL | `Matrices` | `texture_2d` + `sampler` (op `9`) | None |
   | `2` (`MESH_LIT`) | `mesh.wgsl` (`MESH_LIT=true`) | `Matrices` (`inverse_model`) | `texture_2d` + `sampler` (op `9`) | `Lighting` (op `10`) |
   | `3` (`MESH_UNLIT`, builtin) | Dedicated `mesh_unlit.wgsl` (zero static `@group(2)` reference) | `Matrices` (`inverse_model`) | `texture_2d` + `sampler` (op `9`) | **None** (builtin `kind == 3` only; custom WGSL under `kind == 3` derives groups from its own globals) |
   | `4` (`INSTANCED_2D`) | Custom WGSL | `Matrices` | `texture_2d` + `sampler` (op `9`) | `InstanceBuffer` (op `10`) |
   | `6` (depth-only) | Custom WGSL | `Matrices` | None | None |
   | `12`, `17` (`fs_glyph`, `fs_blur`) | `ui.wgsl` | `Parameters` | `texture_2d` + `sampler` (op `9`) | None |
   | `13`, `15`, `16` (`fs_rrect`, `fs_shadow`, `fs_stencil`) | `ui.wgsl` | `Parameters` | **None** (no op `9`) | **None** (no op `10`) |
   | `14`, `23` (`fs_gradient`, `fs_paint`) | `ui.wgsl` | `Parameters` | **None** | Paint storage (op `10`) |
   | `18`, `19`, `21` (`fs_ssao`, `fs_bilateral`, `fs_taa`) | `post.wgsl` | `Parameters` | Post views (op `0x1c`) | None |
   | `20` (`fs_taa_init`) | `post.wgsl` | **None** | Post view slot 0 (op `0x1c`) | None |
   | `22` (`fs_shadowed`) | `cascades.wgsl` | `Matrices` (`world_to_view`) | 4× `texture_depth_2d` (op `0x1d`) | `Shadows` (op `0x1d`) |

4. **Portable integer representation:**
   - All resource IDs, request IDs, atlas generations/revisions, and target revisions remain in the IEEE-754 safe-integer domain `[1 .. 2^53 - 1]` (or `0` for initial atlas revision).
   - 64-bit byte-budget, residency, and `submission_seq` fields are decoded in `binary.cljc` as `[lo-u32 hi-u32]` pairs with an explicit safe-integer projection when value `<= 2^53 - 1`.

---

## 2. Phase 1: Layout-2 Wire Parity, Per-Context Extension Opt-In, GPU Retirement & Host Execution Contract

### 2.1 Context Profiles & Layout-2 Wire Formats (`src/cljc/dao/postgraphics/binary.cljc`)

Negotiate one explicit profile before encoding:
- `:legacy-mock` — preserves existing portable/mock layout-1 call signatures, 1-arg `(decode-poll bytes)`, and golden test bytes verbatim (byte-12 sample count, kinds `7`/`8`, opcode `13`).
- `:native-layout-1` — strict native layout-1 (`lib.rs` without `--features layout-2`): reserved bytes `0`, kinds `0..6` only, no opcode `13`, layout-1 feature bitmask translation.
- `:layout-2` — native and mock layout-2 (`jolt_wgpu_layout_version() == 2`).

**Layout-2 binary encodings (all little-endian):**
1. **Context descriptor (24B):** `0..4 u32 version (1|2)`, `4..8 u32 flags (0)`, `8..16 u64 requested_features` (layout-2: `1`=BC, `2`=ASTC, `4`=ETC2), `16..24 u64 texture_budget` (`0` in layout-1).
2. **Surface descriptors (host-encoded only):**
   - **Layout-2 window attach (`kind = 1`, 40B):** `0..4 u32 2`, `4..8 u32 platform` (`1`=AppKit, `2`=UIKit, `3`=Android, `4`=Linux Xlib, `5`=Linux Wayland, `6`=Win32), `8..16 u64 object`, `16..24 u64 display`, `24..28 u32 alpha_mode (0..2)`, `28..32 u32 surface_slot`, `32..40 u64 0`.
   - **Layout-2 slot control (`lib.rs:146`, 8B via `jolt_wgpu_attach_surface`):** `0..4 u32 2`, `4..8 u32 surface_slot` (`kind=2` headless, `kind=3` resize, `kind=4` detach).
3. **Texture descriptor (24B, `version = 2`):** `width`, `height`, `u16 format` (`1..8`, `10..19`), `u16 usage` (`1`=COPY_SRC, `2`=RENDER_ATTACHMENT, `4`=TEXTURE_BINDING, `8`=STORAGE_BINDING, `16`=persistent), `u32 mip_count`, `u32 sample_count` (`1|4`). Predicates (`lib.rs:186`): `sample_count == 4` requires `v2`, `mip_count == 1`, non-persistent usage in `#{2 6}`; persistent requires `v2`, `sample_count == 1`, `mip_count == 1`, bit `2` set. Renderer pre-flight budget refusal emits portable `:wgpu/resource-budget-exceeded`; native admission budget refusal returns `-8` (`lib.rs:212`).
4. **Texture view (16B, `v1`) & sampler (14B, `v1`):** Remain version 1 on layout-2 contexts.
5. **Pipeline config (48B header + `wgsl_len` UTF-8 bytes):** `0..4 u32 2`, `4..8 u32 kind`, `8 u8 color_format` (`0`, `1..4`, `7..8`, `255`; `5` rejected as depth format), `9 u8 depth_attachment (0..2)`, `10 u8 depth_state (0..3; 0 if depth==0)`, `11 u8 texture_sample_kind (0|1; 0 for builtins 12..23)`, `12..16 u32 sample_count (1|4)`, `16 u8 blend_mode (0..9; 0 if color==255 or kind in #{6 16 18 19 20 21})`, `17 u8 stencil_mode (0..3; nonzero requires depth==2; kind==16 requires 2|3)`, `18..24 [0;6]`, `24..28 u32 wgsl_len`, `28..48 [0;20]`. Builtins `12..23` require `color != 255` and `wgsl_len == 0`; `18..21` require `depth == 0` and `sample_count == 1`.
6. **Layout-2 command stream opcodes (`replay.rs:23`):** Header `0..4 u32 2`, `4..12 u64 req_id`, optional host-injected `0x1b` (6B: `u16 0x1b, u32 slot`). Opcodes: `0x15` `:copy-texture` (34B, outside pass), `0x16` `:resolve` (10B, unique pass-prefix), `0x17` `:revision` (18B, unique pass-prefix), `0x18` `:stencil-ref` (3B), `0x19` `:push-viewport` (26B), `0x1a` `:pop-viewport` (2B), `0x1c` `:post-inputs` (42B), `0x1d` `:cascades` (326B), `0x1e` `:check-revision` (18B).
7. **Capabilities & Poll Stream (`events.rs`, `context.rs`, `binary.cljc`):**
   - `decode-capabilities`: layout-1 = 37B; layout-2 = **72B** (37B + 19 format rows at `37..55` + `u64 texture_budget` at `56` + `u64 texture_residency` at `64`).
   - `decode-poll`: Preserve 1-arg `(decode-poll bytes)` defaulting to layout 1 for legacy callers (`wgpu_renderer_test.cljc:200`), and provide 2-arg `(decode-poll bytes layout)` required on all negotiated host paths.
   - **Common 14-byte poll record header (`events.rs:13`, `context.rs:344`):** `0..2 u16 kind`, `2..10 u64 req_id`, `10..14 u32 device_epoch`.
     - `kind = 1` (`:wgpu/frame-presented`): layout-1 = 14B; layout-2 = **22B** (`14..18 u32 surface_slot`, `18..22 u32 surface_epoch`).
     - `kind = 2` (`:wgpu/surface-reconfigured`): layout-1 = 27B; layout-2 = **31B** (`14..18 u32 surface_epoch`, `18..22 u32 w`, `22..26 u32 h`, `26 u8 format`, `27..31 u32 surface_slot`).
     - `kind = 3` (`:wgpu/device-lost`): **18B** (`14..18 u32 reason`).
     - `kind = 4` (`:wgpu/error`): **preserved unchanged** (`14..18 i32 code`, `18..20 u16 msg_len`, `20..20+msg_len` UTF-8 message).
     - **`kind = 5` (`:wgpu/submission-completed`, per-context opt-in only, 23B):** `0..2 u16 5`, `2..10 u64 req_id`, `10..14 u32 device_epoch`, `14..22 u64 submission_seq`, `22..23 u8 status` (`0` = completed-ok).

### 2.2 Per-Context Extension Opt-In, Irrevocable Submission Acceptance & GPU Retirement (`native/jolt-wgpu`, `wgpu_renderer.cljc`)

1. **Bidirectional per-context negotiation (supports both old-client/new-library and new-client/old-library):**
   - Native exports two optional symbols:
     - `uint64_t jolt_wgpu_extension_bits()` — library-supported mask (bit `0` = `:write-texture-region`, bit `1` = `:gpu-completion-events`, bit `2` = `:device-epoch-query`, bit `3` = `:irrevocable-submit-acceptance`).
     - `int64_t jolt_wgpu_enable_extensions(int64_t ctx, uint64_t mask)` — per-context opt-in callable after `jolt_wgpu_create_context` and before the first frame submission (returns `0` on success, `-4` if any requested bit is unsupported, `-7` if called after first submission).
   - **Default off:** Every newly created context starts with `enabled_extensions = 0`. Until a context opts into bit `1`, `jolt_wgpu_submit_frame` preserves its legacy return value `0` and **never** registers `on_submitted_work_done` or emits poll `kind = 5`. Two contexts on the same library may hold independent extension masks.
2. **Irrevocable queue acceptance (revised library) vs ambiguous legacy failure (`replay.rs:575`, `surface.rs:405`):**
   - **Revised library (`:irrevocable-submit-acceptance true`, bit `3` supported/enabled):** Once `c.queue.submit([command])`, `c.target_revisions.extend(revisions)`, and `c.submissions += 1` succeed, **queue acceptance is irrevocable**. `jolt_wgpu_submit_frame` returns `seq as i64` (`> 0` if bit `1` enabled, `0` otherwise) even if `acquired.present(f.req)` subsequently fails; any post-submit presentation error (e.g. swapchain lost/outdated) is recorded separately as a correlated poll error/reconfigure fact rather than turning an accepted submit into a negative return code. Host translates accepted submit into exactly one `{:event :wgpu/frame-submitted :req/id req-id :device-epoch epoch :surface/id sid :surface-epoch se :submission-seq (when (pos? ret) ret)}`, which commits `:pending-revisions` and pins the submission's resources until retirement or `:wgpu/device-lost`.
   - **Legacy library profile (`:irrevocable-submit-acceptance false`, new client on older native library):** Existing `replay.rs:575` commits `target_revisions` and increments `submissions` before calling `present`, which can still return a negative error code (`surface.rs:405`). Because a negative submit return cannot distinguish pre-submit validation failure from post-submit presentation failure, the host translates it into `{:event :wgpu/error :req/id req-id :device-epoch epoch :code ret :disposition :acceptance-unknown ...}`, and `wgpu_renderer/handle-event` MUST treat it as **potentially accepted**: (a) keep all resources and atlas-reader reservations referenced by that submission **pinned** in `:in-flight-unfenced` until a blocking drain (`poll(wait=1)`) succeeds or context teardown/`:wgpu/device-lost` occurs, and (b) mark every persistent target written by that submission as **`:revision-unknown`** (invalidated, remaining unreadable and unwritable even after a successful drain) rather than rolling back or assuming the new revision, requiring target recreation or context teardown/re-sync before reuse.
3. **Contiguous-prefix watermark & unfenced fallback:**
   - **Fenced (`:gpu-completion-events true`):** `kind = 5` with `submission_seq = W` (`status = 0`) retires every fenced submission with `submission_seq <= W`. Stored in a dedicated `completed_watermark: Option<(u64, u64, u32)>` slot on `AsyncFacts` outside the 64 KiB diagnostic buffer (coalescing to highest `submission_seq`). `:wgpu/device-lost` invalidates the epoch and never advances the watermark; duplicate/stale/reordered watermarks do not advance it. Each successful watermark runs the transient reap (§3.2.4).
   - **Unfenced (`:gpu-completion-events false`, `:blocking-drain true`):** Older layout-2 libraries track in-flight work in a separate **request-keyed** map `:in-flight-unfenced {req-id -> {:surface/id :res-ids #{...}}}` (never keyed by `nil`). Before evicting resources pinned in `:in-flight-unfenced`, the renderer records `barrier-reqs = (set (keys (:in-flight-unfenced s)))`, emits `{:effect :wgpu/poll :wait? true}`, and suspends in `:awaiting-drain`. On `:wgpu/ok` for that drain, all `barrier-reqs` retire, the transient reap runs, and suspended victim selection retries; on drain timeout (`:wgpu/error`) or `:wgpu/device-lost`, live work stays pinned and the error/loss propagates. If an accepted submission takes the transient-bearing in-flight count over `:transient-inflight-frames`, request the same drain after `:wgpu/frame-submitted` (§3.2.4).
   - **No fence & no blocking drain:** Adapters with neither `:gpu-completion-events true` nor `:blocking-drain true` (e.g. GPU-backed Flutter without a native queue fence or blocking drain) decline retirement-dependent features (`:lru-eviction`, `:write-texture-region`) with `:wgpu/unsupported`. At the transient in-flight cap, a frame requiring a new transient buffer is rejected with `:wgpu/resource-budget-exceeded` and `:budget :transient-buffers`, emitting zero effects. A digest hit can still present.

### 2.3 Persistent-Target Revision Linearization & Layout-2 Pass Translation (`wgpu_renderer.cljc`)

- **Linearization event & error disposition:** `:wgpu/frame-submitted` (correlated by `:req/id` and `:device-epoch`) is the **sole event** that promotes `:pending-revisions` to `:committed-revisions`. Rollback of `:pending-revisions` and pre-submit release of resource/atlas-reader reservations are restricted **strictly** to a definite pre-submit rejection (`:wgpu/unsupported` or a request-correlated `:wgpu/error` with `:disposition :rejected` before `:wgpu/frame-submitted`). A submit `:wgpu/error` with `:disposition :acceptance-unknown` (legacy profile) never rolls back to the prior revision or releases pins early—it retains pins in `:in-flight-unfenced` until drain/teardown and marks all written persistent targets `:revision-unknown` (still unusable even after drain completes). Late async diagnostics (`req_id = 0`) or post-submit presentation errors never roll back an already-accepted revision.
- **Transient pins:** A submission carries every transient buffer its commands bind, including digest hits. Successful fenced retirement and successful blocking drains run the reap (§3.2.4).
- **Layout-2 pass translation:** `:begin-pass` + `0x16` (`:resolve`) for MSAA; `0x17` (`:revision`) on persistent writes; `0x1e` (`:check-revision`) on persistent reads; `0x1c` (`:post-inputs` with kind-specific slots, `0` unused, checked history for `21`, revisioned dst for `20`/`21`) + `draw(3, 0, 1)` for post; `0x15` (`:copy-texture`) outside passes; balanced `0x19`/`0x1a` viewports.

### 2.4 Linux `SURF_WINDOW` & Platform Surface Custody (`native/jolt-wgpu/src/surface.rs`)

1. Preserve 40B v2 → 32B v1 normalization (`surface.rs:248`) and test both 32B and 40B entry points.
2. **Linux decoders (`#[cfg(target_os = "linux")]`):**
   - `xlib_handles`: `descriptor(b, 32)`, `platform == 4`, `object != 0`, `display != 0`, `reserved == 0`, checked `c_ulong::try_from(object)` and checked `usize::try_from(display)`; `-7` on violation.
   - `wayland_handles`: `descriptor(b, 32)`, `platform == 5`, `object != 0`, `display != 0`, `reserved == 0`, checked `usize::try_from` for both pointers; `-7` on violation.
3. **Host custody:** Host keeps native window/display handles valid on the owning UI/window thread until **after** native `detach` returns `0`. Slot reuse occurs only after `detach` returns `0`, with incremented `surface_epoch`.
4. **Android alpha mode (`surface.rs:103`):** Layout-2 window descriptors encode only `alpha_mode` in `0..2`; requesting `:opaque` (`0`) on an Android surface advertising only `CompositeAlphaMode::Inherit` returns `-8` deterministically. Inherited alpha fallback remains restricted to the legacy 32-byte layout-1 descriptor path (primary slot only).

### 2.5 Host Effect Handler Parity & Whole-Frame Execution Predicate (`wgpu.jolt`, `web.cljs`, `flutter.cljd`, `mock_wgpu.cljc`)

1. **Whole-frame capability predicate (`frame-supported? [caps lowered]`):**
   - Evaluated **before** minting resource effects or executing any pass. Checks per-op flags (`:stencil-clip`, `:instanced-2d`, `:msdf-glyph`, `:custom-font-atlas`, `:gpu-font-atlas`, `:write-texture-region`, `:mesh-3d-lit`, `:mesh-3d-shadowed`, `:layout-2-post`, `:lru-eviction`) and **whole-frame ordering flags** (`:mixed-2d-3d-order`, `:offscreen-target-transitions`).
   - If any required flag is `false`, the adapter executes **nothing** and emits one correlated `{:event :wgpu/unsupported :req/id ... :device-epoch ... :capability <cap> :reason <msg>}` with zero side effects.

   | Capability / Retirement Model | `wgpu.jolt` (`native/jolt-wgpu`) | `mock_wgpu.cljc` | `web.cljs` (WebGPU) | `web.cljs` (Canvas2D fallback) | `flutter.cljd` (current split) |
   | --- | --- | --- | --- | --- | --- |
   | `:gpu-completion-events` | `true` iff bit `1` enabled on context | `true` (explicit retire step) | `true` (`onSubmittedWorkDone`) | `false` (CPU-only sync; no GPU resources) | `false` (frame callback is **not** a GPU fence) |
   | `:blocking-drain` | `true` (`poll(wait=1)`) | `true` | `false` (async WebGPU) | `false` (sync) | `false` until native bridge |
   | `:mixed-2d-3d-order` | `true` | `true` | `true` | `false` (2D only) | `false` (rejects interleaved `2D->3D->2D`) |
   | `:stencil-clip` / `:instanced-2d` / `:msdf-glyph` | `true` (layout 2) | `true` (layout 2) | `true` | `:stencil-clip` only | `false` until unified WGPU pass |
   | `:write-texture-region` | `true` iff bit `0` enabled on context | `true` | `true` | `false` | `false` until native bridge |

2. **`wgpu.jolt` transport:**
   - Store `:layout` and per-context `enabled-extensions` on the context map.
   - **Poll retry loop:** Single poll consumer per context; loop `n = c_poll(ctx, wait_flag, buf, cap)` (`wait_flag = 0` on retries after buffer growth) until `n <= cap`, decoding with `(binary/decode-poll bytes (:layout ctx))` only after `n <= cap`. Same retry loop for `capabilities`.
   - Bind `jolt_wgpu_write_texture_region` only when bit `0` is enabled (`[ctx :int64, res-id :uint64, mip :uint32, x :uint32, y :uint32, w :uint32, h :uint32, data :pointer, len :size_t] -> :int64`, synchronous copy during call).

---

## 3. Phase 2: Transform-Decoupled 2D Geometry, Disjoint-Bucket LRU Eviction, Samplers & Reserved Atlas Uploads

### 3.1 Single 2D Projection & Local-Space Geometry (`wgpu_renderer.cljc`, `path.cljc`)

1. **One canonical 2D ortho matrix (`wgpu_renderer.cljc:599`):** `ortho = [(/ 2.0 width) 0 0 0, 0 (/ 2.0 height) 0 0, 0 0 1 0, -1 -1 0 1]` (maps Cartesian `(0, 0)` → NDC `(-1, -1)` and `(width, height)` → NDC `(+1, +1)`). Framebuffer/scissor Y-conversion and image texture-UV V-flip (`path.cljc:656`) remain at their existing explicit conversion boundaries.
2. **GPU-transformed 2D draw categories:** `:draw/image` (default `:local`, opt-in `:screen-aa`), `:draw/mesh-2d` (`:local`), `:draw/text` (`:glyphs-transform? true`), and `:draw/path` / `:draw/fill-rect` / `:draw/fill-circle` / `:draw/stroke-rect` / `:draw/stroke-circle` when `:transform-mode :local`.
   - Uniforms: `mvp = (m/mat4-mul ortho model-m)`, `model = model-m`, `inverse_model = identity-mat4`.
   - Singular `:model-m` (`|det(2x2)| <= 1e-12`): valid no-op (0 draws emitted).
   - Local-space `:draw/image` (`path/image-quad-local`) emits a 6-vertex `Packed12F` quad preserving V-flip UVs; `:geometry-cache` keys on `[:draw/image :local (:rect op) (:image/src-rect op) (:image/fit op) (:opacity op) width height]` (never `:model-m`).

- **3D mesh geometry:** `:draw3d/mesh` geometry is keyed by the op alone. Model matrices are per-draw uniform data. A byte-bounded geometry cache for default-mode 2D shapes without `:transform-mode :local`, screen-anchor text, `:screen-aa` images, and clip paths under non-translation transforms remains open.

### 3.2 Logical Identity, Buffer Keying, Disjoint Accounting Buckets & Admission State Machine (`wgpu_renderer.cljc`)

1. **Logical identity & buffer keying:**
   - Equal `[:id resource-id revision]` denotes identical immutable content; mismatched `[width height format mip-count]` at the same revision is a `:validation-failure`; higher revision schedules old physical IDs for retirement.
   - Physical buffer keys include role, usage, and representation: `[:vertex 3 :packed12f geom-key]`, `[:index 5 :u16 geom-key]`, `[:index 5 :u32 geom-key]`. The uniform arena, instance chunk storage (formerly `[:storage 17 :instances chunk-key]`), and lighting arena (formerly `[:storage 17 :lighting light-key]`) use `:transient-buffers` (§3.2.4).
   - Zero CPU-retention audit (`:resource/retain-cpu? false`): `:static-textures` stores metadata + physical IDs only (`0` bytes in `:cpu-recovery-bytes`); for static buffers, `:geometry-cache` and `:static-buffers` drop packed `:bytes` once the upload `:wgpu/write-buffer` is acknowledged; `:outbound-pending` releases flushed effects.
2. **Full-budget disjoint byte buckets & child-view residency invariant (`lib.rs:313`):**
   - **Complete budget ledger:** All physical texture allocations sharing the native texture budget—including `:static-textures`, render targets, MSAA/depth-stencil attachments, persistent/post targets, and atlases—are tracked in the ledger. Non-evictable allocations (render targets, active attachments, atlases) carry `:evictable? false` so they always count toward residency while remaining excluded from LRU victim selection.
   - Every physical texture belongs to **at most one** disjoint bucket:
     - `live-bytes`: all active physical textures (evictable `:static-textures` plus non-evictable render targets, attachments, and atlases).
     - `pending-create-bytes`: physical textures with in-flight `:wgpu/create-texture` (moves to `live-bytes` on `:wgpu/ok`, dropped on `:wgpu/error`).
     - `quarantined-destroy-bytes`: evicted textures moved out of `live-bytes` into `:evicting-resources` with tracked `{:remaining-child-views #{view-ids...} :parent-destroyed? false :bytes B}`. Because native retains texture residency while **any** child view survives even if the parent ID was removed (`lib.rs:313`), child views are destroyed **first** and parent `:wgpu/destroy-resource` is emitted **only after every child view destroy receives `:wgpu/ok`**; `quarantined-destroy-bytes` is debited to `0` **only** when both `:parent-destroyed? true` AND `:remaining-child-views` is empty. On either child-view or parent destroy `:wgpu/error`, the texture remains in `quarantined-destroy-bytes` owned by `:evicting-resources` with zero bytes prematurely freed.
   - **Single prospective formula (used identically for admission, victim selection, and resumption):**
     `prospective(needed) = live-bytes + pending-create-bytes + quarantined-destroy-bytes + reserved-bytes + needed <= budget`.
3. **Serialized suspend/resume admission state machine:**
   - Compute `pinned = union(current-frame-res-ids, all :res-ids in :in-flight-fenced where seq > completed_watermark, all :res-ids in :in-flight-unfenced)`. Include every transient buffer bound by a pending or un-retired submission, including digest hits.
   - While `:awaiting-eviction`, `:awaiting-drain`, or `:awaiting-atlas-write` is active, frame admissions across all surfaces are **serialized** (no second surface can steal capacity freed for the suspended frame).
   - If `prospective(needed) > budget`:
     1. If unpinned `:evictable? true` victims (`[last-used-frame alloc-seq]` ascending) suffice, move them from `live-bytes` to `quarantined-destroy-bytes` (`:evicting-resources`), reserve `needed`, emit `:wgpu/destroy-resource` for their child views first (gating each victim's parent destroy on its child views' `:wgpu/ok`), and suspend in `:awaiting-eviction`.
     2. Otherwise, if `:gpu-completion-events false` and `:blocking-drain true` and draining `:in-flight-unfenced` would unpin enough victims, emit `{:effect :wgpu/poll :wait? true}` and suspend in `:awaiting-drain`, retrying victim selection after drain `:wgpu/ok`.
     3. Otherwise, reject immediately with `:wgpu/resource-budget-exceeded`. Transient admission uses the same rejection reason with `:budget :transient-buffers`.
   - When a quarantined victim reaches both `:parent-destroyed? true` and empty `:remaining-child-views`, debit `quarantined-destroy-bytes` and delete the quarantined alias; once `prospective(0) <= budget` (with `needed` already in `reserved-bytes`), automatically resume the suspended frame once and convert `reserved-bytes` into `pending-create-bytes`. On any child-view or parent destroy `:wgpu/error`, retain ownership in `:evicting-resources` without debiting bytes, release `reserved-bytes`, and fail the suspended frame with `:wgpu/error`. On `:wgpu/device-lost`, cancel suspension cleanly.

4. **Transient upload buffers:**
   - The uniform arena (including XR), lighting arena, and instance chunk storage share a typed digest ledger, `:transient-buffers`. Create and write each ID exactly once, before the first submission that binds it. A digest hit binds the same immutable ID while earlier GPU work is in flight. Each entry records `:res/id`, numeric `:bytes`, `:last-used-frame`, and `:state`. Packed payloads are recomputed and never retained in the ledger in either CPU retention mode. These buffers are outside texture residency and admission accounting.
   - Record every bound ID in the frame's `:res-ids`. Pending submissions, fenced submissions above `:completed-watermark`, and unfenced submissions awaiting successful drain pin these IDs. Reap after each encode, each submit acknowledgement, and each successful retirement event when an entry is unpinned and at least `:transient-grace-frames` encodes old (default 4). Live entries are therefore bounded by the buffers pinned by submissions plus the buffers bound in the grace window. Reap effects from encoding precede the submit and are excluded from frame resources and request IDs. Detaching a surface, XR or not, releases pending pins for that surface and leaves its arena to normal grace-based retirement.
   - Count un-retired submissions that bind transient buffers against `:transient-inflight-frames` (default 16). Fenced hosts rely on completion events. On unfenced blocking-drain hosts a drain follows the accepted frame that exceeds the cap. A legacy host that only reports successful presentation uses that fact to confirm acceptance for transient pins. On hosts with neither capability, pending submissions also count toward the cap. At the cap, frames that would mint a transient buffer are refused and digest hits can still present.
   - **Host restrictions.** With neither capability, unfenced pins persist until device loss or reset, so new content remains refused once unretired work fills the cap. No adapter in `src/` currently runs this renderer in that mode. On unfenced blocking-drain hosts, a scene that binds transient buffers every frame triggers a drain every 17 frames at the default cap, even for static content. This applies to layout-1 Jolt contexts and libraries without extension bit 1. Enable bit 1 for completion events where available. Layout-2 Jolt requests it by default.
   - Drivers that call `handle-event` directly must flush `:outbound-pending` after the call. The `demo:postgraphics-mac` driver folds `handle-event` without flushing, so it does not retire transient buffers.
   - Destroy success removes the entry. Destroy error keeps it charged as `:destroy-failed`, outside digest lookup, with no retry or frame rollback. Create or write error drops the matching entry without a destroy. Drain errors and acceptance-unknown submits keep their pins. Device loss, terminal reset, a new ready epoch, XR session loss, and transport loss discard the ledger without effects. Old epoch acknowledgements are ignored. A non-texture cache wipe leaves the ledger intact. The host frees its resources on context teardown.

### 3.3 Per-Draw Samplers, Base-Level Mip Clamping & Admission-Reserved Atlas Uploads

1. **Per-draw samplers (`:texture/filter`, `:texture/wrap`, `:texture/mipmap`):** `:texture/mipmap false` binds a **1-mip texture view** (`base_mip = 0, mip_count = 1`), keyed by `[tex-id base-mip mip-count]` and `:sampler-ids {[mag min mip addr] -> id}`.
2. **Admission-reserved logical atlas lifecycle with arrival-time writer claim (`:wgpu/create-atlas`, `:wgpu/update-atlas-region`):**
   - Producers address atlases solely by portable `:atlas/id`, `:atlas/generation` (`[1..2^53-1]`), and `:atlas/expected-revision` (`[0..2^53-1]`). Creation initializes all mips at revision `0` (`:write-state :idle`) and commits on `:wgpu/ok`.
   - **Preventing reader-first, writer-first, and waiting-writer races:** Maintain `:atlas-readers {[atlas-id gen rev] -> #{admission-or-submission-keys}}` and per-generation lock state `{:committed-rev R :write-state <:idle|:waiting-for-readers|:write-in-flight> :active-patch <nil|patch> :queued-patches [...]}` (where `tail-pending-rev` is `R` when `:idle`, or `R + 1 + (count queued-patches)` when `:waiting-for-readers` or `:write-in-flight`).
     - **Reader admission:** When a frame referencing `[atlas-id gen]` is admitted while `:write-state :idle`, immediately register `[atlas-id gen R]` in `:atlas-readers` (covering frames suspended in `:awaiting-eviction`/`:awaiting-drain`; released only on cancellation, definite `:disposition :rejected` error, or GPU retirement). As soon as `:write-state` leaves `:idle` (`:waiting-for-readers` **or** `:write-in-flight`), **admission to `R` is closed**: new frames referencing `[atlas-id gen]` suspend in `:awaiting-atlas-write` until all active/queued writes commit and then admit against the new `:committed-rev`.
     - **Arrival-time writer claim & serialization:** When `:wgpu/update-atlas-region` (`expected -> next = expected + 1`) arrives:
       - If `next <= committed-rev`, treat as a no-op.
       - If `:write-state :idle`: if `expected != committed-rev`, fail immediately with `:target-revision-mismatch`; otherwise **atomically claim `R -> R+1`** and close admission to new `R` readers immediately—entering `:write-state :waiting-for-readers` if `:atlas-readers` has any entries with `rev <= R`, or transitioning directly to `:write-state :write-in-flight` and emitting `:wgpu/write-texture-region` if `:atlas-readers` has `0` entries with `rev <= R`.
       - If `:write-state` is `:waiting-for-readers` or `:write-in-flight`: enqueue in FIFO `:queued-patches` iff `expected == tail-pending-rev`; reject any competing patch for an already-claimed transition (e.g. a second writer requesting `R -> R+1` while the first writer is still `:waiting-for-readers`) immediately with `:target-revision-mismatch`.
     - **Reader drain, single write emission & commit:** While in `:waiting-for-readers`, if the only blocking readers are in `:in-flight-unfenced` (under `:gpu-completion-events false`, `:blocking-drain true` with no eviction pressure), the waiting patch initiates the **same request-keyed blocking drain** (`barrier-reqs = (set (keys (:in-flight-unfenced s)))`, emitting `{:effect :wgpu/poll :wait? true}` in `:awaiting-drain`). Once `:atlas-readers` for `rev <= R` reaches `0`, transition `:waiting-for-readers -> :write-in-flight` and emit **exactly one** `:wgpu/write-texture-region`. On correlated `:wgpu/ok`, commit `committed-rev = R+1`; if `:queued-patches` is non-empty, pop the next patch directly into `:write-in-flight` (zero `R+1` readers have been admitted), otherwise transition to `:idle` and release suspended readers.
   - **Recovery event:** On `:wgpu/device-lost` or poisoned-atlas error, renderer marks the atlas `:lost` and emits `{:event :wgpu/atlas-lost :atlas/id id :atlas/generation gen :reason ...}`; producer re-creates at `gen + 1`.
   - **Native `jolt_wgpu_write_texture_region` validation:** Checked bounds (`x.checked_add(w)`, `y.checked_add(h)`), `-7` on persistent target/bad mip/zero extent/OOB/unaligned compressed rect/length mismatch, `-8` on `format.is_depth_stencil_format()` or `sample_count > 1`, block-rounded copy extent `(cols * bw, rows * bh)`, and partial writes do **not** set compressed full-mip readiness bits.

---

## 4. Phase 3: Vector Path Styling, Batched Geometry & Depth-Preserving Stencil Clipping

### 4.1 Stroke & Fill Grammar (`lowering.cljc`, `path.cljc`)

- `:stroke-join` (`:bevel`/`:miter`/`:round`), `:stroke-cap` (`:butt`/`:square`/`:round`), `:miter-limit` (`>= 1.0`), `:stroke-dash` (finite non-negative, at least one positive, odd-length doubled), `:stroke-dash-offset` (normalized via `(mod offset total-dash-len)`), `:fill-rule` (`:nonzero`/`:evenodd`).
- Propagate `:fill-rule` through all `path.cljc` stages (`sweep`, boundary extraction, core validation, thin-feature recovery) while keeping `:nonzero` union for stroke overlaps. Dash splitter resets per subpath, handles closed-seam joins, and advances deterministically past `0.0` entries.

### 4.2 Indexed `:draw/mesh-2d` & Quantized 48B GPU Instancing (`lowering.cljc`, `wgpu_renderer.cljc`, `wgsl.cljc`)

1. **`:draw/mesh-2d`:** Required `:vertices`, `:indices` (`0 <= i < count(vertices)`), optional `:color`, `:colors` (overrides `:color`), `:uvs`, sampler keys, `:resource/id`. Empty vertices/indices = valid no-op. `Uint16` (`format = 0`) for `<= 65535` vertices, `Uint32` (`format = 1`) otherwise; pad `Uint16` upload bytes with 2 trailing zero bytes when `(* 3 (count indices))` is odd (`len % 4 == 0` for `lib.rs:282`) while passing the logical index count to `:draw-indexed`.
2. **GPU Instancing (`:instances` on `:draw/image` and `:draw/mesh-2d`):**
   - Input `:color [r g b a]` (finite in `[0.0, 1.0]`, rejected outside) is quantized to 8-bit UNORM via round-half-up `u8 = floor(c * 255.0 + 0.5)` and packed LE into `u32 color_rgba8` (`unpack4x8unorm`).
   - Exact 48B `InstanceHeader` (`count: vec4<u32>, reserved0: vec4<f32>, reserved1: vec4<f32>`) + 48B `Instance2D` (`pos_scale: vec4<f32>`, `uv_rect: vec4<f32>`, `rotation: f32`, `color_rgba8: u32`, `pad0: u32`, `pad1: u32`), matching opcode `10` (`48 + 48 * count`).
   - Independent chunking: `max_per_chunk = floor((max_storage_buffer_binding_size - 48) / 48)`. Each chunk `c` is placed at its own `min_storage_buffer_offset_alignment`-aligned offset `off_c` with its own 48B `InstanceHeader` (`count.x = k_c`), bound via opcode `10` (`offset = off_c, count = k_c`), and drawn with `instance_count = k_c`.

### 4.3 Sequence-Planned Stencil Clipping (`lowering.cljc`, `wgpu_renderer.cljc`, `native/jolt-wgpu`)

- `:clip/push-oriented-rect` and `:clip/push-path`, balanced with `:clip/pop` (max depth `<= 255`).
- **Whole-sequence attachment planning:** If any pass in a depth-preserving chain (primary surface, secondary surfaces, or 4× MSAA targets) uses stencil clipping, allocate that chain's shared depth-stencil attachment as `Depth24PlusStencil8` (`format = 6`, `depth_attachment = 2`) from the **first** pass in the chain.
- **Balanced stencil-zero invariant:** The first pass in any depth-preserving chain clears depth+stencil (`1.0`, `0`); every stencil-clipped pass balances pushes and pops, guaranteeing stencil is `0` at every pass exit.
- **Push / draw / pop protocol:**
  - Push (`d -> d+1`): `0x18` (`STENCIL_REF d`), bind kind `16` (`fs_stencil`, `depth_attachment = 2`, `stencil_mode = 2` IncrementClamp, **no** op `9`/`10`), draw **non-overlapping** interior triangulation (zero AA fringe); save `{:geom-key :model-m :scissor}` on clip stack.
  - Clipped draw at depth `d`: `0x18` (`STENCIL_REF d`), bind draw pipeline (`depth_attachment = 2`, `stencil_mode = 1` `Equal`/`Keep`).
  - Pop (`d -> d-1`): `0x18` (`STENCIL_REF d`), bind kind `16` (`stencil_mode = 3` DecrementClamp), replay saved push-time geometry, transform, and scissor.
- Pipeline cache key includes `[kind color-format surface-format depth-attachment depth-state sample-count blend-mode stencil-mode]`; 3D mesh depth state is enabled for both `depth_attachment == 1` and `depth_attachment == 2`.

---

## 5. Phase 4: Pluggable Unicode MSDF Typography, Halos & Transformed Text

### 5.1 Unified Atlas Snapshot & Text Caching (`font.cljc`, `lowering.cljc`, `wgpu_renderer.cljc`)

- Single immutable atlas snapshot (`:atlas/id`, `:atlas/generation`, `:atlas/kind` `:msdf`/`:alpha`, `:atlas/px-range`, `:atlas/em-size`, `:atlas/pad-px`, `:atlas/texture`, `:atlas/fallback`, `:atlas/glyphs`) passed through validation, `font/measure-text`, lowering, and tessellation. (Complex OpenType shaping and BiDi are explicitly deferred.)
- `:draw/text` optional keys: `:font/atlas`, `:halo-color`, `:halo-width` (`>= 0.0`, **requires `:atlas/kind :msdf`** when `> 0`), `:rotation`, `:glyphs-transform?`, `:path` (`>= 2` points; skips zero-length segments, falls back to horizontal if total length `== 0`, clips glyphs outside `[0, total-len]`), `:path-align`, `:path-offset`.
- `:custom-font-atlas false` limits text to the embedded default atlas. `:gpu-font-atlas false` refuses atlas textures backed by GPU resources. Browser WebGPU accepts custom atlases with static texture maps. Canvas2D uses system fonts and advertises both flags as false.
- **Geometry cache key:** Unconditionally includes **all** baked placement, color, and per-glyph halo-expansion inputs in both screen-anchor and `:glyphs-transform? true` modes: `[atlas-id atlas-generation text font-size align color baseline-x baseline-y rotation path path-align path-offset glyphs-transform? per-glyph-halo-expansions]`, where `per-glyph-halo-expansions` is the ordered vector of `[halo-tx-g halo-ty-g quantized-effective-halo-px-g]` across emitted glyphs.

### 5.2 Per-Glyph Composed Affine MSDF Halo Math, Empty Glyphs & Separate Alpha Branch (`ui.wgsl`)

- **Empty glyphs:** Skip any glyph with `qw <= 0`, `qh <= 0`, `du <= 0`, or `dv <= 0` before division (advance cursor normally, emit 0 vertices).
- **Composed per-glyph affine edge scales (supports nonuniform scale, skew, label rotation, and path-tangent rotation):** For each glyph `g`, compose the effective draw transform (`model-m` when `:glyphs-transform? true`, identity otherwise) with the glyph's own placement rotation `glyph-m` (label `:rotation` or `:path` tangent rotation at the glyph anchor): `M_g = (m/mat4-mul eff-model-m glyph-m)`, and take its 2×2 linear part `A_g = [[a00 a01] [a10 a11]]` (skip glyph if `|det(A_g)| <= 1e-12`):
  - Perpendicular screen-pixel edge scales: `sx_g = |det(A_g)| / hypot(a01, a11)`, `sy_g = |det(A_g)| / hypot(a00, a10)`.
  - `tx_per_local = (du * atlas_w) / qw`, `ty_per_local = (dv * atlas_h) / qh`.
  - `max_halo_texels = min(px_range * 0.5, pad_px)`.
  - **Single floored per-glyph halo width (used for both geometry and shader):** Compute `max_halo_px_g = max_halo_texels * min(sx_g / tx_per_local, sy_g / ty_per_local)`, then choose the largest multiple of `0.01 px` at or below `min(halo_w_px, max_halo_px_g)`. Compare the nearest cent with the limit in pixel units and step down one cent if it exceeds the limit. This preserves exact cent boundaries without expanding past the padding.
  - Derive both axis texel expansions directly from `q_g`: `halo_tx_g = clamp(q_g / max(sx_g / tx_per_local, 1e-6), 0, max_halo_texels)`, `halo_ty_g = clamp(q_g / max(sy_g / ty_per_local, 1e-6), 0, max_halo_texels)`.
  - Expand glyph `g`'s local quad by `(halo_tx_g / tx_per_local, halo_ty_g / ty_per_local)` and normalized UVs by `(halo_tx_g / atlas_w, halo_ty_g / atlas_h)`, clamped strictly to the glyph's padded atlas cell.
  - **Per-glyph shader `effective_halo_px` delivery:** Partition emitted glyphs into contiguous runs (preserving glyph order) by equal `q_g`, issuing one draw per run with `Parameters.effects.w = q_g` so geometry padding and fragment SDF halo width match identically per glyph even on curved labels under nonuniform scale (uniform/unclamped labels stay a single draw).
- **`fs_glyph` (`ui.wgsl`):**
  - `mode < 0.5` (`:alpha`): read coverage strictly from `texel.a` (never RGB median); ignore `halo_w`.
  - `mode >= 0.5 && mode < 1.5` (`:msdf`): `sd = (median(texel.r, texel.g, texel.b) - 0.5) * pixel_range`, `fill_a = clamp(sd + 0.5, 0.0, 1.0)`; if `effective_halo_px > 0 && p.stroke.a > 0`, `halo_a = clamp(sd + effective_halo_px + 0.5, 0.0, 1.0)`, premultiplied fill-over-halo composite; when `halo_w == 0`, bit-identical to pre-Phase-4 `fs_glyph`.

---

## 6. Phase 5: General `:draw3d/mesh` & Mixed 2D/3D Rendering

- Lift `:external-texture`-only and `:lighting-enabled false`-only rejections in `wgpu_renderer.cljc`.
- **Material/pipeline matrix:**
  - **Unlit (`kind 3`, builtin):** Dedicated `mesh_unlit.wgsl` (zero static reference to `@group(2)` or `lighting`), `inverse_model`, `@group(1)` albedo view/sampler (or 1×1 white `:placeholder`), **no `@group(2)`** (scoped to builtin `kind == 3` in `context.rs`).
  - **Lit (`kind 2`):** `mesh.wgsl` (`MESH_LIT=true`), `inverse_model`, `@group(1)` albedo view/sampler (or `:placeholder`), `@group(2)` `Lighting` via opcode `10` aligned to negotiated `min_storage_buffer_offset_alignment`, `max_lights = floor((max_storage_buffer_binding_size - 48) / 48)`. For `logical_count == 0`, bind 1 zeroed dummy `Light` (`physical_count = max(1, logical_count)`, `header.camera_count.w = 0.0`).
  - **Shadowed (`kind 22`):** `cascades.wgsl` (`fs_shadowed`), untextured vertex-colored (`:texture nil`, `:lighting-enabled false`), `world_to_view` in matrix slot 2, `@group(1)` + `@group(2)` via opcode `0x1d`.
  - **Textured or lit + shadowed:** Rejected before submission with `:wgpu/unsupported` (`:reason :shadowed-mesh-requires-untextured-unlit`).
- `:mesh-3d-light-limit` gives the host's maximum logical lights per lit mesh. WebGPU and Flutter report the fixed shader capacity of 8. Native layout 2 derives its capacity from the storage binding size. An over-limit draw is refused with `:mesh-light-limit-exceeded`.
- Mesh albedo may sample a color render target. A depth-only source is refused with `:mesh-albedo-requires-color-texture`.
- Shadowed meshes are native-only. Browser WebGPU advertises `:mesh-3d-shadowed false`, with its earlier shadow pipeline pending an owner decision.
- Native shadow visibility compares receiver depths in the caster's remapped depth space, `(z + 1) / 2`, and uses the final cascade beyond its split.
- Update `mock_wgpu.cljc:161` to validate storage offset alignment and binding size against negotiated limits.
- **Lighting convention (ratified 2026-12-11, Phase 5 Architect round 2 — supersedes v4 "Lighting" where they conflict):** a directional light's `:direction` is the **surface-to-light** vector, used as authored (no negation); `:material/specular` is used **as authored** (the specular scalar is not sRGB-linearized; light `:color` and `:fill` are linearized as before). All four implementations (CPU `raster.cljc`, native `mesh.wgsl`, WebGPU `wgsl.cljs`, Flutter) follow this convention. Superseded as historical: v4's `L = -normalize(light.direction)` and its sRGB treatment of `:material/*`; the `dao.postgraphics.wgpu.md` §2.1.4 items listing the positive direction and raw specular as deviations to fix; the `dao.postgraphics.flutter.md` shader sample negating the light direction.
- Canvas2D advertises `:mesh-3d-lit true` (software Blinn-Phong through the shared raster, matching Flutter's capability map).

---

## 7. Verification Matrix & Incremental Compatibility Gates

Wire formats require **exact byte equality** against independent Rust + portable fixtures; controlled clear/integer readbacks require **exact pixel equality**; shader/MSAA/derivative/lighting readbacks record `[backend format sample-count adapter]` with explicit per-channel tolerance (`<= 2/255`).

| Phase | Test Suites | Required Assertions |
| --- | --- | --- |
| **Phase 1** | **New** `test/dao/postgraphics/binary_test.cljc`; `test/dao/postgraphics/wgpu_renderer_test.cljc`; `native/jolt-wgpu/src/{lib,events,replay,surface}.rs` (incl. `replay.rs:973` corpus) | Independent Rust/portable fixtures for `:legacy-mock`, `:native-layout-1`, `:layout-2`; old-client/new-library (default `enabled_extensions = 0` emits no `kind = 5` & returns `0`), new-client/old-library (no extension symbol), and two contexts with different extension masks on one library; mixed poll batch `[error (kind 4), completion (kind 5, 23B), reconfigured (kind 2)]` with truncation at every boundary + diagnostic-saturation survival; accepted-write/failed-present on **both** revised library (irrevocable commit + separate present error) and legacy library profile (passing `:disposition :acceptance-unknown` through the ordinary event handler with pins retained and written persistent targets unreadable even after a successful drain); submit-triggered `kind = 2` reconfiguration racing resize + resize→detach→slot-reuse asserting exact logical `:surface/id`, `:surface-epoch`, `:req/id`, and delivery order of every event; unfenced blocking-drain eviction & drain-timeout safety; `:wgpu/ready` creating 0 surfaces; `poll!` retry loop + 1-arg `decode-poll`; Linux Xlib/Wayland 32B & 40B + 32-bit XID overflow + display-gated smoke tests; Android `Inherit`-only `-8`; Flutter interleaved `2D->3D->2D` atomic `:wgpu/unsupported` with zero effects. |
| **Phase 2** | `test/dao/postgraphics/wgpu_renderer_test.cljc` (`mock_wgpu.cljc`), `native/jolt-wgpu/src/lib.rs` | Asymmetric top/bottom projection/scissor/offscreen orientation check; 1,000-frame pan/zoom over 16 images emits 0 new vertex buffers; distinct vertex/index buffers under one mesh ID + post-ack zero CPU-byte inspection; full-budget ledger fixture including a live non-evictable render target + disjoint-bucket eviction suspend/resume with 1 victim, two surfaces competing for freed bytes, and **both** child-view-fail/parent-not-debited and child-view-ok/parent-destroy-fail failure orders; presentation-before-completion & two-surface pinning; `:texture/mipmap false` distinct-mip-color readback; suspended-reader → atlas-patch → resume, waiting-writer sequence (`reader A -> writer B -> competing writer C -> new reader` all before A retires, plus new reader & competing patch before write `:wgpu/ok`), unfenced atlas update with no eviction triggering blocking drain, `:wgpu/atlas-lost` recovery, and `jolt_wgpu_write_texture_region` bounds/alignment/depth-only/compressed-readiness tests. |
| **Phase 3** | `test/dao/postgraphics/path_test.cljc`, `test/dao/postgraphics/wgpu_renderer_test.cljc`, offscreen readback | Stroke joins/caps/miter/negative-offset dashes/zero-length dash entries/closed seams; nested/self-intersecting/thin `:fill-rule :evenodd`; `:draw/mesh-2d` single-triangle (6B→8B padded `Uint16`), `Uint16`/`Uint32` boundary, empty mesh; `:instances` halfway-color quantization (`0.5 -> 128`), `capacity + 1` chunking with distinct final instance, and nonzero aligned offset; depth-preserving `3D -> stencil-clipped 2D` sequence verifying numerical 3D depth after overlay, stencil-only draw without op `9`, and nested mixed clips with transform changes. |
| **Phase 4** | `test/dao/postgraphics/font_test.cljc`, offscreen readback | Two identical labels with distinct anchors/colors (both screen-anchor and `:glyphs-transform? true`), same halo label at two scales, sheared/skewed MSDF glyph, zero-area glyph with nonzero advance, curved multi-glyph `:path` label under nonuniform scale where one rotated glyph reaches its padding limit while another does not plus a fixture immediately below a `0.01 px` quantization boundary (e.g. `0.006 px -> 0.00 px`, verifying quad expansion and `Parameters.effects.w` match `q_g` without exceeding padding); unified atlas snapshot parity; non-ASCII Unicode MSDF, rotated & curved `:path` labels; embedded `:alpha` rejecting `:halo-width > 0` and preserving transparent interior. |
| **Phase 5** | `test/dao/postgraphics/wgpu_renderer_test.cljc` (versioning legacy rejection at `:829`), native WebGPU validation & readback | Fresh standalone unlit builtin `kind 3` (`mesh_unlit.wgsl`, zero static `@group(2)` reference) draw with no preceding lit bind + alternating `kind 2`/`3`/`16` through native validation; lit zero-light, lit multi-light, and unlit textured/untextured `:draw3d/mesh`; untextured shadowed `kind 22` crossing cascade split with moving camera; rejection of textured/lit+shadowed combination; 4× MSAA resolve + 2D/text overlay pass order parity. |
| **Transient uploads** | `test/dao/postgraphics/wgpu_renderer_test.cljc`, `mock_wgpu.cljc` | 256-frame bounded arena, delayed and fenced pins, write-once and digest repinning, both unfenced cap paths, instance storage, destroy/upload errors, epoch loss, animated mesh vertex reuse, 10,000-frame XR lifecycle and changing poses, a secondary-surface acknowledgement timeout releasing a pending cap slot (`v10-transient-secondary-timeout-releases-pending-slot`), and mock rejection of in-flight destruction and post-submit writes. JVM, CLJS, Jolt dispatch and portable suites, and post-push Dart. |
