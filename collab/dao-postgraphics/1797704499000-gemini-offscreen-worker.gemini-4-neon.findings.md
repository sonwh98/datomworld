Completed-GMT: 2026-12-19 18:27:00 GMT
Completed-Local: 2026-12-20 01:27:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# OffscreenCanvas + Web Worker Architecture for a Stream-Interpreted WebGPU Terminal

## Q1 — What `OffscreenCanvas` + Worker Actually Changes in Chromium RenderingNG / Viz

- **Jank isolation, not idle latency reduction:** `OffscreenCanvas` in a Dedicated Worker is primarily a **parallelism and jank-isolation** primitive, not a best-case idle latency reducer ([web.dev — OffscreenCanvas](https://web.dev/articles/offscreen-canvas), [MDN — OffscreenCanvas](https://developer.mozilla.org/en-US/docs/Web/API/OffscreenCanvas), [James Darpinian](https://james.darpinian.com/blog/latency-platform-considerations/)).
- **Direct Viz submission path:** Under Chromium's RenderingNG architecture ([RenderingNG architecture](https://developer.chrome.com/docs/chromium/renderingng-architecture)), a Worker that owns a transferred `OffscreenCanvas` holds its own `viz.mojom.CompositorFrameSink` and submits `CompositorFrame`s via `blink::CanvasResourceDispatcher::DispatchFrame` directly to the Viz display compositor—completely bypassing the Blink main thread ([crbug/574377140](https://issues.chromium.org/issues/574377140), [issuetracker:396460819](https://issuetracker.google.com/issues/396460819)).
- **Presentation cadence:** A transferred `OffscreenCanvas` presents on the Worker's `requestAnimationFrame` rendering step ([gpuweb#3295](https://github.com/gpuweb/gpuweb/issues/3295), [Stack Overflow 77814330](https://stackoverflow.com/questions/77814330/offscreen-canvas-in-web-worker-not-updating-when-editing-rendering-context)).

## Q2 — Worker Compatibility (WebGPU, CLJS/WASM, `rAF`, `EventSource`, Resize/Input)

- **WebGPU in Dedicated Workers:** `WorkerNavigator.gpu` is supported in Dedicated Workers over HTTPS ([MDN `WorkerNavigator.gpu`](https://developer.mozilla.org/en-US/docs/Web/API/WorkerNavigator/gpu), [MDN `GPU`](https://developer.mozilla.org/en-US/docs/Web/API/GPU), [W3C WebGPU Spec](https://www.w3.org/TR/webgpu/)). Rust `wgpu` targeting WASM supports it via `wgpu::SurfaceTarget::OffscreenCanvas` ([webgpu-worker](https://github.com/matthewjberger/webgpu-worker), [docs.rs wgpu OffscreenCanvas](https://docs.rs/wgpu/latest/wasm32-unknown-unknown/wgpu/?search=OffscreenCanvas)).
- **`rAF` and `EventSource` (SSE) work directly inside Workers:** Both `DedicatedWorkerGlobalScope.requestAnimationFrame()` ([MDN](https://developer.mozilla.org/en-US/docs/Web/API/DedicatedWorkerGlobalScope/requestAnimationFrame)) and **`EventSource` (SSE)** ([MDN `EventSource`](https://developer.mozilla.org/en-US/docs/Web/API/EventSource)) are natively available inside Dedicated Workers. This means the entire SSE ingestion → stream reducer → WebGPU command encoding loop can live inside a single Worker with zero main-thread hops.
- **DOM/input/resize constraints:** Workers have no DOM access, input listeners, or `ResizeObserver`. The main thread must proxy coalesced pointer/keyboard events and `ResizeObserver` (`devicePixelContentBoxSize`) dimensions to the Worker; the Worker must mutate `offscreenCanvas.width` / `height` **only** inside its `rAF` callback immediately before `getCurrentTexture()` ([MDN `transferControlToOffscreen`](https://developer.mozilla.org/en-US/docs/Web/API/HTMLCanvasElement/transferControlToOffscreen), [HTML Standard — Canvas](https://html.spec.whatwg.org/multipage/canvas.html), [gpuweb#4388](https://github.com/gpuweb/gpuweb/issues/4388), [WebGPU Fundamentals — Resizing](https://webgpufundamentals.org/webgpu/lessons/webgpu-resizing-the-canvas.html)).

## Q3 — `SharedArrayBuffer` + `Atomics` vs. `postMessage` & COOP/COEP / DIP Requirements

- **Transfer cost:** Structured cloning a 90 MB `Int32Array` via `postMessage` measured **144.1 ms** vs. **0.35 ms** using a Transferable `ArrayBuffer` ([Stack Overflow 19152772](https://stackoverflow.com/questions/19152772/how-to-pass-large-data-to-web-workers)). `SharedArrayBuffer` + `Atomics` eliminates both copying and buffer-detachment/GC overhead, though `Atomics.wait()` is disallowed on the main thread ([MDN `SharedArrayBuffer`](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/SharedArrayBuffer), [JavaScriptBit](https://javascriptbit.com/sharedarraybuffer-atomics-javascript/)). One-time Worker spawn latency is ~5–30 ms ([PkgPulse 2026](https://www.pkgpulse.com/guides/web-workers-vs-worker-threads-vs-sharedarraybuffer-2026)).
- **Cross-browser `COOP`/`COEP` cost:** Enabling `SharedArrayBuffer` cross-browser requires `Cross-Origin-Opener-Policy: same-origin` plus `Cross-Origin-Embedder-Policy: require-corp` (or `credentialless`), which breaks OAuth popups relying on `window.opener` and blocks un-CORP'd third-party subresources/iframes ([Chrome Web Security](https://developer.chrome.com/docs/modern-web-guidance/guides/security/security), [MDN COOP](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Cross-Origin-Opener-Policy), [http.dev COOP](https://http.dev/cross-origin-opener-policy), [CentralCSP](https://centralcsp.com/en/blog/corp-vs-coep), [Chrome `iframe credentialless`](https://developer.chrome.com/blog/iframe-credentialless)).
- **`Document-Isolation-Policy` (DIP) alternative (Chromium-only):** Chrome/Edge 137+ (May 2025; Android 146) shipped `Document-Isolation-Policy: isolate-and-credentialless`, enabling `SharedArrayBuffer` per-document without breaking OAuth popups or cross-origin iframes—but it is not yet shipped in Firefox or Safari ([Chrome DIP Blog](https://developer.chrome.com/blog/document-isolation-policy), [http.dev DIP](https://http.dev/document-isolation-policy), [web-platform-dx/developer-signals#964](https://github.com/web-platform-dx/developer-signals/issues/964), [WordPress 7.1](https://make.wordpress.org/core/2026/07/22/client-side-media-processing-in-wordpress-7-1/)).

## Q4 — Benchmarks: Main Thread vs. Worker `OffscreenCanvas`

- **Idle main thread:** No published 2024–2026 controlled benchmark table was found measuring millisecond glass-to-glass latency differences between main-thread WebGPU and Worker `OffscreenCanvas` WebGPU on an idle main thread. Architecturally, idle latency gain is **~0 ms** (and proxying pointer/keyboard input from main thread to Worker can add **+0–1 frame** of input-to-photon latency if events miss the Worker's `rAF` window).
- **Busy main thread:** Whenever the main thread runs DOM layout, React/UI updates, or GC pauses >16 ms, Worker `OffscreenCanvas` eliminates dropped frames because `CompositorFrame` submission goes straight to Viz without waiting on the main thread ([RenderingNG architecture](https://developer.chrome.com/docs/chromium/renderingng-architecture), [jank diagnosis gist](https://gist.github.com/gi11es/ca7aa0a098fbbc2d59a5dadfecbe0b99)).

## Q5 — Recommended Architecture for a Stream-Interpreted Terminal Demo

- **Start on the main thread and profile first:** If the demo is a pure canvas terminal with minimal DOM chrome, main-thread WebGPU has zero input-proxy latency, simplest debugging, and identical idle latency ([jank diagnosis gist](https://gist.github.com/gi11es/ca7aa0a098fbbc2d59a5dadfecbe0b99)).
- **If moving to a Worker, put the entire pipeline in one Dedicated Worker:** Move `EventSource` (SSE) + Stream Reducer + WebGPU `OffscreenCanvas` together into a single Dedicated Worker. Because `EventSource` and `rAF` both run natively in the Worker, there is **zero** per-frame `postMessage` or `SharedArrayBuffer` needed for stream frames, and **zero** `COOP`/`COEP` header friction—the main thread only forwards coalesced input events and `ResizeObserver` sizes.

## Summary Table

| approach | latency gain | complexity | COOP/COEP needed | recommended for our demo |
| --- | --- | --- | --- | --- |
| Main-thread SSE + Reducer + WebGPU | Baseline (0 ms; lowest input latency when main thread is idle) | **Low** | No | **Yes (start here & profile)** |
| Split: Main-thread SSE/Reducer → `postMessage` (Transferable) → Worker `OffscreenCanvas` | ~0 ms idle; isolates render from DOM jank, adds IPC hop (~0.35 ms+ for large transfers) | **Medium** | No | **No** (unnecessary serialization/IPC hop) |
| Split: Main-thread SSE/Reducer → `SharedArrayBuffer` + `Atomics` → Worker `OffscreenCanvas` | ~0 ms idle; zero-copy IPC, isolates render from DOM jank | **High** | **Yes** (`COOP`+`COEP` cross-browser, or DIP Chrome 137+) | **No** (header/OAuth friction for no gain over all-in-Worker) |
| **All-in-One Dedicated Worker:** `EventSource` + Reducer + WebGPU `OffscreenCanvas` | ~0 ms idle (+0–1 frame input proxy); **major** jank immunity under heavy DOM/JS | **Medium** | **No** | **Yes (best Worker design if main thread janks)** |

## Unverified / Gaps

- **Controlled idle WebGPU ms benchmarks:** No published 2024–2026 controlled study comparing exact glass-to-glass ms latency of main-thread vs. Worker `OffscreenCanvas` WebGPU on an idle main thread was found; the ~0 ms idle / +0–1 frame input-hop conclusion is derived from Chromium RenderingNG / Viz architecture and `rAF` scheduling semantics.
- **Firefox / Safari DIP timeline:** `Document-Isolation-Policy` remains Chromium-only (Chrome/Edge 137+) with no confirmed Firefox or Safari shipping date as of Dec 2026.
