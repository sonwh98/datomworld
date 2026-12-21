# `dao.stream.browser` — Bidirectional Browser Stream

Status: Proposed.

Subordinate to [`datom.world.md`](./datom.world.md), [`dao.stream.md`](./dao.stream.md), [`dao.stream.host-boundary.md`](./dao.stream.host-boundary.md), and [`adr/0004-external-effects-are-interpreted-stream-deposits.md`](./adr/0004-external-effects-are-interpreted-stream-deposits.md).

Related: [`dao.nao.wgpu.md`](./dao.nao.wgpu.md), [`dao.postgraphics.wgpu.md`](./dao.postgraphics.wgpu.md), [`dao.gui.v2.md`](./dao.gui.v2.md), [`dao.gui.event.v2.md`](./dao.gui.event.v2.md), [`dao.stream.http.server.md`](./dao.stream.http.server.md).

## Overview

`dao.stream.browser` exposes web browser functionality—navigation, offscreen rendering, user input, DOM and accessibility introspection, JavaScript execution, network observation, dialogs, and page messaging—as a bidirectional `dao.stream`.

In `datom.world`, streams are inert causal logs and semantics emerge from the interpreters that observe and append to them. Accordingly, `dao.stream.browser` is neither a UI widget nor an automation framework; it is the stream interface to a browser engine itself. Offscreen webpage rendering into textures composed by `dao.postgraphics`, interactive embedded WebViews in `dao.gui`, programmatic browser automation, AI-agent browsing, headless snapshotting, and remote browser projection are all simply different interpreters attached to the same stream.

### Namespace and Boundary Conventions

- **`dao.nao.*` vs. `dao.stream.*`**: `dao.nao` namespaces are reserved for computation (e.g., [`dao.nao.wgpu`](./dao.nao.wgpu.md) for GPU compute and texture operations). External I/O and host-boundary protocol streams live under `dao.stream.*` (alongside [`dao.stream.http.server`](./dao.stream.http.server.md) and [`dao.stream.wasm`](./dao.stream.wasm.md)).
- **Algebraic Effect at the Host Boundary**: `dao.stream.browser` defines one pure, engine-agnostic stream protocol. Concrete browser engines—**Chromium (CEF)**, **Servo**, **WebKit**, and **Firefox (Gecko/GeckoView)**—plug in as swappable host-boundary algebraic effect handlers.
- **Pure `dao.postgraphics`**: `dao.postgraphics` remains non-Turing-complete and browser-agnostic. It never interprets HTML, CSS, or JavaScript; it only references external texture surfaces produced by `dao.stream.browser` and bound by `dao.nao.wgpu`.
- **Unified `:signal-stream`**: Errors, engine crashes, capability denials, and GPU-to-CPU fallbacks flow exclusively through `:signal-stream`, matching `dao.postgraphics` and `dao.gui`.

---

## Architecture and Component Boundaries

```mermaid
flowchart LR
    GUI["dao.gui (SDL3 input, focus, IME, cursor)"]
    PG["dao.postgraphics (declarative 2D/3D scene)"]
    AGENT["Automation / AI Agent / Test Interpreters"]
    WGPU["dao.nao.wgpu (external wgpu::Texture registry)"]

    subgraph STREAM ["dao.stream.browser"]
        IN[":in (commands & input)"]
        OUT[":out (frames, state & results)"]
        SIG[":signal-stream (errors & notices)"]
    end

    subgraph HOST ["Host Algebraic Effect Boundary"]
        CEF["Chromium / CEF"]
        SERVO["Servo (libservo)"]
        WEBKIT["WebKit (WKWebView / WebKitGTK)"]
        GECKO["Firefox (Gecko / GeckoView)"]
        REMOTE["Remote / Mock Handler"]
    end

    GUI --> IN
    AGENT --> IN
    OUT --> GUI
    OUT --> AGENT
    OUT --> WGPU
    PG --> WGPU

    IN --> HOST
    HOST --> OUT
    HOST --> SIG
```

| Layer | Responsibility | Knows About Browser Engines? |
| :--- | :--- | :--- |
| **`dao.stream.browser`** | Engine-agnostic `:in` / `:out` / `:signal-stream` protocol, lifecycle, and capability negotiation | No (protocol only) |
| **Host Effect Handler** | Bridges `:in` / `:out` to CEF, Servo, WebKit, Gecko, or a remote/mock peer | Yes (isolated per backend) |
| **`dao.nao.wgpu`** | Imports `:browser/frame` GPU handles or uploads RGBA bytes into `wgpu::Texture` | No (generic external texture) |
| **`dao.postgraphics`** | Declaratively composites `:surface-id` onto 2D quads or 3D meshes with clipping and z-order | No (generic surface reference) |
| **`dao.gui`** | Hit-tests SDL3 input, transforms coordinates, manages focus, updates OS cursor and IME area | No (speaks browser stream) |
| **`Shibi`** | Enforces origin allowlists, network/JS permissions, and fuel/timeout bounds at the host edge | No (capability policy) |

---

## Opening a Browser (`dao.stream.browser/open!`)

Mirroring the declarative metadata ergonomics of `dao.nao.wgpu/open-gpu!`, callers request capabilities rather than binding to engine-specific FFI handles:

```clojure
(dao.stream.browser/open!
  {:engine        :any          ;; :any | :cef | :servo | :webkit | :gecko | :remote
   :viewport      {:width 1280 :height 800 :scale 2.0}
   :output        :gpu-texture  ;; :gpu-texture | :rgba-bytes | :none (headless)
   :gpu-stream    gpu-stream    ;; optional dao.nao.wgpu stream for zero-copy texture import
   :profile       :ephemeral    ;; :ephemeral | {:persist-dir "/path/to/profile"}
   :capabilities  #{:js :a11y :dom :network :webgpu}
   :shibi         lease-token   ;; optional Shibi capability and origin scope
   :signal-stream sig-stream})  ;; sole error and diagnostic stream
```

### Return Value and Capability Negotiation

`open!` returns a handle map for the opened browser stream:

```clojure
{:in            cmd-stream    ;; append commands and input events here
 :out           event-stream  ;; observe frames, state, and query responses here
 :signal-stream sig-stream    ;; error/warning channel
 :surface-id    surface-id    ;; opaque ID bound to external texture in dao.nao.wgpu
 :engine        :cef          ;; resolved host effect handler
 :capabilities  #{:gpu-texture :rgba-bytes :js :a11y :dom :network}}
```

Because engines vary across operating systems, each host handler advertises the exact `:capabilities` it actually provides on open. If a caller requests `:output :gpu-texture` on a platform where zero-copy import is unavailable (for example, Servo over ANGLE on Windows), the handler falls back to `:rgba-bytes` and emits `:browser.signal/gpu-fallback` on `:signal-stream`. If an interpreter sends a command requiring an unsupported capability, the handler emits `:browser.signal/unsupported-capability` on `:signal-stream` and leaves the session healthy.

---

## Bidirectional Stream Protocol

All messages are immutable records appended to `:in` or `:out`. Request/response commands carry an optional `:req-id` (monotonic or causal ID) echoed on the matching `:out` event so multiple interpreters can drive the browser concurrently without blocking the stream.

### Inbound Commands (`:in`)

#### Lifecycle and Output Mode

| Opcode | Payload Fields | Semantics |
| :--- | :--- | :--- |
| `:browser/navigate` | `{:req-id :url :headers}` | Load a URL; emits `:browser/nav-state` transitions. |
| `:browser/history` | `{:op (:back \| :forward \| :reload \| :stop)}` | Navigate session history or abort current load. |
| `:browser/resize` | `{:width :height :scale}` | Update logical CSS viewport dimensions and HiDPI scale factor. |
| `:browser/set-output` | `{:mode (:gpu-texture \| :rgba-bytes \| :none)}` | Dynamically switch between headless and live texture rendering. |
| `:browser/close` | `{}` | Shut down the browser instance and release GPU/OS resources. |

#### User and Synthetic Input

Used identically by `dao.gui` forwarding live SDL3 events and by automation interpreters injecting synthetic interaction.

| Opcode | Payload Fields | Semantics |
| :--- | :--- | :--- |
| `:browser/pointer` | `{:kind (:move \| :down \| :up \| :cancel) :x :y :button :clicks :mods}` | Mouse or touch-pointer event in logical CSS viewport coordinates. |
| `:browser/wheel` | `{:x :y :dx :dy :unit (:pixel \| :line)}` | Scroll wheel or trackpad gesture. |
| `:browser/key` | `{:kind (:down \| :up \| :char) :key :code :text :mods}` | W3C-normalized keyboard event plus committed character text. |
| `:browser/ime` | `{:kind (:composition \| :commit \| :cancel) :text :selection}` | OS IME preedit composition and text commitment. |
| `:browser/focus` | `{:focused? bool}` | Focus or blur the browsing context. |
| `:browser/clipboard` | `{:op (:copy \| :cut \| :paste) :text}` | Clipboard bridge with host OS. |
| `:browser/drop` | `{:x :y :paths [...] :text}` | Drag-and-drop payload from host window. |

#### Introspection, Automation, and State

| Opcode | Payload Fields | Semantics |
| :--- | :--- | :--- |
| `:browser/query-a11y` | `{:req-id :root :max-depth}` | Request a compact semantic accessibility tree with stable node `:ref` IDs and bounding rects. |
| `:browser/query-dom` | `{:req-id :selector :attrs [...]}` | Query DOM nodes by CSS selector; returns node refs, rects, text, and requested attributes. |
| `:browser/act` | `{:req-id :ref :op (:click \| :fill \| :select \| :scroll-into-view) :value}` | Execute a semantic action against a node ref (or lower to pointer/key events at its rect). |
| `:browser/eval` | `{:req-id :js :await? :timeout-ms}` | Evaluate JavaScript in the page context and serialize the resolved result. |
| `:browser/snapshot` | `{:req-id :format (:png \| :rgba \| :pdf) :full-page?}` | Capture an on-demand frame or PDF (works even when `:output` is `:none`). |
| `:browser/cookies` | `{:req-id :op (:get \| :set \| :clear) :filter :cookie}` | Inspect or mutate session cookies (gated by `Shibi`). |
| `:browser/intercept` | `{:req-id :pattern :action (:allow \| :block \| :mock) :response}` | Declarative network request interception (gated by `:network` capability). |

#### Page Bridge and Dialogs

| Opcode | Payload Fields | Semantics |
| :--- | :--- | :--- |
| `:browser/post-message` | `{:channel :payload}` | Push structured data into the page via `window.dao.onMessage`. |
| `:browser/dialog-reply` | `{:dialog-id :accept? :text :selected-index :paths}` | Answer a pending `:browser/dialog` request (`alert`, `confirm`, `prompt`, `<select>`, or file picker). |

### Outbound Events (`:out`)

#### Visual and Host UI Feedback

| Opcode | Payload Fields | Semantics |
| :--- | :--- | :--- |
| `:browser/frame` | `{:frame-id :surface-id :width :height :scale :dirty-rect :transport :payload}` | New rendered frame; `:transport` is `:gpu-handle` (platform shared texture) or `:rgba-bytes`. |
| `:browser/popup` | `{:popup-id :visible? :rect :surface-id}` | Secondary offscreen popup surface (`<select>` dropdowns, tooltips) to composite above the main quad. |
| `:browser/cursor` | `{:shape (:default \| :pointer \| :text \| :grab \| :ew-resize \| ...)}` | Requested OS cursor shape for `dao.gui` / SDL3. |
| `:browser/ime-caret` | `{:active? :rect {:x :y :w :h}}` | Caret bounding rect in viewport coordinates so SDL3 positions the OS IME candidate window accurately. |

#### Navigation, Diagnostics, and Responses

| Opcode | Payload Fields | Semantics |
| :--- | :--- | :--- |
| `:browser/nav-state` | `{:url :title :status (:loading \| :interactive \| :complete) :can-back? :can-forward?}` | Navigation lifecycle and document metadata updates. |
| `:browser/a11y-tree` | `{:req-id :nodes [...]}` | Response to `:browser/query-a11y`. |
| `:browser/dom-result` | `{:req-id :nodes [...]}` | Response to `:browser/query-dom`. |
| `:browser/act-result` | `{:req-id :ok? :reason}` | Response to `:browser/act`. |
| `:browser/eval-result` | `{:req-id :ok? :value :error}` | Response to `:browser/eval`. |
| `:browser/snapshot-result` | `{:req-id :format :bytes}` | Response to `:browser/snapshot`. |
| `:browser/console` | `{:level (:log \| :warn \| :error) :text :source :line}` | Page console output. |
| `:browser/network` | `{:req-id :phase (:request \| :response \| :failed) :url :method :status}` | Opt-in network activity stream. |
| `:browser/dialog` | `{:dialog-id :kind (:alert \| :confirm \| :prompt \| :select \| :file) :message :options}` | Host-rendered dialog or picker request. |
| `:browser/message` | `{:channel :payload}` | Structured message emitted by page JS calling `window.dao.emit(channel, payload)`. |

### Signal Stream (`:signal-stream`)

All abnormal or boundary conditions emit structured signals rather than throwing across FFI or invoking host-local callbacks:

- `:browser.signal/unsupported-capability` — command requires a capability not provided by the active engine.
- `:browser.signal/gpu-fallback` — zero-copy GPU import unavailable; handler fell back to `:rgba-bytes`.
- `:browser.signal/shibi-denied` — command violated active `Shibi` origin, network, or fuel policy.
- `:browser.signal/eval-timeout` — `:browser/eval` exceeded `:timeout-ms`.
- `:browser.signal/process-crashed` — renderer or GPU subprocess exited unexpectedly (includes restartability metadata).

---

## Offscreen Texture Composition and Input Routing

### External Texture Handoff (`dao.nao.wgpu`)

`native/jolt-wgpu` maintains a generic external texture table (`surface-id -> wgpu::Texture`) with two update paths:

1. **Universal Baseline (`:rgba-bytes`)**: Copies pixel buffers into the bound `wgpu::Texture` via `queue.write_texture` (optionally scoped to `:dirty-rect`). Works on every OS and backend, and allows transparent frame streaming from a remote browser host over a network `dao.stream`.
2. **Zero-Copy GPU Import (`:gpu-handle`)**: Imports the engine's native offscreen surface directly into `wgpu` via HAL interop—`IOSurface` on Metal (macOS), `DMA-BUF` on Vulkan (Linux/Android), and `DXGI` shared handles on DirectX 12 (Windows)—with a lightweight vertical-flip shader pass where GL and Metal/Vulkan Y-axes differ.

`dao.postgraphics` consumes `:surface-id` through a declarative external-surface quad or 3D mesh opcode. Because the rendered page is a standard texture in the `wgpu` render pass, `dao.postgraphics` can apply rounded clipping, opacity, shaders, 3D transforms, and z-ordered overlays (menus, modals, agent annotations) cleanly on top of web content.

### Input, Focus, and IME Loop (`dao.gui` + SDL3)

Because offscreen browsers own no OS window, SDL3 receives all hardware input:

1. **Hit-Testing & Coordinate Transform**: `dao.gui` tests pointer coordinates against the browser quad's screen rect (2D) or raycasts to mesh UV coordinates (3D), converts them to logical viewport `(x, y)`, and appends `:browser/pointer` / `:browser/wheel` to `:in`. Pointer-down captures subsequent move/up events until release so text selection and scrollbar dragging work across quad boundaries.
2. **Focus & Keyboard**: Clicking inside the quad emits `:browser/focus {:focused? true}` and routes `:browser/key` and `:browser/ime` to `:in`; clicking outside blurs it. Global `dao.gui` hotkeys can be intercepted prior to forwarding.
3. **Reverse UI Feedback**: `dao.gui` observes `:browser/cursor` (calling `SDL_SetCursor`), `:browser/ime-caret` (transforming the viewport caret rect back to window coordinates for `SDL_StartTextInput` / `SDL_SetTextInputArea`), and `:browser/popup` (compositing `<select>` or tooltip textures over the main quad).
4. **Optional Low-Latency Fast Path**: If 120 Hz pointer motion or smooth scrolling exhibits roundtrip jitter through the Scheme/Clojure interpreter, `dao.gui` can mirror the active browser's `(rect, scale, focused?)` metadata down to `native/jolt-wgpu` so high-frequency `pointer-move` and `wheel` events forward directly from SDL3 into the host handler while navigation, focus, and automation remain on `dao.stream`.

---

## Pluggable Host Effect Handlers

| Engine | Process Model | Offscreen Texture Path | Platform Reach | Key Host-Boundary Notes |
| :--- | :--- | :--- | :--- | :--- |
| **Chromium (CEF)** | Multi-process (renderer, GPU, utility) | OSR shared textures (Metal, DX12, Vulkan DMA-BUF) + CPU `OnPaint` fallback | macOS, Linux, Windows | Configure `browser_subprocess_path` to a dedicated lightweight helper binary so CEF never re-execs the Jolt/Chez runtime. Full web compatibility; ~150–250+ MB footprint; proprietary codecs require custom builds. |
| **Servo (`libservo`)** | In-process Rust library | Offscreen `RenderingContext` → `wgpu::Texture` HAL import (Metal/Vulkan) + CPU readback | macOS, Linux, Windows, Android | Same Rust ecosystem as `native/jolt-wgpu`. Zero-copy works on Metal/Vulkan; Windows ANGLE currently falls back to CPU readback. ~125–190 MB footprint; web compat improving rapidly but less complete than Chromium on arbitrary SPAs. |
| **WebKit** | OS service / multi-process | `WKWebView` / `WebKitGTK` snapshot or platform surface bridge; native overlay fallback | macOS, iOS, Linux | Minimal binary footprint; essential path for **iOS** where App Store and JIT rules prohibit bundling CEF or Servo. Native child-view overlay mode available when z-ordering under `dao.postgraphics` is not required. |
| **Firefox (Gecko / GeckoView)** | Multi-process | Headless/offscreen surface bridge (GeckoView `SurfaceTexture` on Android; Gecko embedder on desktop) | Android, Desktop (experimental embed) | Strong standards compliance and Android `SurfaceTexture` interop; heavier desktop embedding maintenance than CEF or Servo. |
| **Remote / Mock** | Network peer or in-memory stream | `:rgba-bytes` or compressed frame stream | Any | Lets a browser running on a remote node project into a local `dao.postgraphics.wgpu` terminal, or provides deterministic recorded streams for CI tests. |

---

## Usage Patterns (Interpreters over One Stream)

- **Embedded WebView in `dao.postgraphics.wgpu`**: Open with `:output :gpu-texture` and `:gpu-stream`. `dao.postgraphics` projects `:surface-id`; `dao.gui` bridges SDL3 input, cursor, and IME.
- **Headless Automation and AI Agents**: Open with `:output :none` (zero GPU cost). An agent holding a `Shibi` token navigates, reads `:browser/a11y-tree` and `:browser/nav-state`, and emits `:browser/act` or `:browser/eval`—with no external CDP or Playwright daemon required.
- **Live Human + Agent Co-Piloting**: Both `dao.gui` and an AI agent attach to the same `:in`/`:out` streams. A human can watch an agent drive a rendered browser surface in real time and take over with the mouse at any instant. Conversely, a headless agent encountering a login wall or CAPTCHA emits `:browser/set-output {:mode :gpu-texture}` so `dao.gui` surfaces the live texture for human completion.
- **Deterministic Replay and Testing**: Recording `:in` and `:out` captures the full causal history of a browser session as immutable datoms, allowing offline inspection and mock-stream replay in `dao.gui` and agent tests.

---

## Security and Capability Model (`Shibi`)

The host effect handler is the sole enforcement point for browser capabilities:

- **Origin & URL Allowlists**: `:browser/navigate` and `:browser/intercept` are validated against the attached `Shibi` lease before reaching the engine.
- **Capability Scopes**: High-privilege commands (`:browser/eval`, `:browser/cookies`, `:browser/intercept`, `:browser/drop`, persistent `:profile`) are rejected with `:browser.signal/shibi-denied` unless explicitly granted in the session's `Shibi` token.
- **Resource & Fuel Bounds**: `:browser/eval` enforces `:timeout-ms` limits, and `:browser/frame` respects backpressure (dropping intermediate frames when the compositor lags rather than growing unbounded buffers on `:out`).
- **Process & Profile Isolation**: `:profile :ephemeral` guarantees zero disk persistence for untrusted sessions or agent runs.

---

## Architectural Invariants

1. **No raw callbacks crossing the stream boundary**: Engine callbacks (paint, cursor, dialog, JS bridge, network) remain strictly confined inside the host effect handler and enter the system solely as immutable records on `:out` or `:signal-stream`.
2. **Engine agnosticism above the boundary**: `dao.postgraphics`, `dao.gui`, `dao.nao.wgpu`, and automation interpreters never depend on CEF, Servo, WebKit, or Gecko types.
3. **Bounded frame backpressure**: Slow consumers never cause unbounded texture or pixel-buffer accumulation; `:browser/frame` drops stale intermediate frames and retains the latest surface state.
4. **Explicit capability degradation**: Missing engine capabilities never panic across FFI; they are declared on `open!` and signaled via `:signal-stream`.

---

## Phased Implementation Plan

1. **Phase 0 — Protocol & Mock Handler (`.cljc`)**: Define `dao.stream.browser` message schemas, `:signal-stream` codes, and an in-memory mock/replay handler to test `dao.gui` and agent interpreters deterministically.
2. **Phase 1 — External Texture Primitive (`dao.nao.wgpu` + `dao.postgraphics`)**: Add the `surface-id -> wgpu::Texture` registry with `upload_rgba` in `native/jolt-wgpu` and the declarative external-surface quad opcode in `dao.postgraphics`.
3. **Phase 2 — First Host Effect Handler**: Implement either **CEF** (via a dedicated helper executable) or **Servo** (`libservo`) over `:rgba-bytes` transport first to validate end-to-end rendering, navigation, SDL3 input routing, IME caret placement, and cursor updates.
4. **Phase 3 — Zero-Copy GPU Import & Automation**: Enable `:gpu-handle` shared texture import (Metal `IOSurface`, Vulkan `DMA-BUF`, DX12 `DXGI`), add `:browser/query-a11y` and `:browser/act` for agent workflows, and add WebKit/Gecko handlers as needed per target platform.
