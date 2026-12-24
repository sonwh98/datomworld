# RULING: Systematic `dao.gui` v2 Semantic-Coverage Contract for U7 Retirement

- **Ratified by:** Lead System Architect (`docs/agents/roles/architect.md`)
- **Date:** 2026-12-24 (GMT `04:48:00 GMT` / Local `11:48:00 +07`)
- **Status:** **Ratified Architectural Ruling** — governs GUI producer & sibling observer parity for the `dao.postgraphics` v11 U7 baseline retirement
- **Inspected Baseline:** `master` @ `caf383dff` (incorporating text-preservation `3a53f89f0` and inline-viewport scene roots `116313738` per `dao.gui.v2.md` §9)

**Authorities, in precedence order:**
1. [`datom.world.md`](./datom.world.md) & [`datom.world.abi.md`](./datom.world.abi.md) — Axiom 2 (*"Interpretation Creates Semantics: one stream, many interpretations"*), Unitarity (*"Do not lose information"*), *"Derive, don't persist"*, and explicit causality with zero hidden state.
2. [`docs/agents/malleability.md`](../agents/malleability.md) — High cohesion, loose coupling, bounded complexity (2–5 public entry points per namespace), and dependency-graph hygiene.
3. [`dao.postgraphics.v11.md`](./dao.postgraphics.v11.md) — Layer 1 universal semantic visual IR (`dao.postgraphics.world`, `geometry`, `query`, `profile`), §2.1 whole-projection coverage (*"no silent skip"*), §2.2 negative contract, and §7 transplant/deletion ledger.
4. [`dao.gui.v2.md`](./dao.gui.v2.md) (including §9 ratified inline-viewport contract) & [`dao.gui.md`](./dao.gui.md) — Pure immediate-mode UI compiler, `BoxConstraints` layout, pure `cache-in`/`cache-out` subtree memoization, total diagnostics, 2D/3D spatial composition, and derived accessibility/focus.
5. [`dao.gui.event.md`](./dao.gui.event.md) & [`dao.gui.event.v2.md`](./dao.gui.event.v2.md) — Gesture arenas, root-to-target `:interaction/path`, `:touch-action` policy intersection, affine & 3D spatial hit-testing, focus/IME/wheel/gamepad, and `:foreign-surface` lifecycle/forwarding.

---

## Executive Summary & Diagnosis of the Three U7 Holds

The U7 retirement deletes the v1–v10 flat bytecode producer (`dao.gui.compiler/compile-ui`) and flat lowerer (`dao.postgraphics.lowering`) once the Layer 1 World producer (`dao.gui.compiler/compile-world`) and its pipe/stream observers prove semantic parity.

U7 has held **three consecutive times** on GUI parity (`3a53f89f0` authored text loss in glyph-only shapers; `116313738` inline viewport 3D geometry loss; and Hold #3 at `compiler.cljc:2105` diegetic 3D panel extent corruption and child hit-geometry loss) for one structural reason:

> `compile-world` was originally built as a **post-hoc op-stream scraper** over `compile-node`'s v4–v7 flat-op intermediate representation rather than a **lossless structural projection** of `dao.gui`'s semantic tree, and `test/dao/gui/compiler_world_test.cljc` tested happy-path structural validity (`(= [] (world/structural-diagnostics w))`) rather than **injectivity / sensitivity** (distinct authored inputs must yield distinct Worlds) and **end-to-end observer equivalence** (geometry projection, `dao.gui.event` replay, `dao.gui.a11y`, and `dao.gui.foreign-surface` lifecycle).

A structurally valid World (`structural-diagnostics = []`) can still violate **Unitarity** whenever the lowerer collapses gradients to opaque black, strips inner transforms/clips from diegetic regions, drops `:interaction/path` ancestors during geometry projection, erases `:mode :platform-view` during negative-contract sanitization, or silently skips raw draw/clip ops in `world-lower-ops`'s `:else` branch.

This ruling enumerates the **complete closed set of 9 remaining semantic-coverage gaps** across `dao.gui.compiler` and its coupled Layer 1 / GUI observers, rules the exact representation and lowerer contract for each, specifies a **single consolidated pre-deletion implementation round**, and defines the exact verification gates for the final U7 cutover run.

---

## 1. Systematic Enumeration: Flat Producer Surface vs. Pipe-Based World Path

### 1.1 Complete Primitive, Combinator & Op-Kind Coverage Matrix

Method: every Hiccup tag in `compile-node-raw` (`compiler.cljc:1234-1237`), every compiler combinator (`overlay`, `compile-box`, `compile-memo`, `styled`, `interaction`), every flat `:op/kind` emitted by `compile-ui` or accepted in raw op contributions, and every downstream `dao.gui` / Layer 1 consumer was traced end-to-end against `compile-world` -> `dao.postgraphics.{world,geometry,query}` -> `dao.gui.{event,a11y,foreign-surface}`.

| Surface / Primitive / Op | Flat Path (`compile-ui` + `lowering`) | World Path (`compile-world` + Layer 1) | Audit Status |
|---|---|---|---|
| `:column`, `:row`, `:stack`, `:gui/button` | Measured layout + `:transform/push` placements | `:ui/group` with `:transform [:translate x y]` | **COVERED** |
| `:gui/row`, `:gui/column`, `:gui/wrap`, `:gui/grid`, `:gui/stack` | `BoxConstraints`, flex, tracks, `:z-index` sort | Same `compile-node` layout; `:z-index` ordering preserved in `:children` & `:op/precedence` | **COVERED** |
| `:gui/list`, `:gui/table` | Windowed `:render-item` + `:clip/push-rect` | Windowed `:render-item` + `:ui/group {:clip [:rect ...]}` (**breaks when `:postgraphics/version` omitted**) | **GAP-4** |
| `compile-box` (`:padding`, `:aspect-ratio`, min/max box) | Inset box + child `:translate [l t]` + `:baseline` | Same `compile-box` before World tap | **COVERED** |
| `(compiler/overlay ...)` | `:overlay` buffer anchored via `:transform/push {:absolute? true}` | Dedicated `:overlay` `:ui/group` after `flow-children` (**clips double-translate if v4 profile active**) | **GAP-4** |
| `:gui/rich-text`, `:gui/text-input`, `:gui/text-area` (text runs & editor visuals) | `:draw/glyph-run` + selection/underline/preedit/caret `:draw/fill-rect` + editor `:clip/push-rect` + `:text/geometry` | `:text/paragraph` from resolved `::spans` (`H1` fixed `3a53f89f0`), selection/underline/caret `:vector/shape`s (**drops `:wrap?`, `:max-width`, `:align`, `:language`, `:outline`**) | **H1 FIXED** + **GAP-6** |
| `:text` (`:gui/text`) | `:draw/text` + `op-attrs` (`:align`, `:halo-*`, `:rotation`, `:path`, `:opacity`) | `:text/paragraph` (**drops `:align`, `:language`, `:outline`/`:halo-*`, `:path`, `:rotation`, `:opacity`**) | **GAP-5E, GAP-6** |
| `:rect` + `:gui/style` (`:draw/fill-rect`, `:draw/rrect`, `:draw/box-shadow`, `:backdrop/blur`, `:state/blend-2d`) | Solid or gradient `:fill`, `:stroke*`, `:radii`, `:spread`, `:blur`, `:blend`, `:opacity` | `:vector/shape` (**collapses gradients & `:encoded` colors to black; drops `:gui/style` if `:postgraphics/version` omitted; drops `:stroke-*`, `:spread`, `:opacity`**) | **GAP-4, GAP-5** |
| `:image` (`:gui/image`, `:draw/image`) | `:draw/image` (`:image/source`, `:image/fit`, `:image/src-rect`, `:image/orientation`, `:opacity`) | `:ui/image` + `:definitions` declaration (`compiler_world_test.cljc:292`) | **COVERED** |
| `:clip`, `:gui/scroll` | `:clip/push-rect`, scroll `:transform/push`, `:pan`/`:fling`/`:wheel` region, `:scroll/can-scroll` | `:ui/group {:clip ...}` + `:meta/region` (**double-translates clip if v4 profile active; `geometry/project` drops scroll ancestor from child `:interaction/path` & `:touch-action`**) | **GAP-2, GAP-4** |
| `:transform` | `:transform/push` (`:translate`, `:scale`, `:rotate`, row-major 3×3 `:matrix`, `:opacity`) | `:ui/group {:transform ...}` (**row-major 9-element `:matrix` transposed & translation-erased as column-major `:matrix9`; drops `:opacity`**) | **GAP-5B, GAP-5E** |
| `:gui/viewport-3d` (external `:portal/root` & inline 3D `:ops`) | `:viewport/push`, isolated `:camera3d/set*`, `:draw3d/*`, 3D `:transform/push`, `:light/*` | `:view/portal` + embedded `:scene/group` (`H2` fixed `116313738`; **still drops 3D `:transform/push`, lights, mesh `:normals`/`:uvs`/`:colors`/`:texture`, `:camera3d/set-v5`, `:cache-layer?`**) | **H2 FIXED** + **GAP-7** |
| `:gui/world-anchor` | Projects 3D `:point` through scoped/capability camera into `:overlay` | Projected into `:overlay` `:ui/group` (** requires `pg/EPSILON` instead of U7-deleted `pgv/EPSILON`; clip double-translate under GAP-4**) | **GAP-4, GAP-9** |
| `:gui/diegetic-3d` | Offscreen `:target/push` + `texture-regions` 3D `:quad3d` child hit regions | `:scene/panel` (**Hold #3: corrupts panel `:local-size`/`:quad3d`/`:pose` when panel non-interactive; drops child placement/clips/hit `:quad3d`; `geometry/project` & `query/panel-target` broken on panels**) | **GAP-1 (Hold #3)** |
| `:gui/foreign-surface` + `dao.gui.foreign-surface/step` | `:draw/image [:external id]` or `:platform-view` `:meta/region` + `foreign/step` lifecycle & refusals | `:view/surface` + `:meta/region` (**erases `:mode :platform-view`; drops `:scale`; drops diegetic `:platform-view` refusal evidence; `foreign/step` only reads flat op vectors**) | **GAP-3** |
| Raw 2D draw/clip ops in contributions (`:draw/stroke-rect`, `:draw/*-circle`, `:draw/path`, `:clip/push-oriented-rect`, `:clip/push-path`) | Validated and lowered by `lowering/lower-frame` | **Silently skipped** by `world-lower-ops` `:else` branch (`compiler.cljc:2369`), leaving inner ops unclipped or dropping shapes | **GAP-8** |
| `:meta/region` (`:a11y/*`, `:focus/*`, `:gui/cursor`, `:interaction/path`, `:touch-action`) + `geometry/project` + `a11y` | Full `:interaction/path`, intersected `:touch-action`, presentation-ordered `a11y/accessibility-tree`, `:gui/cursor` | **`:gui/cursor` omitted from `semantic-attrs`; `geometry/project` drops ancestor `:interaction/path` & `:touch-action` intersection; `report-nodes` breaks `a11y` sibling presentation order; `yang.postgraphics.a11y` drops `:a11y/value` & label-only nodes** | **GAP-2, GAP-8, GAP-9** |
| `compile` (total diagnostics + `:gui/memo-key`), `:space :extent`, `dao.gui.runtime` | `(compile form props db caps cache-in?)` -> `{:frame :cache-out :diagnostics}`; `runtime` calls `compile-ui`; `lowering` uses `:viewport-size` | **`compile` & `runtime` still hardwired to flat `compile-ui`; `compile-world` lacks memo/diagnostics & ignores `:viewport-size` for `:space :extent`; `replay-memo` misses nested panel regions** | **GAP-9** |
| Legacy GPU-only flat commands (`:target/push`, `:draw/post`, `:state/depth-*`, `:xr/multiview-*`, `:platform-view/splits`) | Lowered in v5–v10 `lowering.cljc` | Excluded from Layer 1 by `dao.postgraphics.v11.md` §2.2 (owned by Layer 2/3 Yang lowerers, custodian, and surface adapters) | **EXPLICIT V11 NARROWING** |

---

### 1.2 Historical Hold Baseline (Already Fixed on `master`)

- **H1 — Authored Text & Resolved Span Loss Under Geometry-Only Shapers (`FIXED` in `3a53f89f0`):**
  `shaped-text` (`compiler.cljc:849-856`) previously forwarded only `(:glyph-runs shape)` under `(affine-profile?)`, and `world-lower-ops` attempted to read `:text` back from glyph payloads that carried only `:glyph/atlas` and `:glyph/quads`. Fixed by emitting resolved `::spans` directly into `:text/paragraph` `:runs` when `(::emit-world? ctx)` is active. *(Residual paragraph attributes `:wrap?`, `:max-width`, `:align`, `:language`, `:outline`, `:path`, `:rotation` are captured in **GAP-6** below.)*
- **H2 — Inline `:gui/viewport-3d` Scene & Camera Loss (`FIXED` in `116313738` per `dao.gui.v2.md` §9):**
  `world-lower-portal` previously fabricated a dangling `:portal/portal-N` external root and dropped inline `:draw3d/*` vertices and `:camera3d/set`. Fixed by embedding a local `:scene/group` `[W S]` as `:view/portal`'s `:root` and first `:children` entry, containing `:scene/camera` and `:scene/geometry`. *(Residual 3D transforms, lights, mesh attributes, and `:camera3d/set-v5` inside inline `:ops` are captured in **GAP-7** below.)*

---

### 1.3 Complete Enumeration of Remaining Semantic-Coverage Gaps (`GAP-1` .. `GAP-9`)

#### GAP-1 (`P0` — Hold #3, Defect of Record): Diegetic 3D Panel Extent Corruption, Inner Hit-Geometry Loss, and 3D Spatial Projection (`:gui/diegetic-3d` -> `:scene/panel`)
- **Flat-path evidence:** `src/cljc/dao/gui/compiler.cljc:945-1028` (`texture-regions`, `diegetic-3d`), `src/cljc/dao/postgraphics/lowering.cljc:1750-1763`, `test/dao/gui/interaction_test.cljc:654-673, 699-736`.
- **World-path failure evidence:** `src/cljc/dao/gui/compiler.cljc:2102-2148` (`world-lower-panel`), `src/cljc/dao/postgraphics/geometry.cljc:292-338, 361-383`, `src/cljc/dao/postgraphics/query.cljc:585-601`.
- **Invariants violated:** Unitarity (`datom.world.md:32`), Axiom 2 (*one World, many consistent interpretations*), *"Derive, don't persist"*.
- **Exact mechanics (four coupled sub-defects):**
  1. **1A — Panel `:quad3d`, `:pose`, and `:local-size` stolen from first interactive child (`compiler.cljc:1026, 2110-2114, 2145`):** When `:gui/diegetic-3d` has no interaction `metadata` of its own and at least one interactive child (`(seq regions)`), `diegetic-3d` (`:1026`) omits `surface-region`. `world-lower-panel` (`:2110-2114`) then selects `(first world-3d-regions)` — **the first interactive child's region** — as `surface-region`, overwriting `:scene/panel`'s `:quad3d`, `:pose`, and `:local-size` with the child's sub-quad and dimensions (`50×25` instead of `100×50` in `u7-complete-panel.clj`), while `(max 1 ...)` at `:2145` clamps valid fractional dimensions `< 1.0` to `1`. Conversely, when `metadata` is `nil` and `(empty? regions)`, `diegetic-3d` (`:1026`) conses a synthetic `surface-region` (`{:node-id id :target/id id}`), causing `world-lower-panel` to emit an unauthored `:meta/region` child on a non-interactive panel.
  2. **1B — Inner interactive child placement, transforms, clips, and 3D hit quads erased (`compiler.cljc:1020, 2119-2135`):** `diegetic-3d` (`:1020`) strips all `:meta/region` ops out of `pass` (`(remove #(= :meta/region (:op/kind %)) ops)`). `world-lower-panel` (`:2119-2135`) lowers `inner-ops` without regions, discards `(:quad3d r)` from `world-3d-regions`, and appends bare `:meta/region {:rect [0 0 rw rh]}` nodes directly under `:scene/panel` outside every inner `:ui/group` transform and clip. Moving Button B from `x = 25` to `x = 50` inside `:row` produces **byte-identical Worlds** (`(= a b)` is `true` in `u7-panel-routing.clj`), and inner panel clips (`diegetic-regions-follow-texture-clips`) vanish from region geometry.
  3. **1C — `dao.postgraphics.geometry/project` and `to-event-space` blind to `:scene/panel` (`geometry.cljc:302-322, 361-370`):** `geometry/project` traverses `:scene/panel` as if it were a 2D `:ui/group` at `[0, 0]`, leaking enclosing 2D layout translations and viewport 2D `:clip`s into the panel's texture space and emitting 2D `:cartesian` `:bounds` instead of isolated panel-local `[0..pw, 0..ph]` regions bilinearly mapped onto `:quad3d` (`:space :world-3d`). In addition, `to-event-space` (`geometry.cljc:361-370`) assumes every projected region has 2D `:bounds` and `:quad`, throwing on `:world-3d` spatial regions.
  4. **1D — `dao.postgraphics.query/panel-target` reads `:corners`/`:extent` instead of `:quad3d` (`query.cljc:586`):** `world.cljc:1892` defines `:quad3d` and `:local-size` on `:scene/panel` (neither `:corners` nor `:extent` is an admitted `:scene/panel` key), so `query/panel-target` ignores `:quad3d` on every World `:scene/panel` and falls back to a `1.0 × 1.0` quad around `:pose`.

#### GAP-2 (`P0`): Ancestor `:interaction/path` Truncation, `:touch-action` Intersection Loss, and `a11y` Sibling Order Loss in World Geometry Projection
- **Flat-path evidence:** `src/cljc/dao/gui/compiler.cljc:596-604, 1265`, `src/cljc/dao/postgraphics/lowering.cljc:1495-1520`, `src/cljc/dao/gui/a11y.cljc:59-82`, `test/dao/gui/interaction_test.cljc:59-66, 136-138, 389, 805-875`.
- **World-path failure evidence:** `src/cljc/dao/postgraphics/geometry.cljc:311-346`, `src/cljc/dao/gui/a11y.cljc:64-80`.
- **Invariants violated:** Unitarity, Axiom 2 (single presented-geometry truth driving `dao.gui.event` and `dao.gui.a11y`).
- **Exact mechanics:**
  1. `dao.gui.compiler` emits `:meta/region` as a **leaf node** (sibling of child `:ui/group`s inside `:gui/scroll`, `:transform`, `:gui/button`, `:gui/diegetic-3d`, `:gui/foreign-surface`), stamping the full root-to-target `:interaction/path` inside `[:op/meta :interaction/path]`. When `geometry/project` (`geometry.cljc:311-333`) walks `:roots` -> `:children`, `:ui/group` ancestors carry no `:op/meta`, so `path'` at every child `:meta/region` contains **only the child itself**, overwriting `:interaction/path` with a length-1 vector and discarding all interactive/accessible ancestors (`::scroll`, `::group`, outer panels). This breaks wheel bubbling over buttons, cooperative scroll+tap gesture arenas, foreign-surface `:gesture-yield` handoff, and parent-child tree nesting in `dao.gui.a11y/accessibility-tree`.
  2. `geometry/project` (`geometry.cljc:333`) sets `:touch-action (:touch-action (peek path))` instead of intersecting authored touch policies from root to target (e.g. `:none` on `:gui/scroll` + `:manipulation` on child `:gui/button` yields `:manipulation` instead of `:none` / `#{}`).
  3. `geometry/report-nodes` (`geometry.cljc:341-346`) sorts `:nodes` lexicographically by `(str :node-id)`, while `dao.gui.a11y/accessibility-tree` (`a11y.cljc:64-80`) preserves input vector order without sorting by `:paint-order` / `:op/precedence`, scrambling sibling order (e.g. `[::save ::outside ::next]` becomes `[::next ::outside ::save]`, violating `a11y.cljc:60` *"Siblings retain presentation order"*).

#### GAP-3 (`P0`): `:gui/foreign-surface` Host-View Mode Erasure, Missing `:scale` & Diegetic Refusal Evidence, and Flat-Only `dao.gui.foreign-surface/step`
- **Flat-path evidence:** `src/cljc/dao/gui/compiler.cljc:1031-1046, 1250-1257`, `src/cljc/dao/gui/foreign_surface.cljc:1-142`, `test/dao/gui/interaction_test.cljc:699-718, 739-803, 954-1065`.
- **World-path failure evidence:** `src/cljc/dao/gui/compiler.cljc:1716, 2122-2135, 2313-2320, 2345-2356`, `src/cljc/dao/postgraphics/profile.cljc:136`, `src/cljc/dao/gui/foreign_surface.cljc:49-87`.
- **Invariants violated:** Unitarity, v11 §3.1:155 (*"A host unable to realize required transforms, opacity or interleaving refuses before painting"*), v11 §2.2 negative contract.
- **Exact mechanics:**
  1. `world-sanitize-value` (`compiler.cljc:1716`) strips `:mode :platform-view` from `[:op/meta :foreign/surface]` (because `:platform-view` is in `pgp/excluded-values`), leaving `:foreign/surface` with **no `:mode` key** and making `:platform-view` indistinguishable from omitted mode unless mapped to a Layer-1-clean composition token.
  2. `:view/surface` nodes emitted at `compiler.cljc:2315, 2351` omit `:scale` (an admitted `:view/surface` key in `world.cljc:1880`).
  3. When a `:mode :platform-view` `:gui/foreign-surface` is placed inside `:gui/diegetic-3d`, `foreign-surface` emits no `:draw/image`, and `world-lower-panel` (`:2122-2135`) bypassed `world-lower-ops`'s `:view/surface` synthesis, losing all `:view/surface` presence in 3D space.
  4. `dao.gui.foreign-surface/step` (`foreign_surface.cljc:49-87`) only reduces flat op vectors (`:transform/push`, `:clip/push-rect`, `:meta/region`). Passing a Layer 1 `World` after U7 retires `compile-ui` produces zero surfaces and detaches everything instead of reconciling `:foreign-surface/attach`, `:resize`, `:detach`, `:unsupported` (`:world-3d-space`, `:non-axis-aligned-transform`, `:non-axis-aligned-clip`), and `:runtime-input`.

#### GAP-4 (`P0`): Legacy v4 `affine-profile?` Gating & Screen-Space Clip Double-Translation When `:postgraphics/version` Is Omitted
- **Flat-path evidence:** `src/cljc/dao/gui/compiler.cljc:55-57, 63-69, 78-79, 170-198, 737, 750, 967, 1163, 1199`.
- **World-path failure evidence:** `src/cljc/dao/gui/compiler.cljc:55-57, 2204-2219, 2399`.
- **Invariants violated:** Unitarity, coordinate-frame consistency (`v11` §3.1:152 `parent × local`).
- **Exact mechanics:** `affine-profile?` checks `(<= 6 (or (:postgraphics/version *capabilities*) 4))` and ignores `(::emit-world? *current-context*)`. Whenever `capabilities` omits `:postgraphics/version` (e.g. `{:measure-text ...}` in `compiler_test.clj` and `dao_gui.cljd`):
  1. `:clip`, `:gui/scroll`, `:gui/list`, `:gui/table`, and `overlay` shift `:clip/push-rect :rect` by screen-space `[abs-x abs-y]`, and `world-lower-ops` (`:2204-2219`) nests that `:rect` inside `:ui/group {:transform [:translate x y]}`, **double-translating every nested clip rectangle in the World** (`y` becomes `2y`, clipping away valid children and hit regions).
  2. `styled` (`:750`) silently drops **all `:gui/style` decorations**.
  3. `require-compatible-transform!` (`:65`) throws v4 `:dao.gui/translate-only-violation` on valid affine transforms.
  4. `:transform` (`:1199`) drops enclosing transforms from `:overlay` subtrees.

#### GAP-5 (`P0/P1`): Paint, Gradient, 3×3 `:matrix`, Opacity, Shadow, and Stroke Fidelity Loss
- **Flat-path evidence:** `src/cljc/dao/gui/compiler.cljc:330-358, 748-779, 1106-1116, 1190`, `src/cljc/dao/postgraphics/math.cljc:414-447`, `test/dao/gui/interaction_test.cljc:439-457`.
- **World-path failure evidence:** `src/cljc/dao/gui/compiler.cljc:1732-1737, 1788-1814, 1860-1869, 1920-1951, 2188-2202, 2236-2285`.
- **Invariants violated:** Unitarity, spatial/visual parity.
- **Exact mechanics:**
  1. **5A (`P0`) — Gradients & `:encoded` colors collapsed to black:** `world-color` (`:1732-1737`) collapses any value that is not a 4-number vector to `[0.0 0.0 0.0 1.0]`. Linear, radial, and conic gradient maps (such as `{:paint/kind :linear-gradient :start [0 0] :end [100 0] :stops ...}` in `interaction_test.cljc:439` or canonical Layer 1 `{:kind :linear ...}`) and tagged `[:encoded space rgba]` colors (`world.cljc:1636`) are silently destroyed on `:draw/rrect` and `:draw/fill-rect`, even though `world.cljc:1710-1721` natively admits gradient paints and encoded colors.
  2. **5B (`P0`) — Row-major 3×3 `:matrix` transposed & translation-erased:** `validate-transform-attrs` (`:332`), `transform-bounds` (`:351`), and `math/matrix-op->mat4` (`math.cljc:419`) define 9-element `:transform {:matrix [m00 m01 tx m10 m11 ty 0 0 1]}` as **row-major** 2D affine. `world-transform-of` (`:1805`) emits `(into [:matrix9] matrix)` verbatim, which `geometry/transform-matrix` (`geometry.cljc:53`) interprets as **column-major 3×3 with zero 4th column** — transposing `(m01, m10)` and putting `(tx, ty)` into the Z column so **every 2D `:matrix` translation is erased to `(0, 0)`**!
  3. **5C (`P1`) — 3D `:transform/push` components dropped:** `world-transform-of` (`:1791-1800`) drops the 3rd element `z` of 3D `:translate [x y z]` and `:scale [sx sy sz]`, and ignores 3-element Euler `:rotate [rx ry rz]` (`math.cljc:433`).
  4. **5D (`P1`) — Stroke, zero-width stroke, shadow `:spread`/`:kind`, & uncoalesced shadow+backdrop flush:** `world-lower-ops` (`:2259-2260`) drops `:stroke-join`, `:stroke-cap`, `:miter-limit`, `:stroke-dash`, `:stroke-dash-offset` (`:phase`), and `:fill-rule`; turns `:stroke-width 0` into `0.001` instead of omitting stroke; `world-shadow-of` (`:1860`) drops `:spread` and hardcodes `:kind :drop` (ignoring `:inner`); and `world-flush-pending` (`:1920-1951`) splits matching-rect shadow + backdrop (without fill/stroke) into two shapes instead of coalescing them.
  5. **5E (`P1`) — Common `:opacity` dropped outside `:image`:** `:opacity` on `:transform`, `:rect`, `:text`, `:clip`, or `:gui/style` is preserved only on `:ui/image` (`:2332`) and dropped on `:ui/group`, `:vector/shape`, and `:text/paragraph` (`world.cljc:1863` admits `:opacity` on all node kinds).

#### GAP-6 (`P1`): Typography & Paragraph Layout Semantics Dropped on `:text/paragraph`
- **Flat-path evidence:** `src/cljc/dao/gui/compiler.cljc:830-862, 1080-1105`, `src/cljc/dao/postgraphics/lowering.cljc:540-585`.
- **World-path failure evidence:** `src/cljc/dao/gui/compiler.cljc:851-856, 1777-1783, 2287-2307`.
- **Invariants violated:** Unitarity, v11 §3.1:154 typography preservation.
- **Exact mechanics:** In `shaped-text`, `wrap?` and `max-width` determine line wrapping in flat `:glyph-runs`, yet neither `:wrap?` nor `:max-width` is emitted on `:text/paragraph` (despite `world.cljc:1805-1806, 1877` explicitly supporting `:wrap?` and `:max-width` on `:text/paragraph`). Changing `:wrap?` or `:max-width` inside a fixed-size container without underlines yields identical `:text/paragraph` nodes. Furthermore, `:align`, `:language`, `:outline` (and flat `:halo-width` + `:halo-color`), `:path` (`:segments` / polyline + `:path-offset`), and `:rotation` on `:text` / `:gui/rich-text` are dropped by `world-lower-ops`.

#### GAP-7 (`P1`): Inline `:gui/viewport-3d` 3DTransforms, Lights, Mesh Attributes, `:camera3d/set-v5`, and `:cache-layer?` Dropped
- **Flat-path evidence:** `src/cljc/dao/gui/compiler.cljc:898-916`, `src/cljc/dao/postgraphics/lowering.cljc:24-75, 665-740, 1365-1405`.
- **World-path failure evidence:** `src/cljc/dao/gui/compiler.cljc:2002-2099`.
- **Invariants violated:** Unitarity, `dao.gui.v2.md` §9 inline-viewport fidelity.
- **Exact mechanics:**
  1. `world-lower-scene-ops` (`:2066`) filters flatly with `(filter #(#{:draw3d/lines :draw3d/triangles :draw3d/mesh} (:op/kind %)) ops)`, stripping all `:transform/push` .. `:transform/pop` brackets inside `:ops` — translating, rotating, or scaling 3D geometry via `:transform/push` produces **identical Worlds**.
  2. Inline `:draw3d/mesh` attributes `:normals`, `:uvs`, `:colors`, `:texture/source`, and `:double-sided?` are dropped (`:2058-2064`).
  3. Inline 3D lights (`:light/directional`, `:light/point`, `:light/spot`, `:light/clear`) in `:ops` are dropped (`:2066`), even though `world.cljc:1885-1887` already defines `:light/directional`, `:light/point`, and `:light/spot`.
  4. `:camera3d/set-v5` (`:camera3d/view-matrix` + `:camera3d/projection-matrix`) is missed by `(= :camera3d/set (:op/kind %))` (`:2076`); sub-unit portal `:extent` is clamped by `(max 1 ...)` (`:2072`); and `:gui/cache-layer?` / `:cache-layer?` on `:gui/viewport-3d` is not forwarded to `:view/portal`'s `:cache-layer?` (`world.cljc:1879`).

#### GAP-8 (`P1`): Silent Skip of Raw 2D Draw/Clip Ops in `world-lower-ops` & Missing `:gui/cursor` Metadata Lowering
- **Flat-path evidence:** `src/cljc/dao/gui/compiler.cljc:96-99, 512-514, 1226-1230, 1301-1305`, `test/dao/gui/compiler_test.clj:7-13, 55-72`, `test/dao/gui/interaction_test.cljc:1030-1036`, `docs/design/dao.gui.event.v2.md` §3.2.
- **World-path failure evidence:** `src/cljc/dao/gui/compiler.cljc:512-514, 1711-1727, 2369-2371`.
- **Invariants violated:** Unitarity, v11 §2.1:87 (*"no silent skip"*).
- **Exact mechanics:**
  1. `world-lower-ops`'s `:else` catch-all (`:2369`) silently skips raw 2D ops valid in `dao.gui` contributions: `:draw/stroke-rect`, `:draw/fill-circle`, `:draw/stroke-circle`, `:draw/path`, `:clip/push-oriented-rect` (leaving inner ops **unclipped**), and `:clip/push-path` (leaving inner ops **unclipped**), while also silently swallowing unsupported legacy GPU ops instead of failing closed.
  2. `:gui/cursor` (`dao.gui.event.v2.md` §3.2, consumed by `dao.gui.event.pointer:196, 1972`) is missing from `semantic-attrs` (`compiler.cljc:512`), leaking onto draw ops and getting dropped instead of entering `:meta/region` `:op/meta`.
  3. `world-sanitize-value` (`compiler.cljc:1725`) does not sanitize map keys `k` (only values `v`), risking metadata or excluded-value leaks if a map key inside `:op/meta` is composite or carries metadata.

#### GAP-9 (`P0`): Total `compile` / Memoization Cutover, `:space :extent` Viewport Sizing, U7 Deleted-Require Coupling, and Sibling `yang.postgraphics.a11y` Parity
- **Flat-path evidence:** `src/cljc/dao/gui/compiler.cljc:14, 1316-1404, 1674-1695`, `src/cljc/dao/gui/runtime.cljc:52`, `src/cljd/datomworld/demo/dao_gui.cljd:80`, `test/dao/gui/interaction_test.cljc:12, 338, 372-398, 589-597, 805-952`.
- **World-path failure evidence:** `src/cljc/dao/gui/compiler.cljc:14, 1316-1341, 1674-1695, 2374-2454`, `src/cljc/yang/postgraphics/a11y.cljc:15-18`.
- **Invariants violated:** Malleability (`malleability.md`: broken coupling to U7-deleted `validation.cljc`), `dao.gui.v2.md` §1/§3.3 pure memoization & total diagnostic contract, v11 §4.1 event-space reflection height.
- **Exact mechanics:**
  1. `compile` (`:1674`) still delegates to flat `compile-ui`, and `compile-world` (`:2374`) has neither pure `cache-in`/`:cache-out` memoization nor total `:diagnostics` capture. Furthermore, `relative-regions` / `replay-memo` (`:1316-1341`) only inspect top-level `:flow` ops and must recurse into diegetic panel child ops once panel regions stay unstripped inside panels.
  2. `compile-world` (`:2419-2425`) ignores `(:viewport-size capabilities)` when computing `:space :extent`, using widget `[w h]` (`[300 280]`) instead of viewport `[400 400]`, shifting every `to-event-space` Y-reflection (`H - y - h`) by `120 px`.
  3. `dao.gui.compiler` (`:14`) requires `[dao.postgraphics.validation :as pgv]` (deleted in U7!) solely for `pgv/EPSILON` at `:928` (`pg/EPSILON` already exists in surviving `dao.postgraphics.math`), while `dao.gui.runtime/create-runtime` (`runtime.cljc:52`) and `datomworld.demo.dao-gui` (`dao_gui.cljd:80`) still call `compile-ui`.
  4. `yang.postgraphics.a11y/project` (`yang/postgraphics/a11y.cljc:16-17`) requires truthy `(:a11y/role meta)` (dropping label-only accessible regions like `{:a11y/label "Parts"}`) and omits `:a11y/value` from `select-keys` (dropping `:a11y/value false`).

---

## 2. The Ruled Contract (Per Gap)

### 2.1 Architectural Principles Governing All Nine Gaps

1. **Derive, Don't Pre-Flatten:** Layer 1 World is a hierarchical Merkle DAG. Wherever the flat producer pre-flattened structure (such as stripping `:meta/region` out of `:gui/diegetic-3d` into sidecar 3D quads, or baking v4 `abs-x`/`abs-y` into `:clip/push-rect`), the World producer **preserves the authored local tree intact**, and downstream observers (`dao.postgraphics.geometry`, `dao.postgraphics.query`, `dao.gui.foreign-surface`, `yang.postgraphics.*`) derive their projections from that single World.
2. **Explicit Contract Narrowing (What Is Retired, Not Ported):**
   - **Retire v1–v4 `:postgraphics/version < 6` flat compatibility mode:** Layer 1 v11 World has no v1–v4 flat VM consumers. Local coordinates and general 2D affine transforms on clips, overlays, and `:meta/region`s are unconditional (`:gui/viewport-3d` retains its explicit translation-only 2D layout-box check).
   - **Retire Layer 1 `:target/push`, `:draw/post`, `:state/*`, `:xr/multiview-*`, and `:platform-view/splits` pass splitting:** Per `dao.postgraphics.v11.md` §2.2, physical passes, stencil limits, MSDF atlases, and host under/over pass splits belong exclusively to Layer 2/3 lowerers and host surface adapters, never to `dao.gui.compiler`'s World output.
   - **Fail closed on unsupported raw ops:** Raw op vectors in `dao.gui` contributions remain supported for the 2D visual/clip/transform/region grammar (`GAP-8`), and inside `:gui/viewport-3d {:ops [...]}` for the 3D camera/transform/light/geometry grammar (`GAP-7`). Any unrecognized or §2.2-excluded raw op kind outside those grammars throws an explicit compiler error (`:dao.gui/unsupported-world-op`, caught into `:diagnostics` by `compile`), never a silent skip.

---

### 2.2 Per-Gap Specification: World Representation, Lowerer Design & Probe Assertions

#### Contract for GAP-1 (Diegetic 3D Panels & Spatial Regions)
- **World representation (`:scene/panel`):**
  - No new node kind needed (`:scene/panel` in `world.cljc:1891` already admits `#{:content :anchor :pose :shape :radius-m :arc-rad :height-m :quad3d :local-size}` plus common `:children`, `:opacity`, `:transform`).
  - `:scene/panel` carries the **authored** `:quad3d` (exact 4×vec3), `:pose` (`(world-quad3d->pose quad3d)`), `:shape :quad`, `:local-size {:width width :height height}` (exact positive numbers, **no `(max 1 ...)` clamping**), and `:content` (`(world-qualified-keyword "panel" target-id (name panel-id))`).
  - `:scene/panel`'s `:children` holds the **complete, unstripped lowered 2D UI subtree** of the panel (`flow` followed by `overlay` of the panel's inner `compile-node` contribution, with all `:ui/group` transforms, `:ui/group` clips, `:vector/shape`s, `:text/paragraph`s, `:view/surface`s, and `:meta/region`s in exact authored paint order).
  - If and only if `:gui/diegetic-3d` itself carries authored interaction/semantic `metadata` (non-nil `metadata`), prepend one panel-root `:meta/region` child `{:rect [0 0 width height] :op/meta ...}` as the first child of `:scene/panel`. When `metadata` is `nil`, emit **no** synthetic surface `:meta/region`.
- **Compiler & Lowerer design (`dao.gui.compiler`, `dao.postgraphics.geometry`, `dao.postgraphics.query`):**
  - In `diegetic-3d` (`compiler.cljc:994`): emit a structured carrier `{::panel {:target/id id :width width :height height :quad3d quad3d :metadata metadata :ops (into (:flow content) (:overlay content))}}` directly in `box :flow` (retiring `texture-regions`, `::offscreen-pass`, `emit-offscreen-passes`, and `isolate-world-ops` with `compile-ui`).
  - In `world-lower-panel`: read `:target/id`, `:width`, `:height`, `:quad3d`, `:metadata`, and `:ops` directly from `::panel`; optionally emit the panel's own `:meta/region` when `:metadata` is non-nil; call `(world-lower-ops st ops)` on the unstripped `ops`; attach resulting children to `:scene/panel`.
  - In `dao.postgraphics.geometry/project` (`geometry.cljc:292`): when visiting a `:scene/panel` node with `:shape :quad`, `:quad3d [a b c d]`, and `:local-size {:width pw :height ph}`:
    - Isolate panel descendants from outer 2D `model` and outer 2D `clips`: start a panel-local traversal with `pmodel = (m/identity-mat4)` and `pclips = [[[:rect [0 0 pw ph]] (m/identity-mat4)]]`, carrying outer `path` and `opacity'`.
    - Resolve each descendant `:meta/region` in panel-local 2D space. If fully clipped in panel space (`visible` is `nil`), zero opacity, or singular `pmodel`, omit it.
    - Map the visible panel-local corners (using the clipped rect corners when an inner axis-aligned clip narrows the region bounds, otherwise the `pmodel`-transformed local rect corners, matching `texture-regions` in `compiler.cljc:973-986`) via bilinear interpolation `(u = x / pw, v = y / ph)` onto `[a b c d]` to emit `{:space :world-3d :quad3d [...] :local-size {:width lw :height lh} :local [lx ly lw lh] :hit-mappable? true :opacity opacity' :paint-order order}`.
  - In `dao.postgraphics.geometry/to-event-space` (`geometry.cljc:361`): pass regions with `(= :world-3d (:space region))` (no 2D `:bounds`) through unchanged.
  - In `dao.postgraphics.query/panel-target` (`query.cljc:586`): resolve `:quad` corners via `(or (:quad3d panel-node) (:corners panel-node) ...)`, using `(:local-size panel-node)` when computing fallback pose-centered extents.
- **What probes must assert:**
  - `u7-complete-panel.clj`: non-interactive `100×50` `:gui/diegetic-3d` with a `50×25` interactive child button produces `:scene/panel` with `:local-size {:width 100 :height 50}`, `:quad3d` equal to the panel's authored quad, and zero unauthored panel region.
  - `u7-panel-routing.clj`: moving Button B from slot 1 (`x = 25`) to slot 2 (`x = 50`) yields `(not= world-a world-b)`, distinct Merkle addresses, and projected `:quad3d` on `::b` shifting from `[[0.5 0.0 -2.0] [1.0 0.0 -2.0] [1.0 0.5 -2.0] [0.5 0.5 -2.0]]` to `[[1.0 0.0 -2.0] [1.5 0.0 -2.0] [1.5 0.5 -2.0] [1.0 0.5 -2.0]]`.
  - Inner panel clip probe (`diegetic-regions-follow-texture-clips`): partially clipped child region narrows its projected `:quad3d`, fully clipped `::hidden` region is absent from `(geometry/project w)`, and unclipped sibling `::outside-clip` remains hit-testable via `dao.gui.event` XR raycast.

#### Contract for GAP-2 (`:interaction/path`, `:touch-action` Intersection & `a11y` Presentation Order)
- **World representation:** `:meta/region` nodes continue to carry intact `:op/meta` (including `:interaction/path`, `:touch-action`, `:recognizers`, `:interactive-events`, `:op/precedence`, `:a11y/*`, `:focus/*`).
- **Projection & Observer design (`dao.postgraphics.geometry`, `dao.gui.a11y`):**
  - In `dao.postgraphics.geometry/project` (`geometry.cljc:311-336`):
    - Derive a region's path `region-path` by combining any graph-ancestor `:op/meta` entries with `(get-in node [:op/meta :interaction/path])` (normalizing each entry to `[:node-id :recognizers :touch-action :interactive-events :op/meta]` or preserving authored path entries when non-empty, falling back to `(conj (vec path) (path-entry node))` when `[:op/meta :interaction/path]` is absent so hand-authored `world/menu.edn` fixtures behave identically).
    - Compute effective `:touch-action` on the region group via pure root-to-target policy intersection directly in `dao.postgraphics.geometry` (implementing the 15-line pure token-set intersection without importing `dao.gui.event.policy`, preserving Layer 1's downward-free dependency boundary; when no entry on `region-path` specifies `:touch-action`, keep `nil` as `geometry_test.cljc:178` expects).
  - In `dao.gui.a11y/accessibility-tree` (`a11y.cljc:62-82`): sort `entries` by minimum visible region `:paint-order` (falling back to `(get-in node [:op/meta :op/precedence])`, then original index in `nodes`) before grouping under `by-parent`, guaranteeing presentation order for siblings regardless of `report-nodes` map/key sorting.
- **What probes must assert:**
  - `tree` (`::scroll` -> `::button` / `::canvas`) compiled with `compile-world`, projected via `geometry/project` + `geometry/to-event-space`, and replayed through `dao.gui.event/replay` passes all 5 subscriptions (`"tap"`, `"wheel"`, `"key"`, `"pinch"`, `"hover"`), with wheel over `::button` reporting `:target-path [::scroll ::button]` and `::button`'s effective `:touch-action` intersecting `[:none :manipulation]` to `#{}` (`:none`).
  - `derived-accessibility-and-focus`: `a11y/accessibility-tree` over `(geometry/report-nodes (geometry/project w))` produces `[::group :region [::save ::outside ::next]]` in exact presentation order, and Tab / Shift-Tab / D-pad spatial focus replay identically.

#### Contract for GAP-3 (`:gui/foreign-surface` Mode & World-Driven `foreign-surface/step`)
- **World representation (`:view/surface` & `:op/meta`):**
  - On `:view/surface` (`world.cljc:1880`: `#{:identity :extent :scale}`): populate `:scale (or (:scale attrs) 1)` (or when numeric & non-negative) alongside `:identity` and `:extent [w h]`.
  - In `[:op/meta :foreign/surface]`: represent host-composited child-view mode using the Layer-1-admissible keyword **`:host-view`** (`:mode :host-view` in World `:op/meta`, translated from authored `:mode :platform-view` before `world-sanitize-value`, with `:external-texture` unchanged). Zero `:platform-view` tokens enter Layer 1 (`profile/scan-negative` remains `[]`).
  - Because `GAP-1` keeps unstripped inner ops inside `:scene/panel`, `world-lower-ops` lowers `:gui/foreign-surface` uniformly everywhere (both 2D layout and 3D `:scene/panel`), always emitting `:view/surface` + `:meta/region` when `(pos? width)` and `(pos? height)`.
- **Lifecycle interpreter design (`dao.gui.foreign-surface/step`):**
  - Upgrade `dao.gui.foreign-surface/step` (`foreign_surface.cljc:49`) to accept a Layer 1 `World` map (walking `:roots` -> `:children` with accumulated `model` matrix, `clips` axis-alignment flags, and `in-panel?` `:scene/panel` scope; keeping a small dispatch branch if a legacy vector is passed during transition, or clean World walk at cutover):
    - Translates `:mode :host-view` back to `:mode :platform-view` in host lifecycle state and emitted `:foreign-surface/attach` / `:resize` / `:unsupported` effects so `dao.gui.event` and host adapters see zero protocol change.
    - For `:host-view` (`:platform-view`): refuses `in-panel?` with `:world-3d-space`, non-axis-aligned `model` (rotation, shear, negative scale) with `:non-axis-aligned-transform`, and non-axis-aligned ancestor `:clip` (path clip or rect clip under non-axis-aligned `model`) with `:non-axis-aligned-clip`; otherwise tracks axis-aligned `[x y w h]` layout `:rect`.
    - For `:external-texture`: accepts both 2D and `:scene/panel` placements, tracking `{:width w :height h :scale scale}`.
- **What probes must assert:**
  - `[:gui/foreign-surface {:foreign/id :x :width 100 :height 80 :mode :external-texture}]` vs `{... :mode :platform-view}` produce distinct Worlds (`(not= w-tex w-host)`), both with `(= [] (profile/scan-negative w))` and `(= [] (world/structural-diagnostics w))`.
  - `(foreign/step state (compiler/compile-world ...))` passes every transition in `foreign-surface-lifecycle`, `foreign-surface-in-diegetic-target`, `platform-view-tracks-axis-aligned-bounds`, and `platform-view-unsupported-placements-emit-explicitly`.

#### Contract for GAP-4 (Unconditional Local/Affine World Coordinate Profile)
- **World representation & Contract narrowing:**
  - Retire the v1–v4 flat `:postgraphics/version < 6` compatibility profile at U7 cutover (`dao.gui.v2.md` §1–§2). Layer 1 v11 World is the sole target of `dao.gui.compiler`; all clips, overlays, styles, and regions compile in local coordinates under arbitrary valid 2D affine transforms.
- **Compiler design (`dao.gui.compiler`):**
  - Remove v4 screen-space clip shifting (`shift-absolute-coords`, `absolute-screen-space-op?`, `local-absolute-coords-key`, `:abs-x`/`:abs-y` clip baking) and `affine-profile?` gating when retiring `compile-ui` (or make `affine-profile?` unconditionally `true` whenever `(::emit-world? *current-context*)` is set prior to deletion).
  - `:gui/viewport-3d` retains its explicit `(:translate-only? ctx)` check (`compiler.cljc:904`).
- **What probes must assert:**
  - Compiling `[:column [:rect {:width 12 :height 7}] [:clip {:width 30 :height 20} [:rect {:width 30 :height 20 :node-id :inside :on-tap true}]]]` with minimal capabilities `{:measure-text ...}` (no `:postgraphics/version` key) produces local `:clip [:rect [0 0 30 20]]` under `[:translate 0 7]`, projecting `:inside` to `{:x 0.0 :y 7.0 :width 30.0 :height 20.0}` (never double-translated to `y = 14`!).
  - `:gui/style` emits `:vector/shape` decorations when `:postgraphics/version` is omitted from `capabilities`.

#### Contract for GAP-5 (Gradients, Encoded Colors, 3×3 `:matrix`, 3D Transforms, Stroke, Shadow & Opacity)
- **World representation:**
  - `:vector/shape` `:fill` uses full Layer 1 `paint?` (`world.cljc:1710-1721`): RGBA `[r g b a]`, `[:encoded space [r g b a]]`, or `{:kind :linear|:radial|:conic :space :linear-srgb :stops [[t color] ...] ...}`.
  - `:ui/group` `:transform` uses `[:affine m00 m01 m10 m11 m02 m12]` for row-major 2D affine 9-matrices `[m00 m01 m02 m10 m11 m12 0 0 1]` (and column-major `[:matrix16 ...]` for any projective 9-matrix), plus 3-element `[:translate x y z]`, `[:scale sx sy sz]`, and `[:compose [:rotate-z rz] [:rotate-y ry] [:rotate-x rx]]` for 3D transforms.
  - `:vector/shape` `:stroke` carries `:color`, `:width` (omitted when `:stroke-width` is `<= 0`), `:join`, `:cap`, `:miter-limit`, `:dash`, and `:phase` (`:stroke-dash-offset`); `:fill-rule` carries `:nonzero`/`:evenodd`.
  - `:vector/shape` `:shadow` carries `:kind` (`:drop` or `:inner`), `:offset`, `:blur`, `:color`, and optional `:spread` (validate `(or (not (contains? s :spread)) (num? (:spread s)))` in `world.cljc:1735`). Matching-rect shadow + backdrop without fill/stroke coalesce into one `:vector/shape` in `world-flush-pending`.
  - Common `:opacity` (`[0, 1]`) is preserved on `:ui/group`, `:vector/shape`, `:text/paragraph`, and `:ui/image` (including `:opacity` inside `:gui/style`).
- **Lowerer design (`dao.gui.compiler`):**
  - Add `world-paint` alongside `world-color`: translates `:paint/kind :linear-gradient` (`:start`->`:from`, `:end`->`:to`), `:radial-gradient` (`:center`, `:focus` defaulting to `:center`, `:radius`), `:conic-gradient` (`:center`, `:start-angle`/`:angle`/`:start`->`:start`), canonical `{:kind ...}` maps, and `[:encoded space rgba]` cleanly into `world.cljc` `paint?` forms.
  - Fix `world-transform-of` (`compiler.cljc:1788-1814`) for row-major 9-element `:matrix` -> `[:affine m00 m01 m10 m11 m02 m12]` and 3D `:translate`/`:scale`/`:rotate`.
- **What probes must assert:**
  - Two widgets with distinct `:linear-gradient` stops or endpoints produce distinct Worlds with map-valued `:fill {:kind :linear ...}` passing `world/admit` (activating `:vector/rich-styling` descriptor).
  - `[:transform {:matrix [1 0 36  0 1 24  0 0 1]} [:rect {:width 40 :height 20 :node-id :m :on-tap true}]]` projects `:m` via `geometry/project` to `{:x 36.0 :y 24.0 :width 40.0 :height 20.0}` (exact parity with `transform-bounds` and `math/op->mat4`).

#### Contract for GAP-6 (Typography & Paragraph Layout Attributes)
- **World representation (`:text/paragraph`):**
  - Populate already-admitted `:text/paragraph` keys (`world.cljc:1877`: `#{:align :runs :language :fill :outline :path :max-width :wrap?}`):
    - `:wrap?` (boolean, from `shaped-text` `wrap?`),
    - `:max-width` (positive number, when `wrap?` is true and effective horizontal limit `(- limit horizontal)` is finite and `> 0`),
    - `:align` (`#{:left :center :right :start :end}` when authored on `:text` or `shaped-text` / `:gui/style :typography`),
    - `:language` (string when authored),
    - `:outline` (`{:width w :color c}` from `:outline` or positive `:halo-width` + `:halo-color`),
    - `:path` (`{:segments [...] :offset (max 0 (or path-offset 0))}` converting 2D polyline points `[[x0 y0] [x1 y1] ...]` to `[[:move x0 y0] [:line x1 y1] ...]`, or canonical path segments),
    - `:transform` composing `[:translate px py]` and `[:rotate-z rotation]` when `:rotation` is non-zero.
- **What probes must assert:**
  - Inside a fixed `[:stack {:width 500 :height 500} ...]`, `[:gui/rich-text {:width 40 :wrap? true :spans [...]}]` vs `{:width 400 :wrap? true ...}` vs `{:width 40 :wrap? false ...}` produce three distinct Worlds carrying `:max-width` and `:wrap?`.
  - `:text` with `:align :center`, `:language "vi"`, `:halo-width 1.5 :halo-color [0 0 0 1]`, and `:rotation 0.25` preserves all four attributes on `:text/paragraph` with zero structural or semantic diagnostics.

#### Contract for GAP-7 (Inline `:gui/viewport-3d` Scene Hierarchy, Lights, Mesh Attributes, `:camera3d/set-v5` & `:cache-layer?`)
- **World representation (`dao.postgraphics.world`):**
  - Additive widening of `:scene/geometry` in `world.cljc:1882`:
    ```clojure
    :scene/geometry #{:topology :vertices :indices :color :normals :uvs :colors :texture :double-sided?}
    ```
    Value rules:
    - `:normals` — vector of finite `vec3`, `(= (count :normals) (count :vertices))`, reason `:normals-invalid`.
    - `:uvs` — vector of finite `vec2`, `(= (count :uvs) (count :vertices))`, reason `:uvs-invalid`.
    - `:colors` — vector of `color?`, `(= (count :colors) (count :vertices))`, reason `:colors-invalid`.
    - `:texture` — `qualified-keyword?` address (collected into `:definitions` by `node-references` alongside `:prototype`, `:root`, `:content`, `:probe`, `:stream`, `:pose`, `:grade`), reason `:address-required`.
    - `:double-sided?` — `boolean?`, reason `:boolean-required`.
  - Inline 3D `:transform/push` .. `:transform/pop` inside `:ops` lower to nested `:scene/group {:units :metres :transform <xf3d> :children [...]}` under the embedded scene root `S`.
  - Inline 3D lights inside `:ops`:
    - `:light/directional {:color [r g b] :direction [dx dy dz] :intensity i}` -> `:light/directional {:pose {:position [0 0 0] :orientation <quat-from-neg-z-to-dir>} :illuminance (pos-or-default i 1.0) :color (rgb3 color)}`.
    - `:light/point {:color [r g b] :position [x y z] :intensity i}` -> `:light/point {:pose {:position [x y z] :orientation [0 0 0 1]} :lumens (pos-or-default i 1.0) :color (rgb3 color)}`.
    - `:light/spot` -> `:light/spot` node; `:light/clear` clears accumulated prior light refs in the current scene scope before subsequent ops.
  - Camera: recognize both `:camera3d/set` and `:camera3d/set-v5` (extracting pose from `:camera3d/view-matrix` inverse and vertical FOV / ortho extent from `:camera3d/projection-matrix` when explicit `:camera3d/fov` is absent).
  - Portal node: preserve exact positive `[(double vw) (double vh)]` `:extent` (no `(max 1 ...)` clamp) and forward boolean `:gui/cache-layer?` / `:cache-layer?` to `:cache-layer?` on `:view/portal`.
- **What probes must assert:**
  - Varying `:transform/push {:translate [x 0 0]}` around `:draw3d/lines` inside `:gui/viewport-3d` yields distinct Worlds with `:transform [:translate x 0 0]` on a nested `:scene/group`.
  - Varying `:normals`, `:uvs`, `:colors`, `:texture/source`, or `:light/directional` direction in `:gui/viewport-3d` `:ops` yields distinct Worlds with zero `structural-diagnostics` and `:texture` collected into `:definitions`.

#### Contract for GAP-8 (Raw 2D Draw/Clip Ops, Fail-Closed Unknown Ops & `:gui/cursor`)
- **World representation & Lowerer design (`dao.gui.compiler`):**
  - Add `:gui/cursor` to `semantic-attrs` (`compiler.cljc:512`), validating `(keyword? (:gui/cursor attrs))` (reason `:invalid-cursor` via `interaction-error!`) so `:gui/cursor` lowers cleanly into `:meta/region` `:op/meta` and is stripped from draw ops.
  - Sanitize both map keys and map values in `world-sanitize-value` (`compiler.cljc:1710`).
  - Extend `world-lower-ops` (`compiler.cljc:2151`) to lower the remaining 2D ops:
    - `:draw/stroke-rect` -> `:vector/shape {:shape [:rect rect] :stroke ...}`
    - `:draw/fill-circle` / `:draw/stroke-circle` -> `:vector/shape {:shape [:circle center radius] :fill ... :stroke ...}`
    - `:draw/path` -> `:vector/shape {:shape [:path (world-path-segments (:segments op))] :fill ... :stroke ... :fill-rule ...}` (`:move-to`->`:move`, `:line-to`->`:line`, `:quad-to`->`:quad`, `:cubic-to`->`:cubic`, `:close`->`:close`)
    - `:clip/push-oriented-rect` -> `:ui/group {:clip [:rect rect] :children ...}` (matching `:clip/pop`)
    - `:clip/push-path` -> `:ui/group {:clip [:path (world-path-segments (:segments op))] :children ...}` (matching `:clip/pop`)
  - Replace the silent `:else` skip (`compiler.cljc:2369`) with: skip balanced closing brackets (`:transform/pop`, `:clip/pop`, `:viewport/pop`) only when reached as trailing pops; for any other unhandled `:op/kind`, **throw `(ex-info "Unsupported op kind for Layer 1 World emission" {:diagnostic/kind :dao.gui/unsupported-world-op :op/kind kind :path *evaluation-path*})`**.
- **What probes must assert:**
  - Raw op contributions for `:draw/stroke-rect`, `:draw/fill-circle`, `:draw/stroke-circle`, `:draw/path`, `:clip/push-oriented-rect`, and `:clip/push-path` lower into valid `:vector/shape` and `:ui/group {:clip ...}` World nodes; `:clip/push-path` narrows descendant `:meta/region` bounds in `geometry/project`.
  - Injecting a raw excluded GPU op (e.g. `[{:op/kind :draw/post ...}]`) into a component fails closed with `:dao.gui/unsupported-world-op` instead of silently vanishing.
  - Authored `:gui/cursor :pointer` appears in `:meta/region` `:op/meta` and emits `{:effect/kind :dao.gui.event/cursor-request :cursor/kind :pointer}` on hover replay.

#### Contract for GAP-9 (Total `compile` / Memoization Envelope, `:space :extent`, Runtime Cutover & Sibling `a11y`)
- **Public `dao.gui.compiler` contract at U7 cutover (4 public entry points — `malleability.md` bounded surface):**
  1. `(read-atom a)` — unchanged snapshot reader.
  2. `(overlay child)` — unchanged overlay layer Hiccup combinator.
  3. `(compile-world form props snapshot capabilities)` / `(compile-world form props snapshot capabilities opts)` — pure throwing World producer. Uses `(:viewport-size capabilities)` (when a 2-vector of positive numbers and not overridden by `(:extent (:space opts))`) for `:space :extent`, otherwise `[(max 1 (:width result 0)) (max 1 (:height result 0))]`.
  4. `(compile form props db capabilities)` / `(compile form props db capabilities cache-in)` / `(compile form props db capabilities cache-in opts)` — total diagnostic + pure subtree-memoizing World compiler:
     ```clojure
     {:world       scoped-layer-1-world       ; empty valid World {:roots [:root] :nodes {:root {:id :root :op/kind :ui/group}} ...} on fatal error
      :cache-out   immutable-subtree-cache    ; present when cache-in supplied
      :diagnostics [diagnostic-map ...]}
     ```
- **Memoization & Dependency Hygiene:**
  - `compile-world` participates in `*memo-cache*` when bound by `compile`; `relative-regions` and `replay-memo` recurse into `{::panel {:ops ...}}` so memoized diegetic subtrees update `:interaction/path` identically on cache hits and misses.
  - Remove `[dao.postgraphics.validation :as pgv]` from `dao.gui.compiler` (use `pg/EPSILON` from `dao.postgraphics.math`).
  - Update `dao.gui.runtime/create-runtime` (`runtime.cljc:52`) to call `compiler/compile-world`.
  - Update `yang.postgraphics.a11y/project` (`yang/postgraphics/a11y.cljc:16-17`) to include `:a11y/value` in `select-keys` and admit any node carrying at least one of `[:a11y/role :a11y/label :a11y/value :a11y/states :a11y/actions]`.
- **What probes must assert:**
  - `(compiler/compile form props db caps cache-in)` hits cache (`@calls` unchanged), preserves `:interaction/path` under a new scroll parent (including inside `:gui/diegetic-3d`), emits `:dao.gui/memo-ineligible` warnings for all 7 ineligibility reasons in `interaction_test.cljc:393`, and catches component exceptions into `:diagnostics` while returning a structurally valid empty World.
  - `:space :extent` honors `:viewport-size [400 400]` so `(geometry/to-event-space (geometry/project w) (second (get-in w [:space :extent])))` reflects `y` against `400`.

---

## 3. Implementation Plan & Malleability Assessment

### 3.1 Execution Topology: One Consolidated Pre-Deletion Closure Round

**Ruling: Execute in ONE consolidated GUI semantic-closure round prior to the U7 31-file deletion sweep** (rather than further piecemeal per-gap rounds).

Why one consolidated round:
- Gaps 1–9 share two tight local loci (`dao.gui.compiler` and `dao.postgraphics.geometry`) and test against one unified suite (`test/dao/gui/interaction_test.cljc` + `compiler_world_test.cljc` + `compiler_test.clj`). Staging them across multiple rounds forces repeated transient coexistence with `compile-ui` and `lowering/lower-frame`.
- Within the single round, the engineer executes in **four deterministic internal steps** before retiring `compile-ui`:
  1. **Step A — Layer 1 Schema & Geometry/Query Projection (`world.cljc`, `geometry.cljc`, `query.cljc`, `yang/postgraphics/a11y.cljc`):**
     Add optional `:normals`, `:uvs`, `:colors`, `:texture`, `:double-sided?` to `:scene/geometry` and `:spread` check to `shadow?` in `world.cljc` (plus `:texture` in `node-references`); add `:scene/panel` isolated 3D spatial projection, `:interaction/path` preservation, pure `:touch-action` intersection, and `:world-3d`-safe `to-event-space` in `geometry.cljc`; fix `:quad3d` in `query/panel-target`; fix `:a11y/value` and label-only admission in `yang.postgraphics.a11y`.
  2. **Step B — Complete World Lowerer & Foreign-Surface World Reducer (`compiler.cljc`, `foreign_surface.cljc`, `dao/gui/a11y.cljc`):**
     Implement `GAP-1` (`::panel` unstripped lowering), `GAP-3` (`:mode :host-view` + `:scale` + World-walking `foreign-surface/step`), `GAP-4` (unconditional local/affine World coordinates), `GAP-5` (`world-paint` gradients/encoded colors, row-major 9-matrix -> `:affine`, 3D transforms, stroke/shadow/opacity), `GAP-6` (`:text/paragraph` `:wrap?`, `:max-width`, `:align`, `:language`, `:outline`, `:path`, `:rotation`), `GAP-7` (inline 3D transform groups, lights, mesh attrs, `:camera3d/set-v5`, `:cache-layer?`), `GAP-8` (raw 2D draw/clip ops, fail-closed `:dao.gui/unsupported-world-op`, `:gui/cursor`), `GAP-9` (`:viewport-size` space extent, recursive panel `replay-memo`, `pg/EPSILON`), and presentation-order sorting in `dao.gui.a11y`.
  3. **Step C — Differential Parity Proof (Before Deleting `compile-ui`):**
     Run all three historical hold probes (`1798080584000-u7-gui-parity.clj`, `1798081067000-u7-viewport.clj`, Hold #3 `u7-complete-panel.clj` + `u7-panel-routing.clj`) plus new injectivity/observer assertions for `GAP-1`..`GAP-9` in `test/dao/gui/compiler_world_test.cljc` while `compile-ui` is still present as a differential oracle.
  4. **Step D — Flat-Producer Cutover (Inside U7 Retirement):**
     Cut `compile`, `dao.gui.runtime`, `datomworld.demo.dao-gui`, `test/dao/gui/compiler_test.clj`, `test/dao/gui/interaction_test.cljc`, `test/dao/gui/compiler_cljs_test.cljs`, and `test/dao/gui/compiler_cljd_test.cljc` over to `compile-world` / `compile` + `dao.postgraphics.geometry` (removing `compile-ui`, `emit-offscreen-passes`, `isolate-world-ops`, `texture-regions`, `shift-absolute-coords`, and the `dao.postgraphics.lowering` / `dao.postgraphics.validation` requires), update `docs/design/dao.gui.v2.md` & `docs/design/dao.postgraphics.v11.md` §3.1–3.2, and execute the U7 31-path retirement.

### 3.2 File Scope, Malleability Metrics & Risk Guards

| File | Scope of Change | Est. Delta | Risk & Guard |
|---|---|---|---|
| `src/cljc/dao/postgraphics/world.cljc` | Optional `:normals :uvs :colors :texture :double-sided?` on `:scene/geometry`; `:texture` in `node-references`; optional `:spread` in `shadow?` | `+25 / -3` | **Low:** purely additive; zero change to Merkle, `occurrences`, or existing fixtures (`hangar.edn`, `menu.edn`) |
| `src/cljc/dao/postgraphics/geometry.cljc` | `:scene/panel` 3D `:quad3d` projection; preserve `[:op/meta :interaction/path]`; pure `:touch-action` intersection; `:world-3d` passthrough in `to-event-space` | `+85 / -10` | **Low–Med:** zero `dao.gui.event` require (preserves Layer 1 leaf boundary); keep `geometry_test.cljc` 100% green |
| `src/cljc/dao/postgraphics/query.cljc` | Prefer `(:quad3d panel-node)` and `(:local-size panel-node)` in `panel-target` | `+8 / -3` | **Low:** backward-compatible with `:corners`/`:extent` in `query_test.cljc` |
| `src/cljc/dao/gui/compiler.cljc` | Close `GAP-1`..`GAP-9`; at Step D delete `compile-ui` & flat-op scaffolding, drop `dao.postgraphics.validation` require | `+210 / -340` (net `~ -130 LOC`) | **Med:** public API shrinks from 5 to **4** functions (`read-atom`, `overlay`, `compile-world`, `compile`); outgoing deps drop by 1 |
| `src/cljc/dao/gui/foreign_surface.cljc` | Walk Layer 1 `World` DAG (`:view/surface` + `:meta/region` + `:scene/panel` scope); map `:mode :host-view` <-> `:platform-view` | `+65 / -25` | **Low–Med:** preserves exact `:effects` and `:runtime-input` shapes for `dao.gui.event` |
| `src/cljc/dao/gui/a11y.cljc` & `src/cljc/yang/postgraphics/a11y.cljc` | Sort siblings by presentation `:paint-order`/`:op/precedence` in `dao.gui.a11y`; preserve `:a11y/value` & label-only nodes in `yang.postgraphics.a11y` | `+18 / -4` | **Low:** keeps `catalog_test.cljc` and `interaction_test.cljc` green |
| `src/cljc/dao/gui/runtime.cljc` & `src/cljd/datomworld/demo/dao_gui.cljd` | Switch `compile-ui` calls to `compile-world` (and wire `dao_gui.cljd` with Flutter Canvas World/software path during U7 peer rewrite) | `+15 / -15` | **Low:** `runtime_test.clj` verifies re-entrancy & `:on-error` |
| `test/dao/gui/{compiler_world_test.cljc,interaction_test.cljc,compiler_test.clj,compiler_cljs_test.cljs,compiler_cljd_test.cljc}` | Add `GAP-1`..`GAP-9` parity/injectivity cases; migrate `interaction_test` & `compiler_test` off `compile-ui` and `dao.postgraphics.lowering` | `+180 / -140` | **Med:** removes last `dao.gui` test dependency on `dao.postgraphics.lowering` |

**Malleability Governance Check (`docs/agents/malleability.md`):**
- **Cohesion & Decoupling:** Eliminates `[dao.postgraphics.validation]` from `dao.gui.compiler` and `[dao.postgraphics.lowering]` from `test/dao/gui/interaction_test.cljc`. Neither `dao.postgraphics.world` nor `dao.postgraphics.geometry` acquires any upward dependency on `dao.gui.*`.
- **Bounded Complexity:** `dao.gui.compiler` exposes exactly **4** public `defn`s (`read-atom`, `overlay`, `compile-world`, `compile`), within the 2–5 entry-point bound; all World lowerer helpers remain strictly `defn-`.

---

## 4. U7 Interaction Verdict

### 4.1 Replacement-Coverage Satisfiability Verdict

**VERDICT: SATISFIABLE IN ONE CONSOLIDATED ROUND.**

The three prior U7 GUI holds were not symptoms of an open-ended impedance mismatch between `dao.gui` and `dao.postgraphics` v11; they were finite omissions in `compile-world`'s lowerer and `geometry/project`'s `:scene/panel` / `:interaction/path` traversal. With `H1` and `H2` already merged on `master` (`caf383dff`), closing **`GAP-1` through `GAP-9`** exhausts the entire `2,454`-line semantic surface of `dao.gui.compiler` and its sibling GUI/Layer-1 interpreters. Once Step A–C pass, `compile-ui` and `dao.postgraphics.lowering` carry zero unreplaced GUI semantics and can be deleted atomically in Step D alongside the remaining U7 retirement manifest paths.

### 4.2 Mandatory Verification Gates for the Final U7 Run

Before sign-off on the final U7 retirement commit, the execution round MUST verify and record all of the following:

1. **Historical + Complete GUI Semantic-Coverage Probes (Zero Regression / Full Injectivity):**
   - `1798080584000-u7-gui-parity.clj` (geometry-only shaped rich text & editor text preservation),
   - `1798081067000-u7-viewport.clj` (inline viewport geometry sensitivity & local `[W S]` portal resolution),
   - Hold #3 diegetic probes (`u7-complete-panel.clj` panel extent preservation + `u7-panel-routing.clj` child button move hit-geometry sensitivity + inner panel clip narrowing/omission),
   - New `compiler_world_test.cljc` sensitivity & admission cases covering **every** item in `GAP-1`..`GAP-9` (gradients, row-major 3×3 `:matrix`, `:interaction/path` + `:touch-action` intersection, `:gui/foreign-surface` `:host-view`/`:external-texture` + World `foreign/step`, omitted-`:postgraphics/version` local clips & styles, `:text/paragraph` `:wrap?`/`:max-width`/`:align`/`:outline`/`:path`, inline 3D transforms/lights/mesh attrs/`:cache-layer?`, raw 2D draw/clip ops + fail-closed `:dao.gui/unsupported-world-op` + `:gui/cursor`, and total `compile` memoization/diagnostics).
2. **Full `dao.gui` & Layer 1 / Layer 2 Portable Suites (Zero `compile-ui` or `lowering.cljc` Reachability):**
   - `dao.gui.compiler-world-test`, migrated `dao.gui.compiler-test`, migrated `dao.gui.interaction-test` (replaying `dao.gui.event`, `dao.gui.a11y`, `dao.gui.text`, and `dao.gui.foreign-surface` end-to-end from `compile-world` + `dao.postgraphics.geometry`), `dao.gui.runtime-test`, and `dao.gui.event.*` suites green on JVM, CLJS (`bb test:cljs`), and CLJD (`compiler_cljd_test` + migrated Flutter Canvas suites).
   - `dao.postgraphics.{world,profile,derive,geometry,query,view,uast}-test` and `yang.postgraphics.{catalog,stage,wgpu,dependency}-test` green.
   - `rg "compile-ui|dao\.postgraphics\.lowering|dao\.postgraphics\.validation" src/ test/` returns **0** production or migrated-test references.
3. **Malleability & Dependency Graph Gate:**
   - `clj ./bin/analyze-deps.clj` introduces **zero new circular dependencies** (only the pre-existing `dao.stream.flow` CLJS `require-macros` self-edge) and confirms zero Layer 3 -> Layer 1/2 or Layer 1 -> `dao.gui.event` upward edges.
4. **Native Metal Pixel Guard, Peer Builds & Retirement Audit:**
   - Post-retirement `bb demo:earth-moon-mac --frames 3 --auto-close` on Darwin arm64 with pinned Chez Jolt presents 3 frames (`skipped=0`) matching frozen GPU readback SHA-256 `f761703cde01b2db31555572cac5e7125cb6c7683189cdf458954377aaa46b41`.
   - Rust release library tests + batch capability matrix + standalone CLJS and Flutter Canvas peer builds pass.
   - `python3 tools/u7-retirement-audit.py --audit <baseline> <HEAD>` exits `0` with **0** of 31 deletion paths remaining, empty `native/jolt-wgpu` `.wgsl` inventory, pow ledger deletion paths absent, and actual net LOC reduction reported.
