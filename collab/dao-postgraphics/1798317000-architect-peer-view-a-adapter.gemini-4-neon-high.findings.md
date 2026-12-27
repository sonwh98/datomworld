# Architect Design Proposal — Peer View A Stream Adapter (`dao.star` → `dao.gui` on `dao.stream` → `dao.postgraphics`)

- **Role:** Lead System Architect (Gemini Neon High)
- **Date:** 2026-12-27
- **Status:** Design proposal & architectural rulings (read-only analysis; no source or test files modified)
- **Authorities:**
  - [`docs/design/datom.world.md`](../../docs/design/datom.world.md) (Axioms 1–4, Non-Negotiable Invariants, "Derive, don't persist")
  - [`public/chp/blog/daostar-unified-app-development.blog`](../../public/chp/blog/daostar-unified-app-development.blog) (Unified `dao.star` Peer View A/B claims)
  - [`docs/design/dao.postgraphics.v11.md`](../../docs/design/dao.postgraphics.v11.md) (Layers 1–3, §2.2 negative contract, §4, §5, §6)
  - [`docs/design/dao.gui.v2.md`](../../docs/design/dao.gui.v2.md) (Semantic UI model, Peer-view alignment, §9 inline viewport ruling)
  - [`docs/design/dao.html.md`](../../docs/design/dao.html.md) (Peer View B interpreter contract)
  - [`docs/design/dao.stream.flow.v2.md`](../../docs/design/dao.stream.flow.v2.md) (`flow/pipe`, `flow/evaluate`, A1–A11, v1 live primitives)
  - [`docs/design/dao.star.md`](../../docs/design/dao.star.md) & [`docs/design/dao.star.mode2.md`](../../docs/design/dao.star.mode2.md) (Lineages, `:dao.star/*` facts, `dao.lease`, Mode 2 UCF)

---

## Executive Ruling

The `dao.postgraphics` v11 stack (Layers 1–3) and the `dao.gui` / `dao.gui.event` compilers are implemented, but **two concrete gaps** separate them from the unified `dao.star` architecture:

1. **No shared `dao.gui` stream boundary:** `dao.gui.runtime` (`src/cljc/dao/gui/runtime.cljc:11-97`) is an atom-watching callback runner, while `dao.star.driver` (`src/cljc/dao/star/driver.cljc:13-17, 126-148`) fuses `yin.vm` session execution directly with HTTP/SSE string projection (`project-fn`). `src/cljc/dao/star/*` contains zero references to `dao.gui` or `dao.postgraphics`.
2. **No Peer View A stream interpreter (plus one Layer-2 UI command gap):** No adapter reads semantic `dao.gui` snapshots from a `dao.stream` cursor and drives `dao.gui.compiler/compile` → Layer 1 World → `yang.postgraphics.wgpu` → `composer_flow` → `dao.nao.wgpu` → `geometry/present` → `dao.gui.event` → `:dao.star/input`. In addition, source inspection reveals that `yang.postgraphics.wgpu.ui/lower-ui-node` (`src/cljc/yang/postgraphics/wgpu/ui.cljc:3578`) currently emits semantic-verified pass descriptors rather than `composer`-sealable `:dao.nao.wgpu/op` command fragments (unlike `scene.cljc:2544-2605` and `compute.cljc:117-189`), and `yang.postgraphics.interaction/candidate` (`interaction.cljc:12-45`) has a field-shape mismatch with `dao.gui.event/valid-region?` (`event.cljc:345-373`) that `dao.postgraphics.geometry/project` + `to-event-space` (`geometry.cljc:324, 425`) already solves more completely.

**Core Architectural Decisions:**
- **Ruling 1 (Stream Payload):** What travels on the shared `:dao.star/ui` stream is a **versioned, unmeasured, closure-free semantic `dao.gui` snapshot** per committed occurrence — never a layout-measured `dao.postgraphics` World, never live atoms or host functions.
- **Ruling 2 (Flow Split):** Use **Flow v1 live** (`flow/normalize-live` → `flow/boot!` → bounded `flow/step!`, proven in `composer_flow.cljc:5-6`) for the long-lived interactive Peer View A cadence loop; use **Flow v2 batch** (`flow/pipe` + `flow/evaluate`, `dao.stream.flow.v2.md` §1, §5, §9) strictly for finite static compilation stages (`yang.postgraphics.wgpu/stage`) and deterministic finite pipeline tests.
- **Ruling 3 (Boundary-1 Effects):** All GPU, font-shaping, surface, and OS input I/O lives strictly at the local algebraic host boundary (mirroring `datomworld.demo.earth_moon_host.cljc` and `dao.nao.wgpu.boundary`).
- **Ruling 4 (Two-Stage Settlement):** Static artifacts commit only on `::flow/disposition :complete` with exact multiset verification; dynamic UI frames commit hit/focus/a11y geometry **only** after `dao.nao.wgpu/presented` joins the frozen `attempt-id` candidate at the required milestone.

---

## 1. What "`dao.gui` Datoms on `dao.stream`" Are

### 1.1 Concrete Representation (Pinning the Shared Contract)

Following `datom.world.md` (Axiom 2 "one stream, many interpretations"; "Derive, don't persist") and `dao.postgraphics.v11.md` §2.1:56 (*"Maps are convenient projections of datoms `[e a v t m]`. An optional `dao.space` index observer projects canonical Jing roots on demand"*):

The shared UI stream (**`:dao.star/ui`**) carries **immutable, canonical-CBOR-encodable (`dao.jing/canonical-bytes`) versioned semantic UI snapshots**, one complete snapshot per committed application occurrence/transaction:

```edn
{:dao.gui/snapshot-version 1
 :dao.star/lineage         "lin-..."         ;; lineage root id (or :local/session in standalone)
 :dao.star/occurrence      "occ-..."         ;; committed occurrence token (dao.star.md:49, dao.html.md:145)
 :dao.gui/tx               42                ;; strictly monotonic integer revision per lineage
 :dao.gui/tree             [:gui/column {:gui/id :app/root :gap 12}
                            [:gui/text {:node-id :lbl/count :a11y/role :heading} "Count: 1"]
                            [:gui/button {:node-id :btn/inc :on-tap true
                                          :a11y/role :button :a11y/label "Increment"
                                          :focus/order 1 :focus/scope :main}
                             "Add"]]
 :dao.gui/state            {:app/scroll {:offset [0 0]}
                            :app/input  {:value "hello" :selection [5 5]}}
 :dao.gui/theme            {:palette {:bg [0.1 0.1 0.12 1.0] :fg [1 1 1 1]}}
 :dao.gui/focus            {:focus/id :f1 :node-id :btn/inc :focus/scope :main}
 :dao.gui/clock-policy     :on-demand        ;; :on-demand | :cadence (dao.gui.v2.md §5)
 :dao.gui/source           :app/counter}
```

**Hard constraints on `:dao.star/ui` payloads:**
1. **Strictly unmeasured & terminal-agnostic:** Zero pixel bounds, zero viewport sizes, zero font atlases, zero HTML strings, zero CSS selectors, zero GPU handles (`daostar-unified-app-development.blog:64`; `dao.postgraphics.v11.md` §2.2; `dao.html.md` §2). Peer View A measures layout locally for its own viewport/DPI/font shaper; Peer View B lowers the same tree to CSS/DOM layout.
2. **Strictly portable data (no closures, no atoms, no metadata):** No `fn?` values (including `:render-item` / `:estimate-extent` closures, per `dao.gui.v2.md` §3.2 custody note and `dao.html.md` §3.1:107), no Clojure atoms, no host objects, no non-finite floats. Virtualized portable lists carry data-driven item specs or `yin.vm` continuation/component addresses, resolved locally by the peer's immutable component registry.
3. **Why complete versioned snapshot per tx (not raw EAVT deltas on the wire):**
   - `dao.postgraphics.v11.md` §4.2:283 mandates `:evicting-snapshot` with `:adopt` for UI/World streams (*"Adopt one complete replacement, invalidate dependent history, never apply an orphan delta"*).
   - Both `dao.gui.compiler/compile` (`compiler.cljc:1577`) and `dao.html/render` (`dao.html.md:72`) already consume immutable tree + state maps directly; subtree memoization (`cache-in` → `:cache-out`, `dao.gui.v2.md` §3.3) already eliminates redundant recompilation on unchanged subtrees without delta-wire fragility.
   - An independent `dao.space` observer can attach its own cursor to `:dao.star/ui`, hash each snapshot via `dao.jing/segment-key`, and materialize `[e a v t m]` datoms (scoped entity `[occurrence node-id]`, attribute, value, `:dao.gui/tx`, metadata) on demand (`datom.world.md` "Derive, don't persist").

### 1.2 Publisher Ownership & Ordering Gate

Who publishes to `:dao.star/ui`?
- **Canonical producer:** The **`dao.star` application core** (a `yin.vm` continuation reading `:dao.star/input` and emitting domain/UI transitions) or a **pure terminal-agnostic UI projector stage** (`(fn [occurrence tx domain-model] ui-snapshot)`) wired directly downstream of `vm-out`.
  - Supporting a pure projector stage immediately enables existing domain-only `yin.vm` programs like `dao.star.cart` (`src/cljc/dao/star/cart.cljc:19-28`, which emits `{:qty next-qty}` on `out`) to drive both Peer View A and Peer View B without rewriting the VM program.
- **Publication ordering gate (`dao.star.md:49-56`, `dao.html.md:150`):** When running under Mode 1/2 lineage tracking, the session runner MUST append the `:dao.star/lineage` / `:dao.star/occurrence` fact to the complete-history `session-facts` medium and observe `:dao.stream/ok` **before** appending the corresponding snapshot to `:dao.star/ui`. This guarantees that any action emitted by either peer naming that occurrence token is valid at the router and driver.
- **Disposition of `dao.gui.runtime`:** `src/cljc/dao/gui/runtime.cljc:11-97` is host-local atom-watch glue. It is **not** part of the portable `dao.star` stream topology; at most, a legacy compatibility bridge can publish snapshots from watched atoms onto `:dao.star/ui`, replacing its `consumer` callback.

### 1.3 Cursor, Retention & Multi-Observer Contract on `dao.stream`

| Property | Contract | Authority / Cite |
|---|---|---|
| **Transport & retention** | Bounded `dao.stream.ringbuffer` (default capacity 4–16), `:evicting-snapshot` with `:adopt`. Hot unbounded `:dao.stream/memory-log` is forbidden. | `dao.postgraphics.v11.md` §4.2:283, 290; `composer_flow.cljc:106` |
| **Multi-cursor isolation** | Non-destructive reads via independent `stream/cursor` handles. Attaching Peer View A, Peer View B (`dao.html`), `dao.space` indexer, or a passive inspector simultaneously never interferes with any other cursor (`daostar-unified-app-development.blog:98`). | `datom.world.md` Streams; `dao.postgraphics.v11.md` §4:235 |
| **Attach anchor** | Peers MUST attach at **`stream/anchor-oldest`** (never `anchor-newest`, which blocks indefinitely on an idle UI), draining to the captured tail in bounded turns before first emission. | `dao.postgraphics.v11.md` §4:251-253; `yang.postgraphics.catalog.cljc:97` |
| **Gap policy** | On `:dao.stream/gap`, adopt the transport's recovery cursor, drain to the latest complete snapshot, clear stale incremental layout caches if policy requires, and re-compile. Never apply orphan deltas. | `dao.postgraphics.v11.md` §4.2:283 |
| **Backpressure** | Eviction never waits on readers (`v11 §4.2:290`). A slow peer drops intermediate snapshots and converges on the newest committed occurrence. | `dao.postgraphics.v11.md` §4.2:290 |
| **Flow v1 vs v2 usage** | **Live peer interpreter:** Flow v1 (`flow/normalize-live` → `flow/boot!` → bounded `flow/step!` → `flow/close!`). **Static stages & offline/test pipelines:** Flow v2 (`flow/pipe` + `flow/evaluate` + `flow/stateful`). | `dao.stream.flow.v2.md` §7, §9; `composer_flow.cljc:5-6` |

---

## 2. Peer View A Adapter Contract (`dao.postgraphics.peer`)

### 2.1 End-to-End Stream Topology

```text
[ :dao.star/ui ]  (evicting-snapshot ringbuffer, shared with Peer View B)
       │  independent cursor (anchor-oldest, adopt on gap)
       ▼
┌────────────────────────────────────────────────────────────────────────────┐
│ Stage 1 — Semantic Layout & World Projection (pure .cljc)                  │
│   inputs:  ui-snapshot × surface-facts (viewport, dpi, epoch, space-id)    │
│            × local pinned capabilities (:measure-text / :shape-text)       │
│            × immutable layout cache-in                                     │
│   step:    dao.gui.compiler/compile → {:world W :cache-out c' :diagnostics}│
│   gate:    world/structural-diagnostics == [] (+ profile/sink coverage)    │
│   outputs: W → :cadence/world  |  diags → :peer-a/diagnostics              │
└───────────────────────────────────┬────────────────────────────────────────┘
                                    │
         ┌──────────────────────────┴──────────────────────────┐
         ▼ (static definitions / shaders / fonts, on change)    ▼ (per-frame / cadence)
┌──────────────────────────────┐  ┌──────────────────────────────────────────┐
│ Stage 2a — Static Compiler   │  │ Stage 2b — Cadence Composer & Lowerers   │
│   flow/pipe + flow/evaluate  │  │   yang.postgraphics.wgpu.composer_flow   │
│   yang.postgraphics.wgpu/    │  │   (Flow v1 live: snapshot/static/device) │
│     stage (A6/A7 gate)       │  │   - ui fragment emitter (NEW)            │
│   commit iff :complete +     │──▶   - scene / media / xr contributors      │
│   exact [artifact, diag]     │  │   - geometry/project + to-event-space    │
└──────────────────────────────┘  │     bound to frozen :selection attempt   │
                                  └────────────────────┬─────────────────────┘
                                                       │ authored/linked plan
                                                       ▼
┌────────────────────────────────────────────────────────────────────────────┐
│ Stage 3 — Single-Writer Device Custody & Boundary-1 Host Seam              │
│   composer_flow/open-arbiter + dispatch! (single-writer lease & epoch)     │
│     → :local/wgpu-cmds → dao.nao.wgpu.boundary → mock / web / native       │
│     ← :local/wgpu-facts (:ready, :submitted, :presented, :lost, :closed)   │
│   geometry/present joins frozen candidate × :presented (milestone gate)    │
│     → ONLY on confirmed join emits :dao.terminal/presented-geometry        │
└───────────────────────────────────┬────────────────────────────────────────┘
                                    │ :dao.terminal/presented-geometry (+ reset/space)
         ┌──────────────────────────┴──────────────────────────┐
         ▼ (peer a11y observer)                                 ▼ (input multiplexer)
┌───────────────────────────┐    ┌───────────────────────────────────────────┐
│ dao.gui.a11y /            │    │ Stage 4 — Input Normalization & Return    │
│ yang.postgraphics.a11y    │    │   host raw inputs (Boundary-1 ringbuffer) │
│ (independent cursor)      │    │   + :presented-geometry + :reset + :space │
└───────────────────────────┘    │     → dao.gui.event/bind + advance        │
                                 │     → Action Bridge stamps presented      │
                                 │       :dao.star/occurrence                │
                                 │     → appends canonical action to         │
                                 │       [ :dao.star/input ] → app core      │
                                 └───────────────────────────────────────────┘
```

### 2.2 Stage-by-Stage Contracts

#### Stage 1: Semantic UI Cursor → Measured Layout → Layer 1 World
- **Inputs:**
  - `:dao.star/ui` cursor (independent `anchor-oldest`, gap-adopting).
  - `:cadence/surface` snapshot (local terminal facts: `{:surface slot :generation g :epoch e :coordinate-space-id cs :viewport [w h] :dpi-scale s :color-space :linear-srgb :capabilities addr :font-revision r}`).
  - Local non-migratable `capabilities` map injected at adapter assembly: `{:viewport-size [w h] :measure-text f :shape-text g :postgraphics/version 11}` (`dao.gui.compiler.cljc:710, 812, 1092, 2418`).
- **Capability & Epoch Handling (Why capabilities never travel on `:dao.star/ui`):**
  - Per `datom.world.md` (Host Boundaries) and `dao.postgraphics.v11.md` §4.1:276, `:measure-text` and `:shape-text` are **host-local pinned functions** bound alongside the peer's immutable font/shaper snapshot (e.g., portable monospace metrics from `yang.postgraphics.wgpu.text` / `dao.postgraphics.font` for Slice 1; pinned HarfBuzz/WASM/Flutter Paragraph for complex scripts).
  - The stream carries only **pinned revision facts** (`:viewport`, `:dpi-scale`, `:font-revision`, `:epoch`, `:generation`).
  - **Invalidation rule:** Any change in `:viewport`, `:dpi-scale`, `:font-revision`, `:generation`, or `:epoch` invalidates `cache-in` (`{}`) and triggers a **local re-compilation** from the adapter's last retained `:dao.star/ui` snapshot — without disturbing the `dao.star` app core or advancing `:dao.star/occurrence`.
  - **Honest refusal:** If `world/structural-diagnostics` is non-empty, or if the UI requires shaping/effects unsupported by the local sink without an authorized profile derivation (`v11 §2.1:87`), Stage 1 emits a refusal diagnostic, does **not** publish a broken World, and preserves the last presented geometry.
- **Compilation call:**
  ```clojure
  (dao.gui.compiler/compile
    (:dao.gui/tree ui-snap)
    {:gui/theme (:dao.gui/theme ui-snap)}
    (:dao.gui/state ui-snap)
    local-capabilities
    cache-in
    {:world   (or (:world-addr opts) :root/gui)
     :frame   next-frame-seq
     :profile profile-addr
     :clocks  clocks
     :space   {:id :space/gui :units :dp :origin :top-left :extent viewport}})
  ```
  Returns `{:world W :cache-out c' :diagnostics diags}` (`compiler.cljc:1577-1597`). The adapter binds `[W (:dao.star/occurrence ui-snap) (:dao.gui/tx ui-snap)]` in its attempt provenance table (never smuggling `:dao.star/occurrence` as a §2.2-excluded key inside Layer 1).

#### Stage 2: World → `yang.postgraphics.*` Lowering & `composer_flow`
- **Static artifact path (Flow v2 `flow/pipe` + `flow/evaluate`):**
  - On boot, profile change, font atlas revision change, or shader specialization change, assemble a finite generation of static members (UI WGSL program from `yang.postgraphics.wgpu.shaders.ui/emit`, font atlas descriptor, custom material closures) and evaluate through `(flow/pipe :items (yang.postgraphics.wgpu/stage gen pins) :results)` (`yang.postgraphics.wgpu.cljc:254-280`, `dao.stream.flow.v2.md` §6.1).
  - **Commit gate (`dao.stream.flow.v2.md` §5 & A7):** Publish the artifact bundle onto `:cadence/artifacts` **only** when `(= :complete (::flow/disposition res))` and `(= (frequencies (:results res)) (frequencies [[:artifact a] [:diagnostic d]]))`. `:partial` or `:premature-end` commits nothing.
- **Dynamic UI lowering + Cadence Composition (Flow v1 live `composer_flow`):**
  - Peer View A drives `yang.postgraphics.wgpu.composer-flow` (`composer_flow.cljc:2176-3344`):
    1. Publish `W` to `:world`, matching observation (`dao.postgraphics.view`) to `:observation`, surface snapshot to `:surface`, and static artifact bundle to `:artifacts`.
    2. On cadence tick (when `:dao.gui/clock-policy` is `:cadence`) or on-demand tick (when `:on-demand` and a new UI snapshot or surface revision arrived), publish `:cadence` + `:latch` to freeze one immutable `:selection` (carrying `:attempt-id`, `:epoch`, `:world-addr`, `:surface`, `:generation`, `:coordinate-space-id`).
    3. From the **exact frozen `:selection`**, invoke:
       - **UI Fragment Emitter (missing piece — §4.2 below):** walks `W` from `:roots`, calls `yang.postgraphics.wgpu.ui/lower-ui-node` (`ui.cljc:3578`), packs Packed12F vertex/uniform buffers + `shaders.ui/emit` program refs into a `composer`-sealable pass-complete fragment `{:segment :ui :setup [...] :uploads [...] :steps [{:kind :render ...}] :reads {} :writes {} :attachments {...}}`, and publishes it on `:contribution`.
       - **Interaction Geometry Candidate:** computes `dao.postgraphics.geometry/project` (`geometry.cljc:324`) → `geometry/to-event-space` (`geometry.cljc:425`) → `geometry/report-nodes` (`geometry.cljc:392`) against that **exact frozen `W`** (never re-sampling `:dao.star/ui`), and registers `{:event :candidate :attempt-id ... :geometry ... :occurrence ...}` with `geometry/present` (`geometry.cljc:551`).
    4. Publish `:admit` (deferred link when arbiter is attached) → `composer_flow/pump!` → `composer_flow/dispatch!` (`composer_flow.cljc:3051, 3161`).

#### Stage 3: Algebraic Host Effects & Settlement / Commit Gates (Boundary-1 Pattern)
Mirroring `datomworld.demo.earth_moon_host.cljc` (Parts A & B) and `composer_flow.cljc:150-165`:
- **Where effects live:** Zero host I/O occurs inside any compiler, reducer, or Flow stage. All physical effects happen at two explicit seams:
  1. **Device seam (`dao.nao.wgpu.boundary`):** `composer_flow/dispatch!` reserves the single-writer device slot on `device-lease-cell`, executes numbered `dao.nao.wgpu.command` maps outside any atom against `:local/wgpu-cmds` (`mock` / `web` / `native`), and settles observed facts back into the composer (`:dispatched` → `:bound`, `:outcome` → `:settled`).
  2. **Host shell seam (Boundary-1, per `earth_moon_host.cljc:136-455`):** Translates OS/browser window resize, DPI change, vsync/on-demand ticks, raw pointer/keyboard/IME/wheel packets, and surface detach into ringbuffer facts (`:cadence/surface`, `:cadence/cadence`, `:peer-a/raw-input`).
- **Presentation Commit Gate (`v11 §4.1:269`, `geometry.cljc:551`, `dao.postgraphics.wgpu.terminal.cljc:73-84`):**
  - An attempt's hit/focus/a11y geometry stays **provisional** in `geometry/present` (keyed by `attempt-id`) until a matching `:dao.nao.wgpu/presented` fact arrives on `:local/wgpu-facts` with `(:result == :ok)` and `milestone >= required-milestone` (`:none` for mock, `:browser-handoff` for WebGPU, `:native-present-return` / `:displayed` for native).
  - Only upon that join does the adapter:
    1. Update `:active-presented-occurrence` to the occurrence bound to that `attempt-id`.
    2. Append `:dao.terminal/presented-geometry` (with monotonic `:frame-id` starting at `0`, `:generation-id`, `:coordinate-space-id`, and event-space `:nodes`) to `dao.gui.event`'s `:runtime-input` stream AND to any independent a11y observer cursor (`dao.gui.a11y/accessibility-tree`, `src/cljc/dao/gui/a11y.cljc:57`).
  - Failed, refused, outdated, or late older acknowledgements are dropped without regressing active geometry (`geometry.cljc:538-547`).
- **Backpressure, Fencing & Recovery:**
  - In-flight display attempts are capped (`< 2`, `composer.cljc:255`). Finite `:complete` composer generations auto-rotate at frame boundaries under hard event/byte ceilings (`composer_flow.cljc:3051-3063`).
  - On `:local/wgpu-facts` gap, uncertain handoff, or `:dao.nao.wgpu/lost`: `composer_flow` freezes both composer and arbiter, emits `:dao.terminal/reset` to `dao.gui.event` (cancelling active pointer arenas, hover paths, IME preedit, and held keys per `event.cljc:578-592`), invalidates `cache-in`, and resumes only after `reconcile-session!` + `confirm-recovery!` on a strictly newer `:epoch`, rebuilding cleanly from the last retained `:dao.star/ui` snapshot.

#### Stage 4: Inbound Input Path Back (`dao.gui.event` → `:dao.star/input` → App Core)
- **Multiplexer ordering (`dao.gui.event.cljc:73-105`):** The local host input multiplexer merges terminal signals (`:reset`, `:coordinate-space-change`, `:input-loss`, `:focus-lost`), `:presented-geometry`, `:input-profile`, subscription commands (`:add`, `:focus/set`), and normalized raw host events (pointer, wheel, keyboard, text/IME, gamepad, XR) onto one `:runtime-input` ringbuffer in strictly non-decreasing `(:runtime/time-us, source-priority, :runtime/seq)` order.
- **Event reducer driver:** `dao.gui.event/bind` + `dao.gui.event/advance` (`event.cljc:1033-1163`) runs bounded turns without callbacks, handling `:input-gap` via `recover-input-gap` (`event.cljc:1109`) and writing to its seven output streams (`:effects`, `:targeted`, `:gestures`, `:dispatches`, `:diagnostics`, etc.).
- **Auto-subscription from presented geometry:** When a new `:dao.terminal/presented-geometry` commits, the adapter reconciles `dao.gui.event` `:subscription` commands (`:add` / `:remove`) for interactive `:meta/region` nodes (`:interactive-events`, `:recognizers`, `:focusable`) so subscribers are always synchronized with the active frame.
- **Action Bridge → `:dao.star/input`:**
  - Consumes `:dispatches` (and `:effects` such as `:dao.gui.event/ime-set-rect`, `:dao.gui.event/pointer-lock-request`, which route to the Boundary-1 host seam).
  - Stamps every semantic action with the **currently presented `:dao.star/occurrence`** (the occurrence that produced the active hit geometry — never an unpresented speculative occurrence) and appends to `:dao.star/input`:
    ```edn
    {:dao.star/lineage    <lineage-id>
     :dao.star/occurrence <active-presented-occurrence>
     :dao.star/action     {:node-id      :btn/inc
                           :event/kind   :gesture   ;; | :wheel | :text-commit | :ime-preedit | :keyboard | :focus
                           :gesture/kind :tap
                           :phase        :recognized
                           :payload      {:count 1 :contacts 1 :duration-us 42000}}}
    ```
  - **Occurrence idempotency (`dao.star.md:77-83`, `dao.star.local.cljc:126-143`):** If the user double-taps before the app core publishes the successor occurrence, the second action carries the already-consumed occurrence token and is cleanly ignored/re-projected by the app core.

---

## 3. Peer View B Symmetry (`dao.html` on the Same Stream)

Authority: [`docs/design/dao.html.md`](../../docs/design/dao.html.md).

Both Peer View A and Peer View B observe the **exact same `:dao.star/ui` stream** (independent `anchor-oldest` cursors) and append the **exact same canonical `:dao.star/input` action envelope**:

| Dimension | Peer View A (`dao.postgraphics`) | Peer View B (`dao.html`) |
|---|---|---|
| **UI ingress** | `:dao.star/ui` cursor (`anchor-oldest`, `:evicting-snapshot` / `:adopt`) | Same `:dao.star/ui` cursor (`anchor-oldest`, `:evicting-snapshot` / `:adopt`) |
| **Layout owner** | Local `dao.gui.compiler/compile` + pinned text shaper | Browser DOM + CSS Flexbox/Grid (`dao.html.md` §3.1) |
| **Lowering target** | Layer 1 World → `yang.postgraphics.wgpu` → `dao.nao.wgpu.command` | Semantic HTML5/ARIA + Datastar SSE (`event: datastar-patch-elements`) |
| **Stream substrate** | `dao.nao.wgpu` (`boundary` + single-writer arbiter) | `dao.stream.http.server` (`dao.stream.http.wire` + thin TCP edge) |
| **Frame pacing** | On-demand or 60–120 Hz cadence latch (`composer_flow`) | Event-driven HTTP/SSE push on new `:dao.gui/tx` |
| **Action egress** | `dao.gui.event/advance` → `:dao.star/input` (`:dao.star/occurrence` + canonical action) | `dao.html` signal decoder → `:dao.star/input` (`:dao.star/occurrence` + identical canonical action, `dao.html.md` §3.2) |
| **GPU-only nodes** | Lowered natively (`:view/portal`, `:scene/panel`, `:view/surface`) | Honest fallback + `data-dao-slot` / `data-ignore-morph` dual-attach mount (`dao.html.md` §3.1:99) |

### What Is Designed in `dao.html.md` vs. Missing in Code
- **Already specified in `dao.html.md`:** Negative contract (§2), complete `dao.gui` v1/v2 → HTML5/ARIA/CSS lowering table (§3.1), `:node-id` vs `:gui/id` separation, virtualized `:gui/list`/`:gui/table` (§3.1:105-107), scoped `:focus/order` total order forbidding negative HTML `tabindex` (§3.1:109-115), 4-boundary context escaping & multiline SSE framing (§3.1:117-124), canonical `dao.gui.event` inbound normalization (§3.2), `:dao.star/*` session facts + `dao.lease` preservation (§4.1–4.3), Mode 2 UCF compatibility (§4.4), and `html-1`–`html-4` gates (§7).
- **Exists in `src/cljc/dao/star/`:** Mode 1 & Mode 2 HTTP/SSE transport, router, facts, leases, UCF custody, and standalone server (`driver.cljc`, `router.cljc`, `facts.cljc`, `lease.cljc`, `local.cljc`, `custody.cljc`, `content.cljc`, `standalone.cljc`).
- **Missing on Peer View B side (and required for true simultaneous A+B attach):**
  1. `src/cljc/dao/html/` does **not exist** (0 source files).
  2. **Session-core decoupling:** `dao.star.driver` (`driver.cljc:15-17, 126-148`) currently owns the `yin.vm` continuation AND writes HTTP `:egress` directly via a bespoke HTML `project-fn`. To attach Peer View A and Peer View B simultaneously to one live app (`dao.html.md` §7 `html-3`), the `yin.vm` session runner must be decoupled so it publishes `:dao.star/ui` snapshots + `session-facts` and reads `:dao.star/input`, leaving HTTP/SSE egress solely to `dao.html` and GPU egress solely to `dao.postgraphics.peer`.
  3. **Canonical action alignment:** `dao.star.driver` today forwards raw Datastar signal maps into `vm-in`; aligning both peers onto the canonical `:dao.star/input` action envelope (`:gesture/:tap`, `:wheel`, `:text-commit`, `:keyboard`, etc.) guarantees identical app-core behavior from either terminal.

---

## 4. What Exists vs. What Is Missing, Minimal First Slice & Risks

### 4.1 Codebase Inventory (Verified Citations)

#### Already Built & Proven (Reuse Directly — Do Not Duplicate)
| Layer / Role | Namespace & Exact Cite | What It Already Does |
|---|---|---|
| **GUI → Layer 1 World** | `src/cljc/dao/gui/compiler.cljc:1577, 2356, 2383` | `compile`, `measure-layout`, `compile-world` emit scoped Layer 1 Worlds with `:ui/group`, `:vector/shape`, `:text/paragraph`, `:ui/image`, `:meta/region`, `:view/portal`, `:scene/panel`, `:view/surface`, immutable `cache-in`/`cache-out`, and §2.2 sanitization (`:1600`). |
| **Layer 1 Admission & Merkle** | `src/cljc/dao/postgraphics/world.cljc:966, 2305, 2743` & `profile.cljc:73` | `merkleize`, `structural-diagnostics`, `admit`, `profile/excluded-keys`, `profile/coverage`. |
| **Neutral Geometry & Join** | `src/cljc/dao/postgraphics/geometry.cljc:324, 392, 425, 551` | `project`, `report-nodes`, `to-event-space`, and `present` (pure attempt-id candidate × presentation-outcome join with milestone ranking and monotonic `:frame-id`). |
| **Event Stream Reducer** | `src/cljc/dao/gui/event.cljc:843, 1033, 1109, 1133` | `step`, `bind`, `advance`, `recover-input-gap` — full v1/v2 stream-backed gesture/focus/keyboard/text/wheel/XR interpreter. |
| **A11y Peer Observer** | `src/cljc/dao/gui/a11y.cljc:57` | `accessibility-tree` derives screen-reader hierarchy from `:dao.terminal/presented-geometry`. |
| **Yang Catalog & Static Stage** | `src/cljc/yang/postgraphics/catalog.cljc:35, 79` & `wgpu.cljc:254, 277` | `catalog/select`, `catalog/replay`, `wgpu/stage` (Flow v2 stateful static compiler with `:seal`/`:complete` gate). |
| **UI Node Lowering & Shaders** | `src/cljc/yang/postgraphics/wgpu/ui.cljc:3578`, `shaders/ui.cljc:6`, `text.cljc` | `lower-ui-node`, `draw-vertices` tessellation, consolidated Packed12F UI WGSL shader, portable monospace coverage atlas & layout. |
| **Live Cadence Flow & Arbiter** | `src/cljc/yang/postgraphics/wgpu/composer.cljc:92, 236` & `composer_flow.cljc:681, 2176, 2783, 3051, 3161` | `composer/link`, `composer_flow/open`, `open-arbiter`, `device-lease-cell`, `publish!`, `pump!`, `dispatch!`, `reconcile-session!`, `confirm-recovery!`, bounded generation rotation. |
| **Layer 3 WGPU Custody & Mock** | `src/cljc/dao/nao/wgpu/{command,boundary,mock}.cljc` & `wgpu.cljc:117` | Closed command vocabulary, residency/revision boundary, deterministic `mock/execute` & `mock/create!`, ergonomic `open-gpu!`. |
| **Presentation Facts Cursor** | `src/cljc/dao/postgraphics/wgpu/terminal.cljc:9, 16, 42, 92` | `open`, `track`, `interpret`, `step` for correlating `:local/wgpu-facts` with pending attempts. |
| **Boundary-1 Host Pattern** | `src/cljc/datomworld/demo/earth_moon_{host,session,input}.cljc` | Proven ringbuffer-based request/fact host boundary (`:session` and `:yin-vm`), epoch-fenced surface changes, `dao.gui.event` input pumping. |
| **Stream Flow DSL** | `src/cljc/dao/stream/flow.cljc:462, 682, 1153, 1335, 1629` | v1 live (`normalize-live`, `boot!`, `step!`, `close!`) and v2 batch (`pipe`, `stateful`, `evaluate`). |

#### Missing (Exact Adapter Layer to Build)
1. **`src/cljc/dao/star/ui.cljc` (Shared UI & Action Stream Schema):**
   - Validates `:dao.star/ui` snapshots (pure data, no closures/atoms/non-finite floats, monotonic `:dao.gui/tx`, valid `:dao.star/occurrence`) and `:dao.star/input` action envelopes.
   - Provides a pure projector helper (`(project-domain->ui occurrence tx model render-fn)`) and a decoupled single-session stream runner so `dao.star` apps publish `:dao.star/ui` without touching HTTP or WGPU.
2. **`src/cljc/yang/postgraphics/wgpu/ui_fragment.cljc` (Layer 2 UI World → `composer` Fragment Emitter):**
   - Bridges the concrete gap found in `ui.cljc`: traverses a Layer 1 World's UI root (`:ui/group`, `:vector/shape`, `:text/paragraph`, `:ui/image`, `:meta/region`), runs `ui/lower-ui-node`, packs Packed12F vertices + 192-byte parameter uniform + `shaders.ui/emit` program setup into a `composer`-sealable fragment (`{:segment :ui :setup [...] :uploads [...] :steps [{:kind :render ...}] :reads {} :writes {} :attachments {...}}`) targeting `dao.nao.wgpu.command`.
3. **`src/cljc/dao/postgraphics/peer.cljc` (Peer View A Stream Interpreter):**
   - Pure state + explicit step functions (`open`, `step-ui!`, `step-cadence!`, `step-facts!`, `step-input!`, `pump!`, `close!`) composing:
     - `:dao.star/ui` cursor (`anchor-oldest`, gap adoption) → `dao.gui.compiler/compile` (with local capabilities + `cache-in`) → `world/structural-diagnostics` gate.
     - Static UI program/atlas artifact compilation via `flow/pipe` + `flow/evaluate` + A7 commit gate.
     - Live `composer_flow` session + `open-arbiter` + `ui_fragment` emitter + `geometry/project` / `to-event-space` / `present`.
     - `dao.gui.event/bind` + `advance` + auto-subscription sync + Action Bridge back to `:dao.star/input` stamped with the active presented `:dao.star/occurrence`.
4. **Geometry-to-Event Schema Alignment (`geometry.cljc` / `peer.cljc` adapter shim):**
   - `dao.gui.event/valid-region?` (`event.cljc:345-373`) expects `:inv-affine` (6-vec) or `:inv-homography` (9-vec), whereas `geometry/region-of` (`geometry.cljc:254-281`) emits `:inverse` (16-vec mat4) and `:homography` (9-vec). A small pure projection function in `peer.cljc` (or `geometry.cljc` follow-up) maps `mat4` affine `[m0 m1 m4 m5 m12 m13]` → `:inv-affine` and `:homography` → `:inv-homography` so `dao.gui.event` validates every presented region with zero warnings.
5. **Host Bindings (Follow-on Slice `peer-a-2`):**
   - Thin Boundary-1 host adapters wiring `dao.postgraphics.peer` to live `dao.nao.wgpu.web` (browser WebGPU) and `dao.nao.wgpu.native` (Jolt/macOS/Linux/Windows), reusing the `earth_moon_host.cljc` ringbuffer shell.

---

### 4.2 Minimal First Slice (`peer-a-1`: JVM Mock-Boundary Vertical Proof)

**Goal:** Prove the entire Peer View A stream loop end-to-end on JVM (pure `.cljc`, zero host ABI additions, zero OS windows, zero browser dependencies) using `dao.nao.wgpu.mock`.

**Exact vertical path:**
1. **Streams created:**
   - `:dao.star/ui` — `ringbuffer` (cap 4, `:evicting-snapshot`)
   - `:dao.star/input` — `ringbuffer` (cap 16)
   - `:peer-a/raw-input` — `ringbuffer` (cap 32)
   - `:peer-a/presented-geometry` — `ringbuffer` (cap 8, observed by both `dao.gui.event` and `dao.gui.a11y`)
   - `:local/wgpu-facts` — `ringbuffer` (cap 64) paired with `dao.nao.wgpu.mock/open` + `composer_flow/open-arbiter`
2. **Test App Core:** Minimal counter/cart app (pure state `{:count 0}`, occurrence `"occ-0"`) emitting a semantic `dao.gui` form with a `:gui/column`, a `:gui/text` label (`"Count: 0"`), and a `:gui/box` / button (`:node-id :btn/inc`, `:on-tap true`, `:a11y/role :button`, `:a11y/label "Increment"`).
3. **Supported UI subset in Slice 1:** `:ui/group` (translate + rect clip), `:vector/shape` (`:rect` / `:rounded-rect` solid fill), `:text/paragraph` (portable monospace atlas via `yang.postgraphics.wgpu.text`), `:meta/region` (interactive tap + `:a11y/*` + `:focus/*`). (Complex shadows, backdrop blur, portals, rich HarfBuzz shaping follow in `peer-a-2`.)
4. **End-to-end flow verified in one test suite (`test/dao/postgraphics/peer_test.cljc`):**
   - Attach Peer View A (`anchor-oldest`) + a **second independent observer cursor** (simulating Peer View B / passive inspector) to `:dao.star/ui`.
   - Peer View A compiles `"occ-0"` → World (`structural-diagnostics` = `[]`) → lowers UI fragment → dispatches valid `dao.nao.wgpu` commands (`:program`, `:resource`, `:pass :present? true`) through `composer_flow/dispatch!` to `dao.nao.wgpu.mock` → joins `:dao.nao.wgpu/presented` → emits `:dao.terminal/presented-geometry` (`frame-id 0`) to `dao.gui.event` and `dao.gui.a11y`.
   - Inject synthetic pointer `:down` + `:up` inside `:btn/inc`'s presented bounds → `dao.gui.event/advance` recognizes `:gesture/:tap` → Peer View A appends `{:dao.star/occurrence "occ-0" :dao.star/action {:node-id :btn/inc :event/kind :gesture :gesture/kind :tap :phase :recognized ...}}` to `:dao.star/input`.
   - App core consumes `"occ-0"` action → transitions to `{:count 1}` / `"occ-1"` → publishes new `:dao.star/ui` snapshot → Peer View A compiles, lowers, and presents `frame-id 1` on `dao.nao.wgpu.mock` with updated draw/text payload.

#### Falsifiable Acceptance Gate for `peer-a-1`
All 8 assertions MUST pass with **zero host ABI changes** and **zero callbacks/hidden global state**:
1. **Zero §2.2 leaks & clean admission:** Every compiled World passes `(= [] (world/structural-diagnostics w))` and `profile/scan-negative` returns empty.
2. **Static commit gate:** A faulted/partial static generation (`::flow/disposition :partial`) commits zero artifacts and issues zero GPU commands.
3. **Mock command execution:** `dao.nao.wgpu.mock` admits and executes every emitted `:program`, `:resource`, and `:pass` command with zero `:dao.nao.wgpu/refused` facts and balanced ledger residency on `close!`.
4. **Provisional presentation gate:** Before `:dao.nao.wgpu/presented` arrives, `dao.gui.event` receives **zero** `:dao.terminal/presented-geometry` messages; a refused/outdated presentation drops the candidate without advancing `:frame-id` or regressing active hit geometry.
5. **Round-trip interaction & occurrence stamping:** Synthetic tap inside `:btn/inc` produces exactly one `:dao.star/input` action stamped with `"occ-0"`, advancing app state to `{:count 1}` (`"occ-1"`) and presenting `frame-id 1`. A duplicate/stale tap stamped `"occ-0"` after `"occ-1"` produces zero state transitions.
6. **Multi-cursor peer symmetry:** Independent second cursor attached at `anchor-oldest` on the exact same `:dao.star/ui` ringbuffer observes both `"occ-0"` and `"occ-1"` intact, and `dao.gui.a11y/accessibility-tree` derives `{:node-id :btn/inc :role :button :label "Increment"}` with matching screen bounds from `:presented-geometry`.
7. **Gap & resize resilience:** Overwriting `:dao.star/ui` past ring capacity triggers `:dao.stream/gap` adoption to the latest complete snapshot; changing `:cadence/surface` viewport triggers local re-layout and re-presentation without re-running the app core.
8. **Device loss & epoch recovery:** Injecting `:dao.nao.wgpu/lost` fences the arbiter and composer, emits `:dao.terminal/reset` to `dao.gui.event` (clearing active arenas/focus), and after `reconcile-session!` + `confirm-recovery!` on epoch 2 re-presents the retained `"occ-1"` snapshot cleanly.

### 4.3 Key Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| **UI fragment emitter scope creep** | Trying to lower every v11 effect (backdrop blur, shadows, masks, portals, curved MSDF text) in Slice 1 blocks end-to-end validation. | Scope `peer-a-1` strictly to solid rects/rrects, rect clips, monospace text, and `:meta/region`; refuse uncovered effects honestly per `v11 §2.1:87`. |
| **`interaction.cljc` vs `geometry.cljc` divergence** | `yang.postgraphics.interaction/candidate` (`interaction.cljc:12-45`) uses vector bounds and translate-only assumptions that conflict with `dao.gui.event/valid-region?` (`event.cljc:345-373`). | Route Peer View A through `dao.postgraphics.geometry/project` + `to-event-space` + thin key-alignment (`:inv-affine` / `:inv-homography`), and schedule consolidating `interaction.cljc` onto `geometry.cljc`. |
| **Fused `dao.star.driver` coupling** | Editing `dao.star.driver` prematurely risks destabilizing existing Mode 1/2 HTTP/UCF suites. | Keep `dao.star.driver` untouched in `peer-a-1`; introduce `dao.star.ui` as an additive contract, then refactor `dao.star.driver` into `dao.star.session` + `dao.html` during `html-2`/`html-3`. |
| **Cross-host text measurement drift** | Layout bounds computed on JVM vs Browser vs Dart could diverge if font metrics are implicit. | Require explicit injected `:measure-text` / `:shape-text` pinned to `:font-revision`; in `peer-a-1` use the deterministic embedded monospace metrics in `yang.postgraphics.wgpu.text`. |
| **Occurrence lag during rapid 120 Hz input** | Pointer drags or typing faster than app-core round-trips could collide with one-shot Mode 1 occurrence tokens. | Distinguish one-shot committed actions (button tap, submit — strictly gated by `:dao.star/occurrence`) from continuous ephemeral widget gestures (scroll/preedit/hover — see OD-3). |

---

## 5. Open Decisions for the Owner

The following five contract choices require Owner ratification before implementation begins:

1. **OD-1 — Canonical Wire Representation on `:dao.star/ui`:**
   - **Option A (Recommended):** Versioned complete semantic snapshot map per committed transaction (`{:dao.gui/snapshot-version 1 :dao.star/occurrence ... :dao.gui/tx ... :dao.gui/tree ... :dao.gui/state ...}`), with an optional independent `dao.space` observer projecting `[e a v t m]` datoms on demand (`v11 §2.1:56`, "Derive, don't persist").
   - **Option B:** Raw `[e a v t m]` datom batch vectors on `:dao.star/ui`, requiring every peer (`dao.postgraphics.peer` and `dao.html`) to maintain a local entity-reconstruction fold.
   - *Architect note:* Option A preserves `:evicting-snapshot` gap adoption with zero orphan-delta risk and feeds `dao.gui.compiler/compile` and `dao.html/render` directly.

2. **OD-2 — Where Domain-to-UI Projection Runs:**
   - **Option A (Recommended):** Standardize `:dao.star/ui` as the shared stream, and permit **either** the `yin.vm` app core to append semantic `dao.gui` snapshots directly **or** a pure terminal-agnostic projector stage (`domain-model → dao.gui snapshot`) between `vm-out` and `:dao.star/ui`.
   - **Option B:** Mandate that all `yin.vm` app continuations construct and emit `dao.gui` Hiccup trees directly inside `yin.vm` (requiring `dao.star.cart` to be rewritten before testing).

3. **OD-3 — Continuous / Ephemeral Widget State (120 Hz Scroll, IME Preedit, Hover):**
   - **Option A (Recommended):** Allow Peer View A to hold a bounded, terminal-local ephemeral overlay keyed by `:gui/id` (live scroll offset during drag/fling, transient IME preedit, hover state) merged over `:dao.gui/state` at local layout time, while committing discrete semantic transitions (`:text-commit`, settled scroll, activation) through `:dao.star/input` — matching `dao.html`'s native `<input>` / `overflow: auto` ergonomics.
   - **Option B:** Route every scroll delta and IME preedit update through `:dao.star/input` → app core → `:dao.star/ui` (strictly single-source-of-truth, but couples 120 Hz scroll latency to app-core round-trip).

4. **OD-4 — Cadence Binding Policy for UI-Only vs. Mixed UI+3D Apps:**
   - **Option A (Recommended):** Honor `:dao.gui/clock-policy` (`:on-demand` default → zero-CPU idle, compiles/submits only on new `:dao.gui/tx`, surface change, or local ephemeral gesture; `:cadence` → 60/120 Hz continuous latch for springs, video, or 3D viewports, per `dao.gui.v2.md` §5).
   - **Option B:** Always drive Peer View A on a fixed 60 Hz display tick regardless of UI idleness.

5. **OD-5 — First Live GPU Host Target After `peer-a-1` (JVM Mock):**
   - **Option A (WebGPU first):** Wire `peer-a-2` to `dao.nao.wgpu.web` (browser) — fastest path to proving simultaneous dual-attach (`dao.html` + `dao.postgraphics` in one browser session, `dao.html.md` `html-3`).
   - **Option B (Native Jolt/Metal first):** Wire `peer-a-2` to `dao.nao.wgpu.native` on macOS (reusing the `earth_moon_host.cljc` windowed shell) — fastest path to proving a standalone native desktop `dao.star` app.
