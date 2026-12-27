# Design: `dao.gui` v2 — Unified App, Web & Game UI Compiler

Status: **design/plan** (2026-12-02; peer-view alignment note added 2026-12-21). Evolves [dao.gui.md](./dao.gui.md) from a v1 Flutter/tap-only immediate-mode core into a Flutter-, GTK+-, Qt-, and Game-UI-class semantic UI layer consumed by peer views ([`dao.postgraphics.v11.md`](./dao.postgraphics.v11.md) for GPU/spatial/software rendering and [`dao.html.md`](./dao.html.md) for browser DOM/SSE rendering) alongside `dao.gui.event` v1/v2.

Authorities, in precedence order:
- [datom.world.md](./datom.world.md) & [datom.world.abi.md](./datom.world.abi.md): one stream, many interpretations (Axiom 2); derive, don't persist; no hidden mutable state; custody at stream boundaries.
- [dao.gui.md](./dao.gui.md): pure immediate-mode compile function, `dao.db` canonical state, separated `:gui/id` vs `:node-id`, layered `{:flow :overlay}` contributions, total diagnostics.
- [dao.gui.event.md](./dao.gui.event.md) & [dao.gui.event.v2.md](./dao.gui.event.v2.md): gesture arenas, keyboard focus, wheel/IME/gamepad/spatial-focus, and foreign-surface input forwarding.
- [dao.postgraphics.v11.md](./dao.postgraphics.v11.md) (superseding v4/v6/v7): Layer 1 universal semantic visual IR (`dao.postgraphics`) lowered via `yang.postgraphics.*` onto `dao.nao.wgpu` (and software/a11y peers).
- [dao.html.md](./dao.html.md): Peer View B lowering semantic `dao.gui` datoms directly into HTML5/ARIA + Datastar SSE over `dao.stream.http.server`.

---

## 1. Summary & Reconciling V1 Drift

`dao.gui.md` v1 established the right pure core (`(form, props, db, capabilities) → {:frame ... :diagnostics ...}`), but drifted behind its sibling specs and omitted key toolkit requirements:
- **Spec sync:** V1 still names `dao.postgraphics.flutter` as its sole terminal, lowers only `:on-tap`, drops native scroll gestures, and enforces a strict translate-only invariant (`:dao.gui/translate-only-violation`) that breaks rotated/scaled game HUDs and diegetic UI.
- **Toolkit parity:** V1 defers min-size constraints, flex/grid layout, list/table virtualization, subtree memoization, widget styling/theming, text editing/IME, and accessibility.

V2 preserves 100% of v1's purity, determinism, and `dao.db` state model. Accessibility and focus metadata travel inside `:op/meta` on `:meta/region` (so independent observers derive them from one authoritative presented-geometry stream, per `datom.world.md` Axiom 2), and optional subtree memoization is an explicit immutable value-in / value-out parameter (zero hidden mutation):

```clojure
(compile form props db capabilities)               ; cache-free 4-arity (v1-compatible)
(compile form props db capabilities cache-in)      ; optional immutable cache value-in
;; =>
{:world       measured-layer-1-world               ; dao.postgraphics World (semantic visual IR)
 :cache-out   immutable-subtree-cache              ; present when cache-in supplied
 :diagnostics [diagnostic-map …]}
```

**Output-contract alignment (Phase A reconciliation):** `compile` returns the measured Layer 1 `dao.postgraphics` **World** under `:world` (with `:cache-out` when `cache-in` is supplied, and total `:diagnostics`), per `dao.postgraphics.v11.md` and `dao.star.v3.md`. The flat `:frame` op vector and the `:target/push` / persistent-target GPU metadata in the sections below are the **historical v6/v7 implementation profile**, retained as migration provenance; under v11 §2.2 they are owned strictly below Layer 1 by `yang.postgraphics.*` and `dao.nao.wgpu`. Consumers project the World through a supported peer before painting.

---

## 2. Syncing with `dao.gui.event`, `dao.postgraphics` (v11), and `dao.html` Peer Views

- **Peer-view architecture (2026-12-21 alignment):** Under the unified `dao.star` architecture, `dao.gui` datoms on `dao.stream` are observed by two peer views: (a) **`dao.postgraphics`** (`dao.postgraphics.v11.md`, Peer View A, where `dao.gui.compiler` performs measured layout and emits semantic Layer 1 `dao.postgraphics` World lowered through `yang.postgraphics.*` onto thin `dao.nao.wgpu` / software terminals), and (b) **`dao.html`** (`dao.html.md`, Peer View B, lowering the same semantic `dao.gui` datoms directly into HTML5/ARIA + Datastar SSE over `dao.stream.http.server`). The flat-op GPU lowering rules in the sections below (including `:target/push`, `:target/load`, and persistent-target revisions in §3.3 and §6) describe the **historical v6/v7 implementation profile**; under `dao.postgraphics.v11.md` §2.2, physical render targets and persistent-target revisions are owned strictly below Layer 1 by `yang.postgraphics.*` and `dao.nao.wgpu`. `compile-ui` and `compile-world` return scoped Worlds. Measured flow and overlay contributions are internal layout data. Consumers must project the World through a supported peer before painting.
- **Full gesture & policy lowering:** Lowers `:gui/gestures`, `:gui/touch-action`, `:on-tap` (as shorthand), `:on-wheel`, `:on-hover`, `:on-key`, `:on-text`, and `:gui/focusable` directly into canonical `:meta/region` metadata per `dao.gui.event.md` and `dao.gui.event.v2.md`.
- **User-driven `:gui/scroll`:** `:gui/scroll` lowers pan/fling recognizers (`:dao.gui.event/pan` + cooperative `:dao.gui.event/fling`) and wheel subscriptions alongside its clip/translate bracket, updating scroll offsets in `dao.db` / ephemeral widget state keyed by `:gui/id`.
- **Relaxing translate-only ancestry:** Riding on `dao.postgraphics.v6.md` (G3/G4), clips, overlays, and interactive `:meta/region`s are valid under **any valid 2D affine transform** (scale, rotation, shear) and under `:gui/world-3d` diegetic mounts. `:dao.gui/translate-only-violation` is retired for v6-capable targets (retained only when compiling in v1–v4 compatibility profile).

---

## 3. Layout Engine, Virtualization & Subtree Memoization

### 3.1 BoxConstraints & Layout Primitives
Upgrade v1's `{:max-width :max-height}` to full **min/max box constraints** (Flutter's `BoxConstraints` model):

```clojure
{:min-width 0.0 :max-width 800.0
 :min-height 0.0 :max-height :unbounded}
```

Normative layout primitives added in v2:
- **Flex (`:gui/row`, `:gui/column`):** `:gap`, `:main-align` (`:start`, `:center`, `:end`, `:space-between`, `:space-around`, `:space-evenly`), `:cross-align` (`:start`, `:center`, `:end`, `:stretch`, `:baseline`), and child `:flex` (`:grow`, `:shrink`, `:basis`).
- **Wrap & Grid (`:gui/wrap`, `:gui/grid`):** Multi-line flow wrapping and 2D CSS-Grid-class track sizing (`:px`, `:fr`, `:auto`, `[:minmax a b]`).
- **Stack & Anchors (`:gui/stack`):** Fractional/edge alignment (`:top-left`, `:center`, etc.) and explicit `:z-index` materialized into `:op/precedence`.
- **Padding, Aspect Ratio & Intrinsic Sizing:** `:padding [t r b l]`, `:aspect-ratio`, and explicit intrinsic min/max width/height queries for shrink-wrapped modals and table columns.

### 3.2 Virtualized `:gui/list` and `:gui/table`
To handle 100,000-row datasets at 60–120Hz without compiling offscreen rows:
- `:gui/list` and `:gui/table` accept `:item-count`, `:item-extent` (fixed height or pure `(estimate-extent i)` function), `:viewport-offset` (from `:gui/id` scroll state), `:overscan` (default `2`), and `:render-item (fn [index] hiccup)`.
- The compiler evaluates `:render-item` **only for `[first-visible - overscan .. last-visible + overscan]`**, maintaining exact scroll-content height and anchor stability when variable-height items measure differently from estimates.
- *Custody note (`abi.md` §3):* `:render-item` and `:estimate-extent` closures are strictly local to the compiler invocation and never cross `dao.stream` boundaries; portable/migratable lists use data-driven component identifiers or `yin.vm` continuations.

### 3.3 Content-Addressed Subtree Memoization (Bridging 120Hz Games & Idle Desktop Apps)
To eliminate full-tree CPU recompilation on scroll ticks or high-frequency HUD animations (and address iOS Chez interpreter overhead) without introducing mutable state inside `capabilities`:
- `compile` accepts an optional immutable `cache-in` map and returns an immutable `:cache-out` map alongside the measured World (`:world`) (the application decides retention/eviction between compiles; `dao.gui` remains strictly pure and referentially transparent). The flat-frame / persistent-target cache-layer mechanics described in this section are the historical v6/v7 profile (§2); under v11 the memoized contribution is World content and physical target lifecycle lives below Layer 1.
- Subtrees tagged with `:gui/memo-key` declare an explicit dependency vector `[component-id props constraints db-slice capabilities]` (equality/identity-keyed; time reaches an animated subtree only as data in `props` or the declared `db-slice`, e.g. `:frame/time-us`). Any fn-valued or undeclared entry in `props`/`db-slice`—or any subtree handed the whole `db` without a declared `db-slice` reader surface—takes the uncached path and emits a `:dao.gui/memo-ineligible` warning via the v1 diagnostic boundary (`dao.gui.md`). Overlay-bearing subtrees are cache-ineligible (overlay anchors resolve at compile time). The cache stores the visual `:flow` contribution separately from `:meta/region` operations, replays `:meta/region` with the current transform, clip, and interaction path, and re-derives `:op/precedence` at assembly so hit-testing, focus, and accessibility remain identical on cache hits and misses (including after scrolling). Optionally, `:gui/cache-layer? true` annotates the lowered `:flow` under translate-only ancestry with revision-guarded `v7` persistent-target metadata (`:target/id` including writer/surface identity, `:target/next-revision <content-hash>`), while one named persistent-target lifecycle interpreter over the frame stream owns `:wgpu/create-persistent-target` / `:wgpu/destroy-persistent-target` effects—keeping `compile`'s output strictly `{:world :cache-out :diagnostics}`. The lifecycle interpreter sequences target creation for the current `:device-epoch` before forwarding the first dependent frame; if creation fails or `:device-epoch` changes, it drops that frame with a diagnostic (it cannot substitute uncached ops, because a cache-hit frame carries only the `:draw/image`). **Eviction feedback:** any `:dao.terminal/rejection` naming a cache-layer `:target/id` (revision mismatch) or lifecycle-interpreter creation-failure diagnostic obliges the application to evict that `:target/id`'s memo key from its next `cache-in`, while a terminal-wide `:dao.terminal/reset` (device loss, carrying only `:generation-id`) obliges the application to evict **all** cache-layer memo keys for that terminal/epoch; the following compile is then a miss that rebuilds the target(s) with `:target/load :clear`. Under non-translate ancestry, `:gui/cache-layer?` degrades to plain memoization and emits `:dao.gui/memo-ineligible`.

---

## 4. Text Editing, Rich Text & Typography

- **Rich text (`:gui/rich-text`):** Accepts inline styled spans (`{:text "..." :font-family :font-size :weight :italic? :color :underline?}`), shaped via an upgraded pure `shape-text` capability (returning wrapped line metrics, glyph runs for `v6` `:draw/glyph-run`, and `offset <-> [x y]` hit-test/caret geometry).
- **`:gui/text-input` & `:gui/text-area`:** Complete pure-data editing state keyed by `:gui/id` (`:value`, `:selection [anchor focus]`, `:preedit {:text :range}`, `:scroll-offset`, `:undo-stack`), wired to `dao.gui.event.v2.md`'s `:text-input` / `:ime-composition` / `:keyboard` streams and host clipboard/IME-rect effects.

---

## 5. Styling, Theming & Time-Driven Animations

- **Theme context via `db` / props (shared resolution, separate lowering):** Built-in widgets read visual tokens (`:palette`, `:typography`, `:radii`, `:elevation`, `:spacing`) as pure data. Under `dao.star.v3.md` §2.4, theme definitions and semantic state resolve through a **shared pure-data cascade and pseudo-class precedence** (`:hover`, `:focused`, `:pressed`, `:disabled`, `:invalid`) into *resolved style intent*. That intent is lowered separately by each peer: to concrete visual tokens for `dao.postgraphics` (historically `v6` `:draw/rrect`, `:draw/box-shadow`, `:paint/*` gradients, `:backdrop/blur`, and `:state/blend-2d`), and to validated CSS **exclusively by `dao.html`** (`dao.html.md` §3.1). `dao.gui` does not construct CSS; the resolved cascade is an evictable derivation, not a second authoritative style store.
- **Pure animations & springs:** Because the application owns the clock/tick stream, animations are pure functions of `(db, :frame/time-us)`—e.g. analytic spring/tween state stored in `dao.db` or ephemeral `:gui/id` state. When an animation is active, the app requests frame-driven ticks; when all springs settle, the app drops back to zero-CPU transaction-driven recompiles.

---

## 6. 2D/3D Unification & Foreign-App Interposition

V2 adds three first-class composition nodes so desktop apps, web apps, and games share one component tree:

1. **`:gui/viewport-3d`:** Reserves a layout box `[x y w h]`, lowers `v6` `:viewport/push` + user-provided 3D `dao.postgraphics` ops (v2–v5) + `:viewport/pop`, and optionally attaches `:meta/region` for 3D camera orbit/picking. Under the v11 World emission tap (`compile-world`), an **inline** viewport (no explicit `:scene`/`:portal/root`) **produces** a local embedded scene rather than dropping its geometry; the ratified contract is §9 (RULING).
2. **`:gui/diegetic-3d` & `:gui/world-anchor`:**
   - `:gui/diegetic-3d` compiles a `dao.gui` subtree into an offscreen `:target/push` texture and exposes its `:target/id` for mapping onto a 3D mesh, alongside a `v6` `:region/space :world-3d` `:meta/region` so taps on the 3D surface route straight into the embedded UI's `dao.gui.event` nodes.
   - `:gui/world-anchor` projects a 3D world point `[x y z]` through the active camera into the `:overlay` layer for floating health bars, nameplates, and CAD callouts.
3. **`:gui/foreign-surface`:** Declares an embedded foreign app (Chromium/CEF OSR, Linux Wayland client, native SDK view, or remote app over `dao.stream`) inside normal layout, emitting `:meta/region` routing metadata and `:draw/image {:image/source [:external id]}` (or `:platform-view` bounds) alongside `dao.gui` overlays. One named interpreter over the frame stream owns lifecycle (`:foreign-surface/attach` / `resize` / `detach`) with explicit `{:foreign/id {:attachment/gen …}}` state, minting a new gen on each attach and appending `:foreign-surface/attached` / `:foreign-surface/detached` values to runtime-input so `dao.gui.event` learns the current gen (`compile` never sees or emits gens); input, focus, and IME dispatch are owned exclusively by `dao.gui.event` (`dao.gui.event.v2.md` §7).

---

## 7. Derived Accessibility & Unified Focus (`:op/meta` on `:meta/region`)

Following `datom.world.md` Axiom 2 (*"one stream, many interpretations"*) and *"Derive, don't persist"*, `dao.gui` v2 does **not** emit a duplicate `:semantics` tree with pre-baked bounds. Instead, semantic and focus attributes are attached as inert `:op/meta` fields on `:meta/region`:

```clojure
{:op/kind :meta/region
 :rect [0 0 96 32]
 :op/meta {:node-id ::save-btn
           :interactive-events #{:tap}
           :a11y/role :button          ; :button | :text-field | :checkbox | :slider | :list | :region | :heading | ...
           :a11y/label "Save project"
           :a11y/value nil
           :a11y/states #{:enabled :focusable}
           :a11y/actions #{:activate :focus}
           :focus/order 3
           :focus/scope ::toolbar}}
```

- **Single authoritative geometry:** The terminal resolves transforms and clips once and publishes presented geometry onto `dao.stream` with `:op/meta` intact.
- **Independent peer observers:**
  - An **accessibility observer** reads the presented-geometry stream and projects `:a11y/*` + resolved screen bounds onto platform accessibility APIs (ARIA on Web, `NSAccessibility` on macOS, UIA on Windows, AT-SPI on Linux, TalkBack/VoiceOver on mobile) without coupling `dao.gui` or `dao.postgraphics` to accessibility.
  - **`dao.gui.event`** reads the exact same presented-geometry stream (`:focus/scope`, `:focus/order`, resolved bounds) to drive **Tab / Shift-Tab keyboard navigation**, **shortcut accelerators**, and **D-pad / analog-stick spatial directional focus** (`dao.gui.event.v2.md`) across desktop, TV, and game UIs.

---

## 8. Slice Plan & Falsifiable Acceptance Gates

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **gui2-1** | Sync with `dao.gui.event` + `wgpu`; lower `:gui/gestures`, `:gui/touch-action`, `:gui/scroll` | Authored Hiccup button/scroll/pinch tree compiles to canonical `:meta/region` and replays identically through `dao.gui.event` on CLJ, CLJS, and Jolt. |
| **gui2-2** | `BoxConstraints` + flex/grid/wrap + virtualized `:gui/list`/`:gui/table` + pure `cache-in`/`cache-out` memoization | 100,000-row virtualized table compiles in `< 1 ms` per scroll tick; content-hashed `cache-in` → `:cache-out` emits `0` re-expanded nodes on unrelated state changes with zero mutation. |
| **gui2-3** | Rich text + `:gui/text-input` (IME, selection, caret, clipboard) + `v6` styled widgets | Multi-line text input with CJK IME preedit, drag-selection, copy/paste, and undo/redo passes deterministic trace replay. |
| **gui2-4** | `:gui/viewport-3d`, `:gui/diegetic-3d`, `:gui/world-anchor`, `:gui/foreign-surface` | Editor demo with live 3D PBR viewport, diegetic 3D panel receiving taps, and embedded Chromium OSR view with `dao.gui` dropdown overlapping it passes end-to-end. |
| **gui2-5** | `:a11y/*` & `:focus/*` `:meta/region` lowering + independent accessibility observer + Tab/spatial focus | Peer accessibility observer derives screen-reader tree from presented geometry matching authored roles/labels/bounds; Tab and D-pad directional navigation traverse focus scopes deterministically. |

---

## 9. RULING — Inline Viewport Scene Contract (GUI compiler World emission)

Ratified by: Lead System Architect · 2026-12-24 (GMT 04:04 / local 11:04 +07).
Status: **ratified contract** — implementation follows on `feat/u7-retirement`.
Trigger: the engineer round stopped for an architect decision per its
stop-and-report clause (`collab/dao-postgraphics/1798097000000-engineer-viewport-contract.codex.stdout.log`,
final report). Defect of record:
`collab/dao-postgraphics/1798081067000-engineer-u7-viewport.findings.md`
(reproduced by `collab/dao-postgraphics/1798081067000-u7-viewport.clj`).

### 9.1 Verdict

**REFINEMENT of APPROACH-1 (embedded scene roots).** APPROACH-2 (separate
addressed scene Worlds published through the resolution closure) is
**rejected**. The refinement is specified in §9.3–§9.6; it is *not* the naive
"local portal reference + geometry node" sketch the round tabled — the
embedding is realized through the portal's structural `:children`, which is
what makes the generated geometry real, identity-bearing World content
without touching the bedrock graph/Merkle machinery.

### 9.2 Corrections to the round's framing (load-bearing)

- **Contract path.** The World contract is `src/cljc/dao/postgraphics/world.cljc`,
  not `src/cljc/dao/gui/world.cljc` (no such file). The cited lines are correct
  against that file: `node-id?` :626, `:root` value-rule :1809, `node-keys` :1868.
- **The composer has no draw-op-to-World lowerers.** `yang.postgraphics.wgpu.composer`
  is a surface-local cadence reducer and symbolic linker (`link`/`deadline`/`open`/
  `transition`/`turn`, `composer.cljc:45-303`); it seals pass fragments, it does not
  lower draw ops into World nodes. The instruction "reuse the composer's lowerers
  per `:op/kind`" cannot be followed as written. The existing World lowerers live in
  `dao.gui.compiler` (`world-lower-ops`, `compiler.cljc:2079`); the inline scene
  lowerer is **new code in `dao.gui.compiler`** (§9.5), not a composer reuse.
- **No portal consumer exists yet.** No `yang.postgraphics.*` namespace lowers
  `:view/portal` today (grep across `src/cljc/yang/` is empty); the WGPU scene/UI
  branches are greenfield under v11. The contract below therefore breaks no
  existing renderer — it is the obligation the future portal lowerer must honor.

### 9.3 Why APPROACH-1, and why this refinement

Grounded in `datom.world.md` (Axiom 2 "one stream, many interpretations" :17;
unitarity / no information loss :32; "Derive, don't persist" :99; observers
independent and optional :78) and `docs/agents/malleability.md` (cohesion,
coupling, bounded surface).

1. **Semantic fidelity / unitarity.** Inline viewport geometry is *authored
   content of the GUI form*, not an external asset. Under Axiom 2 the emitted
   World is the single authoritative description every observer (renderer,
   `yang.postgraphics.interaction`, `a11y`, `software`, `dao.postgraphics.query`)
   derives from. Dropping the line vertices (the defect) violates unitarity.
   APPROACH-1 makes the geometry first-class local content of that one World.
   APPROACH-2 would make it *referenced* content requiring closure resolution —
   but it is frame-local **derived** data, not a persisted asset; publishing it as
   addressed Worlds with a revision/pin/eviction lifecycle violates "Derive, don't
   persist" and duplicates authority over a fact the compiler already holds.

2. **Consumer impact.** `compile-world` returns **one** World (`compiler.cljc:2373-2382`).
   APPROACH-1 preserves that contract: every consumer reads one World and resolves
   an inline portal by World-internal traversal. APPROACH-2 changes `compile-world`
   to return a *bundle* of Worlds and forces every caller (the probe,
   `compiler_world_test`, demos, the presentation driver) to publish and manage
   scene Worlds in the closure — a producer-side API break and a new lifecycle for
   derived content, for zero semantic gain.

3. **Malleability.** APPROACH-2 does **not** escape the geometry-node addition:
   Layer 1 scene geometry is prototype-based (`:scene/instance :prototype :asset/fox`,
   v11 §3.2:160-190; prototypes are closure-supplied Worlds, `world.cljc:753-759`,
   `world_test.cljc:359-365`). Inline lines have no prototype, so APPROACH-2 must
   *also* publish prototype artifacts or add the same inline geometry kind — plus
   the closure/publication coupling. APPROACH-1's admission change is additive data
   (one node kind + one value-rule widening + a local-resolution check) and keeps
   the compiler a pure value-in/value-out function with no coupling to address
   lifecycle machinery. Strictly less surface, less coupling, same fidelity.

4. **No-backward-compatibility law.** U7 retired the flat producer.
   there is no migration constraint. The portal contract is rewritten fresh: the
   generated-dangling-root behavior (`(keyword "portal" (name portal-id))`,
   `compiler.cljc:2008-2014`) and the geometry drop are retired, not preserved.

**Why the refinement (children-based embedding) rather than a bare local `:root`.**
The World's authoritative identity is children-based: `merkleize`/`hash-tree`
intern from `:roots` through `:children` only (`world.cljc:926-1004`, hashing
"local facts plus ordered child addresses" :943-945), and `occurrences` walks
`:children` from `:roots` (:781-813). `check-graph` likewise requires every node
reachable from `:roots` through `:children`, single parent, roots-not-children
(:2182-2209, `reachable` :2012-2023). A scene referenced *only* by a local portal
`:root` (not a `:children` edge, not in `:roots`) would be **excluded from the
World's Merkle digest and occurrences** and flagged `:node-unreachable` — i.e. not
real content. Making the scene root a structural **child of the portal** reuses
all of that machinery unchanged: the geometry is covered by the portal's subtree
hash (so the World root digest reflects it), occurs *under* the portal, has the
portal as its single parent, is reachable, and is cycle-checked. The alternative
(embedding edge outside `:children`) would require rewriting `hash-tree`,
`occurrences`, `reachable`, `parents-of`, `check-graph` and cycle detection — a
large, risky change to bedrock for no benefit. Rejected. Adding the scene root to
`:roots` instead was also rejected: it makes the scene a second top-level
composition entry (double-paint risk, an implicit renderer convention = assumed
graph) and detaches the scene's occurrence from the portal.

### 9.4 Ratified World schema changes

**(a) New semantic geometry node kind `:scene/geometry`** — inline, self-contained,
no prototype address. Add to `node-keys` (`world.cljc:1868`) and
`required-node-keys` (:1894):

```clojure
;; node-keys
:scene/geometry #{:topology :vertices :indices :color}
;; required-node-keys
:scene/geometry [:topology :vertices]
```

Value rules (add to `value-rules`, `world.cljc:1783`; reuse existing `color?`):
- `:topology` — closed set `#{:lines :triangles}`. `:lines` = line list;
  `:triangles` = triangle list (covers flat `:draw3d/triangles` and `:draw3d/mesh`).
  Reason `:topology-invalid`.
- `:vertices` — vector of finite `vec3` (the position attribute, inline). Reason
  `:vertices-invalid`. Normalizes under the existing canonical-value rules (:73).
- `:indices` — optional; for `:lines` a vector of index pairs, for `:triangles` a
  vector of index triples; each index an integer in `[0, (count :vertices))`.
  When absent, vertices are consumed sequentially (pairs / triples). Mirrors flat
  `:edges` / `:indices` (`lowering.cljc:663-690`). Reason `:indices-invalid`.
- `:color` — optional flat RGBA (`color?`); profile default when absent (untagged
  RGBA is straight alpha in the profile default, v11 §3.1:152). Reason
  `:color-invalid`.
- Common keys apply (`:id :op/kind :children :transform :opacity :extension :inputs`,
  `world.cljc:1863`); `:transform` places the geometry in scene space.
- **Feature-free and descriptor-free** initially (like `:scene/group`): no
  `node-features` entry (:1964), no `node-descriptors` entry (:1946). PBR/material
  is deferred to the prototype path; this bounds surface and avoids profile churn.
  A sink must still observe the `:scene` domain to cover the kind (v11 §2.1:87 —
  no silent skip); full admission of a viewport World needs a scene-capable
  profile/sink. The structural stage (the probe's gate) is unaffected.

**(b) Portal local reference form.** `:view/portal` `:root` admits **either**:
- a qualified keyword — an external scene World address (unchanged, v11 §3.1:156); **or**
- a **local scoped reference** `[W S]` where `W` = the World's own address
  `(get world pgw/world-key)` (e.g. `:root/gui`) and `S` = a local node ID
  (unqualified keyword) naming the embedded **scene root**, a `:scene/group` node.
  This reuses the canonical scoped-reference vocabulary (`scoped-ref?`,
  `world.cljc:632`; v11 §2.1:56).

The `:root` value-rule (`world.cljc:1809`) widens to
`(or (qualified-keyword? x) (scoped-ref? x))`. The world-context checks live in
`check-node` (:2406), which has the World: for a local `:root` `[W S]` —
- `(= W (get world world-key))` (own-world), else `:portal-root-mismatch`;
- `S` resolves to a node in `:nodes`, else `:portal-root-unresolved`;
- that node's `:op/kind` is `:scene/group`, else `:portal-root-kind`;
- `[W S]` is the portal's **first `:children` entry** (consistency), else
  `:portal-root-mismatch`.

**The structural embedding edge is the portal's `:children`** (already a common
key, already validated for every node by `check-nodes`, `world.cljc:2164-2178`):
the portal carries `:children [[W S]]`, and `S` (`:scene/group`) owns the
`:scene/geometry` and `:scene/camera` children. `:root` is the explicit, resolvable
scene-entry pointer the round required; admission enforces `:root` = first child so
the two cannot drift. `:roots` stays `[:root]` (the UI tree); the scene root is
**not** a top-level root.

**Camera.** For a local portal, `:camera` (`world.cljc:1810`, already `keyword?`)
names a local `:scene/camera` node ID inside the embedded scene; `check-node`
validates it resolves to a `:scene/camera` node. External-portal camera resolution
is unchanged (a composition concern of the external scene World).

**(c) Reference / cycle handling (small, precise).**
- `node-references` (`world.cljc:2369-2389`) collects only `qualified-keyword?`
  values from `[:prototype :root :content …]`; a vector local `:root` is therefore
  **already** not collected as an address → **no `:definitions` leak, no change
  needed**. The generated dangling `:portal/portal-N` definition is retired at the
  producer (§9.5).
- `cross-root-cycle` (`world.cljc:2347-2356`) must follow **only qualified-keyword**
  `:root`/`:content` edges (guard the `edges` fn with `qualified-keyword?`, ~1 line)
  so a local scoped ref is not mistaken for a cross-root address. Local embedding
  cycles are caught by the existing children `composition-cycle`
  (`check-graph`, :2206).
- **No change** to `merkleize`, `hash-tree`, `occurrences`, `reachable`,
  `parents-of`, `check-graph`, `composition-cycle`, `evaluation-cycle`: the
  children-based machinery is reused as-is. This is the core of the refinement.

### 9.5 What the lowerer produces (`dao.gui.compiler`)

Rewrite the **inline** branch of `world-lower-portal` (`compiler.cljc:2003-2030`)
— taken when no explicit `:portal/root` / `pgw/world-key` is present in the
viewport ops:

1. Allocate a scene root node `S` = `{:id S :op/kind :scene/group :units <scene units>}`.
2. Lower the `:camera3d/set` op into a `:scene/camera` child `C`
   (`:projection`, `:vertical-fov-deg` from `:camera3d/fov`, `:near`, `:far`,
   `:pose` from position/target/up when supplied).
3. Lower each inline 3D draw op into a `:scene/geometry` child of `S`:
   `:draw3d/lines` → `:topology :lines`, `:vertices`, `:edges`→`:indices`, `:color`;
   `:draw3d/triangles` / `:draw3d/mesh` → `:topology :triangles`, `:vertices`,
   `:indices`, `:fill`/`:color`→`:color`. This is a **new pure lowerer**
   `world-lower-scene-ops` in `dao.gui.compiler` (the composer has none, §9.2).
4. `S` `:children` = the geometry + camera scoped refs. Emit the portal node
   `{:id P :op/kind :view/portal :root [W S] :camera C :extent … :clip …
   :children [[W S]]}`.
5. GUI overlay children (`inner-ops`) remain in the sibling `:ui/group` exactly as
   today (`compiler.cljc:2020-2030`).

The **explicit-`:scene` path is unchanged**: a qualified `:root` (e.g.
`:root/hangar`), no local scene children — `compiler_world_test.cljc:143-190`
keeps passing. The generated-dangling-root fallback (`compiler.cljc:2008-2009,
2014`) is deleted. `compile-world` still returns one World; `:definitions` no
longer carries a fabricated inline portal address.

### 9.6 What the probe must assert

`collab/dao-postgraphics/1798081067000-u7-viewport.clj` (and a new
`compiler_world_test` inline case) must assert:

1. **Geometry sensitivity:** varying the endpoint (`[1 0 -2]` vs `[2 0 -2]`)
   yields `(not= wa wb)` — the `:scene/geometry` `:vertices` differ.
2. **Content present:** the World contains a `:scene/geometry` node with
   `:topology :lines` and `:vertices` equal to the authored line vertices.
3. **Resolvable local reference:** the portal `:root` is `[(:dao.postgraphics/world wa) S]`,
   `S` resolves to a `:scene/group` node in `:nodes`, and `[W S]` is the portal's
   first `:children` entry.
4. **No dangling definition:** `:definitions` contains no generated
   `:portal/portal-N` address for the inline case.
5. **Clean admission (structural):** `(= [] (world/structural-diagnostics w))` for
   both Worlds.
6. **Coverage parity:** `compile-ui` preserves inline line geometry inside the scoped World portal.

### 9.7 U7 parity implication

The flat producer's **inline viewport coverage is now MATCHED by the semantic
World**: the geometry is preserved as `:scene/geometry` and the portal reference
resolves locally. This unblocks the U7 replacement-coverage claim *for the inline
viewport case*. The broader U7 retirement audit (31 retirement paths, cutover LOC
delta) and the Metal readback hold are separate and remain in effect; this ruling
resolves only the inline-viewport geometry contract.

### 9.8 Implementation scope estimate

| File | Change | Size | Risk |
|---|---|---|---|
| `src/cljc/dao/postgraphics/world.cljc` | `:scene/geometry` kind (node-keys/required/value-rules); `:root` rule widening; `check-node` local-portal + camera resolution; `cross-root-cycle` qualified-only guard | ~20–35 lines, additive | Low–med: must keep hangar/menu fixtures green; **no** graph/Merkle/occurrence change |
| `src/cljc/dao/gui/compiler.cljc` | new `world-lower-scene-ops`; rewrite `world-lower-portal` inline branch; delete dangling-root fallback | ~60–110 lines | Medium |
| `test/dao/postgraphics/world_test.cljc` | `:scene/geometry` admission (valid + malformed topology/vertices/indices); local portal resolution + consistency + cycle; existing fixtures unchanged | ~60–120 lines | Low |
| `test/dao/gui/compiler_world_test.cljc` | inline viewport scene case (§9.6); explicit `:root/hangar` case unchanged | ~40–80 lines | Low |
| `collab/dao-postgraphics/1798081067000-u7-viewport.clj` | assertions per §9.6 | ~10–20 lines | Low |
| `docs/design/dao.postgraphics.v11.md` | ratify `:scene/geometry` (§3.2) + local portal form (§3.1) — v11 is the authority and must match | follow-up | — |

**Downstream obligation (not in this round):** the future `yang.postgraphics.wgpu`
portal lowerer must resolve a local portal `:root`/`:children` scene and lower
`:scene/geometry`; `interaction`/`a11y`/`software`/`query` derive portal geometry
from the same World. No such consumer exists today (§9.2), so nothing breaks now.

**Risks / guards:**
- Keep the qualified `:root` path strict; the widened rule must not admit malformed
  external addresses.
- Audit every address-collection site (`node-references`, `collect-addresses`,
  coverage `:references`) so a local scoped-ref `:root` is never treated as an
  external definition. `node-references` is already safe (§9.4c).
- `:scene/geometry` must normalize cleanly (finite vec3, canonical bytes) — reuse
  existing predicates; no new numeric forms.
- Enforce `:root` = first child to prevent pointer/structure drift.
- Full admission of a viewport World requires a scene-observing profile/sink; a
  non-scene sink must refuse, never silently skip (v11 §2.1:87).

**Verification (targeted, per the round's authorization):** the probe (§9.6),
`compiler_world_test`, and `world_test` green; grep confirms no remaining
`world-lower-portal` geometry-drop / generated-dangling-root path. No full
`bb test`, no Metal/standalone claim.
