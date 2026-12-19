Completed-GMT: 2026-12-19 17:19:00 GMT
Completed-Local: 2026-12-20 00:19:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# WebGPU + Streaming-UI Presentation Latency: State of the Art (2023–2026)

Prompt: `collab/dao-postgraphics/1797700566000-gemini-webgpu-latency.prompt.md`

## Q1. End-to-End Latency Anatomy of an `rAF`-Driven WebGPU Canvas on Desktop Chrome

- **Pipeline stages (input → photons):**
  1. **OS input queue → Chrome routing**: Raw pointer/keyboard events hit-test on Chrome's compositor thread and dispatch to the Blink main thread (or Worker) ([RenderingNG architecture](https://developer.chrome.com/docs/chromium/renderingng-architecture)).
  2. **Vsync pacing (`BeginMainFrame` / `rAF`)**: Viz drives `rAF` from macOS `CVDisplayLink` (experimental replacement: `--enable-features=CADisplayLinkInGpu`, tracked under issue 345275139) ([Chromium issue 582409897](https://issues.chromium.org/issues/582409897)).
  3. **JS reducer + WebGPU encoding**: App reducer → immutable world state → WebGPU command encoding (`createCommandEncoder` → `finish` → `queue.submit`). JS calls return immediately while validation and command serialization cross IPC to the GPU process ([WebGPU vs WebGL2, Sep 2026](https://csarko.sh/research/webgpu-vs-webgl2)).
  4. **GPU process (Dawn → Metal)**: Dawn validates on the device timeline, encodes Metal command buffers, commits to the GPU, calls `waitUntilScheduled` during `EndAccess`, and signals an `MTLSharedEvent` on the `IOSurface`-backed `SharedImage` ([Chromium issue 40204611](https://issues.chromium.org/issues/40204611), [Chromium issue 548320848](https://issues.chromium.org/issues/548320848)).
  5. **Viz / CoreAnimation handoff & backpressure**: `iosurface_image_backing.mm` blocks on Dawn's `commandsScheduledFuture` before CoreAnimation reads the `IOSurface`. `CALayerTreeCoordinator::ApplyBackpressure()` polls `fence.HasSignaled()` for the prior frame's Metal fences in a 1 ms sleep loop to throttle `BeginMainFrame` ([Chromium issue 548320848](https://issues.chromium.org/issues/548320848)).
  6. **OS compositor & scanout**: Because Chrome submits an `IOSurface` overlay candidate to WindowServer/CoreAnimation rather than scanning out directly, frames wait for the next compositor vsync deadline ([Chromium issue 41158934](https://issues.chromium.org/issues/41158934)).
- **Baseline frame-pipeline depth on macOS (vsynctester.com mouse-lag measurement, macOS 15.7.1 MBP, Oct 2025):**
  - **Chrome 142 at 120 Hz internal ProMotion:** 120 fps, **2 frames (~16.7 ms)** input-to-display lag ([Chromium issue 41158934, comment #59](https://issues.chromium.org/issues/41158934)).
  - **Chrome 142 at 60 Hz internal:** 60 fps, **3 frames (~50.0 ms)** lag (vs Safari 18.6 at 2 frames / ~33.3 ms) ([Chromium issue 41158934, comment #59](https://issues.chromium.org/issues/41158934)).
  - **Chrome 142 at 30 Hz external:** 30 fps, **2 frames (~66.7 ms)** lag ([Chromium issue 41158934, comment #59](https://issues.chromium.org/issues/41158934)).
  - *(Context: Windows DWM windowed flip swap chains historically run 3 frames best-case, up to 6 frames worst-case — [Chromium issue 41158934, comment #48](https://issues.chromium.org/issues/41158934)).*
- **Typical millisecond breakdowns (simple vs moderate scenes):**
  - **Simple/medium 2D/UI interaction (input → `rAF` submit only, excluding GPU + display scanout):** A 600,000-node WebGPU visualization measured **4.6 ms pan / 5.9 ms zoom** median (**7.7 / 10.3 ms** p95) and **6.3 ms selection-to-submit** median (**10.6 ms** p95) ([Optravo](https://optravo.org/)).
  - **Moderate 3D scene (Day Hike, Babylon.js 9.18, 222–229 draw calls, Apple M4, Chrome 153 Metal, Sep 2026):** **22.69 ms** at 1200×2029 (vs WebGL2 24.22 ms, where JS was only 3.79 ms — GPU-bound) and **45.21 ms** at 2400×4058 (vs WebGL2 55.14 ms; bandwidth/MSAA-bound) ([WebGPU vs WebGL2](https://csarko.sh/research/webgpu-vs-webgl2)).
  - **Metal schedule vs completion (M1 MBP trace):** Normal workload: **~1 ms** to schedule, **~5.5 ms** to `MTLSharedEvent`/completion; overloaded workload: **26 ms** completion with up to **24 ms** synchronous `waitUntilScheduled` stalls ([Chromium issue 40204611, comment #23](https://issues.chromium.org/issues/40204611)).

---

## Q2. `getCurrentTexture()` + Per-Frame Resource Rebuilds vs Persistent Caches

- **Rebuilding pipelines/shaders per frame (`createRenderPipeline`) is catastrophic:**
  - `device.createRenderPipeline()` returns immediately to JS, **but** compilation executes on the device timeline in the GPU process and stalls the GPU queue when first used if unfinished. Always cache pipelines and use `createRenderPipelineAsync()` ([Khronos WebGPU Best Practices](https://www.khronos.org/developers/linkto/webgpu-best-practices), [WebGPU vs WebGL2 §4.5](https://csarko.sh/research/webgpu-vs-webgl2)).
  - Measured synchronous compile stalls: **130–400 ms** on mobile ([DriftEngine Releases, Nov 2026](https://driftengine.dev/releases)), and extreme cold shader compiles up to **~9–10.3 s** (`10,354 ms`) on Windows FXC/DXC ([Chromium issue 592730642](https://doc-2mg0-27og-issuetracker.googleusercontent.com/issues/592730642)). Even one runtime variant cache miss causes a visible frame hitch ([WebGPU vs WebGL2 §4.5](https://csarko.sh/research/webgpu-vs-webgl2)).
  - Runtime GLSL→WGSL translation (e.g., Babylon's `glslang` + `twgsl` = 2.74 MB / 914 KB gzipped) runs synchronously on the main thread and pushed cold start to **1.37 s** vs 1.1 s on WebGL2 ([WebGPU vs WebGL2 §4.7](https://csarko.sh/research/webgpu-vs-webgl2)).
- **Bind-group & uniform-upload costs (M1 Mac, 75 Hz benchmark — [WebGPU Fundamentals: Speed and Optimization](https://webgpufundamentals.org/webgpu/lessons/webgpu-optimization.html)):**
  - WebGPU intentionally puts heavy validation in `createBindGroup()` so `setBindGroup()` only checks layout identity ([WebGPU Bind Group Layouts](https://webgpufundamentals.org/webgpu/lessons/webgpu-bind-group-layouts.html)). Share fixed `GPUBindGroupLayout` indices (e.g., `@group(0)` for frame globals) across pipelines ([Khronos WebGPU Best Practices](https://www.khronos.org/developers/linkto/webgpu-best-practices)).
  - Per-object uniform buffer + per-object `queue.writeBuffer`: **~8,000 cubes** at 75 Hz (9,000 at 1×1 px).
  - Splitting shared/global uniforms out of per-object buffers: **−16% math time**.
  - Consolidating into **one large 256 B-aligned uniform buffer + a single `queue.writeBuffer()`**: **−40% JS time** (per-call IPC/validation overhead dominates raw byte copy).
  - Pre-mapped transfer buffer pool (`MAP_WRITE | COPY_SRC` + `copyBufferToBuffer` + post-submit `mapAsync`): **~15,000 cubes** at 75 Hz (18,000 at 1×1 px — **+87% to 2×** throughput). *(Note: for WASM linear memory, `queue.writeBuffer()` is often still preferred to avoid an extra JS copy — [Khronos WebGPU Best Practices](https://www.khronos.org/developers/linkto/webgpu-best-practices).)*
  - Eliminating per-object typed-array `.subarray()` allocations via offset math: **~7% faster**.
- **`GPURenderBundle` & `getCurrentTexture()`:**
  - `GPURenderBundle` is a **CPU-only** win (skips command validation on replay); re-recording bundles every frame eliminates the benefit, so keep static draw commands in bundles and update dynamic uniforms/transforms via `queue.writeBuffer()` ([Chrome for Developers: large-scene-rendering](https://developer.chrome.com/docs/modern-web-guidance/guides/performance/large-scene-rendering), [WebGPU vs WebGL2 §2](https://csarko.sh/research/webgpu-vs-webgl2)).
  - `getCurrentTexture()` acquires the current frame's swapchain texture (invalidated after presentation — [W3C WebGPU](https://www.w3.org/TR/webgpu/), [gpuweb#1781](https://github.com/gpuweb/gpuweb/issues/1781)). Use explicit `loadOp: 'clear'` and `storeOp: 'discard'` on transient/MSAA/depth attachments (Chrome 146 added transient attachments for tile-based GPUs like Apple Silicon; storing an unneeded 4× MSAA buffer at 2.4 Mpx wastes ~88–127 MB/frame, ~0.73–1.3 ms bandwidth ceiling — [WebGPU vs WebGL2 §3.4](https://csarko.sh/research/webgpu-vs-webgl2)).
- **When a "closed command plan" (recreate everything per frame) hurts vs stays negligible:**
  - **Negligible:** Re-recording a `GPUCommandEncoder` for a few hundred simple draws when `GPURenderPipeline`s, `GPUShaderModule`s, and `GPUBindGroupLayout`s are persistent/cached and uniform data is packed into 1–2 `writeBuffer` calls.
  - **Hurts immediately:** Recreating `GPURenderPipeline` or `GPUShaderModule` per frame, issuing thousands of per-draw `createBuffer`/`createBindGroup`/`writeBuffer` calls, or re-recording `GPURenderBundle`s on every frame.

---

## Q3. Input-to-Paint Optimizations Known in 2026 (Chrome / WebGPU)

- **Input coalescing & resampling:**
  - Chrome aligns `pointermove` to `rAF` cadence ([Chrome for Developers: Aligned input events](https://developer.chrome.com/blog/aligning-input-events)). Use `PointerEvent.getCoalescedEvents()` (Limited availability, HTTPS-only) to read sub-frame samples without raising dispatch rate ([MDN](https://developer.mozilla.org/en-US/docs/Web/API/PointerEvent/getCoalescedEvents)).
  - `pointerrawupdate` (Limited availability, HTTPS-only, non-cancelable) fires immediately before the frame boundary, but doing heavy work inside it degrades responsiveness ([MDN](https://developer.mozilla.org/en-US/docs/Web/API/Element/pointerrawupdate_event)).
  - Chromium uses `kResampleInputEvents` / `kResamplingScrollEvents` predictors to align input coordinates to frame time ([Chromium issue 41385215](https://issues.chromium.org/41385215), [Chromium Blog](https://blog.chromium.org/2023/08/smoothing-out-scrolling-experience-in.html)).
- **`rAF` throttling pitfalls:**
  - Hidden tabs and offscreen iframes pause `rAF` completely ([TestMu AI](https://www.testmuai.com/learning-hub/requestanimationframe-browser-support/)).
  - Battery Saver / Low Power Mode halves compositor rate (120 Hz → 60 Hz or 30 Hz); Safari caps `rAF` near 60 fps by default ([RigPolice](https://rigpolice.com/mobile/tests/phone-refresh-rate-test/), [WebKit bug 173434](https://bugs.webkit.org/show_bug.cgi?id=173434)).
  - Avoid the **double-`rAF` anti-pattern** (`rAF(() => rAF(...))`), which deterministically adds **+1 full vsync interval** (+16.7 ms at 60 Hz, +8.3 ms at 120 Hz) ([Stack Overflow 44145740](https://stackoverflow.com/questions/44145740/how-does-double-requestanimationframe-work)).
- **`OffscreenCanvas` in a Web Worker (`transferControlToOffscreen()`):**
  - **Widely Available** (Baseline since Sep 27, 2025) and supported with WebGPU ([Web features explorer](https://web-platform-dx.github.io/web-features-explorer/widely-available/), [Chrome for Developers: large-scene-rendering](https://developer.chrome.com/docs/modern-web-guidance/guides/performance/large-scene-rendering)).
  - Decouples WebGPU encoding/submission from main-thread DOM, layout, and `EventSource` JSON parsing ([freeCodeCamp, Aug 2026](https://www.freecodecamp.org/news/high-frequency-real-time-data-in-react-from-ring-buffers-to-offscreencanvas/)).
  - **Transport trade-off:** Structured-clone `postMessage` adds **milliseconds** (and can introduce 1–2 frames of scheduling lag if uncoordinated); `SharedArrayBuffer` + `Atomics` ring buffer cuts transfer to **microseconds** with zero GC, but requires Cross-Origin Isolation (`COOP`/`COEP`) ([Medium/DevSphere](https://medium.com/devsphere/developing-zero-latency-javascript-graphics-rendering-pipelines-for-immersive-interfaces-564948b7a7d6), [freeCodeCamp](https://www.freecodecamp.org/news/high-frequency-real-time-data-in-react-from-ring-buffers-to-offscreencanvas/)).
- **GPU queue stalls & visibility to `rAF` cadence:**
  - **Yes — a busy GPU queue delays the next `rAF` without triggering TDR.** Chromium's `cc::SchedulerStateMachine` enforces `kMaxPendingSubmitFrames = 1` by default, applying compositor backpressure when buffers are exhausted ([Chromium issue 497284917](https://issues.chromium.org/issues/497284917)). On macOS Metal, `CALayerTreeCoordinator::ApplyBackpressure()` blocks `BeginMainFrame` 1:1 with GPU completion time ([Chromium issue 548320848](https://issues.chromium.org/issues/548320848)).
  - Do **not** call `queue.onSubmittedWorkDone()` before `buffer.mapAsync()` — the spec already orders `mapAsync` after prior queue work, and `onSubmittedWorkDone()` waits on unrelated later submits ([MDN](https://developer.mozilla.org/en-US/docs/Web/API/GPUQueue/onSubmittedWorkDone)).
  - *(Windows note: Chrome on Windows currently adds a **~2.5 ms** polling timer floor to `mapAsync()` / `onSubmittedWorkDone()` vs 0.05–0.08 ms in Dawn native — [Chromium Issue Tracker 582387826](https://issuetracker.google.com/issues/582387826).)*
- **Chrome flags & Web APIs — verified 2026 status:**
  - `desynchronized: true`: Supported on `2d` and `webgl`/`webgl2`, **NOT** standardized or shipped on WebGPU `GPUCanvasConfiguration` ([Chrome Blog](https://developer.chrome.com/blog/desynchronized), [gpuweb#1224](https://github.com/gpuweb/gpuweb/issues/1224), [W3C WebGPU](https://www.w3.org/TR/webgpu/)).
  - `scheduler.yield()`: Shipped in Chrome; preferred over deprecated `navigator.scheduling.isInputPending()` for breaking up long reducer/compile tasks ([web.dev: Optimize long tasks](https://web.dev/articles/optimize-long-tasks), [MDN `isInputPending`](https://developer.mozilla.org/en-US/docs/Web/API/Scheduling/isInputPending)).
  - `isPresenting`: **Deprecated WebVR 1.1 only** (`VRDisplay`), not a WebGPU/canvas API ([MDN](https://developer.mozilla.org/en-US/docs/Web/API/VRDisplay/requestPresent)).
  - `canvas.requestFrame`: **Does not exist** in W3C WebGPU or Chrome ([W3C WebGPU](https://www.w3.org/TR/webgpu/)).
  - `requestVideoFrameCallback()`: Video-only (`HTMLVideoElement`), not for WebGPU canvases ([web.dev](https://web.dev/articles/requestvideoframecallback-rvfc)).
  - Experimental HTML-in-Canvas (`drawElementImageToTexture()`): Documented Oct 2026 for uploading DOM elements directly into WebGPU textures ([Chrome for Developers](https://developer.chrome.com/docs/web-platform/html-in-canvas/webgpu)).

---

## Q4. Server-Streamed UI (SSE) Layered Beside a GPU Canvas — Budgets & Pitfalls

- **Where latency hides in SSE + GPU hybrid architectures:**
  - **HTTP/1.1 6-connection limit per browser+domain** (marked *Won't fix* in Chrome/Firefox); use HTTP/2 (typically 100 concurrent streams) or HTTP/3 to avoid stalling action POSTs behind open SSE streams ([MDN: Using SSE](https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events/Using_server-sent_events), [Anant Agarwal, Oct 2026](https://anantagarwal.me/posts/how-it-works/server-sent-events/)).
  - **TCP Nagle / delayed ACK:** Linux Nagle defaults can hold small (<50 B) SSE chunks for **up to 40 ms** unless the server sets `TCP_NODELAY` ([Anant Agarwal](https://anantagarwal.me/posts/how-it-works/server-sent-events/)).
  - **Proxy buffering:** nginx/reverse proxies silently buffer `text/event-stream` unless `X-Accel-Buffering: no` (and `proxy_pass_header X-Accel-Buffering;` across chained proxies) is configured ([nginx/nginx#1505](https://github.com/nginx/nginx/issues/1505), [Stack Overflow 61029079](https://stackoverflow.com/questions/61029079/how-to-turn-off-buffering-on-nginx-server-for-server-sent-event)).
  - **Main-thread contention:** `EventSource` fires `onmessage` on the main thread; JSON parsing bursts + synchronous DOM style/layout/paint thrash (which scales non-linearly past ~1k–2k dynamic DOM nodes) directly compete with the WebGPU terminal's `rAF` ([web.dev: Optimize INP](https://web.dev/articles/optimize-inp), [FortDevelopers](https://blogs.fortdevelopers.com.ng/canvas-webgl-rendering-pipelines.html)).
- **Batching, throttling, & sync patterns:**
  - **Coalesce SSE patches per `rAF` tick (never reduce/compile/render inside `onmessage`):** Buffer incoming events in a mutable queue/ring buffer and drain once per `rAF`; `rAF` batching is strictly better than debouncing, which can starve under continuous streams ([Real-Time Rendering Performance](https://www.real-time-websocket.com/frontend-real-time-state-hooks-ui-patterns/real-time-rendering-performance/), [freeCodeCamp](https://www.freecodecamp.org/news/high-frequency-real-time-data-in-react-from-ring-buffers-to-offscreencanvas/)).
  - **Demand-driven rendering (dirty flag):** Chromium observes up to **70%** of web `rAF` ticks produce `no-damage` frames ([Chromium issue 497284917](https://issues.chromium.org/issues/497284917)); only compile/submit when state version advances or an animation is active.
  - **Single coordinated tick for HTML/SSE peer + WebGPU canvas:** Driving a DOM overlay and a WebGPU canvas from separate `rAF` loops lets them drift by 1 frame ([Stack Overflow 77354484](https://stackoverflow.com/questions/77354484/delayed-frames-while-using-webgpu)).
  - **Optimistic local prediction vs strict server round-trip:** Waiting for *input → network POST → server reducer → SSE push → client compile → next rAF → 2–3 frame compositor pipeline* easily breaks the **100 ms** RAIL immediacy threshold. Running the same deterministic reducer locally for **<50 ms** optimistic feedback and reconciling against authoritative stream events (replaying unacknowledged inputs on mismatch; optional 65–100 ms lerp for remote entities) resolves perceived lag while preserving stream authority ([Web Game Dev: Prediction & Reconciliation](https://www.webgamedev.com/backend/prediction-reconciliation), [Colyseus docs](https://docs.colyseus.io/netcode/client-prediction), [Medium/Bhagya Rana](https://medium.com/@bhagyarana80/instant-ux-with-react-19-server-actions-7efb3be2a098)).
- **Published latency budgets (Chrome / web.dev):**
  - **8.3 ms** (120 Hz frame) / **16.67 ms** (60 Hz frame; **10 ms** JS budget after ~6 ms browser overhead — [web.dev: RAIL](https://web.dev/articles/rail), [DEV Community](https://dev.to/tawe/requestanimationframe-explained-why-your-ui-feels-laggy-and-how-to-fix-it-3ep2)).
  - **50 ms** main-thread long-task threshold & RAIL event-processing budget ([web.dev: Optimize long tasks](https://web.dev/articles/optimize-long-tasks), [web.dev: RAIL](https://web.dev/articles/rail)).
  - **100 ms** RAIL ceiling for "instantaneous" feel ([web.dev: RAIL](https://web.dev/articles/rail)).
  - **200 ms** Core Web Vitals "Good" INP / **500 ms** "Poor" INP ([web.dev: INP](https://web.dev/articles/inp)).

---

## Q5. Known macOS Chrome + Metal Backend Gotchas & Regressions (2023–2026)

- **60 Hz vs 120 Hz ProMotion extra latency frame:** On macOS 15.7.1 MBP with Chrome 142, 60 Hz mode consistently incurred **3 frames (~50 ms)** of presentation lag versus **2 frames (~16.7 ms)** at 120 Hz ProMotion ([Chromium issue 41158934, comment #59](https://issues.chromium.org/issues/41158934)).
- **Active — Periodic ~10 s dropped-frame bursts on ProMotion (Nov 2026, Chrome 146–160, Status: New):** Every **~10.06 s**, Chrome drops **8–17 consecutive frames** (~130–250 ms burst) and starts `rAF` 4–8 ms late while the main thread is idle. Does not happen at fixed 60 Hz or in Safari; suspected ProMotion ~80 Hz step-down on a 120 Hz `CVDisplayLink` grid (test workaround: `--enable-features=CADisplayLinkInGpu`) ([Chromium issue 582409897](https://issues.chromium.org/issues/582409897)).
- **Active — Unbounded Metal fence poll freeze (Aug 2026, Chrome M141–M154, P2/S2):** `CALayerTreeCoordinator::ApplyBackpressure()` polls `fence.HasSignaled()` with `Sleep(1ms)` and no timeout/exit; slow GPU submits stall presentation and freeze `rAF` 1:1 with GPU duration (e.g., 15.4 s GPU → 15.4 s stall), and a stuck fence kills the GPU process across all tabs ([Chromium issue 548320848](https://issues.chromium.org/issues/548320848)).
- **Low Power Mode + ProMotion mismatch (Mar 2026):** When macOS Low Power Mode caps ProMotion to 60 Hz, Chrome initially reports 120 Hz/120 fps until reload, wasting half of submitted frames ([Chromium issue 495538198](https://issues.chromium.org/issues/495538198)).
- **No `CAMetalLayer` low-latency knobs or `desynchronized` on WebGPU macOS:** Chrome renders WebGPU into an `IOSurface`-backed `SharedImage` composited by CoreAnimation; `CAMetalLayer.maximumDrawableCount = 2` and `presentsWithTransaction` are native-only ([rune research](https://github.com/anomalyco/rune/blob/dev/research/04-language-gpu-renderer.md)), and WebGPU `desynchronized` is not implemented on macOS Metal ([gpuweb#1224](https://github.com/gpuweb/gpuweb/issues/1224), [gpuweb#1548](https://github.com/gpuweb/gpuweb/issues/1548)).
- **Dual-display Skia Graphite + ANGLE Metal freeze (Jul 2025, Chrome 138, M3 Max):** Internal ProMotion 120 Hz + external 1440p monitor triggered `Failed to create render pipeline (4)` / uninitialized `SharedImage` freezes when Skia Graphite was active ([Chromium issue 430078427](https://issues.chromium.org/issues/430078427)).

---

## Latency Optimization Map

| Latency Lever | Expected Gain | Complexity | Fits a Stream Architecture? |
| :--- | :--- | :--- | :--- |
| **Cache `GPURenderPipeline` / `GPUShaderModule` / `GPUBindGroupLayout` + `createRenderPipelineAsync`** | Eliminates **130–400 ms+** first-use / per-frame compile stalls | Low | **Yes** — content-addressed cache keyed by shader/pipeline hash stays pure and declarative. |
| **Pack per-frame uniforms into 1 large 256 B-aligned buffer + 1 `queue.writeBuffer` (or mapped transfer pool)** | **−40% JS encode time** (up to **+87%–2×** draw throughput with mapped pool) | Low–Medium | **Yes** — compiler lowers the frame's declarative command list into one flat staging slice per tick. |
| **Coalesce SSE/event bursts per `rAF` + demand-driven dirty flag** | Eliminates redundant mid-frame reductions/compiles and up to **70%** `no-damage` ticks | Low | **Yes** — fold all events arrived since last tick in one reducer step before compiling the frame. |
| **Server `TCP_NODELAY` + HTTP/2 + `X-Accel-Buffering: no`** | Removes up to **40 ms** Nagle delay + eliminates HTTP/1.1 6-connection stalls & proxy buffering | Low | **Yes** — pure transport hygiene for the event stream. |
| **Local optimistic reducer prediction + authoritative stream reconciliation** | Cuts perceived input latency from **RTT + 50–100 ms+** down to **16–50 ms** (local frame pipeline) | Medium–High | **Yes (best fit)** — the single pure reducer already exists; run it optimistically on local input and reconcile on stream ack. |
| **Retain `GPURenderBundle` across patches + update dynamic uniforms via `writeBuffer`** | Large CPU encode reduction on high-draw static/semi-static scenes (**CPU-only**) | Medium | **Partial** — fits if the compiler emits structural-change epoch IDs so bundles only re-record on topology change. |
| **`OffscreenCanvas` in Worker (+ `SharedArrayBuffer` ring buffer)** | Isolates WebGPU encoding from main-thread DOM/SSE jank; SAB keeps handoff to **microseconds** | Medium–High | **Yes** — clean boundary if command list is serialized as a flat binary buffer; requires `COOP`/`COEP` for SAB. |
| **Coordinate HTML/SSE peer & WebGPU canvas in one `rAF` + `storeOp: 'discard'` on transient targets** | Removes **1-frame** DOM/canvas drift + saves **~0.7–1.3 ms** tile bandwidth on Apple Silicon | Low | **Yes** — single presentation clock for both peers; declarative pass descriptors already control `storeOp`. |
| **Sub-frame input (`getCoalescedEvents` / `pointerrawupdate`)** | Finer pointer trajectories (minimal gain for discrete clicks/keys) | Low | **Partial** — useful for drag/brush/scroll gestures; overkill for discrete UI commands. |

---

## Unverified / Gaps
- No published ms-level microbenchmark isolates `createBindGroup()` + `createRenderPipeline()` on an *already-warm* Dawn Metal shader cache (published figures measure cold/first-use compile stalls and aggregate `writeBuffer`/mapped-buffer throughput).
- No published controlled ms-level benchmark directly compares `OffscreenCanvas` Worker vs main-thread WebGPU `<canvas>` presentation latency in Chrome 2025–2026.
- Current default-enabled status of `kResampleInputEvents` on stable desktop Chrome 2026 and post-Nov-2026 patch status of Chromium issues `548320848` and `582409897` were not directly verified beyond their latest indexed comments (Sep–Nov 2026).

---

## What to Measure First in a Demo Like Ours
1. **Split the clock end-to-end with `performance.now()` timestamps per interaction:** log `t0` (pointer/keydown `event.timeStamp`), `t1` (event ack / SSE arrival), `t2` (reducer + command-compiler finish), `t3` (`rAF` callback entry), and `t4` (`queue.submit` return) so you immediately see whether the lag is **network/SSE round-trip**, **main-thread JS/DOM/reducer**, or **rAF/GPU pipeline**.
2. **Audit per-frame GPU object churn in DevTools Performance + WebGPU inspector:** count how many `createRenderPipeline`, `createShaderModule`, `createBindGroup`, `createBuffer`, and `queue.writeBuffer` calls fire per frame — any pipeline/shader creation inside `rAF` or >100 `writeBuffer` calls/frame is an immediate red flag.
3. **Check transport & peer contention before touching shaders:** verify in Chrome DevTools Network whether SSE runs over HTTP/2 (not HTTP/1.1 6-connection stalled), has `TCP_NODELAY` / no proxy buffering, and measure whether temporarily disabling the parallel HTML/SSE DOM peer cuts `rAF` main-thread delay.
4. **Isolate macOS display/Metal cadence:** compare `rAF` inter-frame deltas (`performance.now()` gaps) on internal ProMotion 120 Hz vs fixed 60 Hz (watch for 3-frame/50 ms 60 Hz lag `#41158934` and ~10 s ProMotion drops `#582409897`), and record a Chrome `chrome://tracing` (`gpu,viz,toplevel`) trace to confirm whether `CALayerTreeCoordinator::ApplyBackpressure()` is stalling `BeginMainFrame`.
