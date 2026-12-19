Created-GMT: 2026-12-19 14:32:14 GMT
Created-Local: 2026-12-19 09:32:14 EST
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)

# Task: WebGPU ground-truth check of the D2 browser seam

Role: Reviewer (WebGPU spec ground-truth check)

Implementers:
- Model: gemini-4-neon | Assigned: 2026-12-19 09:25:38 EST | Status: active | Rationale: WebGPU specification ground-truth check for collab/dao-postgraphics/1797690220000-gemini-desktop-webgpu-check.prompt.md

Prompt: `collab/dao-postgraphics/1797690220000-gemini-desktop-webgpu-check.prompt.md`

### Q1 — `getCurrentTexture()` Lifetime & `context.present()`
**VERDICT: DIVERGES**

- `GPUCanvasContext` has no `present()` method in WebGPU (only `configure()`, `unconfigure()`, `getCurrentTexture()`, and `getConfiguration()`); presentation is implicit during HTML's "Update the rendering" step, so calling `context.present()` throws a `TypeError`.
- The same-task acquire → encode → `queue.submit()` pattern is **required**, not merely sufficient: `getCurrentTexture()` schedules an automatic expiry task that destroys the texture after the current task, making cross-task submission/presentation invalid.
- WebGPU defines no "out-of-date" or "suboptimal" status on `getCurrentTexture()`; it throws `InvalidStateError` synchronously if unconfigured, and resizing `canvas.width`/`height` triggers "Replace the drawing buffer," which expires the current texture.

**Spec quotes & URLs:**
- [W3C WebGPU §3.2 / §21.2](https://www.w3.org/TR/webgpu/): `"WebGPU defines a new task source called the automatic expiry task source."` / `"GPUTexture s returned by getCurrentTexture()"` / `"During the same frame, getCurrentTexture() continues returning the same destroyed texture. Replace the drawing buffer sets the currentTexture to null."`
- [WebGPU Explainer](https://gpuweb.github.io/gpuweb/explainer/): `"During the \"Update the rendering\" step, the [[drawingBuffer]] becomes readonly."`
- [MDN `GPUCanvasContext.getCurrentTexture()`](https://developer.mozilla.org/en-US/docs/Web/API/GPUCanvasContext/getCurrentTexture): `"The getCurrentTexture() method of the GPUCanvasContext interface returns the next GPUTexture to be composited to the document by the canvas context."` (throws `"InvalidStateError DOMException"` if unconfigured).

### Q2 — Validation Timing & Error-Scope Model
**VERDICT: CONFORMS-WITH-CAVEAT**

- Modeling `:dispatched` → asynchronous `:validation-failed`/`:execution-failed` conforms for **device-timeline** errors: invalid shaders, pipelines, encoders, and destroyed resources (validated at `queue.submit()`) never throw synchronously at `submit()` and surface via `pushErrorScope()`/`popErrorScope()` or `uncapturederror`.
- **Caveat 1:** Content-timeline and WebIDL errors (e.g., wrong JS argument types, `getCurrentTexture()` on an unconfigured canvas, or `configure()` with an invalid format) **do** throw synchronous JS exceptions before reaching the device timeline.
- **Caveat 2:** `queue.onSubmittedWorkDone()` does not reject on validation errors, and on device loss `popErrorScope()` resolves to `null`, so distinguishing `:submitted` from `:validation-failed` requires pairing `popErrorScope()` with `device.lost`.

**Spec quotes & URLs:**
- [WebGPU Explainer](https://gpuweb.github.io/gpuweb/explainer/): `"Since validation and allocation occur asynchronously, errors are reported asynchronously."` / `"Unlike invalidity, destroyed-ness can change after creation, is not contagious, and is validated only when work is actually submitted (e.g. queue.writeBuffer() or queue.submit() ), not when creating dependent objects"` / `"Any device-timeline error from an operation is passed to the top-most error scope on the stack at the time it was issued."`
- [W3C WebGPU §22 Errors & Debugging](https://www.w3.org/TR/webgpu/) & [Chrome Modern Web Guidance](https://developer.chrome.com/docs/modern-web-guidance/guides/performance/data-parallel-computation): `"wrap each run's encoder.finish() and submit() in a 'validation' error scope, because invalid encoder commands are reported when the encoder finishes. Discard the result if the scope reports an error. mapAsync() rejects if the device is lost, and popErrorScope() then resolves to null."`

### Q3 — Swapchain Backpressure & Chrome Pool Depth
**VERDICT: DIVERGES**

- The WebGPU spec exposes **no swapchain object, no `present()`, no finite credit limit, no `full` error, and no "no pending image" or "outdated generation" signal**; calling `getCurrentTexture()` faster than the compositor consumes silently replaces `[[drawingBuffer]]` on the next task without requiring `configure()`.
- A finite swapchain credit returning `full` is a client-side abstraction modeled after native Vulkan/wgpu swapchains rather than browser `GPUCanvasContext` semantics.
- In Chromium, WebGPU uses Dawn directly (not ANGLE, except in OpenGL ES Compatibility Mode); `WebGPUSwapBufferProvider` passes `viz::TransferableResource` mailboxes to the compositor via `PrepareTransferableResource` and maintains a `SharedImagePool` with `max_pool_size = 4`.

**Spec quotes & Chromium references:**
- [gpuweb/gpuweb#3295](https://github.com/gpuweb/gpuweb/issues/3295): `"The compositor isn't guaranteed to pick up and display every rendered frame, especially if the machine is slow or overloaded."` / `"if you were to make a render loop with setInterval(drawFrame, 1) it would continue to function as expected (though there's no guarantee that every new texture would actually be composited.)"`
- [webgpu-native/webgpu-headers#88](https://github.com/webgpu-native/webgpu-headers/issues/88): `"Recent WebGPU IDL seems to have dropped references to swapchain entirely."` / `"Unlike WebGPU, in webgpu-native the presentation is expected to go through the actual native API presentation primitives. This means, it can fail."`
- [Chromium `webgpu_swap_buffer_provider.cc` (referenced in rune#6736)](https://github.com/anomalyco/rune/issues/6736) & [Chromium Issue 40279837](https://issues.chromium.org/40279837): `"WebGPUSwapBufferProvider creates its SharedImagePool with max_pool_size = 4 (webgpu_swap_buffer_provider.cc)"`; frames transfer via `WebGPUSwapBufferProvider::PrepareTransferableResource`.

### Q4 — Device Loss & In-Flight Operations
**VERDICT: CONFORMS-WITH-CAVEAT**

- Freezing dependent work on `:lost`, isolating the epoch, refusing automatic resubmit, and rebuilding from retained sources **conforms** to the spec: losing the device invalidates all owned GPU objects, rejects pending `mapAsync()` promises with `AbortError`, and resolves `device.lost` with `GPUDeviceLostInfo` (`"destroyed"` or `"unknown"`).
- **Caveat 1:** The spec explicitly guarantees **no settlement order** among `onSubmittedWorkDone()`, `mapAsync()`, `device.lost`, and `popErrorScope()`, so the client must not assume `device.lost` fires before `mapAsync()` rejects or assume whether in-flight GPU work finished.
- **Caveat 2:** Rebuilding on recovery must re-acquire a fresh `GPUAdapter` via `navigator.gpu.requestAdapter()`; calling `requestDevice()` again on the previously used adapter now rejects.

**Spec quotes & URLs:**
- [W3C WebGPU §3.2.2 Promise Ordering & Device Loss](https://www.w3.org/TR/webgpu/): `"onSubmittedWorkDone(). GPUBuffer . mapAsync(). GPUDevice . lost. GPUDevice . popErrorScope(). WebGPU does not make any guarantees about the order in which these promises settle (resolve or reject), except for the following"` / `"[[pending_map]] with an AbortError"` / `"lost with a new GPUDeviceLostInfo with reason set to reason"`.
- [Chrome Modern Web Guidance](https://developer.chrome.com/docs/modern-web-guidance/guides/performance/data-parallel-computation): `"Request a new adapter each time you create a device, including after device loss: an adapter can create only one device."`

### Q5 — 2025–2026 Spec Revisions Affecting Items 1–4
**VERDICT: CONFORMS-WITH-CAVEAT**

- **Adapter consumption (Chrome 140, Aug 2025):** `adapter.requestDevice()` marks the `GPUAdapter` as consumed and subsequent calls on the same adapter now **reject** (previously returning an already-lost device), directly impacting item 4's recovery path.
- **Synchronous invalid-format `configure()` error (Chrome 132, Jan 2025) & `getConfiguration()` (Chrome 131):** Passing an invalid format to `GPUCanvasContext.configure()` throws a synchronous JS error rather than an async validation error, affecting item 2's error model.
- **Unique submitted command buffers (Chrome 126–144) & Compatibility Mode (Chrome 139–146):** Duplicate `GPUCommandBuffer` entries in a single `queue.submit()` array are now a validation error, and opt-in `featureLevel: "compatibility"` (OpenGL ES 3.1) plus `GPUTextureUsage.TRANSIENT_ATTACHMENT` shipped in 2025–2026.

**Spec / release quotes & URLs:**
- [What's New in WebGPU (Chrome 140)](https://developer.chrome.com/blog/new-in-webgpu-140): `"According to the WebGPU specification, an adapter is marked as \"consumed\" upon a successful device request. Consequently, any subsequent requestDevice() calls using the same adapter will now result in a rejected promise. Previously, these calls would return a device that was lost at creation."`
- [What's New in WebGPU (Chrome 132)](https://developer.chrome.com/blog/new-in-webgpu-132): `"Configuring canvas context with invalid format throw JavaScript error."`
- [MDN `GPUQueue.submit()`](https://developer.mozilla.org/en-US/docs/Web/API/GPUQueue/submit): `"The array must not contain duplicate GPUCommandBuffer objects — each one can only be submitted once per submit() call."`

### Overall Summary
Two of the seam's four browser assumptions diverge from the WebGPU specification: `GPUCanvasContext` has no `present()` method (presentation is implicit at HTML's "Update the rendering" step) and exposes no swapchain credit, `full` backpressure error, or generation-loss signal requiring re-`configure()`. The asynchronous validation model (`:dispatched` → error scope) and device-loss epoch isolation broadly conform, subject to synchronous content-timeline exceptions, `popErrorScope()` resolving to `null` on loss, and unspecified settlement ordering across `device.lost`, `mapAsync()`, and `onSubmittedWorkDone()`. Under 2025–2026 spec revisions, recovery after device loss must re-call `navigator.gpu.requestAdapter()` because `requestDevice()` now consumes the adapter, and `queue.submit()` rejects duplicate command buffers.
