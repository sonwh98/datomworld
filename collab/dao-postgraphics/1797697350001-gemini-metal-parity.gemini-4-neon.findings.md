Completed-GMT: 2026-12-19 17:44:00 GMT
Completed-Local: 2026-12-20 00:44:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# Apple Silicon Metal Parity Risks for P3 Probes (`wgpu-rs` 29 / Naga→MSL)

Prompt: `collab/dao-postgraphics/1797697350001-gemini-metal-parity.prompt.md`

## Q1. Naga → MSL Translation: Divergences from Dawn/Tint's Metal Path (2023–2026)

- **Float precision, fast-math, `MTLMathMode`, `f16`, & NaN:**
  - The Metal Shading Language spec enables fast-math by default (assuming no NaNs/Infs/signed zeros and permitting reciprocal multiplication / associative rewrites) unless explicitly disabled via `-fno-fast-math` or `MTLCompileOptions.mathMode` ([gpuweb#2076](https://github.com/gpuweb/gpuweb/issues/2076)).
  - In macOS 15.0+ / iOS 18.0+, `MTLCompileOptions.mathMode` replaced deprecated `fastMathEnabled` (`fastMathEnabled = false` sets `mathMode = .safe` and `mathFloatingPointFunctions = .precise`) ([Apple Developer: `mathMode`](https://developer.apple.com/documentation/metal/mtlcompileoptions/mathmode), [`MTLMathMode.safe`](https://developer.apple.com/documentation/metal/mtlmathmode/safe), [`MTLMathMode.fast`](https://developer.apple.com/documentation/metal/mtlmathmode/fast)).
  - `wgpu` trunk recorded a Metal/Apple Silicon fix for `min`/`max` on M2 Macs (`#10604`), and Naga's MSL `Writer` carries explicit IEEE `f32` NaN-check helpers ([wgpu CHANGELOG](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md), [`naga::back::msl::Writer`](https://wgpu.rs/doc/naga/back/msl/struct.Writer.html)). `f32(f16(x))` rounding divergence across backends vs Chrome/Dawn is also actively tracked (`#11161` — [gfx-rs/wgpu#11161](https://github.com/gfx-rs/wgpu/issues/11161)).
- **Texture sampling, bounds checks, & `frag_depth` clamping:**
  - Naga's `BoundsCheckPolicies` handles `index`, `buffer`, `image`, and `binding_array` separately (`Restrict` clamps via unsigned min; `ReadZeroSkipWrite` returns 0 on OOB reads and skips writes). For 1D textures, MSL requires a `constexpr 0` level so Naga omits the LOD argument (`image_needs_lod`) ([`naga::back::msl::writer::ExpressionContext`](https://wgpu.rs/doc/naga/back/msl/writer/struct.ExpressionContext.html), [naga backend docs](https://pkg.go.dev/github.com/gogpu/naga/backend)).
  - For WGSL `frag_depth`, Naga's MSL contract passes the viewport's `[minDepth, maxDepth]` range in the immediates buffer (`sizesSlot + 1`) to clamp fragment depth writes per WebGPU spec ([mslmap docs](https://pkg.go.dev/github.com/roffe/gowgpu/hal/metal/mslmap)).
  - `stencil8` shader reads return `0` on Intel Macs (`#10309`, Sep 2026), while Apple Silicon is reported unaffected ([gfx-rs/wgpu#10309](https://github.com/gfx-rs/wgpu/issues/10309)).
- **Storage buffer alignment (`vec3`) & `_buffer_sizes`:**
  - Naga injects an extra `_buffer_sizes` (`SizesBuffer`) entry-point argument holding one `uint32` byte size per runtime-sized storage global (and vertex buffer sizes for vertex pulling) to implement `arrayLength()` and bounds checks ([mslmap docs](https://pkg.go.dev/github.com/roffe/gowgpu/hal/metal/mslmap), [naga msl docs](https://pkg.go.dev/github.com/doug/naga/msl)).
  - WGSL `vec3<f32>` is align 16 / size 12 (next scalar packs at offset 12), whereas native MSL `float3` is align 16 / size 16. Naga lowers to `packed_float3` + explicit padding, which has historically caused struct/array stride bugs (`#5262` — [gfx-rs/wgpu#5262](https://github.com/gfx-rs/wgpu/issues/5262), [nsgo#2340](https://github.com/nsgo-dev/nsgo/issues/2340)).
- **`Depth24PlusStencil8` → `MTLPixelFormatDepth32Float_Stencil8`:**
  - **Apple Silicon has NO native 24-bit depth format.** Apple's Metal docs deprecate `MTLPixelFormat.depth24Unorm_stencil8` in favor of `MTLPixelFormatDepth32Float_Stencil8` ([Apple Developer: `depth24Unorm_stencil8`](https://developer.apple.com/documentation/metal/mtlpixelformat/depth24unorm_stencil8)).
  - `wgpu` silently backs `Depth24PlusStencil8` with `Depth32Float_Stencil8` on Apple Silicon ([gfx-rs/wgpu#3112](https://github.com/gfx-rs/wgpu/issues/3112), [wgpu CHANGELOG](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)), whereas WARP (D3D12) and NVIDIA Vulkan use 24-bit UNORM depth — creating Z-fighting and grazing-plane comparison divergence.

---

## Q2. Apple Silicon (Apple7 / M1 Pro, Apple8, Apple9) Metal Feature-Set Constraints

- **GPU family & memoryless render targets:** M1/M1 Pro/Max/Ultra are **`Apple7`** ([Metal Feature Set Tables](https://developer.apple.com/metal/Metal-Feature-Set-Tables.pdf)). `MTLStorageModeMemoryless` is supported on `Apple2+`, keeping transient MSAA color/depth targets in on-chip tile SRAM (`MTLStoreActionMultisampleResolve`). Order MRT attachments largest-to-smallest (4 B → 2 B → 1 B) to avoid tile-memory padding waste ([TBDR Pass Fusion Guide](https://metalwatch-vi.github.io/playbook/guides/tbdr-pass-fusion/)).
- **Combined & separate depth-stencil rules:** Apple7 supports separate depth and stencil attachments, stencil texture views, and MSAA depth resolve, using `Depth32Float`, `Depth32Float_Stencil8`, or `Depth16Unorm` (no native `Depth24Unorm_Stencil8`) ([Metal Feature Set Tables](https://developer.apple.com/metal/Metal-Feature-Set-Tables.pdf)).
- **TBDR barrier semantics:** On **`Apple3`–`Apple8`** (including M1 Pro `Apple7`), Metal render-pass memory barriers only cover **vertex-to-vertex** and **vertex-to-fragment** stages (plus compute encoders) — **not fragment-to-fragment** ([Metal Feature Set Tables](https://developer.apple.com/metal/Metal-Feature-Set-Tables.pdf), [archived PDF excerpt](https://www.scribd.com/document/592425672/Metal-Feature-Set-Tables)). Fragment-to-fragment UAV/storage-texture coherency requires either `[[raster_order_group(n)]]` (same-pixel `(x, y)` only, up to 8 groups) or a **render-pass split** synchronized via `MTLFence` ([Apple Developer: `MTLFence`](https://developer.apple.com/documentation/metal/mtlfence), [Apple Tech Talk 605](https://developer.apple.com/videos/play/tech-talks/605/), [TBDR Pass Fusion Guide](https://metalwatch-vi.github.io/playbook/guides/tbdr-pass-fusion/)).
- **Argument buffers & sampler limits:** Apple7 supports Argument Buffers **Tier 2** ([Apple Developer: Argument Buffers](https://developer.apple.com/documentation/metal/improving-cpu-performance-by-using-argument-buffers)). Notably, `wgpu` reduced `max_binding_array_sampler_elements_per_shader_stage` on Apple7/Apple8/Mac2 from **1024 to 996** (`#10649`) to match updated Metal limits ([wgpu CHANGELOG](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).
- **Other Apple7 constraints:** No hardware conservative rasterization ([TBDR Pass Fusion Guide](https://metalwatch-vi.github.io/playbook/guides/tbdr-pass-fusion/)); sampler `lodBias` and min/max reduction are listed as `Apple10` in Oct 2026 tables; dual-source blending, border color, float atomics (`Apple7+`), and texture atomics (`Apple6+`) are supported ([Metal Feature Set Tables](https://developer.apple.com/metal/Metal-Feature-Set-Tables.pdf)).

---

## Q3. Pixel-Parity Risks: Apple Silicon Metal vs NVIDIA/Vulkan & WARP/D3D12

- **Color-space & alpha mode (`PostMultiplied` vs `PreMultiplied`):**
  - In `wgpu 29`, the Metal backend advertised **`PostMultiplied`** alpha instead of `PreMultiplied` (`#9896`, fixed in `#9922` post-v29) ([gfx-rs/wgpu#9896](https://github.com/gfx-rs/wgpu/issues/9896), [wgpu CHANGELOG](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)). Translucent surface compositing will diverge wildly unless P3 runs headless offscreen readback or pins `CompositeAlphaMode` explicitly.
  - `CAMetalLayer.colorspace` (`CGColorSpace`) can also introduce display-transfer shifts on windowed paths ([Rio Terminal Changelog](https://rioterm.com/changelog)); offscreen `Bgra8UnormSrgb`/`Rgba8UnormSrgb` readback avoids compositor color-space rewriting.
- **Texture filtering weight precision:**
  - Apple Silicon Metal uses **8-bit / fixed-point sub-texel filter weights** for bilinear/trilinear sampling (`metal2vulkan` documents comparing against "Metal's fixed-point weights, exact grid sums, float accumulators" and 8-bit unorm rounding with NaN→0 — [`metal2vulkan` API.md](https://github.com/steelbrain/metal2vulkan/blob/master/docs/API.md)). Expect `±1/255` (up to `±2/255` in sRGB midtones and across mip transitions) vs WARP's software float filtering.
- **MSAA resolve behavior:**
  - Apple Silicon performs on-tile `MTLStoreActionMultisampleResolve` (4× MSAA, programmable sample positions `Apple3+`). Averaging samples before vs after non-linear sRGB/tone-map transfer does not commute and can shift silhouette edges beyond 1/255 ([Apple Developer: MSAA](https://developer.apple.com/documentation/metal/improving-edge-rendering-quality-with-multisample-antialiasing-msaa), [Metal Feature Set Tables](https://developer.apple.com/metal/Metal-Feature-Set-Tables.pdf)).
- **Coordinate system & edge tie-breaking:**
  - `wgpu` uses `[0, 1]` NDC depth and top-left `(0, 0)` origin matching Metal/D3D12 ([`wgpu` docs](https://wgpu.rs/doc/wgpu/), [`sdl3_sys::gpu` docs](https://docs.rs/sdl3-sys/latest/sdl3_sys/gpu/index.html)), but exact half-pixel rasterization tie-breaking and quad-lane `dFdx`/`dFdy` evaluation can still flip coverage on degenerate boundary edges relative to WARP.

---

## Q4. `wgpu-rs` 29 Metal Backend Known Open Issues (2024–2026)

- **Render-pass `autoreleasepool` memory leak (`#8768`, `#5448`):** `wgpu-hal` does not wrap every Metal call in an Objective-C `autoreleasepool`, causing steady RSS growth (~1 MB/10 s proportional to render-pass count) ([gfx-rs/wgpu#8768](https://github.com/gfx-rs/wgpu/issues/8768), [gfx-rs/wgpu#5448](https://github.com/gfx-rs/wgpu/issues/5448)). **Headless P3 fix:** wrap every probe/frame iteration on the submitting thread in `objc2::rc::autoreleasepool`.
- **macOS sandbox fence crash (`#9415`):** Metal crashed on fence creation inside a macOS sandbox; fixed in the `29.0.x` patch line (`wgpu 29.0.4` includes `#9415` and `#9560`) ([wgpu CHANGELOG](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md), [wgpu Releases](https://github.com/gfx-rs/wgpu/releases)).
- **macOS 26 (Metal 4) zeroed timestamp queries (`#9414`):** On macOS 26.3.1 / 26.5 with `wgpu 29.0.1`–`29.0.4`, `MTLCounterSampleBuffer` timestamp queries return **all zeros** because `copy_query_results` resolves before host-observed sampling completion ([gfx-rs/wgpu#9414](https://github.com/gfx-rs/wgpu/issues/9414)).
- **Window-close `CAMetalLayer` leak (`#9021`) & occluded `queue_write_buffer` leak (`#9354`):** Closing a macOS window leaks `CAMetalLayer` resources created by `raw-window-metal` ([gfx-rs/wgpu#9021](https://github.com/gfx-rs/wgpu/issues/9021)); calling `queue_write_buffer` before `get_current_texture()` when occluded (`SurfaceError::Occluded`) leaks staging buffers in `pending_writes` in `wgpu 29.0.1` ([gfx-rs/wgpu#9354](https://github.com/gfx-rs/wgpu/issues/9354)).
- **Xcode GPU Frame Capture debug panic (`#9282`):** `objc2-metal` selector pre-checks panic in `wgpu_hal::metal::AdapterShared::expose` under `CaptureMTLDevice` in `wgpu 29` debug builds ([gfx-rs/wgpu#9282](https://github.com/gfx-rs/wgpu/issues/9282)).

---

## Q5. P3 Metal Probe Inventory & Risk Matrix

| Risk | Affected P3 Probe | Severity |
| :--- | :--- | :--- |
| `Depth24PlusStencil8` backed by `Depth32Float_Stencil8` on Apple Silicon (no native D24S8) | Depth/stencil, shadow compare, coplanar/grazing Z-fighting probes (`0/255` separated; exclude exact coplanar) | **needs tolerance** |
| `wgpu 29` Metal `PostMultiplied` vs `PreMultiplied` alpha (`#9896`, fixed `#9922`) & `CAMetalLayer` colorSpace | Translucent surface compositing probes (bypassed by headless offscreen readback) | **blocks parity** |
| `vec3<f32>` struct packing (`packed_float3` vs `float3`, `#5262`) & `_buffer_sizes` OOB / `arrayLength()` | Uniform/storage layout & runtime-sized array bounds probes (must be `0/255` bit-exact) | **blocks parity** |
| Apple7 TBDR missing fragment-to-fragment memory barriers without pass split / ROG | Multi-pass storage-texture / UAV read-after-write probes (require explicit pass split; `0/255` once split) | **blocks parity** |
| MSL default fast-math vs `MTLMathMode.safe`, `f16` rounding (`#11161`), M2 `min`/`max` (`#10604`) | Compute/fragment transcendentals, `f16`, and NaN/Inf `clamp`/`min`/`max` probes (`<= 1–2/255` SDR) | **needs tolerance** |
| Metal 8-bit / fixed-point sub-texel texture filter weights | Bilinear/trilinear mipmap, `textureSampleLevel`, and gradient probes (`<= 1/255` linear, `<= 2/255` sRGB) | **needs tolerance** |
| MSAA 4× sRGB resolve ordering & half-pixel silhouette edge tie-breaking | MSAA 4× color/sRGB edge & diagonal silhouette probes (`<= 2/255` on edges, exclude 1-px degenerate ties) | **needs tolerance** |
| `autoreleasepool` leak (`#8768`) & macOS sandbox fence crash (`#9415`) | Long-running 31-shader headless corpus sweep & sandboxed CI runner | **blocks parity** |
| macOS 26 (Metal 4) zeroed `MTLCounterSampleBuffer` timestamps (`#9414`) | GPU timestamp telemetry probes (do not gate pixel parity on timestamps on macOS 26 + `wgpu 29`) | **informational** |
| Sampler array limit reduced `1024 → 996` on Apple7/8 (`#10649`) | High-sampler-count bind-group / binding-array probes | **informational** |
| `CaptureMTLDevice` debug panic (`#9282`) & window-close `CAMetalLayer` leak (`#9021`) | Developer Xcode capture / windowed lifecycle smoke tests (non-headless) | **informational** |

---

## Unverified / Gaps
- Whether `wgpu 29`'s `wgpu-hal/src/metal` explicitly sets `MTLCompileOptions.mathMode = .safe` vs leaving Metal's default `fastMathEnabled = true` was not directly verified in `v29.0.0` source.
- Exact `Dawn`/`Tint` MSL `MTLMathMode` flags and Apple M1 Pro WebGPU CTS pass/fail status for `textureSampleBias` / `textureSampleCompare` / dual-source blending precision were not retrieved in full.
- Read-only depth attachment simultaneous sampling (`depth_read_only` + `MTLStoreAction`) and UNORM8 vs FP16 intermediate blending precision deltas between Apple7 TBDR and WARP were not confirmed from primary Apple/Microsoft docs in this session.

---

## What the Metal Leg Must Handle Differently from Vulkan
1. **Treat `Depth24PlusStencil8` as float32 depth:** Apple Silicon has no native D24S8 and silently promotes it to `Depth32Float_Stencil8`, so keep coplanar/grazing depth probes separate from bit-exact D24 WARP/Vulkan checks.
2. **Wrap headless probe loops in `objc2::rc::autoreleasepool` and pin `wgpu >= 29.0.4`:** Prevents render-pass memory growth (`#8768`) and macOS sandbox fence crashes (`#9415`), and do not gate on timestamp queries on macOS 26 (`#9414`).
3. **Split render passes for fragment UAV/storage-texture coherency:** Apple7/8 TBDR lacks intra-pass fragment-to-fragment memory barriers, so read-after-write storage-texture probes must split passes across explicit `MTLFence` boundaries.
4. **Run parity readbacks offscreen (headless) rather than via `CAMetalLayer`:** Bypasses `wgpu 29`'s `PostMultiplied` alpha mismatch (`#9896` / `#9922`), `CAMetalLayer` color-space conversion, and window-close leaks (`#9021`).
5. **Budget `<= 1–2/255` SDR for Metal HW filtering and math, `0/255` for layout/storage:** Apple Silicon's fixed-point sub-texel filter weights, MSAA sRGB resolve edges, and MSL math precision need `1–2/255` tolerance, while `vec3` (`packed_float3`) and `_buffer_sizes` storage layout probes must stay bit-exact.
