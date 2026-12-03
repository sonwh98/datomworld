# Design: `dao.postgraphics` v7 — Persistent Targets, Multi-Surface & Foreign-App Interposition

Status: **design/plan** (2026-12-02). Surface, resource-lifetime, and host-effect boundary specification for persistent targets, multi-surface/Windows commissioning, and foreign-app interposition.

Authorities, in precedence order:
- [datom.world.md](./datom.world.md) & [datom.world.abi.md](./datom.world.abi.md): `dao.stream` as the sole effect boundary, explicit causality, transport-agnostic handlers.
- [dao.stream.host-boundary.md](./dao.stream.host-boundary.md): Test 2, exclusive mutation right, transitive freezing on publication.
- [dao.postgraphics.wgpu.md](./dao.postgraphics.wgpu.md) (`r4`): 18-symbol native ABI, logical `:res/id`s, `:device-epoch` / `:surface-epoch`, transport-swap contract (§3.5).
- [dao.postgraphics.v4.md](./dao.postgraphics.v4.md) & [v6](./dao.postgraphics.v6.md): offscreen targets, ordered pass segments, `:draw/image`, `:meta/region`.
- [dao.gui.event.md](./dao.gui.event.md) & [dao.gui.event.v2.md](./dao.gui.event.v2.md): authoritative hit-testing, focus, and foreign-surface input forwarding.

---

## 1. Summary & Architectural Thesis

V1–v4 and `wgpu` r4 treat every render target as frame-local, bind a single opaque window surface per GPU context, defer Windows (D3D12), and leave foreign-app compositing outside the specification. V7 closes those three surface/lifecycle gaps **without leaking compositor policy into the terminal**:

1. **G6 — Opt-In Persistent Render Targets:** Explicit cross-frame targets created, retained, and destroyed via `dao.stream` lifecycle effects (never hidden VM state), enabling dirty-region desktop UI layer caching, interpreter-mode mobile efficiency, and temporal game buffers.
2. **G7 — Multi-Surface Contexts, Transparent Swapchains & Windows (D3D12):** Multiple OS windows (popovers, floating tool palettes, multi-monitor editors) sharing one GPU device, pipeline cache, and texture/font cache; explicit swapchain alpha modes; and Windows (`x86_64` + `aarch64` D3D12) commissioning.
3. **G9 — `:foreign-surface` Algebraic Effect Boundary:** A uniform, OS-agnostic `dao.stream` contract for interposing existing apps (Chromium/CEF OSR, Linux Wayland/XWayland clients, native SDK views, or remote/VM apps) with two capability-advertised realization modes (`:external-texture` and `:platform-view`) and full location transparency.

---

## 2. G6 — Opt-In Cross-Frame Persistent Render Targets

In v4–v5, every `:target/push` target is frame-local and discarded at frame end. V7 introduces **explicitly managed persistent targets** scoped to the active `:device-epoch`:

### Lifecycle Effects (`dao.stream` effects out → outcomes in)
```clojure
;; Create persistent target (explicitly owned by producer)
{:effect :wgpu/create-persistent-target
 :req/id 201 :device-epoch 1
 :target/id :cache/sidebar-layer       ; logical persistent target keyword
 :width 320 :height 1080
 :format :rgba8                        ; :rgba8 | :rgba16f | :rgba32f | :depth
 :mipmap? false}

;; Retire persistent target
{:effect :wgpu/destroy-persistent-target
 :req/id 240 :device-epoch 1
 :target/id :cache/sidebar-layer}
```

### Frame Program Usage & Revision-Guarded Causality
`wgpu.md` §3.5 permits latest-value / evict-oldest coalescing (`:dao.terminal/frame-skipped`) on the frame-in stream because ordinary frames are self-contained. An unguarded dirty-rect delta (`:target/load :load`) would silently corrupt a persistent target if frame $N-1$ were skipped. V7 therefore enforces **explicit revision guards** (monotonic revision integers or BLAKE3 / `dao.jing` content hashes):

```clojure
;; Full atomic rebuild (always safe after frame skip or device recovery)
{:op/kind :target/push :target/id :cache/sidebar-layer :target/persistent? true
 :target/load :clear :target/clear [0 0 0 0]
 :target/next-revision "blake3:a1b2..."}

;; Revision-guarded dirty-rect update (valid ONLY if target's current revision matches)
{:op/kind :target/push :target/id :cache/sidebar-layer :target/persistent? true
 :target/load :load
 :target/expected-revision "blake3:a1b2..."
 :target/next-revision "blake3:c3d4..."}
```

- **Serialized revision-guarded linearization & mismatch refusal:** Any producer may write to a persistent target, provided every `:target/load :load` write carries `:target/expected-revision`. All of a frame's revision guards validate pre-submit and publish at one commit point in device-queue order (`wgpu.md` §3). If `:target/expected-revision` differs from the target's published revision (e.g., an earlier frame was skipped or another surface raced from the same revision), the handler refuses the pending submission and maps it to `:dao.terminal/rejection {:reason :target-revision-mismatch :target/id ... :expected-revision ... :actual-revision ...}` without mutating the target, signaling the producer to emit a full `:clear` rebuild. Reads observe the new revision only after the owning write's submission commits, and `:wgpu/destroy-persistent-target` retires the allocation on the same device queue after prior submissions referencing it have completed (`wgpu.md` §3).
- **Sampling across frames:** Any later frame in the same `:device-epoch` may sample `:cache/sidebar-layer` via `:image/source` or `:texture/source` (optionally asserting `:target/expected-revision`), provided it has been written at least once since creation/epoch reset.
- **Causality & device-lost law:** Persistent targets carry **no hidden cross-epoch durability**. On `:wgpu/device-lost` or transport loss, all persistent targets and revisions are invalidated; the producer re-creates and rebuilds them from immutable `dao.db` state after the next `:wgpu/ready`.
- **Hazard rules:** V4/r4's active-target read/write prohibition still applies per pass segment—a frame cannot sample a persistent target while it is currently pushed on the target stack.

---

## 3. G7 — Multi-Surface Contexts, Transparent Swapchains & Windows (D3D12)

### 3.1 Multi-Surface Sharing One GPU Device
R4 binds one surface to one context (`jolt_wgpu_attach_surface(ctx, ...)`). V7 promotes `:surface/id` to a first-class multi-surface registry inside `Context`:
- **One GPU device, N surfaces:** Multiple OS windows (main editor, floating tool palettes, popovers, secondary monitor views) attach to the same `ctx` with distinct `:surface/id` handles, sharing all static vertex buffers, font atlases, textures, persistent targets, and compiled pipelines (keyed by resolved surface format).
- **Per-surface submission:** `:wgpu/submit-frame` carries `:surface/id` (defaulting to the primary surface for single-window r4 compatibility). `max-in-flight = 1` and `:surface-epoch` are tracked **per `:surface/id`**, so a stalled or occluded secondary window never blocks the primary window.
- **Native ABI impact:** Either add a `:surface/id` parameter in `layout_version = 2` attach/detach/resize/submit calls, or pass `surface_slot: u32` in the attach handle blob and `cmd v2` frame header so the 18-symbol export count remains fixed.

### 3.2 Swapchain Alpha Mode (Transparent & Borderless Windows)
Extend `:wgpu/attach-surface` with optional `:alpha-mode`:
- `:opaque` (default, r4 parity)
- `:premultiplied` (macOS `CAMetalLayer`, Wayland `wl_surface`, Windows `DirectComposition`, Android `SurfaceView`/`TextureView`)
- `:postmultiplied` (where advertised by `wgpu::SurfaceCapabilities::alpha_modes`)

If the host surface does not support the requested `:alpha-mode`, attach refuses with `:wgpu/unsupported` (`-8`) rather than silently falling back to opaque.

### 3.3 Windows (D3D12) Commissioning
Lift Windows from post-W5 deferred (`wgpu.md` §8.1) to active platform parity:
- Targets: `x86_64-pc-windows-msvc` and `aarch64-pc-windows-msvc` (`cdylib`, `exports.windows`, `wgpu` D3D12 backend, SDL3 `3.4.x` shell).
- `SURF_WINDOW` platform tag `6` (Win32): `object = HWND`, `display = HINSTANCE` (or `0`).
- Must pass all W0a capability probes, W3/W4 pixel-oracle gates, and W5/v7 multi-window + device-lost soak tests.

---

## 4. G9 — Foreign-App Interposition (`:foreign-surface` Algebraic Effect Boundary)

### 4.1 Layering Principle
- **Datom.world child apps** need no host compositor: their `[op*]` frame streams and `dao.gui.event` streams compose purely above the terminal.
- **Existing foreign apps** (Chromium/CEF, Linux Wayland/XWayland clients, native SDK views, video players, or remote/VM apps) cross **`dao.stream` as an algebraic effect boundary**. Compositor policy (layout, z-order, clipping, focus arbitration, hit-testing) remains 100% portable in `dao.gui` + `dao.gui.event`; host handlers remain dumb pixel-ingress and input-egress bridges.

```text
[dao.gui / dao.gui.event (portable compositor policy)]
   │
   ├── effects out (dao.stream): :foreign-surface/{attach,resize,focus,input,ime,detach}
   ▼
[Foreign-Surface Handler (local CEF OSR | Wayland | Android Surface | iOS UIView | remote ws/VM)]
   │
   ├── events in (dao.stream):   :foreign-surface/{capabilities,frame-ready,cursor,ime-rect,
   │                                               gesture-yield,unsupported,closed}
   ▼
[dao.postgraphics terminal] ── renders via :external-texture (zero-copy) OR :platform-view (layered)
```

### 4.2 Uniform Effect & Event Vocabulary

Every effect carries `:req/id`, `:foreign/id` (portable logical ID), and `:attachment/gen`; every event echoes `:foreign/id`, `:attachment/gen`, and causal `:seq` (stale `:attachment/gen` values are dropped with an explicit diagnostic rather than aliasing a re-attached surface):

| Direction | Tag | Key Fields | Semantics |
|---|---|---|---|
| Effect out | `:foreign-surface/attach` | `:foreign/id`, `:attachment/gen`, `:target/kind` (`:cef-osr`, `:wayland`, `:platform-view`, `:remote`, `:video`), `:config`, `:width`, `:height`, `:scale` | Requests handler attachment with a newly minted `:attachment/gen`; handler echoes `:attachment/gen` in `:foreign-surface/capabilities` or `:unsupported`. |
| Effect out | `:foreign-surface/resize` | `:foreign/id`, `:attachment/gen`, `:width`, `:height`, `:scale` | Updates logical/physical backing size and DPI for `:attachment/gen`. |
| Effect out | `:foreign-surface/focus` | `:foreign/id`, `:attachment/gen`, `:focused?` | Transfers keyboard/IME focus explicitly from `dao.gui.event`. |
| Effect out | `:foreign-surface/input` | `:foreign/id`, `:origin/seq`, `:attachment/gen`, `:packet` | Forwards local-space pointer, wheel, touch, or keyboard events routed by `dao.gui.event`, tagged with originating `:origin/seq` and the `:attachment/gen` the reducer holds in explicit state (learned from the lifecycle interpreter's `:foreign-surface/attached` runtime-input value, `dao.gui.event.v2.md` §7; never from `:op/meta`, which `compile` writes before any gen exists). |
| Effect out | `:foreign-surface/ime` | `:foreign/id`, `:attachment/gen`, `:phase` (`:preedit` / `:commit` / `:cancel`), `:text`, `:selection` | Forwards IME composition state when host IME is owned by the outer shell. |
| Effect out | `:foreign-surface/detach` | `:foreign/id`, `:attachment/gen` | Releases surface and tears down handler resources for that attachment generation. |
| Event in | `:foreign-surface/capabilities` | `:foreign/id`, `:attachment/gen`, `:mode` (`:external-texture` \| `:platform-view`), `:features` | Advertises what the host handler can legally realize locally for `:attachment/gen`. |
| Event in | `:foreign-surface/frame-ready` | `:foreign/id`, `:attachment/gen`, `:frame-seq`, `:width`, `:height`, `:scale`, `:frame/payload` | Signals a new frame ready for import/composition for `:attachment/gen`. Local handlers use `{:local/token <id>}` (strictly process-local logical ID, like `:surface/id` in `wgpu.md` §3.2); remote streams (`ws`/`udp`/`remote`) carry `{:cbor/bytes <frozen-bytes>}` or `{:hash/algorithm :blake3 :hash/hex "..."}` (`dao.jing` content hash). Raw OS pointers never cross `dao.stream` (`abi.md` §3). |
| Event in | `:foreign-surface/cursor` | `:foreign/id`, `:attachment/gen`, `:cursor/kind` (`:default`, `:pointer`, `:text`, `:grab`, `:ew-resize`, etc.) | Requests host cursor-shape update when pointer hovers this surface. |
| Event in | `:foreign-surface/ime-rect` | `:foreign/id`, `:attachment/gen`, `:rect [x y w h]` | Reports caret/composition box in surface-local coordinates for OS IME candidate window placement. |
| Event in | `:foreign-surface/gesture-yield` | `:foreign/id`, `:origin/seq`, `:attachment/gen`, `:axis`, `:delta`, `:velocity` | Reports unconsumed scroll/overscroll correlated to the originating `:origin/seq` and `:attachment/gen` so `dao.gui.event` can hand off to an enclosing `dao.gui` scroll container; duplicate, late, or post-detach yields are dropped with an explicit diagnostic. |
| Event in | `:foreign-surface/unsupported` | `:foreign/id`, `:attachment/gen`, `:req/id`, `:reason` | Explicit refusal when the host OS/sandbox cannot realize the requested mode, transform, or target. |

### 4.3 Two Capability-Advertised Realization Modes

1. **`:external-texture` (Preferred — Seamless Zero-Copy Composition)**
   - The `wgpu` handler imports the foreign surface's shared GPU handle (`DMA-BUF` on Linux Wayland, `IOSurface` on macOS, `DXGI` shared handle on Windows, `AHardwareBuffer` on Android, `VideoFrame` on Web) or decodes a remote frame stream into a read-only `wgpu::Texture` + `TextureView` bound to a logical `:res/id` via `:wgpu/import-external-texture`.
   - In `dao.postgraphics`, the foreign app is drawn via ordinary `:draw/image {:image/source [:external :foreign/id]}` or `:draw3d/mesh {:texture/source [:external :foreign/id]}`.
   - Result: arbitrary z-order interleaving (tooltips/dropdowns over Chromium), rounded clips, shaders, 3D diegetic transforms, and 100% `dao.gui.event` input ownership.
   - Covers: **all Linux apps (nested Wayland/XWayland)**, **Chromium/CEF OSR on desktop**, **Android in-process `View`/WebView/Video via `SurfaceTexture`**, and **remote/VM apps streamed over `dao.stream`**.

2. **`:platform-view` (Host-Composited Fallback)**
   - Used where the local OS sandbox refuses GPU texture export (e.g., iOS `WKWebView` / `MKMapView`, cross-origin browser `<iframe>`).
   - The terminal positions a native child view at the resolved axis-aligned screen rect and, when `dao.gui` emits overlays with higher `:op/precedence`, splits rendering into an under-layer pass and an over-layer transparent pass.
   - Any request the host view cannot realize (such as 3D perspective transform or arbitrary path clip) emits `:foreign-surface/unsupported` explicitly.

### 4.4 Location Transparency
Because `dao.stream` swaps `ringbuffer` for `ws` / `udp` / `remote` without changing producer code, an app on a sandboxed host (iOS or browser) can bind the exact same `:foreign-surface/*` streams to a **remote or VM-hosted handler** (e.g., running Chromium or a Linux Wayland session remotely), receiving frames via `:external-texture` and forwarding `dao.gui.event` input with zero changes to `dao.gui` or `dao.postgraphics`.

---

## 5. Failure Semantics (v7 additions)

- Referencing an unknown, destroyed, or prior-epoch persistent `:target/id` rejects with `:validation-failure` (or Phase 2 `-2`).
- V7 extends the closed v1 `:dao.terminal/rejection` `:reason` set (`dao.postgraphics.md`) with `:target-revision-mismatch`. Using `:target/load :load` on a persistent target without `:target/expected-revision` (or when the target's actual revision differs) rejects with `:dao.terminal/rejection {:reason :target-revision-mismatch :target/id ... :expected-revision ... :actual-revision ...}` without mutating the target.
- Sampling a persistent target that has never been written in the current `:device-epoch` rejects explicitly (no uninitialized GPU memory reads).
- Submitting to an unknown/detached `:surface/id` rejects with `-11` / `:wgpu/error`.
- Requesting an unsupported `:alpha-mode` or unsupported `:foreign-surface` transform/clip returns `:wgpu/unsupported` / `:foreign-surface/unsupported` (never silent degradation).
- Raw native pointers (`IOSurfaceRef`, `HANDLE`, `fd`, `HWND`) never appear on `dao.stream`; local handlers use logical `:local/token` IDs (never forwarded over remote transports), and remote streams carry frozen CBOR frame bytes or `dao.jing` content hashes (`abi.md` §3).

---

## 6. Slice Plan & Falsifiable Acceptance Gates

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **v7-1** | Persistent render targets (`create`/`destroy`, `:target/load :load`, dirty-rect partial repaint) | Write target on frame 1, sample unchanged on frames 2–100 with `0` re-render draws; dirty-rect update modifies only the clipped region (±1/255); `:wgpu/device-lost` invalidates and re-creates cleanly. |
| **v7-2** | Multi-surface `Context` + transparent swapchains | Two live OS windows sharing one `ctx` render concurrently at independent sizes/epochs with shared texture/font cache; detaching window 2 does not disrupt window 1; `:premultiplied` transparent window composites over desktop. |
| **v7-3** | Windows (`x86_64` + `aarch64` D3D12) commissioning | Full W0a probe suite, W3/W4 pixel-oracle parity, and multi-window + device-lost soak pass on Windows D3D12. |
| **v7-4** | `:foreign-surface` `:external-texture` bridge (CEF OSR + Linux Wayland probe) | Embedded Chromium OSR page renders at 60Hz zero-copy inside a `dao.gui` window; overlapping `dao.gui` dropdown intercepts clicks via `dao.gui.event` without leaking to Chromium; scroll overscroll yields back to outer `dao.gui` container; remote `dao.stream.ws` handler drives the identical `dao.gui` view. |
| **v7-5** | `:foreign-surface` `:platform-view` fallback (iOS `WKWebView` + Web `<iframe>`) | Axis-aligned embedded view tracks layout bounds; overlapping `dao.gui` overlay paints above it via over-layer split; attempting a 3D transform returns `:foreign-surface/unsupported`. |
