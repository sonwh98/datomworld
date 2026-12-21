# `dao.stream.browser` — Bidirectional Browser Stream

Status: Approved for Commissioning (r4 — signed off via cross-family reviews `1797882558866`, `1797883246056`, `1797884281419`, and `1797884908531`).

Subordinate to [`datom.world.md`](./datom.world.md), [`dao.stream.md`](./dao.stream.md), [`dao.stream.host-boundary.md`](./dao.stream.host-boundary.md), [`adr/0004-external-effects-are-interpreted-stream-deposits.md`](./adr/0004-external-effects-are-interpreted-stream-deposits.md), [`dao.postgraphics.v7.md`](./dao.postgraphics.v7.md), and [`dao.shibi.md`](./dao.shibi.md).

Related: [`dao.nao.wgpu.md`](./dao.nao.wgpu.md), [`dao.postgraphics.wgpu.md`](./dao.postgraphics.wgpu.md), [`dao.gui.v2.md`](./dao.gui.v2.md), [`dao.gui.event.v2.md`](./dao.gui.event.v2.md), [`dao.stream.middleware.md`](./dao.stream.middleware.md), [`dao.stream.http.server.md`](./dao.stream.http.server.md), [`dao.stream.wasm.md`](./dao.stream.wasm.md).

## 1. Overview & Architectural Boundaries

`dao.stream.browser` exposes web browser functionality—navigation, offscreen rendering, user input, DOM and accessibility introspection, JavaScript execution, network observation, dialogs, and page messaging—as a set of engine-agnostic `dao.stream` channels driven by a swappable host-boundary algebraic effect handler.

In `datom.world`, streams are inert causal logs and semantics emerge from the interpreters that observe and append to them. Accordingly, `dao.stream.browser` is neither a UI widget nor an automation daemon. Offscreen webpage compositing in `dao.postgraphics`, interactive embedded views in `dao.gui`, programmatic automation, AI-agent browsing, headless snapshotting, and remote browser projection are all interpreters attached to the same protocol.

### Namespace and Layering Conventions

- **`dao.nao.*` vs. `dao.stream.*`**: `dao.nao` namespaces are reserved for computation (e.g., `dao.nao.wgpu` for GPU compute, rendering, and texture custody). External I/O and host-boundary protocol streams live under `dao.stream.*` (alongside `dao.stream.http.server` and `dao.stream.wasm`).
- **G9 Foreign-Surface Integration Seam (no parallel surface architecture)**: `dao.stream.browser` does **not** introduce a parallel `:surface-id` registry, a new `dao.postgraphics` drawing opcode, or browser-specific GUI input routing. Visual composition and host UI interaction bind to the existing G9 `:foreign-surface` contract (`dao.postgraphics.v7.md` §4, `dao.gui.v2.md` §6, `dao.gui.event.v2.md` §7, `src/cljc/dao/gui/event/foreign.cljc`, `src/cljc/dao/postgraphics/wgpu_renderer.cljc`).
- **Single G9 Attachment Owner**: Consistent with `dao.gui.v2.md` §6 and `dao.gui.event.v2.md` §7, one named GUI lifecycle interpreter over the frame stream owns `:foreign/id` and mints `:attachment/gen` via `:foreign-surface/attach` and `:foreign-surface/detach`. The Browser-to-G9 adapter **never** mints `:attachment/gen` independently; it adopts the `:foreign/id` and `:attachment/gen` supplied by `:foreign-surface/attach` and echoes them on every G9 event.
- **Callback Confinement**: Raw engine callbacks (paint, cursor, dialog, JS bridge, network, subprocess exit) remain strictly inside the host effect handler and enter `datom.world` solely as immutable, generation-tagged stream deposits.
- **No Unmediated Direct Input Bypass**: High-frequency SDL3 input is never forwarded directly to a browser engine outside the canonical `dao.gui.event` → G9 → `:in` pipeline (§6.3).

### Architecture

```text
        Human GUI                         Automation / AI Agent
            │                                       │
     SDL3 host observations                  Principal Writer
            │                               Projection (no close!)
     canonical runtime-input                        │
            │                                       │
     dao.gui.event reducer                          │
            │                                       │
     :foreign-surface/{attach,resize,               │
      input,focus,ime,detach}                       │
            │                                       │
            └──── Per-Principal Writer Projections ─┘
                  (trusted ctx + credit gate + ShiBi verify)
                              │
                    :in (ordered command stream)
                              │
                 Single Host Command Interpreter
          (discharge-time ShiBi verify + dao.lease check)
          (CEF | Servo | WebKit | Gecko | Remote | Mock)
                              │
        ┌─────────────────────┼─────────────────────┐
        ▼                     ▼                     ▼
  :control               :frames               :signals
(lifecycle, results,   (bounded visual       (operational
 dialogs, domain evts)  frames & seq gaps)    diagnostics)
        │                     │                     │
  Principal-Scoped      Single G9/wgpu        Diagnostic
  Result Projections    Importer Adapter       cursors
                              │
                :foreign-surface/{capabilities,
                 frame-ready,cursor,ime-rect,
                 gesture-yield,unsupported}
                              │
              dao.nao.wgpu provider lease / upload
                              │
          dao.postgraphics (:draw/image | :draw3d/mesh
                 with [:external :foreign/id])
```

Browser-specific navigation, DOM/a11y introspection, evaluation, cookies, interception, dialogs, and page messaging live above this G9 seam.

---

## 2. Construction, Ownership & Executable Retention (`dao.stream.browser/open!`)

### 2.1 Nonblocking Composition Protocol & Separated Lifecycle Handle

Mirroring `dao.nao.wgpu.device/open-gpu!` (`src/cljc/dao/nao/wgpu/device.cljc`), `open!` is a **nonblocking**, composition-owned constructor. It never blocks waiting for a browser subprocess to boot or for a GPU context to initialize.

```clojure
(dao.stream.browser/open!
  {:engine      :any              ;; :any | :cef | :servo | :webkit | :gecko | :remote | :mock
   :viewport    {:width 1280 :height 800 :scale 2.0}
   :output      :rgba-bytes       ;; :none | :rgba-bytes | :gpu-texture
   :profile     :ephemeral        ;; :ephemeral | {:profile/handle opaque-host-handle}
   :features    #{:js :a11y :dom} ;; requested engine features (not yet grants)
   :arbitration :human-preempts   ;; :cooperative | :human-preempts | :exclusive-principal
   :credits     {:max-outstanding 64
                 :max-input-window 256
                 :per-principal-max 32
                 :max-command-bytes 65536
                 :max-retained-command-bytes 20971520}
   :policy      {:verify verify-fn :decision decision-medium} ;; fail-closed if omitted
   :lease       lease-ref         ;; optional dao.lease reference governing tenure
   :streams     {:control override-spec  ;; optional caller-supplied {:reader :writer :admission}
                 :frames  override-spec
                 :signals override-spec}}
  constructors) ;; explicit backend constructor map supplied by composition
```

**Deterministic construction steps:**
1. **Synchronous validation:** Validate the selection map, credit bounds (including `:max-command-bytes` and `:max-retained-command-bytes`), and all caller-supplied stream descriptors/admissions. Invalid specs fail synchronously with `{:dao.stream/outcome :dao.stream/invalid-spec}` with zero side effects.
2. **Backend resolution:** Look up `:engine` in `constructors` (defaulting `:mock` to the portable in-memory handler). When `:engine` is `:any`, select the first available constructor from an explicit composition-supplied priority vector. If none matches, return `{:dao.stream/outcome :dao.stream/not-found}`.
3. **Stream provisioning & ownership tracking:** For each of `:control`, `:frames`, and `:signals`, use the caller-supplied `{:reader :writer :admission}` if provided (`:owned? false`), or create a host-local bounded `ringbuffer` with declared canonical CBOR byte ceilings (`:owned? true`). Always create a **session-owned owner `:control` reader projection** (`:owned? true`) fed from the underlying `:control` stream so owner termination is observable even when `:control` is caller-supplied (§7.2). Create the internal `:in` ringbuffer (`:owned? true`) with entry capacity $\ge \text{max-outstanding} + \text{max-input-window}$ and retained-byte capacity $\ge \text{max-retained-command-bytes}$ (where admission enforces both count and encoded-byte credit budgets against this ceiling so byte-based eviction can never discard an undrained command).
4. **Pre-startup cursor minting:** Mint initial cursors (`:dao.stream/oldest` on newly created streams and session-owned projections, `:dao.stream/newest` on caller-supplied shared streams) for `:control`, `:frames`, and `:signals` **before** invoking the backend constructor so no startup failure, capability advertisement, or early lifecycle fact can be missed.
5. **Backend startup & rollback:** Invoke the selected backend constructor with the internal writers, command reader, admission ceilings, and policy/lease handles. If synchronous construction fails, **close only owned streams and projections**, tear down any partial helper process/profile/GPU allocations, and return the failure outcome.
6. **Synchronous return:** Return a DaoStream outcome map exposing a **composition-owned `:session` lifecycle handle** (never exposing raw `close!` on principal writers):

```clojure
{:dao.stream/outcome :dao.stream/ok
 :browser/id         browser-id         ;; stable logical session ID
 :browser/generation 1                  ;; positive integer, increments on recovery
 :session            session-handle     ;; owner-only lifecycle handle (close!, mint-principal-writer!, mint-principal-reader!)
 :control            control-reader     ;; session-owned owner projection IDaoStreamReader (authoritative for termination)
 :control-cursor     control-cursor
 :frames             frames-reader      ;; IDaoStreamReader
 :frames-cursor      frames-cursor
 :signals            signals-reader     ;; IDaoStreamReader
 :signals-cursor     signals-cursor}
```

Asynchronous readiness is communicated on `:control` via `:browser/ready` (carrying `:engine/resolved`, `:engine/capabilities`, `:session/grants`, `:negotiated/ui-realizations`, and `:output/effective-mode`) or `:browser/acquisition-failed` followed by `:browser/closed`.

### 2.2 Executable Bounded Retention & Backpressure

A single 1280 × 800 `@2x` RGBA8 frame is ~15.6 MiB (~938 MiB/s at 60 fps). Furthermore, live `dao.stream.ringbuffer` evicts oldest values and returns `:dao.stream/ok` to the writer without notifying it of lagging observers, while `memory_log` is unbounded and advancing a cursor never frees retained DaoStream history. Accordingly, **reliable delivery is never derived from ring eviction**. Each of the four retention domains has an executable contract:

| Domain | Underlying Medium | Executable Bounded Admission & Retirement | Failure / Lag Behavior |
| :--- | :--- | :--- | :--- |
| **Commands (`:in`)** | Bounded `ringbuffer` with entry capacity $\ge \text{max-outstanding} + \text{max-input-window}$ and retained-byte capacity $\ge \text{max-retained-command-bytes}$ | **Session-wide atomic count + encoded-byte credit accounting:** Every principal writer executes one serialized session-wide admission transition: (1) check session/generation validity, (2) verify principal authority, (3) run deduplication (§3.2), (4) validate `:max-command-bytes` and reserve both global + per-principal entry credits and encoded-byte credits (Class A/C against `:max-outstanding` / `:per-principal-max`, Class B against `:max-input-window`, both sharing `:max-retained-command-bytes`), (5) `append!` to `:in`, and (6) roll back reservations and any new dedup ledger entry if `append!` returns a non-`:dao.stream/ok` outcome. The single host drainer releases Class A/C count + byte credits on terminal disposition, and releases Class B input-window count + byte credits whenever a Class B record is retired (including rejected stale or policy-denied input). | Exhausted count or byte credits return `{:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}` **before** appending. Because both entry count and encoded bytes are reserved atomically across all principals against `:in`'s configured ceilings, neither entry-based nor byte-based eviction can ever discard an undrained command. |
| **Control & Results (`:control`)** | Underlying bounded `ringbuffer` (capacity $\ge 2 \times \text{max-outstanding} + 4$ reserved terminal slots) or caller-supplied bounded destination, plus **session-owned owner & principal reader projections** (`:owned? true`) | **Conservative Phase 0 gap handling + session-owned termination:** Writers never assume ringbuffer `:dao.stream/ok` guarantees a stalled reader saw older entries. (a) On `:dao.stream/gap` on any `:control` reader (or `:dao.stream/end` on a session-owned projection without a preceding `:browser/closed`), the observer **never inspects transport cursor internals** and **never infers non-execution or auto-retries**; it conservatively invalidates **all** unresolved requests known to that observer for the current `:browser/generation` as `:disposition-lost`, and may then terminate or open a fresh projection. (b) If a projection interpreter observes a source `:dao.stream/gap` or fails to append to its projection stream, it closes that projection writer so downstream readers observe `:dao.stream/end` deterministically. (c) Any non-`:dao.stream/ok` `append!` to `:control` triggers catastrophic failure (§7.2). | Frame traffic can never evict `:control`. Stalled or desynced readers deterministically invalidate unresolved requests without comparing cursor internals; broken or borrowed sinks still terminate every session-owned projection cleanly. |
| **Visual Frames (`:frames`)** | Bounded `ringbuffer` with declared `:max-entries` and `:max-retained-bytes` | **Two-stage bounded delivery:** (1) pre-deposit latest-frame coalescing inside the host handler when the compositor lags (incrementing `:frame/seq` and `:frame/dropped-count` without mutating append-only history); (2) `:evict-oldest` ring eviction on `:frames`. | Lagging `:frames` readers observe `:dao.stream/gap`, invalidate delta bases, and request a keyframe (§5.2). Unadopted GPU leases evicted before import are retired by the provider (§5.3). |
| **Diagnostics (`:signals`)** | Independently bounded `:evict-oldest` `ringbuffer`; declared `:max-diagnostic-bytes` (default 4096 B) | Oversized diagnostic details truncate to `:browser.signal/detail-omitted` (matching `dao.nao.wgpu.boundary/deposit!`). | Never blocks `:in`, `:control`, or `:frames`. |

---

## 3. Versioned Protocol, Command Taxonomy & Concurrency

### 3.1 Closed Message Envelope

Every record on `:in`, `:control`, `:frames`, and `:signals` is an immutable map carrying a closed, versioned envelope. Nested operation selectors use op-specific keywords (e.g., `:history/action`, `:cookies/action`) and never collide with the outer discriminator:

```clojure
;; Command envelope (:in)
{:dao.stream.browser/v  1
 :dao.stream.browser/op :browser/navigate
 :browser/id            browser-id
 :browser/generation    1
 :browser/principal     principal-id        ;; stamped/validated by trusted writer projection
 :browser/req-id        [principal-id 42]   ;; mandatory for Class A & Class C
 :browser/payload       {:url "https://example.com" :headers {}}}

;; Event / disposition envelope (:control, :frames, :signals)
{:dao.stream.browser/v  1
 :dao.stream.browser/ev :browser/nav-result
 :browser/id            browser-id
 :browser/generation    1
 :browser/seq           108                 ;; monotonic per-stream sequence
 :browser/principal     principal-id        ;; echoed for principal-scoped result routing
 :browser/req-id        [principal-id 42]   ;; echoed for correlated Class A/C dispositions
 :browser/payload       {:nav/id 7 :doc/gen 3 :status :complete :url "https://example.com"}}
```

### 3.2 Three-Class Command Taxonomy, Deduplication & Arbitration

Every `:in` operation belongs to **exactly one** of three classes:

1. **Class A — Correlated Requests:** Require `[principal-id local-seq]` `:browser/req-id` with strictly monotonic positive `local-seq` per principal. Each accepted Class A request produces **exactly one** terminal disposition on `:control` (its op-specific result event, `:browser/refused`, `:browser/cancelled`, `:browser/superseded`, or `:browser/timed-out`), unless invalidated in bulk by terminal session settlement (§7.2).
2. **Class B — Unacknowledged Input (`:browser/input`):** Continuous hardware/synthetic input. Admission failures return synchronous DaoStream outcomes (`:dao.stream/full`, `:dao.stream/refused`, `:dao.stream/invalid-value`). Post-admission generation mismatches or policy denials emit an operational diagnostic on `:signals` (`:browser.signal/stale-input` / `:browser.signal/policy-denied`) and produce **no** `:control` disposition.
3. **Class C — Session Lifecycle Operations:**
   - `:browser/close` (correlated protocol request on `:in`, requiring owner/admin grant; terminal fact is `:browser/closed` or `:browser/refused`).
   - Owner `close!` on `:session` (synchronous local lifecycle transition, §7.2).

**Separate ID domains:** `:browser/id` + `:browser/generation` (session incarnation), `:browser/req-id` (command), `:nav/id` (navigation), `:doc/gen` (document generation), `:net/id` (engine network request), `:dialog/id` (dialog), `:rule/id` (interception rule), `:viewport/gen` (resize/DPI incarnation), `:output/gen` (output-mode incarnation).

**Bounded deduplication & monotonic sequence policy (admission-time refusal):** The host maintains a bounded per-principal deduplication ledger (last $K = 256$ accepted `local-seq` values and canonical CBOR digests) plus each principal's high-water `local-seq`. Admission evaluates rules in strict precedence order so **every `:dao.stream/ok` returned by `append!` corresponds 1-to-1 to one new observable position on `:in`**:
1. **Stale generation:** Mismatched `:browser/generation` is rejected at admission with `{:dao.stream/outcome :dao.stream/refused :browser/reason :stale-generation}` (nothing appended).
2. **Identical duplicate inside window (in-flight or completed):** Takes precedence over the below-high-water rule. Rejected **at admission** with `{:dao.stream/outcome :dao.stream/refused :browser/reason :duplicate-req-id}` — nothing is appended to `:in`, no credit is consumed, and no second execution or `:control` disposition occurs.
3. **Conflicting duplicate inside window (same `req-id`, different canonical CBOR digest):** Rejected at admission with `{:dao.stream/outcome :dao.stream/invalid-value :browser/reason :conflicting-req-id}` (nothing appended).
4. **Below high-water mark / evicted from window (`local-seq <= high-water-seq` and not in window):** Rejected at admission with `{:dao.stream/outcome :dao.stream/refused :browser/reason :stale-req-id}` (nothing appended).
5. **New monotonic request (`local-seq > high-water-seq`):** Proceeds to atomic count + byte credit reservation and `append!` to `:in` (§2.2).

**Deterministic human takeover & supersession:**
- Concurrent `:browser/navigate` or `:browser/history` supersedes any in-flight navigation (prior nav terminates with `:browser/superseded {:superseded-by req-id}`).
- Under `:arbitration :human-preempts`, human pointer-down or key-down from the trusted `:gui-shell` principal acquires `:takeover/lock`, **immediately cancelling** in-flight automation `:browser/act`/`:browser/navigate` commands (`:browser/cancelled {:reason :human-takeover}`) and refusing new conflicting automation commands (`:browser/refused {:reason :human-takeover}`) until `:gui-shell` or the `:session` owner explicitly executes `:browser/takeover {:takeover/action :release}`.

### 3.3 Complete Command & Event Vocabulary

| Class | Command (`:dao.stream.browser/op`) | Key Payload Fields | Exact Terminal Outcome (`:control`) |
| :--- | :--- | :--- | :--- |
| **A** | `:browser/navigate` | `:url`, `:headers` | `:browser/nav-result` (`:nav/id`, `:doc/gen`, `:status`, `:url`, `:title`) + incremental `:browser/nav-state` |
| **A** | `:browser/history` | `:history/action` (`:back` \| `:forward` \| `:reload` \| `:stop`) | `:browser/history-result` (`:ok?`, `:nav/id`, `:doc/gen`, `:reason`) |
| **A** | `:browser/resize` | `:foreign/id`, `:attachment/gen`, `:width`, `:height`, `:scale` | `:browser/resize-result` (`:attachment/gen`, `:viewport/gen`, `:width`, `:height`, `:scale`) |
| **A** | `:browser/set-output` | `:output/mode` (`:none` \| `:rgba-bytes` \| `:gpu-texture`) | `:browser/set-output-result` (`:effective-mode`, `:output/gen`, `:reason`) |
| **A** | `:browser/request-keyframe` | `:attachment/gen` | `:browser/keyframe-result` (`:ok?`, `:frame/seq`) or `:browser/refused` (`:reason :output-disabled` \| `:stale-attachment`) |
| **A** | `:browser/takeover` | `:takeover/action` (`:acquire` \| `:release`) | `:browser/takeover-result` (`:holder`, `:active?`) |
| **A** | `:browser/query-a11y` | `:doc/gen` (opt), `:root`, `:max-depth`, `:max-bytes` | `:browser/a11y-tree` (`:doc/gen`, `:frame/id`, `:nodes`, `:truncated?`) |
| **A** | `:browser/query-dom` | `:doc/gen` (opt), `:selector`, `:attrs`, `:max-bytes` | `:browser/dom-result` (`:doc/gen`, `:frame/id`, `:nodes`, `:truncated?`) |
| **A** | `:browser/act` | `:doc/gen`, `:frame/id`, `:ref`, `:act/action` (`:click` \| `:fill` \| `:select` \| `:scroll-into-view`), `:value` | `:browser/act-result` (`:ok?`, `:doc/gen`, `:reason`) |
| **A** | `:browser/eval` | `:doc/gen` (opt), `:frame/id`, `:js`, `:await?`, `:timeout-ms`, `:max-bytes` | `:browser/eval-result` (`:ok?`, `:doc/gen`, `:value`, `:error`) |
| **A** | `:browser/snapshot` | `:format` (`:png` \| `:rgba` \| `:pdf`), `:full-page?`, `:max-bytes` | `:browser/snapshot-result` (`:format`, `:pixel-desc`, `:bytes` \| `:hash`) |
| **A** | `:browser/cookies` | `:cookies/action` (`:get` \| `:set` \| `:clear`), `:origin`, `:filter`, `:cookie` | `:browser/cookies-result` (`:ok?`, `:cookies`, `:reason`) |
| **A** | `:browser/intercept` | `:intercept/action` (`:add` \| `:remove` \| `:replace` \| `:list`), `:rule/id`, `:pattern`, `:disposition` (`:allow` \| `:block` \| `:mock`), `:response` | `:browser/intercept-result` (`:ok?`, `:rule/id`, `:rules`, `:reason`) |
| **A** | `:browser/post-message` | `:target-origin`, `:target-doc-gen` (opt), `:target-frame-id` (opt), `:channel`, `:payload` | `:browser/post-message-result` (`:ok?`, `:reason`) |
| **A** | `:browser/dialog-reply` | `:dialog/id`, `:accept?`, `:text`, `:selected-index`, `:host-file/refs` | `:browser/dialog-reply-result` (`:dialog/id`, `:ok?`, `:reason`) |
| **B** | `:browser/input` | `:foreign/id`, `:attachment/gen`, `:origin/seq`, `:input/synthetic?`, `:packet` | None on `:control` (unconsumed wheel emits `:browser/gesture-yield` on `:control`; errors go to `:signals`) |
| **C** | `:browser/close` | `{}` | `:browser/closed` (`:reason :requested`, `:settled/generation`) or `:browser/refused` |

Unsolicited domain and UI-feedback events on `:control`: `:browser/ready`, `:browser/acquisition-failed`, `:browser/nav-state`, `:browser/console`, `:browser/network` (keyed by `:net/id`), `:browser/dialog`, `:browser/message`, `:browser/cursor` (`:foreign/id`, `:attachment/gen`, `:cursor/kind`), `:browser/ime-caret` (`:foreign/id`, `:attachment/gen`, `:active?`, `:rect [x y w h]`), `:browser/gesture-yield` (`:foreign/id`, `:attachment/gen`, `:origin/seq`, `:axis`, `:delta`, `:velocity`), `:browser/popup-state`, `:browser/failed`, `:browser/recovering`, `:browser/closed`.

---

## 4. Security, Per-Principal Authority (`ShiBi` & `dao.lease`), and Trust Boundaries

### 4.1 Authority Projections & Separation of Concerns

`dao.stream.browser` enforces the repository's three distinct authority contracts (`dao.shibi.md`, `dao.stream.middleware.md`, `src/cljc/dao/lease.cljc`, `dao.nao.wgpu.md`) while accounting for `dao.stream.middleware/wrap`'s exact live behavior (`src/cljc/dao/stream/middleware.cljc:177–214`):

1. **Owner-only `:session` lifecycle handle (closing `close!` bypass):** `dao.stream.middleware/wrap` delegates `descriptor` and `close!` unchanged without consulting middleware. Therefore, **principal writer projections never implement `IDaoStreamClosable`**. Only the composition-owned `:session` handle can invoke `close!`.
2. **Per-principal writer projections with trusted attribution:** Composition mints one writer projection per principal via `mint-principal-writer!(session, {:principal id :kind (:gui-shell | :automation | :system) :lease lease-ref})`. Each projection routes through the **session-wide atomic admission gate** (§2.2), invoking `dao.stream.middleware/apply-request` with the **trusted `principal-ctx`** (never `{}`), stamping `:browser/principal`, validating that `:browser/req-id` is `[principal-id local-seq]` with positive integer `local-seq`, and stamping `:input/synthetic?` strictly from `:kind` (`false` only for `:gui-shell`; `true` for all other principals—guest-supplied values are rejected).
3. **Session-owned owner & principal-scoped reader projections (read-side authorization & termination):** Because a `gate` on `next` cannot inspect an unread event payload or filter positions without breaking `dao.stream.middleware`'s position rule—and because caller-supplied `:control` destinations remain open after catastrophic failure—`open!` always exposes a **session-owned owner `:control` projection** and composition isolates sensitive results (`:browser/cookies-result`, `:browser/eval-result`, `:browser/snapshot-result`, `:browser/dom-result`, `:browser/a11y-tree`, `:browser/network`, `:browser/message`) via **session-owned principal reader projections** (`mint-principal-reader!(session, principal-id)`). Each projection interpreter reads the underlying `:control` stream and appends only authorized facts onto its dedicated session-owned projection stream; on source `:dao.stream/gap`, projection sink failure, or catastrophic session failure, the session closes the projection writer so readers observe `:dao.stream/end` deterministically (§7.2).
4. **Discharge-time ShiBi + `dao.lease` revalidation:** The single command-draining host interpreter re-runs `(verify decision principal-ctx cmd)` and checks `dao.lease` tenure validity immediately before discharging each queued command, **failing closed** on `:dao.stream.middleware/none` and `:dao.stream.middleware/ended`. Until ShiBi's global capability engine is implemented, composition supplies allow-list or pre-shared policies through the exact same `gate`/`verify` seam (`dao.shibi.md`).
5. **GPU provider leases:** Govern native shared-texture custody (§5.3) and are completely separate from ShiBi and `dao.lease`.

**Effective permissions:**
$$\text{Effective Grants} = \text{Requested Features} \cap \text{Engine Capabilities} \cap \text{Active Authorization} \cap \text{Valid Lease}$$

`:browser/ready` advertises `:engine/capabilities` separately from `:session/grants`. Absent or invalid authority defaults to **deny** for all privileged operations. On lease expiry or revocation, in-flight privileged operations (`:browser/eval`, `:browser/intercept`, pending dialogs) are cancelled and the session attenuates or tears down per policy.

### 4.2 Browser-Initiated Effect & Origin Enforcement Matrix

Every host engine adapter **must** enforce policy across all browser-initiated vectors and **fail closed** (refuse the grant at `open!` or cancel with `:browser.signal/policy-denied`) for any vector it cannot intercept:

| Effect Vector | Required Engine-Level Enforcement |
| :--- | :--- |
| Top-level navigation & redirects | Check initial URL and **every** HTTP 3xx / meta-refresh / JS (`location.assign`, `history.pushState`) / history navigation against allowed schemes, canonical `(scheme, host, port)`, and opaque-origin rules. |
| Subframes, subresources & workers | Enforce origin/URL policy on `<iframe>` loads, `fetch`/`XHR`, WebSockets, `<script>`/`<img>`, Web Workers, and Service Workers. |
| Popups & new windows | Intercept `window.open` / `target="_blank"`; deny by default unless policy explicitly grants popup creation. |
| Network destinations | Where policy restricts private/loopback/metadata IP ranges (SSRF protection), enforce at resolved socket/DNS level or via an authorized proxy. |
| Filesystem, clipboard & profiles | Guests **never** pass raw host paths (`:persist-dir`, `:browser/drop` paths, file-picker paths). Composition passes opaque `:profile/handle` and `:host-file/ref` tokens resolved solely by the trusted host adapter. |
| Ephemeral profiles | `:profile :ephemeral` requires an engine-verified storage contract covering caches, cookies, IndexedDB, logs, crash dumps, and temp files. No backend may claim zero disk persistence without verifying those paths. |
| Permission prompts & APIs | Geolocation, camera, microphone, notifications, clipboard-read, and WebGPU prompts deny by default unless explicitly granted. |

### 4.3 Page Bridge & Automation Trust Boundary

- **Engine-attested page messages (`:browser/message`):** When page JS calls `window.dao.emit(channel, payload)`, the host adapter attaches **engine-attested** `:origin`, `:frame/id`, `:doc/gen`, and `:execution-world` (never trusting JS-supplied metadata). The bridge is only injected on explicitly authorized origins and channels, enforces canonical CBOR depth/size/rate caps, and confers zero implicit authority.
- **Targeted host-to-page messages (`:browser/post-message`):** Requires `:target-origin` (and optional `:target-doc-gen` / `:target-frame-id`). If the frame has navigated to a different origin or document generation before delivery, the host refuses delivery with `:browser/post-message-result {:ok? false :reason :origin-mismatch}` (or `:stale-doc-gen`).
- **Document-scoped automation refs:** Every node ref returned by `:browser/query-a11y` and `:browser/query-dom` is an opaque handle bound to `(:doc/gen, :frame/id, :ref)`. `:browser/act` checks `:doc/gen` and `:frame/id` atomically at execution; stale or detached refs fail with `:browser/act-result {:ok? false :reason :stale-doc-ref}`.
- **Bounded & cancellable `:browser/eval`:** Must enforce engine-level execution interruption (e.g., V8 `TerminateExecution` / JS interrupt callback) on `:timeout-ms` or revocation—not merely discarding a late promise—plus bounded result serialization (`:max-bytes`).
- **Synthetic input privilege isolation:** Input stamped `:input/synthetic? true` by a non-`:gui-shell` projection never satisfies privileged user-gesture requirements (fullscreen, clipboard write, file picker, popup) unless explicitly enabled by policy.

---

## 5. Visual Composition, G9 Mapping, Pixel Contract & GPU Custody

### 5.1 Normative Browser ↔ G9 Translation Table

The Browser-to-G9 interpreter translates between the GUI lifecycle owner's G9 `:foreign-surface/*` streams (`dao.postgraphics.v7.md` §4.2, `src/cljc/dao/gui/event/foreign.cljc`) and `dao.stream.browser`. It **consumes** `:foreign/id` and `:attachment/gen` from `:foreign-surface/attach` (never minting them) and uses existing `:draw/image {:image/source [:external :foreign/id]}` / `:draw3d/mesh {:texture/source [:external :foreign/id]}` and `:wgpu/import-external-texture`.

**Domain-separation & entry-point rules:**
- **Single outgoing G9 `:seq` domain:** Because `:control` and `:frames` have independent per-stream `:browser/seq` counters, the Browser-to-G9 interpreter owns a single monotonic outgoing G9 `:seq` counter across all emitted `:foreign-surface/*` events, preserving `{:source/stream (:control | :frames) :source/seq browser-seq}` as provenance metadata.
- **Separated `:browser/req-id` vs. G9 `:req/id`:** The interpreter allocates `:browser/req-id` strictly from the `:gui-shell` principal's normal positive monotonic allocator (`[:gui-shell local-seq]`) and maintains a bounded correlation map `{[:gui-shell local-seq] -> g9-req-id}` so non-numeric or non-monotonic G9 `:req/id` values never violate the browser request-ID contract or collide with other `:gui-shell` commands.
- **Public renderer entry point:** External texture imports and `:foreign-surface/detach` route through the public `dao.postgraphics.wgpu-renderer/handle-effect` entry point (never private `external-effect`), preserving device-epoch handling.
- **Attach to an already-ready session:** If `:foreign-surface/attach` arrives after `:browser/ready` has already been observed on `:control`, the interpreter immediately synthesizes and emits `:foreign-surface/capabilities` (using the adopted `:foreign/id`, `:attachment/gen`, next outgoing G9 `:seq`, and cached ready/output capabilities) before forwarding frames.

| Direction | Source Record | Target Record | Generation, Sequence & Correlation Mapping |
| :--- | :--- | :--- | :--- |
| G9 → Browser | `:foreign-surface/attach` (`:req/id`, `:foreign/id`, `:attachment/gen`, `:width`, `:height`, `:scale`) | Binds visual attachment + `:browser/resize` (`:browser/req-id [:gui-shell local-seq]`) | Adopts `:foreign/id` & `:attachment/gen`; records `[:gui-shell local-seq] -> :req/id`; emits `:foreign-surface/capabilities` immediately if session is already ready |
| G9 → Browser | `:foreign-surface/resize` (`:req/id`, `:foreign/id`, `:attachment/gen`, `:width`, `:height`, `:scale`) | `:browser/resize` (`:browser/req-id [:gui-shell local-seq]`) | Echoes `:attachment/gen`; increments `:viewport/gen`; records correlation to G9 `:req/id` |
| G9 → Browser | `:foreign-surface/input` (`:foreign/id`, `:origin/seq`, `:attachment/gen`, `:packet`) | `:browser/input` (`:input/synthetic? false`) | Preserves `:origin/seq` and `:attachment/gen` |
| G9 → Browser | `:foreign-surface/focus` (`:foreign/id`, `:attachment/gen`, `:focused?`) | `:browser/input` (`:packet {:input/kind :focus :focused? ...}`) | Preserves `:attachment/gen` |
| G9 → Browser | `:foreign-surface/ime` (`:foreign/id`, `:attachment/gen`, `:phase`, `:text`, `:selection`) | `:browser/input` (`:packet {:input/kind :ime ...}`) | Preserves `:attachment/gen` |
| G9 → Browser | `:foreign-surface/detach` (`:req/id`, `:foreign/id`, `:attachment/gen`) | Detaches visual binding, invalidates `:attachment/gen`, releases pending external texture | Dispatched through public `wgpu-renderer/handle-effect` (`:foreign-surface/detach`) |
| Browser → G9 | `:browser/ready` / `:browser/set-output-result` | `:foreign-surface/capabilities` (`:foreign/id`, `:attachment/gen`, `:seq`, `:mode`, `:features`, `:source/stream`, `:source/seq`) | Assigns next interpreter G9 `:seq` with `:control` provenance; `:mode` is `:external-texture` or `:platform-view` |
| Browser → G9 | `:browser/frame` (`:frame/seq`, `:pixel/width`, `:pixel/height`, `:pixel/scale`, `:frame/payload`) | `:foreign-surface/frame-ready` (`:foreign/id`, `:attachment/gen`, `:seq`, `:frame-seq`, `:width`, `:height`, `:scale`, `:frame/payload`, `:source/stream`, `:source/seq`) | Assigns next interpreter G9 `:seq` with `:frames` provenance; maps `:frame/seq` → `:frame-seq` |
| Browser → G9 | `:browser/cursor` (`:cursor/kind`) | `:foreign-surface/cursor` (`:foreign/id`, `:attachment/gen`, `:seq`, `:cursor/kind`, `:source/stream`, `:source/seq`) | Assigns next interpreter G9 `:seq`; echoes bound `:foreign/id` and `:attachment/gen` |
| Browser → G9 | `:browser/ime-caret` (`:active?`, `:rect`) | `:foreign-surface/ime-rect` (`:foreign/id`, `:attachment/gen`, `:seq`, `:rect`, `:source/stream`, `:source/seq`) | Assigns next interpreter G9 `:seq`; suppressed when unfocused or `:attachment/gen` stale |
| Browser → G9 | `:browser/gesture-yield` (`:origin/seq`, `:axis`, `:delta`, `:velocity`) | `:foreign-surface/gesture-yield` (`:foreign/id`, `:attachment/gen`, `:seq`, `:origin/seq`, `:axis`, `:delta`, `:velocity`, `:source/stream`, `:source/seq`) | Assigns next interpreter G9 `:seq`; correlated via `dao.gui.event.foreign/correlate` |
| Browser → G9 | `:browser/refused` (`:reason :unsupported`) | `:foreign-surface/unsupported` (`:foreign/id`, `:attachment/gen`, `:seq`, `:req/id`, `:reason`, `:source/stream`, `:source/seq`) | Assigns next interpreter G9 `:seq`; recovers G9 `:req/id` from the bounded correlation map |

### 5.2 Normative CPU Pixel Descriptor, Unambiguous Delta Layout & Visual Incarnation

Every CPU-transported `:browser/frame` carries a closed, validated pixel descriptor and full **visual incarnation tuple** (`:browser/generation`, `:foreign/id`, `:attachment/gen`, `:viewport/gen`, `:output/gen`). **Canonical format is `:rgba8-unorm`, sRGB color space, straight alpha, top-left origin** (matching `dao.postgraphics.wgpu` source-over blending). Backends delivering BGRA (e.g., CEF `OnPaint`) or premultiplied alpha **must** convert into an owned immutable byte buffer **before returning from the paint callback**:

```clojure
{:browser/generation  1
 :foreign/id          :browser/main
 :attachment/gen      3
 :viewport/gen        5              ;; increments on every accepted :browser/resize or scale change
 :output/gen          2              ;; increments on every :browser/set-output or GPU-fallback transition
 :pixel/format        :rgba8-unorm
 :pixel/color-space   :srgb
 :pixel/alpha         :straight
 :pixel/origin        :top-left
 :pixel/width         2560           ;; physical pixels
 :pixel/height        1600
 :pixel/scale         2.0
 :pixel/bytes-per-row 10240          ;; validated >= width * 4
 :frame/seq           42             ;; monotonic per (:attachment/gen, :viewport/gen, :output/gen)
 :frame/kind          :delta         ;; :full | :delta
 :frame/base-seq      41             ;; required iff :frame/kind is :delta
 :frame/dropped-count 0              ;; pre-deposit coalesced frames since base-seq
 :frame/dirty-rects   [[0 0 128 64]] ;; non-empty physical-pixel [x y w h] within [0..width, 0..height]
 :frame/payload       {:cbor/bytes frozen-bytes}} ;; or {:hash/algorithm :blake3 :hash/hex "..."}
```

- **Frozen backing-image layout (no delta-packing ambiguity):** For **both** `:frame/kind :full` and `:frame/kind :delta`, `:frame/payload` carries **one complete physical-pixel backing image** of exact byte length `(* :pixel/bytes-per-row :pixel/height)`. For `:frame/kind :delta`, `:frame/dirty-rects` selects the changed sub-rectangles within that backing image so the GPU uploader may issue targeted sub-region `write_texture` copies from `(x * 4 + y * bytes-per-row)` (or upload the full backing image). Consumers reject any frame whose payload length, stride, or dirty-rect bounds violate this rule.
- **Incarnation fencing & delta resync:** Any change in `:browser/generation`, `:attachment/gen`, `:viewport/gen`, `:output/gen`, or `:device-epoch` invalidates the prior delta base and **requires** a `:frame/kind :full` frame. Delayed frames carrying an older incarnation are dropped before upload. Missing `:frame/base-seq` (after `:dao.stream/gap` or device loss) rejects the delta and triggers `:browser/request-keyframe`.

### 5.3 Host-Owned GPU Provider Lease Custody (Pre-Import & Post-Import)

Raw OS handles (`IOSurfaceRef`, `DMA-BUF fd`, `DXGI HANDLE`) never cross `dao.stream` (`datom.world.abi.md` §3). Moreover, `native/jolt-wgpu` rejects external imports without a registered native provider (`native/jolt-wgpu/src/batch/flat.rs`), and engine APIs such as CEF 142 `CefRenderHandler::OnAcceleratedPaint` restrict shared-texture validity to the callback scope.

`:output :gpu-texture` is realized **only** through a host-owned GPU provider protocol aligned with `dao.nao.wgpu.boundary` (`:dao.nao.wgpu/action :put :dao.nao.wgpu/kind :import :dao.nao.wgpu/lease ...`) with explicit **pre-import and post-import custody**:

```text
pending (provider-owned unadopted lease, bounded pending-adoption cap)
  ├── atomic transition: pending ──► retired   (coalesced, watermark-evicted, rejected, detached, or torn down)
  │     └── native resource released immediately; subsequent adoption rejected without touching native resource
  └── atomic transition: pending ──► adopting  (single importer begins acquisition; provider retains custody)
        ├── definite import rejection                  ──► retired (provider-abandon-retire)
        ├── :dao.nao.wgpu/acceptance-unknown           ──► pinned until ownership resolves or teardown is proven
        └── import accepted ──► adopted (gpu-owned in dao.nao.wgpu.boundary)
              └── completion + :provider-fence / proven teardown ──► :return-lease ──► retired
```

1. **Callback-safe acquisition:** Inside the engine paint callback, the provider either acquires a legally retainable OS handle (incrementing refcount / duping fd / duplicating shared handle) or copies into a provider-owned surface **before the callback returns**.
2. **Single-acquisition & atomic state-transition rule:** Exactly **one** designated importer (the Browser-to-G9 / `dao.nao.wgpu` bridge) may adopt a `:local/token` / `:dao.nao.wgpu/lease`, and adoption serializes against provider retirement via one authoritative atomic state transition (`pending -> adopting -> adopted` vs. `pending -> retired`). While in `adopting`, the provider retains custody and cannot concurrently release the native resource; a definite rejection transitions the token to `retired`, while `:dao.nao.wgpu/acceptance-unknown` pins it until evidence resolves ownership or teardown is proven. Any adoption attempt on an already-`retired` token is rejected atomically without touching native resources. Other observers on `:frames` may read frame metadata without importing the token.
3. **Pre-import abandonment retirement & independent watermark evidence:** The provider tracks all minted, unadopted leases in a bounded `pending-adoption` table (capped at `max-unadopted-leases`). Whenever a newer frame supersedes a `pending` frame, an explicit retention watermark passes a `pending` frame, the importer rejects/drops it, or the session/attachment detaches or tears down, the provider atomically transitions `pending -> retired` and releases the native resource without waiting for `dao.nao.wgpu` `:return-lease`. Eviction watermark evidence is derived from explicit ringbuffer oldest-retained-position metadata or a provider-owned bounded frame-slot ring—**never** inferred from a generic ring writer receiving `:dao.stream/ok`.
4. **Post-import synchronization & retirement:** Once in `adopted`, the lease is charged against `:max-leases` and import byte budgets, pinned across in-flight submissions (including `:dao.nao.wgpu/acceptance-unknown` and device loss), and retired **exactly once** via `:return-lease` after `:provider-fence` or proven teardown.
5. **Local-only enforcement & no assumed zero-copy:** `:local/token` is rejected over non-local transports (`wgpu-renderer/handle-effect`). Zero-copy availability is proved per `(engine, version, OS, GPU backend)` in Phase 3A; otherwise `open!` / `:browser/set-output` falls back to `:rgba-bytes` and emits `:browser.signal/gpu-fallback`.

---

## 6. Input Routing, Popups & Dialogs (`dao.gui.event` + SDL3)

### 6.1 Canonical Input Pipeline

All human input flows strictly through `dao.gui.event` (`dao.gui.event.v2.md`, `src/cljc/dao/gui/event/foreign.cljc`):

```text
SDL3 host observations → canonical runtime-input → dao.gui.event reducer
  → :foreign-surface/{input,focus,ime,resize} → Browser-to-G9 Adapter → :in
```

- **Coordinate spaces:** Explicitly distinguish SDL window coordinates, physical framebuffer pixels, GUI logical coordinates, 3D mesh-local UV coordinates, and CSS viewport coordinates. Y-axis orientation and DPI rounding are applied once by `dao.gui.event` / the adapter.
- **Pointer & capture:** Every pointer packet carries `:pointer/id`, `:pointer/contact` (`:mouse` \| `:touch` \| `:pen`), `:phase` (`:hover` \| `:down` \| `:move` \| `:up` \| `:cancel`), `:button`, `:buttons`, `:keymods`, and `:attachment/gen`. Pointer-down capture, focus-loss cancellation, and overlay precedence are owned exclusively by `dao.gui.event`.
- **Keyboard & IME:** Separate physical key events (`:scancode`, `:keycode`, `:keymods`, `:down?`, `:repeat?`) from committed text and IME composition (`:phase` `:preedit` \| `:commit` \| `:cancel`, `:text`, `:selection` in **Unicode scalar indices**). Never double-insert committed text from both `:keyboard` and `:ime`. Reverse `:browser/ime-caret` maps to `:foreign-surface/ime-rect` (gated by active focus and `:attachment/gen`).
- **Wheel & gesture yield:** Wheel events carry `:origin/seq` and `:attachment/gen`; unconsumed scroll emits `:browser/gesture-yield` → `:foreign-surface/gesture-yield` correlated via `dao.gui.event.foreign/correlate`.
- **SDL3 prerequisite:** `src/cljc/dao/sdl3/events.cljc` currently decodes keyboard, mouse motion/buttons, resize, scale, focus, and quit (`SDL_Event` types 256, 518–532, 768–769, 1024–1026). Adding SDL3 wheel, text-input, and IME editing decoders in `dao.sdl3` / `sdl3.jolt` is an explicit Phase 2 prerequisite.

### 6.2 Popups vs. Dialogs (Single Negotiated Realization)

`<select>` dropdowns, date/color/file pickers, and JS dialogs (`alert`, `confirm`, `prompt`) must **never** be realized twice. On `:browser/ready`, the session negotiates **exactly one** realization per interaction kind: `:engine-popup`, `:host-dialog`, or `:unsupported`:

- **`:engine-popup` (child G9 surface):** Requests a child `:foreign/id` + `:attachment/gen` from the G9 lifecycle owner linked to `:parent/foreign-id`, reporting `:rect` in parent logical coordinates, clipping/overflow policy, z-order above the parent quad, keyboard/pointer routing, and deterministic dismissal/detach.
- **`:host-dialog` (control-stream dialog):** Emits `:browser/dialog` with unique `:dialog/id` and `:doc/gen`. Exactly one reply is accepted per `:dialog/id`; duplicates are rejected, timeouts default-deny (`:accept? false`), and navigation or session close automatically cancels pending dialogs.

### 6.3 Removal of Direct SDL3 Fast Path

The r1 proposal's optional SDL3-to-engine bypass in `native/jolt-wgpu` is **removed** from the commissionable design. Any future native-side input optimization requires measured latency evidence and must prove full equivalence to the canonical pipeline: preserving input order, validating active routing and `:attachment/gen`, enforcing identical capture/authorization rules, depositing accepted input before externally visible discharge, preventing duplicate execution, and emitting replay-equivalent evidence.

---

## 7. Diagnostics, Lifecycle State Machine & Sound Terminal Settlement

### 7.1 Five Distinct Outcome & Event Classes

1. **Transport outcomes:** Synchronous DaoStream return maps (`:dao.stream/ok`, `:dao.stream/full`, `:dao.stream/refused`, `:dao.stream/invalid-spec`, `:dao.stream/closed`).
2. **Correlated command dispositions (`:control`):** Terminal result per Class A `:browser/req-id`.
3. **Domain & UI-feedback events (`:control`):** Page/UI observations (`:browser/console`, `:browser/nav-state`, `:browser/network`, `:browser/dialog`, `:browser/message`, `:browser/cursor`, `:browser/ime-caret`, `:browser/gesture-yield`, `:browser/popup-state`).
4. **Operational diagnostics (`:signals`):** Non-fatal boundary notices (`:browser.signal/gpu-fallback`, `:browser.signal/policy-denied`, `:browser.signal/frame-dropped`, `:browser.signal/stale-input`, `:browser.signal/unsupported-capability`, `:browser.signal/control-write-failed`, `:browser.signal/process-crashed`).
5. **Terminal lifecycle facts (`:control`):** `:browser/ready`, `:browser/acquisition-failed`, `:browser/failed`, `:browser/recovering`, `:browser/closed`.

### 7.2 Session State Machine, Orderly Close & Catastrophic Settlement

```text
opening ──► ready ──► closing ──► closed
   │          │
   │          ├──► recovering ──► ready (generation + 1)
   │          │         │
   ▼          ▼         ▼
failed ──────────────────────────► closed
```

**Orderly close protocol** (triggered by owner `:session` `close!` or authorized `:browser/close` during `opening`, `ready`, or `recovering`):
1. **Fence admission:** Immediately reject new commands on all principal writers with `:dao.stream/closed`.
2. **Cancel active work:** Interrupt active `:browser/eval`, cancel queued commands, cancel pending `:browser/dialog` entries, and detach active G9 `:attachment/gen` surfaces.
3. **Host teardown:** Terminate browser helper processes, release profile locks, retire unadopted GPU leases, and await or prove teardown for adopted GPU leases.
4. **O(1) authoritative terminal settlement:** Emit **one** authoritative `:browser/closed` fact on `:control` carrying `{:reason (:owner-close | :requested | :failed) :settled/generation g}`. This single generation-wide fact atomically invalidates every previously unsettled Class A/C `:browser/req-id` from generation `g` (without requiring $N$ separate cancellation writes when $N$ requests are pending).
5. **Close owned writers & projections:** During orderly close, ensure healthy session-owned reader projections forward the authorized `:browser/closed` settlement before their projection writers close (failed projections terminate through the evidence-loss contract below). Close only streams and session-owned reader projections with `:owned? true`; never close caller-supplied streams.

**Catastrophic `:control` / `:signals` failure (evidence-loss contract):**
- If `append!` to `:control` fails (destination closed, full, or transport error), the host **never** attempts to emit $N$ individual cancellations onto the broken sink. It immediately enters `:failed` → `:closed`, attempts **one** bounded `:browser.signal/control-write-failed` deposit on `:signals`, executes steps 1–3 and 5 above (closing the session-owned owner `:control` projection writer and all principal reader projection writers while leaving any borrowed `:control` / `:signals` destinations open), and terminates cleanly.
- If **both** `:control` and `:signals` fail (even when both are borrowed caller-supplied streams that remain open), closing all session-owned projection writers guarantees that the owner observer and every principal reader projection reach `:dao.stream/end` deterministically rather than blocking forever in `:dao.stream/blocked`. Observers seeing `:dao.stream/end` or a transport error on `next` without a prior `:browser/closed` treat that as **authoritative terminal evidence loss**, invalidating all outstanding requests for that generation without hanging or fabricating success.

**Generation-fenced crash recovery:** On renderer crash, GPU subprocess crash, browser-process exit, GPU device loss, or remote disconnect: (1) fence admission for the dead `:browser/generation`; (2) settle pending requests via `:browser/failed` or `:browser/recovering` with `:settled/generation g`; (3) invalidate `:doc/gen` refs and G9 `:attachment/gen`; (4) retain adopted GPU leases until `:return-lease` or proven teardown and retire unadopted leases; (5) drop late callbacks from prior generations; (6) re-negotiate capabilities and grants on `generation + 1`; (7) never auto-replay externally effective commands across a crash boundary; (8) close only owned resources.

*Containment note:* Multi-process backends (CEF, WebKit, Gecko) can isolate renderer/GPU subprocess crashes into `:recovering`. In-process engines (`libservo`) cannot contain process-aborting faults inside the host process; callers requiring fault isolation must run `libservo` out-of-process or select a multi-process backend.

---

## 8. Replay Profiles, Cross-Stream Ordering & Sensitive Data Policy

| Profile | Recorded Evidence | Constraints |
| :--- | :--- | :--- |
| **Protocol replay** | Accepted `:in` commands, constructor/admission outcomes, `:control` dispositions/events/lifecycle, `:signals`, coalescing/gap records, and cross-stream order. | Portable across all hosts; no pixel payloads required. |
| **Visual replay** | Protocol evidence plus owned CPU pixel snapshots (`:cbor/bytes` or `dao.jing` BLAKE3 content hashes). | Local `:gpu-handle` / `:local/token` values are **never** durable replay evidence. |
| **Input replay** | Canonical routed input, `:attachment/gen`, `:origin/seq`, focus state, geometry snapshots, and pointer-capture decisions. | Reproduces `dao.gui.event` routing deterministically. |

**Deterministic cross-stream ordering:** Because `:browser/seq` is monotonic per output stream and `:in` carries no `:browser/seq`, the **unified merged recorder** is the sole source of exact protocol replay in Phase 0. It merges observations from `:in`, `:control`, `:frames`, and `:signals` into a single canonical replay log with a monotonic global `:replay/pos`, source stream tag, source `:browser/seq` (when present), and causal references (`:browser/req-id`, `:attachment/gen`, `:origin/seq`). Independently captured per-stream logs are classified as **diagnostic-only / incomplete-order**: when unified `:replay/pos` ordering or required causal evidence is absent, the `:mock` replay runner must report `:replay/incomplete-order` rather than claiming an exact replay.

**Redaction & offline hash content store:** Recording requires explicit policy authorization and supports redacting `:browser/cookies`, auth headers, and `:browser/eval` payloads (marking entries `:replay/redacted true`). For hash-only visual replay, the `:mock` replay runner accepts an in-memory **preloaded authorized content map** (`{blake3-hex -> frozen-bytes}`) at construction so replay executes with zero browser, network, filesystem, or GPU calls; missing or redacted hashes surface explicit `:replay/missing-content` / `:replay/redacted` outcomes.

---

## 9. Pluggable Host Effect Handlers (Status Matrix)

All concrete engine backends below are currently **Proposed** (unverified in this repository; only the Phase 0 `:mock` handler is portable CLJC). Note that `:output :none` suppresses texture handoff to `dao.nao.wgpu` but does **not** guarantee zero GPU usage inside a browser engine unless the engine's own GPU process is disabled.

| Engine | Status | Process Model | Offscreen Texture Path | Platform Reach | Key Host-Boundary Notes |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Mock / Replay** | Proposed (Phase 0) | In-memory CLJC | Synthetic `:rgba-bytes` | JVM, CLJS, CLJD, Jolt | Deterministic protocol, credit, authority, gap, crash, and replay conformance harness. |
| **Chromium (CEF)** | Proposed (Phase 2 / 3A) | Multi-process | CPU `OnPaint` (BGRA→RGBA copy before return); accelerated OSR requires callback-scoped copy or verified retainable handle | macOS, Linux, Windows | Dedicated `browser_subprocess_path` helper binary so CEF never re-execs Jolt/Chez. Full web compat; ~150–250+ MB footprint. |
| **Servo (`libservo`)** | Proposed (Phase 2 / 3A) | In-process Rust (or out-of-process helper) | CPU readback baseline; Metal/Vulkan HAL import subject to Phase 3A proof | macOS, Linux, Windows, Android | Same Rust ecosystem as `native/jolt-wgpu`. In-process mode does not isolate fatal aborts. |
| **WebKit** | Proposed (Phase 3B) | OS service / multi-process | Snapshot bridge or G9 `:platform-view` fallback | macOS, iOS, Linux | Required path on iOS where App Store/JIT rules prohibit bundling CEF or Servo. |
| **Firefox (Gecko / GeckoView)** | Proposed (Phase 3B) | Multi-process | Headless/offscreen surface bridge (`SurfaceTexture` on Android) | Android, Desktop | Standards-compliant; heavier desktop embedding maintenance. |
| **Remote Peer** | Proposed (Phase 3B) | Remote `dao.stream` (`ws`/`http-upgrade`) | `:rgba-bytes` / `dao.jing` hash frames only (`:local/token` rejected) | Any | Projects a remote browser into a local `dao.postgraphics` terminal over G9. |

---

## 10. Phased Commissioning Plan & Falsifiable Acceptance Gates

Phases are independently commissionable in order; Phase 3 is split into **3A (Native GPU Providers)** and **3B (Automation & Alternate Handlers)**.

### Phase 0 — Protocol & Deterministic Mock (`.cljc`)
- **Deliverable:** `dao.stream.browser` versioned schemas, `open!` + `:session` owner handle, per-principal writer/reader projections, interpreter-managed command credits, 4-domain retention wiring, `gate`/`verify` + `dao.lease` discharge checks, O(1) terminal settlement, and portable `:mock` + replay handler.
- **Acceptance gates:**
  1. Closed schemas validate all Class A/B/C commands, dispositions, signals, and lifecycle events; invalid specs fail synchronously with zero side effects.
  2. Constructor failure cleans up owned streams without closing caller-supplied streams; pre-startup cursors observe immediate startup deposits.
  3. **Retention, atomic credits & conservative gap recovery:** Race two principal writers for the last available credit while submitting maximum-size valid commands (plus Class B stale/rejected input); verify zero undrained eviction (count or byte), bounded storage, and portable conservative `:dao.stream/gap` invalidation across interleaved principals without inspecting cursor internals.
  4. **Per-principal authority:** Verify a restricted principal cannot close the session (no `IDaoStreamClosable`), cannot spoof `:browser/principal` or `:input/synthetic? false`, cannot read another principal's private `:browser/cookies-result`/`:browser/eval-result`, and cannot discharge queued commands after lease expiry or ShiBi revocation.
  5. **Deduplication & correlation:** Submit the same `:browser/req-id` before completion, after completion, after dedup-window eviction, with a mismatched digest, and after a generation change; verify every `:dao.stream/ok` corresponds to one observable `:in` position, identical in-window duplicates return `:dao.stream/refused` (`:browser/reason :duplicate-req-id`) with nothing appended (taking precedence over `:stale-req-id`), and zero conflicting dispositions are emitted.
  6. **Orderly close & catastrophic settlement:** Close during `opening`, queued commands, active `eval`, pending `dialog`, and `recovering`, verifying healthy session-owned projections receive `:browser/closed` before their writers close; also keep borrowed `:control` and `:signals` destinations open while forcing every terminal write to fail, and verify every session-owned owner/principal projection reaches `:dao.stream/end` deterministically without closing borrowed destinations or fabricating success.
  7. **Cross-stream replay:** Replay a unified merged (`:replay/pos`) interleaved resize, frame, navigation, and crash fixture (including preloaded hash content and redacted entries) across the supported CLJC host matrix with zero external I/O and identical observable traces; also verify that removing causal-order evidence from an independently captured fixture causes `:mock` to report `:replay/incomplete-order` instead of claiming exact replay.

### Phase 1 — G9 External Texture Realization (`dao.nao.wgpu` + `dao.postgraphics`)
- **Deliverable:** Browser-to-G9 interpreter (§5.1) and complete CPU `:rgba-bytes` realization of existing `:wgpu/import-external-texture` / `[:external :foreign/id]` for `:draw/image` and `:draw3d/mesh` (no new public draw opcode).
- **Acceptance gates:**
  1. Attach (including to an already-ready session), resize, detach, reattach, stale callback, cursor, caret, and gesture-yield fixtures—interleaving `:control` and `:frames` events with equal `:browser/seq` and non-numeric G9 `:req/id` values—pass against live `dao.gui.event.foreign` and public `wgpu-renderer/handle-effect` contracts.
  2. Pixel-oracle goldens verify RGBA/BGRA conversion, straight vs. premultiplied half-alpha blending, top-left orientation, clipping, and HiDPI scale.
  3. Backing-image `:delta` updates modify only declared physical dirty rects; missing `:frame/base-seq` triggers refusal and `:full` keyframe resync.
  4. Delayed frames delivered across resize (`:viewport/gen`), DPI change, `:none → :rgba-bytes` (`:output/gen`), and GPU fallback transitions are rejected so no obsolete frame becomes visible.
  5. Stalled compositor maintains bounded texture residency, releases all owned allocations on detach/close, and rejects `:local/token` over non-local transports.

### Phase 2 — First Engine Backend & SDL3 Input/IME Commissioning
- **Deliverable:** One pinned backend (engine, version, OS, process topology) over CPU `:rgba-bytes` plus missing SDL3 wheel/text/IME decoding in `dao.sdl3` / `sdl3.jolt`.
- **Acceptance gates:**
  1. Policy matrix tests against controlled local fixtures verify blocking of unauthorized redirects, JS/history navigations, subframes, subresources, workers, popups, clipboard, and host-path access.
  2. Mouse capture outside quad bounds, overlapping `dao.gui` overlays, nested wheel `:foreign-surface/gesture-yield`, focus/blur transitions, and hotkey interception match `dao.gui.event` reducer outputs.
  3. Multilingual IME preedit, Unicode-scalar selection, commitment, cancellation, and HiDPI `:foreign-surface/ime-rect` caret placement pass without duplicate text insertion.
  4. Negotiated `<select>` / dialog realization renders once (never both popup and host dialog) and cleans up on navigation/close.
  5. Killing the renderer or GPU subprocess during active work triggers generation-fenced recovery, O(1) pending-request settlement, attachment invalidation, and zero resource leaks.

### Phase 3A — Native GPU Providers (`:gpu-texture`)
- **Deliverable:** Per-platform native provider lease implementations (`IOSurface` on Metal, `DMA-BUF` on Vulkan, `DXGI` on DirectX 12) integrated with `dao.nao.wgpu.boundary`.
- **Acceptance gates (per provider):**
  1. **IOSurface:** validity, Metal device compatibility, producer/consumer sync, exactly-once retirement.
  2. **DMA-BUF:** plane layout, stride, modifiers, fd ownership/dup, sync, release.
  3. **DXGI:** adapter compatibility, shared-resource lifetime, keyed-mutex/fence sync, handle closure.
  4. **Pre-import abandonment:** Produce and supersede thousands of GPU frames without allowing the compositor to adopt them; provider memory/lease consumption stays bounded and returns to baseline on teardown.
  5. **Adversarial scheduling & adoption/retirement race:** Race importer acquisition against supersession, watermark eviction, detach, resize mid-flight, acquisition failure, `:dao.nao.wgpu/acceptance-unknown`, subprocess crash, and `:wgpu/device-lost`; verify atomic `pending -> adopting -> adopted` / `pending -> retired` transitions, exactly-once release, zero stale native access, and verified `:rgba-bytes` fallback with `:browser.signal/gpu-fallback`.

### Phase 3B — Automation, Page Bridge & Alternate Handlers
- **Deliverable:** Full `:browser/query-a11y`, `:browser/query-dom`, `:browser/act`, `:browser/eval`, `:browser/message`/`post-message`, deterministic human takeover, and additional backends (WebKit / Gecko / Remote).
- **Acceptance gates:**
  1. Node refs stay valid within one `:doc/gen` and fail with `:stale-doc-ref` after document replacement or detachment.
  2. Cross-origin iframe isolation, bounded a11y/DOM/eval payload sizes, and engine-level `:browser/eval` interruption on timeout/revocation.
  3. Engine-attested `:browser/message` provenance and `:target-origin` / `:target-doc-gen` enforcement on `:browser/post-message`.
  4. Human takeover (`:human-preempts`) cancels conflicting automation commands deterministically until explicit `:browser/takeover {:takeover/action :release}`.
  5. Same portable automation interpreter passes identical conformance fixtures against `:mock` and at least one real backend.
