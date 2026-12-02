# Design: `dao.postgraphics` v6 — Modern 2D UI & Compositing Primitives

Status: **design/plan** (2026-12-02). Additive bytecode and shader specification adding modern 2D UI and compositing primitives to enable Flutter-, Qt-, Web-, and Game-HUD-class UI over the same deterministic `dao.postgraphics` substrate.

Authorities, in precedence order:
- [datom.world.md](./datom.world.md) & [datom.world.abi.md](./datom.world.abi.md): `dao.stream` effect boundary, explicit causality, pure deterministic lowering.
- [dao.postgraphics.md](./dao.postgraphics.md), [v2](./dao.postgraphics.v2.md), [v3](./dao.postgraphics.v3.md), [v4](./dao.postgraphics.v4.md): complete frame vectors `[op*]`, sequential paint, 4×4 transform stack, `EPSILON = 1.0e-6`, render targets.
- [dao.postgraphics.wgpu.md](./dao.postgraphics.wgpu.md) (`r4`) & [dao.postgraphics.w3.md](./dao.postgraphics.w3.md) (`r5`): 18-symbol native C ABI, ordered pass segments, `Packed12F` vertex layout, analytical AA, and pure `.cljc` lowering.

---

## 1. Summary & Dependency Envelope

V1–v4 and W3 establish a clean, deterministic 2D/3D foundation, but five primitive-level gaps separate them from production app, web, and game UI:
1. **G1 — Shaped Typography:** `:draw/text` is single-style LTR, unscaled/unrotated, and backed only by a 96-glyph ASCII monospace atlas in W3.
2. **G2 — Modern 2D UI Visuals:** No analytic SDF rounded rects, box shadows, gradients, nine-slice/tiled images, 2D blend/mask modes, or backdrop blur.
3. **G3 — Non-Rectangular & Transformed Clipping:** Clipping is restricted to axis-aligned `:clip/push-rect` under translate-only ancestry.
4. **G4 — Transformed & 3D-Projected Hit Regions:** `:meta/region` is restricted to translate-only 2D `:rect`s, breaking rotated HUDs, radial menus, and diegetic 3D UI.
5. **G5 — First-Class Sub-Viewports:** `:draw3d/*` always renders to the full target viewport, forcing offscreen `:target/push` + blit just to embed a 3D panel inside a 2D UI.

**Dependency rule:** V6 builds directly on **v1–v4 + W3/W4** (ordered pass segments, offscreen targets, and the 18-symbol `jolt-wgpu` ABI). **V6 does not depend on `dao.postgraphics.v5.md`** (forward PBR, IBL, skeletal skinning, or compute shaders). V5 and V6 may be commissioned in either order and compose cleanly in the same frame program when both are present.

**Compatibility & version-profile rule:** Every valid v1–v4 frame retains its exact v1–v4 semantics. Legacy `:draw/text`, `:clip/push-rect` (under translate-only ancestry), and translate-only `:meta/region` keep their existing fast paths and goldens. Mirroring `v3`'s matrix-epsilon profile rule, frames that use v6's relaxed non-translation `:clip/push-rect` or affine/3D `:meta/region` are valid on v6-conforming VMs and MUST still be rejected with `:validation-failure` by v1–v4-only VMs rather than silently misinterpreted.

---

## 2. G1 — Shaped Glyph Runs (`:draw/glyph-run`)

The graphics VM does **not** embed a text shaper (HarfBuzz/CoreText) or BiDi engine. Shaping, line breaking, font fallback, and bidirectional reordering stay in pure upstream `.cljc` code (or an explicit font-loading effect). V6 adds a single low-level batched glyph primitive:

```clojure
{:op/kind :draw/glyph-run
 :glyph/atlas {:hash/algorithm :blake3 :hash/hex "..."} ; pre-admitted content-addressed atlas (or realized resource key)
 :glyph/mode :msdf                            ; :coverage | :msdf | :rgba
 :glyph/px-range 4.0                          ; required when :glyph/mode is :msdf (atlas distance range in px)
 :glyph/quads
 [{:dst [0.0 -4.0 12.0 20.0]                  ; [x y w h] in current 2D transform space
   :uv  [0.0625 0.0625 0.125 0.1875]          ; [u0 v0 u1 v1] normalized atlas coords
   :color [1.0 1.0 1.0 1.0]}]}                ; optional per-glyph [r g b a]; defaults to op :color
```

### Semantics
- **Full 2D affine support:** Unlike v1/v3 `:draw/text` (which ignores scale and rotation), `:draw/glyph-run` transforms every `:dst` quad through the active 2D affine transform stack top (`model-m`), enabling crisp scaled, rotated, and animated game HUD and app typography.
- **Three atlas modes:**
  - `:coverage` — single-channel/alpha bitmap coverage atlas (identical math to W3 `IMAGE_2D`: `rgb = color.rgb`, `a = color.a * tex.a`).
  - `:msdf` — multi-channel signed distance field (`RGB` median `max(min(r, g), min(max(r, g), b))`), evaluated with screen-space derivatives `fwidth(uv)` scaled by `:glyph/px-range` for resolution-independent crisp edges under arbitrary zoom/rotation.
  - `:rgba` — pre-colored bitmap glyphs (color emoji, icon fonts), modulated by `color.a` (or full `tex * color` when `:color` is not white).
- **Batching:** All quads in one `:draw/glyph-run` sharing one `:glyph/atlas` lower into a single vertex buffer and a single `DRAW` record.
- **Validation:** `:glyph/atlas` must resolve to an admitted texture resource; `:glyph/mode` must be in `#{:coverage :msdf :rgba}`; `:glyph/px-range` must be a positive finite number when `:glyph/mode` is `:msdf`; `:glyph/quads` may be empty (valid no-op).

---

## 3. G2 — Modern 2D UI Visual Primitives

### 3.1 Paint Vocabulary (`:paint/*`)

Where v1 accepts only a flat `[r g b a]` color tuple on `:fill` / `:color`, v6 generalizes 2D fill/stroke paint on `:draw/rrect`, `:draw/fill-rect`, `:draw/fill-circle`, and `:draw/path` to accept either a flat `[r g b a]` tuple **or** a structured paint map:

```clojure
;; Linear gradient (coordinates in current local frame)
{:paint/kind :linear-gradient
 :start [0.0 0.0]
 :end [200.0 0.0]
 :stops [[0.0 [0.15 0.35 0.90 1.0]]
         [1.0 [0.55 0.20 0.85 1.0]]]
 :spread :clamp                    ; :clamp (default) | :repeat | :mirror
 :space :srgb}                     ; :srgb (default, v1 parity) | :linear

;; Radial gradient
{:paint/kind :radial-gradient
 :center [100.0 100.0]
 :radius 80.0
 :stops [[0.0 [1.0 1.0 1.0 1.0]]
         [1.0 [1.0 1.0 1.0 0.0]]]
 :spread :clamp
 :space :srgb}

;; Conic (sweep) gradient
{:paint/kind :conic-gradient
 :center [100.0 100.0]
 :angle-start 0.0                  ; radians, CCW from +X
 :stops [[0.0 [1.0 0.0 0.0 1.0]]
         [1.0 [0.0 0.0 1.0 1.0]]]
 :spread :clamp
 :space :srgb}
```

**Bounds:** `:stops` must contain `2..16` entries with finite, monotonically non-decreasing offsets in `[0.0, 1.0]` and valid 4-channel `[r g b a]` colors. Fixed 16-stop uniform/storage packing keeps shader evaluation O(1) with zero dynamic allocation.

### 3.2 Analytic SDF Rounded Rectangle (`:draw/rrect`)

Replaces CPU-tessellated rounded-corner paths with a single GPU quad evaluated via exact 2D signed distance in fragment space:

```clojure
{:op/kind :draw/rrect
 :rect [16.0 16.0 240.0 48.0]          ; [x y w h] in local frame
 :radii [12.0 12.0 12.0 12.0]          ; [tl tr br bl] non-negative corner radii
 :fill [0.16 0.18 0.22 1.0]            ; optional [r g b a] or :paint/* map
 :stroke [0.35 0.40 0.50 1.0]          ; optional [r g b a] or :paint/* map
 :stroke-width 1.5}                    ; screen pixels (default 1.0 when :stroke present)
```

- **Radius clamping (CSS/Flutter parity):** If adjacent corner radii exceed a side's length, all four radii scale uniformly by $s = \min\left(1,\; \frac{w}{r_{tl}+r_{tr}},\; \frac{w}{r_{bl}+r_{br}},\; \frac{h}{r_{tl}+r_{bl}},\; \frac{h}{r_{tr}+r_{br}}\right)$.
- **Analytical AA:** Fragment coverage uses exact screen-space pixel derivative width (`fwidth`) on the rounded-box SDF, giving crisp sub-pixel edges under arbitrary 2D affine transforms (including rotation and anisotropic scale).
- **Fill + stroke:** When both `:fill` and `:stroke` are present, the border is evaluated cleanly inside/centered on the SDF boundary in one pass without double-blending artifacts.

### 3.3 Analytic Box Shadow (`:draw/box-shadow`)

Single-pass Gaussian-approximated SDF shadow for rounded rectangles (avoiding offscreen blur targets for standard UI elevation):

```clojure
{:op/kind :draw/box-shadow
 :rect [16.0 16.0 240.0 48.0]
 :radii [12.0 12.0 12.0 12.0]
 :offset [0.0 -4.0]                    ; [dx dy] in local frame (y-up)
 :blur-radius 12.0                     ; non-negative screen pixels (sigma = blur-radius / 2)
 :spread 0.0                           ; signed expansion of shadow box before blur
 :color [0.0 0.0 0.0 0.35]
 :inset? false}                        ; false = drop shadow (default), true = inner shadow
```

- Evaluated analytically in the fragment shader via the closed-form 2D error-function / rounded-box integral approximation over a quad expanded by `ceil(3 * sigma) + max(0, spread)`.
- Deterministic across hosts within the GPU fragment tolerance contract (no hidden multi-pass blur buffer allocation).

### 3.4 Nine-Slice & Tiled `:draw/image`

Extends v1/v3 `:draw/image` `:image/fit` with two new modes:
- **`:nine-slice`** (requires `:image/insets [left bottom right top]` in non-negative source texels with `left + right <= src_w` and `bottom + top <= src_h`): renders the 4 corners at 1:1 (or scaled by optional `:image/slice-scale`), stretches the 4 edges along one axis, and stretches the center along both axes. Standard for game UI frames, dialogs, and resizable buttons.
- **`:tile`** (optional `:image/tile-scale [sx sy]`, default `[1.0 1.0]`): repeats the source image across `:rect` using `Repeat` sampler addressing (or UV tiling when `:image/src-rect` is a sub-rect).

### 3.5 2D Blend & Masking State (`:state/blend-2d`)

```clojure
{:op/kind :state/blend-2d
 :mode :source-over}    ; :source-over (default) | :additive | :multiply | :screen
                        ; | :dst-in | :dst-out | :src-in | :src-atop | :copy
```

- Applies to subsequent 2D draw ops (`:draw/*`) until changed; resets to `:source-over` at frame start.
- Does not alter v1–v4 defaults or v5's `:state/blend-v5` on 3D meshes.
- Hardware blend states map directly to WebGPU `BlendState` factors on non-sRGB UNORM views (all listed Porter-Duff and linear-factor modes are hardware-supported without shader framebuffer-fetch extensions).

### 3.6 Backdrop Blur (`:backdrop/blur`)

For translucent glass / frosted UI panels that blur already-painted content behind them:

```clojure
{:op/kind :backdrop/blur
 :rect [16.0 16.0 320.0 200.0]         ; region in current 2D transform space
 :radii [16.0 16.0 16.0 16.0]          ; optional rounded mask
 :radius 12.0                          ; positive finite blur radius in screen pixels
 :tint [1.0 1.0 1.0 0.15]}             ; optional tint composited over blurred result
```

- **Lowering contract:** Preserves ordered pass segments (no hidden dependency graph). The renderer closes the active render pass (`store :store`), copies the resolved screen-space bounding box of `:rect` (clamped to target bounds) into an internal ping-pong target, runs two fixed separable blur passes (horizontal + vertical, downsampled when `radius > 8`), resumes the prior target (`load :load`), and composites the blurred result through the `:radii` / active clip mask with optional `:tint`.
- Requires the active target to support `COPY_SRC` (always true for offscreen `:rgba8`/`:rgba16f` targets; when targeting the swapchain directly, the terminal either uses a `COPY_SRC`-capable swapchain or renders the frame through an internal presentation target).

---

## 4. G3 — Non-Rectangular & Transformed Clipping

V6 adds two new clip ops on the existing LIFO clip stack and lifts the translate-only restriction on `:clip/push-rect`:

1. **`:clip/push-rrect`**:
   ```clojure
   {:op/kind :clip/push-rrect
    :rect [0.0 0.0 200.0 120.0]
    :radii [16.0 16.0 16.0 16.0]}
   ```
2. **`:clip/push-path`**:
   ```clojure
   {:op/kind :clip/push-path
    :segments [[:move-to 0 0] [:line-to 100 0] [:line-to 50 100] [:close]]}
   ```
   Uses v1/v3's non-zero winding rule and `TESSELLATION_TOLERANCE = 0.25` px.
3. **Transformed `:clip/push-rect`**:
   - When the enclosing transform stack is **translate-only** (within `EPSILON = 1.0e-6`), `:clip/push-rect` continues to use the fast hardware `SET_SCISSOR` (`0x0004`) path unchanged.
   - When the enclosing transform stack includes **rotation, scale, or shear** (any valid 2D affine matrix), `:clip/push-rect` is no longer rejected; it lowers to a 4-vertex transformed clip identical to a 4-vertex `:clip/push-path`.
4. **Realization strategy:**
   - Single active `:clip/push-rrect` inside an SDF-capable 2D draw may be evaluated analytically in the fragment shader (zero stencil passes).
   - Arbitrary nested `:clip/push-path`, rotated clips, or mixed 3D+2D non-rectangular clips use an **8-bit stencil attachment** (`Depth24PlusStencil8` on the pass) with standard increment-on-push / decrement-on-pop reference testing (`stencil_ref == depth`). Nesting depth is bounded to `<= 255` active stencil clips; exceeding 255 is a validation/lowering error.
   - All three clip ops pop with the existing `:clip/pop`.

---

## 5. G4 — Affine & 3D-Projected Hit Geometry (`:meta/region` v6)

V1–v4 restrict `:meta/region` to a 2D `:rect` under translate-only ancestry. V6 extends `:meta/region` so transformed 2D HUDs, radial menus, and diegetic 3D UI integrate seamlessly with `dao.gui.event`:

```clojure
;; 1. Transformed 2D rect (now valid under ANY 2D affine transform — scale, rotate, shear)
{:op/kind :meta/region
 :rect [0.0 0.0 120.0 40.0]
 :op/meta {:node-id ::rotated-button :interactive-events #{:tap}}}

;; 2. Explicit 2D convex/simple polygon or quad in current 2D transform space
{:op/kind :meta/region
 :quad [[0.0 0.0] [120.0 0.0] [100.0 40.0] [20.0 40.0]]
 :op/meta {:node-id ::skewed-hud-tab :interactive-events #{:tap}}}

;; 3. 3D-projected diegetic UI region (projected through active :camera3d/set × model stack)
{:op/kind :meta/region
 :region/space :world-3d
 :quad3d [[-1.0 -0.5 0.0] [1.0 -0.5 0.0] [1.0 0.5 0.0] [-1.0 0.5 0.0]]
 :op/meta {:node-id ::diegetic-terminal :interactive-events #{:tap}}}
```

### Presented Geometry Resolution
- **Translate-only `:rect`:** Emits the exact v1/v2 axis-aligned `{:bounds {:x :y :width :height}}` shape (100% backward-compatible).
- **General 2D affine `:rect` or `:quad`:** The terminal resolves the 4 corners into screen-space logical y-up coordinates and emits `{:quad [[x0 y0] [x1 y1] [x2 y2] [x3 y3]] :inv-affine [a b c d tx ty] :bounds <aabb>}` (clipped against active scissor/clip bounds). `dao.gui.event` tests AABB first, then exact point-in-quad / local-space `[0, w) × [0, h)` via `:inv-affine`.
- **`:region/space :world-3d`:** Requires an active `:camera3d/set`. The terminal projects `:quad3d` through `MVP = camera × stack_top`, performs near-plane clipping (`z_c >= 0`), perspective divide, and active `:viewport` mapping, emitting the resulting screen-space `:quad` and homography (so `dao.gui.event` can map 2D screen taps into exact local `[u v]` coordinates on a 3D surface). Behind-camera quads emit no presented region.

---

## 6. G5 — Scoped Sub-Viewports (`:viewport/push` / `:viewport/pop`)

V2 renders all `:draw3d/*` ops to the full active target dimensions. V6 introduces a LIFO viewport stack:

```clojure
{:op/kind :viewport/push
 :rect [260.0 40.0 800.0 520.0]}       ; [x y w h] in current 2D transform space (translate-only)
;; ... :camera3d/set and :draw3d/* ops now map NDC [-1,1]×[-1,1] into [260, 40, 800, 520] ...
{:op/kind :viewport/pop}
```

### Semantics
- **3D mapping:** While a viewport is active, `:draw3d/*` NDC coordinates map into `[vx, vy, vw, vh]` (and `:camera3d/aspect`, when omitted on `:camera3d/set`, defaults to `vw / vh`).
- **Automatic scissor intersection:** The effective scissor rect is intersected with `[vx, vy, vw, vh]` so widened 3D lines or triangles cannot bleed outside the sub-viewport panel.
- **Zero new wire opcodes:** Maps directly to `SET_VIEWPORT` (`0x0003`) + `SET_SCISSOR` (`0x0004`) already implemented in `dao.postgraphics.binary` and `native/jolt-wgpu`.
- **Stack discipline:** Unmatched `:viewport/pop`, non-empty viewport stack at frame end, or non-positive `w`/`h` rejects with `:validation-failure`. Pushing a `:target/push` saves and resets the viewport stack to the new target's full bounds until `:target/pop`.

---

## 7. ABI & Pipeline Impact (`native/jolt-wgpu`)

**Zero new C ABI symbols are required.** The 18-symbol `jolt-wgpu` C ABI (`dao.postgraphics.wgpu.md` §4.2) remains unchanged.

V6 adds four portable WGSL shader pipelines (authored in `dao.postgraphics.wgsl`, selected via `cfg`):
- `GLYPH_MSDF_2D` — MSDF/SDF distance-field text sampling with `fwidth` analytical AA.
- `RRECT_SDF_2D` — analytic rounded-rectangle fill/stroke + 16-stop linear/radial/conic gradients + optional analytic rrect clip.
- `BOX_SHADOW_2D` — analytic Gaussian rounded-box drop/inner shadow.
- `STENCIL_CLIP_2D` — color-write-disabled stencil increment/decrement pass for `:clip/push-path` and rotated clips.
- *(Backdrop blur reuses `v5`'s separable blur kernel or a minimal 2-pass blur shader.)*

**Explicit wire additions over `wgpu.md` r4 (`layout_version = 1`):**
1. **Texture format code `6 = DEPTH24_PLUS_STENCIL8`** (extending r4 §4.3's `1..5` enum) for passes using `STENCIL_CLIP_2D`, with matching `cfg` `depth_attachment = 2` (depth+stencil) and `capabilities` row `6`.
2. **`COPY_TEXTURE` (`0x0015`) command record** (outside render/compute passes, matching `v5` `cmd v2`'s `CLEAR_BUFFER` placement rule) copying a clamped `[src-x src-y w h]` sub-rect between compatible texture views for `:backdrop/blur`.

Both wire additions slot cleanly into `v5`'s `layout_version = 2` container (`cfg v2` + `cmd v2`, commissioned as `v5-1`), or into a minimal container bump if v6 lands before `v5` PBR/compute.

---

## 8. Failure Semantics (v6 additions)

A v6 frame rejects with `:validation-failure` when:
- `:draw/glyph-run` has an unknown `:glyph/mode`, missing/non-positive `:glyph/px-range` under `:msdf`, or unresolvable `:glyph/atlas`.
- A `:paint/*` map has an unknown `:paint/kind`, fewer than 2 or more than 16 `:stops`, non-monotonic or out-of-`[0, 1]` stop offsets, or invalid stop colors.
- `:draw/rrect` or `:clip/push-rrect` has non-positive `:rect` dimensions or negative `:radii`.
- `:draw/box-shadow` has negative `:blur-radius` or non-finite `:offset` / `:spread`.
- `:draw/image` with `:image/fit :nine-slice` is missing `:image/insets`, has negative insets, or insets exceeding source image dimensions.
- `:state/blend-2d` specifies an unknown `:mode`.
- `:backdrop/blur` has non-positive `:radius` or occurs while a `:depth`-only target is active.
- `:viewport/push` has non-positive dimensions, non-translate-only ancestry, or an unbalanced `:viewport/push` / `:viewport/pop` stack.
- Active stencil clip nesting exceeds `255`.
- `:meta/region` with `:region/space :world-3d` appears before any `:camera3d/set` or has malformed `:quad3d`.

---

## 9. Slice Plan & Falsifiable Acceptance Gates

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **v6-1** | `:viewport/push`/`:viewport/pop` + affine/3D `:meta/region` (`lowering.cljc`, `wgpu_renderer.cljc`, `gui-adapter`) | Two side-by-side 3D viewports in one frame render distinct aspect ratios with zero bleed across the seam (CPU oracle + headless readback ±1/255). Rotated 45° `:meta/region` and perspective-projected `:quad3d` hit-test accurately at corners/interior/exterior within `1e-4` in `dao.gui.event`. |
| **v6-2** | `:draw/glyph-run` (`:coverage`, `:msdf`, `:rgba`) | MSDF glyph run scaled 0.5×, 1×, and 4× and rotated 30° renders crisp edges (no blocky texel artifacts; edge width ~1 px) and matches independent CPU SDF reference within ±3/255. Color-emoji `:rgba` run preserves per-texel RGB. |
| **v6-3** | `:draw/rrect`, `:draw/box-shadow`, `:paint/*` gradients, nine-slice/tiled `:draw/image`, `:state/blend-2d` | Rounded-rect interior/border/AA corners match closed-form SDF oracle within ±2/255; box shadow symmetry and falloff match analytical Gaussian reference within ±3/255; linear/radial/conic gradients match CPU stop interpolation within ±2/255; nine-slice corners stay 1:1 under 3× stretch; all 9 blend modes pass golden pixel fixtures. |
| **v6-4** | `:clip/push-rrect`, `:clip/push-path`, transformed `:clip/push-rect` (stencil/SDF) | Nested concave path clip + rotated rect clip + 3D mesh inside circular clip match CPU oracle within ±2/255; popping clips restores outer mask cleanly; depth > 255 rejects explicitly. |
| **v6-5** | `:backdrop/blur` + integrated UI-over-3D demo | Translucent rounded glass panel over a live 3D scene blurs underlying pixels without leaking outside `:radii`, preserves ordered pass segments, and runs within frame budget on macOS/Linux/iOS/Android/WebGPU. |
