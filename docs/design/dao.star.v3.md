# Design: `dao.star` v3 — Unified Yang-Pattern Application, UI & Graphics Pipeline

Status: **definitive** for unified application architecture & semantic UI topology (Owner-ratified 2026-12-27; Phase A specification reconciliation applied).

Evolves the unified `dao.star` framing ([`daostar-unified-app-development.blog`](../../public/chp/blog/daostar-unified-app-development.blog), 2026-12-21) into a single, language-agnostic **Yang stream-compilation architecture** spanning semantic UI authoring (`dao.gui`), multi-stage pure `dao.stream` transformations, peer visual/web projections (`dao.postgraphics` and `yang.html`), and target execution terminals (`dao.nao.wgpu` and `dao.stream.http.server`).

Authorities, in precedence order:
1. [`datom.world.md`](./datom.world.md) & [`datom.world.abi.md`](./datom.world.abi.md) — Axioms 1 & 2 (*everything is a stream*; *interpretation creates semantics*), unitarity, derive-don't-persist, no hidden mutable state, no synchronous callbacks across stream boundaries.
2. [`dao.postgraphics.v11.md`](./dao.postgraphics.v11.md) — Yang as a pure `dao.stream`-to-`dao.stream` compiler (§1), Layer 1 universal semantic visual IR, Layer 2 `yang.postgraphics.*` compilers, Layer 3 `dao.nao.wgpu` custody boundary.
3. [`dao.gui.md`](./dao.gui.md), [`dao.gui.v2.md`](./dao.gui.v2.md), [`dao.gui.event.md`](./dao.gui.event.md) & [`dao.gui.event.v2.md`](./dao.gui.event.v2.md) — pure semantic UI compilation, `BoxConstraints`, virtualization, subtree memoization, derived `:a11y/*` & `:focus/*`, and deterministic callback-free event reduction.
4. [`yang.html.md`](./yang.html.md) & [`dao.stream.http.server.md`](./dao.stream.http.server.md) — Peer View B (semantic HTML5/ARIA + Datastar SSE) over portable HTTP/1.1 stream substrate.
5. [`dao.star.md`](./dao.star.md), [`dao.star.mode2.md`](./dao.star.mode2.md) & [`dao.star-standalone.md`](./dao.star-standalone.md) — Mode 1 session/lineage/lease proofs, Mode 2 mobile `yin.vm` continuation custody via UCF, and standalone packaging.
6. [`yang.preludes.md`](./yang.preludes.md) & [`yang.scheme.md`](./yang.scheme.md) — decoupled `reader → expand → lower` stream stages and canonical `yin.vm` `uAST` compilation across frontend languages.

**Governance & supersession (Phase A reconciliation).** `dao.star.v3.md` is the definitive specification for the unified application architecture and the semantic UI topology: the Stage 0–4 pipeline, the shared target-agnostic `dao.gui` semantic boundary, independent peer observers, and the separation of semantic application authority, portable program admission, target-specific compilation, and physical execution/evidence. It does **not** repeal the foundational axioms or the ratified specialist contracts it builds on. `datom.world.md` / `datom.world.abi.md` (invariants, interpretation, portability, host custody), `dao.postgraphics.v11.md` (Layer 1 World, Layer 2 compilers, `dao.nao.wgpu` custody), and the Mode 1 / Mode 2 session, custody, and lease proofs (`dao.star.md`, `dao.star.mode2.md`, `dao.lease.md`) remain governing inherited contracts. What v3 supersedes is the *historical implementation descriptions* that predate the shared semantic boundary: the flat `:frame` GUI output contract and the target-specific / persistent-target GPU metadata in `dao.gui.md` / `dao.gui.v2.md` (retained only as migration provenance), and the web-only framing of `dao.star.md` v1. Where a sibling's historical output description conflicts with the semantic-boundary topology, the sibling is amended to conform (see the alignment notes in `dao.gui.md`, `dao.gui.v2.md`, `dao.gui.event.v2.md`, and `yang.html.md`); where v3 conflicts with a bedrock axiom or a ratified custody/lease contract, v3 itself is corrected.

---

## 1. Thesis: One Compiler Architecture from App Core to Terminal

`dao.star` v1 defined hypermedia web apps over SSE; `dao.star` v2 reframed `dao.star` as a unified cross-platform app architecture with `dao.postgraphics` (Peer View A) and `yang.html` (Peer View B) observing semantic `dao.gui` datoms on `dao.stream`.

`dao.star` v3 closes the remaining architectural asymmetry by applying the **exact `Yang` stream-compiler pattern** already established in `dao.postgraphics.v11.md` §1 and `yang.scheme.md` all the way up through `dao.gui`:

```text
Yang       source → CST → semantic UAST → domain preludes → stream transformers → target ISA
dao.star   Hiccup/DSL → expand → dao.gui IR → domain preludes → Yang lowerers   → target terminal
```

Traditional cross-platform toolkits couple UI semantics to both a **single host language** and a **single rendering pipeline**:
- **Flutter** ties its widget/Element/RenderObject tree to Dart and Skia/Impeller.
- **JavaFX / Swing** tie their mutable scene graphs, property bindings, and imperative `EventFilter`/`EventHandler` callbacks to Java and the JVM UI thread.
- Because their widget tree *is* their rendering pipeline, both frameworks must stuff pixel buffers (`PixelBuffer`), custom painters (`CustomPainter`), and fragment shaders (`FragmentShader`) directly into the UI widget DSL.

`dao.star` v3 eliminates both couplings:
1. **Language-agnostic by construction:** `dao.gui` is pure immutable datoms on `dao.stream`, and every transformation stage (macro expansion, styling, layout, behavioral reducers, custom pixel/shader lowerers) is a pure `Yang` stream transformer. A pass is *portable* — executable on `yin.vm` and migratable — only when it is an **admitted Yin pass** (verified UAST / module address, manifest, and admitted continuation state). A stage may instead be a **local pure compiler** bound to an explicitly installed local binding (e.g. `yang.stage` with driver-owned stream handles), or a **host realization terminal**. Local pure compilers are explicitly installed bindings that compose through `dao.stream`; host realization terminals perform explicitly local, effectful device/socket/presentation operations and publish outcomes through `dao.stream` (their portable planning/transition functions may be pure, but physical execution is effectful). Neither category is automatically executable or migratable on `yin.vm` (§4). Application cores and UI pipeline passes can be written in **any `yin.vm`-supported language** (Clojure, Scheme, Python, TypeScript, PHP, etc.) and composed over `dao.stream` with zero FFI glue, subject to that portability envelope.
2. **Strict semantic vs. realization separation:** High-level UI ergonomics (desktop layout containers, behavioral models, declarative key/focus policies) live in the **upper semantic stages** as pure macro expansions and data transforms. Pixel-level control (custom shaders, raw pixel buffers, dirty-rect uploads, vector/mesh rasterization) lives strictly in **downstream lowering interpreters** bound to semantic `dao.gui` slots—never leaking pixels, WGSL, or DOM assumptions upward into `dao.gui`.

---

## 2. The Five-Stage `dao.star` v3 Pipeline

Stage 0 is the **application core**; Stages 1–4 form the **UI pipeline** (five stages total, Stage 0–4). The earlier "four-stage" label counted only the UI pipeline and omitted the application core.

```text
Stage 0  App Core (yin.vm continuations + dao.space domain datoms; Mode 1 or Mode 2 UCF)
            │ emits UI Hiccup / high-level semantic forms on dao.stream
            ▼
Stage 1  UI Frontend & Macro Expansion (pure dao.stream → dao.stream passes)
            │ expands :gui/border-pane, :gui/split-pane, :gui/tab-pane, domain widgets
            ▼
Stage 2  Canonical Semantic UI IR (dao.gui datoms on dao.stream / dao.space)
            │ pure, target-agnostic semantics: structure, constraints, behavioral models,
            │ :a11y/*, :focus/*, declarative :op/meta policies, symbolic slots
            ├──────────────────────────────┬──────────────────────────────┐
            ▼ (independent cursor)         ▼ (independent cursor)         ▼ (independent cursor)
Stage 3  Peer View A: Visual Lowering   Peer View B: Web Lowering      Peer View C: Direct Semantic Observers
         - Theme & pseudo-class pass    - yang.html semantic HTML5/ARIA - AI agents (Datalog / Actions)
         - BoxConstraints layout pass   - Datastar SSE patch compiler  - Audit / replay / testing
         - dao.postgraphics Layer 1     - Scoped focus & escaping      (semantic metadata / intent only;
           World (:world)                                               no screen bounds / spatial claims)
         - independent Layer 2 lowerers,
           each consuming the same World:
           ├ yang.postgraphics.wgpu
           └ yang.postgraphics.software
            │                              │
            ▼                              ▼
Stage 4  Target Execution Terminals
         - dao.nao.wgpu (native / WebGPU / headless / remote)  ← yang.postgraphics.wgpu command stream
         - CPU oracle / Canvas software paint                   ← yang.postgraphics.software (independent
                                                                   Layer 1 consumer; NOT dao.nao.wgpu commands)
         - dao.stream.http.server → Browser DOM + datastar.js
         - platform a11y bridges join confirmed presented geometry (dao.postgraphics.v11.md §4.1),
           not direct Stage 2 observation
            │                              │
            └──────────────┬───────────────┘
                           ▼ (normalized inbound events)
         dao.gui.event pure reducer → semantic Action / intent datoms on dao.stream → Stage 0
```

### 2.1 Stage 0 — Polyglot Application Core & Execution Placement
- Application state lives as immutable `[e a v t m]` datoms in `dao.space` / `dao.db`, driven by `yin.vm` continuations authored in any `Yang`-supported language.
- Execution placement is orthogonal to UI semantics:
  - **Mode 1 (Thin / Linearized):** Continuations park and resume on one peer under ratified `:dao.star/*` session facts and `dao.lease` exchange/lineage liveness (`dao.star.md`, `yang.html.md` §4).
  - **Mode 2 (Mobile Continuations via UCF):** Continuations migrate across peers (e.g., server ↔ browser or desktop ↔ edge) under exclusive fenced custody (`dao.star.mode2.md`), composing cleanly with either `yang.html` or `dao.postgraphics` terminals.
- **Publication barrier (Mode 1 linearization).** Stage 0 publication is explicitly ordered against session facts, grants, and successor publication; it is not a free-running projection. Before publishing UI bearing a successor token the application must: (1) observe a live lineage grant before consumption or projection; (2) serialize input by an explicit authoritative ingress order — for a dual-attached application, independent peer cursors do not themselves establish a common input order, so separate ingress streams require an explicit merger and ordering rule; (3) recheck the public occurrence at consumption time; (4) run the admitted continuation once; (5) retain a pending successor across budget yields and publication backpressure; (6) append its lineage fact and observe `:dao.stream/ok` on the complete-history session-facts medium; and only then (7) publish UI bearing the successor token. Stale requests re-project without continuation advancement. The session-facts and lineage-lease media retain complete history; evicting UI snapshots never replaces them (`dao.star.md`, `yang.html.md` §4).
- **Mode 2 migration cut.** Migrating the Stage 0 application core under UCF does **not** migrate Stage 3/4 terminal state. The portable cut is a fenced transfer at an admitted park and explicitly excludes live host stream handles, device writers and native resources, local compiler bindings, unadmitted closures and task-local continuation values, terminal-local input arenas and presentation attempts, and host-local leases and writable buffers. The carried state preserves or reconstructs application cursor positions, admitted continuation data, verified code dependencies, and pending publication evidence; authorized descriptors are explicitly rebound on the receiving peer. Ordinary source dispatch stops before lift, and input during the unheld interval remains subject to holder and expiry rules (`dao.star.mode2.md`). Public occurrence `O` and custody occurrence `K` remain distinct; ordinary Mode 1 sessions never manufacture `K`.

### 2.2 Stage 1 — UI Macro Expansion (JavaFX / `cljfx` / Flutter Ergonomics Without Kernel Bloat)
Mirroring `yang.scheme.md`'s split of `reader → expand → lower` into independent `dao.stream` interpreters, high-level UI ergonomics are **pure macro-expansion passes** before layout or target lowering:

- **Ergonomic desktop containers:** `:gui/border-pane` (`:top`/`:bottom`/`:left`/`:right`/`:center`), `:gui/split-pane` (persisted divider ratios in `dao.db`), `:gui/tab-pane`, `:gui/titled-pane`, `:gui/accordion`, and `:gui/spacer` expand deterministically into canonical `:gui/row`, `:gui/column`, `:gui/stack`, `:gui/scroll`, and `:gui/button` datoms.
- **Layout vs. visibility separation (`:managed?` vs. `:visible?`):** Adapted from JavaFX, `:managed? false` omits a node from layout flow without forcing conditional tree restructuring, while `:visible? false :managed? true` preserves reserved layout bounds. A hidden (`:visible? false`) or unmanaged (`:managed? false`) node has defined layout, hit, focus, and accessibility behavior: it is excluded from hit-testing and focus traversal and emits no presented geometry, while its semantic metadata remains observable to direct observers; visibility/managed state participates in memo-cache invalidation (§2.4).
- **Domain-specific semantic components:** Applications declare domain tags (e.g., `:app/spectrogram`, `:app/heatmap`, `:app/cad-viewport`) that expand either into canonical `dao.gui` primitives or into symbolic semantic slots (`:gui/surface` / `:gui/portal`) consumed by downstream lowering contributors. `:gui/portal` is **Stage 1 syntax sugar for `:gui/viewport-3d`**: it expands to the canonical viewport form (external `:scene` or ratified inline scene) and has no independent Stage 2 primitive; its canonical result is the `:gui/viewport-3d` lowering, and the `dao.gui.v2.md` §9 inline-viewport ruling remains binding. `:gui/surface` is a *semantic contributor slot* and is distinct from `:gui/foreign-surface` (which lowers to `:view/surface` with foreign lifecycle and attachment generations); a generic custom widget does not acquire foreign-application attachment generations merely because its presentation is a rectangular surface.
- **No compiler-kernel bloat:** `yang.gui` stays small and strictly focused on canonical primitives; new widget families are installed as versioned `Yang` expansion passes. This zero-kernel-change rule applies to *syntactic container expansions* over already-admitted semantics; genuinely new semantic capabilities or target realizations require explicitly admitted contracts in the semantic / lowering layers, not kernel edits.

### 2.3 Stage 2 — Canonical Semantic UI IR (`dao.gui`)
`dao.gui` plays the role of `Yin`'s `uAST` for user interfaces—one minimal, target-agnostic semantic representation on `dao.stream`:

- **Layout & structure:** Canonical `BoxConstraints` (`:min-width`, `:max-width`, `:min-height`, `:max-height`, with `:unbounded`), `:gui/row`, `:gui/column`, `:gui/wrap`, `:gui/grid`, `:gui/stack`, `:gui/scroll`, virtualized `:gui/list` & `:gui/table`, `:gui/rich-text`, `:gui/text-input`, `:gui/text-area`, `:gui/button`, `:gui/toggle`, `:gui/image`, `:gui/overlay`.
- **Canonical behavioral models (adapted from Swing/JavaFX as pure data):**
  - **`Action` registry (`:dao.ui/action`) — declaration, not invocation:** First-class *declarative command definitions* (`:action/id`, `:label`, `:shortcut`, `:enabled?`) shared across buttons, menus, command palettes, keyboard shortcuts, `yang.html`, and AI agents. A declaration defines a command; it does not itself invoke it. Invocation travels as a qualified envelope `{:dao.star/occurrence O :dao.star/input {:action/id … :node-id … :arguments {…}}}` reusing the established Mode 2 controller input boundary (`dao.star.mode2.md`). Four identities stay distinct: `:gui/id` (retained widget state), `:node-id` (interaction target), `:action/id` (semantic command), and `:dao.star/occurrence` (one-shot application advancement). Enabled state and applicable authority are resolved by the application at admission; client-supplied action definitions or `:enabled?` flags never grant execution permission.
  - **`ListSelectionModel` (`:gui/selection`):** Pure-data selection algebra (`:mode` in `#{:single :single-interval :multiple-interval}`, `:anchor`, `:lead`, `:selected`) uniform across lists, tables, and trees.
  - **`TableColumnModel` (`:gui/columns`):** Declarative column widths, min/max bounds, resize/reorder state, and sort keys separated from row data.
  - **Text editing (`dao.gui.text`):** Upgraded with Swing-style **edit coalescing** (grouping adjacent same-direction inserts/deletes into semantic undo steps while preserving paste/newline/cut boundaries) and pure pre-commit **`DocumentFilter` / `NavigationFilter`** hooks. Coalescing groups break on composition commits, selection changes, paste, cut, deletion-direction reversal, and focus loss; the filters are pure transforms or addressed definitions, never host callbacks.
- **Declarative interaction & focus policies on `:meta/region` `:op/meta`:** Replacing imperative `EventFilter`/`EventHandler` `consume()` callbacks (`datom.world.abi.md` §6–7) with upfront data:
  - `:scroll/can-scroll` (existing, `dao.gui.event.v2.md` §3.1) for deterministic wheel routing.
  - `:focus/consumes-keys` & focus-scoped `InputMap` bindings (adapted from Swing's `WHEN_FOCUSED` / `WHEN_ANCESTOR` / `WHEN_IN_WINDOW`) so a focused `:gui/text-input` claims arrow keys cleanly: a claimed arrow key produces the intended editing transition and **no navigation transition or focus movement** (a behavioral claim, not a coupling to any particular navigation function), and OS keymaps (`:meta` vs. `:control`) remain pure data profiles.
  - `:focus/cycle-root` / `:focus/trap?` + `:focus/default?` + `:focus/restore-id` (adapted from Swing's `FocusTraversalPolicy`) so `Tab` / `Shift-Tab` stay trapped inside active modals/popovers instead of escaping to obscured background controls. These keys extend `dao.gui.event.v2.md`; their deterministic evaluation order, nested-modal push/dismissal/fallback rules, and active-capture behavior are specified in `dao.gui.event.v2.md` §8 and mirrored by `yang.html.md`.
  - `:event/intercept` (e.g., `#{:pointer :wheel :keyboard}`) for callback-free capture-phase blocking on disabled subtrees, modal backdrops, and overlays above `:gui/foreign-surface`.
- **Symbolic realization slots:** `:gui/viewport-3d` (external `:scene` or ratified inline `:scene/geometry`), `:gui/diegetic-3d`, `:gui/world-anchor`, `:gui/foreign-surface`, and `:gui/surface` (semantic slot for downstream pixel/shader/domain contributors). The canonical visual interpretations are: `:gui/foreign-surface` → `:view/surface` (foreign lifecycle/interaction metadata); `:gui/viewport-3d` → `:view/portal` (explicit or embedded scene); `:gui/diegetic-3d` → `:scene/panel`; `:gui/surface` with a vector contributor → existing vector definitions, with a pixel contributor → admitted image/field interpretation, with procedural geometry → admitted scene or vector definitions. `:gui/surface` (semantic contributor slot) is **not** `:gui/foreign-surface` / `:view/surface` (foreign-application attachment).

*(Naming note: `dao.gui` is retained for namespace continuity with `src/cljc/dao/gui/*`. Architecturally it is a semantic UI IR rather than a graphical-only toolkit; future namespace aliasing such as `dao.ui` or `dao.xiang` remains an optional ergonomic decision outside this contract.)*

### 2.4 Stage 3 — Domain Preludes & Composable `Yang` Lowering Passes
Every compiler/lowering concern between semantic UI and physical pixels/HTML is a pure, composable `dao.stream` transformer; physical host realization (Stage 4) is effectful, not a pure transform (§2.5, §4). The scheduling mechanism is selected by workload, not used interchangeably: **`yang.stage`** for driver-owned stream transforms with explicit outboxes (reader/expander/lowerer interpreters holding driver-owned stream handles and cursors); **[DaoStream Pipe](./dao.stream.pipe.md)** (`pipe/pipe` + `pipe/evaluate`) for finite static compilation and finite artifact validation with explicit settlement; and **Flow v1** (`dao.stream.flow.md`) for live multi-port cadence, observation, and device graphs. Pipe's linear batch surface excludes incremental evaluation, feedback, and multiple inputs/outputs; live composition stays on Flow v1 or explicit live stream topology. Driver-owned scheduling is preserved in all three: a pure scheduled transform is distinct from the driver that owns its stream handles, cursor advancement, and publication.

1. **Theme & Pseudo-Class Cascade Pass:** Pure-data theme definitions and semantic state resolve through a **shared cascade and precedence rules** into *resolved style intent*. That intent is then lowered separately by each peer: to concrete visual tokens for `dao.postgraphics`, and to validated CSS (including native CSS pseudo-classes) **exclusively by `yang.html`**. Interaction-state overrides (`:hover`, `:focused`, `:pressed`, `:disabled`, `:invalid`) resolve deterministically against `dao.gui.event`'s hover/focus and widget states; a browser-native `:hover` may be derived from browser interaction without routing every hover through Stage 0. The resolved cascade is an evictable cached derivation, never a second authoritative style store.
2. **Layout & Virtualization Pass (`dao.gui.layout`):**
   - **Content bias & baseline propagation (adapted from JavaFX):** Explicit `:content-bias` (`:horizontal` for wrapped `:gui/rich-text` and `:gui/wrap`, `:vertical`, or `nil`) plus `:baseline-offset` so flex/grid containers resolve wrapped heights in one constrained pass and align form labels, inputs, and buttons on text baselines.
   - **$O(\log N)$ variable-height virtualization (adapted from Swing's `VariableHeightLayoutCache`):** Replaces the $O(N)$ `reductions` scan in `dao.gui.layout/window` for function-valued `:item-extent` with an immutable prefix-sum / chunked extent index stored in `cache-in` / `:cache-out`. Logarithmic lookup and update hold **after explicit index construction**. Initial exact construction from arbitrary per-item `(estimate-extent i)` extents is **O(N)**: it must evaluate the relevant extents across the dataset unless independently supplied aggregates or an explicit estimation strategy are available — visible-window evaluation alone cannot establish an exact total extent for arbitrary unseen rows. Complexity contract: initial exact construction **O(N)**; lookup after construction **O(log N)**; single extent update **O(log N)** (subject to the declared index structure); visible-row realization **O(V + overscan)**; steady-state viewport lookup and realization **O(log N + V + overscan)**. A lazy or estimated implementation is valid only if its approximation, correction, anchor-stability, and invalidation semantics are explicitly specified. The index is an evictable derivation invalidated by its declared dependencies (item extents, constraints, font/measurement capabilities, visibility/managed state).
3. **Downstream Pixel-Level & Custom Visual Contributors (`yang.postgraphics.*` / `dao.nao.wgpu`):**
   - Pixel-level control belongs **here**, never in `dao.gui`.
   - A domain contributor binds to a semantic `dao.gui` slot (e.g., `:app/spectrogram` or `:gui/surface {:surface/kind :paint/canvas}`) and realizes it for the selected target. Admission requires **separate verified semantic and lowering manifests** (`dao.postgraphics.v11.md` §2.1.1 / §5.0): the semantic manifest validates observable visual meaning and domain references; the lowering manifest is role-checked for the target, with explicit coverage checks, typed refusal, and single-owner sealed-revision custody. A generic custom widget does not inherit foreign-surface attachment generations.
     - **GPU fragment/procedural shaders:** Lowers admitted, typed, bounded `yin.vm` UAST pixel definitions (`dao.postgraphics.v11.md` §2.1.2) to WGSL in `yang.postgraphics.wgpu` and, independently, to CPU evaluation in `yang.postgraphics.software`. The §2.1.2 UAST restrictions apply: no captured functions, indirect calls, effects, recursion, or unproven indexing (this is an admitted-UAST restriction, not a loose "closure" permission).
     - **Direct pixel buffers (CPU or GPU compute):** Binds immutable sealed `[field-id tick]` pixel revisions (`dao.postgraphics.v11.md` §2.1 single-owner assembly, §3.2.1 revision protocol) with target-level sampling (`:nearest` / `:linear`) and partial upload hints (`:dirty-rects`) strictly below the semantic UI layer. `[field-id tick]` identifies a revision within its declared scope; it does not independently establish a portable content address or authority to access a local buffer. Seal by ownership transfer with writable aliases revoked (or immutable copy), materialize canonical content identity before authoritative use, publish GPU-produced revisions only after successful completion, reuse backing storage only after all readers/leases retire, quarantine uncertain submissions, and backpressure when no safe buffer is available. The revision protocol generalizes beyond `dao.engine` physics without making `dao.engine` the mandatory producer of all pixel data.
     - **Procedural 2D/3D geometry:** Lowers to v11 `:vector/shape` paths/gradients/blends or `:scene/geometry` meshes.
     - **Web & Agent peers:** `yang.html` lowers the same semantic slot to `<canvas>`, `<svg>`, an accessible summary table, or a dual-attached `data-dao-slot` (`yang.html.md` §3.1); AI agents observe the underlying semantic datoms directly without touching pixels.
   - **Independent software realization:** `yang.postgraphics.software` consumes the Layer 1 World directly and emits software paint operations for the CPU oracle or a capable Canvas peer. It is a parallel Layer 1 consumer alongside `yang.postgraphics.wgpu` → `dao.nao.wgpu`; it never consumes `dao.nao.wgpu` command streams. The two branches may share definitions, source identities, clocks, and parity fixtures but have separate compilation and execution contracts (`dao.postgraphics.v11.md` §4.1).

### 2.5 Stage 4 — Target Execution Terminals
- **Peer View A — GPU (`dao.nao.wgpu`):** Thin, dumb GPU terminal executing the logical `dao.nao.wgpu` command stream produced by `yang.postgraphics.wgpu` across desktop, mobile, browser WebGPU, gaming, and XR (`dao.postgraphics.v11.md` §6).
- **Peer View A — software (`yang.postgraphics.software`):** Independent CPU oracle / Canvas realization consuming the same Layer 1 World and emitting software paint operations; it does **not** execute `dao.nao.wgpu` commands (`dao.postgraphics.v11.md` §4.1).
- **Peer View B (`dao.stream.http.server` → Browser DOM + `datastar.js`):** Pure `.cljc` RFC 9110/9112 wire parser (`dao.stream.http.wire`) over thin TCP host edges delivering semantic HTML5 and multiline SSE patches (`yang.html.md`).
- **Peer View C (AI & Headless Observers):** Independent cursors reading canonical `dao.gui` datoms and `:dao.ui/action` schemas directly on `dao.stream` / `dao.space`. These observers see semantic metadata and intent; they make no screen-bounds or spatial-interaction claims.
- **Platform accessibility bridges:** Accessibility observers that require screen bounds and spatial interaction join **confirmed presented geometry** (`dao.gui.v2.md` §7, `dao.postgraphics.v11.md` §4.1) rather than observing Stage 2 semantics directly. Direct semantic accessibility observation (roles, labels, intent) is permitted before presentation; a platform bridge must not report speculative screen locations.
- **Agent writes are admitted, not direct.** AI/headless agents submit data intents through the **exact same serialized application admission and occurrence-checking gate** as Peer View A and Peer View B; they never bypass occurrence/custody rules to mutate canonical state directly (see §5 `star3-3` and the negative contract).

---

## 3. Negative Contract (Strict Layer Boundaries)

Test these exclusions at schema and module boundaries:

| Excluded from Layer | Proper Owner |
|---|---|
| Raw pixel buffers, `:encoding`, `:filter :nearest`, `:dirty-rects`, WGSL strings, GPU `:resource/id`, HTML strings, or CSS selectors inside `dao.gui` | Downstream `yang.postgraphics.*` contributors, `dao.nao.wgpu`, or `yang.html` |
| Synchronous imperative event callbacks (`EventFilter` / `EventHandler` / `event.consume()`) | Declarative `:op/meta` policies (`:scroll/can-scroll`, `:focus/consumes-keys`, `:focus/trap?`, `:event/intercept`) evaluated by pure `dao.gui.event` reducer |
| Mutable widget trees, `Property.bindBidirectional`, or UI-thread confinement (EDT / FX Thread) | Immutable datoms on `dao.stream`, pure `(compile form props db capabilities cache-in)`, and decoupled peer cursors |
| Language-specific runtime lock-in (Dart/Java object hierarchies), **host closures, and inadmissible executable values** crossing `dao.stream` | `Yang` frontends compiling to canonical `yin.vm` `uAST` + data-addressed manifests (`datom.world.abi.md` §3). Admissible portable plain-data VM closures/continuations may cross under the custody rules; a manifest address is a reference, not execution authority, and a stream descriptor identifies reachability, not access authorization |
| High-level ergonomic containers (`:gui/border-pane`, `:gui/split-pane`) hardcoded into `yang.gui` core or Layer 1 Visual IR | Stage 1 pure macro-expansion `dao.stream` passes |
| GPU/pipeline/atlas state in Layer 1 Visual IR (`dao.postgraphics`) or UI/domain semantics in `dao.nao.wgpu` / `dao.stream.http.server` | Unchanged from `dao.postgraphics.v11.md` §2.2 and `yang.html.md` §2 |

---

## 4. Polyglot Interop Over `Yin.VM` + `Yang`

Because `dao.stream` is the sole ABI and `Yang` lowers every supported frontend into one canonical `uAST`, passes implemented in different languages compose over identical `[e a v t m]` datoms. This does **not** make every pure Yang stream transformer universally executable on `yin.vm`. Three implementation categories are distinguished:

| Category | Execution | Portable representation |
|---|---|---|
| **Admitted Yin pass** | `yin.vm` | Verified UAST / module address, manifest, and admitted continuation state |
| **Local pure compiler** | Explicitly installed local binding (e.g. `yang.stage`) | Manifest, revision, input/output data, and derivation |
| **Host realization terminal** | Explicitly local terminal | Effect requests, outcomes, capabilities, and lifecycle facts |

Only the admitted Yin pass is portable/migratable on `yin.vm`; local pure compiler bindings and host realization terminals remain supported within their invocation but do not migrate. This preserves the polyglot objective without creating a new FFI or assuming installed host implementations can migrate (`yang.preludes.md`, `yang.scheme.md`, `dao.postgraphics.v11.md` §2.1).

```clojure
;; Example: Stage 1 macro expander, Stage 2 semantic UI, and Stage 3 contributor
;; are connected strictly by dao.stream descriptors and pinned manifest hashes.
{:dao.star/pipeline
 {:app      {:lang :yang.python    :entry :hash/inventory-app}
  :expand   [{:lang :yang.clojure  :pass  :hash/desktop-containers-v1}]
  :style    {:lang :yang.clojure   :pass  :hash/theme-pseudoclass-v1}
  :layout   {:lang :yang.scheme    :pass  :hash/box-constraints-v2}
  :peers    [{:view :dao.postgraphics
              :contributors [{:slot :app/heatmap :lower :hash/heatmap-wgpu-v1}]}
             {:view :yang.html
              :contributors [{:slot :app/heatmap :lower :hash/heatmap-svg-v1}]}]}}
```

- **Zero cross-language FFI:** A Python app core, a Clojure macro expander, a Scheme layout solver, and a target-specific pixel/shader contributor compose over identical `[e a v t m]` datoms, each within its declared implementation category.
- **Deterministic replay & migration:** Every stage's state is explicit cursor + immutable cache/continuation data; migrating a Stage 0 app core under Mode 2 UCF does not require migrating Stage 3/4 terminal lowerers. Migration eligibility is limited to the admitted portable cut (§2.1); local compiler bindings, terminal arenas/attempts, and host-local leases are excluded and explicitly rebound.

---

## 5. Slice Plan & Falsifiable Acceptance Gates

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **star3-1** | Declarative input/focus policy upgrade in `dao.gui.event` (`:focus/consumes-keys`, focus-scoped `InputMap`/`ActionMap`, `:focus/cycle-root` modal trapping, `:event/intercept`) | (1) A focused `:gui/text-input` with `:focus/consumes-keys #{:arrows}` produces the intended caret/editing transition on `ArrowLeft`/`ArrowRight` with **no navigation transition or focus movement** (behavioral claim, not coupled to a specific navigation function); (2) `Tab` / `Shift-Tab` inside an active `:focus/trap? true` modal never escapes to background nodes, nested traps push/dismiss deterministically, and dismissal restores `:focus/restore-id` (or a deterministic in-scope fallback when the restore target is absent); (3) `:event/intercept` blocks descendant and `:gui/foreign-surface` hits deterministically, including active captures when a modal appears, disabled ancestors, and foreign attachment generations, with zero callbacks; (4) all of the above replay identically across **CLJ, CLJS, CLJD, and Jolt**, with HTML parity per `yang.html.md`. |
| **star3-2** | `dao.gui.text` edit coalescing & `DocumentFilter`, `dao.gui.layout` $O(\log N)$ variable-height cache & content-bias/baseline pass | (1) Typing a word coalesces into one semantic `:undo-stack` entry while paste/newline/selection-change/cut/deletion-direction/focus-loss create distinct boundaries, and a numeric `DocumentFilter` rejects non-digits pre-commit; (2) a 100,000-row variable-height `:gui/table` achieves logarithmic lookup/update **after explicit index construction** and work proportional to the visible window, meeting a pinned `< 1 ms` per-tick target only under a declared benchmark environment (runtime/build mode, reference hardware, cold vs warmed index, dataset characteristics, visible row count + overscan, measurement/rendering costs included, percentile + iteration count, update/invalidation complexity) — no $O(N)$ `reductions` per frame; (3) wrapped `:gui/rich-text` inside `:gui/row`/`:gui/grid` resolves height in one constrained pass and aligns baselines across mixed font sizes; IME, undo boundaries, variable-height replacement, and cold/warm behavior are exercised. |
| **star3-3** | Stage 1 UI macro-expansion pass (`:gui/border-pane`, `:gui/split-pane`, `:gui/tab-pane`, `:managed?`/`:visible?`) + declarative pseudo-class style pass + canonical `ListSelectionModel` / `TableColumnModel` | Pure `dao.stream` expansion lowers desktop shell forms into canonical `dao.gui` primitives with **zero compiler-kernel changes scoped to syntactic container expansions** over already-admitted semantics (genuinely new semantic metadata/behavioral models take explicitly admitted semantic-layer contracts, not kernel edits); resolved style intent compares identically under equal semantic state across `dao.postgraphics` World and `yang.html` CSS; application-level selection and column state survive reorder, row identity is stable independent of visible row index, and hidden/unmanaged nodes have defined layout/hit/focus/accessibility behavior; selection and column sort state operate identically across Peer View A, Peer View B, and **agent intents admitted through the same serialized application admission gate** (never direct canonical-state mutation). |
| **star3-4** | Downstream pixel/shader contributor contract (`:gui/surface` semantic slot → `yang.postgraphics.*` UAST shader & sealed `[field-id tick]` pixel buffer + `yang.html` fallback) | (1) Negative-contract audit confirms zero pixel/shader/WGSL fields admitted in `dao.gui`; (2) a `:gui/surface` slot bound to an admitted Yin UAST pixel definition renders within the declared `dao.postgraphics.v11.md` §9 SDR parity tier for its fixture on `dao.nao.wgpu` **and independently** on `yang.postgraphics.software`, with separate verified semantic/lowering manifests and authoritative sealed revisions; (3) a sealed `[field-id tick]` pixel buffer updates via single-owner assembly with exact `:local-position` → texel hit mapping under declared parameters (logical dimensions, pixel dimensions, origin convention, DPI/scaling, crop/fit, boundary inclusion, nearest/linear sampling, degenerate transforms, and the revision associated with the presented geometry), while `yang.html` renders its declarative fallback/dual-attach slot without error. |
| **star3-5** | Polyglot `Yang` pipeline proof (non-Clojure Stage 0 app core + composable `Yang` UI passes + dual-attached `dao.postgraphics` & `yang.html` peers) | Absorbs the substantive `html-3` requirements (`yang.html.md`): a supported non-Clojure `Yang` frontend app core runs on `yin.vm` with at least one independently authored, admitted UI pipeline pass, one shared semantic UI stream, a genuine graphical terminal and a genuine HTML/Datastar terminal; input from both peers racing on the same occurrence yields exactly one accepted successor, stale replay from either peer does not re-advance, live HTML patching preserves an attached GPU slot, and a Mode 2 handoff under exclusive custody completes with both observers remaining attached (including a delayed old-holder proposal and an input arriving during transfer); recovery from refusal, unavailable dependencies, and control-channel loss is demonstrated. Equivalent accepted semantic histories are the target; different presentation rates and peer-local transient states remain permissible. |