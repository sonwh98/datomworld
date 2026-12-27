# Design: `dao.postgraphics.wgpu` — Native Cross-Platform Terminal on Jolt via Rust `wgpu` and Algebraic Effects

Status: **r4** (2026-11-27), revised to resolve all findings from round 1 and round 2 feasibility reviews: architect (`collab/dao-postgraphics/1795795157000-architect-postgraphics-wgpu-feasibility.gpt-6.1-sol.findings.md`, `1795797511000-architect-postgraphics-wgpu-feasibility-r2.gpt-6.1-sol.findings.md`) and VM/Jolt engineer (`collab/dao-postgraphics/1795795157000-vm-engineer-postgraphics-wgpu-feasibility.glm-5.3.findings.md`, `1795797511000-vm-engineer-postgraphics-wgpu-feasibility-r2.glm-5.3.findings.md`). Target platforms: iOS, Android, macOS, Linux (Windows deferred to post-W5).

Authorities:
- [datom.world.abi.md](./datom.world.abi.md): one abstraction boundary (`dao.stream`), effects out / events in (§6), adapter discipline (§7).
- [dao.stream.host-boundary.md](./dao.stream.host-boundary.md): governing Test 2 (§2.2–§2.3), ownership and freezing-publication laws (§2.4).
- [dao.postgraphics.md](./dao.postgraphics.md), [dao.postgraphics.v2.md](./dao.postgraphics.v2.md), [dao.postgraphics.v4.md](./dao.postgraphics.v4.md): v1–v4 bytecode vocabulary, color/blending rules, widened 3D lines, Blinn-Phong lighting, render targets, and failure semantics.
- [dao.postgraphics.terminal.md](./dao.postgraphics.terminal.md): shared terminal-VM contract (`src/cljc/dao/postgraphics/terminal.cljc`).
- [dao.gui.event.md](./dao.gui.event.md): canonical GUI runtime envelope, presented geometry, input profiles, and coordinate-space contract (`src/cljc/dao/gui/event.cljc`).
- [dao.postgraphics.web.gpu.md](./dao.postgraphics.web.gpu.md): WebGPU lowering model.
- [yin.repl-jolt-implementation.md](./yin.repl-jolt-implementation.md): Jolt FFI (`jolt.ffi`), layout gates, blocking-FFI GC progress (§935), and `native/jolt-*` conventions.

---

## 1. Summary & Architectural Thesis

`dao.postgraphics.wgpu` is a cross-platform native terminal for `dao.postgraphics` v1–v4 written **in Jolt** (Clojure on Chez Scheme 10.4.1), driving the GPU through a **minimal Rust `wgpu` C-ABI shim** (`native/jolt-wgpu`) structured as an **algebraic effect handler** over `dao.stream`.

Core design commitments:

1. **Jolt owns 100% of rendering policy and lowering.** Frame validation (`dao.postgraphics.lowering/validate-frame!`), ordered pass-segment lowering (`dao.postgraphics.lowering/lower-frame`), uniform/vertex packing (`dao.postgraphics.packing`), 2D path tessellation, projected wide-line expansion, mip-generation pass encoding, canonical signal accounting (`dao.postgraphics.terminal`), GUI event/geometry normalization, and WGSL shader sources live in portable `.cljc` / `.jolt` code—never in Rust or C.
2. **`dao.stream` is the sole effect boundary (Test 2).** Under `dao.stream.host-boundary.md` §2.2–§2.3, GPU resource creation, buffer/texture uploads, command submission, swapchain presentation, surface lifecycle changes, scheduler/vsync ticks, font-file acquisition, and OS input are external IO actions and cross `dao.stream` as plain-data effects and events. Pure, deterministic, synchronous work (validation, matrix math, vertex packing, command-byte encoding, GUI packet normalization, glyph rasterization of already-supplied font bytes) executes directly in Jolt.
3. **Coarse-grained monadic frame effects with immutable per-draw uniform snapshots.** WebGPU's command-buffer model is already a monadic effect description. Rather than issuing chatty per-draw FFI calls, Jolt encodes an entire frame's ordered pass segments, scissor rects, viewports, bind groups (with dynamic uniform buffer offsets into a per-frame uniform arena), and draws into one frozen little-endian byte buffer using **portable monotonic logical resource IDs** and submits it through a single `:wgpu/submit-frame` effect (`jolt_wgpu_submit_frame`). Every draw in a coarse submission reads its own immutable uniform slice—avoiding `queue.write_buffer` overwrite hazards across draws.
4. **Owned, versioned C ABI over Rust `wgpu` (frozen only after native capability proof).** Rather than binding `wgpu-native`'s ~202-function `webgpu.h` directly in Chez Scheme—where `wgpu-native` lags the stabilized Sept 2025 `webgpu.h` header ([webgpu-native/webgpu-headers](https://github.com/webgpu-native/webgpu-headers)), has light maintainer bandwidth ([GPU Web F2F](https://github.com/gpuweb/gpuweb/wiki/GPU-Web-2024-09-F2F)), and has renumbered `SType` enums in patch bumps ([Hundo1018/wgpu-mojo](https://github.com/Hundo1018/wgpu-mojo))—`native/jolt-wgpu` wraps the actively maintained Rust [`wgpu`](https://github.com/gfx-rs/wgpu) crate (pinned to `=29.0.0`) behind a flat, handle-based `extern "C"` ABI (18 symbols, plus a feature-gated test readback symbol). The ABI layout version (`layout = 1`) is **not frozen until after pre-freeze native capability fixtures** in Slices W0a/W0b/W1 prove every ABI-sensitive feature (disjoint-mip same-texture passes, depth sampling, dynamic uniform offsets, storage-buffer light lists, non-sRGB UNORM blending, enabled-device HDR capabilities, and iOS static-symbol / GC constraints).
5. **One Jolt renderer, three interchangeable effect handlers.** Because `wgpu_renderer.cljc` emits plain-data WebGPU effects onto a `dao.stream`, the exact same renderer runs against:
   - `dao.postgraphics.wgpu` (`native/jolt-wgpu` on iOS, Android, macOS, Linux),
   - a browser WebGPU effect handler (`navigator.gpu`), and
   - a pure-data recording/mock handler in headless unit tests (verifying ordered pass-segment splitting, ancestor-target sampling, scissor bounds, delayed/failed presentation accounting, bounded back-pressure, device-lost recovery, and packed bytes with zero GPU).

---

## 2. Layered Architecture & Prerequisites

```text
  dao.scene / immediate producer
        │  (dao.stream: complete v1-v4 frame programs)
        ▼
  dao.postgraphics.terminal      (src/cljc/dao/postgraphics/terminal.cljc — async pending/ack + pacing)
  dao.postgraphics.lowering      (src/cljc/dao/postgraphics/lowering.cljc — v4 normative + ordered segments)
  dao.postgraphics.packing       (src/cljc/dao/postgraphics/packing.cljc  — 48B vertices + variable light layout)
  dao.postgraphics.wgsl          (src/cljc/dao/postgraphics/wgsl.cljc     — portable v1-v4 WGSL shaders)
  dao.postgraphics.binary        (src/cljc/dao/postgraphics/binary.cljc   — pure-CLJC int LE + injected :f32-bits)
  dao.postgraphics.wgpu-renderer (src/cljc/dao/postgraphics/wgpu_renderer.cljc)
        │
        ├── effects out (dao.stream: :wgpu/* plain-data effect maps + :req/id + frozen bytevectors)
        ▼
  dao.postgraphics.wgpu (src/jolt/dao/postgraphics/wgpu.jolt)
    └── jolt.ffi/defcfn ──► native/jolt-wgpu (Rust staticlib/cdylib, 18 extern "C" fns)
                              └── wgpu::Device / Queue / Surface (Metal · Vulkan · D3D12 · GLES)
        │
        ├── events in (dao.stream: epoch-tagged :wgpu/* outcomes, :dao.terminal/* signals,
        │              :surface/* lifecycle/ticks, raw :input/* events)
        ▼
  dao.postgraphics.gui-adapter   (pure normalization/geometry stage: raw :input/* + clipped regions
        │                         → canonical dao.gui.event envelopes + logical y-up coordinates)
        ▼
  dao.gui.event / application interpreters
```

Every stage (`terminal`, `wgpu-renderer`, native/browser/mock handler, and `gui-adapter`) receives distinct reader (`IDaoStreamReader`) and writer (`IDaoStreamWriter`) handles per directional channel from host composition; no stage assumes a handle implements both surfaces. Portable logic uses only `stream/cursor`, `stream/next`, `stream/append!`, and optional `stream/close!`, never transport-private APIs. Delivery, recovery, and driver obligations are specified in §3.5.

### 2.1 Shared Prerequisites (Slice P0 — Required Before W1/W2/W4)

Five gaps in existing shared `src/cljc/dao/postgraphics/` code MUST be fixed in the shared namespaces (never worked around in a wgpu-specific fork) before the dependent slices can claim parity:

1. **Normative v4 lowering reconciliation (`lowering.cljc`, before W1)**:
   - Currently `lowering.cljc` requires `:target/size` and `[:target/id id]`, drops `:target/clear` and `:target/mipmap`, resolves camera/clip/text against the outer viewport rather than the active target, ignores `:clip-stack` when recording `:meta/region` (`lowering.cljc:539`), and estimates text width as `(* (count text) font-size 0.6)` (`lowering.cljc:641`).
   - Update `lowering.cljc` (and its existing consumers/tests) to:
     - accept normative v4 `:target/width` / `:target/height` and keyword `:target/id` references, preserve `:target/clear`, `:target/mipmap`, and target formats, and resolve camera, clip, and text against the **active render target's dimensions** (preserving camera and clip descriptions across target transitions);
     - resolve `:image/source` and `:texture/source` against an already-realized resource cache (resource acquisition stays an effect);
     - intersect `:meta/region` rectangles with the active clip stack, preserving effective paint order and interaction paths (publishing empty geometry when clipped away).
   - *W3 prerequisite*: replace `lowering.cljc:641`'s `count * 0.6` advance heuristic with font/glyph-derived advance before alignment (character counting also differs for supplementary Unicode characters across hosts).
2. **Ordered pass segments preserving bytecode order (`lowering.cljc`, before W1)**:
   - Currently `lowering.cljc` groups draws by target (`:passes`), discarding `:target/push`/`:target/pop` interleaving. When parent target `A` draws, pushes child `B` (which samples inactive `A`), pops `B`, and resumes `A` (which now samples `B`), a per-target dependency graph is cyclic (`A ↔ B`).
   - Replace per-target grouping with an **ordered sequence of pass segments** retaining original op indices, with independent color and depth load/store ops:
     ```clojure
     [{:target :A :color {:load :clear :store :store} :depth {:load :clear :store :store} :draws [:paint-A]}
      {:target :B :color {:load :clear :store :store} :depth {:load :clear :store :store} :draws [{:sample :A}]}
      {:target :A :color {:load :load  :store :store} :depth {:load :load  :store :store} :draws [{:sample :B}]}]
     ```
   - Split segments on `:target/push`, `:target/pop`, mid-pass `:frame/clear`, and `:camera3d/set` (which clears depth while preserving color). Every segment start rebinds pipeline, viewport, scissor, vertex/index buffers, and bind groups.
3. **Asynchronous pending-submission / acknowledgment accounting (`terminal.cljc`, before W1)**:
   - Currently `terminal.cljc:108,143` advances `:presented-frame-id` synchronously when `present-frame!` returns.
   - Add an explicit four-state lifecycle (`preparation` → `outbound-pending` → `awaiting-ack` → `terminal-outcome`) while keeping existing synchronous terminals compatible via an immediate-ack path:
     - Allocate `:submission-id` on ingress; `begin-submission!` records `{:submission-id s :req-id r :device-epoch e :generation-id g :geometry-report geom}` without advancing `:presented-frame-id` or publishing geometry.
     - `ack-presentation!` (on `:wgpu/frame-presented` matching `:generation-id`, `:device-epoch`, and `:req/id`) advances `:presented-frame-id` **exactly once** and publishes `:dao.terminal/presented-geometry`. Duplicate or obsolete acks are idempotent no-ops.
     - Retries (e.g., after `:wgpu/surface-reconfigured`) retain the same `:submission-id`; final drops emit one `:dao.terminal/frame-skipped` without advancing `:presented-frame-id`. `:wgpu/device-lost` triggers `:dao.terminal/reset` with a new `:generation-id`.
     - **Ack deadline & transport recovery (§3.5)**: on entering `awaiting-ack`, record the latest `:surface/tick` `:timestamp-ms` and add configured positive `:ack-timeout-ms`. At the first tick reaching that deadline without a matching ack, retire the submission exactly once as `:dao.terminal/frame-skipped` and enter transport-disconnected/epoch recovery. Effects/events lane loss likewise aborts in-flight work, discards active `:res/id` state, and requires fresh `:wgpu/ready` with a bumped `:device-epoch` before `:dao.terminal/reset` (new `:generation-id`) and resource re-mint. No ambient clock is consulted.
     - **Reliable terminal signals (§3.5)**: amend `emit-signal!` (`terminal.cljc:20–25`) to retain `:dao.terminal/reset`, `:dao.terminal/presented-geometry`, `:dao.terminal/input-profile`, `:dao.terminal/coordinate-space-change`, `:dao.terminal/frame-skipped`, and `:dao.terminal/rejection` in the shared bounded `outbound-pending` retain-and-retry queue; ignore no append result and never drop signals on transient pressure.
     - *"Presented"* means the terminal's defined successful submission/presentation-scheduling point (`queue.submit` + `surface_tex.present`), **not** physical scanout or GPU completion. Resource retirement follows §3.1 separately.
4. **CPU reference oracle reconciliation (`raster.cljc`, before W4)**:
   - SUPERSEDED (2026-12-11, ratified in `dao.postgraphics.v10.md` §6): the positive `(:direction light)` and un-linearized `:material/specular` in `raster.cljc` are now the normative convention, matched by native `mesh.wgsl`, WebGPU, and Flutter. The strict `<` depth-comparison item below is unaffected by that decision and still stands. Original text: `raster.cljc:237` currently uses positive `(:direction light)` instead of normative v4's negated `-normalize(direction)`, `raster.cljc:287` does not linearize `:material/specular` from sRGB, and `raster.cljc:448,535` use strict `<` depth comparison instead of v4's `<=`.
   - SUPERSEDED in part (2026-12-11, `dao.postgraphics.v10.md` §6): the directional-light sign and non-white specular fixtures are no longer fixes to make; the positive direction and as-authored specular are normative. The equal-depth fixture still applies. Original text: Fix `raster.cljc` and add independent equation fixtures (directional-light sign, non-white specular color, equal-depth pass) before using `raster.cljc` as the W4 acceptance oracle.
5. **Pure GUI normalization & geometry stage (`dao.postgraphics.gui-adapter`, before W2/W5)**:
   - `dao.gui.event` (`src/cljc/dao/gui/event.cljc:118`) strictly validates canonical envelopes (`:runtime/source`, `:runtime/seq`, `:runtime/time-us`, `:runtime/value`) and rejects raw `:input/pointer` maps with `:unrecognized-event-kind`.
   - Add a pure `.cljc` adapter downstream of the terminal and raw OS input stream that:
     - publishes `:dao.terminal/input-profile` and `:dao.terminal/coordinate-space-change` (with logical viewport dimensions) per `:generation-id`;
     - converts physical y-down SDL3 pointer/touch observations into canonical `:runtime/source :pointer` / `:keyboard` envelopes in GUI logical y-up coordinates using the active DPI scale;
     - publishes clipped `:dao.terminal/presented-geometry` (with `:generation-id`, `:coordinate-space-id`, `:frame-id`, `:nodes`, `:interaction/path`, `:paint-order`, and empty `:nodes` when all regions are clipped) **before** any pointer packet referencing that frame. Signals and GUI envelopes share §3.5's bounded `outbound-pending` queue: `gui-adapter` must not flush frame N's pointer envelopes ahead of frame N's pending geometry (or its generation/profile/coordinate-space prerequisites), even when appends return `:dao.stream/full`.

### 2.2 Windowing, Pacing, Back-Pressure & Event-In Adapter (SDL3)

Use **SDL3** (`3.4.x`, [Releases · libsdl-org/SDL](https://github.com/libsdl-org/SDL/releases)) as the cross-platform window and event-in shell, obeying SDL3's exact documented contracts:
- **Supported startup path**: Per [SDL3/SDL_EnterAppMainCallbacks](https://wiki.libsdl.org/SDL3/SDL_EnterAppMainCallbacks), `SDL_EnterAppMainCallbacks` is the **only** call made inside `SDL_main`. Initialize Chez Scheme and register `Sforeign_symbol` entries inside `SDL_AppInit`, not before `SDL_EnterAppMainCallbacks`.
- **Thread-safe event deposition (`datom.world.abi.md` §7)**: Because [`SDL_AppEvent`](https://wiki.libsdl.org/SDL3/SDL_AppEvent) can be invoked concurrently from non-main threads for pushed events, the thin C event adapter writes raw events into a mutex-protected (or lock-free MPSC) staging queue and returns immediately without calling Scheme. The single terminal step owner inside `SDL_AppIterate` drains that queue onto the input `dao.stream`—preserving one step owner and zero concurrent Scheme entry.
- **Tick composition & autonomous event delivery (§3.5)**: Each `SDL_AppIterate` tick (1) drains staged SDL observations → (2) reads available GPU facts with `stream/next` on the renderer's event-reader handle → (3) advances terminal/renderer, including tick-based ack deadlines → (4) flushes bounded outbound-pending effects/signals via their writer handles → (5) feeds ordered normalized envelopes to `dao.gui.event`. Independently, the handler's composition-supplied driver steps `jolt_wgpu_poll(ctx, 0, ...)` and deposits ready facts on its event-writer handle; remote handlers do this at the peer. No per-tick outbound `:wgpu/poll` request or synchronous same-tick return is required. Explicit test polls with `:wait? true` are reserved for controlled headless/test points, never the SDL tick thread; the FFI `:blocking` annotation denotes collect-safety, not a promise to block.
- **Pacing, bounded in-flight submissions & transport outcomes (§3.5)**: `terminal/step-until-blocked` defaults to 64 steps (`terminal.cljc:169`); enforce **at most 1 outstanding frame submission** (`max-in-flight = 1`) and a **bounded outbound-pending queue for effects, terminal signals, and GUI envelopes**:
  - While a submission is `awaiting-ack`, stop frame ingress or explicitly coalesce intermediate complete frames, emitting one `:dao.terminal/frame-skipped` per superseded submission, while continuing to service input, lifecycle, and GPU outcomes.
  - `append!` results are read through `:dao.stream/outcome`: remove a pending value only on `:dao.stream/ok`; retain and retry the identical frozen value on `:dao.stream/full` or any non-ok outcome with `:dao.stream/retry? true`. `:dao.stream/closed` and non-retryable `:dao.stream/transport-error` enter transport-disconnected state; other refusals follow §3.5's exhaustive rules.
  - `ringbuffer` **evicts oldest** and never returns `:dao.stream/full`; its reader observes `:dao.stream/gap`. `:full` occurs on ws/remote writers; datagram transports can drop messages instead. Stateful effects/outcomes require no unrecovered mid-stream loss within an epoch: size ring buffers above the maximum per-tick burst (and maximum undrained backlog); any observed stateful-lane gap aborts awaiting-ack as `:dao.terminal/frame-skipped` and forces epoch recovery/re-mint (§3.5). Capacity sizing does not substitute for gap detection.
- **Scheduler ticks vs. true vsync**: [`SDL_AppIterate`](https://wiki.libsdl.org/SDL3/SDL_AppIterate) has no guaranteed display-vsync frequency. Emit `:surface/tick` from `SDL_AppIterate`; emit `:surface/vsync` only when backed by an actual display timestamp (`CADisplayLink` / `Choreographer`).
- **Complete unfiltered event admission & DPI**: Admit pointer/touch, keyboard, IME text-input (`:input/text`), window resize, DPI/scale change, and mobile lifecycle events (`:surface/suspended`, `:surface/resumed`, `:surface/surface-destroyed`, `:surface/surface-created`) without semantic filtering. Framebuffers always use **physical pixels**; pointer coordinates carry physical pixels + DPI scale so `dao.postgraphics.gui-adapter` converts once deterministically to logical y-up coordinates.

---

## 3. Algebraic Effect & Event Vocabulary

All maps are plain EDN data. Every effect carries a Jolt-minted `:req/id` (monotonically increasing integer), and every corresponding outcome echoes `:req/id` and `:device-epoch` so queued or cross-epoch operations correlate unambiguously. **Handler-native pointers or handle numbers never appear on `dao.stream`.**

### 3.1 Portable Logical Resource IDs, Epochs, Lifetimes & Budgets

- **Portable safe-integer ID domain**: Jolt mints **monotonically increasing, never-reused** logical resource IDs (`:res/id`) in `1 .. (2^53 - 1)` (exact in JS `Number`, JVM `long`, Jolt `u64`, Dart `int`). Sentinel `0` means absent/swapchain/default-depth; `u64::MAX` means none/depth-only. ID exhaustion is rejected without wrapping.
- **Device & surface epochs**: `wgpu.jolt` increments `:device-epoch` on every `jolt_wgpu_create_context` (initial or device-lost recovery) and `:surface-epoch` on every `jolt_wgpu_attach_surface` (initial or surface-lost recreation). All `:res/id`s are scoped to the active `:device-epoch`. Referencing a destroyed or prior-epoch `:res/id` returns `-2` (`:wgpu/error`)—never crashing or aliasing a live resource.
- **Failed-write poisoning**: once a write effect resolves an existing buffer/texture at the handler, any upload failure (including a rejected chunked `:wgpu/write-buffer` chunk) atomically marks that `:res/id` **poisoned** before later effects execute. The failed write reports its original error; all subsequent uses of the poisoned ID, including submission references and views of a poisoned parent texture, resolve `-2` in Phase 2 (§5.6), even if the allocation still exists and earlier chunks succeeded. Poisoning is permanent for that ID: later writes cannot clear it; recovery mints a fresh ID and re-uploads the complete retained contents. Already-submitted work retains §3.1's refcount-safe retirement semantics.
- **Direct Rust indexing**: The Rust `Context` indexes `HashMap<u64, ...>` directly by Jolt's logical `:res/id`, keeping frozen `cmd_bytes` 100% deterministic across runs, hosts, and mock handlers with zero handle-translation copy. Duplicate active `:res/id` creation with a **new** `:req/id` returns `-2`; transport retries of an already-applied `:req/id` are deduplicated before entering Rust (§3.5), so retry delivery never repeats creation.
- **Same-queue resource retirement & bounded budgets**: Dropping a resource from Rust's registry (`:wgpu/destroy-resource`) drops the `wgpu` handle while `wgpu`'s internal refcounting keeps any already-submitted GPU commands safe; same-queue ordering permits pool reuse without waiting for physical scanout. Bound the offscreen target pool by configurable entry and byte limits. Transient upload buffers follow the write-once, pin-checked retirement policy in [v10 §3.2.4](./dao.postgraphics.v10.md#32-logical-identity-buffer-keying-disjoint-accounting-buckets--admission-state-machine). A byte-bounded cache for default-mode 2D shapes without `:transform-mode :local`, screen-anchor text, `:screen-aa` images, and clip paths under non-translation transforms remains open.
- **Immutable per-draw uniform snapshots**: Because `queue.write_buffer` calls execute before a subsequent `queue.submit`, writing two draws' uniforms into the same buffer range before one `:wgpu/submit-frame` makes both draws observe the second write ([wgpu Queue::write_buffer](https://docs.rs/wgpu/29.0.0/wgpu/struct.Queue.html#method.write_buffer)). Therefore:
  - `@group(0) @binding(0)` uses a **dynamic uniform buffer offset** (`has_dynamic_offset: true`, binding size `192` bytes).
  - For each frame, Jolt packs every draw's 192-byte uniform header into a uniform **arena buffer** payload. A digest miss uploads it with **one** `queue.write_buffer` before the first `jolt_wgpu_submit_frame` that binds it; each draw selects its own immutable slice through a dynamic offset, so no draw can observe another draw's write. Arena slots are padded to the enabled device's `min_uniform_buffer_offset_alignment` (commonly 256 bytes): the binding stays `192` bytes while the slot **stride** is `align-up(192, min_uniform_buffer_offset_alignment)` (§5.3). Per-draw lighting state rides a separate read-only storage-buffer segment (§5.3), which is what removes the legacy eight-light truncation.

### 3.2 Outbound Effects (`:wgpu/*`)

Every effect is `{:effect tag :req/id r :device-epoch e ...}`; the table gives **all additional keys**, with no implicit handler-state arguments. `r` is a positive safe integer in `1 .. (2^53 - 1)`, never reused; exhaustion refuses without wrapping. Epochs are u32 counters, also refusing on exhaustion. Resource IDs follow §3.1; `:submission-id` is a positive portable safe integer allocated by the terminal. All bytevectors below are frozen values authored by `dao.postgraphics.binary`: resource-creation effects carry packed descriptor bytes, not structured descriptor maps. Buffer creation has only scalar fields.

| `:effect` | additional EDN keys | successful outcome |
|---|---|---|
| `:wgpu/create-buffer` | `:res/id`, `:usage` (u32 bits, §4.3), `:size` (nonnegative safe integer bytes) | `:wgpu/ok` |
| `:wgpu/create-texture` | `:res/id`, `:desc-bytes` (§5.4 texture desc) | `:wgpu/ok` |
| `:wgpu/create-texture-view` | `:res/id` (view), `:texture-id`, `:desc-bytes` (§5.4 view desc) | `:wgpu/ok` |
| `:wgpu/create-sampler` | `:res/id`, `:desc-bytes` (§5.4 sampler desc) | `:wgpu/ok` |
| `:wgpu/create-pipeline` | `:res/id`, `:cfg-bytes` (§5.1) | `:wgpu/ok` |
| `:wgpu/write-buffer` | `:res/id`, `:offset` (nonnegative safe integer bytes), `:data-bytes` | `:wgpu/ok` |
| `:wgpu/write-texture` | `:res/id` (texture, not view), `:mip` (u32), `:data-bytes` (complete tightly packed mip pixels) | `:wgpu/ok` |
| `:wgpu/destroy-resource` | `:res/id` | `:wgpu/ok` |
| `:wgpu/attach-surface` | `:surface/id`, `:surface/kind` (`:window` or `:headless`), `:width`, `:height` (u32 physical pixels) | `:wgpu/ok`; unsolicited `:wgpu/surface-reconfigured` follows |
| `:wgpu/detach-surface` | `:surface/id` | `:wgpu/ok` |
| `:wgpu/resize` | `:width`, `:height` (u32 physical pixels) | `:wgpu/ok`; unsolicited `:wgpu/surface-reconfigured` follows |
| `:wgpu/submit-frame` | `:submission-id`, `:generation-id` (portable string/UUID), `:cmd-bytes` (§5.2, header `req_id = r`) | `:wgpu/frame-presented` only after §4.5 |
| `:wgpu/poll` (optional explicit flush/test effect only) | `:wait?` (boolean) | queued facts, then `:wgpu/ok` for the poll itself; never required for ordinary event delivery (§3.5) |

`:surface/id` is an opaque portable string token minted by the shell, resolved to a retained native surface only inside the handler; headless uses `nil`. Native handle blobs (§5.4) never appear in these maps. Context creation/recovery, layout checking, capability querying and diagnostics are handler bootstrap/internal calls (§7.1), not renderer effects. Bootstrap publishes `:wgpu/ready` after configuration and capability decoding. Unsupported operations emit `:wgpu/unsupported`; other refusals emit `:wgpu/error`. A submit's accepted C return is not a stream success acknowledgment.

**Payload-size & codec contract (§3.5)**: serialized effect lanes MUST use the `dao.stream.cbor` binary codec profile (host bytevectors are CBOR major type 2); `dao.stream.transit-json` rejects host byte arrays. Configure frame/reassembly ceilings above the largest encoded single-mip `:wgpu/write-texture` effect **and** largest `:wgpu/submit-frame`, including envelope/codec overhead. Buffer uploads may be chunked into ordered `:wgpu/write-buffer` effects using `:offset`; texture and command effects remain whole values. Raw unfragmented datagram (about 1,200 bytes) cannot directly carry these large effects: composition must supply fragmentation plus reliable ordered delivery/loss detection, or content-addressed `dao.jing` blob resolution that reconstructs the frozen bytes before the handler executes the unchanged effect. A larger reassembly limit alone does not repair datagram loss.

### 3.3 Inbound Events (`:wgpu/*`, `:surface/*`, `:input/*`)

GPU events are `{:event tag :req/id r :device-epoch e :surface-epoch se ...}` with exactly the additional keys below. `r = 0` denotes unsolicited/bootstrap facts. Epochs describe the originating context/surface; the handler retains that provenance through delayed delivery. The GPU events-in lane requires FIFO delivery (§3.5), including unsolicited `:req/id = 0` reconfiguration events (choice: FIFO events, preserving the existing surface-epoch rules and binary layouts). Unordered delivery must be repaired by composition before this reader; otherwise the lane is not admissible.

| `:event` | additional EDN keys |
|---|---|
| `:wgpu/ready` | `:surface-format` (resolved §4.3 format code, never cfg sentinel `0`), `:capabilities` (decoded map below) |
| `:wgpu/ok` | `:res/id` (affected resource ID, or `nil` for non-resource effects) |
| `:wgpu/frame-presented` | `:submission-id`, `:generation-id` (both copied from the pending submission indexed by `:req/id`) |
| `:wgpu/surface-reconfigured` | `:width`, `:height` (physical pixels), `:surface-format` (resolved format code) |
| `:wgpu/device-lost` | `:reason` (u32), `:message` (UTF-8 string; empty if unavailable) |
| `:wgpu/error` | `:code` (negative §4.4 code), `:message` (UTF-8 string) |
| `:wgpu/unsupported` | `:code` (`-8`), `:message` (UTF-8 string) |

The exact `:capabilities` map is `{:version 1 :enabled-features bits :formats {1 row1 2 row2 3 row3 4 row4 5 row5} :min_uniform_buffer_offset_alignment u32 :min_storage_buffer_offset_alignment u32 :max_texture_dimension_2d u32 :max_storage_buffer_binding_size u32 :max_bind_groups u32}`. Each format row is `{:renderable? boolean :blendable? boolean :filterable? boolean}` decoded from §5.4's enabled-device bits. Feature bits use `[lo-u32 hi-u32]` in EDN so browser numbers stay exact. The three handlers expose this same schema, including both alignment limits.

Raw shell events are `{:event tag :surface/id token :surface-epoch se :timestamp-ms ms :timestamp-ns-fraction ns ...}`. `ms` is an integer millisecond timestamp in the portable safe-integer domain; `ns` is `0..999999`, the remainder within that millisecond. These share a monotonic clock origin within the shell session. Coordinates and extents are physical y-down pixels; `:scale` is positive device pixels per logical pixel. Every key in each row is present (use `nil` only where stated); no native pointer is admitted.

| `:event` | additional EDN keys |
|---|---|
| `:surface/tick`, `:surface/vsync` | none (vsync requires a real display timestamp, §2.2) |
| `:surface/resize`, `:surface/scale-changed` | `:width`, `:height` (u32), `:scale` |
| `:surface/surface-created` | `:width`, `:height` (u32), `:scale` (token resolves the newly retained native surface) |
| `:surface/surface-destroyed`, `:surface/suspended`, `:surface/resumed`, `:surface/close-requested` | none |
| `:input/pointer` | `:pointer-id` (safe integer), `:pointer-kind` (`:mouse`, `:touch`, `:pen`), `:phase` (`:down`, `:move`, `:up`, `:cancel`, `:enter`, `:leave`), `:x`, `:y`, `:scale`, `:button` (integer or `nil`), `:buttons` (u32 mask), `:pressure` (number or `nil`), `:modifiers` (set below) |
| `:input/wheel` | `:x`, `:y`, `:scale`, `:delta-x`, `:delta-y` (physical pixel deltas, positive right/down), `:modifiers` |
| `:input/key` | `:phase` (`:down`, `:up`), `:scancode` (SDL u32), `:key` (SDL keycode integer), `:repeat?` (boolean), `:modifiers` |
| `:input/text` | `:text` (committed UTF-8 string) |
| `:input/composition` | `:text` (IME preedit string), `:selection-start`, `:selection-length` (Unicode scalar indices, normalized from host units by the shell) |

`:modifiers` is a subset of `#{:shift :control :alt :meta :caps-lock :num-lock}`. Touch observations use `:input/pointer` with `:pointer-kind :touch`. The shell admits these observations without hit testing or gesture interpretation; `gui-adapter` performs §2.1-5's pure normalization and geometry ordering. Canonical `:dao.terminal/*` signals retain the governing terminal/GUI schemas; they are not raw GPU/input events.

### 3.4 Effect Round-Trip & Freezing-Publication Law

The renderer packs fresh owned storage and appends effects in FIFO order; dependent create/write/submit effects may be pipelined without per-resource round-trips, while presentation accounting awaits the matching outcome (§7.1, §3.5). Stateful effect/outcome gaps are epoch loss; all append outcomes obey §3.5, rather than assuming ring-buffer `:full` back-pressure. Under [host-boundary §2.4](./dao.stream.host-boundary.md#24-ownership-and-mutation-laws-for-the-profile), publication ends **everyone's** mutation right: appending a bytevector, nesting it in an appended map, or handing it to a seam/content handle freezes it transitively. The publisher, handler, readers, and retained caches may never mutate it afterward; streams need not copy values. Zero-copy passage is an in-process `dao.stream.ringbuffer` optimization; CBOR transports copy bytevectors by value with identical frozen-value semantics (§3.5). This applies to descriptor, upload, command, and inbound bytevectors alike. A party needing mutable storage takes a fresh `slice`/`aclone`/`from-vector` copy. `wgpu.jolt` copies frozen bytes into caller-owned `ffi/alloc` memory, frees that memory in `finally`, and publishes fresh copied-out event data (§7.3). No frozen arena or upload bytevector is reused as next frame's writable packing destination; cached recovery sources remain read-only.

### 3.5 Transport-Swap Contract (`ringbuffer`, `ws`, `udp`, `remote`)

Every stage (`terminal`, `wgpu-renderer`, `wgpu.jolt` / browser / mock handler, and `gui-adapter`) interacts with `dao.stream` exclusively through the standard handle protocols (`stream/cursor` with `:dao.stream/newest`, `stream/next`, `stream/append!`, and optional `stream/close!`). No stage calls transport-private APIs or assumes a single handle implements both `IDaoStreamReader` and `IDaoStreamWriter`; host composition wires separate reader and writer handles per directional channel.

To swap the underlying `dao.stream` implementation (in-memory `ringbuffer`, `dao.stream.ws`, `dao.stream.udp`, or `dao.stream.remote` reflections) without changing renderer, terminal, handler, or adapter code:

1. **Per-channel delivery & retention obligations** (choice: FIFO on both stateful lanes, plus handler request deduplication):

   | Channel / producer → consumer | Injected handle surfaces | Value domain / codec | Ordering, retention & loss contract |
   |---|---|---|---|
   | Frame-in: app → terminal | app writer; terminal reader | complete replacement frame vectors `[op*]`; cbor or transit-json | Latest-value / evict-oldest is permitted; `:dao.stream/gap` maps to `:dao.terminal/frame-skipped` plus adoption of the supplied recovery cursor (§2.1-3). |
   | Effects-out: renderer → handler | renderer writer; handler reader | effect maps + frozen bytevectors; **dao.stream.cbor if serialized** | FIFO, no unrecovered mid-stream loss within `:device-epoch`; deduplicate retried `:req/id` before applying effects. Gap is epoch loss, not permission to resume a delta suffix. |
   | GPU events-in: handler → renderer/terminal | handler writer; renderer/terminal readers | plain outcome maps; cbor or transit-json | FIFO, no unrecovered mid-stream loss within `:device-epoch`; autonomous deposit. Correlate/deduplicate acks; gap/end/non-retryable transport error triggers recovery. FIFO also orders same-surface-epoch reconfigures with `:req/id = 0`. |
   | Raw shell input/lifecycle: shell → renderer/gui-adapter | shell writer; separate renderer/adapter readers | plain `:surface/*` / `:input/*` maps; cbor or transit-json | FIFO per `:surface-epoch`; deposit admission and sufficient retention required. On gap adopt recovery cursor; do not synthesize lost observations. A destroyed/replaced surface still requires its lifecycle transition. |
   | Signals/geometry/GUI: terminal/gui-adapter → GUI/app | terminal/adapter writers; GUI/app readers | plain `:dao.terminal/*` / runtime envelopes; cbor or transit-json | FIFO, retain-and-retry on pressure. Generation/profile/coordinate-space/geometry prerequisites must precede dependent pointer envelopes; a gap requires downstream generation recovery before further dependent input. |

   - On an ordered effect stream, the renderer may pipeline `:wgpu/create-*`, `:wgpu/write-*`, and `:wgpu/submit-frame` within one tick without awaiting per-resource `:wgpu/ok` round-trips. The handler executes in stream order and deduplicates retried `:req/id`s within the active `:device-epoch`, replaying an already available terminal outcome rather than executing twice. For a duplicate `:wgpu/submit-frame` whose original outcome is still in flight, drop the duplicate and let the original fact arrive; never synthesize `:wgpu/ok` (duplicate presentation acks remain idempotent). A new request ID is a new operation (§3.1). If an earlier creation fails, its ID is not registered and dependent commands deterministically fail Phase 2 with `-2`; a failed resource-affecting write likewise makes that resource unavailable to dependent commands, so stale upload contents cannot render as success.
   - Stateful lanes must provide lossless delivery or explicit loss detection/recovery; silent delta loss is inadmissible. In-memory `ringbuffer` capacities must exceed the maximum per-tick effect/outcome burst (the bounded `outbound-pending` burst for effects), **and** cover the maximum backlog before every relevant reader steps. Ringbuffer append evicts oldest and returns ok, never full; any stateful reader's `:dao.stream/gap` is epoch loss. ws/remote may return full; datagram drops require a composed reliability/loss-detection layer. Sizing alone cannot guarantee remote retention.
   - Signals (`:dao.terminal/reset`, `:dao.terminal/input-profile`, `:dao.terminal/coordinate-space-change`, `:dao.terminal/presented-geometry`, `:dao.terminal/frame-skipped`, `:dao.terminal/rejection`) and GUI envelopes share the bounded `outbound-pending` retain-and-retry mechanism with effects. Queue exhaustion stops upstream production, never drops a required signal. Preserve FIFO per destination; pending frame N geometry blocks frame N pointer envelopes (§2.1-5). Handler GPU outcomes obey the same writer-outcome handling. Host composition installs readers before bootstrap/production and retains each cursor across ticks; `:dao.stream/newest` is an initial attachment choice, not a per-tick cursor reset that could skip deltas.

2. **Autonomous event deposit vs. `jolt_wgpu_poll`**:
   - Calling `jolt_wgpu_poll(ctx, 0, ...)` is the native handler's own internal driver step, which deposits ready `:wgpu/*` facts onto the handler's event-writer handle. The renderer observes outcomes via `stream/next` on its event-reader handle and never depends on round-tripping an outbound `:wgpu/poll` effect over `dao.stream` to receive events. (`:wgpu/poll` remains an optional explicit flush effect for local/headless test harnesses.)

3. **Exhaustive `append!` outcome handling, ack deadlines & transport loss**:
   - Inspect `:dao.stream/outcome` in the returned map. On `:dao.stream/ok`, remove the accepted pending value; acceptance does **not** imply peer delivery or GPU completion. On `:dao.stream/full` (or any non-ok outcome with `:dao.stream/retry? true`), retain the exact frozen effect/signal and its identity in `outbound-pending` and retry on subsequent ticks; never repack or mint another request ID for the same append retry. Retryable ambiguous transport errors are safe only with the handler's request deduplication. An append retry preserves `:req/id`, whereas an acquisition re-attempt (§4.4) mints a fresh `:req/id` for the same `:submission-id`; when that re-attempt's append is accepted, the terminal replaces its pending submission's expected `:req/id` and restarts the ack deadline from the latest tick timestamp before awaiting the new attempt's fact.
   - On `:dao.stream/closed` or non-retryable `:dao.stream/transport-error` on an effects/outcomes writer—or `:dao.stream/end`, `:dao.stream/gap`, or non-retryable `:dao.stream/transport-error` on either stateful reader—enter **transport-disconnected**. On non-retryable `:dao.stream/invalid-value` or `:dao.stream/refused`, enter transport-disconnected, stop that pipeline, report a rejection and require composition/payload/policy repair before reattachment; do not silently discard it and run dependents. For an unrecognized non-retryable outcome, treat the write effect as unknown, do not auto-retry, and quarantine the epoch in transport-disconnected state. For append outcomes, a non-ok result carrying `:dao.stream/retry? true` uses retain/retry instead; a reader gap or end always terminates that stateful epoch. On reader `:dao.stream/blocked`, nothing is ready: keep the cursor and continue other work; retryable read refusals/errors retain that cursor, while invalid/mismatched cursors and other non-retryable read refusals require composition repair and epoch recovery.
   - Configure positive finite `:ack-timeout-ms`. Enter `awaiting-ack` only after submit append returns ok, using the latest explicit `:surface/tick` `:timestamp-ms` as `ack-start-ms` (wait for an initial tick if none exists). The deadline is `ack-start-ms + ack-timeout-ms`; check it on each subsequent tick, never via an ambient clock. At the first tick reaching the deadline without a matching ack, treat the epoch as lost. If ticks pause, expiry is evaluated on the next observed tick; no hidden timer is introduced.
   - Transport loss or timeout aborts the in-flight submission **once**, emitting `:dao.terminal/frame-skipped` through the retained signal queue, without advancing `:presented-frame-id`; discard active `:res/id` state and obsolete unsent effects, and stop submitting. The composition retires the failed channel pair/handler context, reports loss to both endpoints through ordinary lifecycle/transport-outcome data on surviving or freshly composed streams even if one lane is unusable, and wires fresh handles/cursors; no transport-private callback is introduced. Require a fresh `:wgpu/ready` with `:device-epoch` greater than the lost epoch (including reconnection to a surviving peer); no old-epoch commands may execute against the replacement context. Then emit `:dao.terminal/reset` with a new generation and re-mint from retained frozen bytes (§7.1). Never publish pending obsolete geometry/pointer packets after that reset; retain required skip/reset notifications in order, and gate new-generation input on its new prerequisites. Delayed/duplicate old acks are no-ops. FIFO events preserve §3.1's attach-only surface-epoch increment rule; a reconfigure does not itself change that rule.

4. **Codec profile & frame-size bounds**:
   - Serialized transports carrying `:wgpu/*` effects must use the **`dao.stream.cbor` binary codec profile** so frozen bytevectors (`:desc-bytes`, `:cfg-bytes`, `:data-bytes`, `:cmd-bytes`) ride as CBOR major type 2 byte strings (`dao.stream.transit-json` does not admit host byte arrays). Pure-EDN frame, outcome, shell, signal, and GUI lanes can use cbor or transit-json. The transport's frame/message ceiling (`:ws/max-frame-bytes`, `:dao.stream.udp/max-message-bytes`, and any reassembly limits) must exceed the largest encoded single-mip `:wgpu/write-texture` and largest `:wgpu/submit-frame`, including envelopes/codec overhead. Chunk buffer uploads via `:offset` if needed; that does not chunk a texture mip or frame command value (§3.2).
   - Raw unfragmented datagram (about 1,200 B) cannot directly carry large texture/command effects. A fragmentation **and reliability/ordering/loss-detection layer**, or content-addressed `dao.jing` blob resolution before effect execution, must meet the same per-channel obligations. Increasing UDP reassembly capacity alone does not repair lost fragments.
   - Zero-copy bytevector transfer, 1-tick outcome turn-around, and the W2 `≤ 2 ms` steady-state encode-plus-append budget are **in-process `dao.stream.ringbuffer` optimizations**, not portable transport assumptions. Frozen-value semantics are identical over CBOR by-value transport (§3.4). With nonzero RTT and tick interval, acknowledgment lag is at least `max(1, ceil(RTT / tick_interval))` ticks plus scheduling/queue delay; `max-in-flight = 1` coalesces intermediate frames via `:dao.terminal/frame-skipped` instead of assuming a fixed one-frame lag.

---

## 4. Native Crate Specification (`native/jolt-wgpu`)

### 4.1 Crate layout & pins

```text
native/jolt-wgpu/
  Cargo.toml          # wgpu = "=29.0.0"; staticlib + cdylib; [features] test-readback
  src/lib.rs          # extern "C" surface, catch_unwind wrappers, process-scoped last_error
  src/context.rs      # Context: epochs, HashMap<u64, _> registries, surface state
  src/replay.rs       # two-phase cmd validator + submission replay (§5.6)
  src/caps.rs         # enabled-device capability serialization (§5.4)
  src/events.rs       # packed async-fact records drained by jolt_wgpu_poll (§5.5)
  exports.darwin      # exported-symbol allowlists (jolt-file / jolt-crypto precedent)
  exports.linux
  exports.ios
  exports.android
  probes/             # W0a/W0b native capability fixtures (cargo tests; no Scheme)
```

```toml
[package]
name = "jolt-wgpu"
version = "0.1.0"
edition = "2021"

[lib]
crate-type = ["staticlib", "cdylib"]

[dependencies]
wgpu = "=29.0.0"

[features]
default = []
test-readback = []    # exports the readback symbol; never enabled in production builds
```

Every `extern "C"` entry is a `catch_unwind` wrapper: a Rust panic is caught, its text written to the process-scoped last-error buffer, and `-99` returned — a panic never unwinds into Scheme.

### 4.2 The 18-symbol ABI

All handles are `i64` context IDs or Jolt-minted `u64` logical `:res/id`s (§3.1); the Rust `Context` indexes `HashMap<u64, …>` directly by that ID with zero handle translation. Every blob travels as a `(:pointer, :size_t)` pair — no `:string` argument appears anywhere, which is what lets the four `:blocking` entries below satisfy `jolt.ffi`'s collect-safe constraint (`:string` cannot combine with `:blocking`, `ffi.clj:1569–1570`). The layout version stays `= 1` and is **frozen only after W0a/W0b/W1** (§9).

| # | symbol | C signature | jolt.ffi vector | notes |
|---|---|---|---|---|
| 1 | `jolt_wgpu_layout_version` | `() -> u32` | `[] :uint32` | must return `1`; anything else refuses registration (§7.3) |
| 2 | `jolt_wgpu_last_error` | `(buf: *mut u8, cap: usize) -> i64` | `[:pointer :size_t] :int64` | process-scoped diagnostics (§4.4); returns untruncated message length |
| 3 | `jolt_wgpu_create_context` | `(cfg: *const u8, cfg_len: usize) -> i64` | `[:pointer :size_t] :int64`, `:blocking` | ctx id > 0, or `-3/-4/-5`; increments `:device-epoch`; cfg = §5.4 context record |
| 4 | `jolt_wgpu_destroy_context` | `(ctx: i64) -> i64` | `[:int64] :int64` | drops the registry; pending GPU work stays refcount-safe |
| 5 | `jolt_wgpu_attach_surface` | `(ctx: i64, kind: u32, width: u32, height: u32, handle: *const u8, handle_len: usize) -> i64` | `[:int64 :uint32 :uint32 :uint32 :pointer :size_t] :int64` | initial physical extent; increments `:surface-epoch`; kind/handle per §4.3/§5.4; recreates default depth |
| 6 | `jolt_wgpu_detach_surface` | `(ctx: i64) -> i64` | `[:int64] :int64` | releases the retained OS surface object; next attach re-epochs |
| 7 | `jolt_wgpu_query_capabilities` | `(ctx: i64, buf: *mut u8, cap: usize) -> i64` | `[:int64 :pointer :size_t] :int64` | writes the **enabled-device** caps blob (§5.4); bytes written, or size needed |
| 8 | `jolt_wgpu_create_buffer` | `(ctx: i64, res_id: u64, usage: u32, size: u64) -> i64` | `[:int64 :uint64 :uint32 :uint64] :int64` | usage bits §4.3 |
| 9 | `jolt_wgpu_create_texture` | `(ctx: i64, res_id: u64, desc: *const u8, desc_len: usize) -> i64` | `[:int64 :uint64 :pointer :size_t] :int64` | versioned §5.4 descriptor (mip count, format, usage) |
| 10 | `jolt_wgpu_create_texture_view` | `(ctx: i64, view_id: u64, texture_id: u64, desc: *const u8, desc_len: usize) -> i64` | `[:int64 :uint64 :uint64 :pointer :size_t] :int64` | mip range + aspect selection (§5.2 downsample passes, base-level vs mip-enabled sampling) |
| 11 | `jolt_wgpu_create_sampler` | `(ctx: i64, res_id: u64, desc: *const u8, desc_len: usize) -> i64` | `[:int64 :uint64 :pointer :size_t] :int64` | clamp-default (v4) |
| 12 | `jolt_wgpu_create_pipeline` | `(ctx: i64, res_id: u64, cfg: *const u8, cfg_len: usize) -> i64` | `[:int64 :uint64 :pointer :size_t] :int64`, `:blocking` | §5.1 cfg; `-6` on compile/fixed-state failure |
| 13 | `jolt_wgpu_write_buffer` | `(ctx: i64, res_id: u64, offset: u64, data: *const u8, len: usize) -> i64` | `[:int64 :uint64 :uint64 :pointer :size_t] :int64` | uniform-arena upload path |
| 14 | `jolt_wgpu_write_texture` | `(ctx: i64, res_id: u64, mip: u32, data: *const u8, len: usize) -> i64` | `[:int64 :uint64 :uint32 :pointer :size_t] :int64` | mip-level-selectable upload |
| 15 | `jolt_wgpu_destroy_resource` | `(ctx: i64, res_id: u64) -> i64` | `[:int64 :uint64] :int64` | registry drop; §3.1 retirement semantics |
| 16 | `jolt_wgpu_resize` | `(ctx: i64, width: u32, height: u32) -> i64` | `[:int64 :uint32 :uint32] :int64` | reconfigure + recreate default depth (explicit path; `-10` is the implicit `Outdated` path) |
| 17 | `jolt_wgpu_submit_frame` | `(ctx: i64, cmd: *const u8, cmd_len: usize) -> i64` | `[:int64 :pointer :size_t] :int64`, `:blocking` | `cmd` header carries `req_id` (§5.2); accepted (`0`) only after two-phase validation (§5.6); presentation outcome arrives via poll |
| 18 | `jolt_wgpu_poll` | `(ctx: i64, wait: u32, buf: *mut u8, cap: usize) -> i64` | `[:int64 :uint32 :pointer :size_t] :int64`, `:blocking` | `wait=0` non-blocking; drains packed facts (§5.5); if needed > cap, consumes no records; device-loss slot is non-evictable |

On attach, resize, and every reconfigure (including `Outdated`/`Suboptimal`), `Context` automatically recreates its internal `DEPTH24_PLUS` texture/view (`depth_id = 0`) at the configured physical extent, retiring the old handle safely. Zero width or height suspends window acquisition and releases default depth until a nonzero configuration; headless attach requires a nonzero extent. Successful attach/configuration queues a `surface_reconfigured` record with the resolved format (§5.5), also supplying bootstrap readiness.

Feature-gated, outside the production eighteen: `jolt_wgpu_test_readback` `(ctx: i64, res_id: u64, mip: u32, x: u32, y: u32, w: u32, h: u32, buf: *mut u8, cap: usize) -> i64`, present only under the `test-readback` cargo feature (W0a ±1/255 comparisons; absent from production exports and allowlists).

Four rows are the round-2-driven additions over round 1's fourteen: `attach_surface`/`detach_surface` (surface lifecycle and `:surface-epoch` semantics), `query_capabilities` (enabled-device facts), and `create_texture_view` (mip/aspect view selection). `SURF_HEADLESS` is a `kind` value of `attach_surface`, not a symbol. Exactly the four `:blocking` entries of round 1 remain `:blocking` (context/pipeline creation, submit, poll), and all of them return.

### 4.3 Shared enums

- **Texture formats** (u16 in descriptors, u8 in cfg): `0` SWAPCHAIN (resolved from the surface; cfg only), `1` RGBA8_UNORM, `2` BGRA8_UNORM, `3` RGBA16_FLOAT, `4` RGBA32_FLOAT, `5` DEPTH24_PLUS, `255` DEPTH-ONLY sentinel (cfg `color_format` for the depth-only pipeline).
- **Texture usage bits**: `0x01` COPY_SRC, `0x02` RENDER_ATTACHMENT, `0x04` TEXTURE_BINDING, `0x08` STORAGE_BINDING.
- **Buffer usage bits**: `0x01` COPY_DST, `0x02` VERTEX, `0x04` INDEX, `0x08` UNIFORM, `0x10` STORAGE.
- **Surface kind** (`attach_surface`): `1` SURF_WINDOW (platform handle blob), `2` SURF_HEADLESS (offscreen-only context for fixtures; `handle_len = 0`; present is a no-op and acquisition always succeeds at the configured extent).
- **Load/store ops** (cmd stream): load `0` = LOAD, `1` = CLEAR; store `0` = STORE, `1` = DISCARD.

### 4.4 Diagnostics: one process-scoped last-error mechanism

**Decision: process-scoped buffer + `jolt_wgpu_last_error(buf, cap)` with no ctx parameter.** The single-step-owner contract of §2.2 guarantees exactly one thread ever calls the shim, so thread-local storage would only protect against a foreign-thread writer the design already forbids (SDL callbacks deposit events and never call the shim, `abi.md` §7). This is `strerror(errno)`-by-discipline (`file.jolt` precedent): read immediately after the negative return, on the same thread. It is readable with **no live context** — closing round-1-VM F1 (`create_context` failures `-3/-4/-5`, invalid `ctx` → `-1`, caught panics `-99`). Messages truncate to `cap - 1` bytes with a NUL terminator; the return value is the untruncated length, so the caller can retry with a larger buffer.

| code | meaning |
|---|---|
| `0` | ok |
| `-1` | invalid context handle or invalid scalar argument |
| `-2` | unknown, destroyed, poisoned by a failed upload, or prior-epoch `:res/id` — never crashes or aliases a live resource (§3.1) |
| `-3` | no suitable adapter |
| `-4` | requested features/limits unsupported by the device (`create_context` refuses; no silent downgrade) |
| `-5` | backend/device initialization failure |
| `-6` | pipeline creation failed (shader compile, unsupported fixed-state combination) |
| `-7` | malformed cfg/cmd stream — two-phase validation rejected it; nothing was submitted (§5.6) |
| `-8` | a request the **enabled device** cannot serve (format/usage/layout combination) — canonical refusal surfaced as `:wgpu/unsupported`, never a silent format substitution |
| `-9` | surface lost — detach/attach required (new `:surface-epoch` on re-attach) |
| `-10` | surface outdated — shim reconfigured; `:wgpu/surface-reconfigured` follows |
| `-11` | no surface attached / zero-sized surface in windowed mode |
| `-12` | acquisition `Timeout` — no submission/presentation; retry or skip (§2.1-3) |
| `-13` | acquisition `Occluded` — no submission/presentation; retry on a later visible tick or skip (§2.1-3) |
| `-99` | caught Rust panic (message in the last-error buffer) |

`Success` acquisition follows the normal submission/presentation path. `Suboptimal` is usable: present successfully, then reconfigure (including default depth) and queue `:wgpu/surface-reconfigured`; it does not fail or acknowledge the frame twice. `Lost` returns `-9`, `Outdated` reconfigures and returns `-10` without presenting that attempt, and `Timeout`/`Occluded` return `-12`/`-13` without a success fact. Retries preserve `:submission-id` but mint a fresh `:req/id` per attempt (§2.1-3); final skips use terminal accounting.

### 4.5 Async facts, error scopes, correlation

GPU-side validation errors are captured with `push_error_scope`/`pop_error_scope` plus an uncaptured-error handler and surface as `:wgpu/error` facts via `poll` — a caught-panic `-99` is never a substitute for `-7`. Operation-scoped validation resolves **before** the success fact for the same `:req/id` is emitted; genuinely unscoped errors are device-level diagnostics and never retroactively reject an already-acknowledged submission. For submit, Rust reads `req_id` from the command header and retains it with the operation scope until its terminal fact. For non-submit calls, operation-scoped validation resolves synchronously before the C return; `wgpu.jolt` already holds the originating effect and emits its correlated `:wgpu/ok`/error directly. Such errors are not later queued with a guessed request ID. Unsolicited configuration/device diagnostics use `req_id = 0`. Every polled fact record carries `:device-epoch`, `:req/id`, and a kind tag (§5.5); a fact whose `:device-epoch` is not current is marked stale and ignored by correlation (late errors cannot reset a replacement device's state).

---

## 5. Binary Formats (all little-endian)

The frozen byte layouts are authored in `dao.postgraphics.binary` (§7) and consumed by **three decoders** — Rust `replay.rs`, the CLJS browser handler, and the W1 mock validator — all bound to one shared golden-fixture set (round-1-VM F10). Every record is **1-byte aligned and tightly packed, with zero alignment-padding bytes** between fields or records; listed reserved bytes must be zero. Readers decode explicit LE byte offsets (never cast to an aligned native C/Rust struct). Per-record sizes below include opcode/header bytes. GPU arena-slot padding is separate from this wire-record convention and is zero-filled.

### 5.1 `cfg` — pipeline config (16 bytes)

| offset | type | field |
|---|---|---|
| 0 | u32 | version (`= 1`) |
| 4 | u32 | pipeline kind (0–6, §6.1) |
| 8 | u8 | color_format (§4.3; `255` for depth-only) |
| 9 | u8 | `depth_attachment`: `0` none (`depth_id = -1`), `1` DEPTH24_PLUS |
| 10 | u8 | `depth_state`: bit 0 test (`<=` when set, `Always` otherwise), bit 1 write; other bits zero |
| 11 | u8 | `texture_sample_kind`: `0` filterable color, `1` depth/unfilterable |
| 12–15 | — | reserved, must be `0` |

Non-zero reserved bytes, unknown discriminators, or nonzero `depth_state` with `depth_attachment = 0` are `-7`. All four independent test/write combinations are expressible when depth is present. `texture_sample_kind = 0` uses `texture_2d<f32>` with a filterable-float layout and filtering sampler; `1` uses a depth sample type, `texture_depth_2d`, and non-filtering sampler (nearest filters), returning `vec4<f32>(d, 0.0, 0.0, 1.0)` for aspect `1` views. These fields participate in pipeline cache keys.

### 5.2 `cmd` — frame command stream

A frame starts with a **12-byte header**: `u32 version (=1)`, `u64 req_id` (the effect's positive safe-integer `:req/id`), followed by records, each a `u16` opcode plus opcode-specific fields (choice: request correlation lives in the frame header). Rust echoes this `req_id` in scoped submit outcomes; portable string/UUID `:generation-id` never enters this binary header. The grammar realizes the ordered-pass-segment model of §2.1-2: every segment opens with `BEGIN_PASS` and closes with `END_PASS`, and every segment start rebinds pipeline, viewport, scissor, vertex/index buffers, and bind groups.

| opcode | record | bytes | fields |
|---|---|---|---|
| `0x0001` | `BEGIN_PASS` | 42 | `color_id: i64` (`0` = swapchain, `-1` = none/depth-only), `depth_id: i64` (`0` = default depth, `-1` = none), `color_load/color_store/depth_load/depth_store: 4×u8`, `clear_rgba: 4×f32`, `clear_depth: f32` |
| `0x0002` | `END_PASS` | 2 | — |
| `0x0003` | `SET_VIEWPORT` | 26 | `x, y, w, h, min_depth, max_depth: 6×f32` — resolved against the **active target's** dimensions, never the outer viewport (§2.1-1) |
| `0x0004` | `SET_SCISSOR` | 18 | `x, y, w, h: 4×i32` — target-local physical pixels |
| `0x0005` | `BIND_PIPELINE` | 10 | `pipeline_id: i64` |
| `0x0006` | `BIND_VERTEX` | 18 | `buffer_id: i64`, `offset: u64` |
| `0x0007` | `BIND_INDEX` | 19 | `buffer_id: i64`, `fmt: u8` (`0` = u16, `1` = u32), `offset: u64` |
| `0x0008` | `BIND_UNIFORMS` | 14 | `buffer_id: i64`, `arena_offset: u32` — the dynamic offset into the per-frame uniform arena (§5.3) |
| `0x0009` | `BIND_TEXTURE` | 19 | `slot: u8`, `view_id: i64`, `sampler_id: i64` |
| `0x000A` | `BIND_LIGHTS` | 18 | `buffer_id: i64`, `offset: u32` (aligned byte offset), `count: u32` (§5.3) |
| `0x000B` | `DRAW` | 14 | `vertex_count: u32`, `first_vertex: u32`, `instance_count: u32` |
| `0x000C` | `DRAW_INDEXED` | 18 | `index_count: u32`, `first_index: u32`, `vertex_offset: i32`, `instance_count: u32` |

**Attachment ID typing.** Positive `BEGIN_PASS.color_id`/`depth_id` are **view** `:res/id`s, never texture IDs (choice: explicit views only). Color views select one color mip; depth views select one depth mip with aspect `1`; extents and sample counts must agree. The signed `-1` is wire bits `u64::MAX`. Both IDs `-1` is structurally invalid (`-7`); other non-domain IDs fail Phase 1 (§5.6). `BIND_TEXTURE.view_id` likewise requires a view; `write_texture.res_id` requires its parent texture.

**Scissor clamp contract.** `SET_SCISSOR` is clamped by the replay to the intersection with the active target's bounds (empty intersection = no pixels); the W1 mock and the CLJS handler implement the identical clamp (round-1-VM F16c), and lowering additionally intersects with the active clip stack (§2.1-1), publishing empty geometry when clipped away.

**Mip downsample passes.** Mip generation for a target with `:target/mipmap true` (v4) is encoded by Jolt as ordinary passes — for each `k` in `1 .. (mip_count - 1)` (inclusive; no passes when `mip_count = 1`): `BEGIN_PASS` with `color_id` = a view of mip `k` (base `k`, count `1`), `depth_id = -1`, then `BIND_PIPELINE` (kind 6) + `BIND_TEXTURE` (view of base `k-1`, linear clamp sampler) + `DRAW` (fullscreen quad) + `END_PASS`. Policy stays in Jolt (§1.1). **Overlapping-subresource rule** (fixing the round-2-architect r3 contradiction): validation compares sampled and writable **subresources** — mip range × aspect — not texture identity. Disjoint mip levels of one texture may be sampled and written in the same pass (every downsample pass above is therefore legal); an overlapping sampled/writable pair is `-7`. The producer-level prohibition on sampling a pass's active attachment applies at the attachment's subresource, per WebGPU usage rules.

**Static texture mipmaps.** Static sources with `:texture/mipmap true` use these same Jolt-encoded `DOWNSAMPLE` passes after the base-level upload and before the first consuming draw (choice: GPU downsample passes). Allocate the full mip chain with `RENDER_ATTACHMENT | TEXTURE_BINDING` usage and create one-mip views for generation plus a full-chain sampled view. Generation runs only on upload/change or device recovery; unsupported render/filter format combinations refuse with `-8`. `:texture/mipmap false` allocates a single mip. Texture uploads imply native COPY_DST usage in addition to the descriptor's §4.3 bits.

### 5.3 Per-frame buffers: uniform arena & light storage

- **Uniform arena.** The former “one buffer, held across frames” strategy is superseded by [v10 transient upload buffers](./dao.postgraphics.v10.md#32-logical-identity-buffer-keying-disjoint-accounting-buckets--admission-state-machine). The slot stride = `align-up(192, caps.min_uniform_buffer_offset_alignment)` (commonly 256 bytes). The binding at `@group(0) @binding(0)` keeps `has_dynamic_offset: true` with binding size exactly `192` (48 f32: MVP, model, inverse-model — the reusable matrix block, §6). For each new digest, one write uploads `draws × stride` bytes before the first submit that binds the buffer; each draw's `BIND_UNIFORMS.arena_offset = draw_index × stride`, so every draw reads its own immutable snapshot (the `queue.write_buffer` overwrite hazard of round-2-architect cannot form).
- **Light storage.** One read-only storage buffer (usage `STORAGE | COPY_DST`); each draw has a 48-byte, 12-float header (`[cx cy cz lightCount   KsR KsG KsB shininess   KeR KeG KeB lightingEnabled]`) followed by `count` × 48-byte light records (`[cR cG cB intensity  vX vY vZ range  kind 0 0 0]`), matching `packing.cljc:52–54` verbatim (v = direction for directional, position for point). Segment payload size is `48 + count * 48`; segment stride is `align-up(48 + count * 48, caps.min_storage_buffer_offset_alignment)` with zero-filled trailing padding (choice: aligned per-draw storage segments). Each segment begins at the sum of preceding strides, so `BIND_LIGHTS.offset` is an aligned **byte** offset. Bind exactly the payload range, excluding padding; `count` must equal the header's `lightCount`, and WGSL indexes lights from that header count. There is **no eight-light ceiling**: all admitted v4 lights contribute, bounded only by the caps-reported storage limit; exceeding that bound is a canonical lowering-time refusal, never a silent drop (§6.3).

### 5.4 Resource descriptors & capabilities blob

All versioned, little-endian, validated by the same two-phase decoder as `cfg`/`cmd`:

- **context cfg** (24 bytes): `u32 version (=1)`, `u32 flags (=0)`, `u64 requested_features` bitmask, `u64 reserved (=0)`. Requested-but-ungranted features fail `create_context` with `-4` (no silent downgrade).
- **texture desc** (24 bytes): `u32 version (=1)`, `u32 width`, `u32 height`, `u16 format`, `u16 usage`, `u32 mip_count`, `u32 sample_count (=1)`.
- **view desc** (16 bytes): `u32 version (=1)`, `u32 base_mip`, `u32 mip_count`, `u16 aspect` (`0` color, `1` depth-only), `u16 dimension (=0)` (2D).
- **sampler desc** (14 bytes): `u32 version (=1)`, `u16 mag_filter`, `u16 min_filter` (`0` nearest, `1` linear), `u16 mip_filter`, `u16 address` (`0` clamp — v4 default, `1` repeat, `2` mirror = `wgpu::AddressMode::MirrorRepeat`), `u16 reserved (=0)`.
- **capabilities blob** (`query_capabilities`, 37 bytes): `u32 version (=1)`, `u64 enabled_features`, then per format `1..5` one `u8` capability row with distinct bits `0x01` renderable, `0x02` blendable, `0x04` filterable, then `u32 min_uniform_buffer_offset_alignment`, `u32 min_storage_buffer_offset_alignment`, `u32 max_texture_dimension_2d`, `u32 max_storage_buffer_binding_size`, `u32 max_bind_groups`. This reports the **enabled device**, not the adapter (round-1-architect H8): allocation, rendering, blending, and filtering are separately visible, which is what gates `:rgba32f` source-over targets (`FLOAT32_BLENDABLE`) and float filtering without unconditional promises.

**SURF_WINDOW handle blob** (40 bytes, handler-local only): `u32 version (=2)`, `u32 platform`, `u64 object`, `u64 display`, `u32 alpha_mode` (0 Opaque, 1 PreMultiplied, 2 PostMultiplied), `u32 surface_slot` (1 through 255, matching the batch header), `u64 reserved (=0)`. On the 64-bit active platform matrix, pointer slots contain native pointer bits: platform `1` AppKit = `NSView*` object, display `0`; `2` UIKit = `UIView*` object, display `0`; `3` Android = retained `ANativeWindow*` object, display `0`; `4` Xlib = X11 Window ID object, `Display*` display; `5` Wayland = `wl_surface*` object, `wl_display*` display; `6` Win32 = `HWND` object, optional `HINSTANCE` display. Required slots are nonzero; unknown tags or nonzero reserved/unused slots reject. The shell constructs this blob from retained OS objects, and the handler/shim keeps them alive until detach (and outstanding surface work retires). `SURF_HEADLESS` has no blob (`handle_len = 0`). Initial width/height are explicit §4.2 attach arguments for both kinds, not fields in this blob.

### 5.5 `poll` event records

`poll` writes tightly packed records with the common **14-byte** header `u16 kind`, `u64 req_id` (`0` = unsolicited), `u32 device_epoch`, followed by the fields below. Kind tags and total byte sizes are fixed:

| kind | record | payload | total bytes |
|---|---|---|---|
| 1 | `frame_presented` | none | 14 |
| 2 | `surface_reconfigured` | `u32 surface_epoch`, `u32 w`, `u32 h`, `u8 surface_format` (resolved §4.3 code) | 27 |
| 3 | `device_lost` | `u32 reason` | 18 |
| 4 | `error` | `i32 code`, `u16 msg_len`, `msg_len` UTF-8 message bytes (no NUL) | `20 + msg_len` |

There is **no raw `generation_id` field**. `wgpu.jolt` indexes its pending submission by `req_id` and attaches the portable string/UUID `:generation-id`, `:submission-id`, and originating `:surface-epoch` when emitting `:wgpu/frame-presented`. The native configuration record supplies the format/extent/epoch for `:wgpu/ready` and `:wgpu/surface-reconfigured`; the handler supplies an empty device-loss message when none is available. Unmatched or obsolete requests cannot acknowledge a replacement submission (§2.1-3, §4.5).

The return is total bytes written when all pending records fit, or `needed` when `needed > cap`. **Insufficient capacity is non-destructive: no records are copied or consumed**, including records that would individually fit; the caller reallocates at least `needed` bytes and retries immediately. A size-only call (`cap = 0`) is likewise non-destructive. Snapshots are whole-record batches; records arriving later remain queued for the next poll. `device_lost` has a dedicated **non-evictable slot per live device epoch**, included in `needed`, which ordinary queue saturation cannot overwrite or discard. The ordinary queue is bounded with submit admission/back-pressure before accepting work, so every accepted request retains room for its terminal fact. Stream back-pressure retains copied-out facts until append succeeds. `wgpu.jolt` converts raw facts to §3.3 maps; no native blob crosses the stream.

### 5.6 Two-phase validation & `-7` semantics

`replay.rs` validates in two phases, **both completing before any GPU submission**:

1. **Structural** — walk the entire buffer: every record fully decodable with checked lengths at every boundary, known opcodes, valid enums, zero reserved fields, balanced `BEGIN_PASS`/`END_PASS`, draws only inside passes; request header/domain checks; resource IDs in `1 .. (2^53 - 1)` except explicitly permitted `BEGIN_PASS` sentinels `0`/`-1`. Any ID `<= 0` in a non-sentinel position, any positive ID `> 2^53 - 1`, any other negative ID, or both attachment IDs `-1` is an **out-of-domain Phase 1 `-7`**, without registry lookup. Any structural failure returns `-7` immediately.
2. **Semantic** — referenced `:res/id` existence, non-poisoned state, kind, and current epoch (stale/unknown/poisoned, including a view whose parent texture is poisoned, → `-2` per §3.1, not `-7`); attachment compatibility with the pipeline's format and depth presence; bind-group completeness for the pipeline kind; buffer range bounds and alignment (in particular `BIND_UNIFORMS.buffer_id` must exist in the current epoch, have kind buffer and UNIFORM usage, `arena_offset % min_uniform_buffer_offset_alignment = 0`, and `arena_offset + 192 <= buffer.size`; `BIND_LIGHTS` requires STORAGE usage, `offset % min_storage_buffer_offset_alignment = 0`, and an in-bounds `48 + count * 48` payload no larger than `max_storage_buffer_binding_size`); viewport/scissor validity; and the overlapping-subresource rule of §5.2. Positive attachment IDs must resolve to views of the specified aspect, not parent textures; pipeline `depth_attachment` must match the pass, `depth_state` must satisfy §5.1, and texture sample kind/sampler must match the view. An **in-domain** unknown/destroyed/poisoned/prior-epoch ID is Phase 2 `-2`; the handler applies §3.1's permanent failed-write poisoning transition before validating any dependent submit, so stale or partially uploaded contents never pass validation; an existing ID of the wrong kind/usage or another compatibility defect is `-7`.

Malformed input never reaches `queue.submit`: W1 fixtures truncate the stream at **every** record boundary and exercise every defect class above, asserting `-7` (or `-2` where an ID is merely stale) with no submission and no presentation. GPU-side validation is separate (§4.5).

---

## 6. Reuse of Existing Contracts & WGSL

The round-2 adversarial recheck narrowed the reuse claim; this is the binding statement:

| component | reuse | qualification |
|---|---|---|
| 48-byte packed vertex layout | **verbatim** | attribute offsets 0/12/20/32 at locations 0–3 (`packing.cljc:112`, `gpu.cljs:287`) |
| vertex/index packing algorithms | **verbatim** | destination-writer shape already host-injecting (`packing.cljc:104–110`) |
| matrix uniform block (48 f32 / 192 B) | **verbatim** | becomes §5.3's dynamic-offset binding |
| light record/header field ordering | **as layout material** | count and buffer organization change (§6.3); the 12-float encodings stand |
| sRGB transfer helpers | **verbatim, standalone** | whether/where they are called depends on target and input color space (`gpu.cljs:64,70`) |
| vertex-stage transform core | **reuse** | MVP, world-position, inverse-transpose; fragment-normal renormalization still owed |
| blend state | **not reusable** | no conforming state exists — browser pipeline targets carry only `:format` |
| fragment shader & sampler defaults | **not reusable unchanged** | sRGB output clamp and repeat-vs-clamp defaults deviate from v4; the directional-light sign and the specular color space no longer do (v10 §6 superseded v4's negated direction and sRGB specular on 2026-12-11) |

### 6.1 Pipelines: six v4-visible + one internal

| kind | pipeline | topology | depth | color blending |
|---|---|---|---|---|
| 0 | `FILL_2D` | triangle-list | off | sRGB-space source-over (§6.2) |
| 1 | `IMAGE_2D` | triangle-list | off | sRGB-space source-over |
| 2 | `MESH_LIT` | triangle-list | cfg `depth_state` | target-dependent (linear HDR or sRGB) |
| 3 | `MESH_UNLIT` | triangle-list | cfg `depth_state` | target-dependent |
| 4 | `WIDE_LINE_3D` | triangle-list (expanded quads) | cfg `depth_state`, per-fragment | target-dependent |
| 5 | `DEPTH_ONLY` | triangle-list | cfg `depth_state` (shadow maps: test `<=` + write) | none (cfg `color_format 255`) |
| 6 | `DOWNSAMPLE` (internal) | triangle-list | off | none — linear sample of mip `k-1` into mip `k` |

Every pipeline used inside a pass with a depth attachment declares a `DepthStencilState` for DEPTH24_PLUS, **including** 2D pipelines with depth disabled (`Always`, no-write). With no depth attachment the state is absent. Mesh/wide-line/depth-only pipelines take the independently lowered `:state/depth-test`/`:state/depth-write` booleans from cfg (§5.1); all four combinations are supported. `DEPTH_ONLY` honors both flags, so a shadow-map draw with test + write uses `LessEqual` and writes the nearest surviving depth. The table's "off" rows use disabled depth state if the enclosing pass has depth.

Kinds 0–5 are the six v4-visible pipelines; kind 6 is minted by the renderer for §5.2 mip passes and never appears in v4 lowering output. The hardware `LineList` topology is deliberately absent from the ABI: it cannot express v2's screen-pixel `:stroke-width` with per-fragment depth, so wide lines are always expanded triangles (round-1-architect correction).

### 6.2 New authoring in `dao.postgraphics.wgsl`

Authored fresh in the new portable namespace (§2 diagram), corrected against independent fixtures before any implementation comparison (round-1-architect H7):

- v4 Blinn-Phong: negated `-normalize(direction)` diffuse (SUPERSEDED 2026-12-11 by `dao.postgraphics.v10.md` §6: the direction is the surface-to-light vector, used as authored); `:material/specular` linearized from sRGB (SUPERSEDED by the same decision: used as authored); renormalization of interpolated fragment normals (unaffected).
- Target-dependent output encoding: linear values to float targets (HDR preserved end to end); sRGB encoding only where the target is an sRGB surface.
- A depth-texture sampling stage for v4 depth sources (aspect `1` views), selected by cfg `texture_sample_kind = 1` with a depth/unfilterable layout and non-filtering sampler (§5.1), mapping sampled `d` to `(d, 0, 0, 1)`.
- v1 source-over blend **on a non-sRGB UNORM view**, so blending arithmetic runs on stored sRGB values: color `{SrcAlpha, OneMinusSrcAlpha}`, alpha `{One, OneMinusSrcAlpha}` — half-white over opaque black must read `0.5`, not the ≈`0.735` linear-space artifact; the alpha source factor is `One`, never `SrcAlpha`.
- Clamp-default samplers (v4), not the browser's repeat defaults.

### 6.3 Variable-length lights

The fixed `8 × 12` truncation (`packing.cljc:22`, `max-packed-lights`) is replaced by §5.3's storage-buffer segments; the per-record encodings are reused verbatim as layout material. All admitted v4 lights (ambient, directional, point) contribute; the ceiling is the caps-reported storage limit, and exceeding it is a canonical refusal at lowering time.

### 6.4 Widened 3D lines

Each segment is expanded **after projection** in Jolt (`dao.postgraphics.packing`) into a swept rectangle (two triangles) carrying v2's per-fragment depth behavior for the swept rectangle; widths below 1 rasterize a one-pixel-wide rectangle with alpha modulated by the width (v2 §500–502). The expansion is pure CPU work feeding `WIDE_LINE_3D`; no GPU line topology is involved.

---

## 7. Namespaces & `jolt.ffi` Integration

### 7.1 Namespaces & renderer state rules

The six portable namespaces of §2's diagram, plus the two stages below them:

| namespace | host | role |
|---|---|---|
| `dao.postgraphics.terminal` | `.cljc` (amended, P0-3) | four-state submission lifecycle, pacing, canonical terminal signals |
| `dao.postgraphics.lowering` | `.cljc` (amended, P0-1/2) | normative v4 validation + ordered pass segments |
| `dao.postgraphics.packing` | `.cljc` (amended) | 48 B vertices, variable light segments, wide-line expansion |
| `dao.postgraphics.wgsl` | `.cljc` (new) | §6.2 shader sources |
| `dao.postgraphics.binary` | `.cljc` (new) | pure-CLJC LE encoders/decoders over the injected `:f32-bits` |
| `dao.postgraphics.wgpu-renderer` (`wgpu_renderer.cljc`) | `.cljc` (new) | effect emission; identical bytes across the three handlers |
| `dao.postgraphics.wgpu` | `.jolt` (new) | native handler: `defcfn` bindings, `with-native` copies, event mapping |
| `dao.postgraphics.gui-adapter` | `.cljc` (new, P0-5) | pure input/geometry normalization (§2.1-5) |

Renderer-state rules (closing round-1-VM F5/F9, round-2-VM F11/F13/F16):

- Initial state **awaits `:wgpu/ready`** and emits nothing before it; the W1 mock fabricates the event (with a chosen surface format; cfg format `0` keeps bytes format-independent).
- `:wgpu/ready` is **repeatable**: emitted after every successful context creation, initial or device-lost recovery — the `wgpu.jolt` handler itself re-calls `jolt_wgpu_create_context` (context creation is host-shell bootstrap, not an effect). On `:wgpu/device-lost`, discard all `:res/id` state and re-mint on the next `:wgpu/ready`.
- Resource readiness follows the FIFO effects lane (§3.5): create → write → submit may be pipelined within one tick without waiting for per-resource `:wgpu/ok`; the handler executes in order and deduplicates request retries. Failed resource prerequisites make dependents fail Phase 2 with `-2`, never render with stale uploads.
- Pipeline cache keys include the handler-resolved surface format (cfg `0` = swapchain), depth attachment/state, and texture sample kind; re-mint on `:wgpu/surface-reconfigured`. The shim recreates default `depth_id = 0` on attach/resize/reconfigure (§4.2); the renderer invalidates extent-dependent target-pool entries before encoding the next frame.
- Cached static uploads **retain their frozen bytevectors** (or the ability to re-derive them) as the device-lost re-mint source — lawful: a frozen value is held read-only forever (host-boundary §2.4).
- Each stage uses separate directional reader/writer handles and retained cursors (§2, §3.5). The renderer reads available facts, steps, and flushes pending writes (§2.2); the handler independently polls/deposits facts through its own driver. One-tick outcome turn-around is the in-process ringbuffer minimum, not a delivery guarantee. Remote ack lag is at least `max(1, ceil(RTT / tick_interval))` ticks plus scheduling, with frame coalescing and `:ack-timeout-ms` measured only from tick timestamps. Effects/events disconnection enters §3.5 recovery: abort in-flight once, discard resource state, await bumped-epoch ready, emit reset, and re-mint retained bytes.
- `:surface/vsync` timestamps are minted **split** — `:timestamp-ms` (i64) + `:timestamp-ns-fraction` (u32) — never a >2^53 nanosecond count (round-1-VM F6).
- `:wgpu/poll {:wait? true}` degrades to `:wgpu/unsupported` on handlers that cannot block (browser main thread; a correct outcome per `abi.md` §6), and remains an optional explicit flush/test effect (F4). Normal event delivery uses the handler's autonomous `jolt_wgpu_poll(ctx, 0, ...)` driver step; the renderer only reads its event stream (§2.2, §3.5).

### 7.2 The injected `:f32-bits` seam

Integer LE writers (`u8/u16/u32/i64`) are pure CLJC — `bytes/set!` plus shifts over the existing byte-granular profile; no profile amendment. Exactly **one** injected adapter per host converts double → u32 IEEE bits with round-to-nearest-even and NaN canonicalized to `0x7fc00000` (house rule, `float.jolt:12-13`):

| host | variant |
|---|---|
| JVM | explicit `(Double/isNaN (double x))` → `0x7fc00000`; otherwise `(Float/floatToIntBits (float x))`, interpreted as unsigned u32 |
| JS | `Number.isNaN(x)` → `0x7fc00000`; otherwise write `x` to `Float32Array` and read the `Uint32Array` union view over one buffer |
| Jolt | coerce `(inexact x)` first; `flnan?` → `#x7fc00000`; otherwise Chez single-width bytevector write/read (snippet below, via `eval-string`) |
| Dart | `x.isNaN` → `0x7fc00000`; otherwise write `x` to `Float32List` and read the `Uint32List` union view |

The Jolt adapter body is explicit about exact integers/ratios and NaN payloads:

```scheme
(lambda (x)
  (let ([v (inexact x)])
    (if (flnan? v)
        #x7fc00000
        (let ([bv (make-bytevector 4)])
          (bytevector-ieee-single-set! bv 0 v (endianness little))
          (bytevector-u32-ref bv 0 (endianness little))))))
```

Injection follows the established seam shape (`packing.cljc:104–110`): `wgpu_renderer.cljc` takes `:f32-bits` in its config map — the same option-injection surface `terminal/bind` already uses. `put-f32-le!` is then pure CLJC (four checked byte writes; no string allocation — the hex-mediated `float64->bits` is barred from the hot path). The `dao.host` profile manifest stays untouched (round-1-VM F2, round-2-VM §1).

### 7.3 `with-native` discipline, layout gate, exports allowlist

- **Memory**: copy-in/copy-out per the `file.jolt:121–133` / `hash.jolt:100–111` precedent — allocate via `ffi/alloc`, one `ffi/write-array` block copy in, read results out, free in `finally`. Chez bytevectors are GC-movable and are never handed to Rust; C only ever sees caller-owned `ffi/alloc` memory, including across `:blocking` waits.
- **Layout gate**: at handler load, `jolt_wgpu_layout_version` must return exactly `1`; any other value refuses registration (wrong-layout refusal, `jolt-file:67–78` precedent).
- **Exports allowlist**: `native/jolt-wgpu/exports.{darwin,linux,ios,android}` enumerate exactly the 18 production symbols (19 with the `test-readback` feature); a stray export fails the `bb wgpu:probe` gate.
- **defcfn vectors** are exactly §4.2's; the four `:blocking` entries carry no `:string` arguments.

### 7.4 iOS static `Sforeign_symbol` path

iOS links `jolt-wgpu` as a staticlib inside the SDL3 app shell. The shell registers every symbol via `Sforeign_symbol` inside `SDL_AppInit` — before any Scheme entry — and `wgpu.jolt` skips `ffi/load-library`: `(load-library nil)` addresses the process's own symbols (`ffi.clj:199–204`). That a `defcfn` resolves a statically registered symbol, and the exact Chez machine-type names (`tpb64l`/`pb64l` class), are **pre-freeze W0b proofs, not assumptions** (round-1-VM F7; §10).

---

## 8. Build Matrix

### 8.1 Platforms

| platform | Rust target | crate | wgpu backend | Chez / lane | slice |
|---|---|---|---|---|---|
| macOS | `aarch64-apple-darwin` (+ `x86_64-apple-darwin`) | cdylib | Metal | jolt lane | W0a host |
| Linux | `x86_64-unknown-linux-gnu` | cdylib | Vulkan | jolt lane | W0a host |
| iOS | `aarch64-apple-ios` | staticlib | Metal | interpreter-mode machine type (confirm in W0b, §10) | W0b, W5 |
| Android | `aarch64-linux-android` | cdylib | Vulkan / GLES | jolt (CI Android shards exist) | W0b, W5 |
| Windows | `x86_64-pc-windows-msvc` (+ `aarch64`) | cdylib | D3D12 | — | **deferred, post-W5** (architectures paired when commissioned) |

SDL3 `3.4.x` is the window/event shell on all four active platforms.

### 8.2 Threading & the blocking-FFI GC constraint

One terminal step owner runs inside `SDL_AppIterate` and is the **only** Scheme thread that calls the shim — a single drain thread per process, which is also what makes §4.4's process-scoped diagnostics sound. `SDL_AppEvent` deposits raw events into a mutex-protected (or lock-free MPSC) staging queue and never calls Scheme (`abi.md` §7). The four `:blocking` defcfns are collect-safe (`ffi.clj:1550–1568`) and all return; the run loop's direction — C calls **into** Scheme per iteration — is what keeps the unrelated-thread GC-progress obligation satisfiable during blocking FFI (`yin.repl-jolt-implementation.md` §935): wgpu's poll model means no native callback ever re-enters Scheme, so the collect-safe-callback deadlock cannot form. W0b asserts a full collection started on another thread completes while a long blocking FFI call is active.

### 8.3 Toolchain pins & tasks

- **jolt / Chez**: the owner-pinned fork and Chez 10.4.1 in `jolt-toolchain.edn` (`bb bootstrap:jolt` materializes `build/tools/jolt`); machine types confirmed in pre-freeze W0b (§10).
- **Rust**: `rust-toolchain.toml` pinned stable; `wgpu = "=29.0.0"` (§4.1).
- **`bb.edn` tasks** (jolt-file precedent): `wgpu:build` (cargo build across the target matrix), `wgpu:probe` (layout gate + exports allowlist + symbol presence), `wgpu:test` (cargo test — the W0a/W0b probes); W1 golden fixtures run under the existing `-M:jolt:jolt-test` lane on both JVM and jolt.

---

## 9. Slice Plan

Every slice carries falsifiable acceptance gates. The ABI layout version stays `= 1` throughout and is **frozen only when W1 closes with W0a and W0b green** — every ABI-sensitive feature is proven natively before freeze (round-2-architect).

**P0 — shared prerequisites (§2.1), before W1/W2/W4.**
- *P0-1*: `lowering.cljc` accepts normative v4 `:target/width`/`:target/height` and keyword ids, preserves `:target/clear`/`:target/mipmap`/formats, resolves camera/clip/text against the active target; `:meta/region` ∩ clip-stack fixtures (clipped-away → empty published geometry).
- *P0-2*: ordered pass segments — the A↔B ancestor-sampling frame lowers to three segments in bytecode order (the round-1-architect probe case); mid-pass `:frame/clear` and `:camera3d/set` splits present.
- *P0-3*: terminal four-state lifecycle — `:presented-frame-id` advances exactly once per matching ack; duplicate/obsolete acks are no-ops; retries keep the submission id; final drops emit exactly one `:dao.terminal/frame-skipped`; synchronous terminals pass unchanged via the immediate-ack path.
- *P0-4*: `raster.cljc` oracle fixes plus independent equation fixtures (directional sign → black on the aligned probe, non-white specular, equal-depth `<=` pass). SUPERSEDED in part (2026-12-11, `dao.postgraphics.v10.md` §6): the directional-sign and non-white-specular fixes are void; only the equal-depth `<=` fixture remains.
- *P0-5*: `gui-adapter` pure tests — physical y-down → logical y-up at DPI scale, profile/coordinate-space publication per generation, presented geometry published before any pointer packet referencing the frame.

**W0a — pre-freeze native capability spikes (macOS + Linux, real GPU, no Scheme renderer yet).** Cargo-test probes under `native/jolt-wgpu/probes/`, each falsifiable:
- disjoint-mip same-texture passes render and validate (and overlapping sampled/writable ranges reject with `-7`);
- depth-texture sampling round-trips a written depth pattern;
- dynamic uniform offsets: two differently-transformed draws in one submission each observe their own 192-byte snapshot (the `queue.write_buffer` hazard fixture);
- storage-buffer light lists beyond eight lights match CPU-computed shading;
- non-sRGB UNORM blending: half-white over opaque black reads `0.5 ± 1/255`, not ≈`0.735`;
- enabled-device HDR: the rgba16f/rgba32f render/blend/filter matrix matches the caps blob's per-format bits; missing `FLOAT32_BLENDABLE` yields `-8`, never a substitution;
- headless mode: `SURF_HEADLESS` attach + feature-gated readback compares cleared/quad frames within ±1/255;
- desktop surface lifecycle: attach/detach/resize/lost-surface transitions with epoch increments and observed `-2/-9/-10`.

**W0b — pre-freeze mobile legs.**
- *iOS*: staticlib links into the SDL3 shell; `Sforeign_symbol` registration resolves every `defcfn`; exact interpreter-mode Chez machine-type names are confirmed against the pin; a full GC completes during a long blocking FFI call (§8.2); a clear/draw/readback probe runs on-device.
- *Android*: surface destroy/recreate mid-frame — device/surface-epoch transitions and `:wgpu/surface-reconfigured` observed; suspend/resume lifecycle without aliasing.
- Per-platform green or the ABI does not freeze.

**W1 — binary layer + mock handler (GPU-free).** Golden `cfg_bytes` (16 B) for kinds 0–6 including `color_format 255`; golden `cmd_bytes` for: clear-only frame; 2D fill + clip (scissor intersection); textured quad; mesh draw with uniform-arena offset + light segment; nested A↔B targets in ordered-segment form; mid-frame clear (the `END_PASS`+`BEGIN_PASS` split); widened-line expansion records; indexed draws in both `fmt` 0/1; viewport set. f32 edge fixtures — RNE ties at power-of-two boundaries, `±0.0`, min-normal, min-denormal, max-float, overflow → `+Inf`, NaN → `0x7fc00000` — byte-identical on JVM and jolt. Determinism: encoding one lowered frame twice with the same `req_id` yields identical bytes. The three decoders (`replay.rs`, CLJS handler, mock validator) pass the same fixtures, including the scissor clamp. The `-7` corpus truncates at every record boundary and exercises every §5.6 defect class, asserting no submission. The renderer emits nothing before `:wgpu/ready`. Failed-chunk fixture: create a buffer, accept an initial upload chunk, fail a later chunk, then submit a valid command stream referencing that buffer; assert Phase 2 `-2`, no `queue.submit`, no render, and no `:wgpu/frame-presented`. **The ABI freezes here iff W0a + W0b are green.**

**W2 — SDL3 shell + live desktop rendering.** Pacing `max-in-flight = 1` and the bounded outbound-pending queue under a burst producer (supersede → one `:dao.terminal/frame-skipped`; retryable append outcomes → identical effect/signal retained and retried). The **in-process `dao.stream.ringbuffer`** steady-state lowering + packing + append budget is ≤ 2 ms/frame on macOS Jolt, excluding network serialization/transport; zero static re-uploads across ≥ 100 frames (count `:wgpu/write-buffer` effects per frame in the mock; static geometry re-emits only on scene change). Tick composition drains staged events → reads available GPU facts → step → flush, with autonomous handler poll/deposit (§3.5); one stretched frame permitted across a resize; GUI geometry precedes dependent pointer envelopes even under pressure. Transport fixtures inject ws/remote full and retryable errors, ringbuffer gaps, closed/end/non-retryable errors, duplicate requests, reordered-delivery refusal, and lost acknowledgments: assert one skip, bumped-epoch ready/reset/re-mint, tick-only timeout, no dropped terminal signals, and no stale geometry/input. Repeat W1's failed-chunk fixture through the live handler: the poisoned buffer makes the dependent submit return `-2`, with no render or presentation. Separate reader/writer handles and CBOR binary uploads pass the same semantic fixtures with simulated RTT and frame-size ceilings; raw lossy datagram is not admitted without the required composition layer.

**W3 — fonts & text.** Glyph rasterization of already-supplied font bytes stays pure (Test 2); advance comes from font/glyph data, replacing the `count × 0.6` heuristic (P0-1); an embedded monospace font is the starting atlas. Shaping breadth and platform-font metric parity remain open (§10).

**W4 — full v1–v4 parity on native.** The six pipelines against the corrected CPU oracle with named per-fixture tolerances; render targets including `:target/mipmap` downsampling (subresource rule exercised both ways); HDR preservation to float targets; depth sampling; widened lines against v2 §330; the ancestor-sampling scene; device-lost recovery end-to-end (re-mint from retained frozen bytes); the v4 failure-semantics fixtures.

**W5 — full-app mobile soak & interpreter-mode packing performance.** iOS and Android full-application lifecycle soak (backgrounding, surface churn); interpreter-mode packing measurements with the one-time full-scene pack report visible (no threshold — regression visibility). Static-symbol resolution, machine-type confirmation, and blocking-FFI GC proof are already required in W0b before freeze. Windows remains deferred and uncommissioned (§8.1).

---

## 10. Open Decisions & Risks

### 10.1 Runtime & performance risks

- **iOS interpreter-mode Chez**: the exact machine-type names (`tpb64l`/`pb64l` class) are unconfirmed against the pinned Chez 10.4.1 (round-1-VM F7) — a pre-freeze W0b check, not an assumption. The steady-state encode-plus-append budget (≤2 ms, W2) is designed for macOS Jolt with in-process ringbuffer, excluding network serialization/transport; the interpreter multiple is 10–30×, so the one-time full-scene pack is reported without threshold through W5. If measured over budget, the fallback is the optional native `jolt_wgpu_tessellate_path` behind a pure `dao.host` profile entry — pure, deterministic, synchronous work is internal linkage and a legitimate direct call (host-boundary §2.2–§2.3) — decided only on evidence.
- **Static-symbol resolution on iOS** (§7.4) is unproven until the pre-freeze W0b probe passes; W1 cannot freeze without it, and no fallback mechanism is designed yet.

### 10.2 Open decisions

- **Font rasterization & shaping**: embedded monospace first; complex-script shaping, platform-font metric parity, and supplementary-character advance measurement remain open (W3 scope boundary — an embedded font does not by itself prove upstream metric parity).
- **Android media** (camera/video frame import): out of scope for W0–W5. It would need an external-texture vocabulary row plus a lifecycle story; no mechanism is designed.
- **SDL3 vs native shells**: SDL3 is the W2–W5 shell on every active platform; per-platform native shells (direct `NSView`/`UIView` embedding) remain open as a footprint/embedding option. The staging-queue + step-owner contract (§2.2) is deliberately shell-agnostic.
- **Transparent windows**: the swapchain compositor alpha convention (PreMultiplied vs opaque) is fixed when transparency is commissioned; current gates exercise opaque surfaces only.
- **Windows**: deferred post-W5 (§8.1), with x86_64 and aarch64 paired whenever it is commissioned.