Completed-GMT: 2026-12-19 17:44:00 GMT
Completed-Local: 2026-12-20 00:44:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# Chrome NV12 / P010 Video Plane Import: Best Practices and Per-Frame Costs (macOS + Metal)

Prompt: `collab/dao-postgraphics/1797697350000-gemini-chrome-nv12-import.prompt.md`

## Q1. Most Efficient Path for Video Texture Updates in Chrome WebGPU (macOS + Metal)

- **`device.importExternalTexture({ source: videoFrame | htmlVideoElement })` — Best / Zero-Copy Path:**
  - Chrome optimizes this path best for per-frame video. On macOS Metal, Chromium/Dawn wraps the hardware-decoded biplanar YCbCr `IOSurface` planes directly via `MTLDevice newTextureWithDescriptor:iosurface:plane:` (one `MTLTexture` per plane) through `SharedImage` with zero pixel copies ([GPUWeb #5167](https://github.com/gpuweb/gpuweb/issues/5167), [Chromium commit `8a3dad287`](https://chromium.googlesource.com/chromium/src/+/8a3dad287b1b5a83fd894047d6fc47726af3588e%5E%21/), [wgpu-external-frame](https://github.com/water-rs/wgpu-external-frame)).
  - WebCodecs `VideoFrame` support landed in Chrome 113/116 ([Chrome 113 WebGPU Blog](https://developer.chrome.com/blog/new-in-webgpu-113)), `display-p3` colorSpace in Chrome 121, `VideoFrame.displayWidth`/`displayHeight` as apparent size in Chrome 133 ([Chrome 133 WebGPU Blog](https://developer.chrome.com/blog/new-in-webgpu-133)), and full support is documented across Chrome 144+ ([MDN `importExternalTexture`](https://developer.mozilla.org/en-US/docs/Web/API/GPUDevice/importExternalTexture)).
  - Covers NV12 and P010/P210 multi-planar `IOSurface` formats (on Apple platforms, 10-bit biplanar 4:2:0 planes map natively to `R16Unorm` luma + `Rg16Unorm` chroma; Dawn maps 17 video formats including `BGRA`, `NV12`, `P010`, `P210`) ([DEV Community, Mar 2026](https://dev.to/kbrandwijk/lidar-depth-maps-on-the-gpu-in-react-native-and-a-dawn-upstream-contribution-i8j), [wgpu-external-frame](https://github.com/water-rs/wgpu-external-frame)).
  - Constraints: requires `texture_external` + `textureSampleBaseClampToEdge()` (or `textureLoad`); no mipmaps and no hardware `repeat` address mode ([WebGPU Fundamentals](https://webgpufundamentals.org/webgpu/lessons/webgpu-textures-external-video.html)). For `HTMLVideoElement`, pair with `requestVideoFrameCallback` (earlier Chrome 115 `rAF`-only usage dropped to 5–10 fps on M1 Mac due to cache misses, mitigated in Chrome 116 — [Chromium issue 40268669](https://issues.chromium.org/issues/40268669)).
- **`queue.copyExternalImageToTexture({ source: videoFrame }, dst, copySize)` — 1-Copy GPU Blit Path:**
  - Captures a synchronous snapshot into a caller-owned `GPUTexture` (`COPY_DST | RENDER_ATTACHMENT`). On Chromium's zero-copy NV12 path, Blink wraps a Dawn `ExternalTexture` and runs `Queue::CopyExternalTextureForBrowser`; on the 1-copy fallback when `visible_rect.size() != natural_size`, Blink renders via `PaintCanvasVideoRenderer::Paint` ([MDN `copyExternalImageToTexture`](https://developer.mozilla.org/en-US/docs/Web/API/GPUQueue/copyExternalImageToTexture), [Chromium issue 595543872](https://issues.chromium.org/issues/595543872)).
  - **Active bug (Dec 2026):** `DoCopyExternalTextureForBrowser()` in `src/dawn/native/CopyTextureForBrowserHelper.cpp` leaves the internal sampler at `FilterMode::Nearest`, causing nearest-neighbor pixelation whenever `visibleRect != displaySize` ([Chromium issue 595543872](https://issues.chromium.org/issues/595543872)).
  - Supports standard RGBA/BGRA/RGB10A2/F16/F32 destinations, plus `r16unorm`/`rg16unorm` when `texture-formats-tier1` is enabled ([MDN `copyExternalImageToTexture`](https://developer.mozilla.org/en-US/docs/Web/API/GPUQueue/copyExternalImageToTexture), [MDN `createTexture`](https://developer.mozilla.org/en-US/docs/Web/API/GPUDevice/createTexture)).
- **`VideoFrame.copyTo()` + `queue.writeTexture()` — Highest-Cost Path:**
  - Forces GPU→CPU readback into JS memory, Dawn Wire IPC serialization into staging memory, and GPU upload into separate `r8unorm`+`rg8unorm` (NV12) or `r16uint`/`r16unorm`+`rg16unorm` (P010) textures.
  - Chrome 144 optimized `queue.writeBuffer()` and `queue.writeTexture()` by up to **2×** depending on transfer size ([Chrome 144 WebGPU Blog](https://developer.chrome.com/blog/new-in-webgpu-144)), but it remains strictly slower than zero-copy `importExternalTexture()` for hardware-decoded video frames.

---

## Q2. Real Per-Frame Costs on Desktop Chrome + Metal

- **Published Apple Silicon benchmark (1080p H.264 Big Buck Bunny + grayscale shader, Apple M4 MacBook Pro, Dec 2026 — [webrtcHacks](https://webrtchacks.com/webgpu-wins-for-webrtc-video-effects/)):**
  - **Chrome WebGPU `importExternalTexture`:** **2,486 fps** (**~0.402 ms/frame** end-to-end incl. decode + shader).
  - **Chrome WebGL `texSubImage2D` (1-copy GPU):** **780 fps** (**~1.282 ms/frame**) — `importExternalTexture` is **3.2× faster** on the same M4 MBP.
- **CPU encoding & shader components:**
  - V8-to-Blink fast calls (Chrome 114, `crbug.com/1417558`) cut WebGPU JS encoding overhead to **~0.3 ms per 10,000 draws** (~0.03 µs/call) ([Chrome 114 WebGPU Blog](https://developer.chrome.com/blog/new-in-webgpu-114)).
  - In-shader `I420/NV12 → RGBA` math is **~0.03 ms** ([OpenIPC/rnd-player `RESEARCH.md`](https://github.com/OpenIPC/rnd-player/blob/main/RESEARCH.md)).
- **Where costs come from per path:**
  - **`importExternalTexture()`:** Zero pixel copy; residual per-frame cost is wrapping the `IOSurface` planes + creating a `GPUBindGroup` for the new `GPUExternalTexture`. Keep static samplers/uniforms in a separate bind group and check `oldTexture === newTexture` to skip redundant bind-group creation ([WebGPU Fundamentals](https://webgpufundamentals.org/webgpu/lessons/webgpu-textures-external-video.html)).
  - **`copyExternalImageToTexture()`:** Adds one full-frame GPU render/blit pass (`CopyExternalTextureForBrowser`) executing YUV→RGB conversion, color-space transform, and optional scaling into a destination `GPUTexture`.
  - **`VideoFrame.copyTo()` + `queue.writeTexture()`:** Pays (1) GPU→CPU readback of Y and UV planes, (2) Dawn Wire IPC copy into staging memory (up to 2× faster in Chrome 144 — [Chrome 144 WebGPU Blog](https://developer.chrome.com/blog/new-in-webgpu-144)), and (3) GPU upload bandwidth (1.5 B/px for NV12 = ~3.1 MB at 1080p, ~12.4 MB at 4K; 3 B/px for P010 = ~6.2 MB at 1080p, ~24.9 MB at 4K).

---

## Q3. Plane Alignment, Row-Pitch, & Bit-Packing Constraints (NV12 & P010)

- **`queue.writeTexture()` vs `copyBufferToTexture()` row pitch:**
  - **`queue.writeTexture()` is exempt** from the 256-byte `bytesPerRow` alignment rule; tightly packed rows (`width * bytesPerBlock`) or arbitrary `PlaneLayout.stride` values are accepted directly ([Web Coding Center](https://webcodingcenter.com/webgpu/textures-samplers-and-storage-textures--copying-between-buffers-and-textures.html), [luma.gl Texture docs](https://luma.gl/docs/api-reference/core/resources/texture/)).
  - **`encoder.copyBufferToTexture()` / `copyTextureToBuffer()`** strictly enforce `bytesPerRow % 256 == 0` (`COPY_BYTES_PER_ROW_ALIGNMENT = 256`), with minimum buffer size `bytesPerRow * (height - 1) + rowBytes` (last row does not need trailing padding) ([WebGPU Fundamentals: Copying Data](https://webgpufundamentals.org/webgpu/lessons/webgpu-copying-data.html), [FrameSprite Guide](https://www.framesprite.com/guides/webgpu-sprite-readback-padded-row-repack)).
- **`VideoFrame.copyTo()` `PlaneLayout` strides & 4:2:0 geometry:**
  - `VideoFrame.copyTo()` returns per-plane `{ offset, stride }` (`PlaneLayout`), where `stride` frequently includes alignment padding wider than `width * bytesPerTexel` (e.g., W3C WebCodecs spec example: Y stride `1472`, U/V stride `768`) — always pass `layout[plane].stride` as `bytesPerRow` and `layout[plane].offset` as `offset` ([W3C WebCodecs Spec](https://www.w3.org/TR/webcodecs/), [MDN `VideoFrame`](https://developer.mozilla.org/en-US/docs/Web/API/VideoFrame/VideoFrame)).
  - Both NV12 and P010 are **biplanar 4:2:0** (full-res Y; half-width × half-height interleaved UV):
    - **NV12:** Y = `r8unorm` (1 B/texel), UV = `rg8unorm` (2 B/texel).
    - **P010:** Y = `r16unorm` or `r16uint` (2 B/texel), UV = `rg16unorm` or `rg16uint` (4 B/texel).
- **P010 upper-10-bit packing gotcha:**
  - P010 stores 10-bit values in the **upper 10 bits (MSB)** of each 16-bit unsigned word with the **lower 6 bits zeroed** (`0xFFC0` = `65472`, unlike planar `I010` which is LSB-aligned) ([Microsoft Learn: 10-bit and 16-bit YUV Formats](https://learn.microsoft.com/en-us/windows/win32/medfound/10-bit-and-16-bit-yuv-video-formats), [libyuv issue 41480006](https://libyuv.issues.chromium.org/41480006), [Intel Community](https://community.intel.com/t5/Media-Intel-Video-Processing/10-bit-expectation-where-should-the-10-bits-be/td-p/1554346)).
  - If uploaded as **`r16uint`/`rg16uint`**, shift right by 6 in WGSL (`f32(val >> 6u) / 1023.0`).
  - If uploaded as **`r16unorm`/`rg16unorm`**, hardware normalizes `[0, 65535] → [0.0, 1.0]` (note `0xFFC0 / 65535.0 ≈ 0.999038` if low 6 bits are zero rather than replicated).
- **Feature gating for `r16unorm` / `rg16unorm`:**
  - Available in Chrome 142+ behind the **`"texture-formats-tier1"`** feature (note a typo `"texture-format-tier1"` in the blog snippet; the spec/MDN string is `"texture-formats-tier1"`), which also enables `copyExternalImageToTexture` into `r16unorm`/`rg16unorm` ([Chrome 142 WebGPU Blog](https://developer.chrome.com/blog/new-in-webgpu-142), [MDN `createTexture`](https://developer.mozilla.org/en-US/docs/Web/API/GPUDevice/createTexture)).

---

## Q4. `VideoFrame` Lifetime and `close()` Timing

- **With `importExternalTexture({ source: videoFrame })`:**
  - A `GPUExternalTexture` created from an `HTMLVideoElement` expires automatically at the end of the current JS task/microtask turn; one created from a **`VideoFrame` expires immediately when `videoFrame.close()` is called** ([MDN `importExternalTexture`](https://developer.mozilla.org/en-US/docs/Web/API/GPUDevice/importExternalTexture), [GPUWeb #2124](https://github.com/gpuweb/gpuweb/issues/2124), [GPUWeb #1380](https://github.com/gpuweb/gpuweb/issues/1380), [W3C WebGPU Spec](https://www.w3.org/TR/webgpu/)).
  - **What goes wrong:** Calling `videoFrame.close()` *after* encoding commands into a `GPUCommandEncoder` but *before* `device.queue.submit()` expires the `GPUExternalTexture` and causes `queue.submit()` validation to fail.
  - **Safe pattern:** `importExternalTexture` → `createBindGroup` → encode pass → `device.queue.submit([encoder.finish()])` → **then** call `videoFrame.close()`. Once `queue.submit()` has been called, Dawn holds the GPU-side reference until execution finishes, while closing `videoFrame` promptly prevents hardware decoder pool starvation ([W3C WebGPU Spec](https://www.w3.org/TR/webgpu/), [GPUWeb Editor's Draft](https://gpuweb.github.io/gpuweb/)).
- **With `copyExternalImageToTexture({ source: videoFrame }, ...)`:**
  - *"The image source data is captured at the exact moment `copyExternalImageToTexture()` is invoked"* ([MDN `copyExternalImageToTexture`](https://developer.mozilla.org/en-US/docs/Web/API/GPUQueue/copyExternalImageToTexture)). Calling `videoFrame.close()` **immediately after `copyExternalImageToTexture()` returns** is safe.

---

## Q5. Color-Space Conversion (YUV → RGB)

- **Prefer Chrome's built-in `importExternalTexture()` (`textureSampleBaseClampToEdge`) for live video:**
  - Dawn/Tint automatically binds the multi-planar `IOSurface` planes and injects the YUV→RGB matrix, full/limited range offset, and color-space conversion (`"srgb"` or `"display-p3"`) directly into the sampling shader, eliminating any intermediate RGBA render target ([WebGPU Fundamentals](https://webgpufundamentals.org/webgpu/lessons/webgpu-textures-external-video.html), [MDN `importExternalTexture`](https://developer.mozilla.org/en-US/docs/Web/API/GPUDevice/importExternalTexture)). Pair with `toneMapping: { mode: "extended" }` on the canvas context (Chrome 129+) for HDR P010 output ([Chrome 129 WebGPU Blog](https://developer.chrome.com/blog/new-in-webgpu-129), [GPUWeb #4828](https://github.com/gpuweb/gpuweb/issues/4828)).
- **Use `copyExternalImageToTexture()` conversion** only when downstream passes strictly require a standard `texture_2d<f32>` (mipmaps, repeat wrap, multi-frame history).
- **Use a custom WGSL YUV→RGB shader on raw planes (`writeTexture`)** only when you already have CPU-side raw plane bytes (e.g., deterministic parity probes or custom BT.601/BT.709/BT.2020/PQ/HLG math that must match native `wgpu-rs` byte-for-byte), because standard WebGPU does not expose raw `IOSurface` planes as separate `texture_2d` bindings without `importExternalTexture` ([GPUWeb #5167](https://github.com/gpuweb/gpuweb/issues/5167)).

---

## Unverified / Gaps
- No published 2023–2026 standalone µs/ms benchmark specifically isolating `copyExternalImageToTexture()` vs `VideoFrame.copyTo() + writeTexture()` for **4K NV12 and P010** frames on desktop Chrome + macOS Metal was indexed.
- Exact internal Dawn/Metal heuristic for whether `queue.writeTexture()` allocates a temporary 256B-padded staging buffer when given unaligned `bytesPerRow` was not directly verified in Dawn source.
- Exact PQ/HLG OETF/EOTF transfer constants injected by Dawn's `ExternalTexture` WGSL lowering pass on macOS Metal were not browsed directly in Chromium source.

---

## Path Comparison

| Path | Per-Frame Cost | Suitability for 60fps Video | Notes |
| :--- | :--- | :--- | :--- |
| **`importExternalTexture()`** (`VideoFrame` / `HTMLVideoElement`) | **~0.40 ms/frame** total (2,486 fps, 1080p H.264 on M4 MBP Chrome incl. decode + shader — [webrtcHacks](https://webrtchacks.com/webgpu-wins-for-webrtc-video-effects/)) | **Excellent (Best)** — zero-copy `IOSurface` plane wrapping on macOS Metal | Requires `texture_external` + `textureSampleBaseClampToEdge()`; no mipmaps/repeat. Call `videoFrame.close()` **after** `queue.submit()`. Reuse bind group when `old === new`. |
| **`copyExternalImageToTexture()`** (`VideoFrame`) | Moderate (1 full-frame GPU blit/YUV→RGB pass; slower than `importExternalTexture`) | **Good** — viable at 60fps when `texture_2d<f32>` features (mipmaps/repeat/retention) are required | Synchronous snapshot; safe to call `videoFrame.close()` immediately on return. Active bug: `FilterMode::Nearest` scaling when `visibleRect != displaySize` ([crbug/595543872](https://issues.chromium.org/issues/595543872)). |
| **`VideoFrame.copyTo()` + `queue.writeTexture()`** (raw `r8unorm`+`rg8unorm` / `r16*`+`rg16*`) | Highest (GPU→CPU readback + Dawn Wire IPC staging + GPU upload; `writeTexture` up to 2× faster in Chrome 144 — [Chrome 144 Blog](https://developer.chrome.com/blog/new-in-webgpu-144)) | **Marginal at 1080p / Poor at 4K** — CPU round-trip defeats hardware zero-copy | Exempt from 256B `bytesPerRow`. P010 packs 10-bit values in **upper 10 bits** (`>> 6u` for `r16uint`). `r16unorm`/`rg16unorm` require `"texture-formats-tier1"` (Chrome 142+). Use when deterministic CPU-plane parity or custom WGSL YUV math is required. |
| **Staged `copyBufferToTexture()`** | Same CPU readback + manual 256B row padding | **Poor for live video** — only for CPU-generated planes already in staging buffers | Strict `bytesPerRow % 256 == 0` (`COPY_BYTES_PER_ROW_ALIGNMENT`); last row needs no trailing padding. |
