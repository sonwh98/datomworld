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
{:frame       [postgraphics-op …]
 :cache-out   immutable-subtree-cache              ; present when cache-in supplied
 :diagnostics [diagnostic-map …]}
```

---

## 2. Syncing with `dao.gui.event`, `dao.postgraphics` (v11), and `dao.html` Peer Views

- **Peer-view architecture (2026-12-21 alignment):** Under the unified `dao.star` architecture, `dao.gui` datoms on `dao.stream` are observed by two peer views: (a) **`dao.postgraphics`** (`dao.postgraphics.v11.md`, Peer View A, where `dao.gui.compiler` performs measured layout and emits semantic Layer 1 `dao.postgraphics` World lowered through `yang.postgraphics.*` onto thin `dao.nao.wgpu` / software terminals), and (b) **`dao.html`** (`dao.html.md`, Peer View B, lowering the same semantic `dao.gui` datoms directly into HTML5/ARIA + Datastar SSE over `dao.stream.http.server`). The flat-op GPU lowering rules in the sections below (including `:target/push`, `:target/load`, and persistent-target revisions in §3.3 and §6) describe the **retained v6/v7 implementation profile**; under `dao.postgraphics.v11.md` §2.2, physical render targets and persistent-target revisions are owned strictly below Layer 1 by `yang.postgraphics.*` and `dao.nao.wgpu`. The existing v6/v7 flat-op producer is preserved intact until the `dao.postgraphics.v11.md` migration gates pass.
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
- `compile` accepts an optional immutable `cache-in` map and returns an immutable `:cache-out` map alongside `:frame` (the application decides retention/eviction between compiles; `dao.gui` remains strictly pure and referentially transparent).
- Subtrees tagged with `:gui/memo-key` declare an explicit dependency vector `[component-id props constraints db-slice capabilities]` (equality/identity-keyed; time reaches an animated subtree only as data in `props` or the declared `db-slice`, e.g. `:frame/time-us`). Any fn-valued or undeclared entry in `props`/`db-slice`—or any subtree handed the whole `db` without a declared `db-slice` reader surface—takes the uncached path and emits a `:dao.gui/memo-ineligible` warning via the v1 diagnostic boundary (`dao.gui.md`). Overlay-bearing subtrees are cache-ineligible (overlay anchors resolve at compile time). The cache stores the visual `:flow` contribution separately from `:meta/region` operations, replays `:meta/region` with the current transform, clip, and interaction path, and re-derives `:op/precedence` at assembly so hit-testing, focus, and accessibility remain identical on cache hits and misses (including after scrolling). Optionally, `:gui/cache-layer? true` annotates the lowered `:flow` under translate-only ancestry with revision-guarded `v7` persistent-target metadata (`:target/id` including writer/surface identity, `:target/next-revision <content-hash>`), while one named persistent-target lifecycle interpreter over the frame stream owns `:wgpu/create-persistent-target` / `:wgpu/destroy-persistent-target` effects—keeping `compile`'s output strictly `{:frame :cache-out :diagnostics}`. The lifecycle interpreter sequences target creation for the current `:device-epoch` before forwarding the first dependent frame; if creation fails or `:device-epoch` changes, it drops that frame with a diagnostic (it cannot substitute uncached ops, because a cache-hit frame carries only the `:draw/image`). **Eviction feedback:** any `:dao.terminal/rejection` naming a cache-layer `:target/id` (revision mismatch) or lifecycle-interpreter creation-failure diagnostic obliges the application to evict that `:target/id`'s memo key from its next `cache-in`, while a terminal-wide `:dao.terminal/reset` (device loss, carrying only `:generation-id`) obliges the application to evict **all** cache-layer memo keys for that terminal/epoch; the following compile is then a miss that rebuilds the target(s) with `:target/load :clear`. Under non-translate ancestry, `:gui/cache-layer?` degrades to plain memoization and emits `:dao.gui/memo-ineligible`.

---

## 4. Text Editing, Rich Text & Typography

- **Rich text (`:gui/rich-text`):** Accepts inline styled spans (`{:text "..." :font-family :font-size :weight :italic? :color :underline?}`), shaped via an upgraded pure `shape-text` capability (returning wrapped line metrics, glyph runs for `v6` `:draw/glyph-run`, and `offset <-> [x y]` hit-test/caret geometry).
- **`:gui/text-input` & `:gui/text-area`:** Complete pure-data editing state keyed by `:gui/id` (`:value`, `:selection [anchor focus]`, `:preedit {:text :range}`, `:scroll-offset`, `:undo-stack`), wired to `dao.gui.event.v2.md`'s `:text-input` / `:ime-composition` / `:keyboard` streams and host clipboard/IME-rect effects.

---

## 5. Styling, Theming & Time-Driven Animations

- **Theme context via `db` / props:** Built-in widgets read visual tokens (`:palette`, `:typography`, `:radii`, `:elevation`, `:spacing`) as pure data, lowering directly to `v6` `:draw/rrect`, `:draw/box-shadow`, `:paint/*` gradients, `:backdrop/blur`, and `:state/blend-2d`.
- **Pure animations & springs:** Because the application owns the clock/tick stream, animations are pure functions of `(db, :frame/time-us)`—e.g. analytic spring/tween state stored in `dao.db` or ephemeral `:gui/id` state. When an animation is active, the app requests frame-driven ticks; when all springs settle, the app drops back to zero-CPU transaction-driven recompiles.

---

## 6. 2D/3D Unification & Foreign-App Interposition

V2 adds three first-class composition nodes so desktop apps, web apps, and games share one component tree:

1. **`:gui/viewport-3d`:** Reserves a layout box `[x y w h]`, lowers `v6` `:viewport/push` + user-provided 3D `dao.postgraphics` ops (v2–v5) + `:viewport/pop`, and optionally attaches `:meta/region` for 3D camera orbit/picking.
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
