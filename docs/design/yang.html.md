# Design: yang.html — HTML/DOM Peer View Compiler of dao.gui

Status: **design / proposed** (2026-12-21).

> **`dao.star.v3` alignment (Phase A reconciliation, 2026-12-27):** [`dao.star.v3.md`](./dao.star.v3.md) is the definitive application-architecture spec. `yang.html` remains Peer View B and aligns to it: shared theme/pseudo-class style intent is lowered **exclusively by `yang.html`** into validated CSS (§3.1, preserving the four-boundary escaping); declarative focus-trap / cycle-root / restore-id policies mirror `dao.gui.event.v2.md` §8 (still forbidding negative HTML `tabindex`); and `:gui/surface` receives declarative fallback / dual-attach slot handling alongside `:gui/viewport-3d` / `:gui/foreign-surface`.

Supersedes the HTML/Datastar web-terminal framing previously housed in [`dao.star.md`](./dao.star.md). Published architectural context: [`daostar-unified-app-development.blog`](../../public/chp/blog/daostar-unified-app-development.blog).

Authorities, in precedence order:
1. [`datom.world.md`](./datom.world.md) & [`datom.world.abi.md`](./datom.world.abi.md) — Axioms 1 & 2 (*everything is a stream*; *interpretation creates semantics*), derive-don't-persist, no hidden mutable state, custody at stream boundaries.
2. [`dao.gui.md`](./dao.gui.md), [`dao.gui.v2.md`](./dao.gui.v2.md), [`dao.gui.event.md`](./dao.gui.event.md) & [`dao.gui.event.v2.md`](./dao.gui.event.v2.md) — canonical semantic UI datoms, separated `:gui/id` vs `:node-id`, layout constraints, `:a11y/*` / `:focus/*` metadata, and normalized semantic input/action events.
3. [`dao.stream.http.md`](./dao.stream.http.md) & [`dao.stream.http.server.md`](./dao.stream.http.server.md) — portable RFC 9110/9112 HTTP/1.1 & SSE stream substrate (`dao.stream.http.wire` + thin raw-TCP host edges).
4. [`dao.lease.md`](./dao.lease.md) & [`dao.star.md`](./dao.star.md) — exchange and lineage liveness, complete-history session facts (`:dao.star/*`), and Mode 1 routing/custody invariants.
5. [`dao.postgraphics.v11.md`](./dao.postgraphics.v11.md) — sibling peer view (`dao.postgraphics` → `yang.postgraphics.*` → `dao.nao.wgpu`), defining the parallel peer-view / stream-substrate boundary.

## 1. Position in the Unified `dao.star` Architecture

Under the unified `dao.star` architecture, a single terminal-agnostic application core (`yin.vm` continuations + immutable domain datoms) projects UI state into semantic **`dao.gui`** datoms on `dao.stream` and consumes normalized semantic input/action events from `dao.stream`.

`yang.html` is **Peer View B** of `dao.gui`, sitting in exact architectural symmetry with **`dao.postgraphics`** (Peer View A):

| Layer | Peer View A (GPU & Spatial) | Peer View B (Open Web & DOM) |
|---|---|---|
| **App Core (Write Once)** | `dao.star` (`yin.vm` + domain datoms → `dao.gui` on `dao.stream`) | Same `dao.star` (`dao.gui` on `dao.stream`) |
| **Peer View / Compiler** | `dao.postgraphics` (visual IR) → `yang.postgraphics.*` | **`yang.html`** (semantic HTML5 + Datastar SSE compiler & event normalizer) |
| **Stream Substrate** | `dao.nao.wgpu` (WGPU exposed as a `dao.stream` + custodian) | `dao.stream.http.server` (`dao.stream.http.wire` + thin TCP host edge) |
| **Dumb Rendering Terminal** | Thin `wgpu` / `navigator.gpu` / Canvas host | Browser DOM + `datastar.js` |

Because `dao.stream` supports multiple independent cursors without destructive reads, a live `dao.star` application can attach `yang.html`, `dao.postgraphics`, or **both simultaneously** (for example, `yang.html` serving the page shell, forms, and accessible chrome while an attached `dao.postgraphics` peer renders a 60–120 Hz vector map or 3D scene into a composition-bound `dao.nao.wgpu` surface).

### Why `yang.html` Exists in a Post-SEO `dao.space` World

In a `datom.world` network where agents query `dao.space` directly with Datalog, traditional SEO is obsolete: crawling HTML to reverse-engineer structured meaning is a symptom of the legacy web publishing presentation instead of truth. `yang.html` exists as a peer view for three concrete reasons:

1. **Zero-extra-code legacy-web bridge:** Public storefronts, blogs, and docs remain discoverable by legacy HTTP search crawlers without writing a separate web app.
2. **Kilobyte first paint & universal fallback:** Every browser renders HTML and SSE immediately, including low-end phones and locked-down environments without WebGPU.
3. **Native DOM ergonomics:** Screen readers, ARIA landmarks, mobile virtual keyboards, IME composition (Vietnamese, CJK), browser find, copy/paste, and password/address autofill come free from the browser DOM.

## 2. Negative Contract (Strict Layer Boundaries)

Mirroring `dao.postgraphics.v11.md` §2.2, `yang.html` enforces a strict negative contract:

- **No application state or business logic:** `yang.html` never executes domain rules, never stores canonical app state, and never mutates `dao.db`. The projected HTML/SSE is strictly a pure derivation of the observed `dao.gui` state.
- **No sockets, TCP, or HTTP wire parsing:** `yang.html` never opens sockets, never parses RFC 9112 bytes, and never wraps Ring-style middleware. All HTTP/1.1 framing, backpressure, and close detection belong strictly to `dao.stream.http.server` / `dao.stream.http.wire`.
- **No GPU or `dao.postgraphics` dependency:** `yang.html` has zero direct or transitive dependency on `dao.postgraphics`, `yang.postgraphics.*`, or `dao.nao.wgpu`. It is pure, portable `.cljc` runnable on JVM, JS (Node), Dart, and Jolt.
- **No client authority:** Datastar signals arriving over HTTP are unverified client claims, never application state and never authority.
- **No callbacks or implicit control flow:** Every ingress HTTP request is a deposit on `dao.stream`, every HTML/SSE reply is an effect appended to egress, and every wait is a `blocked` cursor read.

## 3. Dual-Stream Compiler Contract

`yang.html` is composed of two pure `.cljc` transformations wired over `dao.stream`:

```
dao.star app core (yin.vm)
   | dao.gui UI datoms                    ^ canonical dao.gui.event ops
   v                                      |
[ dao.stream ]                            |
   | (independent cursor)                 |
   v                                      |
+-----------------------------------------------------------------------+
|  yang.html (Portable .cljc Peer View Compiler)                        |
|  - Outbound: dao.gui datoms -> semantic HTML5 / Datastar SSE patches  |
|  - Inbound:  :http/request + signals -> dao.gui.event reducer/actions |
|  - Session:  :dao.star/* facts, lineage routing & dao.lease liveness  |
+-----------------------------------------------------------------------+
   | :http/head, :http/chunk, :http/end   ^ :http/request, :http/ended, :http/closed
   v                                      |
[ dao.stream.http.server (dao.stream.http.wire + thin TCP host edge) ]
   | HTTP/1.1 + SSE                       ^ HTTP GET / POST / DELETE
   v                                      |
Browser DOM + datastar.js (dumb HTML rendering terminal)
```

### 3.1 Outbound: Pure `dao.gui` → Semantic HTML5 & SSE Lowering

`yang.html/render` is a pure function:

```clojure
(render gui-tree session-ctx)
;; =>
{:html        "<div id=\"...\">...</div>"   ; deterministic semantic HTML5 fragment
 :signals     {...}                         ; optional Datastar signal patch map
 :diagnostics [diagnostic-map ...]}         ; total diagnostics (never throws on unsupported nodes)
```

#### Canonical Lowering Table (`dao.gui` + `dao.gui.v2`)

| `dao.gui` Primitive / Constraint / Metadata | `yang.html` Semantic HTML5 + CSS Lowering |
|---|---|
| `:gui/row`, `:gui/column` | `<div class="dg-row\|dg-col">` with CSS Flexbox (`gap`, `justify-content`, `align-items`, child `flex: grow shrink basis`). |
| `:gui/wrap` | Flex container with `flex-wrap: wrap` and `gap`. |
| `:gui/grid` | CSS Grid container (`grid-template-columns/rows` mapped from `:px`, `:fr`, `:auto`, `[:minmax a b]`). |
| `:gui/stack` | `position: relative` container; anchored children use alignment classes and `:z-index`. |
| `:gui/overlay` | Positioned overlay layer preserving explicit `:op/precedence` stacking order (deterministic `z-index` derived from `:op/precedence` above `:flow` content, with optional anchor/backdrop positioning). |
| Box constraints & sizing (`:min-width`, `:max-width`, `:min-height`, `:max-height`, `:padding [t r b l]`, `:aspect-ratio`, intrinsic sizing) | Lowered deterministically to validated CSS `min-width`/`max-width`/`min-height`/`max-height` (omitting `max-*` when `:unbounded`), `padding: <t>px <r>px <b>px <l>px`, `aspect-ratio`, and intrinsic `width`/`height` (`fit-content` / `min-content` / `max-content`). |
| `:gui/rich-text`, text spans | `<p>`, `<span>`, `<h1>`–`<h6>` (when `:a11y/role :heading`), inline typography tokens (`font-weight`, `font-style`, `color`, `text-decoration`). |
| `:gui/image` | `<img src="..." alt="...">` with allowlisted URL scheme, explicit sizing/`object-fit` derived from box constraints and `:aspect-ratio`, and intrinsic dimensions when provided. |
| `:gui/toggle` | `<button type="button" role="switch" aria-checked="true\|false">` (or semantic `<input type="checkbox">` when labeled), reading boolean state from `:gui/id` and dispatching activation by `:node-id`. |
| Interactive triggers (`:on-tap`, `:a11y/role :button` / `:link`) | `<button type="button">` or `<a href="...">` (allowlisted scheme), wired using the shipped Datastar client syntax: fixed expression shape `data-on:click="@post(el.dataset.daoAction)"` with `data-dao-action="/k/<pct-occurrence>?action=<pct-node-id>"`. |
| `:gui/text-input`, `:gui/text-area` | Native `<input>` / `<textarea>` preserving native browser IME, autofill, and clipboard; emits distinct focus, IME preedit (`compositionupdate`), single canonical commit (non-aborted `compositionend` or explicit non-IME commit), and preedit cancellation (focus loss, reset, input loss, or aborted composition) observations keyed by `:node-id` and `:focus-id` (see §3.2). |
| `:gui/scroll` | Native CSS scroll container (`overflow-x/y: auto`) reporting viewport offset updates keyed to `:gui/id` scroll state and wheel observations routed by `:node-id`. |
| `:gui/list`, `:gui/table` | Semantic `<ul>`/`<ol>` or `<table>` (`<thead>`, `<tbody>`, `<tr>`, `<td>`); virtualized lists/tables follow the visible-plus-overscan contract below. |
| `:a11y/*` & `:focus/*` | Native HTML elements + `role`, `aria-label`, `aria-valuenow`/`aria-valuetext` (`:a11y/value`), state attributes (`aria-disabled`, `aria-checked`, `aria-expanded`, `aria-selected`, `aria-pressed` from `:a11y/states`), action bindings (`:a11y/actions`), and deterministic scoped focus traversal (see below). |
| `:gui/viewport-3d`, `:gui/diegetic-3d`, `:gui/world-anchor`, `:gui/foreign-surface` | **Honest degradation & dual-attach slot:** emits a `:yang.html/unsupported-gpu-node` diagnostic and renders a stable slot container `<div id="dao-slot-<key>" data-dao-slot="<node-id>" data-ignore-morph>` containing a declarative fallback (poster/raster/summary). When a **`dao.postgraphics`** peer is attached, the host composition binds that slot to a `dao.nao.wgpu` surface; subsequent HTML patches preserve the live mounted slot, while the fallback renders when the `dao.postgraphics` peer is absent. |
| `:gui/surface` (semantic contributor slot) | **Contributor-aware lowering, not automatic GPU refusal:** a supported HTML contributor performs its declared semantic lowering (`<canvas>`, `<svg>`, an accessible summary table) with **no** `:yang.html/unsupported-gpu-node` diagnostic; a mounted graphical interpretation uses the stable dual-attach `data-dao-slot` (`data-ignore-morph`) bound by the host composition when a `dao.postgraphics` peer is attached; only an *unsupported required graphical realization* emits the appropriate diagnostic and an approved fallback. `:gui/surface` is distinct from `:gui/foreign-surface` / `:view/surface`; escaping and attachment-ownership rules are unchanged (`dao.star.v3.md` §2.4). |

#### Shared Theme & Pseudo-Class Style Intent (`dao.star.v3` alignment)

Under `dao.star.v3.md` §2.4, theme definitions and semantic state resolve through a **shared pure-data cascade and pseudo-class precedence** (`:hover`, `:focused`, `:pressed`, `:disabled`, `:invalid`) into *resolved style intent*. `yang.html` is the **exclusive** lowerer of that intent into validated CSS (including native CSS pseudo-classes such as `:hover`); the graphical peer lowers the same intent to visual tokens, and `dao.gui` itself constructs no CSS. A browser-native `:hover` may be derived from browser interaction without routing every hover through Stage 0. All emitted CSS remains subject to the four-boundary escaping/validation below (in particular the validated-CSS-token boundary), and the resolved cascade is an evictable derivation, never a second authoritative style store.

#### Identity, Virtualization & Custody Rules

- **Rendered identity vs. widget state (`dao.gui.md`):** Rendered DOM element keys and event dispatch targets are keyed strictly by **`:node-id`**; for virtualized rows the interaction target is a **stable logical row identity** (an application-supplied row id or equivalent stable semantic node identity), *not* the positional row index (`[list-node-id row-index]` is retired as an identity key). Row index remains a positional input for virtualization, measurement, and ordering only; index-derived identity is permissible only when the declared dataset semantics guarantee the index itself is stable identity. Retained widget state (scroll offset, toggle value, text editing state) is keyed strictly by **`:gui/id`**. Two distinct interaction targets with different `:node-id`s may share one `:gui/id` without colliding in the DOM or conflating dispatch identity. This preserves `dao.star.v3.md`'s requirement that row identity is stable independent of visible row index: after a sort/reorder, selection, focus, editing state, and action attribution remain attached to the original logical row, not to whichever row now occupies its former index.
- **Virtualized `:gui/list` and `:gui/table` (`dao.gui.v2.md` §3.2):** Virtualized views accept `:item-count`, `:item-extent` (fixed height or pure `(estimate-extent i)`), `:viewport-offset` (from `:gui/id` scroll state), `:overscan` (default `2`), and `:render-item`. `yang.html/render` evaluates `:render-item` **only for `[first-visible - overscan .. last-visible + overscan]`**, maintains the total scroll-content extent (via top/bottom spacer extents), and preserves scroll anchor stability when variable-height items measure differently from initial estimates across DOM patches.
- **Closure custody (`datom.world.abi.md` §3 / `dao.gui.v2.md` §3.2):** `:render-item` and `:estimate-extent` closures are strictly local to the `yang.html/render` invocation and never cross `dao.stream` boundaries. Portable or migratable lists use data-driven component identifiers or `yin.vm` continuations.

#### Scoped Focus Traversal & Restoration (`dao.gui.event.v2.md` §6.2)

Mapping `:focus/order` directly to HTML `tabindex` is **forbidden**, because `:focus/order` admits negative safe integers (`-(2^53 - 1)`..`2^53 - 1`), ties, and `nil`, whereas negative HTML `tabindex` removes elements from Tab traversal. Instead:

- Within each active `:focus/scope`, `yang.html` computes the exact `dao.gui.event.v2.md` §6.2 total order: non-`nil` integer `:focus/order` values ascending first (including negative integers), followed by `nil` orders, with ties broken by canonical `pr-str` of `:node-id`.
- Focusable elements render with `tabindex="0"` (or native focusability) plus `data-dao-node` and `data-dao-focus-scope` metadata; forward/reverse `Tab` / `Shift+Tab` traversal within the active scope follows the computed total order.
- Active `:focus-id` is restored across DOM patches so SSE morphing never drops focus or skips negative, tied, or absent `:focus/order` nodes.
- **Declarative focus/interception parity (`dao.star.v3.md` §2.3 / `dao.gui.event.v2.md` §8):** `yang.html` honors `:focus/consumes-keys`, `:focus/cycle-root`, `:focus/trap?`, `:focus/default?`, `:focus/restore-id`, and `:event/intercept` with the same deterministic 8-step evaluation order, nested-modal push/dismissal/fallback rules, and active-capture behavior as the graphical peer. Trapped scopes restrict Tab to the active cycle; dismissal restores `:focus/restore-id` or a deterministic in-scope fallback. This parity **still forbids** mapping negative `:focus/order` to negative HTML `tabindex` — trapped/cycled traversal is realized through the computed total order and scope metadata, not negative `tabindex`.

#### Context-Aware Escaping, Validation & Multiline SSE Framing

HTML escaping alone is insufficient across nested expression, URL, style, and SSE contexts. `yang.html` enforces four separate context boundaries:

1. **Fixed Datastar expressions:** Action attributes (`data-on:click`, etc.) use fixed, static expression shapes that read data from `data-*` attributes (e.g., `data-on:click="@post(el.dataset.daoAction)"`). Dynamic application strings are **never** interpolated into Datastar/JS expression text.
2. **URL component encoding & scheme allowlist:** Dynamic URL segments and query parameters (`<occurrence>`, `<node-id>`) are RFC 3986 percent-encoded before HTML-attribute escaping. Navigation/media URLs (`href`, `src`) are validated against an explicit scheme allowlist (`http:`, `https:`, and relative `/` paths); disallowed schemes (such as `javascript:`, `vbscript:`, or `data:` navigation) are stripped and emit `:yang.html/disallowed-url-scheme`.
3. **Validated CSS style tokens:** Inline style declarations are emitted only from typed, validated `dao.gui` tokens (numeric dimensions, validated color literals, enumerated layout keywords). Raw strings containing CSS syntax breakers (`;`, `{`, `}`, `url(`, `expression(`) are rejected with `:yang.html/invalid-style-value`. Raw unescaped HTML injection is forbidden everywhere in the lowering path.
4. **Multiline SSE framing (`dao.stream.http.md:99–107`):** `:http/head` (`Content-Type: text/event-stream`, `Cache-Control: no-cache`) is emitted **exactly once** when opening an SSE exchange (a second `:http/head` on an open exchange closes it per `dao.stream.http.md`). Every subsequent projected update on that exchange is sent strictly as `:http/chunk` payload(s) carrying the explicit Datastar event name: `event: datastar-patch-elements\n` followed by one `data: elements <line>\n` line per source line (splitting on `\r\n`, `\r`, and `\n`) before the terminating blank line (`\n\n`). Signal patches emit `event: datastar-patch-signals\ndata: signals <single-line-json>\n\n`.

### 3.2 Inbound: HTTP Request → Canonical `dao.gui.event` Normalization

When a user interacts with the DOM, Datastar sends a standard HTTP request carrying the occurrence token and signals (`datastar` query parameter on `GET`/`DELETE`, JSON body otherwise).

`yang.html` decodes signals via one pure projection `(decode-signals http-req)` (never mutating the ingress tuple and never treating signals as authority) and projects browser observations into the canonical `dao.gui.event` reducer / application-action vocabulary (`dao.gui.event.md` & `dao.gui.event.v2.md`):

- **Activation (`:on-tap` / button / link / toggle):** Emits the canonical recognized tap gesture envelope `{:event/kind :gesture :gesture/kind :tap :phase :recognized :node-id <id> :payload {:count 1 :contacts 1 :duration-us <us>}}` (dispatched via `:dispatch/kind :dao.gui.event/subscriber` or the shared application-action projection — never a bespoke `{:event/kind :tap}` shape).
- **Wheel (`src/cljc/dao/gui/event/pointer.cljc`):** Emits the implemented top-level wheel envelope `{:event/kind :wheel :phase <phase> :generation-id <g> :frame-id <f> :coordinate-space-id <cs> :input-seq <seq> :time-us <us> :position {:x <n> :y <n>} :delta {:x <n> :y <n>} :delta/unit <:pixel|:line|:page> :modifiers #{...} :node-id <target-node-id> :target-path [<node-id> ...]}` (with optional `:local-position`), preserving innermost scroll-capable target selection via `:scroll/can-scroll` metadata and dispatching through `:dispatch/kind :dao.gui.event/subscriber`.
- **Focus changes:** Emits explicit focus-change observations updating the reducer's active `:focus-id` and `:focus/scope` before any subsequent keyboard or text event is processed.
- **Text & IME (`dao.gui.event.v2.md`, `keyboard.cljc`, `event.cljc`):** Distinguishes three separate lifecycle outcomes rather than collapsing `input`/`change`/`submit`:
  1. `:ime-preedit` — live composition preedit (`compositionupdate`), updating only transient `:preedit` state without committing.
  2. `:text-commit` — single canonical commit on non-aborted `compositionend` (with committed text) or explicit non-IME commit, preventing duplicate commits across `input`/`change`/`submit`. A `compositionend` corresponding to an aborted/empty composition never synthesizes a `:text-commit`.
  3. `:event/phase :cancel` — preedit cancellation driven by observable composition and focus/terminal lifecycle transitions: focus loss or focus change (`blur`, `:focus/clear`, `:focus/set`, `:dao.terminal/focus-lost`), terminal `:dao.terminal/reset`, `:dao.terminal/input-loss`, keyboard `:input-sequence-gap`, `:dao.gui.event/teardown`, or aborted composition — clearing transient preedit with zero synthesized commits.
  All text events route through the reducer's active `:focus-id`; an observation whose target `:focus-id` does not match the active `:focus-id` emits `:dao.gui.event/focus-mismatch` and is dropped without mutating text state.
- **Keyboard:** Emits canonical `:keyboard` events routed to the active `:focus-id` / `:focus/scope`.

The `dao.star` application core sees the exact same canonical event vocabulary whether the user clicked a native `<button>` in `yang.html` or tapped a GPU-rendered button in `dao.postgraphics`.

## 4. Sessions, Lineages, Routing & Liveness

`yang.html` inherits and preserves all owner- and architect-ratified Mode 1 HTTP/SSE session semantics originally proven in `dao.star.md`, including exact wire/fact compatibility with existing `dao.star` readers.

### 4.1 Lineages, `:dao.star/*` Facts & Custody

A **lineage** is one browser session's chain of occurrences: a root and every successor produced by consuming an input. **The token is the unguessable occurrence id**; the lineage's identity is its root id. Every projected HTML/SSE view embeds the current occurrence id in its action URLs.

To remain 100% compatible with existing `facts.cljc` folds, lease attribution, and Mode 2 export replay, `yang.html` **retains the implemented `:dao.star/*` fact, lease-subject, and attribution keys verbatim**:

```clojure
{:dao.star/lineage S :dao.star/occurrence S}                            ; root
{:dao.star/lineage S :dao.star/occurrence O2 :dao.star/predecessor O1}  ; consumption
{:dao.star/lineage S :dao.star/ended :halted}                           ; program finished
```

The session driver appends one immutable fact per transition to the **session-facts** medium (`:dao.stream/ok` required before projecting any UI carrying the new id).

Normative routing and custody prerequisites carried forward from `dao.star.md:60–64`:

1. **Complete-history & co-location prerequisite:** The router and driver operate in the co-located deployment profile with direct handles to a **complete-history** (non-evicting) session-facts medium and lineage-lease medium. Draining an evicting medium to `blocked` does not prove an old token was never issued.
2. **Direct-handle drain before classification:** The router materializes `occurrence → lineage → current` purely from the session-facts medium and lineage-lease `:lapsed` records (never from private hidden tables). On every pass, the router reads ingress first, drains its direct session-facts and lineage-lease cursors to `blocked`, and only then classifies requests — guaranteeing a just-published token is never misclassified as unknown.
3. **Ingress-position order & serialized consumption:** Requests are processed in ingress-position order, and consumption per lineage is serialized so one consumed input produces **at most one successor occurrence** (`O → O'`).
4. **Mode 1 driver occurrence recheck (`src/cljc/dao/star/driver.cljc:461–469`):** When two requests are classified as `current` for the same public occurrence `O` before either is consumed, the Mode 1 driver compares the routed public token `O` against its serialized `[:latest :occurrence]` at consumption time: the first request advances `O → O'` (updating `[:latest :occurrence]` after `:dao.stream/ok` fact append), and the second sees `O ≠ [:latest :occurrence]` and falls through to `stale` (re-projecting `O'` without running the continuation). Ordinary Mode 1 sessions have no custody occurrence `K`; `:dao.star/custody-occurrence` (`K`) is reserved strictly for Mode 2 export and arbitration (`dao.star.mode2.md`).
5. **Fenced-writer limit on exactly-once effects:** Occurrence serialization guarantees at-most-once continuation advancement per token, but external side effects remain bounded by the fenced-writer limit (exactly-once external effects across crash/restart boundaries require downstream fencing or idempotency).

### 4.2 Request Classification Table

The `dao.stream.http` boundary reads neither path nor token; the `yang.html` router classifies by path:

| Path | Kind | Semantics |
|---|---|---|
| `/` (no token) | `begin` | Starts a fresh lineage and returns a complete `text/html` document embedding `datastar.js`, initial semantic HTML carrying the root occurrence id, and `data-init="@get('/s/<token>')"`. |
| `/s/<token>` | `subscribe` | Opens the session's long-lived `text/event-stream` exchange. Consumes nothing and advances nothing; streams the current occurrence's projection and all subsequent patches. Reconnecting with any token of a live lineage resolves to the current occurrence. |
| `/k/<token>` (current) | `input` | Consumed one-shot by the current occurrence (subject to driver custody recheck), advancing `O → O'`. Reply goes to the input exchange; patches broadcast to open subscription exchanges of the lineage. |
| `/k/<token>` (consumed) | `stale` | Runs nothing (double-click, retry, back button, second tab). Re-projects the current occurrence and appends `:http/end`. |
| `/s/<token>` (ended/unknown) | `stale-subscribe` | Starts **no** lineage, consumes nothing, and renews **no** exchange or lineage lease. Answered strictly as `Content-Type: text/event-stream` with a recovery event (reload/link to `/`) followed by `:http/end` — never with `/`'s full HTML document (preventing infinite SSE client retry loops). |
| `/k/<token>` (ended/unknown) | `begin` | Treated as `/` (fresh lineage), judged only after draining direct complete-history session-facts and lease cursors. |

### 4.3 Liveness & Gap Recovery (`dao.lease`, normative from `dao.star.md:104–110`)

Two separate leased resources govern liveness without adding wall-clock timers to application continuations:

1. **Open HTTP exchange lease:**
   - Granted unsolicited by the boundary-side exchange judge on each `:http/request` with a mandatory `:dao.lease/max` cap on SSE subscriptions.
   - Responders renew open subscriptions at under half the lease duration on their own tick stream and emit periodic SSE comment keep-alives to stay under proxy/NAT timeouts.
   - **Router failed-forward loss (`dao.star.md:106`, `src/cljc/dao/star/router.cljc:84–110`):** If the router's `append!` of a routed request or terminal event to a session medium (or begin medium) returns a non-`:dao.stream/ok` outcome, the router treats it as silent loss and does not record the route; the exchange lapses by silence so the client retries or reconnects.
   - **Egress-failure rule:** Separately, if appending a response or patch to egress fails on an open exchange, the driver drops that held exchange and stops renewing so the client cleanly reconnects.
   - **Observed `:lapsed`:** When the driver observes `:lapsed` on a held exchange, it immediately drops the exchange and stops writing or renewing it.
   - **Ingress `gap` two-way reconciliation:** On ingress `gap`, the exchange judge reconciles **both directions** against the boundary's live open-exchange inventory: (a) **granting a fresh lease to every unleased open exchange** present in inventory, and (b) **recording `:lapsed` with cause `:policy`** for every leased exchange absent from inventory.
   - **Driver `gap`:** On **any** observed gap on a medium the driver reads (session medium, begin medium, view medium, or exchange/lineage lease cursor), the driver forgets all held subscriptions for the affected session(s) and stops renewing so leases lapse by silence and clients cleanly reconnect.
2. **Lineage lease (subject keyed by `:dao.star/lineage`):**
   - Granted when a lineage begins (duration = idle allowance, optional `:dao.lease/max`), renewed on consumed inputs and while a subscription is open, and released on halt or lapsed on silence.
   - **Grant observation & bound enforcement:** The driver **must observe its lineage grant before consuming any input or projecting any view** for that lineage, and **must stop consuming inputs and stop projecting views past its observed lease bound**.
   - **Retirement & late renewal:** Reclaim retires the parked runnable record while keeping `:dao.star/*` history and lease records intact; any late renewal arriving after retirement is ignored/rejected and never revives the retired lineage.

### 4.4 Compatibility with Mobile Continuations (`dao.star` Mode 2)

Mobile `yin.vm` continuation handoff via UCF (`dao.star.mode2.md`) is an **execution-placement capability of `dao.star`**, not a DOM rendering concern. When a `dao.star` composition enables Mode 2 alongside `yang.html`, it preserves the implemented Mode 2 Slices 0–2 transport contract verbatim:

- Handoff notices travel on a separate SSE exchange (distinct from Datastar's UI patch stream).
- Gated content-pair authorization and canonical CBOR UCF bodies travel by content address over the existing `dao.stream.ws` and `dao.stream.remote` adapters (`dao.star.mode2.md`).
- Future server-side HTTP upgrade integration (e.g., `dao.stream.http.upgrade`) is an optional transport evolution outside the ratified Mode 2 Slices 0–2 contract; Mode 2 compatibility remains verifiable with the existing `dao.stream.ws` / `dao.stream.remote` adapters.

## 5. Bidirectional Interop (Optional): Scoped HTML-Document Projector (`yang.html.projector`)

Keeping `yang.html` and `dao.postgraphics` as peer views over `dao.gui` enables an optional reverse bridge without embedding a 150 MB Chromium WebView in native or VR terminals:

- **`yang.html.projector`** is an **optional** pure `.cljc` compiler that parses a tightly scoped subset of semantic HTML (headings, paragraphs, inline emphasis/code, flow and flex layout, links, lists, tables, images, and basic forms — explicitly excluding CSS quirks mode and arbitrary DOM JavaScript) directly into `dao.gui` datoms, emitting deterministic `:yang.html.projector/unsupported-feature` diagnostics for out-of-scope constructs.
- Those `dao.gui` datoms project straight into `dao.postgraphics` → `yang.postgraphics.wgpu` → `dao.nao.wgpu`, giving desktop, mobile, and VR terminals a native reader for blogs, documentation, emails, and `yang.html` pages with zero WebView bloat.

## 6. Design Invariants

1. **Single source of truth (`dao.gui`):** `yang.html` introduces no separate UI authoring DSL; the exact same `dao.gui` datoms drive `yang.html` and `dao.postgraphics`.
2. **Strict substrate separation:** `yang.html` is a peer view; `dao.stream.http.server` is its stream substrate (mirroring `dao.postgraphics` over `dao.nao.wgpu`).
3. **Wire & fact compatibility:** Session facts and lineage lease subjects retain `:dao.star/*` keys verbatim so existing `facts.cljc`, lease, and Mode 2 readers replay without divergence.
4. **Zero hidden state & zero callbacks:** Router indices, open subscriptions, and HTML projections are pure derivations of explicit complete-history stream cursors.
5. **Total, deterministic, context-safe lowering:** Every normative `dao.gui` primitive and constraint produces deterministic, context-escaped HTML5/SSE and explicit diagnostics for unsupported nodes or disallowed inputs.
6. **Cross-host portability:** `yang.html` runs identically on JVM, Node.js, Dart, and Jolt over `dao.stream.http.server`.

## 7. Slice Plan & Falsifiable Acceptance Gates

### Core Gates (`html-1` – `html-3`)

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **html-1** | Pure `dao.gui` → semantic HTML5/ARIA + Datastar SSE compiler (`yang.html/render` in `src/cljc/yang/html/`) | Across CLJ, CLJS, Dart, and Jolt: (1) all normative `dao.gui` + `dao.gui.v2` primitives and constraints — including `:gui/toggle` state, `:gui/image` sizing, `:gui/overlay` `:op/precedence` stacking, `:min/max-*`, `:padding`, `:aspect-ratio`, and intrinsic sizing — lower deterministically; (2) two distinct `:node-id` targets sharing one `:gui/id` widget state render and dispatch without collision, and a variable-height virtualized `:gui/table` evaluates only `[first-visible - overscan .. last-visible + overscan]` while preserving total extent and scroll anchor across a patch, and a reorder/sort fixture confirms selection, focus, editing state, and action attribution remain attached to the original stable logical row identity (not the row now occupying its former index); (3) scoped forward/reverse Tab traversal with tied, negative, and `nil` `:focus/order` values + focus restoration across a patch + `:a11y/value`, `:a11y/states`, `:a11y/actions` pass; (4) round-trip escaping/framing tests pass for quotes, reserved URL chars, multiline `\n`/`\r\n` SSE payloads, disallowed `javascript:` schemes, and invalid style values; (5) GPU-only nodes emit `:yang.html/unsupported-gpu-node` + stable `data-dao-slot` fallback without throwing. |
| **html-2** | Session/lineage router, Datastar signal decoder, canonical `dao.gui.event` bridge, and `dao.lease` liveness over `dao.stream.http.server` | (1) Compatibility replay: root, successor, Mode 2 export, and `:lapsed` records written by `yang.html` replay cleanly through existing `:dao.star/*` facts and lease readers; (2) End-to-end click & SSE multi-patch: one real `data-on:click` interaction from the `/` begin document completes HTTP request → successor publication → DOM patch, and two consecutive multiline `event: datastar-patch-elements` patches over one open subscription (one `:http/head` followed by `:http/chunk`s) succeed with the shipped Datastar client; (3) Event trace parity: complete normalized dispatch traces for activation (`:gesture/:tap`), top-level `:wheel` (with innermost `:scroll/can-scroll` target selection), focus change, `:ime-preedit`, `:text-commit`, cancelled composition via focus loss / reset / input loss / aborted composition with zero synthesized commits, and stale-focus rejection (`:dao.gui.event/focus-mismatch`) match `dao.gui.event` v1/v2 traces; (4) Mode 1 occurrence routing: router rebuild from complete-history replay and two already-routed `current` requests for the same occurrence (with Mode 2 disabled) compare against `[:latest :occurrence]`, produce exactly one successor, and treat the second as `stale`; (5) Lease & gap gates: delayed lineage grant (no consumption/projection before grant), request past holder bound, router-forward loss (non-`ok` `append!` to session medium) + separate egress failure, two-way ingress `gap` reconciliation (fresh lease grant for unleased open exchange in inventory AND `:lapsed` with cause `:policy` for leased exchange absent from inventory), driver-wide subscription forgetting on any observed gap, late renewal after retirement, and `stale-subscribe` starting no lineage and renewing nothing all pass. |
| **html-3** | Dual-terminal parity demo (`yang.html` + `dao.postgraphics` attached simultaneously to one `dao.star` app) | **Prerequisites:** `yang.gui` Layer 1 World producer, `yang.postgraphics.wgpu`, and `dao.nao.wgpu` terminal (`dao.postgraphics.v11.md`). One unmodified `dao.star` app serves a live browser DOM tab via `yang.html` and a live `dao.nao.wgpu` window via `dao.postgraphics` simultaneously on one `dao.stream`; actions from either terminal produce identical **ordered accepted actions**, **published successor occurrence**, and **semantic UI state** (`dao.db` / `dao.gui` tree), and an HTML DOM patch preserves a live `data-dao-slot` GPU mount while rendering fallback when the `dao.postgraphics` peer is absent. |

### Optional Gate (`html-4`)

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **html-4 (Optional)** | Scoped HTML-document projector (`yang.html.projector`) | Named HTML input fixtures (headings, paragraphs, code blocks, links, lists, tables, images, basic forms, plus out-of-scope CSS quirks / `<script>` constructs) produce exact expected `dao.gui` trees and deterministic `:yang.html.projector/unsupported-feature` diagnostics without a WebView. |
