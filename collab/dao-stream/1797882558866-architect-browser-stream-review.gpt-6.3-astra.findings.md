# Cross-Family Architecture Review — `dao.stream.browser`

## 1. Verdict

**REVISE BEFORE COMMISSIONING**

The proposed separation between browser engines, stream interpreters, graphics composition, and GUI routing is architecturally sound in principle. The callback confinement invariant is particularly appropriate.

The principal problem is that the proposal introduces a parallel foreign-surface architecture where the repository already defines substantial parts of that architecture. It also leaves resource ownership, authorization, command completion, and replay semantics insufficiently specified for independent implementation.

I identify **6 Blockers, 7 High, and 2 Medium findings**.

| Phase | Decision | Principal prerequisite |
|---|---|---|
| Phase 0 — Protocol & Mock | **Withheld** | Freeze lifecycle, envelopes, correlation, authorization, retention, and replay contracts. |
| Phase 1 — External Texture | **Withheld** | Reconcile existing G9 foreign surfaces, GPU resource revisions, and pixel ownership. |
| Phase 2 — First Host Handler | **Withheld** | Establish enforceable security boundaries, SDL3 integration, and crash recovery. |
| Phase 3 — GPU Import & Automation | **Withheld** | Prove provider-specific texture custody and document-scoped automation safety. |

Phase 0 is the closest to commissioning. It can proceed independently once its protocol-level blockers are resolved. There is no architectural reason to wait for a functioning browser engine.

### Citation conventions

Throughout this review, `browser.md` refers to `docs/design/dao.stream.browser.md`. Other design filenames are relative to `docs/design/`. Source citations are repository-relative.

---

## 2. Findings

### B1-1 — Existing foreign-surface architecture is bypassed

**Severity — Blocker · Phases 0, 1, 2, 3**

**Evidence**

- `browser.md:61–66, 94, 158–161, 194–199, 256`
- `dao.gui.v2.md:93`
- `dao.gui.event.v2.md:139–143`
- `dao.postgraphics.v7.md:112–127, 131–140`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc:650–699, 1207–1212`
- `src/cljc/dao/gui/event/foreign.cljc:8–12`

The proposal describes a new `:surface-id` registry, external-surface quad opcode, and browser-specific GUI integration.

The existing architecture already defines:

- `:foreign/id` and `:attachment/gen`
- `:foreign-surface/attach`, `resize`, `detach`, `input`, `focus`, and `ime`
- `:foreign-surface/frame-ready`, `cursor`, and `ime-rect`
- `:draw/image` with `:image/source [:external id]`
- `:draw3d/mesh` with `:texture/source [:external id]`
- `:wgpu/import-external-texture`

The live renderer already validates external payloads, attachment generations, device epochs, and process-local transport restrictions.

**Failure mode**

Two independent registries and lifecycle authorities can produce a browser frame that appears valid to one subsystem after the other has detached or replaced its surface. A delayed frame can replace the content of a newly attached browser.

**Required resolution**

Define a browser-to-G9 interpreter as the authoritative integration seam.

| Browser concept | Existing integration contract |
|---|---|
| Browser visual identity | `:foreign/id` |
| Visual attachment incarnation | `:attachment/gen` |
| Browser frame | `:foreign-surface/frame-ready` |
| Cursor feedback | `:foreign-surface/cursor` |
| Caret feedback | `:foreign-surface/ime-rect` |
| Composited quad | `:draw/image` with external source |
| Composited mesh | `:draw3d/mesh` with external source |

Retain browser-specific navigation, automation, page messaging, and document state above this seam.

Rewrite Phase 1 around completing the existing external-texture realization. A new public drawing opcode requires a demonstrated deficiency in G9.

---

### B1-2 — `open!` has no defined construction or ownership protocol

**Severity — Blocker · Phases 0, 2**

**Evidence**

- `browser.md:70–99, 117`
- `dao.stream.md:73–91, 628–648`
- `dao.nao.wgpu.md:127–177`
- `src/cljc/dao/nao/wgpu/device.cljc:120–147`
- `src/cljc/dao/stream/http.cljc:52–76, 349–361`
- `src/cljc/dao/stream.cljc:159–193`

The declarative selection map is consistent with the ergonomic intent of `open-gpu!`. The proposed return contract is substantially incomplete.

The live GPU constructor:

1. Validates selection.
2. Creates or accepts a facts destination.
3. Mints a cursor before invoking the backend constructor.
4. Explicitly distinguishes owned and supplied resources.
5. Returns a DaoStream outcome.
6. Closes owned resources if construction fails.

The browser proposal returns an apparently ready session without defining these transitions.

**Failure mode**

An engine deposits initialization failure or capability facts during construction. A caller subsequently mints a newest cursor and permanently misses them. A failing constructor can also leave a helper process, profile, or GPU allocation alive.

An `open!` that waits for browser initialization would violate the nonblocking stream model.

**Required resolution**

Specify a composition-owned, nonblocking constructor with:

- Explicit backend constructor selection and deterministic `:any` resolution.
- Command writer and host command-reader custody.
- Event and signal writer/reader custody.
- Initial event and signal cursors acquired before engine startup.
- Declared retention and admission.
- Distinct ownership of supplied and internally created streams.
- Synchronous invalid-spec and unavailable-backend outcomes.
- Asynchronous ready, acquisition-failed, and closed facts.

An illustrative successful result is:

```clojure
{:dao.stream/outcome :dao.stream/ok
 :in                 command-writer
 :out                event-reader
 :out-cursor         event-cursor
 :signal-stream      signal-reader
 :signal-cursor      signal-cursor
 :browser/id         browser-id
 :browser/generation generation}
```

The actual field vocabulary should be frozen in Phase 0. A supplied signal writer needs a distinct composition contract from a returned signal reader.

---

### B1-3 — Command framing and completion are ambiguous under concurrency

**Severity — High · Phases 0, 2, 3**

**Evidence**

- `browser.md:105, 113–117, 137–143, 167–176, 228`
- `dao.stream.md:678–699`
- `src/cljc/dao/stream.cljc:79–99`
- `src/cljc/dao/stream/http.cljc:57–66, 349–361`

The tables give opcode names and payload fields without specifying a complete serialized message. Several commands use `:op` as a nested operation, leaving the outer discriminator unresolved.

Correlation is optional, despite the explicit multi-interpreter use case.

Specific inconsistencies include:

| Command | Missing or ambiguous completion |
|---|---|
| `:browser/navigate` | `:browser/nav-state` lacks `:req-id` and navigation identity. |
| `:browser/cookies` | No result carries returned cookies. |
| `:browser/intercept` | No installation result, rule identity, removal, or replacement contract. |
| `:browser/history` | No terminal acknowledgment or cancellation correlation. |
| `:browser/set-output` | No effective-mode event or transition generation. |
| `:browser/close` | No terminal session fact. |
| `:browser/network` | `:req-id` conflates command identity with engine network-request identity. |

**Failure mode**

A human and agent both issue request `17`. A later result cannot be assigned reliably. Concurrent navigations can cause a DOM result to be mistaken for the replacement document's state.

**Required resolution**

Define:

- One versioned message envelope with an unambiguous discriminator.
- Mandatory unique correlation for operations promising completion.
- Separate command, navigation, network-request, document, and session identities.
- Exactly one terminal disposition per accepted request, subject to explicitly specified terminal-loss behavior.
- Duplicate, cancellation, supersession, timeout, and late-result rules.
- A single command-draining interpreter with explicit cursor state.
- An arbitration policy for human takeover and conflicting state mutations.

DaoStream establishes append order. Browser command arbitration remains the interpreter's responsibility.

---

### B1-4 — The SDL3 fast path violates the proposed causal model

**Severity — Blocker · Phases 0, 2**

**Evidence**

- `browser.md:13, 121, 203–208, 229, 246`
- `datom.world.md:42–59`
- `dao.stream.host-boundary.md:174–191`
- `adr/0004-external-effects-are-interpreted-stream-deposits.md:31–43, 65–68`
- `dao.gui.event.v2.md:43–57, 139–143`
- `src/cljc/dao/gui/event/pointer.cljc:1027–1045, 1077–1106`

The proposed fast path forwards SDL3 motion and wheel packets directly to the engine based on mirrored rectangle, focus, and scale metadata.

Those fields cannot reproduce the GUI reducer's routing state. They omit overlay precedence, attachment generation, pointer capture, gesture ownership, clipping, and pending focus transitions.

The host-boundary amendment permits explicitly local, non-migratable direct I/O modules. That exception does not establish equivalence to the portable browser protocol or preserve the proposal's replay guarantee.

**Failure mode**

A modal appears over a browser while a native wheel event is arriving. The browser scrolls through the modal. The recorded command stream contains no corresponding input. Replay diverges, and any policy gate protecting command admission is bypassed.

**Required resolution**

Remove the proposed direct path from the commissionable design.

A future optimization may execute native-side after demonstrating equivalence to the authoritative routing and admission protocol. It must:

- Preserve canonical input order.
- Validate active routing and attachment generations.
- Apply the same authorization and capture rules.
- Deposit accepted input before its externally visible discharge.
- Prevent duplicate execution.
- Produce replay-equivalent evidence.

Require measured latency evidence before commissioning this optimization.

---

### B1-5 — Frame dropping has no valid append-only retention contract

**Severity — Blocker · Phases 0, 1, 2**

**Evidence**

- `browser.md:105, 158, 239, 248`
- `dao.stream.md:75–86, 680–685, 701–724`
- `dao.nao.wgpu.md:595–604`
- `dao.stream.http.server.md:123–126`
- `src/cljc/dao/postgraphics/terminal.cljc:113–136`

The proposal conflates three different operations:

1. Coalescing frames before deposition.
2. Evicting retained stream history.
3. Releasing backing storage for deposited frames.

Only the first can silently omit intermediate frames without affecting already appended history.

A single bounded `:out` containing frames, navigation transitions, dialogs, and query results also allows frame traffic to evict critical control events.

**Failure mode**

An agent stalls while rendering continues. Its cursor falls behind and misses an evaluation result or file dialog. Alternatively, a memory log retains every RGBA frame indefinitely.

At the proposed 1280 × 800 viewport and scale 2, a full four-byte physical-pixel frame occupies approximately 15.6 MiB. Sixty full frames per second represent approximately 938 MiB/s before additional copies.

**Required resolution**

Prefer separate retention domains.

| Medium | Required policy |
|---|---|
| Commands | Ordered, bounded admission with explicit refusal or full outcomes. |
| Control/results | Reliable bounded delivery with defined terminal failure. |
| Visual frames | Latest-frame coalescing before append or bounded eviction with explicit gaps. |
| Signals | Independently bounded delivery with defined exhaustion behavior. |

Define frame sequence numbers, skipped ranges, byte budgets, cursor-gap handling, and a full-frame resynchronization mechanism.

If retaining a single `:out`, specify an equally rigorous admission mechanism that protects control events from frame pressure.

---

### B1-6 — GPU-handle custody contradicts the live GPU boundary

**Severity — Blocker · Phases 1, 3**

**Evidence**

- `browser.md:79, 94, 158, 194–197, 216–217, 258`
- `dao.nao.wgpu.md:56–57, 302–318, 579–582, 702–709`
- `src/cljc/dao/nao/wgpu/command.cljc:399–421`
- `src/cljc/dao/nao/wgpu/boundary.cljc:410–450`
- `native/jolt-wgpu/src/batch/flat.rs:349, 464`
- `native/jolt-wgpu/src/context.rs:24–48`
- `native/jolt-wgpu/src/events.rs:18–39`

The native context contains window surface slots and resource tables. These do not constitute the browser-facing external texture registry described at line 194.

The native flat batch decoder explicitly rejects import without a native provider. The portable GPU boundary already models provider leases as scoped, validated obligations.

There is also a concrete engine-level incompatibility. The [CEF 142 `CefRenderHandler` contract](https://cef-builds.spotifycdn.com/docs/142.0/classCefRenderHandler.html) restricts accelerated paint resource access to the callback and directs clients to copy its contents into owned storage.

Consequently, depositing the callback's handle for arbitrary later consumption is unsafe for that backend.

**Failure mode**

The renderer samples a texture after the browser recycled its allocation. Results range from stale or corrupted pixels to cross-document data exposure and invalid native resource access.

A process restart can make a numerically reused handle appear valid.

**Required resolution**

Define a host-owned provider protocol with:

- Opaque provider lease identifiers.
- Session, attachment, provider, and device epochs.
- Validity interval and acquisition evidence.
- Producer-ready synchronization.
- Consumer completion fences.
- Explicit accounting against byte and acquisition limits.
- Exactly-once retirement.
- Defined ownership during unknown GPU acceptance.
- Rejection of process-local tokens over remote transports.

The provider must either acquire a legally retainable resource or copy while the source remains valid.

Specify separate proof obligations for IOSurface, DMA-BUF, and DXGI. Include format compatibility, ownership transfer, synchronization, and release rules for each.

**Zero-copy availability must be established per engine, API version, platform, and backend.** CEF accelerated OSR alone does not establish a zero-copy path.

---

### B1-7 — RGBA, color, orientation, and dirty-rectangle semantics are underspecified

**Severity — High · Phases 1, 2, 3**

**Evidence**

- `browser.md:115, 158, 196–199`
- `dao.nao.wgpu.md:304–318, 395–396`
- `dao.postgraphics.wgpu.md:442–444, 459–461, 582`
- `src/cljc/dao/nao/wgpu/command.cljc:408–421`
- `native/jolt-wgpu/src/batch/execute.rs:945–977`

The proposed payload lacks a normative pixel descriptor.

CEF's documented CPU `OnPaint` supplies BGRA with upper-left origin, according to the [CEF rendering API](https://cef-builds.spotifycdn.com/docs/142.0/classCefRenderHandler.html). Treating this as generic RGBA will swap channels unless an explicit conversion occurs.

The established graphics pipeline also has specific expectations for transfer functions, source-over blending, and non-sRGB UNORM views.

**Failure mode**

- Red and blue channels are exchanged.
- Premultiplied input is multiplied by alpha again, producing dark fringes.
- An unnecessary vertical flip inverts the webpage.
- DPI scaling selects incorrect dirty regions.
- Dropped deltas leave previously changed pixels stale.

**Required resolution**

Freeze a descriptor containing at least:

```clojure
{:pixel/format       :rgba8-unorm
 :pixel/color-space  :srgb
 :pixel/alpha        :straight
 :pixel/origin       :top-left
 :pixel/width        2560
 :pixel/height       1600
 :pixel/bytes-per-row 10240
 :frame/seq          42
 :frame/base-seq     41
 :frame/dirty-rects  [[0 0 128 64]]}
```

This is an illustrative normalized profile. The specification must choose the actual canonical representation and conversion owner.

Require owned immutable bytes before callback return, extent and stride validation, physical-pixel dirty rectangles, and explicit full-frame versus delta semantics.

When a delta's base is unavailable, require reconstruction or a complete replacement frame.

---

### B1-8 — `Shibi` authorization is conflated with `dao.lease` tenure

**Severity — Blocker · Phases 0, 2, 3**

**Evidence**

- `browser.md:66, 80–82, 96–99, 235–240`
- `adr/0004-external-effects-are-interpreted-stream-deposits.md:33–43`
- `dao.shibi.md:36–60`
- `src/cljc/dao/lease.cljc:492–511, 1910–1925`
- `src/cljc/dao/stream/middleware.cljc:400–409`

The proposal treats an optional `lease-token` as a complete authorization mechanism.

The live contracts distinguish:

- `dao.lease` tenure, including subject, holder, duration, and validity.
- ShiBi authorization decisions over an immutable published snapshot.
- Middleware verification through `verify(decision, context, request)`.
- GPU provider leases governing resource custody.

These are separate obligations.

No complete browser-specific authorization adapter currently follows from the existence of `dao.lease`.

**Failure mode**

An engine advertises JavaScript and network support. A caller interprets that advertisement as authorization. A shared session allows an unprivileged interpreter to invoke privileges held by another participant.

A command queued before lease expiry can execute after the holder has lost authority.

**Required resolution**

Specify the effective capability calculation as the intersection of requested features, engine support, active authorization, and current lease validity.

Define:

1. Trusted composition and principal attribution.
2. Deny-by-default behavior for absent or invalid authority.
3. Browser-specific authorization questions and reasons.
4. Subject, holder, session, and document scope.
5. Validation at actual discharge, including queued work.
6. Revocation visibility and maximum tolerated decision staleness.
7. Cancellation and teardown after authority loss.
8. Read-side authorization for sensitive results.

Separate engine capabilities from granted permissions in the negotiated session facts.

---

### B1-9 — Origin enforcement covers too few browser-initiated effects

**Severity — High · Phases 0, 2, 3**

**Evidence**

- `browser.md:113, 140–143, 149–150, 174–176, 235–240`
- `dao.shibi.md:40–60`
- `adr/0004-external-effects-are-interpreted-stream-deposits.md:33–43`
- `src/cljc/dao/stream/middleware.cljc:405–409`

Validating `:browser/navigate` and `:browser/intercept` protects only two explicit command entry points.

A browser can initiate further external activity independently.

**Failure mode**

An allowed navigation causes a redirect, script-driven navigation, iframe, subresource fetch, or new browsing context outside the granted scope. No subsequent `:browser/navigate` command exists for the proposed gate to inspect.

A persistent profile can also outlive the authorization that created it.

**Required resolution**

Require an engine-specific enforcement matrix covering:

- Initial URL and every redirect.
- Script-initiated and history navigation.
- Subframes, subresources, workers, and background network activity.
- New windows and popup browsing contexts.
- Allowed schemes, canonical origins, ports, and opaque origins.
- Network destination policy where required by the grant.
- Download, upload, clipboard, file-picker, and profile access.
- Cookie and interception scope.
- Permission prompts and privileged browser APIs.

The engine adapter must fail closed when it cannot enforce a required policy.

Replace arbitrary guest-provided `:persist-dir` and drop/file-picker paths with host-authorized resource references.

The absolute zero-disk-persistence assertion at line 240 also requires an independently verified backend storage contract covering caches, logs, crash dumps, and temporary files.

---

### B1-10 — The page bridge and automation API lack a trust boundary

**Severity — High · Phases 0, 2, 3**

**Evidence**

- `browser.md:137–150, 168–176, 227–229, 238–239`
- `dao.shibi.md:40–58`
- `adr/0004-external-effects-are-interpreted-stream-deposits.md:33–43`
- `src/cljc/dao/lease.cljc:1910–1925`

The proposed `window.dao.emit` message contains only a channel and payload. It carries no authoritative origin, frame, or document provenance.

Similarly, stable node references have no defined validity scope.

**Failure mode**

A navigation replaces the document between `query-a11y` and `act`. A reused node identifier directs a sensitive action to a different document.

A subframe emits a message that the application mistakes for trusted top-level application state. A delayed host message can be delivered into a replacement origin.

**Required resolution**

Define:

- Engine-attested origin, frame identity, document generation, and execution world.
- Explicit bridge installation and channel grants.
- Target-origin and target-document checks for host-to-page delivery.
- Bounded structured-data encoding, depth, size, and message rate.
- No authority derived from page-supplied data.
- Document-scoped opaque DOM and accessibility references.
- Stale-reference refusal after navigation, replacement, or detachment.
- Explicit authorization for evaluation, cookie operations, interception, clipboard, and file access.
- Evaluation cancellation and resource limits beyond merely timing out result delivery.

Specify whether synthetic input can satisfy privileged user-gesture requirements. It must never acquire that privilege merely by sharing the hardware-input opcode.

---

### B1-11 — SDL3 input and IME support is assumed beyond the live implementation

**Severity — High · Phases 0, 2**

**Evidence**

- `browser.md:125–131, 160–161, 203–208, 257`
- `dao.postgraphics.wgpu.md:99–106`
- `dao.gui.event.v2.md:43–57, 83–101, 139–143`
- `src/cljc/dao/sdl3/events.cljc:25–53`
- `src/jolt/dao/sdl3/sdl3.jolt:98–126`
- `src/cljc/dao/gui/event/text.cljc:21–29, 47–67, 103–124`
- `src/cljc/dao/gui/event/pointer.cljc:1027–1045`

The inspected native SDL event decoder implements keyboard, mouse motion/buttons, resizing, scale, focus, and quit events. Its switch does not currently decode the complete wheel, text-input, or IME editing vocabulary required here.

The Jolt SDL shell owns event draining. `native/jolt-wgpu` is not established as the SDL input router.

The browser input schema also omits pointer identity, contact type, held-button state, repeat semantics, and precise selection units.

**Failure mode**

- Two touch contacts collapse into one pointer.
- A keyboard event and an IME commit insert the same text twice.
- A drag loses capture after leaving the quad.
- The candidate window appears at the wrong physical position.
- A stale caret update reactivates IME after blur.
- Nested scrolling consumes a gesture twice or never yields it.

**Required resolution**

Specify the full translation sequence:

```text
SDL3 host observations
  → canonical runtime-input
  → dao.gui.event reducer
  → foreign-surface effects
  → browser protocol adapter
  → browser host interpreter
```

Reverse feedback must enter the corresponding foreign-surface and GUI effect paths.

Pin:

- SDL window, physical framebuffer, GUI logical, mesh-local, and CSS coordinates.
- Y-axis conversion and DPI rounding.
- Pointer identity, capture, cancellation, and focus-loss behavior.
- Physical key versus committed text.
- Unicode scalar selection indexing.
- IME start, update, commit, cancel, stop, and candidate placement.
- Wheel residuals, `:origin/seq`, and attachment generation.
- Hotkey interception ordering.

Commission the missing SDL shell support explicitly within Phase 2 or as a prerequisite.

---

### B1-12 — Popup composition and dialog ownership conflict

**Severity — High · Phases 0, 1, 2**

**Evidence**

- `browser.md:149–150, 158–161, 175, 207`
- `dao.gui.v2.md:93`
- `dao.gui.event.v2.md:139–143`
- `dao.postgraphics.v7.md:112–126`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc:666–699`

`<select>` appears in both the dialog protocol and the independently rendered popup protocol.

There is no specification for popup frame association, attachment lifetime, placement, clipping, input targeting, or interaction with GUI overlays.

**Failure mode**

A backend emits a rendered dropdown while the GUI creates a second host-native selection dialog. The popup extends beyond the parent quad but is clipped or fails hit-testing. A delayed hide event removes the next popup.

**Required resolution**

Negotiate exactly one realization per interaction:

- Engine-rendered child surface.
- Host-rendered dialog.
- Explicit unsupported result.

For child surfaces, define parent identity, child attachment generation, surface/frame identity, coordinate space, clipping policy, stacking, keyboard and pointer routing, dismissal, and release.

For dialogs, define unique identity, pending-reply custody, timeout, default denial, duplicate replies, navigation cancellation, and close behavior.

---

### B1-13 — Signal and crash handling cannot establish terminal outcomes

**Severity — High · Phases 0, 1, 2, 3**

**Evidence**

- `browser.md:20, 93, 117, 170–186, 246–249`
- `dao.stream.md:628–648`
- `dao.nao.wgpu.md:569–582, 595–604, 702–709`
- `src/cljc/dao/postgraphics/terminal.cljc:29–58, 113–136`
- `src/cljc/dao/gui/event/fault.cljc:8–12`
- `native/jolt-wgpu/src/events.rs:3–39`

The proposal says errors flow exclusively through `:signal-stream`, while action and evaluation results carry `:reason`, `:error`, and `:ok?`.

Existing subsystems have different diagnostic payloads and delivery mechanisms. Their shared stream-oriented philosophy does not imply a universal signal envelope.

A crash keyword with unspecified restartability metadata is insufficient for recovery.

**Failure mode**

A renderer exits during evaluation. The signal arrives, but the waiting agent never receives terminal request completion. A restarted handler accepts callbacks from the old session, or the compositor keeps sampling invalid textures.

Placing the crash signal on a congested stream can make the failure itself unobservable.

**Required resolution**

Distinguish:

- Immediate transport outcomes.
- Correlated command dispositions.
- Domain events such as page console errors.
- Operational diagnostics.
- Terminal lifecycle facts.

Specify a session state machine, for example:

```text
opening → ready → closing → closed
             ↓
           failed → closed
             ↓
          recovering → ready (new generation)
```

The recovery contract must:

1. Fence command admission.
2. Resolve or explicitly invalidate pending requests.
3. Invalidate document references and visual attachments.
4. Retain GPU custody until retirement or proven teardown.
5. Reject late callbacks by generation.
6. Re-negotiate capabilities after restart.
7. Avoid automatic replay of externally effective commands.
8. Close only owned resources.

Distinguish renderer failure, GPU failure, browser-process failure, device loss, and remote disconnect. An in-process engine failure also requires a realistic statement of which failures can actually be contained.

---

### B1-14 — Replay claim omits causal evidence and sensitive-data policy

**Severity — Medium · Phases 0, 2, 3**

**Evidence**

- `browser.md:105, 158, 178–186, 208, 229`
- `datom.world.md:42–59`
- `dao.stream.md:75–86, 701–724`
- `adr/0004-external-effects-are-interpreted-stream-deposits.md:65–68`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc:650–660, 687–692`

Recording `:in` and `:out` alone cannot establish the complete claimed session history.

It excludes signal ordering, constructor outcomes, capability changes, dropped-frame decisions, and the proposed native bypass. Local texture tokens also have no durable visual meaning after release.

**Failure mode**

A recorded session replays navigation and commands but cannot reproduce rendering, a denial, or a crash. Recording cookies, credentials, evaluation results, and page content indiscriminately creates an additional sensitive-data store.

**Required resolution**

Define separate replay profiles:

| Profile | Required evidence |
|---|---|
| Protocol replay | Accepted commands, dispositions, events, lifecycle, signals, and causal ordering. |
| Visual replay | Protocol evidence plus owned pixel snapshots or resolvable immutable content references. |
| Input replay | Canonical routed input, generations, focus, geometry, and capture decisions. |

Specify recording authorization, secret handling, retention, truncation, gap markers, and unsupported replay outcomes.

The mock must replay recorded outcomes without contacting the browser, network, filesystem, or GPU provider.

---

### B1-15 — Backend and phase claims lack falsifiable acceptance gates

**Severity — Medium · Phases 0, 1, 2, 3**

**Evidence**

- `browser.md:99, 214–220, 227, 253–258`
- `dao.nao.wgpu.md:1039–1044`
- `dao.postgraphics.wgpu.md:566–594`
- `dao.gui.event.v2.md:147–155`
- `dao.stream.http.server.md:142–152`
- `native/jolt-wgpu/src/batch/flat.rs:349, 464`

The phase descriptions identify implementation activities without defining evidence required to accept them.

The engine matrix also mixes architectural possibilities, portability expectations, memory estimates, and asserted GPU interoperability.

In particular:

- `:output :none` does not establish zero GPU consumption by an engine.
- A mock external-texture import does not establish native provider support.
- A successful desktop implementation does not establish mobile, remote, or alternate-engine compatibility.
- A CPU fallback does not establish that snapshots, compositing, or input semantics remain equivalent.

**Required resolution**

Label backend claims as proposed, experimentally verified, or supported, with versioned evidence for the latter two.

Split Phase 3 into independently reviewable GPU-provider and automation work. Their risk, prerequisites, and test infrastructure differ substantially.

---

## 3. Source & Spec Reconciliation

### 3.1 Architecture and live implementation

| Proposed contract | Verified repository contract | Assessment |
|---|---|---|
| Browser engine behind an inert stream | `datom.world.md:42–59`, ADR 0004:31–43 | Compatible in principle. |
| Declarative `open!` | `src/cljc/dao/nao/wgpu/device.cljc:120–147` | Ergonomics align. Ownership and creation outcomes are missing. |
| Multiple interpreters | `dao.stream.md:75–79, 678–699` | Independent observation supported. Arbitration remains unspecified. |
| Unified `:signal-stream` | `src/cljc/dao/postgraphics/terminal.cljc:29–58`, `src/cljc/dao/gui/event/fault.cljc:8–12` | Delivery concept aligns. Payload and terminal semantics differ. |
| New external-surface quad | `dao.postgraphics.v7.md:131–140`, `dao.gui.v2.md:93` | Existing external-image and mesh vocabulary should be reused. |
| Native external registry | `native/jolt-wgpu/src/context.rs:24–48` | Existing resource and window tables do not establish the proposed registry. |
| External import | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:650–699`, `native/jolt-wgpu/src/batch/flat.rs:349, 464` | Portable renderer support exists. Native provider realization remains incomplete. |
| RGBA upload | `native/jolt-wgpu/src/batch/execute.rs:945–977` | Existing texture upload machinery should be reused. |
| GPU handle | `dao.nao.wgpu.md:702–709` | Requires provider lease and fence semantics. |
| GUI input forwarding | `src/cljc/dao/gui/event/foreign.cljc:8–56` | Existing generation-aware routing and gesture correlation must be preserved. |
| SDL3 input and IME | `src/cljc/dao/sdl3/events.cljc:25–53` | Current decoder covers a subset of the proposed requirements. |
| Optional Shibi token | `src/cljc/dao/lease.cljc:492–511, 1910–1925`, `src/cljc/dao/stream/middleware.cljc:405–409` | Authorization, tenure, and resource custody require distinct contracts. |

### 3.2 Recommended architecture

```text
        Human GUI                         Automation
            │                                 │
     dao.gui.event                     Authorized commands
            │                                 │
     Foreign-surface effects                  │
            │                                 │
            └──── Browser protocol adapter ────┘
                              │
                   Ordered command stream
                              │
                 Authorization and tenure
                              │
                   Browser host interpreter
                              │
             ┌────────────────┼────────────────┐
             │                │                │
       Control facts     Visual frames      Signals
             │                │                │
       Independent       G9 lifecycle      Diagnostic
         cursors          interpreter       cursors
                              │
                    GPU resource provider
                              │
                     dao.nao.wgpu boundary
                              │
                Existing external image / mesh
```

This preserves browser-specific semantics while retaining the existing ownership boundaries of GUI, graphics, GPU resource management, and policy enforcement.

### 3.3 Minimum commissioning gates

#### Phase 0 — Protocol and deterministic mock

**Required acceptance evidence**

- Closed, versioned schemas for every command, result, signal, and lifecycle event.
- Constructor failure and synchronous first-deposit tests.
- Two independent observers reading identical retained facts.
- Concurrent writers with colliding local request numbers.
- Duplicate, malformed, unsupported, cancelled, and expired requests.
- Bounded command, result, signal, and frame pressure.
- Frame-gap and delta-resynchronization behavior.
- Deny-by-default mock policy and revocation fixtures.
- Close during opening, navigation, evaluation, and pending dialog.
- Recorded replay producing equivalent observable outcomes.
- Portable fixtures exercised across the supported CLJC host matrix, including JVM, CLJS, CLJD, and Jolt where adopted.

**Exit criterion:** The protocol and mock can be implemented and tested without loading a browser engine, SDL3, or physical GPU.

#### Phase 1 — External texture realization

**Required acceptance evidence**

- Existing `[:external id]` image and mesh integration.
- Synthetic browser producer independent of an engine.
- Pixel goldens for RGBA/BGRA, alpha, orientation, clipping, and scale.
- Half-transparent color test consistent with the existing blend contract.
- Dirty-rectangle updates with skipped-frame reconstruction.
- Resize and detach during an in-flight GPU submission.
- Stale attachment and device epoch rejection.
- Bounded texture residency under a stalled compositor.
- Remote rejection of local tokens.
- Mock-versus-native comparison with actual readback evidence.

**Exit criterion:** An engine-independent CPU frame producer renders correctly through the existing graphics contracts and releases all owned allocations.

#### Phase 2 — First engine and SDL3

**Required acceptance evidence**

- Select and pin one engine version, platform, and process topology.
- Validate navigation, redirects, subframes, subresources, and denied operations against controlled local fixtures.
- Verify clipboard, file access, profiles, and bridge isolation.
- Exercise mouse capture outside bounds, overlapping GUI overlays, nested wheel yield, focus transitions, and hotkeys.
- Test multilingual IME preedit, selection, commitment, and cancellation.
- Verify caret placement across different DPI scales.
- Test popup placement and dismissal.
- Kill the renderer and GPU subprocess during active work.
- Verify restart fencing, pending-request dispositions, and resource cleanup.
- Demonstrate bounded behavior under sustained rendering and stalled observers.

**Exit criterion:** One declared backend supports an end-to-end CPU rendering and input session with enforceable policy and reproducible failure handling.

#### Phase 3A — Native GPU providers

**Required acceptance evidence for each platform**

| Provider | Mandatory proof |
|---|---|
| IOSurface | Resource validity, device compatibility, producer/consumer synchronization, retirement. |
| DMA-BUF | Plane layout, stride, modifiers, descriptor ownership, synchronization, release. |
| DXGI | Adapter compatibility, shared-resource lifetime, synchronization, handle closure. |

Each provider must additionally pass delayed consumption, resize, acquisition failure, unknown acceptance, process death, device loss, and CPU fallback tests.

**Exit criterion:** The provider demonstrates valid ownership and bounded retirement under adverse scheduling. Any zero-copy claim is supported by the actual engine and GPU integration.

#### Phase 3B — Automation and alternate handlers

**Required acceptance evidence**

- Stable references within one document generation.
- Stale-reference refusal after replacement.
- Cross-origin frame isolation.
- DOM and accessibility result size limits.
- Evaluation timeout, cancellation, and serialization failure.
- Human takeover during agent activity.
- Bridge channel and target-origin enforcement.
- Backend capability conformance against common protocol fixtures.

**Exit criterion:** The same portable automation interpreter operates against the mock and at least one real backend with equivalent declared outcomes.

---

## 4. Verification

| Item | Verified result |
|---|---|
| Artifact | `docs/design/dao.stream.browser.md` |
| Commit | `a069ef76afb5bbd00ad0f35aa3128206b5c7f9c6` |
| Line count | **258** |
| Working-tree SHA-256 | `49425e3487f457ac356f7a35c2e1aa684942200f789ac17525d753f8fc1bb2e3` |
| Commit-blob SHA-256 | `49425e3487f457ac356f7a35c2e1aa684942200f789ac17525d753f8fc1bb2e3` |
| Artifact identity | **Exact match** |
| Repository modifications by reviewer | **None** |

The target was read in full. Relevant governing specifications, adjacent subsystem specifications, and live source implementations were inspected. The review also followed the existing foreign-surface references into `dao.postgraphics.v7.md` and the authorization contract into `dao.shibi.md`.

The repository was already dirty when inspection began, including changes to `r3-fix-wt`, `test/yang/call/depth_probe.edn`, and unrelated untracked files. The final status check retained those pre-existing conditions. The target artifact remained unmodified.

This was a read-only design and source review. No builds, runtime tests, GPU experiments, or browser-engine integration tests were performed. Exact reviewer model identity was not independently verifiable from the available session metadata.

**Final recommendation:** Preserve `dao.stream.browser` as the browser command and observation protocol. Bind its visual and interactive behavior to the existing G9 foreign-surface architecture. Resolve the six blockers before commissioning Phase 0, then commission the CPU graphics and engine integrations against independently falsifiable acceptance gates.
