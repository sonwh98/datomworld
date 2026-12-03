# Design: `dao.postgraphics` v9 — Stereo VR/XR Surfaces, Compositor Quad Layers & 6-DoF Spatial Input

Status: **design/plan** (2026-12-02). Spatial/XR rendering and input boundary extending `dao.postgraphics` v5–v7 and `dao.gui.event` v2 to unify **VR/MR headsets (OpenXR, WebXR, visionOS)** with mobile, desktop, and web UI over the same `dao.stream` architecture.

Authorities, in precedence order:
- [datom.world.md](./datom.world.md) & [datom.world.abi.md](./datom.world.abi.md): `dao.stream` as the sole effect boundary, no hidden global state or callbacks, explicit causality, peer observers.
- [dao.postgraphics.v5.md](./dao.postgraphics.v5.md): `:camera3d/set-v5` explicit view/projection matrices (supporting asymmetric stereo eye frustums), `layout_version = 2`.
- [dao.postgraphics.v6.md](./dao.postgraphics.v6.md): `:region/space :world-3d` `:meta/region` (`:quad3d`), `:draw/glyph-run` MSDF typography, SDF UI primitives.
- [dao.postgraphics.v7.md](./dao.postgraphics.v7.md): multi-surface contexts, `:alpha-mode :premultiplied`, persistent targets, `:foreign-surface` algebraic effect boundary.
- [dao.gui.v2.md](./dao.gui.v2.md) & [dao.gui.event.v2.md](./dao.gui.event.v2.md): `:gui/diegetic-3d`, `:gui/world-anchor`, closed `:runtime/source` extensions, deterministic `1e-6` trace replay.

---

## 1. Summary & Architectural Thesis

`dao.postgraphics` v5–v7 and `dao.gui` v2 already cover ~80% of spatial computing: explicit projection matrices (`:camera3d/set-v5`), 3D diegetic UI panels (`:gui/diegetic-3d`), `:region/space :world-3d` hit regions, premultiplied alpha for passthrough, and `:foreign-surface` embedding. V9 closes the remaining **four XR-specific primitives** without changing `dao.gui`'s authoring model or leaking XR runtime state into portable code:

1. **Stereo XR Swapchains (`:surface/kind :xr-stereo`):** OpenXR (Quest/Android XR/PCVR/Linux Monado) and WebXR (`navigator.xr`) act as ordinary `dao.stream` effect handlers emitting explicit per-frame eye poses and asymmetric projection matrices.
2. **Hardware XR Compositor Quad / Cylinder Layers:** Submits crisp 2D `dao.gui` panels (and `:foreign-surface` Chromium/Wayland windows) directly to the XR compositor (`XrCompositionLayerQuad` / `XrCompositionLayerCylinder`), avoiding double-resampling lens-warp blur on UI text.
3. **6-DoF Raycast & Hand-Tracking Input (`:runtime/source :xr`):** Extends `dao.gui.event` with deterministic 3D ray-vs-`:quad3d` / `:xr/layer-cylinder` hit-testing, gaze + pinch, and two-hand 3D transform gestures so every existing `dao.gui` button, scroll container, text input, and embedded foreign app works identically in VR.
4. **Opt-In Multiview & Foveated Rendering:** Capability-gated stereo optimizations for 90–120Hz standalone mobile-GPU headsets.

**Dependency rule:** V9 layers on **v5–v7** (`:camera3d/set-v5`, `v6` `:world-3d` `:meta/region`, `v7` multi-surface & premultiplied alpha). **V9 does not depend on `v8`** (though `v8`'s ASTC/BC compression and 4× MSAA are strongly recommended for standalone VR headsets).

---

## 2. Stereo XR Surfaces & Frame Causality (`:surface/kind :xr-stereo`)

### 2.1 XR Session Lifecycle & Events (`dao.stream`)
Portable code never polls an XR runtime synchronously or reads head poses from ambient global state. Every XR frame is driven by explicit events on `dao.stream`:

| Direction | Tag | Key Fields | Semantics |
|---|---|---|---|
| Effect out | `:xr/attach-session` | `:req/id`, `:surface/id`, `:xr/mode` (`:immersive-vr` \| `:immersive-ar`), `:xr/environment-blend` (`:opaque` \| `:alpha-blend` \| `:additive`), `:xr/foveation` (`:none` \| `:fixed-low` \| `:fixed-medium` \| `:fixed-high` \| `:eye-tracked`), `:xr/multiview?` | Attaches a stereo XR surface (`SURF_XR_STEREO`, platform kind `3`) to the `wgpu` context. Unsupported blend/foveation/multiview modes refuse explicitly with `:wgpu/unsupported` (`-8`). |
| Effect out | `:xr/detach-session` | `:req/id`, `:surface/id`, `:xr/session-epoch` | Cleanly ends the XR session and releases stereo swapchains and compositor layers for that session epoch. |
| Event in | `:xr/ready` | `:device-epoch`, `:surface-epoch`, `:xr/session-epoch`, `:xr/capabilities` (supported blend modes, foveation levels, multiview, max quad layers, eye swapchain dimensions) | Advertises enabled XR runtime capabilities for this session epoch. |
| Event in | `:xr/frame-begin` | `:xr/session-epoch`, `:xr/frame-seq`, `:xr/predicted-display-time-us` (monotonic session-relative integer µs in `0 .. 2^53 - 1`, never raw OpenXR `XrTime` ns), `:xr/should-render?`, `:xr/head-pose`, `:xr/eyes` (`{:left {:view-matrix m16 :projection-matrix m16 :position [x y z] :viewport [x y w h]} :right {...}}`) | Delivers exact predicted head/eye poses and asymmetric off-axis projection matrices for frame `:xr/frame-seq`. Producers pass these directly into `v5`'s `:camera3d/set-v5`. |
| Event in | `:xr/session-state` | `:xr/session-epoch`, `:state` (`:idle` \| `:ready` \| `:synchronized` \| `:visible` \| `:focused` \| `:stopping` \| `:lost`) | Lifecycle transitions; `:lost` triggers `:dao.terminal/reset` and invalidates active XR targets/poses. |

### 2.2 Stereo Eye Passes & Reprojection Causality
In a stereo frame program, the producer renders both eyes in bytecode order using explicit `:xr/eye-begin` / `:xr/eye-end` scopes, or a single `:xr/multiview-begin` / `:xr/multiview-end` pass when `:xr/multiview? true` is enabled and advertised:

```clojure
;; Dual-pass stereo (always available on :xr-stereo)
[{:op/kind :xr/eye-begin :xr/eye :left}
 {:op/kind :camera3d/set-v5
  :camera3d/view-matrix left-view
  :camera3d/projection-matrix left-proj
  :camera3d/position left-pos}
 ;; ... 3D scene ops ...
 {:op/kind :xr/eye-end}

 {:op/kind :xr/eye-begin :xr/eye :right}
 {:op/kind :camera3d/set-v5
  :camera3d/view-matrix right-view
  :camera3d/projection-matrix right-proj
  :camera3d/position right-pos}
 ;; ... 3D scene ops ...
 {:op/kind :xr/eye-end}]

;; Single-pass multiview (opt-in when :xr/capabilities :multiview? is true)
[{:op/kind :xr/multiview-begin
  :xr/eyes {:left  {:view-matrix left-view  :projection-matrix left-proj  :position left-pos}
            :right {:view-matrix right-view :projection-matrix right-proj :position right-pos}}}
 ;; ... 3D scene ops emitted once, rendered into 2-layer stereo array via @builtin(view_index) ...
 {:op/kind :xr/multiview-end}]
```

- **Asymmetric frustums:** Because `:camera3d/set-v5` accepts explicit 4×4 projection matrices, off-axis stereo eye frustums work with zero changes to `v5`'s strict binary64 derivation contract (`v5` §4.1).
- **Reprojection / ATW correlation:** `:wgpu/submit-frame` on an `:xr-stereo` surface carries `:xr/session-epoch`, `:xr/frame-seq`, and the exact `:xr/submitted-eyes` poses used to render the frame so the OpenXR/WebXR runtime performs Asynchronous Timewarp / Spacewarp accurately.
- **Mixed-reality passthrough:** When `:xr/environment-blend` is `:alpha-blend`, the eye swapchain uses `v7` §3.2's `:premultiplied` alpha convention; clearing to `[0 0 0 0]` exposes live camera passthrough behind virtual 3D objects and floating `dao.gui` panels.

---

## 3. Hardware XR Compositor Quad & Cylinder Layers

Rendering 2D UI text into the eye framebuffer and then applying optical lens distortion blurs fine typography. V9 adds explicit **XR compositor layer ops** (analogous to OpenXR `XrCompositionLayerQuad` / `XrCompositionLayerCylinder` and WebXR `XRQuadLayer` / `XRCylinderLayer`):

```clojure
{:op/kind :xr/layer-quad
 :layer/id ::main-workspace-panel
 :layer/source :target/workspace-ui          ; v4/v7 target ID or v7 [:external :foreign/id]
 :layer/space :world                         ; :world (stage-locked) | :head-locked
 :layer/pose {:position [0.0 1.4 -1.2]        ; meters in stage/head space (right-handed y-up)
              :orientation [0.0 0.0 0.0 1.0]} ; unit quaternion [qx qy qz qw]
 :layer/size [0.9 0.6]                       ; physical [width-m height-m]
 :layer/order 10                             ; explicit composition order above eye projection layer
 :layer/alpha-mode :premultiplied}           ; :opaque | :premultiplied
```

- **Zero double-resampling:** The XR compositor samples `:layer/source` directly during lens distortion at native panel resolution.
- **Seamless `dao.gui` & `:foreign-surface` integration:** A `dao.gui.v2` `:gui/diegetic-3d` panel (or an embedded Chromium OSR / Wayland `:foreign-surface` from `v7`) renders to a `v4`/`v7` target or `:external-texture` and submits directly as `:xr/layer-quad` (or `:xr/layer-cylinder` with an additional `:layer/radius-m` field).
- **Automatic `:meta/region` correspondence & stage-space resolution:** Every `:xr/layer-quad` and `:xr/layer-cylinder` emits a presented-geometry region carrying `:xr/layer? true`, `:layer/order`, and its stage-space shape (`:region/space :world-3d` `:quad3d` for quads; `:xr/cylinder {:pose :radius-m :width-m :height-m}` for cylinders) so `dao.gui.event` can distinguish compositor strata from eye-pass geometry and intersect both shapes deterministically. When `:layer/space` is `:head-locked`, the terminal resolves the layer's head-local pose into **stage space** using the frame's submitted `:xr/head-pose` when emitting presented geometry—so `dao.gui.event` only ever intersects stage-space geometry and never consults an ambient head pose.
- **Layer count budget:** Exceeding `:xr/capabilities :max-quad-layers` rejects with `:wgpu/unsupported` (`-8`); the producer may fall back explicitly to rendering the panel as a textured 3D mesh in the eye pass.

---

## 4. 6-DoF Pose, 3D Raycast & Hand-Tracking Input (`:runtime/source :xr`)

Extends `dao.gui.event.md` and `dao.gui.event.v2.md` with `:runtime/source :xr` inside the same lossless, deterministic reducer and `1e-6` trace-rounding contract.

### 4.1 Equal-Timestamp Priority
`:runtime/source :xr` occupies reserved priority 9 in `dao.gui.event.v2.md` §3's complete list (after `:gamepad`, before `:foreign-surface` and timer results).

### 4.2 Normalized 6-DoF Spatial Input Envelope
```clojure
{:input/kind :xr-pointer                     ; :xr-pointer | :xr-pose | :xr-hand-pinch
 :generation-id "..."
 :xr/session-epoch 3
 :xr/frame-seq 412
 :input-seq 905
 :time-us 812400000
 :xr/source-id :right-hand                   ; :left-hand | :right-hand | :gaze | :controller-0
 :xr/tracking-state :tracked                 ; :tracked | :inferred | :lost
 :ray {:origin [0.18 1.15 -0.35]             ; meters in stage space
       :direction [-0.12 0.08 -0.99]}        ; unit vector
 :grip-pose {:position [0.18 1.15 -0.35]
             :orientation [0.0 0.0 0.0 1.0]}
 :phase :down                                ; :hover | :down | :move | :up | :cancel
 :select-value 1.0                           ; [0.0, 1.0] trigger or index-thumb pinch strength
 :squeeze-value 0.0}                         ; [0.0, 1.0] grip/grab analog value
```

### 4.3 Deterministic 3D Raycast Hit-Testing
- **Planar intersection (`:quad3d` & `:xr/layer-quad`):** On `:down` (or `:hover`), the reducer intersects `:ray` against every active stage-space `:quad3d` (including `:head-locked` layers already resolved to stage space by the terminal):
  - Compute ray-plane parameter $t > 0$ (`EPSILON = 1.0e-6` parallel rejection) and local `[u v]` coordinates in `[0.0, 1.0] × [0.0, 1.0]`.
  - Front-face check (`dot(ray.direction, quad.normal) < -EPSILON`) unless `:region/double-sided? true`.
- **Cylinder intersection (`:xr/layer-cylinder`):** Transform `:ray` into the cylinder layer's stage-resolved local frame (axis along `+Y`, radius `R = :layer/radius-m`, central angle `theta_max = width-m / R`, height `H = height-m`), solve `(o_x + t * d_x)^2 + (o_z + t * d_z)^2 = R^2` for the nearest valid `t > 0` hitting the concave inner face within `|theta| <= theta_max / 2` and `|y| <= H / 2`, and map `u = (theta + theta_max / 2) / theta_max`, `v = (y + H / 2) / H`.
- **Selection rule (composition order first):** Because the XR compositor draws quad/cylinder layers over the eye projection layer regardless of depth, hit-testing follows composition order, not raw depth. Compositor layers (`:xr/layer? true`) are ordered in one total order shared by submission and hit-testing: descending `:layer/order`, with equal `:layer/order` broken by descending submission index (later-submitted layer on top), followed by all eye-pass `:quad3d` regions in a single final stratum. The first stratum containing any valid hit wins; within a stratum, nearest hit distance $t$ (quantized to `1e-6` m, round-half-to-even) wins, with exact ties broken by highest `effective-z` / `:op/precedence`, then canonical `pr-str` of `:node-id`. A nearer eye-pass panel visually covered by a compositor layer therefore never steals the hit.
- **Uniform dispatch to existing `dao.gui` widgets:** Dispatched events carry `:local-position {:x (* u local-w) :y (* v local-h)}` and `:hit/distance-m t`. Standard `dao.gui.event` recognizers (`:tap`, `:pan`, `:fling`, `:long-press`) operate on `:local-position` identically to 2D touch/mouse—so every existing `dao.gui` widget and `:foreign-surface` (e.g., Chromium OSR) works in VR with zero component changes.
- **Two-hand 3D spatial manipulation:** Simultaneous `:left-hand` + `:right-hand` captures on the same panel node join into one `dao.gui.event` arena (`:transform` recognizer), enabling two-hand 3D grab, scale, and rotate of floating `dao.gui` windows.
- **Tracking loss causality:** Transitioning `:xr/tracking-state` to `:lost` emits `:phase :cancel` with `:reason :xr-tracking-lost`, cleanly cancelling active arenas and clearing hover without synthesizing `:up`.

---

## 5. Failure Semantics (v9 additions)

- `:xr/eye-begin` or `:xr/multiview-begin` outside an `:xr-stereo` surface, nested eye/multiview scopes, or unbalanced begin/end pairs reject with `:validation-failure`.
- V9 extends the closed v1 `:dao.terminal/rejection` `:reason` set (`dao.postgraphics.md`) with `:stale-xr-frame`. Submitting an `:xr-stereo` frame whose `:xr/session-epoch` or `:xr/frame-seq` does not match the active `:xr/frame-begin` rejects with `:dao.terminal/rejection {:reason :stale-xr-frame :xr/session-epoch ... :xr/frame-seq ...}` (no partial submit).
- Non-unit `:orientation` quaternion (`|norm - 1.0| > 1e-4`), non-positive `:layer/size`, or exceeding `:max-quad-layers` rejects with `:validation-failure` / `-8`.
- Requesting `:xr/multiview? true`, `:xr/foveation`, or `:xr/environment-blend` unsupported by `:xr/capabilities` returns `:wgpu/unsupported` (`-8`), never silent fallback.
- Non-unit `:ray :direction` or non-finite 6-DoF pose components emit `:dao.gui.event/malformed-xr-event` and drop the packet.

---

## 6. Compatibility Matrix & Falsifiable Acceptance Gates

| Terminal | Bytecode / Layout | XR Capabilities | Status |
|---|---|---|---|
| `wgpu` (`r4`, `layout_version = 1`) | `v1`–`v4` | None (rejects `:xr/*` with `:unsupported-op`) | W0–W3 implemented; W4–W5 gated |
| `v9` OpenXR (`native/jolt-wgpu` + OpenXR loader) | `v5`–`v7` + `v9`, `layout_version = 2` | Stereo swapchain, quad/cylinder layers, optional multiview/foveation, 6-DoF ray/hand | Specified (`v9-1`–`v9-4` gated) |
| `v9` WebXR (browser WebGPU + `navigator.xr`) | `v5`–`v7` + `v9`, `layout_version = 2` | Stereo swapchain, WebXR layers (where supported), 6-DoF controller/hand | Specified (`v9-1`–`v9-4` gated) |

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **v9-1** | `:xr-stereo` surface + `:xr/frame-begin` + `:xr/eye-begin`/`:xr/eye-end` (mock + OpenXR headless/simulator + WebXR) | Asymmetric left/right frustum fixture renders distinct stereo disparity matching independent CPU projection within ±2/255; stale `:xr/frame-seq` rejects with zero submits; `:alpha-blend` passthrough preserves `[0 0 0 0]` background alpha. |
| **v9-2** | `:xr/layer-quad` / `:xr/layer-cylinder` hardware compositor layers | Crisp MSDF `dao.gui` panel and embedded `v7` `:foreign-surface` submit as dedicated quad layers with exact pose/size; exceeding `:max-quad-layers` returns `-8`. |
| **v9-3** | `dao.gui.event` `:runtime/source :xr` 3D raycast + pinch + tracking-loss cancel | 6-DoF ray-vs-`:quad3d` and ray-vs-`:xr/layer-cylinder` corpus (angled panels, head-locked stage resolution, overlapping depth layers, nearer eye-pass panel behind a compositor quad layer, equal-`:layer/order` overlapping compositor layers, head-locked cylinder over eye-pass region, back-face rejection, tie-breaks) replays identically across CLJ, CLJS, and Jolt within `1e-6`; `:xr/tracking-state :lost` cancels active pan/transform arenas cleanly. |
| **v9-4** | Opt-in multiview + foveated rendering + 90Hz standalone headset soak | 2-layer multiview pass matches dual-pass eye output within ±2/255 on static scene; unsupported multiview/foveation returns `-8`; 10,000-frame XR session pause/resume/lost soak leaks zero targets and maintains causal frame correlation. |
