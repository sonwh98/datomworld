# Design: `dao.postgraphics.w3` — 2D Path Tessellation & Glyph-Atlas Text on `jolt-wgpu`

Status: **design/plan — r5** (2026-11-29), revised to resolve round-1 findings (`B1`–`B6`, `M1`–`M9`), round-2 sub-pixel/thin-region & gate-falsifiability findings (`N1`–`N5` + `G5` replay-wiring ledger), round-3 convex-corner 2D coverage (`C1` + `L1`–`L7`, `collab/dao-postgraphics/c1.txt`), and the round-4 non-$90^\circ$ convex-corner coverage blocker (`C2`, `collab/dao-postgraphics/1795936300000-reviewer-w3design-review-deepseek-r4-flip.txt`). Slice W3 design for `dao.postgraphics.wgpu` (`r4` §9 row W3 + §1.2 W3/W4 2D scope ledger below), realizing the `dao.postgraphics` v1 2D vocabulary (`:draw/path`, `:draw/text`, `:draw/fill-rect`, `:draw/stroke-rect`, `:draw/fill-circle`, `:draw/stroke-circle`, `:draw/image`) and the v3 precision contract (`TESSELLATION_TOLERANCE = 0.25` px, non-zero winding with self-intersections, bevel joins, butt caps, analytical-AA coverage, `:image/fit` modes, and `:start` / `:center` / `:end` baseline text alignment) against the merged native stack (`native/jolt-wgpu`, `dao.postgraphics.binary`, `dao.postgraphics.lowering`, `dao.postgraphics.wgpu-renderer`, `dao.postgraphics.wgpu`).

Authorities:
- [dao.postgraphics.wgpu.md](./dao.postgraphics.wgpu.md) (`r4`): §1.1–§1.2 (100% of lowering, tessellation, and glyph packing in portable `.cljc`; Test 2 boundary), §2.1-1 (W3 prerequisite: retire `count * 0.6` advance heuristic), §5 (`cfg`/`cmd`/descriptor binary layouts), §6 (`Packed12F` 48-byte vertex contract, `FILL_2D` and `IMAGE_2D` pipelines, non-sRGB UNORM source-over blending), §7 (namespaces and `:f32-bits` seam), §9 (W3 gate row), §10.1–§10.2 (embedded monospace font and performance budget).
- [dao.postgraphics.v3.md](./dao.postgraphics.v3.md): `EPSILON = 1.0e-6` policy, screen-pixel `:font-size` (EM box height, unscaled/unrotated by 2D transform), alphabetic baseline origin, `:start` / `:center` / `:end` horizontal alignment, `1.2 × font-size` line height, System Monospace metric-parity fallback, `:image/fit` (`:fill` / `:contain` / `:cover` / `:none`) and bilinear `CLAMP_TO_EDGE` sampling, `TESSELLATION_TOLERANCE = 0.25` screen pixels, non-zero winding for self-intersecting paths, butt caps, bevel joins, and fill-before-stroke composition.
- [dao.postgraphics.md](./dao.postgraphics.md): v1 2D op vocabulary, Cartesian y-up coordinates, VM default colors (`[1.0 1.0 1.0 1.0]`), straight-alpha sRGB source-over blending, constant screen-pixel `:stroke-width`, `:image/placeholder`, and analytical-coverage anti-aliasing.
- Merged implementation baseline (`origin/master` @ `5216f1d2`):
  - `src/cljc/dao/postgraphics/lowering.cljc`
  - `src/cljc/dao/postgraphics/binary.cljc`
  - `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
  - `src/cljc/dao/postgraphics/mock_wgpu.cljc`
  - `src/cljc/dao/postgraphics/packing.cljc`
  - `src/cljc/dao/postgraphics/raster.cljc`
  - `src/cljc/dao/host/text.cljc` + `src/jolt/dao/host/text.jolt`
  - `src/jolt/dao/postgraphics/wgpu.jolt`
  - `native/jolt-wgpu/src/{lib.rs,context.rs,replay.rs,surface.rs,events.rs}`
  - `demo/postgraphics_mac.jolt`

---

## 1. Architectural Summary & Grounding in the Merged Stack

In the merged W1/W2 stack (`origin/master` @ `5216f1d2`):
- `dao.postgraphics.wgpu-renderer` (`wgpu_renderer.cljc:77–106`) admits only `:draw/fill-rect` (with a non-normative `[0 0 0 1]` fallback color at `:81` and a hardcoded pipeline cache key `[color-format (:surface-format s) 1 0 0]` at `:51`), rejecting all other 2D draw kinds with `:unsupported-op`.
- `dao.postgraphics.lowering` (`lowering.cljc:689–709`) estimates `:draw/text` width using the placeholder heuristic `(* (count (:text op)) font-size 0.6)` at `:693` and defaults text `:color` to `[0 0 0 1]` at `:706` instead of v1's `[1.0 1.0 1.0 1.0]`.
- `native/jolt-wgpu/src/context.rs:558` initializes `wgpu::VertexState.buffers` to `&[]` (sufficient for W0a/W2's `@builtin(vertex_index)` probe shaders, but missing the 48-byte `Packed12F` vertex buffer layout when a shader declares `@location(0..3)` vertex inputs).
- `src/jolt/dao/postgraphics/wgpu.jolt` provides the 18 `defcfn` FFI bindings and thin copy-in helpers (`pipeline!` at `:89–92` concatenates a 16-byte `cfg` with a **caller-supplied** `wgsl` string argument; `demo/postgraphics_mac.jolt:9–15,34,81` passes an inline WGSL string and calls the FFI wrappers directly without an effect interpreter).

Slice W3 closes these gaps while strictly preserving the 18-symbol C ABI (`layout_version = 1`) and the wire grammar of `dao.postgraphics.binary`:

1. **100% pure `.cljc` tessellation, image fitting, and glyph-quad generation (Test 2).** All Bézier flattening, non-zero-winding polygon triangulation, screen-pixel stroke expansion, analytical-AA fringe generation, `:draw/image` fit/UV quad construction, and embedded glyph-atlas decompression/layout execute synchronously in portable `.cljc` (`dao.postgraphics.path` and `dao.postgraphics.font`), emitting standard 48-byte `Packed12F` vertex buffers (`[pos.x pos.y pos.z  uv.u uv.v  normal.x normal.y normal.z  color.r color.g color.b color.a]`). No tessellation or font-shaping code enters `native/jolt-wgpu`.
2. **Target-local screen-pixel coordinate lowering for 2D geometry.** Because v1 and v3 define `TESSELLATION_TOLERANCE = 0.25`, `:stroke-width`, `:font-size`, and analytical-AA coverage in **screen pixels** (after the 2D affine transform $M$ and active target viewport mapping), `dao.postgraphics.path` and `dao.postgraphics.font` transform path/shape vertices and text baseline anchors by the draw's 2D affine `:model-m` into **y-up target-local pixel coordinates** $[0, W] \times [0, H]$ prior to curve subdivision, stroke offset, and AA fringe extrusion. The draw's 192-byte uniform block then binds `model = I_4` (`math/identity-mat4`) and `mvp = P_{\text{ortho}}(W, H)`, guaranteeing isotropic screen-pixel stroke width, $0.25\text{-px}$ curve/ellipse flatness, and $1.0\text{-px}$ analytical-AA feathering even under anisotropic scale or shear transforms.
3. **Zero wire-format churn (`cfg` stays 16 bytes; kinds `0` and `1`; `cmd` opcodes `0x0001..0x000C`).** Path fills, path strokes, rectangles, and circles emit triangle lists into pipeline kind `0` (`FILL_2D`). Glyph-atlas text quads and `:draw/image` quads emit textured triangle lists into pipeline kind `1` (`IMAGE_2D`). `:wgpu/create-pipeline` effects continue to carry a **16-byte** `:cfg-bytes` payload (`binary/decode-cfg` in `binary.cljc:126` and `mock_wgpu.cljc:107` remain unchanged); the native handler in `src/jolt/dao/postgraphics/wgpu.jolt` decodes the 16-byte `cfg`, resolves the canonical WGSL source via `dao.postgraphics.wgsl/shader-for-cfg`, and passes both to `wgpu/pipeline!` (choice **(b)**, §4.2).
4. **Analytical AA via per-vertex straight-alpha modulation.** Under v1/v3's straight-alpha sRGB source-over formula and `r4` §6.2's blend state (`wgpu::BlendState::ALPHA_BLENDING`: color `{SrcAlpha, OneMinusSrcAlpha}`, alpha `{One, OneMinusSrcAlpha}` on non-sRGB `RGBA8_UNORM` / `BGRA8_UNORM` views), modulating `vertex.color.a = src.a * coverage` across a $1.0\text{-px}$ outer feather skirt yields the exact 1D box-filter coverage along straight interior edges and a bounded piecewise-linear approximation at corners, joins, and caps governed by Gate G3's pixel-error contract (§5.3, §6).

### 1.1 Namespace Map (W3 Additions & Amendments)

| Namespace / File | Path | Status | Role in W3 |
|---|---|---|---|
| `dao.postgraphics.path` | `src/cljc/dao/postgraphics/path.cljc` | **new** | Pure `.cljc` 2D path flattening (`0.25 px`), sweep-line non-zero-winding triangulation, morphological-erosion AA core inset + $1.0\text{-px}$ fringe extrusion, stroke expansion (`:bevel`/`:miter`/`:round` joins, `:butt`/`:square`/`:round` caps, box-filter sub-pixel trapezoid), and `Packed12F` emission for `:draw/path`, `:draw/fill-rect`, `:draw/stroke-rect`, `:draw/fill-circle`, `:draw/stroke-circle`, `:draw/image`. |
| `dao.postgraphics.font` | `src/cljc/dao/postgraphics/font.cljc` | **new** | Pure `.cljc` embedded 96-glyph monospace coverage atlas (`256 × 256` `RGBA8_UNORM`), per-codepoint metrics over `dao.host.text/code-points`, `measure-text-advance`, `:start`/`:center`/`:end` alignment layout, and screen-space `Packed12F` glyph-quad emission. |
| `dao.postgraphics.wgsl` | `src/cljc/dao/postgraphics/wgsl.cljc` | **new** | Canonical portable WGSL shader sources for `FILL_2D` (kind `0`) and `IMAGE_2D` / `TEXT_2D` (kind `1`), plus `(shader-for-cfg decoded-cfg)`. |
| `dao.postgraphics.lowering` | `src/cljc/dao/postgraphics/lowering.cljc` | **amend** | Replace `(* (count (:text op)) font-size 0.6)` at `lowering.cljc:693` with `(font/measure-text-advance (:text op) font-size (:font-family op))` (`r4` §2.1-1 W3 prerequisite); reconcile default text/fill/stroke colors to v1's `[1.0 1.0 1.0 1.0]`; strictly validate `:draw/path` segment grammar and `:stroke-width`. |
| `dao.postgraphics.wgpu-renderer` | `src/cljc/dao/postgraphics/wgpu_renderer.cljc` | **amend** | Dispatch all v1 2D draw kinds + `:draw/text` in `draw-records`; include pipeline `kind` in `:pipeline-ids` cache key; lazily mint and cache the per-epoch font atlas texture/view/sampler, 1×1 white placeholder texture, and static `:draw/image` textures; memoize static 2D vertex buffers. |
| `dao.postgraphics.mock-wgpu` | `src/cljc/dao/postgraphics/mock_wgpu.cljc` | **amend** | Enforce `@group(1)` texture view + sampler binding presence when `:draw` / `:draw-indexed` executes on pipeline kind `1`. |
| `dao.postgraphics.wgpu` | `src/jolt/dao/postgraphics/wgpu.jolt` | **amend** | Add `execute-effect!` / `run-effects!` effect interpreter mapping `:wgpu/*` effects from `wgpu-renderer` to the 18 FFI bindings and resolving `:wgpu/create-pipeline` WGSL via `dao.postgraphics.wgsl/shader-for-cfg`. |
| `dao.postgraphics.raster` | `src/cljc/dao/postgraphics/raster.cljc` | **amend** | Add `render-2d!` software triangle + texture-sample sink over `Packed12F` vertices to serve as the deterministic CPU pixel oracle for W3 acceptance fixtures. |

### 1.2 Orchestrator & Architecture Scope Ledger (W3 vs. W4 Split)

- **`r4` §9 W3 / W4 Scope Split Decision**: In `docs/design/dao.postgraphics.wgpu.md:596–598` (`r4` §9), row W3 was summarized as *"fonts & text"* while row W4 grouped *"the six pipelines against the corrected CPU oracle"*. Per the W3 architectural commission (`collab/dao-postgraphics/1795935000000-architect-w3-design-jupiter.prompt.md`), **W3 owns the complete v1/v3 2D rendering surface**—pipeline kind `0` (`FILL_2D`: `:draw/path`, `:draw/fill-rect`, `:draw/stroke-rect`, `:draw/fill-circle`, `:draw/stroke-circle`) and pipeline kind `1` (`IMAGE_2D`: `:draw/text` and `:draw/image`), including the 2D CPU raster oracle (`raster/render-2d!`). **W4 owns the 3D v2/v4 pipelines and offscreen target features**—pipeline kinds `2..6` (`MESH_LIT`, `MESH_UNLIT`, `WIDE_LINE_3D`, `DEPTH_ONLY`, `DOWNSAMPLE`), `:target/mipmap` downsampling passes, HDR float targets (`:rgba16f` / `:rgba32f`), depth-texture sampling, and 3D `raster/render-3d!` oracle parity. An additive wording update to `dao.postgraphics.wgpu.md` §9 reflecting this 2D (W3) vs. 3D/target (W4) partition is ledgered for the post-W3 doc sync.

---

## 2. 2D Path & Shape Tessellation (`dao.postgraphics.path`)

### 2.1 Segment Vocabulary, Strict Validation & Coordinate Space

Per `dao.postgraphics.md` (§`:draw/path`, §Base Value Conventions) and `dao.postgraphics.v3.md` (§Path Stroke Conventions):
- Required fields on `:draw/path`: `:op/kind :draw/path`, `:segments [...]`.
- Optional fields: `:fill [r g b a]`, `:stroke [r g b a]`, `:stroke-width w` (default `1.0`).
- **Default Color Reconciliation (v1 §Base Value Conventions, `dao.postgraphics.md:390–396`)**:
  - For `:draw/fill-rect`, `:draw/stroke-rect`, `:draw/fill-circle`, and `:draw/stroke-circle`, omitted `:color` defaults to **`[1.0 1.0 1.0 1.0]`** (opaque white), reconciling `wgpu_renderer.cljc:81`'s temporary `[0 0 0 1]` placeholder. Omitted `:stroke-width` on `:draw/stroke-rect` and `:draw/stroke-circle` defaults to `1.0`.
  - For `:draw/path`, `:fill` and `:stroke` are optional sub-operation enables (`dao.postgraphics.md:783–786`): if `:fill` is omitted, no fill is drawn; if `:stroke` is omitted, no stroke is drawn.
- **Unconditional Validation Before No-Op Elision (`lowering/validate-2d!`)**:
  Validation executes **unconditionally** on every `:draw/path` op before any no-op elision. A path with malformed `:segments`, invalid `:fill` / `:stroke` color, or negative `:stroke-width` is always rejected with `:validation-failure`, even if both `:fill` and `:stroke` are omitted or `:stroke-width` is `0.0`:
  1. `:stroke-width`, when present, must satisfy `(and (v/finite-number? sw) (>= sw 0.0))`.
  2. `:segments` must be a vector where every element matches one of the five canonical command shapes with finite numeric coordinates (`v/finite-number?`):
     - `[:move-to x y]` (arity 3) — opens a new open subpath at `(x, y)`.
     - `[:line-to x y]` (arity 3) — requires an currently open subpath.
     - `[:quad-to cx cy x y]` (arity 5) — requires an currently open subpath.
     - `[:cubic-to cx1 cy1 cx2 cy2 x y]` (arity 7) — requires an currently open subpath.
     - `[:close]` (arity 1) — requires a currently open subpath, marks it closed, and **closes the active subpath state**.
  3. **Post-`[:close]` Grammar Rule**: Any contour-drawing command (`:line-to`, `:quad-to`, `:cubic-to`, or a second `:close`) occurring at the start of `:segments` **or immediately after `[:close]` without an intervening `[:move-to x y]`** is rejected at validation time with `:validation-failure`. Every subpath must begin with an explicit `[:move-to x y]`.
  4. Only after `validate-2d!` succeeds does the renderer treat a `:draw/path` with empty `:segments []`, or with neither `:fill` nor `:stroke` (or no `:fill` and `:stroke-width 0.0`), as a valid no-op emitting zero GPU draw commands.

**Pre-flattening affine transform to target-local pixel space:**
Given the lowered draw's 16-element column-major `:model-m` (validated as 2D-affine by `math/matrix4-affine?` within `EPSILON = 1.0e-6`), let $A = \text{matrix4->affine}(\text{model-m})$:

$$\begin{bmatrix} x' \\ y' \end{bmatrix} = \begin{bmatrix} m_{00} & m_{01} \\ m_{10} & m_{11} \end{bmatrix} \begin{bmatrix} x \\ y \end{bmatrix} + \begin{bmatrix} t_x \\ t_y \end{bmatrix}$$

Every control point $(x, y)$ in `:segments` is transformed by `math/transform-point` into target-local y-up pixel coordinates $(x', y')$ **before** flattening, triangulation, or stroke expansion. Consequently, all tolerances (`TESSELLATION_TOLERANCE = 0.25`) and stroke widths (`:stroke-width`) operate directly in target screen pixels.

### 2.2 Bézier Flattening (`TESSELLATION_TOLERANCE = 0.25` px) & Grid-Snap Coalescing

V3 fixes curve tessellation tolerance to:

```clojure
(def ^:const TESSELLATION_TOLERANCE 0.25) ; screen pixels (v3 §Curve Tessellation)
(def ^:const MAX_SUBDIV_DEPTH 16)         ; hard cap: at most 2^16 = 65536 segments/curve
(def ^:const GRID_SCALE 65536.0)          ; 2^-16 px sub-pixel snap lattice (≈ 1.526e-5 px)
```

Curves are recursively subdivided at parameter midpoint $t = 0.5$ via de Casteljau's algorithm until the maximum deviation from the chord $P_0 P_1$ in screen pixels is $\le 0.25$:

1. **Quadratic Bézier** `[:quad-to cx cy x1 y1]` from $P_0 = (x_0, y_0)$ with control point $C = (c_x, c_y)$ and endpoint $P_1 = (x_1, y_1)$:
   - Exact midpoint deviation from chord midpoint $M_{\text{chord}} = \frac{1}{2}(P_0 + P_1)$:
     $$d_{\text{quad}}(P_0, C, P_1) = \frac{1}{2}\sqrt{\left(c_x - \frac{x_0 + x_1}{2}\right)^2 + \left(c_y - \frac{y_0 + y_1}{2}\right)^2} \le 0.25$$
   - When $d_{\text{quad}} > 0.25$ and $\text{depth} < 16$, subdivide at $t = 0.5$:
     $$Q_{01} = \frac{P_0 + C}{2}, \quad Q_{12} = \frac{C + P_1}{2}, \quad M = \frac{Q_{01} + Q_{12}}{2}$$
     and recurse on $(P_0, Q_{01}, M)$ then $(M, Q_{12}, P_1)$.

2. **Cubic Bézier** `[:cubic-to c1x c1y c2x c2y x1 y1]` from $P_0$ with control points $C_1, C_2$ and endpoint $P_1$:
   - Convex-hull trisection deviation bound (capturing both perpendicular bulge and collinear S-curve overshoot):
     $$d_{\text{cubic}}(P_0, C_1, C_2, P_1) = \frac{3}{4} \max\left(\left\|C_1 - \frac{2 P_0 + P_1}{3}\right\|, \; \left\|C_2 - \frac{P_0 + 2 P_1}{3}\right\|\right) \le 0.25$$
   - When $d_{\text{cubic}} \le 0.25$ or $\text{depth} = 16$, emit $P_0 \to P_1$; otherwise split at $t = 0.5$ via de Casteljau into $(P_0, A, D, M)$ and $(M, E, C, P_1)$.

3. **Snap-First Subpath Assembly & Degenerate Segment Pruning (Invariant)**:
   - Every emitted flattened vertex $(x, y)$ is **immediately snapped** to the sub-pixel fixed-point lattice $\epsilon_{\text{grid}} = 2^{-16}\text{ px} \approx 1.526 \times 10^{-5}\text{ px}$ ($16{,}384\times$ finer than `TESSELLATION_TOLERANCE = 0.25` px, and $\approx 15.26\times$ coarser than `EPSILON = 1.0e-6`):
     $$\text{snap}(x) = \frac{\lfloor 65536.0 \cdot x + 0.5 \rfloor}{65536.0}$$
   - **Coalescing after snapping**: Consecutive vertices in a subpath are coalesced **after** grid snapping whenever their snapped coordinates are identical (`(and (== x0 x1) (== y0 y1))`) or lie within `EPSILON = 1.0e-6` after snapping. Because snapping precedes coalescing, any two consecutive vertices that round to the same $2^{-16}\text{-px}$ lattice point (or lie within $10^{-6}\text{ px}$ after snapping) collapse to a single vertex immediately and can never survive as a zero-length edge into intersection splitting or normal calculation.
   - For `:fill`, every subpath is implicitly closed (connecting its last snapped vertex to its first snapped vertex if not already equal, and dropping subpaths with fewer than 3 distinct snapped vertices). For `:stroke`, only subpaths terminated by `[:close]` set `:closed? true`; open subpaths retain `:closed? false` (dropping subpaths with fewer than 2 distinct snapped vertices).

### 2.3 Non-Zero-Winding Triangulation & Analytical-AA Core Inset (`dao.postgraphics.path`)

**Decision: Planar Sweep-Line ($y$-monotone trapezoidation with intersection splitting and non-zero winding active-edge classification, followed by monotone-chain triangulation), over standalone Ear-Clipping.**

#### Justification
1. **Normative v3 self-intersection requirement (`dao.postgraphics.v3.md:335–343`)**: V3 mandates that self-intersecting paths fill every region where the topological winding number $W \ne 0$ and never collapse to even-odd. Standalone ear-clipping (`O(n^2)`) operates only on simple polygons and fails on self-intersections or multi-contour hole arrangements without a sweep-line front-end.
2. **Compound paths and nested holes**: Multiple subpaths (outer boundary + holes + nested islands) are classified in a single top-to-bottom sweep by summing directed edge crossings ($\delta_w \in \{+1, -1\}$).
3. **Exterior-boundary extraction & morphological-erosion core inset**: The sweep-line pass identifies exact $W = 0 \leftrightarrow W \ne 0$ transitions, extracting the oriented exterior boundary cycles needed both to extrude the $1.0\text{-px}$ analytical-AA fringe and to inset the solid core without internal self-intersection seams.

#### Algorithm Specification (`triangulate-nonzero` & AA Core Inset)

```mermaid
flowchart LR
  S["Snapped Closed Subpaths"] --> I["Pairwise Intersection Split + Re-Snap & Prune"]
  I --> W["Pass 1: Y-Sweep Winding Filter (W != 0)"]
  W --> B["Oriented Exterior Boundary Loops (CCW outer, CW holes)"]
  B --> P2["Exact -0.5 px / +0.5 px Rails + Pass 2 Sweep (W_in < 0 Erosion)"]
  P2 --> E{"Per-Slab / Region W_in < 0 Present?"}
  E -- "Yes (Thick Region)" --> T1["Eroded Core (cov = 1.0) + Clipped 1.0-px AA Skirt (-0.5 -> +0.5 px)"]
  E -- "No: 1D Thin Strip / Neck" --> T2["B6 Box-Filter Trapezoid (r_core = (1-h)/2 @ cov = h, r_outer = (1+h)/2 @ cov = 0)"]
  E -- "No: 2D Sub-Pixel Island (dx,dy <= 1)" --> T3["2D Sutherland-Hodgman Pixel-Box Clipped Area Quads (cov = Area(Omega cap Box))"]
```

1. **Directed Edge Extraction & Winding Sign Convention**:
   - From the snapped, coalesced closed subpaths, extract non-horizontal directed segments $e = (P_{\text{start}}, P_{\text{end}})$.
   - Assign winding weight:
     $$\delta_w(e) = \begin{cases} +1 & \text{if } y_{\text{start}} < y_{\text{end}} \text{ (upward edge in y-up space)} \\ -1 & \text{if } y_{\text{start}} > y_{\text{end}} \text{ (downward edge in y-up space)} \end{cases}$$
   - Under this convention, sweeping left-to-right across a **clockwise (CW)** contour in y-up coordinates crosses its left edge going upward ($\delta_w = +1$) and its right edge going downward ($\delta_w = -1$), giving interior winding $W = +1$; a **counter-clockwise (CCW)** contour crosses its left edge going downward ($\delta_w = -1$) and its right edge going upward ($\delta_w = +1$), giving interior winding $W = -1$. In both orientations, the interior satisfies $W \ne 0$.
2. **Intersection Splitting & Post-Split Degeneracy Re-Pruning**:
   - Detect pairwise proper intersections between active segments; compute intersection coordinates, **snap them to the same $2^{-16}\text{-px}$ grid**, split the intersecting segments, and **re-prune any zero-length split segment** ($P_{\text{top}} = P_{\text{bot}}$).
   - Coincident overlapping segments (collinear within `EPSILON = 1.0e-6` with identical snapped endpoints) are merged by summing their $\delta_w$ weights (dropping any segment whose summed $\delta_w = 0$).
3. **Pass 1 Sweep — Non-Zero Winding Classification & Oriented Exterior Boundary Extraction**:
   - Sweep distinct snapped vertex $y$-levels in descending order. Between adjacent levels $y_k > y_{k+1}$, sort active edges by midpoint $x(y_{\text{mid}})$ and accumulate $W_j = \sum_{m=0}^{j} \delta_{w,m}$ from left to right:
     - Slab intervals $(e_j, e_{j+1})$ with $W_j \ne 0$ are **filled interior** regions.
     - Active edges $e_j$ where $W_{j-1} = 0$ and $W_j \ne 0$ (left exterior boundary) are oriented **downward** ($y_k \to y_{k+1}$); active edges $e_j$ where $W_{j-1} \ne 0$ and $W_j = 0$ (right exterior boundary) are oriented **upward** ($y_{k+1} \to y_k$). Internal edges ($W_{j-1} \ne 0$ and $W_j \ne 0$) are discarded from the boundary graph.
     - Connecting horizontal slab transitions where $W$ flips between $0$ and $\ne 0$ stitches the exterior edges into closed, canonically oriented **exterior boundary loops** $\mathcal{B} = \{L_1, \dots, L_m\}$ where the filled interior ($W \ne 0$) always lies to the **left** of every directed boundary edge $P_i \to P_{i+1}$ (i.e., outer boundary loops are CCW with signed area $A_k > 0$; interior hole boundary loops are CW with signed area $A_k < 0$).
4. **Analytical-AA Core Inset, Exact $-0.5\text{-px}$ Fringe Rails & Local Thin-Region Fallback (Resolving B3, N1, N2, N3, N4)**:
   For each oriented boundary edge $e_i = P_i \to P_{i+1}$ of length $L_i = \|P_{i+1} - P_i\| > 0$ and unit tangent $\hat{t}_i = (t_{x,i}, t_{y,i})$, the unit inward normal is $\hat{n}_{\text{in},i} = (-t_{y,i}, t_{x,i})$ and the unit outward normal is $\hat{n}_{\text{out},i} = (t_{y,i}, -t_{x,i})$.
   - **Step 4a — Exact Symmetric $\pm 0.5\text{-px}$ Offset Rails (No Short-Edge Clamp on Fringe Rails — Resolving N3)**:
     At vertex $P_i$ between incoming edge $e_{i-1}$ and outgoing edge $e_i$, let the outward unit bisector be $\hat{m}_i = \text{normalize}(\hat{n}_{\text{out},i-1} + \hat{n}_{\text{out},i})$ (or $\hat{n}_{\text{out},i}$ if opposite) and the miter factor be $\mu_i = \frac{1}{\max(\text{EPSILON}, \; \hat{m}_i \cdot \hat{n}_{\text{out},i})}$.
     Both the inward $-0.5\text{-px}$ offset loop $L_{k,\text{in}}$ and outward $+0.5\text{-px}$ offset loop $L_{k,\text{out}}$ use the **exact** perpendicular distance $0.5\text{ px}$ from every edge $e_i$, without any edge-length clamp:
     $$P_{i,\text{in}} = P_i - (0.5 \cdot \mu_i) \hat{m}_i, \quad P_{i,\text{out}} = P_i + (0.5 \cdot \mu_i) \hat{m}_i$$
     (When $\mu_i > 2.0$ at an acute corner, emit a 2-vertex bevel on the outer/inner rail whose endpoints still lie at exact perpendicular offset $\pm 0.5\text{ px}$ from $e_{i-1}$ and $e_i$.)
     Because the inner fringe rail $P_{i,\text{in}} \to P_{i+1,\text{in}}$ always sits at signed perpendicular distance $d = -0.5\text{ px}$ from $e_i$ and the outer fringe rail $P_{i,\text{out}} \to P_{i+1,\text{out}}$ sits at $d = +0.5\text{ px}$ regardless of segment length $L_i$ (even when $L_i = 0.5\text{ px}$ or $0.25\text{ px}$ on a flattened Bézier curve), linear interpolation across the fringe gives $\text{cov}(d) = 0.5 - d$ and guarantees **exact $\text{cov}(0) = 0.5$ on the geometric edge**. Self-crossings of the inward rail $\{P_{i,\text{in}}\}$ at short segments or concave corners are resolved by Pass 2 sweep-line clipping below, never by moving the fringe's inner offset away from $d = -0.5\text{ px}$.
   - **Step 4b — Pass 2 Morphological Erosion & Local Core-Emptiness Trigger (Resolving N2 & N4)**:
     Run Pass 2 sweep-line decomposition over the inward $-0.5\text{-px}$ offset loops $\{L_{k,\text{in}}\}$ (where CCW outer loops carry $\delta_w = -1$ on left downward edges and $+1$ on right upward edges) jointly with the Pass 1 filled intervals ($W \ne 0$).
     - The trigger between normal fill and thin/sub-pixel fallback is **strictly the local presence or emptiness of the Pass 2 eroded core ($W_{\text{in}} < 0$) within each sweep slab / sub-region**—never the global hydraulic ratio $2 A_{\text{net}} / U$:
       - For example, a `1.5 × 1.5` px square (`[31.75, 33.25]^2` centered at $(32.5, 32.5)$) has hydraulic ratio $2A/U = 0.75 < 1$, **but** its Pass 2 eroded core ($W_{\text{in}} = -1 < 0$) is the **non-empty** $0.5 \times 0.5$ square $[32.25, 32.75]^2$; it therefore takes **Case 1** below and its center pixel $(32.5, 32.5)$ receives exact coverage `1.0`!
       - Conversely, a dumbbell with two $10 \times 10\text{ px}$ pads connected by a $0.4\text{-px}$ thin neck has a non-empty Pass 2 core ($W_{\text{in}} < 0$) inside both pads (**Case 1** locally in the pads) and an empty Pass 2 core ($W_{\text{in}} \ge 0$) across the neck slabs (**Case 2a** locally in the neck).
     - **Case 1 — Locally Thick Region ($W_{\text{in}} < 0$ Eroded Core Present: Perpendicular Edge Rectangles + $K_c \times K_c$ Convex-Corner Piecewise-Linear Triangle Patches — Resolving C1, C2, L5, L6)**:
       In every slab interval where $W_{\text{in}} < 0$ is present, triangulate the $W_{\text{in}} < 0$ eroded core polygon with full coverage `cov = 1.0`.
       Wait: a naïve per-edge 1D mitered fringe quad `(P_{i,in}, P_{i,out}, P_{i+1,out}, P_{i+1,in})` fails at convex corners (**Blocker C1**): along the $45^\circ$ miter diagonal of a $90^\circ$ corner, a single 1D linear triangle interpolates $\alpha(u, u) = u = 0.25$ at $(u, v) = (0.25, 0.25)$ instead of the true 2D box-filter area product $\alpha_{\text{2D}}(u, v) = u \cdot v = 0.0625$ (a $48/255$ error per corner that breaks the $1.5 \times 1.5$ square $3 \times 3$ sum). Moreover, extruding unclipped Pass 1 short edges adjacent to a sharp turn can twist when the miter overshoot exceeds the short edge length (**Ledger L5**), and at non-$90^\circ$ convex corners (such as a $45^\circ$ acute corner, **Blocker C2**), the ungeneralized $90^\circ$ product $u \cdot v$ evaluates to $0.25$ at $(0.5, 0.5)$ instead of the exact $45^\circ$ wedge area $\frac{1}{8}\tan 45^\circ = 0.125$ ($32/255$ error) while the eroded core vertex $Q_j$ recedes from the true Pass 1 apex $P_j$ by $0.5\cot(\theta_j / 2)$ along each edge.
       To eliminate all three defects, the outer $1.0\text{-px}$ AA zone is decomposed directly from the **surviving Pass 2 ($W_{\text{in}} < 0$) eroded core boundary loops** $\{Q_0 \to Q_1 \to \dots \to Q_{M-1}\}$ (where every surviving core edge $E_j = Q_j \to Q_{j+1}$ has positive length $\|Q_{j+1} - Q_j\| > 0$, unit tangent $\hat{t}_j$, and unit outward normal $\hat{n}_{\text{out},j}$ because Pass 2 has already clipped away any collapsed short-edge miter overshoot):
       1. **Disjoint Perpendicular 1D Edge Fringe Rectangles**:
          For each surviving eroded core edge $E_j = Q_j \to Q_{j+1}$:
          - At a **convex** core endpoint $Q_j$ ($\hat{t}_{j-1} \times \hat{t}_j > 0$), terminate the edge's 1D fringe perpendicularly along the normal ray $Q_j \to C_{j,2} = Q_j + 1.0 \cdot \hat{n}_{\text{out},j}$ (and at a convex $Q_{j+1}$, along $Q_{j+1} \to C_{j+1,1} = Q_{j+1} + 1.0 \cdot \hat{n}_{\text{out},j}$).
          - At a **concave** core endpoint $Q_j$ ($\hat{t}_{j-1} \times \hat{t}_j < 0$), terminate the outer fringe at the inward-turning miter intersection $Q_j + \mu_j \hat{m}_j$ (clipped against the exterior Pass 1 boundary if $\mu_j > 2.0$).
          - Emit the perpendicular 1D edge quad `(Q_j, C_{j,2}, C_{j+1,1}, Q_{j+1})` with `cov = 1.0` on the inner edge $Q_j \to Q_{j+1}$ (which lies at exact perpendicular offset $d = -0.5\text{ px}$ from the Pass 1 boundary edge) and `cov = 0.0` on the outer edge $C_{j,2} \to C_{j+1,1}$ (at exact offset $d = +0.5\text{ px}$). Because $\|Q_{j+1} - Q_j\| > 0$ on the eroded core, this rectangle never twists or overlaps adjacent edge rectangles (**resolving L5**), and along the entire edge span it gives exact 1D coverage $\text{cov}(d) = 0.5 - d$.
       2. **Explicit 2D Convex-Corner Piecewise-Linear Triangle Patch (`C1`, `C2` & `L6`)**:
          At every **convex** eroded core vertex $Q_j$ with interior corner angle $\theta_j \in (0, \pi)$ ($\sin\theta_j = \hat{n}_{\text{out},j-1} \times \hat{n}_{\text{out},j} > 0$, $\cos\theta_j = -\hat{n}_{\text{out},j-1} \cdot \hat{n}_{\text{out},j}$, outward unit bisector $\hat{b}_j = \frac{\hat{n}_{\text{out},j-1} + \hat{n}_{\text{out},j}}{2\sin(\theta_j / 2)}$), the feet of the perpendiculars from $Q_j$ onto the incoming and outgoing Pass 1 exterior edges are $M_{\text{in}} = Q_j + 0.5\,\hat{n}_{\text{out},j-1}$ and $M_{\text{out}} = Q_j + 0.5\,\hat{n}_{\text{out},j}$, and the tangential distance from $M_{\text{in}}$ / $M_{\text{out}}$ to the Pass 1 corner apex $P_j$ is $0.5\cot(\theta_j / 2)$. Clamping this tangential extension at the v3 miter limit $\ell_j = \min\left(0.5\cot(\theta_j / 2),\; 2.0\right)$ (which is exact $\ell_j = 0.5\cot(\theta_j / 2)$ for all $\theta_j \ge 28.07^\circ$, including $45^\circ$, $60^\circ$, $90^\circ$, $120^\circ$, and $135^\circ$) defines the effective corner apex $P_j^{\text{eff}} = Q_j + \frac{\ell_j}{\cos(\theta_j / 2)}\,\hat{b}_j$ ($= P_j$ for all $\theta_j \ge 28.07^\circ$) and outer zero-coverage tip reach $r_{\text{tip}} = \min\left(\frac{0.5}{\sin(\theta_j / 2)},\; 1.0\right) \ge 0.5 > 0.5\sin(\theta_j / 2)$.
          The disjoint corner sector between the incoming perpendicular cut $Q_j \to M_{\text{in}} \to C_{j,1} = Q_j + \hat{n}_{\text{out},j-1}$ and the outgoing perpendicular cut $Q_j \to M_{\text{out}} \to C_{j,2} = Q_j + \hat{n}_{\text{out},j}$ is partitioned into **four strictly convex macro-quadrants** on $(u, v) \in [0, 1]^2$ defined by the 9 macro-control points $u, v \in \{0, 0.5, 1\}$:
          $$\begin{aligned}
          X(1, 1) &= Q_j, & X(0.5, 1) &= M_{\text{in}} = Q_j + 0.5\,\hat{n}_{\text{out},j-1}, & X(0, 1) &= C_{j,1} = Q_j + \hat{n}_{\text{out},j-1}, \\
          X(1, 0.5) &= M_{\text{out}} = Q_j + 0.5\,\hat{n}_{\text{out},j}, & X(0.5, 0.5) &= P_j^{\text{eff}}, & X(0, 0.5) &= P_j^{\text{eff}} + 0.5\,\hat{n}_{\text{out},j-1}, \\
          X(1, 0) &= C_{j,2} = Q_j + \hat{n}_{\text{out},j}, & X(0.5, 0) &= P_j^{\text{eff}} + 0.5\,\hat{n}_{\text{out},j}, & X(0, 0) &= P_j^{\text{eff}} + r_{\text{tip}}\,\hat{b}_j.
          \end{aligned}$$
          *(For $\theta_j \ge 28.07^\circ$: Quadrant I $[0.5, 1]^2$ is the strictly convex inner right-kite $(Q_j, M_{\text{in}}, P_j, M_{\text{out}})$ covering the polygon tip between $Q_j$ and $P_j$; Quadrant II $[0, 0.5] \times [0.5, 1]$ is the exact $\ell_j \times 0.5\text{ px}$ outer half-fringe rectangle along incoming edge $e_{j-1}$ up to $P_j$; Quadrant III $[0.5, 1] \times [0, 0.5]$ is the exact $\ell_j \times 0.5\text{ px}$ outer half-fringe rectangle along outgoing edge $e_j$ up to $P_j$; Quadrant IV $[0, 0.5]^2$ is the strictly convex outer tip kite $(P_j, P_j + 0.5\hat{n}_{\text{out},j-1}, P_j + r_{\text{tip}}\hat{b}_j, P_j + 0.5\hat{n}_{\text{out},j})$. At $\theta_j = 90^\circ$, $\ell_j = 0.5$ and $r_{\text{tip}} = \frac{\sqrt{2}}{2}$, so $X(u, v)$ reduces **identically** to the $1.0 \times 1.0\text{ px}$ square $Q_j + (1 - u)\hat{n}_{\text{out},j-1} + (1 - v)\hat{n}_{\text{out},j}$.)*
          Subdivide each of the 4 macro-quadrants bilinearly into $2 \times 2$ sub-quads to form a uniform $K_c \times K_c$ grid ($K_c = 4$, grid nodes $(u_a, v_b) = (a/4, b/4)$ for $a, b \in \{0..4\}$, 16 sub-quads = 32 triangles per convex corner) with vertex coverage:
          - **Outer zero-coverage boundary ($a = 0$ or $b = 0$)**: $\text{cov}(0, v_b) = 0.0$ and $\text{cov}(u_a, 0) = 0.0$.
          - **Perpendicular edge-rectangle handoff boundaries ($b = 4$ or $a = 4$)**: $\text{cov}(u_a, 1) = u_a$ and $\text{cov}(1, v_b) = v_b$ (guaranteeing **exact $C^0$ position and coverage continuity** with the incoming and outgoing perpendicular 1D edge rectangles across all 5 shared nodes on $Q_j \to C_{j,1}$ and $Q_j \to C_{j,2}$ for every $\theta_j \in (0, \pi)$).
          - **Interior grid nodes ($a, b \in \{1, 2, 3\}$)**: evaluate the **exact 2D unit-square box-filter intersection area** of the local corner wedge $W_{P_j} = \{Y \in \mathbb{R}^2 : (Y - P_j)\cdot\hat{n}_{\text{out},j-1} \le 0 \text{ and } (Y - P_j)\cdot\hat{n}_{\text{out},j} \le 0\}$ with the screen-space unit pixel square $B_{X(u_a, v_b)} = [X_x(u_a, v_b) - 0.5, X_x(u_a, v_b) + 0.5] \times [X_y(u_a, v_b) - 0.5, X_y(u_a, v_b) + 0.5]$ centered at $X(u_a, v_b)$ via 2-half-plane Sutherland–Hodgman clipping:
            $$\text{cov}(u_a, v_b) = \text{Area}\left(B_{X(u_a, v_b)} \cap W_{P_j}\right), \qquad a, b \in \{1, 2, 3\}$$
          - **Exact 2D box-filter coverage at $90^\circ$ corners & analytical error bound (`C1` & `L6`)**: At an axis-aligned $90^\circ$ convex corner ($\theta_j = 90^\circ$, such as all four corners of the `1.5 × 1.5` square $[31.75, 33.25]^2$, where $Q_0 = (32.25, 32.25)$ and the bottom-left corner patch spans $[31.25, 32.25]^2$), $B_{X(u_a, v_b)} \cap W_{P_j}$ is a $u_a \times v_b$ rectangle so $\text{cov}(u_a, v_b) = u_a \cdot v_b$ identically at all 25 nodes. At all quarter-pixel grid points $(u, v) \in \{0, 0.25, 0.50, 0.75, 1.0\}^2$—including the corner pixel center $(31.5, 31.5)$ where $(u, v) = (0.25, 0.25)$—the pixel center sits on a grid node and reproduces $\text{cov}(0.25, 0.25) = 0.0625$ with **zero error**, yielding the exact $3 \times 3$ sum $1.0 + 4(0.25) + 4(0.0625) = 2.250$. Across arbitrary sub-pixel placements $(u_0 + \delta u, v_0 + \delta v)$ inside any $h_c \times h_c$ ($h_c = 1/4$) sub-triangle of an axis-aligned $90^\circ$ corner ($0 \le \delta v \le \delta u \le h_c$), the linear terms of $u v$ are interpolated without error and the quadratic remainder is bounded by:
            $$\max_{(u,v) \in [0,1]^2} |E_{\text{interp}, 90^\circ}(u, v)| = \max_{0 \le \delta v \le \delta u \le h_c} \delta v (h_c - \delta u) = \frac{h_c^2}{4} = \frac{1}{4 K_c^2} = \frac{1}{64} = 0.015625 \approx \frac{3.98}{255} < \frac{4}{255}$$
            directly grounding the $\le 4/255$ bound for $90^\circ$ corners and axis-aligned edges (**resolving C1 & L6**).
          - **Exact pixel-centered apex coverage & proven non-$90^\circ$ / acute-corner error bound (`C2`)**: Because node $(a, b) = (2, 2)$ ($u = 0.5, v = 0.5$) is placed at the exact Pass 1 corner apex $X(0.5, 0.5) = P_j$ for all $\theta_j \ge 28.07^\circ$ and evaluates $\text{cov}(0.5, 0.5) = \text{Area}(B_{P_j} \cap W_{P_j})$, **any convex corner with $\theta_j \ge 28.07^\circ$ whose apex $P_j$ lies on a pixel center $(px + 0.5, py + 0.5)$ has zero apex node error ($\Delta = 0$)**. In particular, for the $45^\circ$ acute-corner counterexample $W_{45^\circ} = \{(x, y) : x \ge x_0,\; y_0 \le y \le y_0 + (x - x_0)\}$ with apex $P_0 = (x_0, y_0) = (2.5, 2.5)$ at pixel center $(2, 2)$, node $(2, 2)$ sits at $(2.5, 2.5)$ and clips $[2, 3]^2$ to the right triangle of base $0.5$ and height $0.5$, yielding **exact** $\text{cov}(0.5, 0.5) = \frac{1}{2}(0.5)(0.5) = 0.125$ ($0/255$ error, eliminating the $0.25 - 0.125 = 0.125 \approx 32/255$ bias of the ungeneralized $u \cdot v$ formula). Across **arbitrary sub-pixel phase offsets** of non-$90^\circ$ convex corners with $\theta_j \in [45^\circ, 135^\circ]$ (where $\ell_j = 0.5\cot(\theta_j / 2) \le 0.5(1 + \sqrt{2}) \approx 1.2071\text{ px}$ and sub-quad tangential step is $\Delta s = \ell_j / 2 \le 0.6036\text{ px}$), combining the piecewise-linear triangle interpolation remainder on the $C^1$ quadratic spline $\alpha(X) = \text{Area}(B_X \cap W_{P_j})$ ($\le \frac{1}{8}\|\nabla^2 \alpha\| (\Delta s)^2 \approx 0.025$) with the 1D Euclidean-distance vs. axis-aligned square box-filter difference along the $u = 1$ / $v = 1$ diagonal-edge handoffs ($\frac{\sqrt{2}-1}{2\sqrt{2}} - \frac{1}{8} \approx 0.0214 \approx 5.5/255$ on a $45^\circ$ edge) bounds the worst-case per-pixel error for $\theta_j \in [45^\circ, 135^\circ]$ to:
            $$\max_{X} |E_{\text{non-}90^\circ}(X)| \le 0.047 \approx \frac{12}{255} \quad (\theta_j \in [45^\circ, 135^\circ]), \qquad |E_{\text{apex}}(P_j)| = 0 \text{ at pixel-centered } P_j$$
            while keeping mean absolute error $\le 1/255$ and $\ge 99\%$ of frame pixels within $\pm 2/255$. (Acute corners with $\theta_j < 45^\circ$, where $\ell_j > 1.2071\text{ px}$ and clamps at $\ell_{\max} = 2.0\text{ px}$ below $28.07^\circ$, are governed by the explicit acute-corner tolerance ledger in §5.3 and §7.3.)
     - **Case 2a — Locally Core-Empty 1D Thin Strip or Thin Neck (Exact B6 Box-Filter Trapezoid Profile — Resolving N1, N4, L3, L4)**:
       In any maximal connected Pass 1 ($W \ne 0$) sub-region $\mathcal{R}_{\text{thin}}$ where the Pass 2 eroded core ($W_{\text{in}} < 0$) vanishes locally between opposing boundary chains $e_L, e_R$ (and the enclosing Pass 1 connected component is not a 2D sub-pixel island of Case 2b), let $M(s) = \frac{1}{2}(P_L(s) + P_R(s))$ be the medial centerline between the opposing Pass 1 boundary points, $\hat{u}_\perp$ be the unit transverse normal, and $h(s) = \|P_R(s) - P_L(s)\|_\perp \in (0.0, 1.0)\text{ px}$ be the local perpendicular thickness.
       Convolving the strip of thickness $h = h(s)$ with a $1.0\text{-px}$ box filter yields the exact **B6 box-filter trapezoid profile with width $w = h$** centered on $M(s)$:
       $$r_{\text{core}}(h) = \frac{1.0 - h}{2}, \quad r_{\text{outer}}(h) = \frac{1.0 + h}{2}, \quad \alpha_{\text{peak}}(h) = h$$
       - **Medial plateau strip** ($|d| \le r_{\text{core}}(h) = \frac{1.0 - h}{2}$, bounded by $M(s) \pm \frac{1.0 - h}{2}\hat{u}_\perp$, which are the two crossed $-0.5\text{-px}$ offset rails $P_R - 0.5\hat{u}_\perp$ and $P_L + 0.5\hat{u}_\perp$): constant coverage $\text{cov} = h$.
       - **Left and right outer AA skirts** ($\frac{1.0 - h}{2} \le |d| \le \frac{1.0 + h}{2}$, from the plateau rails out to the $+0.5\text{-px}$ offset rails $P_{L,\text{out}}, P_{R,\text{out}}$ at $M(s) \pm \frac{1.0 + h}{2}\hat{u}_\perp$): linear ramp from $\text{cov} = h$ at $|d| = \frac{1.0 - h}{2}$ to $\text{cov} = 0.0$ at $|d| = \frac{1.0 + h}{2}$:
         $$\alpha(d) = \begin{cases} h & \text{if } |d| \le \frac{1.0 - h}{2} \\ \frac{1.0 + h}{2} - |d| & \text{if } \frac{1.0 - h}{2} \le |d| \le \frac{1.0 + h}{2} \\ 0.0 & \text{if } |d| \ge \frac{1.0 + h}{2} \end{cases}$$
       - **Exact energy conservation & continuous neck junction**: For every $h \in (0, 1)$, $\int_{-(1+h)/2}^{+(1+h)/2} \alpha(d)\,dd = h \cdot (\frac{1-h}{2} + \frac{1+h}{2}) = h$. At $h = 0.4$: plateau extends to $|d| = 0.30\text{ px}$ with $\alpha(0.30) = 0.40$ and integral $0.40$; at $h = 0.8$: plateau extends to $|d| = 0.10\text{ px}$ with $\alpha = 0.80$ and integral $0.80$. Moreover, at a dumbbell junction where a thin neck expands to $h \to 1.0^{-}$ entering a thick Case 1 pad, $r_{\text{core}}(1.0) = 0.0$, $r_{\text{outer}}(1.0) = 1.0$, and $\alpha_{\text{peak}}(1.0) = 1.0$, joining the Case 1 eroded core pinch point with $C^0$ continuity in both position and alpha.
       - **Curved thin strips & sub-pixel inter-component proximity (`L3` & `L4`)**: The 1D B6 trapezoid is exact for straight thin strips/necks; on curved thin strips (after $0.25\text{-px}$ Bézier flattening), transverse coverage carries an $O(h \cdot \kappa)$ curvature approximation bounded within Gate G3's fringe tolerance (**L3**). Because the box-filter support of a thin strip extends to $r_{\text{outer}} = (1 + h)/2 \in (0.5, 1.0)\text{ px}$ from its medial centerline, two distinct thin components separated by a sub-pixel gap $< 1.0\text{ px}$ have overlapping filter supports whose emitted triangles composite sequentially under source-over (documented in §7.3, **L4**).
     - **Case 2b — 2D Compact Sub-Pixel Island (Exact Per-Triangle 2D Pixel-Box Clipped Area — Resolving N2 & L2)**:
       When an entire isolated Pass 1 connected component $\Omega_k$ has an empty Pass 2 eroded core ($W_{\text{in}} < 0$ empty everywhere in $\Omega_k$) **and** both dimensions of its axis-aligned bounding box $[x_{\min}, x_{\max}] \times [y_{\min}, y_{\max}]$ are at most $1.0\text{ px}$ ($\Delta x = x_{\max} - x_{\min} \le 1.0\text{ px}$ and $\Delta y = y_{\max} - y_{\min} \le 1.0\text{ px}$, such as a small disk of radius $r = 0.4\text{ px}$ where $\Delta x = \Delta y = 0.8\text{ px}$), the 1D strip assumption does not apply because both axes are sub-pixel.
       To handle arbitrary non-convex sub-pixel islands and islands containing holes without self-intersection (**resolving L2**), use Pass 1's $y$-monotone triangulation of $\Omega_k = \bigsqcup_{m} T_m$ (where holes with $W = 0$ are already excluded and each Pass 1 triangle $T_m$ is convex and disjoint): for each of the (at most $2 \times 2$) screen pixels $px \in [\lfloor x_{\min} \rfloor .. \lfloor x_{\max} \rfloor]$, $py \in [\lfloor y_{\min} \rfloor .. \lfloor y_{\max} \rfloor]$, clip each convex Pass 1 triangle $T_m \subset \Omega_k$ against the unit pixel square $B_{px,py} = [px, px + 1] \times [py, py + 1]$ via Sutherland–Hodgman and sum their exact areas:
       $$\alpha_{px,py} = \sum_{T_m \subset \Omega_k} \text{Area}\left(T_m \cap B_{px,py}\right) \in [0.0, 1.0]$$
       Whenever $\alpha_{px,py} > 0$, emit the pixel quad $[px, px + 1] \times [py, py + 1]$ with uniform coverage $\text{cov} = \alpha_{px,py}$ (`vertex.color.a = src.a * α_{px,py}`).
       For a disk of radius $r = 0.4\text{ px}$ centered on pixel center $(32.5, 32.5)$, $\Omega_k \subset [32, 33]^2$, so pixel $(32, 32)$ receives exact 2D area coverage $\alpha_{32,32} = \text{Area}(\Omega_k) = \pi r^2 \approx 0.503$, and for any sub-pixel offset the sum over overlapping pixels is $\sum_{px,py} \alpha_{px,py} = \text{Area}(\Omega_k) = \pi r^2$.

### 2.4 Stroke Expansion (Screen-Pixel Width, Joins, Caps & Box-Filter Sub-Pixel Trapezoid)

Per `dao.postgraphics.v3.md` (§Path Stroke Conventions):
- Stroke of width $w$ (`:stroke-width`, default `1.0`) is centered on the path centerline in target-local screen pixels.
- When both `:fill` and `:stroke` are present on `:draw/path`, **fill triangles are emitted before stroke triangles** so the stroke paints over the fill along the path's edges.
- **Bytecode Contract vs. Parameterized Geometry Engine (Resolving B5)**:
  - V3 fixes the producer-visible bytecode contract for `:draw/path` to **`:bevel` joins** and **`:butt` caps** (`dao.postgraphics.v3.md:298–316`). `:draw/path` validation and lowering **never** read `:stroke-join`, `:stroke-cap`, or `:miter-limit` keys from the op map; bytecode lowering always calls `(path/expand-stroke subpaths {:width sw :join :bevel :cap :butt :miter-limit 4.0 :color stroke-color})`.
  - `dao.postgraphics.path/expand-stroke` implements the full parameterized join/cap vocabulary (`:join` $\in$ `#{:bevel :miter :round}`, `:cap` $\in$ `#{:butt :square :round}`, `:miter-limit` default `4.0`) as a pure internal API verified directly by unit Gate G2b (§6) and ready for future bytecode revisions (§7.2).

1. **Unified Box-Filter Trapezoid Profile for All Stroke Widths $w > 0$ (Resolving B6)**:
   Convolving a stroke of width $w > 0$ with a $1.0\text{-px}$ unit box filter $[-0.5, +0.5]$ yields a symmetric trapezoidal cross-section as a function of perpendicular distance $|d|$ from the centerline:
   $$r_{\text{core}} = \frac{|w - 1.0|}{2}, \quad r_{\text{outer}} = \frac{w + 1.0}{2}, \quad \alpha_{\text{peak}} = \min(1.0, w)$$
   - **Core plateau ($|d| \le r_{\text{core}}$)**: constant coverage $\alpha(d) = \alpha_{\text{peak}}$ (`vertex.color = [r, g, b, src.a * α_peak]`).
     - For $w \ge 1.0\text{ px}$: plateau half-width is $\frac{w - 1.0}{2}$ at full coverage $\alpha_{\text{peak}} = 1.0$.
     - For $0 < w < 1.0\text{ px}$: plateau half-width is $\frac{1.0 - w}{2}$ at modulated coverage $\alpha_{\text{peak}} = w$.
   - **Left and right AA skirts ($r_{\text{core}} \le |d| \le r_{\text{outer}}$)**: coverage tapers linearly from $\alpha_{\text{peak}}$ at $|d| = r_{\text{core}}$ to $0.0$ at $|d| = r_{\text{outer}}$ over width $\Delta r = r_{\text{outer}} - r_{\text{core}} = \min(1.0, w)$.
   - **Energy Conservation & Boundary-Centered Invariance**:
     For all $w > 0$, the cross-sectional coverage integral is:
     $$\int_{-r_{\text{outer}}}^{+r_{\text{outer}}} \alpha(d)\,dd = \alpha_{\text{peak}} \cdot (r_{\text{core}} + r_{\text{outer}}) = \min(1, w) \cdot \max(1, w) = w$$
     In particular, when a sub-pixel line ($0 < w < 1$, e.g. $w = 0.5\text{ px}$) is centered on a **pixel boundary** (so the two nearest pixel centers lie at $|d| = 0.5\text{ px}$, the exact midpoint between $r_{\text{core}} = \frac{1-w}{2}$ and $r_{\text{outer}} = \frac{1+w}{2}$), both adjacent pixels sample $\alpha(0.5) = \frac{1}{2}\alpha_{\text{peak}} = \frac{w}{2}$ (summing to $w$), and when centered on a **pixel center** ($|d| = 0 \le r_{\text{core}}$), the center pixel samples $\alpha(0) = w$ while neighbors at $|d| = 1.0 > r_{\text{outer}}$ sample $0$. Thus a sub-pixel stroke never loses half its energy and never disappears on pixel boundaries.

2. **Per-Segment Core & Skirt Rails**:
   For each flattened segment $P_i \to P_{i+1}$ with $\vec{v}_i = P_{i+1} - P_i$, length $L_i = \|\vec{v}_i\| \ge 2^{-16}\text{ px}$, unit tangent $\hat{t}_i = \vec{v}_i / L_i$, and unit left normal $\hat{n}_i = (-t_{y,i}, t_{x,i})$:
   - Core rail offsets are $P \pm r_{\text{core}} \hat{n}_i$ (`cov = α_peak`).
   - Outer skirt rail offsets are $P \pm r_{\text{outer}} \hat{n}_i$ (`cov = 0.0`).

3. **Line Joins (`:bevel`, `:miter`, `:round`) at Interior Vertices & Closed-Subpath Seam**:
   At vertex $P_i$ connecting incoming segment $i-1$ ($\hat{t}_{i-1}, \hat{n}_{i-1}$) and outgoing segment $i$ ($\hat{t}_i, \hat{n}_i$), let $c = \hat{t}_{i-1} \times \hat{t}_i = t_{x,i-1} t_{y,i} - t_{y,i-1} t_{x,i}$:
   - **Inside corner**: intersect the inside core rails at $I_{\text{in,core}}$ and inside outer rails at $I_{\text{in,outer}}$ (clamping to pivot $P_i$ if the ray intersection exceeds $\min(L_{i-1}, L_i)$ or $r \cdot \text{miter-limit}$, preventing inner-corner bow-tie fold-over).
   - **Outside corner** (for radius $r_{\text{core}}$ at `cov = α_peak`, surrounded by the matching outer skirt from $r_{\text{core}}$ to $r_{\text{outer}}$ at `cov = 0.0`):
     - **`:bevel` (v3 normative default)**: connect the incoming outside core point $O_{i-1,\text{core}} = P_i \pm r_{\text{core}} \hat{n}_{i-1}$ to $O_{i,\text{core}} = P_i \pm r_{\text{core}} \hat{n}_i$ with a single bevel triangle `(P_i, O_{i-1,core}, O_{i,core})`, and bridge the outer skirt across `(O_{i-1,core}, O_{i-1,outer}, O_{i,outer}, O_{i,core})`.
     - **`:miter`**: with half-angle bisector $\hat{m} = \text{normalize}(\hat{n}_{i-1} + \hat{n}_i)$ and miter ratio $\mu = \frac{1}{\max(\text{EPSILON}, \; \hat{m} \cdot \hat{n}_i)} = \frac{1}{\sin(\theta/2)}$, if $\mu \le \text{miter-limit}$ (default `4.0`), extend core apex to $M_{\text{core}} = P_i \pm (r_{\text{core}} \mu)\hat{m}$ and outer skirt apex to $M_{\text{outer}} = P_i \pm (r_{\text{outer}} \mu)\hat{m}$; if $\mu > \text{miter-limit}$, fall back deterministically to `:bevel`.
     - **`:round`**: subdivide the circular arc from $\hat{n}_{i-1}$ to $\hat{n}_i$ into $K = \max\left(1, \left\lceil \frac{|\Delta \phi|}{2 \arccos(1 - \min(0.5, \; 0.25 / \max(0.25, r_{\text{outer}})))} \right\rceil\right)$ fan steps (core fan to radius $r_{\text{core}}$ plus radial skirt quads from $r_{\text{core}}$ to $r_{\text{outer}}$).

4. **Line Caps (`:butt`, `:square`, `:round`) on Open Subpaths**:
   - **`:butt` (v3 normative default)**: terminate the solid core at longitudinal offset $+0.5\text{ px}$ inside the endpoint (or clamping to the segment midpoint when $L < 1.0\text{ px}$) and taper the $1.0\text{-px}$ end-cap AA skirt to $0.0$ at $+0.5\text{ px}$ past the endpoint along $\pm \hat{t}$, so coverage at the exact endpoint perpendicular is $0.5 \cdot \alpha_{\text{peak}}$.
   - **`:square`** *(internal engine; v3 bytecode fixes `:butt`, `L7`)*: extend the core longitudinally by $r_{\text{core}}$ and the outer skirt by $r_{\text{outer}}$ along $-\hat{t}_0$ (at start) and $+\hat{t}_{\text{end}}$ (at end).
   - **`:round`** *(internal engine; v3 bytecode fixes `:butt`, `L7`)*: append a semicircular fan of $K$ steps (core radius $r_{\text{core}}$, outer skirt radius $r_{\text{outer}}$) around $P_0$ and $P_{\text{end}}$.

5. **Overlap-Free Translucent Strokes (`src.a < 1.0`)**:
   When `:stroke` has translucent alpha (`(< (nth stroke-color 3) 1.0)`) and a subpath has $\ge 2$ segments or multiple subpaths, emitting raw overlapping segment/join triangles would double-blend at self-crossings. Instead, each segment rectangle and join/cap wedge of half-width $w / 2$ is emitted as a closed **CW polygon contour** ($\delta_w$ yielding $W > 0$), and their union is passed directly to §2.3's `triangulate-nonzero` + AA core/fringe pipeline with color `[r, g, b, src.a]`. Every pixel covered by the translucent stroke is shaded at most once.

### 2.5 Rectangles, Circles & Ellipses Under Arbitrary 2D Affine Transforms (Resolving B4)

1. **`:draw/fill-rect` and `:draw/stroke-rect` (`{:rect [x y w h]}`)**:
   - Lower as a 4-vertex closed subpath `[:move-to x y] [:line-to (+ x w) y] [:line-to (+ x w) (+ y h)] [:line-to x (+ y h)] [:close]`, transformed by `:model-m` into target-local y-up pixel space and passed through §2.3 (`:draw/fill-rect`) or §2.4 with `:join :bevel` (`:draw/stroke-rect`).
   - Note: For an axis-aligned integer rectangle `[x y w h]`, the geometric edges lie on integer grid lines while pixel centers lie at half-integers $(px + 0.5, py + 0.5)$. The $-0.5\text{-px}$ inset core boundary passes directly through the outermost interior pixel centers $(x + 0.5 \dots x + w - 0.5)$, so every interior pixel center samples $\alpha_{\text{cov}} = 1.0$ and every exterior pixel center at $\ge +0.5\text{ px}$ outside the edge samples $\alpha_{\text{cov}} = 0.0$.

2. **`:draw/fill-circle` and `:draw/stroke-circle` (`{:center [cx cy] :radius r}`) Under Anisotropic Affine Transforms**:
   - Under a general 2D affine matrix $A = \begin{bmatrix} m_{00} & m_{01} \\ m_{10} & m_{11} \end{bmatrix}, \vec{t} = (t_x, t_y)$, a local-space circle of radius $r$ maps to a screen-space **ellipse**. There is no single scalar screen radius; instead, the maximum semi-major axis length of the transformed ellipse in target-local screen pixels is $r_{\max} = r \cdot \sigma_{\max}(A)$, where $\sigma_{\max}(A)$ is the largest singular value of the $2 \times 2$ linear part of $A$:
     $$F = m_{00}^2 + m_{01}^2 + m_{10}^2 + m_{11}^2, \quad D = |m_{00} m_{11} - m_{01} m_{10}|$$
     $$\sigma_{\max}(A) = \sqrt{\frac{F + \sqrt{\max(0.0, \; F^2 - 4.0 D^2)}}{2.0}}, \quad r_{\max} = r \cdot \sigma_{\max}(A)$$
   - By linearity of $A$, an $N$-gon inscribed in the local circle with step angle $\Delta \theta = 2\pi / N$ has a screen-space chord sagitta strictly bounded by $r_{\max}(1 - \cos(\pi / N))$. Setting a floor of $N \ge 48$ (so Case 2b sub-pixel disks with $r \le 0.5\text{ px}$ match $\pi r^2$ area within $\le 0.57/255 < 1/255$, **resolving L1**):
     $$N = \max\left(48, \; 4 \left\lceil \frac{\pi / 2}{\arccos\left(1 - \min\left(0.5, \; \frac{0.25}{\max(0.25, \; r_{\max})}\right)\right)} \right\rceil\right)$$
     satisfies both the v3 `TESSELLATION_TOLERANCE = 0.25` screen-pixel flatness contract along the ellipse perimeter and sub-$1/255$ 2D area accuracy for all Case 2b sub-pixel disks ($r \le 0.5\text{ px}$).
   - **Construction**: Generate the $N$ vertices **in local coordinate space**:
     $$P_k = \left(cx + r \cos\frac{2\pi k}{N}, \; cy + r \sin\frac{2\pi k}{N}\right), \quad k = 0 \dots N - 1$$
     as a closed subpath, transform each $P_k$ by $A$ into target-local y-up screen pixels $(x'_k, y'_k)$, snap/coalesce per §2.2, and feed the resulting screen-space ellipse contour to §2.3 (`:draw/fill-circle`) or §2.4 (`:draw/stroke-circle`, which strokes the screen-space ellipse with a constant isotropic screen-pixel width $w$ and $1.0\text{-px}$ AA skirt).

---

## 3. Glyph-Atlas Text (`dao.postgraphics.font`) & 2D Images

### 3.1 Concrete Embedded Monospace Bitmap Font Atlas (Resolving M4)

Per `r4` §9 (W3), `r4` §10.2, and `dao.postgraphics.v3.md` (§Text Rendering Conventions), W3 ships a zero-dependency, deterministic embedded monospace coverage atlas in `dao.postgraphics.font`:

1. **Glyph Set (96 slots, 16 columns × 6 rows) & Codepoint Mapping**:
   - Slots `0..94`: printable ASCII `U+0020` (`SPACE`) through `U+007E` (`~`).
   - Slot `95`: `U+FFFD` (`REPLACEMENT CHARACTER` — rectangular missing-glyph tofu box with an interior question mark), used for **all** Unicode scalar values outside `U+0020..U+007E` (including control characters `U+0000..U+001F`, `U+007F..U+009F`, non-ASCII BMP characters, and supplementary astral codepoints `U+10000..U+10FFFF`).
   - Every slot `0..95`—including slot `95` (`U+FFFD`)—has a uniform monospace horizontal advance of **`12.0` atlas texels** (`0.60 × font-size`):
     ```clojure
     (defn codepoint->slot ^long [^long cp]
       (if (and (>= cp 0x20) (<= cp 0x7E))
         (- cp 0x20)
         95))

     (defn glyph-advance-texels
       "Returns the horizontal advance in native atlas texels (em-height = 20.0)
        for Unicode scalar value cp under resolved font-family."
       ^double [^long _cp _font-family]
       12.0)
     ```
2. **Font-Family Resolution (v3 §Font Family Resolution, `dao.postgraphics.v3.md:141–158`)**:
   - Because W3 bundles only the canonical System Monospace reference atlas and no external host shaper, v3 rule 3 applies to every family name: any valid string `:font-family` (`"monospace"`, `"sans-serif"`, `"serif"`, or any unmatched family name) as well as omitted `nil` resolves deterministically to the embedded System Monospace atlas and metrics (`em-height = 20.0`, `advance-x = 12.0`). Non-string non-nil `:font-family` values continue to be rejected by `lowering/validate-2d!` (`lowering.cljc:102–104`).
   - Pixel-identical text output across hosts holds whenever both terminals render with this bundled System Monospace reference atlas (`dao.postgraphics.v3.md:400–402`).

3. **Cell & Canonical EM-Box Metrics (in Atlas Texels)**:
   - **Atlas texture dimensions**: `256 × 256` texels (`RGBA8_UNORM`, format code `1`, `mip_count = 1`).
   - **Grid cell allocation**: `16 × 32` texels per slot (16 columns across $256\text{ px}$ width; 6 active rows occupying $y \in [0, 192)$, with rows $6..7$ at $y \in [192, 256)$ zero-filled).
   - **Gutter & vertical cell partition**: Within each `16 × 32` cell:
     - Horizontal: `2-texel` left transparent gutter $x_{\text{cell}} \in [0, 2)$, `12-texel` active glyph advance box $x_{\text{cell}} \in [2, 14)$, `2-texel` right transparent gutter $x_{\text{cell}} \in [14, 16)$.
     - Vertical: `2-texel` top transparent gutter $y_{\text{cell}} \in [0, 2)$, `20-texel` active EM box $y_{\text{cell}} \in [2, 22)$ (with alphabetic baseline at $y_{\text{cell}} = 18$, providing `16` texels of ascender room $[2, 18)$ above baseline and `4` texels of descender room $[18, 22)$ below baseline), `4 texels` of extra line-height leading $y_{\text{cell}} \in [22, 26)$ (completing the `24-texel` = `1.2 × em-height` spatial line block), and a `6-texel` bottom transparent gutter $y_{\text{cell}} \in [26, 32)$.
     - Because every emitted glyph quad samples UV coordinates strictly within the active `[2, 14) × [2, 22)` EM window, every glyph is surrounded by at least `2` transparent gutter texels (`cov = 0`) on all four sides, preventing bilinear neighbor bleed.
   - **Summary Table**:
     | Metric | Atlas Texels | Ratio to `:font-size` (`em-height = 20.0`) | V1 / V3 Rule |
     |---|---|---|---|
     | `em-height` | `20.0` | `1.00 × font-size` | v3 §Font Size (`:font-size` = EM box height) |
     | `advance-x` | `12.0` | `0.60 × font-size` | Monospace advance from `glyph-advance-texels` |
     | `ascender` | `16.0` | `0.80 × font-size` | v3 §Line Height (`~0.8 × font-size` above baseline) |
     | `descender` | `4.0` | `0.20 × font-size` | Descender below baseline within EM box |
     | `line-height` | `24.0` | `1.20 × font-size` | v1/v3 pinned `1.2 × font-size` spatial block (`(font/line-height fs)`) |
     | `baseline-y` (from cell top) | `18.0` | `2.0` top gutter + `16.0` ascender | v3 §Position and Baseline (alphabetic baseline) |
     | `em-quad-x` (from cell left) | `[2.0, 14.0]` | `bearing-x = 0.0`, `quad-w = 12.0` (`0.60 × font-size`) | Left edge of advance = `position.x` |
     | `em-quad-y` (from cell top) | `[2.0, 22.0]` | `[baseline - 0.8*fs, baseline + 0.2*fs]` | Anchored on alphabetic baseline |

4. **Build-Time Generation & Quantization Method (`tools/gen_monospace_atlas.clj`)**:
   - **Decision**: A deterministic build-time generator (`tools/gen_monospace_atlas.clj`) rasterizes procedural geometric vector contours for the 96 monospace glyphs into each `12 × 20` active EM window using **$16 \times 16$ supersampled (257-level), 8-bit quantized coverage** (`L7`), mapping the coverage fraction $f \in [0.0, 1.0]$ to an 8-bit integer $c = \lfloor 255.0 \cdot f + 0.5 \rfloor \in [0..255]$.
   - The 96 active `12 × 20` windows (`96 × 240 = 23,040` raw bytes) are RLE-encoded at build time into a checked-in literal vector in `src/cljc/dao/postgraphics/font.cljc` (~14–22 KB of `.cljc` source text; zero external file I/O at runtime under Test 2).
   - At first use, `(font/atlas-rgba-bytes)` expands the RLE table once into a frozen `262,144`-byte (`256 × 256 × 4`) `RGBA8_UNORM` bytevector via `dao.host.bytes/from-vector`, writing each texel with coverage $c \in [0..255]$ as `[255, 255, 255, c]`.

### 3.2 Reusing `dao.host.text/code-points` & Retiring `count * 0.6` (Resolving M1 & M9)

To avoid duplicating host UTF-16 surrogate decoding and to ensure identical scalar iteration across JVM, JS, Dart, and Jolt (`src/cljc/dao/host/text.cljc:91–107` and `src/jolt/dao/host/text.jolt:176–189`), `dao.postgraphics.font` requires `[dao.host.text :as text]` and calls `text/code-points` directly:

```clojure
(defn measure-text-advance
  "Computes total horizontal advance in screen pixels for string s at font-size
   over Unicode scalar values (via dao.host.text/code-points)."
  ^double [s ^double font-size font-family]
  (let [scale (/ font-size 20.0)]
    (reduce (fn [^double acc cp]
              (+ acc (* (glyph-advance-texels cp font-family) scale)))
            0.0
            (text/code-points s))))

(defn line-height
  "V1/V3 standard spatial block height: 1.2 * font-size in screen pixels."
  ^double [^double font-size]
  (* 1.2 font-size))
```

In `src/cljc/dao/postgraphics/lowering.cljc:689–709`, `:draw/text` lowering replaces `(* (count (:text op)) font-size 0.6)` with `font/measure-text-advance` and reconciles the default `:color` from `[0 0 0 1]` to v1's `[1.0 1.0 1.0 1.0]`:

```clojure
:draw/text (let [top (matrix4->affine (first (:model-stack state)))
                 [x y] (transform-point top (:position op))
                 font-size (double (get op :font-size 14.0))
                 font-family (:font-family op)
                 tw (font/measure-text-advance (:text op) font-size font-family)
                 align (get op :align :start)
                 x-off (case align
                         :center (- (/ tw 2.0))
                         :end    (- tw)
                         :start  0.0)]
             (append-draw state
                          {:pipeline :text,
                           :op/kind :draw/text,
                           :op op,
                           :text (:text op),
                           :baseline-x (+ x x-off),      ; y-up target-local px
                           :baseline-y y,                ; y-up target-local px
                           :screen-x (+ x x-off),        ; y-down px (Canvas2D/Flutter compat)
                           :screen-y (- height y),       ; y-down px (Canvas2D/Flutter compat)
                           :advance-width tw,
                           :font-size font-size,
                           :font-family font-family,
                           :align align,
                           :color (:color op [1.0 1.0 1.0 1.0]),
                           :clips (vec (:clip-stack state)),
                           :glyphs-transformed? false,
                           :op/meta (:op/meta op)}))
```

### 3.3 Screen-Space Glyph Quads & Alignment (`:start` / `:center` / `:end`)

Given a lowered `:text` draw with resolved baseline origin $(x_0, y_0) = (\text{baseline-x}, \text{baseline-y})$ in **y-up target-local pixel coordinates** and scale $s = \text{font-size} / 20.0$:

1. Initialize pen $x_{\text{pen}} = x_0$.
2. For each codepoint $cp$ in `(text/code-points (:text draw))`:
   - Resolve `slot = (codepoint->slot cp)` and advance $\text{adv} = 12.0 \cdot s$.
   - If `cp == 0x20` (`SPACE`), advance $x_{\text{pen}} \leftarrow x_{\text{pen}} + \text{adv}$ and emit zero vertices.
   - Otherwise, compute screen-space quad bounds in y-up target pixels:
     $$x_L = x_{\text{pen}}, \quad x_R = x_{\text{pen}} + 12.0 \cdot s$$
     $$y_B = y_0 - 4.0 \cdot s, \quad y_T = y_0 + 16.0 \cdot s$$
   - Compute atlas UV bounds for `slot` at grid column $c = \text{slot} \bmod 16$, row $r = \lfloor \text{slot} / 16 \rfloor$:
     $$u_0 = \frac{16 c + 2.0}{256.0}, \quad u_1 = \frac{16 c + 14.0}{256.0}, \quad v_0 = \frac{32 r + 2.0}{256.0}, \quad v_1 = \frac{32 r + 22.0}{256.0}$$
     *(In `write_texture` top-to-bottom row layout, $v_0$ is the top of the glyph at $y_T$ and $v_1$ is the bottom of the glyph at $y_B$.)*
   - Emit 6 `Packed12F` vertices (2 CCW triangles in y-up space) with `color = [cr cg cb ca]` and `normal = [0.0 0.0 1.0]`:
     - Triangle 1: `(x_L, y_B, 0, u_0, v_1)`, `(x_R, y_B, 0, u_1, v_1)`, `(x_L, y_T, 0, u_0, v_0)`
     - Triangle 2: `(x_L, y_T, 0, u_0, v_0)`, `(x_R, y_B, 0, u_1, v_1)`, `(x_R, y_T, 0, u_1, v_0)`
   - Advance $x_{\text{pen}} \leftarrow x_{\text{pen}} + \text{adv}$.
3. If a text string is empty or whitespace-only (0 emitted vertices), `wgpu-renderer` emits no GPU draw record for that op.

### 3.4 `:draw/image` Lowering, `:image/fit` Math & Placeholder Lifecycle (Resolving B1)

Per `dao.postgraphics.md` (`:795–848`) and `dao.postgraphics.v3.md` (§Image Rendering Conventions, `:193–283`), `:draw/image` renders through the same `IMAGE_2D` pipeline (kind `1`) as `:draw/text`:

1. **Op Fields & Defaults**:
   - Required: `:op/kind :draw/image`, `:image/source`, `:rect [x y w h]` ($w > 0, h > 0$ in current 2D transform space).
   - Optional: `:image/src-rect [sx sy sw sh]` (in source-image pixel coordinates, $sw > 0, sh > 0$), `:image/fit` (`:fill` default, `:contain`, `:cover`, `:none`), `:opacity` (default `1.0`, in `[0.0, 1.0]`).
   - Additional validation in `lowering/validate-2d!`: when `:image/src-rect` is present, verify `(v/positive-rect? (:image/src-rect op))`; when `:image/source` is a `:target/id` keyword referring to a `:depth` target in `:target-registry`, reject with `:validation-failure` per v4 (`dao.postgraphics.v4.md:553–554`: only `:draw3d/mesh` may sample depth targets).

2. **`:image/placeholder` Rule (`dao.postgraphics.md:820–828`)**:
   - When `:image/source` is `:image/placeholder` (`{:resource/kind :placeholder}`), `:image/fit` and `:image/src-rect` have no effect.
   - The renderer binds its per-epoch **1×1 opaque white placeholder texture** (`RGBA8_UNORM`, 4 bytes `[255, 255, 255, 255]`, view + bilinear clamp-to-edge sampler) on `IMAGE_2D` (kind `1`) and emits the transformed destination quad `:rect [x y w h]` (with $\pm 0.5\text{-px}$ analytical-AA edge skirt per §2.3) carrying UVs `[0.0, 0.0]..[1.0, 1.0]` and vertex `color = [1.0, 1.0, 1.0, opacity]`.

3. **Realized Image Sources & `:image/fit` / `:image/src-rect` UV Mapping**:
   - A realized image entry in `:resource-cache` has shape `{:rgba <frozen-rgba8-bytevector> :width W_img :height H_img}` (or `{:resource/kind :target-texture :target/id kw}` for an offscreen color target from `:target-registry` with dimensions `W_img × H_img`).
   - Let `[sx sy sw sh]` be `(get op :image/src-rect [0.0 0.0 (double W_img) (double H_img)])`.
   - Compute `[dst-x dst-y dst-w dst-h  eff-sx eff-sy eff-sw eff-sh]` via `dao.postgraphics.math/image-fit-rect` (`math.cljc:321–354`) for `fit = (get op :image/fit :fill)`:
     - **`:fill`**: `[dst-x dst-y dst-w dst-h] = [x y w h]`, `[eff-sx eff-sy eff-sw eff-sh] = [sx sy sw sh]`.
     - **`:contain`**: uniform scale $s = \min(w / sw, h / sh)$, centered sub-rect `dst-w = sw * s`, `dst-h = sh * s`, `dst-x = x + (w - dst-w)/2`, `dst-y = y + (h - dst-h)/2`; un-covered letterbox margins emit no geometry.
     - **`:cover`**: fills `[x y w h]` completely; crops source sub-rect around its center with uniform scale $s = \max(w / sw, h / sh)$ so `eff-sw = w / s`, `eff-sh = h / s`, `eff-sx = sx + (sw - eff-sw)/2`, `eff-sy = sy + (sh - eff-sh)/2`.
     - **`:none`**: unscaled (`1:1` source texels to local units), centered in `[x y w h]` with visible span `vw = min(sw, w)`, `vh = min(sh, h)`, `dst-x = x + (w - vw)/2`, `dst-y = y + (h - vh)/2`, and source window `eff-sx = sx + (sw - vw)/2`, `eff-sy = sy + (sh - vh)/2` (cropping source overflow when $sw > w$ or $sh > h$, and leaving uncovered destination margins unmodified when $sw < w$ or $sh < h$).
   - **UV Coordinates & Bilinear `CLAMP_TO_EDGE` Sampling**:
     $$u_0 = \frac{\text{eff-sx}}{W_{\text{img}}}, \quad u_1 = \frac{\text{eff-sx} + \text{eff-sw}}{W_{\text{img}}}, \quad v_0 = \frac{\text{eff-sy}}{H_{\text{img}}}, \quad v_1 = \frac{\text{eff-sy} + \text{eff-sh}}{H_{\text{img}}}$$
     Transform the four corners of `[dst-x dst-y dst-w dst-h]` by `:model-m` into target-local y-up pixel coordinates:
     - Bottom-left `(dst-x, dst-y)` $\mapsto (u_0, v_1)$
     - Bottom-right `(dst-x + dst-w, dst-y)` $\mapsto (u_1, v_1)$
     - Top-right `(dst-x + dst-w, dst-y + dst-h)` $\mapsto (u_1, v_0)$
     - Top-left `(dst-x, dst-y + dst-h)` $\mapsto (u_0, v_0)$
     Emit the inset core quad (`color = [1.0, 1.0, 1.0, opacity]`) and $\pm 0.5\text{-px}$ outer AA skirt (`color = [1.0, 1.0, 1.0, 0.0]`, keeping corner UVs clamped to $(u_{0/1}, v_{0/1})$).
   - **Texture / View / Sampler Caching in `wgpu-renderer`**:
     Static bitmap sources `{:rgba bytes :width W :height H}` are cached in `(:static-textures renderer-state)` keyed by `[W H (bytes/to-vector bytes)]`, minting `:wgpu/create-texture` (`format = 1`, `usage = 4`, `mip_count = 1`), `:wgpu/write-texture` (`mip = 0`), and `:wgpu/create-texture-view` once per `:device-epoch`, and binding the shared bilinear `ClampToEdge` sampler (`mag = 1, min = 1, mip = 0, address = 0`). On `:wgpu/device-lost`, `:static-textures` clears `:texture-id` and `:view-id` while retaining the frozen `:bytes` for re-mint on the next `:wgpu/ready`.

---

## 4. Binary Format, WGSL Transport & Native Shim Contracts

### 4.1 Wire-Format Reuse vs. Dedicated `TessellationData` Opcodes

**Decision: Reuse the established `Packed12F` vertex buffers (`BIND_VERTEX` `0x0006` + `DRAW` `0x000B`), 16-byte pipeline `cfg` kinds `0` (`FILL_2D`) and `1` (`IMAGE_2D`), and texture upload effects (`:wgpu/create-texture` + `:wgpu/write-texture`). Introduce zero new `cfg` kinds or `cmd` opcodes.**

1. `r4` §1.1 places 100% of 2D path tessellation and font layout in portable `.cljc` so `wgpu_renderer.cljc` emits identical frozen bytevectors across `native/jolt-wgpu`, the browser handler, and `mock_wgpu.cljc`.
2. Because the glyph atlas encodes `[255, 255, 255, cov_u8]` in `RGBA8_UNORM`, the fragment equation for glyph-atlas text (`texSample * input.color`) is identical to `:draw/image`. Pipeline kind `1` (`IMAGE_2D`) therefore serves both `:draw/image` and `:draw/text`.

### 4.2 WGSL Transport Choice & `wgpu.jolt` Effect Interpreter (Resolving B2)

**Decision (Option b): `:wgpu/create-pipeline` effects on `dao.stream` carry the exact 16-byte `:cfg-bytes` defined in `r4` §5.1 (`binary/encode-cfg` / `binary/decode-cfg` unchanged); the native handler in `src/jolt/dao/postgraphics/wgpu.jolt` decodes the 16-byte `cfg`, selects the WGSL source string via `dao.postgraphics.wgsl/shader-for-cfg`, and concatenates `[16-byte cfg ++ UTF-8 WGSL]` at the `jolt_wgpu_create_pipeline` FFI boundary.**

Why Option (b) over Option (a):
- `dao.postgraphics.binary/decode-cfg` (`binary.cljc:126`) enforces `(size! b 16)`, `mock_wgpu.cljc:107` calls `(b/decode-cfg (:cfg-bytes e))`, and `test/dao/postgraphics/wgpu_renderer_test.cljc:84,205,290` asserts exact 16-byte golden `cfg` values. Option (b) keeps `:cfg-bytes` at 16 bytes on the effect stream, preserving 100% of `binary.cljc`, `mock_wgpu.cljc`, and the W1 golden tests without churn.
- In `src/cljc/dao/postgraphics/wgpu_renderer.cljc:49–55`, `pipeline` is generalized from `[s color-format]` to:
  ```clojure
  (defn- pipeline
    [s kind color-format depth-attachment depth-state texture-sample-kind]
    (let [key [kind color-format (:surface-format s) depth-attachment depth-state texture-sample-kind]]
      (if-let [id (get-in s [:pipeline-ids key])]
        [s id []]
        (let [[s id fx] (resource s :wgpu/create-pipeline
                                  {:cfg-bytes (b/encode-cfg {:kind kind
                                                             :color-format color-format
                                                             :depth-attachment depth-attachment
                                                             :depth-state depth-state
                                                             :texture-sample-kind texture-sample-kind})})]
          [(assoc-in s [:pipeline-ids key] id) id fx]))))
  ```
- In `src/jolt/dao/postgraphics/wgpu.jolt` (which currently holds only raw `defcfn` wrappers), Slice W3-c adds `(execute-effect! ctx effect)` and `(run-effects! ctx effects)`:
  ```clojure
  (defn execute-effect!
    "Executes one plain-data :wgpu/* effect map from wgpu-renderer against native ctx."
    [ctx {:keys [effect] :as e}]
    (case effect
      :wgpu/create-pipeline
      (let [cfg-map (binary/decode-cfg (:cfg-bytes e))
            wgsl    (wgsl/shader-for-cfg cfg-map)]
        (pipeline! ctx (:res/id e) (:cfg-bytes e) wgsl))
      :wgpu/create-buffer
      (checked (c-buffer ctx (:res/id e) (:usage e) (:size e)))
      :wgpu/write-buffer
      (copy-in (:data-bytes e) #(checked (c-write-buffer ctx (:res/id e) (:offset e) %1 %2)))
      :wgpu/create-texture
      (texture! ctx (:res/id e) (:desc-bytes e))
      :wgpu/write-texture
      (copy-in (:data-bytes e) #(checked (c-write-texture ctx (:res/id e) (:mip e) %1 %2)))
      :wgpu/create-texture-view
      (view! ctx (:res/id e) (:texture-id e) (:desc-bytes e))
      :wgpu/create-sampler
      (copy-in (:desc-bytes e) #(checked (c-sampler ctx (:res/id e) %1 %2)))
      :wgpu/destroy-resource
      (checked (c-destroy-resource ctx (:res/id e)))
      :wgpu/resize
      (checked (c-resize ctx (:width e) (:height e)))
      :wgpu/submit-frame
      (submit! ctx (:cmd-bytes e))
      :wgpu/poll
      (poll! ctx (boolean (:wait? e)))))
  ```

### 4.3 Exact Byte Layouts Used by W3

All records are little-endian and 1-byte aligned (`src/cljc/dao/postgraphics/binary.cljc`):

1. **Pipeline Config (`cfg`, 16 bytes — `binary/encode-cfg`)**:
   - **`FILL_2D` (path fills, path strokes, rects, circles)**:
     | Byte Offset | Type | Value | Meaning |
     |---|---|---|---|
     | `0..3` | `u32` | `1` | `version = 1` |
     | `4..7` | `u32` | `0` | `kind = 0` (`FILL_2D`) |
     | `8` | `u8` | `0` or `1..4` | `color_format` (`0` = swapchain, `1` = `RGBA8_UNORM`, etc.) |
     | `9` | `u8` | `0` or `1` | `depth_attachment` (`1` when pass has `DEPTH24_PLUS`, `0` otherwise) |
     | `10` | `u8` | `0` | `depth_state = 0` (`Always`, depth write disabled) |
     | `11` | `u8` | `0` | `texture_sample_kind = 0` |
     | `12..15` | `4×u8` | `0, 0, 0, 0` | reserved |
   - **`IMAGE_2D` / `TEXT_2D` (glyph-atlas text and `:draw/image`)**:
     Identical 16-byte layout except bytes `4..7` have `u32 kind = 1` (`IMAGE_2D`) and byte `11` has `texture_sample_kind = 0` (filterable color + filtering sampler).

2. **Font Atlas & Image Resource Descriptors (`binary/encode-descriptor`)**:
   - **`:wgpu/create-texture` (`:texture` descriptor, 24 bytes)**:
     `version = 1 (u32)`, `width = 256 (u32)`, `height = 256 (u32)`, `format = 1 (u16, RGBA8_UNORM)`, `usage = 4 (u16, TEXTURE_BINDING; native shim ORs COPY_DST)`, `mip_count = 1 (u32)`, `sample_count = 1 (u32)`. (For the 1×1 white placeholder texture: `width = 1, height = 1`.)
   - **`:wgpu/write-texture`**:
     `:res/id = <tex-id>`, `:mip = 0 (u32)`, `:data-bytes = <frozen 262,144-byte atlas or 4-byte white bytevector>`.
   - **`:wgpu/create-texture-view` (`:view` descriptor, 16 bytes)**:
     `version = 1 (u32)`, `base_mip = 0 (u32)`, `mip_count = 1 (u32)`, `aspect = 0 (u16, color)`, `dimension = 0 (u16, 2D)`.
   - **`:wgpu/create-sampler` (`:sampler` descriptor, 14 bytes)**:
     `version = 1 (u32)`, `mag_filter = 1 (u16, linear)`, `min_filter = 1 (u16, linear)`, `mip_filter = 0 (u16, nearest)`, `address = 0 (u16, ClampToEdge)`, `reserved = 0 (u16)`.

3. **`Packed12F` Vertex Buffer Layout (48 bytes / vertex)**:
   | Byte Offset | Float Index | Type | Attribute | Value for `FILL_2D` (Paths/Shapes) | Value for `IMAGE_2D` (Text/Images) |
   |---|---|---|---|---|---|
   | `0..11` | `0..2` | `3×f32` | `@location(0) position` | `[x_px, y_px, 0.0]` (target-local y-up) | `[x_px, y_px, 0.0]` (target-local y-up) |
   | `12..19` | `3..4` | `2×f32` | `@location(1) uv` | `[0.0, 0.0]` | `[u, v]` (atlas or image UVs) |
   | `20..31` | `5..7` | `3×f32` | `@location(2) normal` | `[0.0, 0.0, 1.0]` | `[0.0, 0.0, 1.0]` |
   | `32..47` | `8..11` | `4×f32` | `@location(3) color` | `[r, g, b, a * cov]` | `[r, g, b, a]` (text) or `[1, 1, 1, opacity * cov]` (image) |

4. **Per-Draw Frame Command Sequence (`cmd` stream — `binary/encode-commands`)**:
   - **For `FILL_2D` draws (`:draw/path`, `:draw/fill-rect`, `:draw/stroke-rect`, `:draw/fill-circle`, `:draw/stroke-circle`)**:
     `BIND_PIPELINE (0x0005)` → `SET_VIEWPORT (0x0003)` → `SET_SCISSOR (0x0004)` → `BIND_VERTEX (0x0006)` → `BIND_UNIFORMS (0x0008)` → `DRAW (0x000B)`.
     *(When a `:draw/path` has both `:fill` and `:stroke`, the fill triangles and stroke triangles are concatenated in paint order—fill first, stroke second—into one `Packed12F` vertex buffer and submitted as a single `DRAW` record.)*
   - **For `IMAGE_2D` / `TEXT_2D` draws (`:draw/text`, `:draw/image`)**:
     `BIND_PIPELINE (0x0005)` → `SET_VIEWPORT (0x0003)` → `SET_SCISSOR (0x0004)` → `BIND_VERTEX (0x0006)` → `BIND_UNIFORMS (0x0008)` → `BIND_TEXTURE (0x0009, slot=0, view_id, sampler_id)` → `DRAW (0x000B)`.

### 4.4 Required Native Wiring, Mock Validation & Headless Readback Orientation (Resolving M7)

1. **`native/jolt-wgpu/src/context.rs:554–560` (`VertexBufferLayout` attachment)**:
   In `context.rs:438`, `module = naga::front::wgsl::parse_str(source)` is already parsed before `create_render_pipeline`. In W3-c, inspect `module.entry_points` for `"vs_main"`: when any function argument (or struct member of an argument) carries `naga::Binding::Location { .. }`, supply the canonical 48-byte `Packed12F` `wgpu::VertexBufferLayout` (`array_stride = 48`, attributes at locations `0..3` with offsets `0, 12, 20, 32` and formats `Float32x3, Float32x2, Float32x3, Float32x4`); when `vs_main` uses only `@builtin(vertex_index)` (as in W0a's `probes/headless_readback.rs`), pass `buffers: &[]`. Zero C ABI symbols or wire formats change.
2. **`src/cljc/dao/postgraphics/mock_wgpu.cljc:88–99` (`:texture` binding check for `kind = 1`)**:
   In `mock_wgpu.cljc:94`, when `:draw` or `:draw-indexed` executes with `(= 1 (:kind pipe))`, add `(b/check! (seq sampled) "Missing texture binding for IMAGE_2D/TEXT_2D")`.
3. **Readback Target Usage (`COPY_SRC`), `SURF_WINDOW` $\to$ `SURF_HEADLESS` Replay-Wiring Contract & Cartesian Y-Up Row Flip (M7 & G5 Replay Ledger)**:
   - In `native/jolt-wgpu/src/context.rs:322`, attaching `SURF_HEADLESS` (`kind = 2`) creates the default surface target (`res_id = 0`) with `wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC` and format `Rgba8Unorm` (`surface_format = 1`, `context.rs:321,331`). Therefore, any frame encoded by `wgpu-renderer/encode-frame` targeting `:default` (`color_id = 0`) on a `SURF_HEADLESS` context can be read back directly with `(wgpu/readback! ctx 0 width height)` (`jolt_wgpu_test_readback(ctx, 0, 0, 0, 0, width, height, ...)`).
   - **Window-to-Headless Replay-Wiring Protocol (`demo/postgraphics_mac.jolt`)**:
     On macOS Metal, `SURF_WINDOW` configures `Bgra8Unorm` (`surface_format = 2`), whereas `SURF_HEADLESS` configures `Rgba8Unorm` (`surface_format = 1`), and `Context::admit` (`context.rs:108`) enforces that no `:res/id` is ever reused within the same `ctx` (`self.used.insert(id)`). Therefore, when `pixel-check!` transitions a live context `ctx` from `SURF_WINDOW` to `SURF_HEADLESS`, it **must not** replay the window's `Bgra8Unorm` pipeline IDs or reset `renderer-state` to `initial-state` (`:next-res = 1`) on the same `ctx`. Instead, `pixel-check!` executes:
     1. `(gpu/checked (gpu/c-detach ctx))` and `(gpu/attach! ctx 2 width height (binary/frozen []))` — which queues the `surface_reconfigured` poll record (`:surface-format 1`, `:width width`, `:height height`).
     2. Drain `(gpu/poll! ctx false)` and fold the `:wgpu/surface-reconfigured` event through `(renderer/handle-event s event)` (`wgpu_renderer.cljc:165`), which updates `:surface-format` to `1` (`RGBA8_UNORM`) and clears `:pipeline-ids {}` while **preserving `:next-res`, `:static-buffers`, `:static-textures`, and the font atlas `:res/id`s** already resident in `ctx.resources`.
     3. Call `(renderer/encode-frame s lowered metadata)` → `(gpu/run-effects! ctx effects)` → `(gpu/poll! ctx true)` → `(gpu/readback! ctx 0 width height)`. This mints fresh `RGBA8_UNORM` pipelines at strictly increasing `:next-res` IDs, reuses the cached vertex buffers and font atlas without `-2` ID collisions, and submits a valid `RGBA8_UNORM` pass to `res_id = 0`.
   - **Row-Orientation Mapping**: `dao.postgraphics` 2D coordinates are Cartesian **y-up** $(x, y) \in [0, W) \times [0, H)$ where $(0, 0)$ is the bottom-left corner. The orthographic matrix $P_{\text{ortho}}(W, H)$ maps $y = 0$ to WebGPU NDC $y_{\text{ndc}} = -1$ (bottom of the texture) and $y = H$ to $y_{\text{ndc}} = +1$ (top of the texture). Because `copy_texture_to_buffer` (`context.rs:649–693`) copies row `0` from the **top** of the texture ($y_{\text{ndc}} = +1$), the pixel center $(x + 0.5, y + 0.5)$ for integer Cartesian pixel indices $x \in [0, W - 1], y \in [0, H - 1]$ maps to readback row $y_{\text{rb}}$ and byte offset:
     $$x_{\text{rb}} = x, \quad y_{\text{rb}} = (H - 1) - y, \quad \text{byte\_offset}(x, y) = 4 \cdot \left(((H - 1) - y) \cdot W + x\right)$$
   - Both `raster/render-2d!` and the readback assertion helper `(pixel-at-cartesian data width height x y)` use this exact mapping so all gate coordinates in Gates G2, G3, G4, and G5 are stated in canonical Cartesian y-up pixel coordinates $(x, y)$.

---

## 5. WGSL Shaders (`dao.postgraphics.wgsl`)

All W3 shaders live in `src/cljc/dao/postgraphics/wgsl.cljc` and are selected by `(wgsl/shader-for-cfg decoded-cfg)`. Because every 2D draw's vertices are emitted in target-local y-up pixel coordinates $[0, W] \times [0, H]$, the draw's 192-byte uniform slice stores:
- `mvp` = $P_{\text{ortho}}(W, H)$ (`[(/ 2.0 width) 0 0 0  0 (/ 2.0 height) 0 0  0 0 1 0  -1 -1 0 1]`, matching `wgpu_renderer.cljc:89`),
- `model` = `identity-mat4`,
- `modelInv` = `identity-mat4`.

### 5.1 Pipeline Kind `0`: `FILL_2D` (`solid-2d` — Paths, Rects, Circles)

```wgsl
struct Uniforms {
  mvp      : mat4x4<f32>,
  model    : mat4x4<f32>,
  modelInv : mat4x4<f32>,
};

@group(0) @binding(0) var<uniform> u : Uniforms;

struct VSIn {
  @location(0) position : vec3<f32>,
  @location(1) uv       : vec2<f32>,
  @location(2) normal   : vec3<f32>,
  @location(3) color    : vec4<f32>,
};

struct VSOut {
  @builtin(position) position : vec4<f32>,
  @location(0) color : vec4<f32>,
};

@vertex
fn vs_main(input : VSIn) -> VSOut {
  var out : VSOut;
  out.position = u.mvp * vec4<f32>(input.position, 1.0);
  out.color = input.color;
  return out;
}

@fragment
fn fs_main(input : VSOut) -> @location(0) vec4<f32> {
  return clamp(input.color, vec4<f32>(0.0), vec4<f32>(1.0));
}
```

### 5.2 Pipeline Kind `1`: `IMAGE_2D` (`text-2d` & `image-2d`)

```wgsl
struct Uniforms {
  mvp      : mat4x4<f32>,
  model    : mat4x4<f32>,
  modelInv : mat4x4<f32>,
};

@group(0) @binding(0) var<uniform> u    : Uniforms;
@group(1) @binding(0) var          tex  : texture_2d<f32>;
@group(1) @binding(1) var          samp : sampler;

struct VSIn {
  @location(0) position : vec3<f32>,
  @location(1) uv       : vec2<f32>,
  @location(2) normal   : vec3<f32>,
  @location(3) color    : vec4<f32>,
};

struct VSOut {
  @builtin(position) position : vec4<f32>,
  @location(0) uv    : vec2<f32>,
  @location(1) color : vec4<f32>,
};

@vertex
fn vs_main(input : VSIn) -> VSOut {
  var out : VSOut;
  out.position = u.mvp * vec4<f32>(input.position, 1.0);
  out.uv = input.uv;
  out.color = input.color;
  return out;
}

@fragment
fn fs_main(input : VSOut) -> @location(0) vec4<f32> {
  let texColor = textureSample(tex, samp, input.uv);
  return clamp(texColor * input.color, vec4<f32>(0.0), vec4<f32>(1.0));
}
```

### 5.3 Alpha & Analytical Coverage Approximation Contract (Resolving M3, C1, C2 & L6)

1. **Straight-Alpha Representation**: Producers author colors as straight-alpha sRGB tuples `[r g b a]` (`dao.postgraphics.md:418–423`). Neither the vertex packer nor the fragment shader pre-multiplies `.rgb` by `.a`.
2. **Exact Straight-Edge & $90^\circ$-Corner Coverage vs. Bounded Non-$90^\circ$ / Acute-Corner Approximation**:
   - In `FILL_2D`, the CPU tessellator sets `vertex.color = [r, g, b, a * cov]`:
     - Along any straight edge (Case 1 perpendicular edge rectangles and Case 2a straight thin strips), the linear ramp computes the exact 1D box-filter coverage ($\text{cov}(d) = 0.5 - d$ for Case 1; the B6 trapezoid for Case 2a).
     - At axis-aligned $90^\circ$ convex corners (Case 1 $K_c \times K_c$ piecewise-linear triangle corner patches with $K_c = 4$), $\text{cov}(u_a, v_b) = \text{Area}(B_{X(u_a, v_b)} \cap W_{P_j}) = u_a \cdot v_b$ reproduces the exact 2D box-filter product area $\text{Area}(\Omega \cap B_{px,py})$ at all quarter-pixel grid nodes ($\Delta = 0$) and has a proven worst-case piecewise-linear triangle interpolation error of $\frac{1}{4 K_c^2} = \frac{1}{64} \approx 3.98/255 < 4/255$ across arbitrary sub-pixel offsets (§2.3-4 Case 1, **resolving C1 & L6**).
     - At non-$90^\circ$ convex corners ($\theta_j \ne 90^\circ$, **resolving C2**): the 4-quadrant $K_c = 4$ piecewise-linear triangle corner patch places node $(2, 2)$ at the exact Pass 1 corner apex $X(0.5, 0.5) = P_j$ (for all $\theta_j \ge 28.07^\circ$) and evaluates exact 2D box-filter wedge coverage $\text{cov}(u_a, v_b) = \text{Area}(B_{X(u_a, v_b)} \cap W_{P_j})$ at all 9 interior nodes, yielding **zero node error ($\Delta = 0$)** whenever a pixel center coincides with $P_j$ (e.g., exact $0.125$ at a pixel-centered $45^\circ$ apex vs. $0.250$ under an ungeneralized $90^\circ$ product). Across arbitrary sub-pixel phase offsets for non-$90^\circ$ corners with $\theta_j \in [45^\circ, 135^\circ]$ (where $\ell_j = 0.5\cot(\theta_j / 2) \le 1.2071\text{ px}$), combining piecewise-linear interpolation across the $\ell_j / 2$ sub-quads with the 1D Euclidean-distance ramp along the $u = 1$ / $v = 1$ handoff edges bounds worst-case per-pixel deviation against exact 2D pixel-square area to $\max |\Delta c| \le 12/255$ ($\approx 0.047$) with neighborhood mean absolute error $\le 1/255$. For sharper acute corners ($\theta_j < 45^\circ$, beveled at the v3 miter limit $\ell_{\max} = 2.0\text{ px}$ below $\theta_j = 28.07^\circ$), bevel/miter/round stroke joins, caps, and curved thin strips ($O(h \cdot \kappa)$ curvature bias, **L3**), the explicit acute-corner tolerance ledger in §7.3 applies, while GPU-vs.-CPU (`raster/render-2d!`) parity on the emitted `Packed12F` triangle stream remains $\le 4/255$ per pixel across all corners and edges (§6 Gate G3-2).
   - In `IMAGE_2D` / `TEXT_2D`, the glyph atlas stores $16 \times 16$ supersampled (257-level), 8-bit quantized coverage `[1.0, 1.0, 1.0, cov]` and `vertex.color` carries `[r, g, b, a]`, so `texColor * input.color` produces `[r, g, b, a * cov(u, v)]`. (For rotated `:draw/image` quads in §3.4-3, the $\pm 0.5\text{-px}$ outer AA skirt is an intentional anti-aliasing extension over v1's 2D primitive list, **L7**.)
3. **Hardware Source-Over Blend**: `context.rs:432` configures `wgpu::BlendState::ALPHA_BLENDING` (`color: {SrcAlpha, OneMinusSrcAlpha}`, `alpha: {One, OneMinusSrcAlpha}`) on non-sRGB `RGBA8_UNORM` / `BGRA8_UNORM` views, realizing v1/v3's straight-alpha sRGB source-over blend.

---

## 6. Falsifiable W3 Acceptance Gates

Every W3 slice is gated by quantitative, falsifiable assertions across pure `.cljc` unit tests (running on both the JVM lane `clojure -M:test` and the new Jolt lane `bb test:jolt-postgraphics`), headless GPU readback (`jolt_wgpu_test_readback`), and the live macOS SDL3 window demo:

| Gate | Slice | Scope & Runner | Falsifiable Assertion |
|---|---|---|---|
| **G1: Curve Flatness, Grid Snap, Non-Zero Winding & Absolute Fill-AA Ground Truth** | **W3-b1** | `test/dao/postgraphics/path_test.cljc` (JVM + `bb test:jolt-postgraphics`) | 1. **Flatness**: For `:quad-to` and `:cubic-to` curves (including S-curves with inflection points, cusps, and $P_0 = P_1$ loops) under identity, $8\times$ zoom, and anisotropic `[5.0 1.2]` scale, every emitted line segment's maximum screen-space deviation from $B(t)$ is $\le 0.25 + 10^{-6}\text{ px}$, and subdivision terminates within depth $\le 16$.<br>2. **Snap-First Invariant**: Input segments with vertices separated by $2 \times 10^{-6}\text{ px}$ (or rounding to the same $2^{-16}\text{-px}$ lattice point) snap before coalescing and emit zero degenerate ($L = 0$) edges.<br>3. **Non-Zero vs. Even-Odd**: A self-intersecting 5-pointed CW star and two same-orientation concentric CW squares each have interior winding $W = +2 \ne 0$ at their center; assert the center point is covered by a core triangle with $\alpha_{\text{cov}} = 1.0$ (falsifying even-odd). Two opposite-orientation concentric squares (outer CW $W = +1$, inner CCW $\delta_w \to -1$, net hole $W = 0$) produce $0$ core triangles inside the hole and a $1.0\text{-px}$ AA fringe on both perimeters.<br>4. **Absolute Analytical Fill-Coverage Fixtures (`N1`–`N5`, `C1`, `C2`, `L5`, evaluated against closed-form box-filter ground truth, not vertex-to-vertex parity)**:<br>  - *Long straight edge profile*: Horizontal fill edge at signed perpendicular distances $d \in \{-0.4, -0.2, 0.0, +0.2, +0.4\}\text{ px}$ from pixel center $(32.5, 32.5)$ samples coverage $\{0.90, 0.70, 0.50, 0.30, 0.10\} \pm 1/255$.<br>  - *Short flattened edge (`L = 0.5` px collinear & `L = 0.5` px adjacent to a $90^\circ$ turn, `N3` & `L5` regression)*: Fill boundary subdivided into $0.5\text{-px}$ segments along $y = 32.5$ ($d = 0.0$ at pixel center $(32.5, 32.5)$) samples coverage $0.50 \pm 1/255$, and a $0.5\text{-px}$ edge immediately followed by a $90^\circ$ corner emits non-twisted, positive-area perpendicular core-edge fringe triangles and a valid corner patch.<br>  - *`1.5 × 1.5` px compact square (`N2` & `C1` $90^\circ$ convex-corner regression)*: Filled square $[31.75, 33.25]^2$ centered at $(32.5, 32.5)$ samples center pixel $(32, 32)$ at $1.00 \pm 1/255$, all four axial edge neighbors $(32, 31), (32, 33), (31, 32), (33, 32)$ at $0.250 \pm 1/255$, all four diagonal corner pixels $(31, 31), (33, 31), (31, 33), (33, 33)$ at $0.0625 \pm 1/255$ (via the $K_c = 4$ convex-corner piecewise-linear triangle patch, falsifying the 1D miter's $0.25$), and $3 \times 3$ pixel sum $2.250 \pm 3/255$ (with max per-pixel error $\le 4/255$ across arbitrary sub-pixel offsets of the $90^\circ$ square).<br>  - *`45°` acute-tip right triangle (`C2` non-$90^\circ$ convex-corner regression)*: Filled right triangle $T_{45}$ with vertices $P_0 = (2.5, 2.5)$ ($\theta_0 = 45^\circ$ acute apex at pixel center $(2, 2)$), $P_1 = (12.5, 2.5)$ ($\theta_1 = 90^\circ$), and $P_2 = (12.5, 12.5)$ ($\theta_2 = 45^\circ$) samples the $45^\circ$ apex pixel $(2, 2)$ at exact 2D box-filter wedge area $0.125 \pm 1/255$ (via node $(2, 2)$ at $X(0.5, 0.5) = P_0$ of the 4-quadrant piecewise-linear triangle corner patch, falsifying both the ungeneralized $90^\circ$ product's $0.250$ and the unextended core cut's $0.000$), samples the $90^\circ$ corner pixel $(12, 2)$ at $0.250 \pm 1/255$ and diagonal edge pixel $(3, 3)$ at $0.500 \pm 1/255$, and across sub-pixel translations $(\delta x, \delta y) \in \{0.0, 0.25, 0.50\}^2$ of $T_{45}$ matches exact 2D pixel-square intersection area within $\le 12/255$ per pixel and $\le 1/255$ mean absolute error.<br>  - *Small sub-pixel disk of radius `r = 0.4` px (`N2` & `L1` 2D island regression)*: `:draw/fill-circle {:center [32.5 32.5] :radius 0.4}` ($N = 48$) samples center pixel $(32, 32)$ coverage $\pi (0.4)^2 \approx 0.503 \pm 1/255$ (falsifying $h = r = 0.400$).<br>  - *Thin `0.4` px and `0.8` px ribbons (`N1` profile & energy-conservation regression)*: Horizontal filled ribbon of thickness $h = 0.4\text{ px}$ centered at $y_0 = 32.20$ (so pixel center $y = 32.5$ sits at the exact plateau edge $|d| = 0.30 = (1-h)/2$) samples coverage $0.40 \pm 1/255$ (falsifying r2's $0.32$), samples $0.20 \pm 1/255$ at $|d| = 0.50\text{ px}$ ($y_0 = 32.0$), and has vertical column sum $\sum_{y=30}^{34} \alpha(32, y) = 0.40 \pm 2/255$ across sub-pixel placements $y_0 \in \{32.0, 32.2, 32.5\}$; for $h = 0.8\text{ px}$, column sum is $0.80 \pm 2/255$ (falsifying r2's $1.04$).<br>  - *Dumbbell with `0.4` px thin neck (`N4` local-fallback regression)*: Single closed contour comprising two $10 \times 10\text{ px}$ pads ($x \in [4, 14]$ and $x \in [34, 44], y \in [27.5, 37.5]$) connected by a $0.4\text{-px}$ neck ($x \in [14, 34], y \in [32.3, 32.7]$) samples pad centers $(9.5, 32.5)$ and $(39.5, 32.5)$ at $1.00 \pm 1/255$ and neck midpoint $(24.5, 32.5)$ at plateau coverage $0.40 \pm 1/255$ with neck column sum $0.40 \pm 2/255$. |
| **G2a: V3 Bytecode Stroke Contract & Sub-Pixel Boundary Conservation** | **W3-c / W3-d** | `test/dao/postgraphics/w3_oracle_test.cljc` (JVM + Jolt headless readback) | Through `:draw/path` bytecode lowering (fixed v3 `:join :bevel`, `:cap :butt`):<br>1. **V3 Butt Cap**: Open horizontal path `[[:move-to 20 32] [:line-to 44 32]]` with `:stroke-width 8.0` covers Cartesian pixels $x \in [20, 43], y \in [28, 35]$; pixels at $(17, 32)$ and $(46, 32)$ read background (`alpha = 0`).<br>2. **V3 Bevel Join**: L-corner `[[:move-to 16 16] [:line-to 48 16] [:line-to 48 48]]` with `:stroke-width 10.0` leaves the miter tip pixel $(52, 12)$ uninked (`alpha = 0`).<br>3. **Fill-Before-Stroke**: `:draw/path` with `:fill [1 0 0 1] :stroke [0 0 1 1] :stroke-width 6.0` reads red `[255 0 0 255] ± 1` in the interior and blue `[0 0 255 255] ± 1` on the perimeter centerline.<br>4. **Screen-Pixel Stroke & Anisotropic Circle Invariance**: Under `[:transform/push {:scale [4.0 2.0]}]`, `:draw/stroke-circle {:center [16 16] :radius 6 :stroke-width 2.0}` renders an ellipse with semi-axes $24\text{ px} \times 12\text{ px}$ and an isotropic $2.0\text{-px}$ screen stroke width along both axes.<br>5. **Sub-Pixel Boundary-Centered Stroke (B6)**: Horizontal path `[[:move-to 10 32.0] [:line-to 54 32.0]]` with `:stroke-width 0.5` centered on the pixel boundary $y = 32.0$ (between pixel row $y = 31$ at center $31.5$ and row $y = 32$ at center $32.5$) inks **both** rows $y = 31$ and $y = 32$ with coverage alpha $0.25 \pm 2/255$ (summing to $0.50 = w$, never disappearing). |
| **G2b: Parameterized `path/expand-stroke` Unit Gate** | **W3-b2** | `test/dao/postgraphics/path_test.cljc` (JVM + `bb test:jolt-postgraphics`) | Calling `dao.postgraphics.path/expand-stroke` directly at unit level:<br>1. `:join :miter` on the $90^\circ$ L-corner ($\mu = \sqrt{2} \le 4.0$) reaches the miter apex $(48 + w/2, 16 - w/2)$ and covers $(52, 12)$, whereas at an acute $20^\circ$ turn ($\mu \approx 5.76 > 4.0$) it falls back to `:bevel`.<br>2. `:join :round` and `:cap :round` arc vertices lie within $0.25\text{ px}$ of radius $r_{\text{core}}$ / $r_{\text{outer}}$.<br>3. `:cap :square` extends longitudinally by $\pm w/2$ past the endpoints, covering $(17, 32)$ and $(46, 32)$ on the $[20, 32] \to [44, 32]$ fixture.<br>4. `:draw/image` `:image/fit` (`:fill`, `:contain`, `:cover`, `:none`) and `:image/placeholder` produce exact destination quad bounds, UVs, and opacity colors. |
| **G3: GPU Readback vs. CPU Rasterizer & Analytical Ground-Truth Oracle** | **W3-d** | `test/dao/postgraphics/w3_oracle_test.cljc` (`SURF_HEADLESS` $128 \times 128$, `res_id = 0`) | 1. **Closed-Form Ground-Truth Verification on GPU Readback (`N5`, `C1`, `C2`)**: Run all seven G1-4 analytical fill-coverage fixtures (long edge at $d \in \{-0.4..0.4\}$, short $L = 0.5\text{ px}$ edge, $1.5 \times 1.5$ $90^\circ$ square, $45^\circ$ acute-tip right triangle $T_{45}$, $r = 0.4$ sub-pixel disk, $0.4\text{ px}$ & $0.8\text{ px}$ ribbons, and $0.4\text{-px}$-neck dumbbell) through `wgpu-renderer/encode-frame` → `wgpu/run-effects!` → `jolt_wgpu_test_readback` and assert each named pixel against the closed-form box-filter ground-truth formula within $\pm 2/255$ at the grid-aligned fixture nodes ($\le 4/255$ across arbitrary sub-pixel offsets on the $90^\circ$ square; $\le 12/255$ across arbitrary sub-pixel offsets on the $45^\circ$ right triangle $T_{45}$ with mean absolute error $\le 1/255$).<br>2. **Composite Scene GPU vs. `raster/render-2d!` Parity**: On a $128 \times 128$ `RGBA8_UNORM` frame containing a self-intersecting filled/stroked Bézier path, an anisotropically scaled stroked circle, a clipped filled rect, a `:draw/image` (`:contain`), and a `:draw/text` run (comparing GPU readback against `raster/render-2d!` over the same `Packed12F` vertex stream):<br>  - Solid interior and background pixels: $\max |\Delta c| \le 1/255$ per channel.<br>  - Analytical-AA fringe and bilinear glyph/image pixels: $\max |\Delta c| \le 4/255$, $\ge 99\%$ of frame pixels within $\pm 2/255$, and whole-frame RMSE $\le 1.5/255$. |
| **G4: Text Metrics & `:start` / `:center` / `:end` Alignment** | **W3-a (unit) / W3-d (readback)** | `test/dao/postgraphics/font_test.cljc` + `w3_oracle_test.cljc` | 1. **Portable Astral Scalar Advance (M1)**: Using `s = (str "A" (dao.host.text/units->string [0xD83D 0xDE80]) "B")` (3 Unicode scalar values: `U+0041`, `U+1F680`, `U+0042`), `(font/measure-text-advance s 20.0 "monospace")` returns `36.0` ($3 \times 12.0\text{ px}$) identically on JVM, Jolt, JS, and Dart.<br>2. **Alignment Symmetry (W3-d readback)**: Render `"DAO"` at `:position [64 64] :font-size 20.0` ($W_{\text{run}} = 36.0\text{ px}$) under `:align :start`, `:align :center`, and `:align :end`. Assert from readback that the horizontal ink bounding box $[x_{\min}, x_{\max}]$ shifts by exact integer deltas $\Delta x = -18\text{ px}$ for `:center` and $\Delta x = -36\text{ px}$ for `:end` relative to `:start`.<br>3. **Transform Scale/Rotation Invariance**: Under `{:translate [10 20] :scale [2.5 2.5] :rotate 0.6}`, `:draw/text` emits upright unscaled glyph quads (`12.0 × 20.0` at `:font-size 20`) anchored at the transformed baseline point. |
| **G5: Live macOS Window Text + Path Frame** | **W3-d** | `demo/postgraphics_mac.jolt` (`bb demo:postgraphics-mac --frames 300 --auto-close`) | Extend `demo/postgraphics_mac.jolt` to drive `lowering/lower-frame` → `wgpu-renderer/encode-frame` → `wgpu/run-effects!` for an $800 \times 600$ scene combining `:frame/clear`, `:draw/fill-rect`, a curved + self-intersecting `:draw/path` (with `:fill` and `:stroke`), and three `:draw/text` runs (`:start`, `:center`, `:end`). After presenting 300 live window frames (`Bgra8Unorm`), `pixel-check!` follows §4.4's replay-wiring protocol: detach window → attach `SURF_HEADLESS` (`kind = 2`, `800 × 600`, `Rgba8Unorm`, `res_id = 0` with `COPY_SRC`) → drain `(gpu/poll! ctx false)` and fold `:wgpu/surface-reconfigured {:surface-format 1}` into `renderer/handle-event` (invalidating `:pipeline-ids` so fresh `RGBA8_UNORM` pipelines mint at advancing `:next-res` IDs while reusing resident vertex buffers and the font atlas in `ctx.resources`) → `encode-frame` → `wgpu/run-effects!` → `readback!` on `res_id = 0` with §4.4's Cartesian y-up row mapping, asserting background, rect, path fill, path stroke, and glyph ink pixels within $\pm 1/255$ (`exit 0`). |
| **G6: Atlas & Buffer Caching + Device-Lost Recovery** | **W3-c** | `test/dao/postgraphics/wgpu_renderer_test.cljc` (JVM + `bb test:jolt-postgraphics`) | Over 100 consecutive frames of a path + text + image scene in `mock_wgpu.cljc`, assert:<br>- `1` `:wgpu/create-texture` and `1` `:wgpu/write-texture` for the glyph atlas on frame 1; `0` texture creations/writes on frames `2..100`.<br>- `0` vertex `:wgpu/write-buffer` effects on frames `2..100` (static vertex buffers cached; only the per-frame uniform arena `:wgpu/write-buffer` + `:wgpu/submit-frame` emit).<br>- On `:wgpu/device-lost` followed by `:wgpu/ready` (`:device-epoch 2`), the atlas, static textures, pipelines, and vertex buffers re-mint with strictly higher `:res/id`s from retained frozen bytes. |

---

## 7. Slice Plan, Open Decisions & Risks

### 7.1 Implementation Slice Plan (`W3-a`, `W3-b1`, `W3-b2`, `W3-c`, `W3-d`)

1. **Slice W3-a — Font Atlas, `dao.host.text/code-points` Metrics & Lowering Prerequisite (`font.cljc`, `lowering.cljc`, `bb.edn`)**:
   - Author `tools/gen_monospace_atlas.clj` and `src/cljc/dao/postgraphics/font.cljc` (96-glyph $16 \times 16$ supersampled 8-bit RLE coverage table, `atlas-rgba-bytes`, `glyph-advance-texels`, `measure-text-advance` over `dao.host.text/code-points`, `line-height`, `text-quad-vertices`).
   - Update `src/cljc/dao/postgraphics/lowering.cljc`: retire `count * 0.6` (`r4` §2.1-1) in favor of `font/measure-text-advance`, emit `:baseline-x`/`:baseline-y` alongside `:screen-x`/`:screen-y`, reconcile default text color to `[1.0 1.0 1.0 1.0]`, and enforce strict `:draw/path` segment grammar (including post-`[:close]` rejection and unconditional validation before no-op elision) and `:image/src-rect` validation.
   - Add `test:jolt-postgraphics` to `bb.edn` (running `src/dev/jolt_test_runner.clj` under `$JOLT_HOME/bin/jolt -Srepro -M:jolt:jolt-test` over the `dao.postgraphics.*` test suites).
   - *Gate*: `test/dao/postgraphics/font_test.cljc` + `lowering` tests green on JVM and `bb test:jolt-postgraphics` (Gate G4 unit assertions).
2. **Slice W3-b1 — Pure `.cljc` 2D Path Flattening, Non-Zero Winding Sweep Triangulation & Analytical-AA Fill Core/Fringe/Corners (`path.cljc` fill half)**:
   - Author the curve flattening (`0.25 px`, `MAX_SUBDIV_DEPTH = 16`), $2^{-16}\text{-px}$ snap-first subpath assembly, pairwise intersection splitting + post-split re-pruning, Pass 1 non-zero-winding sweep triangulator, oriented exterior boundary extractor, Pass 2 morphological-erosion ($W_{\text{in}} < 0$) local core classification, Case 1 perpendicular core-edge fringe rectangles + 4-quadrant $K_c = 4$ convex-corner piecewise-linear triangle patches ($\text{cov}(u_a, v_b) = \text{Area}(B_{X(u_a, v_b)} \cap W_{P_j})$ at interior nodes), Case 2a (1D thin strip/neck B6 box-filter trapezoid), and Case 2b (2D sub-pixel island per-triangle Sutherland–Hodgman pixel-box area) in `src/cljc/dao/postgraphics/path.cljc`.
   - *Gate*: `test/dao/postgraphics/path_test.cljc` (Gate G1, including G1-4 closed-form analytical coverage fixtures for edges, short-edge turns, `1.5×1.5` $90^\circ$ square corners, $45^\circ$ acute-tip right triangle $T_{45}$, sub-pixel disk, ribbons, and dumbbell neck) green on JVM and `bb test:jolt-postgraphics`.
3. **Slice W3-b2 — Pure `.cljc` Stroke Expansion & Unified 2D Shape / Image Packing (`path.cljc` stroke & primitives half)**:
   - Extend `src/cljc/dao/postgraphics/path.cljc` with `expand-stroke` (unified box-filter trapezoid $r_{\text{core}} = |w - 1|/2$, $r_{\text{outer}} = (w + 1)/2$, $\alpha_{\text{peak}} = \min(1, w)$; `:bevel`/`:miter`/`:round` joins; `:butt`/`:square`/`:round` caps; translucent `src.a < 1.0` CW contour union via `triangulate-nonzero`), plus `Packed12F` packers for `:draw/path` (fill-before-stroke), `:draw/fill-rect`, `:draw/stroke-rect`, `:draw/fill-circle` / `:draw/stroke-circle` ($\sigma_{\max}(A)$ local-space $N \ge 48$ ellipse construction), and `:draw/image` (`math/image-fit-rect` + placeholder/opacity/UV quad construction).
   - *Gate*: `test/dao/postgraphics/path_test.cljc` (Gate G2b unit suite) green on JVM and `bb test:jolt-postgraphics`.
4. **Slice W3-c — WGSL Shaders, Renderer Integration, `wgpu.jolt` Effect Interpreter & Native `VertexBufferLayout` (`wgsl.cljc`, `wgpu_renderer.cljc`, `mock_wgpu.cljc`, `wgpu.jolt`, `context.rs`)**:
   - Author `src/cljc/dao/postgraphics/wgsl.cljc` (`FILL_2D` kind `0`, `IMAGE_2D`/`TEXT_2D` kind `1`, and `shader-for-cfg`).
   - Update `src/cljc/dao/postgraphics/wgpu_renderer.cljc`: generalize `:pipeline-ids` cache key to include `kind`; encode all v1 2D ops and `:draw/text`; manage per-epoch font atlas texture/view/sampler, 1×1 white placeholder texture, and `:static-textures`; memoize static 2D vertex buffers.
   - Update `src/cljc/dao/postgraphics/mock_wgpu.cljc` to enforce `@group(1)` texture binding on pipeline kind `1`.
   - Update `src/jolt/dao/postgraphics/wgpu.jolt` to add `execute-effect!` / `run-effects!` (resolving 16-byte `:cfg-bytes` to WGSL via `wgsl/shader-for-cfg`).
   - Update `native/jolt-wgpu/src/context.rs:558` to attach the 48-byte `Packed12F` `wgpu::VertexBufferLayout` whenever `vs_main` declares `@location(_)` inputs.
   - *Gate*: `test/dao/postgraphics/wgpu_renderer_test.cljc` (Gate G6) green on JVM and `bb test:jolt-postgraphics`, plus `bb probe:jolt-wgpu` (`cargo test`) green.
5. **Slice W3-d — CPU 2D Oracle Parity, Closed-Form Ground Truth & Live macOS Window Demo (`raster.cljc`, `w3_oracle_test.cljc`, `demo/postgraphics_mac.jolt`)**:
   - Add `render-2d!` to `src/cljc/dao/postgraphics/raster.cljc` and author `test/dao/postgraphics/w3_oracle_test.cljc` verifying headless `jolt_wgpu_test_readback` (`res_id = 0` on `SURF_HEADLESS`, mapped via §4.4) against both the closed-form analytical box-filter ground-truth battery (G3-1) and `raster/render-2d!` (G3-2).
   - Upgrade `demo/postgraphics_mac.jolt` (`bb demo:postgraphics-mac`) to render the live W3 path + aligned text scene via `wgpu/run-effects!` and execute `pixel-check!` using §4.4's `SURF_WINDOW` (`Bgra8Unorm`) $\to$ `SURF_HEADLESS` (`Rgba8Unorm`) `poll!` + `renderer/handle-event` pipeline re-mint protocol.
   - *Gate*: Gates G2a, G3, G4 (readback), and G5 green on JVM and Jolt.

### 7.2 Open Decisions

- **Bitmap Coverage Atlas vs. SDF / MSDF for Large Display Typography (Open)**: W3 uses a 256-level area-integrated coverage bitmap atlas (`16 × 32` cell, `20.0 px` native EM height) stored in `RGBA8_UNORM`, satisfying v3's screen-space text contract at standard UI/HUD sizes (`10–28 px`) without SDF corner-rounding artifacts. Whether a future slice adds an MSDF atlas for large display typography (`> 48 px`), or relies on v3's recommendation to pre-rasterize large/transformed text into `:draw/image`, remains **Open**.
- **Proportional Fonts, Kerning (`GPOS`) & Host Font-Byte Acquisition (Open)**: V3 scopes `:draw/text` to LTR single-style runs, leaves kerning and glyph outlines host-specific, and mandates fallback to System Monospace whenever upstream metric parity is not guaranteed (`dao.postgraphics.v3.md:141–186`). Admitting custom `.ttf`/`.otf` font bytes over `dao.stream` into a pure `.cljc` shaper remains **Open** (`r4` §10.2).
- **Exposing `:stroke-join`, `:stroke-cap`, and `:miter-limit` in Bytecode Validation (Open)**: V3 fixes `:bevel` joins and `:butt` caps in the `:draw/path` bytecode contract (`dao.postgraphics.v3.md:298–316`). `dao.postgraphics.path/expand-stroke` implements `{:bevel :miter :round}` joins and `{:butt :square :round}` caps internally (tested by Gate G2b), while exposing those keys on `:draw/path` ops is deferred to a post-v4 bytecode revision (**Open**).
- **Consolidation with `src/cljc/datomworld/demo/earth_moon_mac.cljc` (Open)**: The merged tree (`origin/master` @ `5216f1d2`) contains `demo/postgraphics_mac.jolt` and `src/cljc/datomworld/demo/earth_moon_{scene,runner}.cljc`, whereas `src/cljc/datomworld/demo/earth_moon_mac.cljc` has not yet landed on master. W3-d grounds its live-window acceptance gate in `demo/postgraphics_mac.jolt`; once W4 lands 3D mesh pipelines in `wgpu-renderer` and `earth_moon_mac.cljc` is commissioned, the W3 HUD text/path overlay composes directly into the same pass stream.

### 7.3 Risks & Mitigations

- **Sweep-Line Robustness on Coincident / Near-Tangent Edges**:
  - *Risk*: Floating-point rounding in segment intersections can perturb event ordering on near-tangent Bézier subdivisions or coincident subpath edges.
  - *Mitigation*: Snap flattened coordinates and computed intersection points to the $2^{-16}\text{-px}$ fixed-point lattice before coalescing and active-edge insertion, re-prune zero-length split segments, merge collinear overlaps within `EPSILON = 1.0e-6` by summing $\delta_w \in \{+1, -1\}$, and cap subdivision depth at `MAX_SUBDIV_DEPTH = 16`.
- **Non-$90^\circ$ & Acute Convex-Corner Tolerance Ledger (`C2`)**:
  - *Risk*: At non-$90^\circ$ convex corners ($\theta_j \ne 90^\circ$), the Pass 2 eroded core vertex $Q_j$ recedes from the Pass 1 apex $P_j$ by $0.5\cot(\theta_j / 2)$ along each edge, and an ungeneralized $90^\circ$ product $\text{cov}(u, v) = u \cdot v$ overestimates acute apex coverage (e.g., $0.250$ vs. exact $0.125$ at a $45^\circ$ apex).
  - *Mitigation & Scope*: §2.3-4 Case 1 generalizes the $K_c = 4$ piecewise-linear triangle corner patch to 4 convex macro-quadrants anchored at the true apex $X(0.5, 0.5) = P_j^{\text{eff}}$ ($\ell_j = \min(0.5\cot(\theta_j / 2), 2.0)$) with exact 2D Sutherland–Hodgman pixel-square wedge coverage $\text{cov}(u_a, v_b) = \text{Area}(B_{X(u_a, v_b)} \cap W_{P_j})$ at the 9 interior nodes and 1D ramp handoffs on $u = 1$ / $v = 1$. This preserves exact identity with the $90^\circ$ construction ($\max |E_{90^\circ}| = 1/64 < 4/255$ across all sub-pixel offsets), eliminates apex node bias at pixel-centered non-$90^\circ$ corners for $\theta_j \ge 28.07^\circ$ ($0/255$ error at the $45^\circ$ apex), and bounds arbitrary sub-pixel phase error for $\theta_j \in [45^\circ, 135^\circ]$ to $\le 12/255$ per pixel ($\le 1/255$ mean absolute error). For needle-acute tips with $\theta_j < 45^\circ$, tangential sub-quad length grows as $\ell_j / 2 = 0.25\cot(\theta_j / 2)$ up to the miter-limit bevel clamp $\ell_{\max} = 2.0\text{ px}$ at $\theta_j = 28.07^\circ$ ($\cot(\theta_j / 2) = 4.0$), trading local tip-bevel truncation below $28.07^\circ$ for bounded triangle aspect ratio and zero miter explosion.
- **Overdraw on Translucent Self-Overlapping Strokes (`src.a < 1.0`) & Sub-Pixel Inter-Component Fringe Overlap (`L4` & `L7`)**:
  - *Risk*: A stroke with translucent alpha (`src.a < 1.0`) whose segments or joins self-overlap would double-blend if emitted as raw per-segment triangle strips; similarly, two separate filled sub-components (or two non-connected boundary loops of a translucent fill) separated by an exterior gap $< 1.0\text{ px}$ have $+0.5\text{-px}$ outer AA fringes (or Case 2a $(1+h)/2$ plateau/skirts) whose filter supports overlap in the gap.
  - *Mitigation & Scope*: As specified in §2.4-5, when `(< (nth stroke-color 3) 1.0)` on a multi-segment or multi-subpath stroke, each segment/join/cap box of half-width $w / 2$ is emitted as a CW contour ($W = +1$) and routed through `triangulate-nonzero` + AA core/fringe erosion so every covered stroke interior pixel is shaded at most once. For separate filled components or non-connected exterior fill boundaries approaching within $< 1.0\text{ px}$ of each other across an exterior gap, their outer $+0.5\text{-px}$ AA fringes composite sequentially via hardware source-over (a standard single-pass geometry-AA trade-off when independent components share a sub-pixel gap).
- **Interpreter-Mode CPU Tessellation Cost on Mobile & Frozen 18-Symbol ABI Boundary (Resolving M8)**:
  - *Risk*: Chez Scheme interpreter mode on iOS (W5) executes $10\text{–}30\times$ slower than macOS JIT (`r4` §10.1).
  - *Mitigation & ABI Constraint*: `wgpu-renderer` memoizes the tessellated `Packed12F` bytevector per structural draw key `[(:op/kind draw) (:op draw) (:model-m draw)]` alongside `:static-buffers`, so steady-state UI/HUD paths and text labels tessellate and upload only on scene change. Note that the `jolt_wgpu_tessellate_path` native fallback mentioned in `r4` §10.1 does **not** exist in `native/jolt-wgpu` and lies **outside the frozen-candidate 18-symbol C ABI** (`layout_version = 1`, `exports.{darwin,linux,ios,android}`); it is therefore **unavailable in W3–W5** and could only be introduced via a separate ABI-versioned slice (`layout_version = 2`) if W5 mobile benchmarks prove memoized `.cljc` tessellation insufficient.
