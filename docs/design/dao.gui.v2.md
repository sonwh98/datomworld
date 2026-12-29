# Design: `dao.gui` v2 — Unified App, Web & Game UI Compiler

Status: **design/plan** (2026-12-02; peer-view alignment note added 2026-12-21; TeX boxes/glue/penalties layout-kernel amendments applied 2026-12-28 per the Lead System Architect ruling and Owner ratifications — §3.1 kernel grammar/packing/baselines/cap-height/DPI snapping, §3.2–3.3 extent index, §4 shaping seam & transactional editing; §9 ruling untouched). Evolves [dao.gui.md](./dao.gui.md) from a v1 Flutter/tap-only immediate-mode core into a Flutter-, GTK+-, Qt-, and Game-UI-class semantic UI layer consumed by peer views ([`dao.postgraphics.v11.md`](./dao.postgraphics.v11.md) for GPU/spatial/software rendering and [`yang.html.md`](./yang.html.md) for browser DOM/SSE rendering) alongside `dao.gui.event` v1/v2.

Authorities, in precedence order:
- [datom.world.md](./datom.world.md) & [datom.world.abi.md](./datom.world.abi.md): one stream, many interpretations (Axiom 2); derive, don't persist; no hidden mutable state; custody at stream boundaries.
- [dao.gui.md](./dao.gui.md): pure immediate-mode compile function, `dao.db` canonical state, separated `:gui/id` vs `:node-id`, layered `{:flow :overlay}` contributions, total diagnostics.
- [dao.gui.event.md](./dao.gui.event.md) & [dao.gui.event.v2.md](./dao.gui.event.v2.md): gesture arenas, keyboard focus, wheel/IME/gamepad/spatial-focus, and foreign-surface input forwarding.
- [dao.postgraphics.v11.md](./dao.postgraphics.v11.md) (superseding v4/v6/v7): Layer 1 universal semantic visual IR (`dao.postgraphics`) lowered via `yang.postgraphics.*` onto `dao.nao.wgpu` (and software/a11y peers).
- [yang.html.md](./yang.html.md): Peer View B lowering semantic `dao.gui` datoms directly into HTML5/ARIA + Datastar SSE over `dao.stream.http.server`.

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

## 2. Syncing with `dao.gui.event`, `dao.postgraphics` (v11), and `yang.html` Peer Views

- **Peer-view architecture (2026-12-21 alignment):** Under the unified `dao.star` architecture, `dao.gui` datoms on `dao.stream` are observed by two peer views: (a) **`dao.postgraphics`** (`dao.postgraphics.v11.md`, Peer View A, where `yang.gui` performs measured layout and emits semantic Layer 1 `dao.postgraphics` World lowered through `yang.postgraphics.*` onto thin `dao.nao.wgpu` / software terminals), and (b) **`yang.html`** (`yang.html.md`, Peer View B, lowering the same semantic `dao.gui` datoms directly into HTML5/ARIA + Datastar SSE over `dao.stream.http.server`). The flat-op GPU lowering rules in the sections below (including `:target/push`, `:target/load`, and persistent-target revisions in §3.3 and §6) describe the **historical v6/v7 implementation profile**; under `dao.postgraphics.v11.md` §2.2, physical render targets and persistent-target revisions are owned strictly below Layer 1 by `yang.postgraphics.*` and `dao.nao.wgpu`. `compile-ui` and `compile-world` return scoped Worlds. Measured flow and overlay contributions are internal layout data. Consumers must project the World through a supported peer before painting.
- **Full gesture & policy lowering:** Lowers `:gui/gestures`, `:gui/touch-action`, `:on-tap` (as shorthand), `:on-wheel`, `:on-hover`, `:on-key`, `:on-text`, and `:gui/focusable` directly into canonical `:meta/region` metadata per `dao.gui.event.md` and `dao.gui.event.v2.md`.
- **User-driven `:gui/scroll`:** `:gui/scroll` lowers pan/fling recognizers (`:dao.gui.event/pan` + cooperative `:dao.gui.event/fling`) and wheel subscriptions alongside its clip/translate bracket, updating scroll offsets in `dao.db` / ephemeral widget state keyed by `:gui/id`.
- **Relaxing translate-only ancestry:** Riding on `dao.postgraphics.v6.md` (G3/G4), clips, overlays, and interactive `:meta/region`s are valid under **any valid 2D affine transform** (scale, rotation, shear) and under `:gui/world-3d` diegetic mounts. `:dao.gui/translate-only-violation` is retired for v6-capable targets (retained only when compiling in v1–v4 compatibility profile). The scoped World that `yang.gui/compile-ui` (an alias of `compile-world`) returns is profile-neutral and affine: it never raises the violation at any capability profile, and the retained v1–v4 refusal of rotated or scaled clips is a property of lowering flat frames (`dao.postgraphics.canvas/project`), not of the compiler. Interaction metadata is read from the World through `dao.postgraphics.geometry/project`, whose `{:regions {node-id group}}` groups carry the intact `:op/meta` (`:recognizers`, `:interactive-events`, `:interaction/path`, `:op/precedence`, `:touch-action`, …) keyed by the authored `:node-id`; the World itself is not a flat operation sequence.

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

**Stage 3 TeX layout kernel (normative; `dao.gui.layout`, invoked by `yang.gui`).** The semantic primitives above and `BoxConstraints` remain the Stage 2 vocabulary. Constraints determine admissible dimensions; packing distributes available space and positions children; breaking selects which children belong together on each line. All three are pure Stage 3 derivations over immutable data — no new datom slots, Stage 2 tags, or persistent layout authority (`dao.star.v3.md` §2.3, §3).

*Canonical tuple grammar.* Immutable, flat, tagged tuples in ordered vectors. The ordered vector is the canonical traversal order; IDs need no intrinsic ordering:

```clojure
;; [:box id width height depth] — rigid measured content; the ID references
;; an immutable contribution or shaped run
[:box :label 84.0 12.0 3.0]

;; [:glue natural stretch stretch-order shrink shrink-order]
[:glue 8.0 4.0 0 2.0 0]
[:glue 0.0 1.0 :fil 0.0 0]

;; [:penalty width cost flagged?] — optional break; width contributes only
;; when selected (e.g. a discretionary hyphen)
[:penalty 4.0 50 true]
[:penalty 0.0 :forced false]
[:penalty 0.0 :forbidden false]
```

Glue orders are explicitly ranked `0 < :fil < :fill < :filll`, with independent stretch and shrink orders. `:forced` is negative infinity in break selection and `:forbidden` positive infinity — never represented with host floating-point infinities. All dimensions and coefficients are finite and nonnegative; ordinary penalty costs are signed integers. Malformed tuples are rejected with qualified diagnostics. Shaped runs, source ranges, painting contributions, and interaction metadata remain separate immutable data referenced by ID.

*Pure function surface.*

```clojure
(layout/set-glue totals target)
(layout/hpack items target)
(layout/vpack items target)
(layout/break-lines items widths policy)
(layout/build-index extents)
(layout/update-extent index i extent)
(layout/window index offset height overscan)
```

The existing `layout/box` constraint-intersection function keeps its established meaning during migration; it is not overloaded as the tuple constructor. The kernel uses pure reductions and `loop/recur` over persistent values — no atoms, volatiles, transients, `array-map`, host objects, or dependence on map iteration order. Numeric inputs are normalized with a fixed accumulation order and canonical `1e-6` ties-to-even rounding matching `dao.gui.event`; cumulative placement boundaries are rounded before deriving adjacent extents so independently rounded widths cannot accumulate an artificial gap. A common safe numeric range is declared and validated across all four runtimes.

*Packing arithmetic.* Per axis, accumulate natural extent `N` and the four stretch/shrink totals; resolve target `T` (an unbounded axis uses natural extent subject to its minimum); compute `Δ = T − N`; select stretch for positive `Δ`, shrink for negative; choose the highest order with positive coefficient sum `S`; compute `r = |Δ| / S`, capping ordinary finite shrink at ratio `1`; traverse again applying the ratio only to matching glue and accumulating placement offsets. Boxes contribute `width` horizontally and `height + depth` vertically; unselected penalties contribute zero. Ordinary-glue badness is `min(10000, round(100 × |r|³))`; higher-order adjustment has zero badness. Insufficient shrink reports overfull, unavailable stretch underfull, and excessive ordinary stretch against a declared tolerance underfull, preserving the unresolved extent explicitly:

```clojure
{:extent 320.0
 :natural 280.0
 :glue-set {:direction :stretch :order :fil :ratio 20.0}
 :badness 0
 :residual 0.0
 :placements [...]
 :diagnostics []}
```

Two linear traversals, constant-size aggregate state, output proportional to item count; penalty selection precedes packing.

*Baseline-first propagation.* For an hbox with baseline-aligned children, `W = Σ wᵢ + Σ gᵢ`, `H = max hᵢ`, `D = max dᵢ`; child `i` places top-relative at `H − hᵢ` and the external height is `H + D` (a `(12,3)` label beside a `(16,0)` icon yields a `(16,3)` line with coincident baselines). Propagation rules:

- Text uses the pinned alphabetic ascent and descent, including its declared leading distribution.
- An atomic non-text rectangle defaults to `(total-height, 0)`.
- Padding adds its top contribution above the baseline and bottom contribution below it.
- A multiline paragraph exposes its first line's baseline; remaining lines and spacing contribute to depth.
- A column exposes the first eligible child's translated baseline; an empty container uses its bottom edge.
- A stack exposes the first eligible baseline in semantic child order, independent of paint order.
- Grid rows compute maximum ascent and descent among baseline-participating cells.

Other cross-axis alignments retain their current meanings; top-relative layout offsets convert to the established Cartesian painting convention at the existing lowering boundary. **Standalone `:baseline-offset` is retired as an independent architectural requirement**; a compatibility projection can derive it from a box's height.

*Cap-height optical centering (Owner-ratified visual craft).* Pinned font metrics carry **`cap-height`** alongside typographic `(height, depth)` ascent/descent in Stage 3 text box metrics. Buttons, badges, and single-line controls center text optically on cap-height rather than em-square or ascender+descender bounds; baseline-aligned composition above is unchanged.

*Fractional DPI pixel-grid snapping (Owner-ratified visual craft).* Logical layout remains deterministic at `1e-6` ties-to-even rounding. At physical placement time, after composition into device coordinates, axis-aligned geometry edges snap to the physical pixel grid with **ties-to-even** physical rounding — `round-to-even(coord * dpi-scale) / dpi-scale` — for fractional scales (`1.0, 1.25, 1.5, 1.75, 2.0, 2.5`); adjacent elements share snapped boundaries so shared edges cannot drift apart. For supported pixel-aligned geometry this keeps 1px borders, dividers, and text baselines on physical pixel edges without blur; the sharpness guarantee is scoped to that geometry and does not extend to arbitrary transforms. Snapping is a final physical-placement derivation; it never feeds back into logical measurement, and snapped coordinates never appear in Stage 2.

*Width-dependent directed sizing.* Intrinsic contributions (minimum unbreakable width, preferred width) are summaries that never require producing a speculative paint subtree. The sizing sequence is: intrinsic contributions → resolve horizontal allocations → break/measure at allocated widths → resolve vertical extents and baselines → place and emit. Wrapped content performs one final constrained paragraph layout per distinct resolved width; cross-axis stretching changes the containing allocation without repeating paragraph breaking when width is unchanged. `:content-bias` remains useful only as derived dependency information (ordinary wrapped text is width-to-height); unsupported cyclic dependencies are detected explicitly with a deterministic diagnostic fallback. The historical v1 three-pass provision is not the normal wrapping algorithm.

*Primitive lowering.*

| Semantic construct | Stage 3 `yang.gui` | Stage 3 `yang.html` |
|---|---|---|
| `:gui/row` | Horizontal packing | Flex row |
| `:gui/column` | Vertical packing | Flex column |
| `:gui/spacer` | Stage 1 expansion to an empty flexible child, then elastic allocation | Empty flexible element |
| `:gui/wrap` | Greedy partition of child boxes, then horizontal lines in a vertical box | `flex-wrap: wrap` |
| `:gui/grid` | Resolve column tracks, measure cells, resolve row tracks, place cells | CSS Grid |
| `:gui/stack` | Independently constrained boxes with anchor placement and precedence | Positioned container and anchored children |
| `:gap` | Rigid glue | CSS `gap` |
| `:main-align` | Leading, intervening and trailing alignment glue | `justify-content` |
| `:cross-align` | Cross-axis positioning, stretching or baseline composition | `align-items` |
| `BoxConstraints` | Intersect bounds before allocation and clamp the resulting outer box | Validated CSS min/max dimensions |

`:center` inserts equal elastic glue on both ends; `:space-between` inserts equal intervening glue; `:space-around` uses edge weights of one and interior weights of two. `yang.html` lowers the same semantic intent independently through validated CSS Flexbox/Grid; interoperability is equal semantic intent, constraints, identity, content, and interaction behavior — browser typography and line breaks may differ, and the HTML peer has zero dependency on graphical packing derivations (parity fixtures exercise both peers from identical Stage 2 inputs).

*Bounded flex/grid allocation.* CSS-compatible flex and grid require bound handling on top of the glue arithmetic: flex grow weights derive from `:grow`; shrink weights from `basis × :shrink`; allocations freeze at min/max bounds and remaining space redistributes among eligible children; flex allocation resolves before main-axis alignment glue consumes remaining slack; `:px`, `:auto`, `:fr`, and `[:minmax a b]` track contributions resolve before final cell packing. Bounded allocation stays separate from the linear packing primitive: a naïve iterative freeze algorithm can be quadratic, so use sorted saturation thresholds for an **`O(n log n)` bounded allocator** when necessary, with the ordinary unconstrained case remaining linear. Arbitrary CSS Grid track resolution is not claimed linear merely because `hpack` is linear.

### 3.2 Virtualized `:gui/list` and `:gui/table`
To handle 100,000-row datasets at 60–120Hz without compiling offscreen rows:
- `:gui/list` and `:gui/table` accept `:item-count`, `:item-extent` (fixed height or pure `(estimate-extent i)` function), `:viewport-offset` (from `:gui/id` scroll state), `:overscan` (default `2`), and `:render-item (fn [index] hiccup)`.
- The compiler evaluates `:render-item` **only for `[first-visible - overscan .. last-visible + overscan]`**, maintaining anchor stability when variable-height items measure differently from estimates. Scroll-content height is exact for an exact index; for an estimated index it is an explicitly identified estimate subject to deterministic correction and anchor preservation (below).
- **Immutable extent index (balanced persistent chunk tree):** The variable-height path replaces per-query prefix construction with a balanced persistent tree of bounded chunks storing row counts and subtree extent sums, built by `layout/build-index`, updated by `layout/update-extent`, and queried by `layout/window` (§3.1). Required complexity: exact initial construction from arbitrary extents **O(N)**; fixed-extent lookup **O(1)**; offset → row **O(log N)**; row → prefix offset **O(log N)**; single measured replacement **O(log N)**; window enumeration **O(log N + V + overscan)** — seek once, then traverse adjacent chunks (a separate tree lookup per visible row fails the enumeration bound). A batch of `M` independent replacements may cost `O(M log N)`, accounted separately from lookup and realization.
- **Extent content & totals:** Store measured `height + depth`, including applicable row spacing. An exact index maintains the exact total of known extents. An estimated index keeps its estimated total for unseen content explicitly identified as an estimate, distinct from the exact total of known extents; a lazy or estimated implementation is valid only if its approximation, deterministic correction, anchor preservation, and invalidation semantics are explicitly specified.
- **Anchor preservation & correction:** Before replacement, retain `[stable-row-id intra-row-offset]`. After replacement, reconstruct the scroll offset from the updated prefix and clamp it to valid bounds; publish the correction as derived data through the existing application-owned state path.
- **Invalidation dependencies:** dataset/order revision, row identity and content revision, available width, font/shaping snapshot, style, visibility, and managed state. Local changes update individual leaves; global dependency changes require explicit rebuilding or a declared estimation strategy.
- *Custody note (`abi.md` §3):* `:render-item` and `:estimate-extent` closures are strictly local to the compiler invocation and never cross `dao.stream` boundaries; portable/migratable lists use data-driven component identifiers or `yin.vm` continuations.

### 3.3 Content-Addressed Subtree Memoization (Bridging 120Hz Games & Idle Desktop Apps)
To eliminate full-tree CPU recompilation on scroll ticks or high-frequency HUD animations (and address iOS Chez interpreter overhead) without introducing mutable state inside `capabilities`:
- `compile` accepts an optional immutable `cache-in` map and returns an immutable `:cache-out` map alongside the measured World (`:world`) (the application decides retention/eviction between compiles; `dao.gui` remains strictly pure and referentially transparent). The flat-frame / persistent-target cache-layer mechanics described in this section are the historical v6/v7 profile (§2); under v11 the memoized contribution is World content and physical target lifecycle lives below Layer 1.
- **Extent-index custody:** The §3.2 variable-height extent index is threaded through `cache-in` and returned in `:cache-out` as an evictable derivation — never a second authoritative layout store. Cache hits reuse the index when its declared invalidation dependencies (dataset/order revision, row identity and content revision, available width, font/shaping snapshot, style, visibility/managed state) are unchanged; a dependency change rebuilds or re-estimates per §3.2 before window enumeration, and anchor corrections publish through the application-owned state path.
- Subtrees tagged with `:gui/memo-key` declare an explicit dependency vector `[component-id props constraints db-slice capabilities]` (equality/identity-keyed; time reaches an animated subtree only as data in `props` or the declared `db-slice`, e.g. `:frame/time-us`). Any fn-valued or undeclared entry in `props`/`db-slice`—or any subtree handed the whole `db` without a declared `db-slice` reader surface—takes the uncached path and emits a `:dao.gui/memo-ineligible` warning via the v1 diagnostic boundary (`dao.gui.md`). Overlay-bearing subtrees are cache-ineligible (overlay anchors resolve at compile time). The cache stores the visual `:flow` contribution separately from `:meta/region` operations, replays `:meta/region` with the current transform, clip, and interaction path, and re-derives `:op/precedence` at assembly so hit-testing, focus, and accessibility remain identical on cache hits and misses (including after scrolling). Optionally, `:gui/cache-layer? true` annotates the lowered `:flow` under translate-only ancestry with revision-guarded `v7` persistent-target metadata (`:target/id` including writer/surface identity, `:target/next-revision <content-hash>`), while one named persistent-target lifecycle interpreter over the frame stream owns `:wgpu/create-persistent-target` / `:wgpu/destroy-persistent-target` effects—keeping `compile`'s output strictly `{:world :cache-out :diagnostics}`. The lifecycle interpreter sequences target creation for the current `:device-epoch` before forwarding the first dependent frame; if creation fails or `:device-epoch` changes, it drops that frame with a diagnostic (it cannot substitute uncached ops, because a cache-hit frame carries only the `:draw/image`). **Eviction feedback:** any `:dao.terminal/rejection` naming a cache-layer `:target/id` (revision mismatch) or lifecycle-interpreter creation-failure diagnostic obliges the application to evict that `:target/id`'s memo key from its next `cache-in`, while a terminal-wide `:dao.terminal/reset` (device loss, carrying only `:generation-id`) obliges the application to evict **all** cache-layer memo keys for that terminal/epoch; the following compile is then a miss that rebuilds the target(s) with `:target/load :clear`. Under non-translate ancestry, `:gui/cache-layer?` degrades to plain memoization and emits `:dao.gui/memo-ineligible`.

---

## 4. Text Editing, Rich Text & Typography

- **Rich text (`:gui/rich-text`):** Accepts inline styled spans (`{:text "..." :font-family :font-size :weight :italic? :color :underline?}`).
- **Two-step shaping seam (`:shape-text`):** The provider-owned wrapped-shape capability is split conceptually into two operations. (1) **Shape and analyze** produces immutable facts: glyph-run metrics, logical scalar ranges, clusters, advances, ascent/descent (with pinned `cap-height`, §3.1), legal breaks, discretionary alternatives, and caret information. (2) **Realize selected lines** preserves the necessary context at break boundaries, applies bidirectional ordering, and produces positioned glyphs (for `v6` `:draw/glyph-run`) and caret/hit-test geometry (`offset <-> [x y]`) consistent with the selected breaks. HarfBuzz, CoreText, or another pinned implementation supplies these facts; monospace fixtures provide a deterministic reference implementation. `:measure-text` remains the lightweight path for simple rigid text. The kernel never breaks inside an indivisible cluster; context-sensitive scripts require boundary-aware measurements or verified reshaping, and unsupported shaping fidelity produces an explicit capability refusal. The kernel consumes plain data; local pure bindings may operate on an installed immutable font snapshot, while actual host requests and results cross `dao.stream` as effects and correlated facts under the system ABI (`datom.world.abi.md` §6).
- **Paragraph breaking policy (Owner-ratified):** Wrapped read-only prose (`:gui/rich-text`, cards, docs) uses **bounded Knuth–Plass DP** over the ordered tuple vector with **deterministic greedy fallback + diagnostic**; active multiline editors (`:gui/text-area`, multiline `:gui/text-input`) use **incremental greedy**; single-line editors do not wrap (horizontal scrolling); general `:gui/wrap` uses greedy child partition. Shaping supplies indivisible content boxes, legal whitespace glue, and discretionary/mandatory break opportunities; candidate breaks occur at eligible glue and legal penalties, and break-associated whitespace is discarded at the appropriate line boundary. Prefix aggregates over natural widths and glue coefficients by order make candidate-interval evaluation constant-time; for each candidate endpoint the DP retains the best predecessor per fitness class and previous flagged-break state, scoring transitions with packing badness, penalty, and adjacency terms: `D = (L + b)² + P(p) + F + A`, where `P(p)` is `p²` for nonnegative penalty costs, `−p²` for negative costs, and `0` for forced breaks; `F` is the flagged-adjacency demerit and `A` the fitness-change demerit. The `(L + b)²` line term applies to every selected break, including forced breaks. Forced breaks terminate the current segment; forbidden breaks never enter the candidate set; paragraph-final fill glue avoids penalizing a short final line; explicit newlines and empty lines are preserved. Initial policy: `{:algorithm :knuth-plass :line-penalty 10 :flagged-demerit 100 :fitness-demerit 3000 :max-active 64 :max-transitions 65536}` — initial tuning values subject to fixture and benchmark evidence. Equal-score candidates are retained deterministically by line count, predecessor position, fitness class, and flagged state, with stable traversal order and explicit predecessor links. The bounded implementation costs `O(B × K)` candidate evaluation (`B` opportunities, active bound `K`) subject to the transition budget; if the bound removes viable alternatives or the budget is exhausted, the implementation falls back deterministically to greedy with a diagnostic. Global optimality is claimed only for an unpruned search. Unbreakable overwide content must make progress and produce an overfull diagnostic.
- **Incremental greedy for active editing:** Greedy breaking alone does not guarantee caret stability — a newly typed character can change the fit of a word that previously crossed a line boundary. Active editing retains an immutable line map, freezes completed lines preceding the line containing the earliest affected edit position, and rebreaks from that line forward, stopping when unchanged suffix boundaries and shaping dependencies match. The frozen prefix is preserved during IME preedit as well; explicit edits to earlier content, changed widths, changed font snapshots, and changed shaping dependencies establish new invalidation boundaries. A read-only optimal reflow may occur on an explicitly declared mode transition — never on every incidental focus event.
- **Pinned paragraph plan (measurement/realization agreement; Owner-ratified custody):** One immutable, pinned paragraph plan is shared by measurement and visual realization. It preserves logical paragraph identity and styled runs, and is bound to the paragraph occurrence, resolved width, content, shaping snapshot, and breaking policy. The plan is a **derived Stage 3 plan accompanying World emission** (`dao.star.v3.md` §2.4): both software and WGPU realization must consume or deterministically reproduce it, so painted line boundaries, hit testing, caret rectangles, selection rectangles, and IME geometry agree with measurement. Layer 1 `dao.postgraphics` schema stays untouched — no glue, penalties, glyph atlases, or host resources in Layer 1. If the World must be independently replayable without the accompanying derivation, a minimal semantic line-break representation may be admitted only through the v11 schema process.
- **`:gui/text-input` & `:gui/text-area`:** Complete pure-data editing state keyed by `:gui/id` (`:value`, `:selection [anchor focus]`, `:preedit {:text :range}`, `:scroll-offset`, `:undo-stack`), wired to `dao.gui.event.v2.md`'s `:text-input` / `:ime-composition` / `:keyboard` streams and host clipboard/IME-rect effects.
- **Transactional editing (`dao.gui.text`):** Every edit follows the explicit transaction order: routed event → proposed edit or navigation → `DocumentFilter` / `NavigationFilter` → accepted canonical transition → undo-group update → paragraph invalidation → layout and caret geometry. `DocumentFilter` accepts, rejects, or transforms a proposed replacement before commitment; `NavigationFilter` accepts or adjusts proposed anchor/focus changes, including pointer selection and keyboard movement. Adjacent same-direction insertions/deletions coalesce while preserving the earliest undo snapshot; groups close on paste, cut, newline, explicit selection movement, replacement of a selection, deletion-direction reversal, composition commit, undo/redo, and focus loss. IME preedit remains provisional (no undo entry); a successful composition commit creates one history entry; clipboard origin is preserved on the returned commit event so paste cannot accidentally merge into typing. Rejected edits leave committed text, selection, and undo/redo history unchanged. Filters are declarative policies or admitted pure definitions — no host callback enters editor state. Unicode scalar offsets remain the editor's canonical logical coordinates; cluster-safe navigation and bidirectional caret positions derive from the shaping facts.

---

## 5. Styling, Theming & Time-Driven Animations

- **Theme context via `db` / props (shared resolution, separate lowering):** Built-in widgets read visual tokens (`:palette`, `:typography`, `:radii`, `:elevation`, `:spacing`) as pure data. Under `dao.star.v3.md` §2.4, theme definitions and semantic state resolve through a **shared pure-data cascade and pseudo-class precedence** (`:hover`, `:focused`, `:pressed`, `:disabled`, `:invalid`) into *resolved style intent*. That intent is lowered separately by each peer: to concrete visual tokens for `dao.postgraphics` (historically `v6` `:draw/rrect`, `:draw/box-shadow`, `:paint/*` gradients, `:backdrop/blur`, and `:state/blend-2d`), and to validated CSS **exclusively by `yang.html`** (`yang.html.md` §3.1). `dao.gui` does not construct CSS; the resolved cascade is an evictable derivation, not a second authoritative style store.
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
  `yang.gui` (`world-lower-ops`, `gui.cljc:2079`); the inline scene
  lowerer is **new code in `yang.gui`** (§9.5), not a composer reuse.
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

2. **Consumer impact.** `compile-world` returns **one** World (`gui.cljc:2373-2382`).
   APPROACH-1 preserves that contract: every consumer reads one World and resolves
   an inline portal by World-internal traversal. APPROACH-2 changes `compile-world`
   to return a *bundle* of Worlds and forces every caller (the probe,
   `yang.gui.world-test`, demos, the presentation driver) to publish and manage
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
   `gui.cljc:2008-2014`) and the geometry drop are retired, not preserved.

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

### 9.5 What the lowerer produces (`yang.gui`)

Rewrite the **inline** branch of `world-lower-portal` (`gui.cljc:2003-2030`)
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
   `world-lower-scene-ops` in `yang.gui` (the composer has none, §9.2).
4. `S` `:children` = the geometry + camera scoped refs. Emit the portal node
   `{:id P :op/kind :view/portal :root [W S] :camera C :extent … :clip …
   :children [[W S]]}`.
5. GUI overlay children (`inner-ops`) remain in the sibling `:ui/group` exactly as
   today (`gui.cljc:2020-2030`).

The **explicit-`:scene` path is unchanged**: a qualified `:root` (e.g.
`:root/hangar`), no local scene children — `world_test.cljc:143-190`
keeps passing. The generated-dangling-root fallback (`gui.cljc:2008-2009,
2014`) is deleted. `compile-world` still returns one World; `:definitions` no
longer carries a fabricated inline portal address.

### 9.6 What the probe must assert

`collab/dao-postgraphics/1798081067000-u7-viewport.clj` (and a new
`yang.gui.world-test` inline case) must assert:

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
| `src/cljc/yang/gui.cljc` | new `world-lower-scene-ops`; rewrite `world-lower-portal` inline branch; delete dangling-root fallback | ~60–110 lines | Medium |
| `test/dao/postgraphics/world_test.cljc` | `:scene/geometry` admission (valid + malformed topology/vertices/indices); local portal resolution + consistency + cycle; existing fixtures unchanged | ~60–120 lines | Low |
| `test/yang/gui/world_test.cljc` | inline viewport scene case (§9.6); explicit `:root/hangar` case unchanged | ~40–80 lines | Low |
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
`yang.gui.world-test`, and `dao.postgraphics.world-test` green; grep confirms no remaining
`world-lower-portal` geometry-drop / generated-dangling-root path. No full
`bb test`, no Metal/standalone claim.
