# Design: `dao.postgraphics.w3` — 2D Path Tessellation & Glyph-Atlas Text on `jolt-wgpu`

Status: **design/plan** (2026-11-29) — Slice W3 design for `dao.postgraphics.wgpu` (`r4` §9 row W3), realizing the `dao.postgraphics` v1 2D vocabulary (`:draw/path`, `:draw/text`, plus unified 2D primitive packing for `:draw/fill-rect`, `:draw/stroke-rect`, `:draw/fill-circle`, `:draw/stroke-circle`, `:draw/image`) and the v3 precision contract (`TESSELLATION_TOLERANCE = 0.25` px, non-zero winding with self-intersections, bevel joins, butt caps, analytical-AA coverage, and `:start` / `:center` / `:end` baseline text alignment) against the merged native stack (`native/jolt-wgpu`, `dao.postgraphics.binary`, `dao.postgraphics.lowering`, `dao.postgraphics.wgpu-renderer`, `dao.postgraphics.wgpu`).

Authorities:
- [dao.postgraphics.wgpu.md](./dao.postgraphics.wgpu.md) (`r4`): §1.1–§1.2 (100% of lowering, tessellation, and glyph packing in portable `.cljc`; Test 2 boundary), §2.1-1 (W3 prerequisite: retire `count * 0.6` advance heuristic), §5 (`cfg`/`cmd`/descriptor binary layouts), §6 (`Packed12F` 48-byte vertex contract, `FILL_2D` and `IMAGE_2D` pipelines, non-sRGB UNORM source-over blending), §7 (namespaces and `:f32-bits` seam), §9 (W3 gate row), §10.1–§10.2 (embedded monospace font and performance budget).
- [dao.postgraphics.v3.md](./dao.postgraphics.v3.md): `EPSILON = 1.0e-6` policy, screen-pixel `:font-size` (EM box height, unscaled/unrotated by 2D transform), alphabetic baseline origin, `:start` / `:center` / `:end` horizontal alignment, `1.2 × font-size` line height, System Monospace metric-parity fallback, `:image/fit` math, `TESSELLATION_TOLERANCE = 0.25` screen pixels, non-zero winding for self-intersecting paths, butt caps, bevel joins, and fill-before-stroke composition.
- [dao.postgraphics.md](./dao.postgraphics.md): v1 2D op vocabulary, Cartesian y-up coordinates, straight-alpha sRGB source-over blending, constant screen-pixel `:stroke-width`, and analytical-coverage anti-aliasing.
- Merged implementation baseline (`origin/master` @ `5216f1d2`):
  - `src/cljc/dao/postgraphics/lowering.cljc`
  - `src/cljc/dao/postgraphics/binary.cljc`
  - `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
  - `src/cljc/dao/postgraphics/mock_wgpu.cljc`
  - `src/cljc/dao/postgraphics/packing.cljc`
  - `src/cljc/dao/postgraphics/raster.cljc`
  - `src/jolt/dao/postgraphics/wgpu.jolt`
  - `native/jolt-wgpu/src/{lib.rs,context.rs,replay.rs,surface.rs,events.rs}`
  - `demo/postgraphics_mac.jolt`

---

## 1. Architectural Summary & Grounding in the Merged Stack

In the merged W1/W2 stack, `dao.postgraphics.wgpu-renderer` (`wgpu_renderer.cljc:77–106`) currently admits only `:draw/fill-rect`, rejecting all other 2D draw kinds with `:unsupported-op`, while `dao.postgraphics.lowering` (`lowering.cljc:693`) still estimates `:draw/text` width using the placeholder heuristic `(* (count (:text op)) font-size 0.6)`. Moreover, `native/jolt-wgpu/src/context.rs:558` currently initializes `wgpu::VertexState.buffers` to `&[]` (sufficient for W0a/W2's `@builtin(vertex_index)` probe shaders, but missing the 48-byte `Packed12F` vertex buffer layout when a shader declares `@location(0..3)` vertex inputs).

Slice W3 closes these gaps while strictly preserving the frozen-candidate 18-symbol C ABI (`layout_version = 1`) and the wire grammar of `dao.postgraphics.binary`:

1. **100% pure `.cljc` tessellation and glyph-quad generation (Test 2).** All Bézier flattening, non-zero-winding polygon triangulation, screen-pixel stroke expansion, 1-pixel analytical-AA fringe generation, and embedded glyph-atlas decompression/layout execute synchronously in portable `.cljc` (`dao.postgraphics.path` and `dao.postgraphics.font`), emitting standard 48-byte `Packed12F` vertex buffers (`[pos.x pos.y pos.z  uv.u uv.v  normal.x normal.y normal.z  color.r color.g color.b color.a]`). No tessellation or font-shaping code enters `native/jolt-wgpu`.
2. **Target-local screen-pixel coordinate lowering for 2D geometry.** Because v1 and v3 define `TESSELLATION_TOLERANCE = 0.25`, `:stroke-width`, `:font-size`, and analytical-AA coverage in **screen pixels** (after the 2D affine transform $M$ and active target viewport mapping), `dao.postgraphics.path` and `dao.postgraphics.font` transform path control points and text baseline anchors by the draw's 2D affine `:model-m` into **y-up target-local pixel coordinates** $[0, W] \times [0, H]$ prior to curve subdivision, stroke offset, and AA fringe extrusion. The draw's 192-byte uniform block then binds `model = I_4` (`math/identity-mat4`) and `mvp = P_{\text{ortho}}(W, H)`, guaranteeing isotropic screen-pixel stroke width, exact $0.25\text{-px}$ curve flatness, and $1.0\text{-px}$ analytical-AA feathering even under anisotropic scale or shear transforms.
3. **Zero wire-format churn (`cfg` kinds `0` and `1`, `cmd` opcodes `0x0001..0x000C`).** Path fills, path strokes, rectangles, and circles emit triangle lists into pipeline kind `0` (`FILL_2D`). Glyph-atlas text quads and `:draw/image` quads emit textured triangle lists into pipeline kind `1` (`IMAGE_2D`, which serves as the unified 2D textured/text pipeline). The embedded monospace atlas uploads once per `:device-epoch` via `:wgpu/create-texture` (`RGBA8_UNORM`, `256 × 256`), `:wgpu/write-texture`, `:wgpu/create-texture-view`, and `:wgpu/create-sampler`.
4. **Analytical AA via per-vertex straight-alpha modulation.** Under v1/v3's straight-alpha sRGB source-over formula and `r4` §6.2's blend state (`wgpu::BlendState::ALPHA_BLENDING`: color `{SrcAlpha, OneMinusSrcAlpha}`, alpha `{One, OneMinusSrcAlpha}` on non-sRGB `RGBA8_UNORM` / `BGRA8_UNORM` views), modulating `vertex.color.a = src.a * coverage` across a $1.0\text{-px}$ outer feather skirt makes hardware barycentric interpolation compute exact analytical coverage at every pixel center with zero shader branches.

### 1.1 Namespace Map (W3 Additions & Amendments)

| Namespace | Path | Status | Role in W3 |
|---|---|---|---|
| `dao.postgraphics.path` | `src/cljc/dao/postgraphics/path.cljc` | **new** | Pure `.cljc` 2D path flattening (`0.25 px`), sweep-line non-zero-winding triangulation, stroke expansion (`:bevel`/`:miter`/`:round` joins, `:butt`/`:square`/`:round` caps), 1-px analytical-AA fringe extrusion, and `Packed12F` emission for `:draw/path`, `:draw/fill-rect`, `:draw/stroke-rect`, `:draw/fill-circle`, `:draw/stroke-circle`, `:draw/image`. |
| `dao.postgraphics.font` | `src/cljc/dao/postgraphics/font.cljc` | **new** | Pure `.cljc` embedded 96-glyph monospace coverage atlas (`256 × 256` `RGBA8_UNORM`), per-codepoint metrics, `measure-text-advance` (over Unicode scalar values), `:start`/`:center`/`:end` alignment layout, and screen-space `Packed12F` glyph-quad emission. |
| `dao.postgraphics.wgsl` | `src/cljc/dao/postgraphics/wgsl.cljc` | **new** | Canonical portable WGSL shader sources for `FILL_2D` (kind `0`) and `IMAGE_2D` / `TEXT_2D` (kind `1`). |
| `dao.postgraphics.lowering` | `src/cljc/dao/postgraphics/lowering.cljc` | **amend** | Replace `(* (count (:text op)) font-size 0.6)` at `lowering.cljc:693` with `(font/measure-text-advance (:text op) font-size (:font-family op))` (`r4` §2.1-1 W3 prerequisite); validate `:draw/path` segment tuples and `:stroke-width`. |
| `dao.postgraphics.wgpu-renderer` | `src/cljc/dao/postgraphics/wgpu_renderer.cljc` | **amend** | Dispatch all v1 2D draw kinds + `:draw/text` in `draw-records`; lazily mint and cache the per-epoch font atlas texture/view/sampler and 1×1 white placeholder texture; memoize static 2D vertex buffers across frames and device-loss recovery. |
| `dao.postgraphics.mock-wgpu` | `src/cljc/dao/postgraphics/mock_wgpu.cljc` | **amend** | Enforce `@group(1)` texture view + sampler binding presence when `:draw` / `:draw-indexed` executes on pipeline kind `1`. |
| `dao.postgraphics.raster` | `src/cljc/dao/postgraphics/raster.cljc` | **amend** | Add `render-2d!` software triangle + texture-sample sink over `Packed12F` vertices to serve as the deterministic CPU pixel oracle for W3 acceptance fixtures. |

---

## 2. 2D Path Tessellation (`dao.postgraphics.path`)

### 2.1 Segment Vocabulary, Validation & Coordinate Space

Per `dao.postgraphics.md` (§`:draw/path`) and `dao.postgraphics.v3.md` (§Path Stroke Conventions):
- Required fields on `:draw/path`: `:op/kind :draw/path`, `:segments [...]`.
- Optional fields: `:fill [r g b a]`, `:stroke [r g b a]`, `:stroke-width w` (default `1.0`).
- A `:draw/path` with neither `:fill` nor `:stroke`, or with an empty `:segments` vector `[]`, or where `:fill` is absent and `:stroke-width` is `0.0`, is a valid **no-op** (emits zero draws).
- Validation rules (added to `lowering/validate-2d!`):
  - `:stroke-width`, when present, must satisfy `(and (v/finite-number? sw) (>= sw 0.0))` (matching `:draw/stroke-rect`).
  - Every element of `:segments` must be a vector matching one of the five canonical command shapes with finite numeric coordinates:
    - `[:move-to x y]` (arity 3)
    - `[:line-to x y]` (arity 3)
    - `[:quad-to cx cy x y]` (arity 5)
    - `[:cubic-to cx1 cy1 cx2 cy2 x y]` (arity 7)
    - `[:close]` (arity 1)
  - A contour-drawing command (`:line-to`, `:quad-to`, `:cubic-to`, `:close`) without a preceding `:move-to` in `:segments` is rejected at validation time with `:validation-failure`.

**Pre-flattening affine transform to target-local pixel space:**
Given the lowered draw's 16-element column-major `:model-m` (validated as 2D-affine by `math/matrix4-affine?` within `EPSILON = 1.0e-6`), let $A = \text{matrix4->affine}(\text{model-m})$:

$$\begin{bmatrix} x' \\ y' \end{bmatrix} = \begin{bmatrix} m_{00} & m_{01} \\ m_{10} & m_{11} \end{bmatrix} \begin{bmatrix} x \\ y \end{bmatrix} + \begin{bmatrix} t_x \\ t_y \end{bmatrix}$$

Every control point $(x, y)$ in `:segments` is transformed by `math/transform-point` into target-local y-up pixel coordinates $(x', y')$ **before** flattening, triangulation, or stroke expansion. Consequently:
1. All distance tolerances (`TESSELLATION_TOLERANCE = 0.25`) and stroke widths (`:stroke-width`) are measured directly in physical/target screen pixels.
2. Non-uniform scaling (`[:transform/push {:scale [4.0 1.0]}]`) scales the path contour geometry while keeping the stroke width and AA fringe an isotropic $w$ and $1.0$ screen pixels respectively, fulfilling v1's constant-screen-pixel stroke invariant (`dao.postgraphics.md:376–388`).

### 2.2 Bézier Flattening (`TESSELLATION_TOLERANCE = 0.25` px)

V3 fixes curve tessellation tolerance to:

```clojure
(def ^:const TESSELLATION_TOLERANCE 0.25) ; screen pixels (v3 §Curve Tessellation)
(def ^:const MAX_SUBDIV_DEPTH 16)         ; hard cap: at most 2^16 = 65536 segments/curve
```

Curves are recursively subdivided at parameter midpoint $t = 0.5$ via de Casteljau's algorithm until the maximum deviation from the chord $P_0 P_1$ in screen pixels is $\le 0.25$:

1. **Quadratic Bézier** `[:quad-to cx cy x1 y1]` from current point $P_0 = (x_0, y_0)$ with control point $C = (c_x, c_y)$ and endpoint $P_1 = (x_1, y_1)$:
   - The curve's exact midpoint deviation vector from the chord midpoint $M_{\text{chord}} = \frac{1}{2}(P_0 + P_1)$ is:
     $$\vec{\delta} = Q(0.5) - M_{\text{chord}} = \frac{1}{2}\left(C - \frac{P_0 + P_1}{2}\right)$$
   - Because a parabola's maximum Euclidean deviation from its chord $P_0 P_1$ is bounded by $\|\vec{\delta}\| = \frac{1}{2}\left\|C - \frac{P_0 + P_1}{2}\right\|$ (which also handles the degenerate $P_0 = P_1$ loop case where perpendicular line distance is undefined), the flatness predicate is:
     $$d_{\text{quad}}(P_0, C, P_1) = \frac{1}{2}\sqrt{\left(c_x - \frac{x_0 + x_1}{2}\right)^2 + \left(c_y - \frac{y_0 + y_1}{2}\right)^2} \le 0.25$$
   - When $d_{\text{quad}} > 0.25$ and $\text{depth} < 16$, subdivide at $t = 0.5$:
     $$Q_{01} = \frac{P_0 + C}{2}, \quad Q_{12} = \frac{C + P_1}{2}, \quad M = \frac{Q_{01} + Q_{12}}{2}$$
     and recurse on $(P_0, Q_{01}, M)$ then $(M, Q_{12}, P_1)$.

2. **Cubic Bézier** `[:cubic-to c1x c1y c2x c2y x1 y1]` from $P_0$ with control points $C_1, C_2$ and endpoint $P_1$:
   - By the standard cubic convex-hull / trisection deviation bound, the maximum distance from $B(t)$ to the linear parameterization $(1-t)P_0 + t P_1$ for $t \in [0, 1]$ is bounded by:
     $$d_{\text{cubic}}(P_0, C_1, C_2, P_1) = \frac{3}{4} \max\left(\left\|C_1 - \frac{2 P_0 + P_1}{3}\right\|, \; \left\|C_2 - \frac{P_0 + 2 P_1}{3}\right\|\right)$$
   - This bound measures both perpendicular bulge and longitudinal S-curve / cusp overshoot (unlike infinite-line perpendicular distance, which underestimates S-curves whose control points are collinear with $P_0 P_1$ but reversed).
   - When $d_{\text{cubic}} \le 0.25$ or $\text{depth} = 16$, emit the segment $P_0 \to P_1$. Otherwise split via de Casteljau:
     $$A = \frac{P_0 + C_1}{2}, \quad B = \frac{C_1 + C_2}{2}, \quad C = \frac{C_2 + P_1}{2}$$
     $$D = \frac{A + B}{2}, \quad E = \frac{B + C}{2}, \quad M = \frac{D + E}{2}$$
     and recurse on $(P_0, A, D, M)$ then $(M, E, C, P_1)$.

3. **Subpath Assembly & Degenerate Segment Pruning**:
   - Flattening converts `:segments` into a vector of subpaths `[{:points [[x0 y0] [x1 y1] ...] :closed? boolean}*]`.
   - Consecutive vertices within `EPSILON = 1.0e-6` px ($\|P_{i+1} - P_i\| < 10^{-6}$) are coalesced so downstream normal and edge calculations never divide by zero.
   - For `:fill`, every subpath is implicitly closed (connecting its last point to its first point if not already within `EPSILON`). For `:stroke`, only subpaths terminated by an explicit `[:close]` command set `:closed? true` (connecting last to first with a join); open subpaths retain `:closed? false` (terminating with butt caps at both ends).

### 2.3 Non-Zero-Winding Triangulation: Algorithm Selection & Justification

**Decision: Planar Sweep-Line ($y$-monotone trapezoidation with intersection splitting and non-zero winding active-edge classification, followed by monotone-chain triangulation), over standalone Ear-Clipping.**

#### Justification
1. **Normative v3 self-intersection requirement (`dao.postgraphics.v3.md:335–343`)**: V3 mandates that self-intersecting paths (e.g., a 5-pointed star, figure-eight, or overlapping contours with identical winding orientation) fill every region where the topological winding number $w \ne 0$, and explicitly forbids collapsing to even-odd internally. Standalone ear-clipping (`O(n^2)`) is defined only on *simple* (non-self-intersecting, single-boundary) polygons; feeding a self-intersecting contour or multi-contour hole path to an ear-clipper either fails to find an ear or produces overlapping, wrong-winding triangles unless a sweep-line intersection and planar-arrangement pass has already decomposed the path.
2. **Compound paths and nested holes without bridge heuristics**: A path with multiple `[:move-to ...]` subpaths (outer boundary + holes + islands inside holes) is classified in a single top-to-bottom sweep by summing directed edge crossings ($\Delta w \in \{+1, -1\}$) across active intervals.
3. **Direct exterior-boundary extraction for Analytical AA**: An analytical-AA fringe must be extruded only along **exterior boundary edges** (edges separating $w = 0$ from $w \ne 0$). If AA fringes were extruded along every input segment of a self-intersecting path, interior self-intersection edges (separating $w = +1$ from $w = +2$) would bleed semi-transparent seams across the solid interior. The sweep-line pass identifies exact $w = 0 \leftrightarrow w \ne 0$ transitions, producing both the interior triangulation and the clean exterior boundary cycles in one pipeline.

#### Algorithm Specification (`dao.postgraphics.path/triangulate-nonzero`)

```mermaid
flowchart LR
  S["Flattened Subpaths (closed)"] --> G["Snap & Segment Extraction (1/65536 px grid)"]
  G --> I["Bentley-Ottmann Intersection Split"]
  I --> W["Y-Sweep Active Edge Winding Filter (w != 0)"]
  W --> M["Y-Monotone Polygon Chains"]
  W --> B["Exterior Boundary Loops (0 <-> w!=0)"]
  M --> T["Inset Core Triangles (-0.5 px, cov=1.0)"]
  B --> A["1.0-px Analytical-AA Skirt Quads (cov 1.0 -> 0.0)"]
```

1. **Grid Snapping & Directed Edge Extraction**:
   - Snap vertex coordinates to a sub-pixel fixed-point lattice $\epsilon_{\text{grid}} = 2^{-16}\text{ px} \approx 1.525 \times 10^{-5}\text{ px}$ (`( / (math/mfloor (+ (* x 65536.0) 0.5)) 65536.0)`). This eliminates floating-point predicate cycles during intersection splitting while remaining $65\times$ finer than `EPSILON = 1.0e-6` and $16384\times$ finer than `TESSELLATION_TOLERANCE = 0.25`.
   - Extract directed non-horizontal edges $e = (P_{\text{top}}, P_{\text{bot}}, \delta_w)$ where $y_{\text{top}} < y_{\text{bot}}$ (or $y$ ordered descending in y-up coordinates) and $\delta_w = +1$ for upward edges ($y_{\text{start}} < y_{\text{end}}$) and $\delta_w = -1$ for downward edges ($y_{\text{start}} > y_{\text{end}}$). Horizontal edges are reconstructed implicitly as horizontal slab boundaries between active vertical edges.
2. **Intersection Splitting**:
   - Detect pairwise proper intersections between active segments; split intersecting segments at their snapped intersection points and re-merge coincident overlapping edges by summing their $\delta_w$ weights (dropping any edge whose combined weight becomes $0$).
3. **Vertical Slab / $y$-Monotone Winding Decomposition**:
   - Sweep distinct vertex $y$-coordinates in descending order. Between consecutive event levels $y_k > y_{k+1}$, sort active edges by their midpoint $x$-coordinate $x(y_{\text{mid}})$.
   - Accumulate running winding number $W_j = \sum_{m=0}^{j} \delta_{w,m}$ from left to right across the slab:
     - Intervals $(e_j, e_{j+1})$ with $W_j \ne 0$ are **filled interior** trapezoids.
     - An edge $e_j$ where $W_{j-1} = 0$ and $W_j \ne 0$ is a **left exterior boundary edge**; an edge $e_j$ where $W_{j-1} \ne 0$ and $W_j = 0$ is a **right exterior boundary edge**. (Internal edges where both $W_{j-1} \ne 0$ and $W_j \ne 0$ are merged into the interior region and excluded from the AA boundary loop.)
4. **$y$-Monotone Chain Triangulation**:
   - Stitch adjacent filled trapezoids into $y$-monotone polygons (splitting at split/merge vertices where interior angles exceed $\pi$) and triangulate each $y$-monotone polygon in linear $O(V)$ time using the standard dual-chain stack algorithm.

### 2.4 Stroke Expansion (Screen-Pixel Width, Joins & Caps per v3)

Per `dao.postgraphics.v3.md` (§Path Stroke Conventions):
- Stroke of width $w$ is centered on the path centerline ($\pm w/2$ in screen pixels).
- When both `:fill` and `:stroke` are present on `:draw/path`, **fill is tessellated and emitted before stroke** so the stroke paints over the fill along the path's edges.
- V3 fixes normative bytecode defaults to **`:bevel` joins** and **`:butt` caps**.
- `dao.postgraphics.path/expand-stroke` implements the full parameterized join/cap vocabulary so v3's normative defaults (`:join :bevel`, `:cap :butt`) and all extended shapes (`:join :miter` with `:miter-limit 4.0`, `:join :round`, `:cap :square`, `:cap :round`) share one geometry engine and are verified by Gate G2:

1. **Per-Segment Offset Normals**:
   For each flattened segment $P_i \to P_{i+1}$ with $\vec{v}_i = P_{i+1} - P_i$ and length $L_i = \|\vec{v}_i\| \ge \text{EPSILON}$:
   $$\hat{t}_i = \frac{\vec{v}_i}{L_i} = (t_{x,i}, t_{y,i}), \quad \hat{n}_i = (-t_{y,i}, t_{x,i})$$
   where $\hat{n}_i$ is the unit left-hand normal in y-up coordinates. For half-width $r$, the segment's left and right offset rails are $P \pm r \hat{n}_i$.

2. **Line Joins (`:bevel`, `:miter`, `:round`) at Interior Vertices & Closed-Subpath Seam**:
   At vertex $P_i$ connecting incoming segment $i-1$ ($\hat{t}_{i-1}, \hat{n}_{i-1}$) and outgoing segment $i$ ($\hat{t}_i, \hat{n}_i$), let $c = \hat{t}_{i-1} \times \hat{t}_i = t_{x,i-1} t_{y,i} - t_{y,i-1} t_{x,i}$:
   - If $|c| < \text{EPSILON}$ and $\hat{t}_{i-1} \cdot \hat{t}_i > 0$ (collinear continuation): connect rails directly.
   - If $c < 0$ (right turn: outside corner is on the left rail $+r\hat{n}$, inside corner is on the right rail $-r\hat{n}$) or $c > 0$ (left turn: outside corner is on the right rail $-r\hat{n}$, inside corner is on the left rail $+r\hat{n}$):
     - **Inside corner**: compute the ray-ray intersection $I_{\text{in}}$ of the two inside offset rails; if the intersection distance $\|I_{\text{in}} - P_i\| \le \min(L_{i-1}, L_i)$ and $\|I_{\text{in}} - P_i\| \le r \cdot \text{miter-limit}$, snap the inside vertex to $I_{\text{in}}$, else connect via center pivot $P_i$ (preventing inner-corner bow-tie inversion on short segments).
     - **Outside corner**:
       - **`:bevel` (v3 normative default)**: emit a single bevel triangle `(P_i, O_{i-1}, O_i)` connecting the incoming outside endpoint $O_{i-1} = P_i \pm r\hat{n}_{i-1}$ straight to the outgoing outside endpoint $O_i = P_i \pm r\hat{n}_i$.
       - **`:miter`**: let the half-angle bisector normal be $\hat{m} = \text{normalize}(\hat{n}_{i-1} + \hat{n}_i)$ and the miter ratio be $\mu = \frac{1}{\max(\text{EPSILON}, \; \hat{m} \cdot \hat{n}_i)} = \frac{1}{\sin(\theta/2)}$. If $\mu \le \text{miter-limit}$ (default `4.0`, and $\approx 180^\circ$ U-turns have $\mu \to \infty$), emit two triangles `(P_i, O_{i-1}, M)` and `(P_i, M, O_i)` with apex $M = P_i \pm (r \mu) \hat{m}$; if $\mu > \text{miter-limit}$, fall back deterministically to `:bevel`.
       - **`:round`**: subdivide the circular arc of radius $r$ centered at $P_i$ from angle $\phi_{i-1} = \text{atan2}(\pm n_{y,i-1}, \pm n_{x,i-1})$ to $\phi_i = \text{atan2}(\pm n_{y,i}, \pm n_{x,i})$ into $K = \max\left(1, \left\lceil \frac{|\Delta \phi|}{2 \arccos(1 - \min(0.5, 0.25 / \max(0.25, r)))} \right\rceil\right)$ triangle-fan steps so the arc chord error is $\le \text{TESSELLATION\_TOLERANCE} = 0.25\text{ px}$.

3. **Line Caps (`:butt`, `:square`, `:round`) on Open Subpaths**:
   - **`:butt` (v3 normative default)**: terminate the stroke exactly at $P_0$ and $P_{\text{end}}$ along the perpendiculars $P_0 \pm r\hat{n}_0$ and $P_{\text{end}} \pm r\hat{n}_{\text{end}}$ with zero longitudinal extension (only the $0.5\text{-px}$ analytical-AA end-fringe extends across the cap boundary).
   - **`:square`**: extend the start endpoint backward by $-r\hat{t}_0$ and the end endpoint forward by $+r\hat{t}_{\text{end}}$ before closing the cap rectangle.
   - **`:round`**: append a semicircular triangle fan of radius $r$ centered at $P_0$ (sweeping $\pi$ radians around $-\hat{t}_0$) and at $P_{\text{end}}$ (sweeping $\pi$ radians around $+\hat{t}_{\text{end}}$) with step count $K$ satisfying the $0.25\text{-px}$ flatness bound.

### 2.5 Analytical-AA Coverage Fringe on Outer Edges

To satisfy `dao.postgraphics.md` (§Anti-Aliasing: *"Edges of 2D primitives... are anti-aliased using analytical coverage"*) without hardware MSAA:

1. **Boundary Profile ($\pm 0.5\text{ px}$ feather)**:
   A geometric boundary edge with outward unit normal $\hat{n}_{\text{out}}$ is split into:
   - an **inner core edge** offset by $-0.5\text{ px} \cdot \hat{n}_{\text{out}}$ carrying vertex color `[r, g, b, src.a]` ($\alpha_{\text{cov}} = 1.0$), and
   - an **outer fringe edge** offset by $+0.5\text{ px} \cdot \hat{n}_{\text{out}}$ carrying vertex color `[r, g, b, 0.0]` ($\alpha_{\text{cov}} = 0.0$).
   At the exact geometric edge (offset $0.0\text{ px}$), linear interpolation across the $1.0\text{-px}$-wide quad strip yields $\alpha_{\text{cov}} = 0.5$.
2. **Corner Extrusion Bound**:
   At each exterior vertex between boundary normals $\hat{n}_0$ and $\hat{n}_1$, the bisector offset factor $\mu = \frac{1}{\max(0.5, \; \hat{m} \cdot \hat{n}_1)}$ is clamped to $\mu_{\max} = 2.0$ (emitting a two-segment bevel across the $0.5\text{-px}$ skirt at sharp corners) so acute corners never project long transparent spikes.
3. **Sub-pixel Strokes ($0 < w < 1.0\text{ px}$)**:
   When `:stroke-width` $w \ge 1.0\text{ px}$, the solid core uses half-width $r_{\text{core}} = \frac{w - 1.0}{2}$ ($\alpha_{\text{cov}} = 1.0$) and the outer AA skirt extends from $r_{\text{core}}$ to $r_{\text{outer}} = \frac{w + 1.0}{2}$ ($\alpha_{\text{cov}} = 0.0$). When $0 < w < 1.0\text{ px}$, $r_{\text{core}} = 0$ (centerline carries peak alpha `src.a * w`) and the left/right skirts extend to $r_{\text{outer}} = \pm 0.5\text{ px}$ (`alpha = 0.0`), matching `r4` §6.4's sub-pixel wide-line conservation of energy.
4. **Unified 2D Primitive Lowering through `dao.postgraphics.path`**:
   - `:draw/fill-rect {:rect [x y w h]}` lowers as a closed 4-vertex subpath transformed by `:model-m` with the same $\pm 0.5\text{-px}$ analytical-AA skirt (note: axis-aligned integer rectangles whose edges lie on pixel boundaries have pixel centers at $\pm 0.5\text{ px}$, so interior pixel centers at $+0.5\text{ px}$ inside the edge sit exactly on the inner core boundary and receive $\alpha_{\text{cov}} = 1.0$!).
   - `:draw/stroke-rect {:rect [x y w h] :stroke-width sw}` lowers as a closed 4-vertex subpath stroked with `:join :bevel`.
   - `:draw/fill-circle` and `:draw/stroke-circle` (`{:center [cx cy] :radius r}`) lower to an $N$-gon subpath in screen space with $N = \max\left(16, \; 4 \left\lceil \frac{\pi / 2}{\arccos(1 - \min(0.5, \; 0.25 / \max(0.25, r_{\text{screen}})))} \right\rceil\right)$ so the circle chord deviation is $\le 0.25\text{ px}$.

---

## 3. Glyph-Atlas Text (`dao.postgraphics.font`)

### 3.1 Concrete Embedded Monospace Bitmap Font Atlas

Per `r4` §9 (W3), `r4` §10.2, and `dao.postgraphics.v3.md` (§Text Rendering Conventions), W3 ships a zero-dependency, deterministic embedded monospace coverage atlas in `dao.postgraphics.font`:

1. **Glyph Set (96 slots, 16 columns × 6 rows)**:
   - Slots `0..94`: printable ASCII `U+0020` (`SPACE`) through `U+007E` (`~`).
   - Slot `95`: `U+FFFD` (`REPLACEMENT CHARACTER` — missing-glyph rectangular tofu frame with interior question mark), used for any Unicode scalar value outside `U+0020..U+007E`.
   - Lookup function `(codepoint->slot cp)`:
     ```clojure
     (defn codepoint->slot ^long [^long cp]
       (if (and (>= cp 0x20) (<= cp 0x7E))
         (- cp 0x20)
         95))
     ```

2. **Cell & Canonical EM-Box Metrics (in Atlas Texels)**:
   - **Atlas texture dimensions**: `256 × 256` texels (`RGBA8_UNORM`, format code `1`, `mip_count = 1`).
   - **Grid cell allocation**: `16 × 32` texels per slot (16 columns across $256\text{ px}$ width; 6 active rows occupying $y \in [0, 192)$, with rows $6..7$ at $y \in [192, 256)$ zero-filled).
   - **Gutter padding**: Every `16 × 32` cell reserves a `2-texel` transparent gutter on left/right ($x_{\text{cell}} \in [0, 2) \cup [14, 16)$) and a `2-texel` transparent gutter on top/bottom ($y_{\text{cell}} \in [0, 2) \cup [26, 32)$), guaranteeing zero neighbor-cell bleed under bilinear `CLAMP_TO_EDGE` filtering at any magnification or sub-pixel offset.
   - **Active EM-box and baseline metrics inside each `16 × 32` cell**:
     | Metric | Atlas Texels | Ratio to `:font-size` (`em-height = 20.0`) | V1 / V3 Rule |
     |---|---|---|---|
     | `em-height` | `20.0` | `1.00 × font-size` | v3 §Font Size (`:font-size` = EM box height) |
     | `advance-x` | `12.0` | `0.60 × font-size` | Monospace advance from font metrics table |
     | `ascender` | `16.0` | `0.80 × font-size` | v3 §Line Height (`~0.8 × font-size` above baseline) |
     | `descender` | `4.0` | `0.20 × font-size` | Descender below baseline within EM box |
     | `line-height` | `24.0` | `1.20 × font-size` | v1/v3 pinned `1.2 × font-size` spatial block |
     | `baseline-y` (from cell top) | `18.0` | `2.0` top gutter + `16.0` ascender | v3 §Position and Baseline (alphabetic baseline) |
     | `ink-quad-x` (from cell left) | `[2.0, 14.0]` | `bearing-x = 0.0`, `quad-w = 12.0` (`0.60 × font-size`) | Left edge of advance = `position.x` |
     | `ink-quad-y` (from cell top) | `[2.0, 22.0]` | `[baseline - 0.8*fs, baseline + 0.2*fs]` | Anchored on alphabetic baseline |

3. **Generation & Representation Method (Build-Time Generation → Checked-In `.cljc` Literal)**:
   - **Decision: Build-time generator (`tools/gen_monospace_atlas.clj`) producing a checked-in pure-`.cljc` RLE coverage table in `src/cljc/dao/postgraphics/font.cljc`.**
   - *Why not a runtime binary file load?* Under Test 2 (`dao.stream.host-boundary.md` §2.2–§2.3), filesystem reads are external I/O effects that cannot execute inside pure synchronous `lower-frame` or `encode-frame`, and `.cljd` / `.cljs` / `.jolt` hosts do not share a synchronous resource-file reader. Checking the RLE-compressed 8-bit analytical-coverage table (~7 KB of EDN vector literals for 96 glyphs × `12 × 20` active texels rendered at $4 \times 4$ supersampled analytical coverage) directly into `dao.postgraphics.font` keeps font decompression 100% pure, synchronous, zero-I/O, and byte-identical on JVM, Jolt, JS, and Dart.
   - At first use, `(font/atlas-rgba-bytes)` expands the RLE coverage table once into a frozen `262,144`-byte (`256 × 256 × 4`) bytevector via `dao.host.bytes/from-vector`, where each texel with coverage $c \in [0..255]$ is written as:
     $$\text{texel}(x, y) = [255, \; 255, \; 255, \; c]$$
   - Setting RGB to `[255, 255, 255]` (`1.0, 1.0, 1.0`) everywhere—including transparent $c = 0$ texels—prevents dark-halo premultiplication artifacts when bilinear filtering interpolates between an ink texel ($c = 255$) and an adjacent transparent texel ($c = 0$).

### 3.2 Unicode Scalar Iteration & Retiring the `count * 0.6` Heuristic (`r4` §2.1-1)

In `lowering.cljc:693`, `(* (count (:text op)) font-size 0.6)` has two defects noted in `r4` §2.1-1:
1. It hardcodes `0.6` in `lowering.cljc` instead of querying font/glyph metrics.
2. `(count s)` counts UTF-16 code units on JVM, JS, and Dart (returning `2` for a supplementary astral codepoint `U+10000..U+10FFFF` encoded as a surrogate pair `[\uD800..\uDBFF][\uDC00..\uDFFF]`), whereas on Chez Scheme / Jolt `(count s)` counts Unicode scalar values (`string-length`, returning `1`).

`dao.postgraphics.font` provides a host-portable Unicode scalar iterator and metric measurement function:

```clojure
(defn string->codepoints
  "Returns a vector of Unicode scalar values (codepoints) for string s,
   unifying UTF-16 surrogate pairs on JVM/JS/Dart with scalar indexing on Jolt."
  [s]
  ;; Decodes high-surrogate (0xD800..0xDBFF) + low-surrogate (0xDC00..0xDFFF)
  ;; pairs into 0x10000 + ((hi - 0xD800) << 10) + (lo - 0xDC00); passes
  ;; non-surrogate units (including Jolt full scalars) through unchanged.
  ...)

(defn measure-text-advance
  "Computes total horizontal advance in screen pixels for text at font-size
   from the resolved font metric table (v3 System Monospace fallback)."
  ^double [text ^double font-size font-family]
  (let [scale (/ font-size 20.0)]
    (reduce (fn [^double acc cp]
              (+ acc (* (double (glyph-advance-texels cp font-family)) scale)))
            0.0
            (string->codepoints text))))
```

In `src/cljc/dao/postgraphics/lowering.cljc:689–709`, `:draw/text` lowering becomes:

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

> [!NOTE]
> Look at `:color` default in `lowering.cljc:706`: `dao.postgraphics.md` (§Base Value Conventions, line 395) specifies the v1 VM default text color as `[1.0 1.0 1.0 1.0]` (opaque white), whereas `lowering.cljc:706` currently defaults to `[0 0 0 1]`. W3 reconciles `lowering.cljc:706` to `[1.0 1.0 1.0 1.0]` per v1 §Base Value Conventions (or preserves explicit `:color` on all existing fixtures).

### 3.3 Screen-Space Glyph Quads & Alignment (`:start` / `:center` / `:end`)

Given a lowered `:text` draw with resolved baseline origin $(x_0, y_0) = (\text{baseline-x}, \text{baseline-y})$ in **y-up target-local pixel coordinates** and scale $s = \text{font-size} / 20.0$:

1. Initialize pen $x_{\text{pen}} = x_0$.
2. For each codepoint $cp$ in `(font/string->codepoints (:text draw))`:
   - Resolve `slot = (codepoint->slot cp)` and metric `adv = 12.0 * s`.
   - If `cp == 0x20` (`SPACE`), advance $x_{\text{pen}} \leftarrow x_{\text{pen}} + \text{adv}$ and emit no vertices.
   - Otherwise, compute screen-space quad bounds in y-up target pixels:
     $$x_L = x_{\text{pen}}, \quad x_R = x_{\text{pen}} + 12.0 \cdot s$$
     $$y_B = y_0 - 4.0 \cdot s, \quad y_T = y_0 + 16.0 \cdot s$$
   - Compute atlas UV bounds for `slot` at grid column $c = \text{slot} \bmod 16$, row $r = \lfloor \text{slot} / 16 \rfloor$:
     $$u_0 = \frac{16 c + 2.0}{256.0}, \quad u_1 = \frac{16 c + 14.0}{256.0}$$
     $$v_0 = \frac{32 r + 2.0}{256.0}, \quad v_1 = \frac{32 r + 22.0}{256.0}$$
     *(Because `write_texture` uploads top-to-bottom rows, $v_0$ corresponds to the top of the glyph at $y_T$, and $v_1$ corresponds to the bottom of the glyph at $y_B$.)*
   - Emit 6 `Packed12F` vertices (2 triangles, counter-clockwise in y-up space) with `color = [cr cg cb ca]` and `normal = [0.0 0.0 1.0]`:
     - Triangle 1: `(x_L, y_B, 0, u_0, v_1)`, `(x_R, y_B, 0, u_1, v_1)`, `(x_L, y_T, 0, u_0, v_0)`
     - Triangle 2: `(x_L, y_T, 0, u_0, v_0)`, `(x_R, y_B, 0, u_1, v_1)`, `(x_R, y_T, 0, u_1, v_0)`
   - Advance $x_{\text{pen}} \leftarrow x_{\text{pen}} + \text{adv}$.
3. If a text string is empty or whitespace-only (0 emitted vertices), `wgpu-renderer` emits no GPU draw record for that op.

---

## 4. Binary Format & Native Shim Contracts

### 4.1 Wire-Format Reuse vs. Dedicated `TessellationData` Opcodes

**Decision: Reuse the established `Packed12F` vertex buffers (`BIND_VERTEX` `0x0006` + `DRAW` `0x000B`), pipeline `cfg` kinds `0` (`FILL_2D`) and `1` (`IMAGE_2D`), and texture upload effects (`:wgpu/create-texture` + `:wgpu/write-texture`). Introduce zero new `cfg` kinds or `cmd` opcodes.**

*Why not a `TessellationData` command opcode on the binary wire?*
1. `r4` §1.1 explicitly forbids moving 2D path tessellation or font policy into Rust/C: Jolt (`dao.postgraphics.path` / `dao.postgraphics.font`) must author deterministic vertex and command bytes consumed identically by `native/jolt-wgpu`, the CLJS WebGPU handler, and `mock_wgpu.cljc`.
2. Pipeline kind `0` (`FILL_2D`) and pipeline kind `1` (`IMAGE_2D`) are already allocated in `r4` §5.1 / §6.1 (`binary.cljc:128`, `lib.rs:191`). Because the glyph atlas encodes `[255, 255, 255, cov_u8]` in `RGBA8_UNORM`, the fragment equation for glyph-atlas text (`texSample * input.color`) is **identical** to `:draw/image` (with `input.color = [1, 1, 1, opacity]` for images and `input.color = [r, g, b, a]` for text). Thus `IMAGE_2D` (kind `1`) executes both `:draw/image` and `:draw/text` without adding a 7th pipeline kind.

### 4.2 Exact Byte Layouts Used by W3

All records are little-endian and 1-byte aligned (`src/cljc/dao/postgraphics/binary.cljc`):

1. **Pipeline Config (`cfg`, 16 bytes — `binary/encode-cfg`)**:
   - **`FILL_2D` (path fills, path strokes, rects, circles)**:
     | Byte Offset | Type | Value | Meaning |
     |---|---|---|---|
     | `0..3` | `u32` | `1` | `version = 1` |
     | `4..7` | `u32` | `0` | `kind = 0` (`FILL_2D`) |
     | `8` | `u8` | `0` or `1..4` | `color_format` (`0` = swapchain, `1` = `RGBA8_UNORM`, etc.) |
     | `9` | `u8` | `0` or `1` | `depth_attachment` (`1` when target has `DEPTH24_PLUS`, `0` otherwise) |
     | `10` | `u8` | `0` | `depth_state = 0` (`Always`, depth write disabled) |
     | `11` | `u8` | `0` | `texture_sample_kind = 0` |
     | `12..15` | `4×u8` | `0, 0, 0, 0` | reserved |
   - **`IMAGE_2D` / `TEXT_2D` (glyph-atlas text and `:draw/image`)**:
     Identical 16-byte layout except bytes `4..7` have `u32 kind = 1` (`IMAGE_2D`) and byte `11` has `texture_sample_kind = 0` (filterable color + filtering sampler).
   - Note: per `wgpu.jolt:89–92` and `lib.rs:192–194`, `wgpu.jolt` appends the UTF-8 WGSL source bytes from `dao.postgraphics.wgsl` immediately after the 16-byte `cfg` header when invoking `jolt_wgpu_create_pipeline`.

2. **Font Atlas Resource Descriptors (`binary/encode-descriptor`)**:
   - **`:wgpu/create-texture` (`:texture` descriptor, 24 bytes)**:
     `version = 1 (u32)`, `width = 256 (u32)`, `height = 256 (u32)`, `format = 1 (u16, RGBA8_UNORM)`, `usage = 4 (u16, TEXTURE_BINDING; native shim ORs COPY_DST)`, `mip_count = 1 (u32)`, `sample_count = 1 (u32)`.
   - **`:wgpu/write-texture`**:
     `:res/id = <atlas-tex-id>`, `:mip = 0 (u32)`, `:data-bytes = <frozen 262,144-byte bytevector>`.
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
     1. `0x0005` `BIND_PIPELINE` (10 B): `pipeline_id` (`kind = 0`)
     2. `0x0003` `SET_VIEWPORT` (26 B): `0.0, 0.0, width, height, 0.0, 1.0`
     3. `0x0004` `SET_SCISSOR` (18 B): clamped intersection of active clip stack and `[0, 0, width, height]`
     4. `0x0006` `BIND_VERTEX` (18 B): `buffer_id`, `offset = 0`
     5. `0x0008` `BIND_UNIFORMS` (14 B): `buffer_id` (per-frame uniform arena), `arena_offset = draw_idx * stride`
     6. `0x000B` `DRAW` (14 B): `vertex_count = 3 * num_triangles`, `first_vertex = 0`, `instance_count = 1`
     *(Note: when a `:draw/path` has both `:fill` and `:stroke`, the fill triangles and stroke triangles are concatenated in paint order—fill first, stroke second—into one `Packed12F` vertex buffer and submitted as a single `DRAW` record!)*
   - **For `IMAGE_2D` / `TEXT_2D` draws (`:draw/text`, `:draw/image`)**:
     Same sequence as above with `pipeline_id` (`kind = 1`), plus before `DRAW`:
     - `0x0009` `BIND_TEXTURE` (19 B): `slot = 0 (u8)`, `view_id = <atlas-or-image-view-id> (i64)`, `sampler_id = <linear-clamp-sampler-id> (i64)`.

### 4.3 Required Native & Mock Wiring Check (`context.rs:558` & `mock_wgpu.cljc:94`)

Grounding against the merged code uncovered two exact places where W1/W2's rect/probe scaffolding must be completed in W3-c:

1. **`native/jolt-wgpu/src/context.rs:554–560` (`VertexBufferLayout` attachment)**:
   Currently `context.rs:558` passes `buffers: &[]` to `wgpu::VertexState`. In `context.rs:438`, `module = naga::front::wgsl::parse_str(source)` is already parsed before `create_render_pipeline`. In W3-c, inspect `module.entry_points` for `"vs_main"`: when any argument (or struct member of an argument) carries `naga::Binding::Location { .. }`, supply the canonical 48-byte `Packed12F` `wgpu::VertexBufferLayout` (`array_stride = 48`, attributes at locations `0..3` with offsets `0, 12, 20, 32` and formats `Float32x3, Float32x2, Float32x3, Float32x4`); when `vs_main` uses only `@builtin(vertex_index)` (as in W0a's `probes/headless_readback.rs`), pass `buffers: &[]`. This requires **zero change** to the 18-symbol C ABI or the 16-byte `cfg` wire layout.
2. **`src/cljc/dao/postgraphics/mock_wgpu.cljc:88–99` (`:texture` binding check for `kind = 1`)**:
   In `mock_wgpu.cljc:94`, when `:draw` or `:draw-indexed` executes with `(= 1 (:kind pipe))`, add `(b/check! (seq sampled) "Missing texture binding for IMAGE_2D/TEXT_2D")` so missing `BIND_TEXTURE` records on text/image pipelines fail with `-7` in the GPU-free mock just as they do in `wgpu`.

---

## 5. WGSL Shaders (`dao.postgraphics.wgsl`)

All W3 shaders live in `src/cljc/dao/postgraphics/wgsl.cljc`. Because every 2D draw's vertices are emitted in target-local y-up pixel coordinates $[0, W] \times [0, H]$, the draw's 192-byte uniform slice stores:
- `mvp` = orthographic pixel-to-NDC projection:
  $$P_{\text{ortho}}(W, H) = \begin{bmatrix} 2/W & 0 & 0 & -1 \\ 0 & 2/H & 0 & -1 \\ 0 & 0 & 1 & 0 \\ 0 & 0 & 0 & 1 \end{bmatrix}$$
  (column-major 16-vec `[(/ 2.0 width) 0 0 0  0 (/ 2.0 height) 0 0  0 0 1 0  -1 -1 0 1]`, matching `wgpu_renderer.cljc:89`),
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

### 5.3 Alpha & Analytical Coverage Handling

1. **Straight-Alpha Representation**: Producers author colors as straight-alpha sRGB tuples `[r g b a]` (`dao.postgraphics.md:418–423`). Neither the vertex packer nor the fragment shader pre-multiplies `.rgb` by `.a`.
2. **Coverage Modulation**:
   - In `FILL_2D`, the CPU tessellator sets `vertex.color = [r, g, b, a * cov]`, where `cov = 1.0` on interior core vertices and `cov = 0.0` on outer $+0.5\text{-px}$ AA fringe vertices. Because `vertex.color.rgb` is constant `[r, g, b]` across both core and fringe vertices of a fill or stroke, barycentric interpolation varies only `input.color.a = a * cov(x, y)`.
   - In `IMAGE_2D` / `TEXT_2D`, the glyph atlas stores `[1.0, 1.0, 1.0, cov]` and `vertex.color` carries `[r, g, b, a]`, so `texColor * input.color` produces `[r, g, b, a * cov(u, v)]`.
3. **Hardware Source-Over Blend**: `context.rs:432` configures `wgpu::BlendState::ALPHA_BLENDING` (`color: {src_factor: SrcAlpha, dst_factor: OneMinusSrcAlpha, operation: Add}`, `alpha: {src_factor: One, dst_factor: OneMinusSrcAlpha, operation: Add}`) on non-sRGB `RGBA8_UNORM` / `BGRA8_UNORM` attachments. Thus the hardware blend stage multiplies `fragment.rgb` by `fragment.a = a * cov` exactly once, matching v1/v3's normative equation:
   $$\text{result.rgb} = \text{src.rgb} \cdot (\text{src.a} \cdot \text{cov}) + \text{dst.rgb} \cdot (1 - \text{src.a} \cdot \text{cov})$$
   $$\text{result.a} = (\text{src.a} \cdot \text{cov}) + \text{dst.a} \cdot (1 - \text{src.a} \cdot \text{cov})$$

---

## 6. Falsifiable W3 Acceptance Gates

Every W3 slice is gated by quantitative, falsifiable assertions across pure `.cljc` unit tests, headless GPU readback (`jolt_wgpu_test_readback`), and the live macOS SDL3 window demo:

| Gate | Scope | Falsifiable Assertion |
|---|---|---|
| **G1: Curve Flatness & Non-Zero Winding** | `test/dao/postgraphics/path_test.cljc` (JVM + Jolt) | 1. **Flatness**: For `:quad-to` and `:cubic-to` curves (including S-curves with inflection points and cusps) under identity, $8\times$ zoom, and anisotropic `[5.0 1.2]` scale, every emitted line segment's maximum screen-space deviation from $B(t)$ is $\le 0.25 + 10^{-6}\text{ px}$, and subdivision terminates within depth $\le 16$.<br>2. **Non-Zero vs. Even-Odd**: A self-intersecting 5-pointed star and two same-winding concentric CW squares both have winding $+2$ at their center; assert the center point is covered by an interior triangle with $\alpha_{\text{cov}} = 1.0$ (falsifying even-odd). Two opposite-winding concentric squares (CCW outer $+1$, CW inner $-1$) have winding $0$ in the hole; assert the hole interior has $0$ triangles and both outer and inner perimeters carry a $1.0\text{-px}$ AA fringe. |
| **G2: Stroke Joins, Caps, Fill-Over-Stroke & Transform Invariance** | `test/dao/postgraphics/path_test.cljc` + headless readback | 1. **V3 Butt Cap**: An open horizontal path `[[[:move-to 20 32] [:line-to 44 32]]]` with `:stroke-width 8.0` covers pixels $x \in [20, 44], y \in [28, 36]$; pixels at $(17, 32)$ and $(47, 32)$ read background (`alpha = 0`), whereas `:square` or `:round` caps cover $(17, 32)$ and $(47, 32)$.<br>2. **V3 Bevel Join vs. Miter/Round**: An L-corner `[[[:move-to 16 16] [:line-to 48 16] [:line-to 48 48]]]` with `:stroke-width 10.0` leaves the miter tip pixel $(52, 12)$ uninked under `:join :bevel`, inks $(52, 12)$ under `:join :miter` ($\mu = \sqrt{2} \le 4.0$), and falls back to `:bevel` when the corner angle is $20^\circ$ ($\mu \approx 5.76 > 4.0$).<br>3. **Fill-Before-Stroke**: A path with `:fill [1 0 0 1] :stroke [0 0 1 1] :stroke-width 6.0` reads red `[255 0 0 255] ± 1` inside the core and blue `[0 0 255 255] ± 1` on the perimeter centerline.<br>4. **Screen-Pixel Stroke Invariance**: Under `[:transform/push {:scale [4.0 4.0]}]`, `:stroke-width 2.0` spans $2.0\text{ px}$ in screen space, not $8.0\text{ px}$. |
| **G3: GPU vs. CPU 2D Raster Oracle Parity** | `test/dao/postgraphics/w3_oracle_test.cljc` + `native/jolt-wgpu` (`SURF_HEADLESS` $128 \times 128$) | Compare `jolt_wgpu_test_readback` on a $128 \times 128$ `RGBA8_UNORM` headless surface against `dao.postgraphics.raster/render-2d!` for a composite scene containing a self-intersecting filled/stroked Bézier path, a stroked circle, a clipped filled rect, and a `:draw/text` run:<br>- Solid interior and background pixels: $\max |\Delta c| \le 1/255$ per channel.<br>- Analytical-AA fringe and bilinear glyph-edge pixels: $\max |\Delta c| \le 4/255$, $\ge 99\%$ of pixels within $\pm 2/255$, and whole-frame RMSE $\le 1.5/255$. |
| **G4: Text Metrics & `:start` / `:center` / `:end` Alignment** | `test/dao/postgraphics/font_test.cljc` + headless readback | 1. **Unicode Scalar Advance**: `(font/measure-text-advance "A\uD83D\uDE80B" 20.0 "monospace")` returns `36.0` (3 codepoints $\times 12.0\text{ px}$) identically on JVM, Jolt, JS, and Dart.<br>2. **Alignment Symmetry**: Render `"DAO"` at `:position [64 64] :font-size 20.0` ($W_{\text{run}} = 36.0\text{ px}$) under `:align :start`, `:align :center`, and `:align :end`. Assert from readback that the horizontal ink bounding box $[x_{\min}, x_{\max}]$ shifts by exact pixel deltas $\Delta x = -18\text{ px}$ for `:center` and $\Delta x = -36\text{ px}$ for `:end` relative to `:start`.<br>3. **Transform Scale/Rotation Invariance**: Under `{:translate [10 20] :scale [2.5 2.5] :rotate 0.6}`, `:draw/text` produces identical unrotated, unscaled glyph quad dimensions (`12.0 × 20.0` at `:font-size 20`) anchored at the transformed baseline point. |
| **G5: Live macOS Window Text + Path Frame** | `demo/postgraphics_mac.jolt` (`bb demo:postgraphics-mac --frames 300 --auto-close`) | Extend `demo/postgraphics_mac.jolt` to drive `lowering/lower-frame` → `wgpu-renderer/encode-frame` for an $800 \times 600$ scene combining `:frame/clear`, `:draw/fill-rect`, a curved + self-intersecting `:draw/path` (with `:fill` and `:stroke`), and three `:draw/text` runs (`:start`, `:center`, `:end`). Verify 300 live window frames present cleanly and `pixel-check!` readback passes on background, rect, path fill, path stroke, and glyph ink pixels (`exit 0`). |
| **G6: Atlas & Buffer Caching + Device-Lost Recovery** | `test/dao/postgraphics/wgpu_renderer_test.cljc` | Over 100 consecutive frames of the path + text scene in `mock_wgpu.cljc`, assert:<br>- `1` `:wgpu/create-texture` and `1` `:wgpu/write-texture` for the glyph atlas on frame 1; `0` texture creations/writes on frames `2..100`.<br>- `0` vertex `:wgpu/write-buffer` effects on frames `2..100` (static vertex buffers cached; only the per-frame uniform arena `:wgpu/write-buffer` + `:wgpu/submit-frame` emit).<br>- On `:wgpu/device-lost` followed by `:wgpu/ready` (`:device-epoch 2`), the atlas and vertex buffers re-mint with strictly higher `:res/id`s from retained frozen bytes. |

---

## 7. Slice Plan, Open Decisions & Risks

### 7.1 Implementation Slice Plan (`W3-a` .. `W3-d`)

1. **Slice W3-a — Font Atlas, Unicode Scalar Metrics & Lowering Prerequisite (`font.cljc`, `lowering.cljc`)**:
   - Author `tools/gen_monospace_atlas.clj` and `src/cljc/dao/postgraphics/font.cljc` (96-glyph RLE coverage table, `atlas-rgba-bytes`, `string->codepoints`, `measure-text-advance`, `text-quad-vertices`).
   - Update `src/cljc/dao/postgraphics/lowering.cljc` to retire `count * 0.6` (`r4` §2.1-1) in favor of `font/measure-text-advance`, emit `:baseline-x`/`:baseline-y` alongside `:screen-x`/`:screen-y`, and validate `:draw/path` segment tuples + `:stroke-width`.
   - *Gate*: `test/dao/postgraphics/font_test.cljc` + existing `lowering` tests green on JVM and Jolt (Gate G4 metric/codepoint assertions).
2. **Slice W3-b — Pure `.cljc` 2D Path Tessellator & Analytical-AA Packer (`path.cljc`)**:
   - Author `src/cljc/dao/postgraphics/path.cljc`: affine pre-transform, de Casteljau quadratic/cubic flattening (`0.25 px`), Bentley–Ottmann + $y$-monotone non-zero-winding sweep triangulator, stroke expander (`:bevel`/`:miter`/`:round` joins, `:butt`/`:square`/`:round` caps), $\pm 0.5\text{-px}$ analytical-AA fringe generator, and `Packed12F` packers for `:draw/path`, `:draw/fill-rect`, `:draw/stroke-rect`, `:draw/fill-circle`, `:draw/stroke-circle`, and `:draw/image`.
   - *Gate*: `test/dao/postgraphics/path_test.cljc` green on JVM and Jolt (Gates G1 and G2 geometry assertions).
3. **Slice W3-c — WGSL Shaders, Renderer Integration & Native `VertexBufferLayout` (`wgsl.cljc`, `wgpu_renderer.cljc`, `mock_wgpu.cljc`, `context.rs`)**:
   - Author `src/cljc/dao/postgraphics/wgsl.cljc` (`FILL_2D` and `IMAGE_2D`/`TEXT_2D` shaders).
   - Update `src/cljc/dao/postgraphics/wgpu_renderer.cljc` to encode all v1 2D ops and `:draw/text`, manage the per-epoch font atlas texture/view/sampler and 1×1 white placeholder texture, and memoize static 2D vertex buffers.
   - Update `src/cljc/dao/postgraphics/mock_wgpu.cljc` to check `@group(1)` texture binding on pipeline kind `1`.
   - Update `native/jolt-wgpu/src/context.rs:558` to attach the 48-byte `Packed12F` `wgpu::VertexBufferLayout` whenever `vs_main` declares `@location(_)` inputs.
   - *Gate*: `test/dao/postgraphics/wgpu_renderer_test.cljc` (Gate G6) + `cargo test` in `native/jolt-wgpu` green.
4. **Slice W3-d — CPU 2D Oracle Parity & Live macOS Window Demo (`raster.cljc`, `demo/postgraphics_mac.jolt`)**:
   - Add `render-2d!` to `src/cljc/dao/postgraphics/raster.cljc` for CPU vs. GPU headless readback parity (`test/dao/postgraphics/w3_oracle_test.cljc`, Gate G3 & Gate G4 readback).
   - Upgrade `demo/postgraphics_mac.jolt` (`bb demo:postgraphics-mac`) to render the live W3 path + aligned text scene and verify all five pixel-class readback probes (Gate G5).

### 7.2 Open Decisions

- **Bitmap Coverage Atlas vs. SDF / MSDF for Large Display Typography (Open)**: W3 uses an 8-bit analytical-coverage bitmap atlas (`16 × 32` cell, `20.0 px` native EM height) stored in `RGBA8_UNORM`, which renders crisp, artifact-free glyphs across standard UI/HUD sizes (`10–28 px`) and satisfies v3's screen-space text contract without SDF corner-rounding or shader median-of-three branches. Whether a future version adds an MSDF atlas for large-scale display text (`> 48 px`), or relies on v3's guidance to pre-rasterize large/transformed display text as `:draw/image`, remains **Open**.
- **Proportional Fonts, Kerning (`GPOS`) & Host Font-Byte Acquisition (Open)**: V3 scopes `:draw/text` to LTR single-style runs, leaves kerning and glyph outlines host-specific, and mandates fallback to System Monospace whenever exact upstream metric parity is not guaranteed (`dao.postgraphics.v3.md:141–186`). Supplying custom `.ttf`/`.otf` font bytes over `dao.stream` into a pure `.cljc` outline parser + shaper is out of scope for W3 and remains **Open** (`r4` §10.2).
- **Exposing `:stroke-join`, `:stroke-cap`, and `:miter-limit` in Bytecode Validation (Open)**: V3 fixes `:bevel` joins and `:butt` caps in the producer bytecode contract (`dao.postgraphics.v3.md:298–316`). `dao.postgraphics.path/expand-stroke` implements `{:bevel :miter :round}` joins and `{:butt :square :round}` caps internally, but whether a post-v4 bytecode revision exposes `:stroke-join`, `:stroke-cap`, and `:miter-limit` keys on `:draw/path` remains **Open**.
- **Consolidation with `src/cljc/datomworld/demo/earth_moon_mac.cljc` (Open)**: The merged tree (`origin/master` @ `5216f1d2`) contains `demo/postgraphics_mac.jolt` (the W2 direct-drive macOS SDL3 + `jolt-wgpu` demo) and `src/cljc/datomworld/demo/earth_moon_{scene,runner}.cljc`, whereas `src/cljc/datomworld/demo/earth_moon_mac.cljc` has not yet landed on master. W3-d grounds its live-window acceptance gate in `demo/postgraphics_mac.jolt`; once W4 lands 3D mesh pipelines in `wgpu-renderer` and `earth_moon_mac.cljc` is commissioned, the W3 HUD text/path overlay composes directly into the same pass stream.

### 7.3 Risks & Mitigations

- **Sweep-Line Floating-Point Degeneracies on Nearly Collinear / Self-Overlapping Edges**:
  - *Risk*: Floating-point rounding in segment-intersection coordinates can violate strict vertical sweep ordering on near-tangent Bézier subdivisions or coincident subpath edges.
  - *Mitigation*: Snap flattened coordinates to the $2^{-16}\text{ px}$ fixed-point lattice before intersection detection, coalesce coincident segments by summing their $\delta_w \in \{+1, -1\}$ winding weights, use `EPSILON = 1.0e-6` collinearity checks, and bound curve recursion to `MAX_SUBDIV_DEPTH = 16`.
- **Alpha Doubling on Translucent Self-Overlapping Strokes (`src.a < 1.0`)**:
  - *Risk*: A thick stroke (`:stroke-width w`) with translucent alpha (`src.a < 1.0`) whose inner corner folds over itself or whose subpaths cross can double-blend overlapping triangles if emitted as raw per-segment quads.
  - *Mitigation*: Clamp inner join vertices to the miter intersection $I_{\text{in}}$ (preventing local inner-corner fold-over), extrude the $1.0\text{-px}$ AA skirt only along the stroke's outer boundary, and when `(< (nth stroke-color 3) 1.0)` on a multi-segment/self-crossing stroke, feed the stroke's offset boundary polygon through `triangulate-nonzero` so every covered pixel is shaded at most once.
- **Interpreter-Mode CPU Tessellation Cost on Mobile (`r4` §10.1)**:
  - *Risk*: Chez Scheme interpreter mode on iOS (W5) executes $10\text{–}30\times$ slower than macOS JIT.
  - *Mitigation*: `wgpu-renderer` memoizes the tessellated `Packed12F` bytevector per draw key `[(:op/kind draw) (:op draw) (:model-m draw)]` alongside `:static-buffers`, so steady-state UI/HUD paths and text labels tessellate and upload only on scene change. If dynamic per-frame path animation exceeds the W5 frame budget on iOS, `r4` §10.1's pure-seam fallback (`jolt_wgpu_tessellate_path`) can be activated without altering any stream, effect, or wire contract.
