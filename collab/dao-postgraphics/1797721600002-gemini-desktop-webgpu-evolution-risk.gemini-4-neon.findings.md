Completed-GMT: 2026-12-20 03:18:00 GMT
Completed-Local: 2026-12-20 10:18:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# WebGPU / Dawn Evolution Risk Scan for Cross-Host Parity Matrix (Chrome 159 → 160–162)

## Chrome Version Anchor (as of 2026-12-20)

- **Chrome 159 is current Desktop Stable** (`159.0.8154.112/.113` on Win/Mac, `159.0.8154.112` on Linux/Android, updated Dec 17, 2026; Extended Stable `156.0.8078.159`; ChromeOS Stable `158.0.8127.138`; Dev `162.0.8222.0` on Dec 18, 2026) ([Chrome Releases: 2026](https://chromereleases.googleblog.com/2026/)).
- **Next 3 Stables:** **Chrome 160** (scheduled Jan 5, 2027, [Chrome 160 Release Notes](https://chromestatus.com/release-notes/160)), **Chrome 161** (scheduled Jan 19, 2027, [Chrome 161 Release Notes](https://chromestatus.com/release-notes/161)), and **Chrome 162** (currently Dev `162.0.8222.0`; see `Unverified / Gaps` for ChromeStatus date note).
- **Primary 2026 WebGPU coverage:** [Chrome 157–160](https://developer.chrome.com/blog/new-in-webgpu-157-160) (Dec 15, 2026), [Chrome 155–156](https://developer.chrome.com/blog/new-in-webgpu-155-156) (Oct 15, 2026), [Chrome 153–154](https://developer.chrome.com/blog/new-in-webgpu-153-154) (Sep 15, 2026), [Chrome 151–152](https://developer.chrome.com/blog/new-in-webgpu-151-152) (Aug 12, 2026), [Chrome 149–150](https://developer.chrome.com/blog/new-in-webgpu-149-150) (Jun 17, 2026).

## Q1 — In-Flight WebGPU / Dawn Changes (Next 2–3 Stables & Recent Jun–Dec 2026 Context)

- **Chrome 157–160 (active / next stable):**
  - **`atomic-vec2u-min-max` (64-bit atomic min/max):** Opt-in `GPUFeatureName` + `enable atomic_vec2u_min_max;` (`atomicStoreMin()`/`atomicStoreMax()` on storage `read_write` `atomic<vec2u>`). New-feature only; **does not** move pixels in existing renders or touch this system's surface ([Chrome 157–160](https://developer.chrome.com/blog/new-in-webgpu-157-160)).
  - **Dawn `allow_experimental_apis` toggle & stable C ABI:** Adds `dawn_version.json`, `dawn::native::GetStableProcAddress()`, and `allow_experimental_apis` (rejects experimental features/chained structs when disabled; currently off by default, "will soon be on by default", `chromium:575526443`, `chromium:578760566`). Embedder validation change only; **no pixel change** for standard WebGPU renders ([Chrome 157–160](https://developer.chrome.com/blog/new-in-webgpu-157-160)).
  - **`chrome://flags/#force-webgpu-adapter` (OpenGL ES compat), Android WebView `setWebGraphicsEnabled()`, `chrome://gpu` unsafe features listing, and `AdapterPropertiesVulkanUUIDs` (`chromium:563358700`):** Opt-in/diagnostic only; **no pixel change**. `AdapterPropertiesVulkanUUIDs` is directly useful for logging exact Vulkan driver UUIDs in parity CI ([Chrome 157–160](https://developer.chrome.com/blog/new-in-webgpu-157-160)).
- **Recent Jun–Oct 2026 changes (drift watch vs. native `wgpu-rs 29`):**
  - **WGSL `fragment_depth` extension (Chrome 155–156):** Added `less`/`greater` early-Z modes on `@builtin(frag_depth)`, then **temporarily disabled on all platforms** due to Windows shader compilation errors (`chromium:571186739`). Opt-in; no impact on existing renders ([Chrome 155–156](https://developer.chrome.com/blog/new-in-webgpu-155-156)).
  - **`srgb-linear` & `display-p3-linear` canvas color spaces (Chrome 155–156):** Opt-in linear/HDR canvas contexts; existing SDR `srgb` canvases are unaffected ([Chrome 155–156](https://developer.chrome.com/blog/new-in-webgpu-155-156)).
  - **`shader-f16` newly enabled on Linux NVIDIA (Chrome 155–156, `chromium:42251215`):** Changes feature availability on RTX 4070 Linux; only moves pixels if the app branches on `adapter.features.has("shader-f16")` ([Chrome 155–156](https://developer.chrome.com/blog/new-in-webgpu-155-156)).
  - **Transient attachments validation (Chrome 149–152, `#6248`, `#6267`, `dawn:462577182`):** Stricter validation (`viewFormats` empty, cannot narrow usage in `createView()`, cannot be `resolveTarget`) — affects depth/stencil only if `TRANSIENT_ATTACHMENT` usage is requested ([Chrome 149–150](https://developer.chrome.com/blog/new-in-webgpu-149-150), [Chrome 151–152](https://developer.chrome.com/blog/new-in-webgpu-151-152)).
  - **Storage textures, dynamic uniform offsets, NV12 plane sampling:** `bgra8unorm` read-only storage texture usage was already removed in Chrome 143 (`chromium:427681156`, [Chrome 143](https://developer.chrome.com/blog/new-in-webgpu-143)); formatless storage textures remain at proposal stage (`gpuweb/gpuweb#4298`, [Issue #4298](https://github.com/gpuweb/gpuweb/issues/4298)). No breaking Chrome 157–162 changes found for dynamic uniform buffer offsets or NV12 plane sampling ([W3C WebGPU CR Draft 2026-11-16](https://www.w3.org/TR/webgpu/)).

## Q2 — WGSL Language Evolution & Numeric / Precision Semantics

- **`pow(x, y)` precision floor unchanged:** In the W3C WGSL draft (`2026-10-27`, [w3.org/TR/WGSL/](https://www.w3.org/TR/WGSL/)), `pow(x, y)` remains **"Inherited from `exp2(y * log2(x)`"**, where `log2` permits 3 ULP outside `[0.5, 2.0]`. Replacing WGSL `pow` everywhere with a bounded polynomial for piecewise-exact sRGB encode/decode directly removes a spec-permitted cross-backend divergence vector.
- **`strictMath` & fast-math defaults:** Chrome 131 (`chromium:42241455`) added the `strictMath` shader compilation option on Metal and Direct3D; when disabled (fast math), compilers may ignore NaN/Inf, treat `-0` as `+0`, replace division with reciprocal multiply, and reassociate operations ([Chrome 131](https://developer.chrome.com/blog/new-in-webgpu-131)). SPIR-V-to-Metal paths (e.g., MoltenVK) also default to Metal fast math unless disabled ([CrossTL, arXiv 2026-10-18](https://arxiv.org/html/2508.21256v2)).
- **Compiler IR & backend codegen:** Tint IR became the sole backend path in Chrome 141 (`chromium:348701956` integer range analysis, `chromium:427717267` SPIR-V 1.4 on Android/ChromeOS, [Chrome 141](https://developer.chrome.com/blog/new-in-webgpu-141)). Compiler optimization updates remain the main realistic vector for subtle instruction-reordering drift when `strictMath` is off.
- **`f16` & 2026 WGSL extensions:** `f16` derivative/texture overloads (`gpuweb/gpuweb#5482`, [Issue #5482](https://github.com/gpuweb/gpuweb/issues/5482)) remain open (`M3`, no shipped change in Chrome 159–162). `shader-f16` uniform-buffer polyfill on Adreno (`gpuweb/gpuweb#5006`, [Issue #5006](https://github.com/gpuweb/gpuweb/issues/5006)) requires no spec change and causes no precision shift. None of the 2026 opt-in WGSL extensions (`uniform_buffer_standard_layout`, `subgroup_id`, `subgroup_uniformity`, `texture_and_sampler_let`, `linear_indexing`, `immediate_address_space`, `subgroup_size_control`, `buffer_view`, `swizzle_assignment`, `atomic_vec2u_min_max`) alter existing `f32` arithmetic or const-eval rules ([WebGPU docs](https://developer.chrome.com/docs/web-platform/webgpu), [Chrome 157–160](https://developer.chrome.com/blog/new-in-webgpu-157-160)).

## Q3 — Depth / Stencil (`depth32float`, `stencil8`, Depth-Bias)

- **`depth32float` readback/copy rules:** No breaking change in Chrome 149–160. The W3C WebGPU spec ([CR Draft 2026-11-16](https://www.w3.org/TR/webgpu/), [Editor's Draft 2026-12-05](https://gpuweb.github.io/gpuweb/)) preserves whole-subresource depth/stencil copy rules (`gpuweb#997`, [Issue #997](https://github.com/gpuweb/gpuweb/issues/997)), disallows cross-format `depth32float <-> depth32float-stencil8[depth]` copies (`gpuweb#2328`, [Issue #2328](https://github.com/gpuweb/gpuweb/issues/2328)), and keeps `depth32float -> depth32float` T2T copy resolution open in `Milestone 2` (`gpuweb#4125`, [Issue #4125](https://github.com/gpuweb/gpuweb/issues/4125)).
- **Depth bias:** Non-zero `depthBias` / `depthBiasSlopeScale` / `depthBiasClamp` on line/point topologies has been a validation error since Chrome 131 (`chromium:352567424`, [Chrome 131](https://developer.chrome.com/blog/new-in-webgpu-131)). In Aug 2026 (`gpuweb#6350`, [GPU Web 2026-08-12](https://github.com/gpuweb/gpuweb/wiki/GPU-Web-2026%E2%80%9008%E2%80%9012)), the WG noted developers cannot rely on `depth24plus` depth-bias values across backends (since Metal deprecates 24-bit depth), directly validating this system's choice of `depth32float`.
- **`stencil8` & `textureLoad` stencil UI:** No breaking changes surfaced in Chrome 149–160 release notes or 2026 WG minutes.

## Q4 — GPU Scheduler / Rasterizer Changes & Chromium Reftest Tolerance Practice

- **Skia Graphite on Dawn (Apple Silicon):** Chrome shipped Skia's Graphite backend built on Dawn on Apple Silicon Macs (Oct 2025, [Chromium Blog 2025](https://blog.chromium.org/2025/)). While this drives Chrome's 2D compositor rather than page WebGPU passes, it tightly couples Dawn Metal changes to Chromium pixel baselines. The W3C WebGPU CR Draft (`2026-11-16`, [W3C WebGPU](https://www.w3.org/TR/webgpu/)) explicitly notes unavoidable cross-vendor rasterization coverage and interpolation differences.
- **Chromium's own pixel-comparison primitives:**
  - **Skia Gold** ([`gpu_pixel_testing_with_gold.md`](https://github.com/chromium/chromium/blob/main/docs/gpu/gpu_pixel_testing_with_gold.md)): Uses **fuzzy diffing** + **Sobel edge-filter** matching + `local_minima` optimization to absorb sub-pixel AA edge shifts without loosening interior flat-fill checks.
  - **`cc::FuzzyPixelComparator` / `FuzzyPixelOffByOneComparator`** ([`cc/test/pixel_comparator.h`](https://gitlab.mpi-klsb.mpg.de/eweyulu/quic-chrome/-/blob/3640f95aa67cb407a541bf5ad166df86fd20287e/cc/test/pixel_comparator.h)): Parameterizes `error_pixels_percentage_limit`, `small_error_pixels_percentage_limit`, `avg_abs_error_limit`, `max_abs_error_limit`, and `small_error_threshold`. Its canonical off-by-one preset uses `max_abs_error_limit = 1`, `avg_abs_error_limit = 1.0`, `100%` error pixels allowed.
  - **Takeaway for this system:** Your `≤2/255` flat/NV12 cap aligns well with Chromium's off-by-one band once `pow` is replaced by a bounded polynomial; adding a **Sobel edge mask** for the 3D/UI lane is the main Chromium practice worth adopting.

## Q5 — Risk Table (Next 3 Chrome Stables: Chrome 160, 161, 162)

| change | pixel-risk for this system | mitigation if medium+ |
| :--- | :--- | :--- |
| `atomic-vec2u-min-max` (Chrome 157–160, [Chrome 157–160](https://developer.chrome.com/blog/new-in-webgpu-157-160)) | **none** (opt-in feature, unused) | — |
| Dawn `allow_experimental_apis` default flip (`chromium:575526443`, `578760566`) | **none** (embedder validation for experimental APIs only) | Confirm harness uses stable WebGPU APIs only |
| `#force-webgpu-adapter`, WebView `setWebGraphicsEnabled`, Vulkan UUIDs | **none** (opt-in / diagnostic only) | — |
| `fragment_depth` extension (`chromium:571186739`, disabled on all platforms) | **none** (opt-in, currently disabled) | — |
| `srgb-linear` / `display-p3-linear` canvas color spaces ([Chrome 155–156](https://developer.chrome.com/blog/new-in-webgpu-155-156)) | **none** (opt-in; SDR `srgb` unaffected) | — |
| `shader-f16` newly enabled on Linux NVIDIA (`chromium:42251215`) | **low** (only shifts pixels if app opts into `shader-f16`) | Do not request `shader-f16` in parity gate device creation |
| WGSL `pow()` inherited `exp2(y*log2(x))` rounding + fast-math defaults ([W3C WGSL](https://www.w3.org/TR/WGSL/), [Chrome 131](https://developer.chrome.com/blog/new-in-webgpu-131)) | **medium** (compiler-IR/driver drift can exceed `≤2/255`) | Complete planned replacement of WGSL `pow` with bounded polynomial; evaluate `strictMath: true` on Metal/D3D12 |
| Unpinned Chrome / GPU driver / headless SwiftShader fallback drift ([Chrome for Testing](https://developer.chrome.com/docs/automation-and-testing/chrome-for-testing), [BotBrowser](https://botbrowser.io/en/blog/chrome-for-testing-version-pinning-for-automation/)) | **medium** (auto-updates silently change Dawn/Tint or drop to SwiftShader) | Pin **Chrome for Testing** exact `MAJOR.MINOR.BUILD.PATCH`, assert real GPU `adapter.info` + Vulkan UUIDs, run weekly Beta canary |
| `depth24plus` bias unpredictability (`gpuweb#6350`) | **none** (system uses `depth32float`) | Keep `depth32float` mandatory |
| Transient attachment stricter validation (`#6248`, `#6267`) | **none** (unless `TRANSIENT_ATTACHMENT` is enabled) | — |

## Q6 — Chrome-Leg Maintenance Rule (3-Line Recommendation)

1. **Pin exact Chrome for Testing (CfT) Stable in the blocking gate** (start at `159.0.8154.112/.113`, [Chrome for Testing](https://developer.chrome.com/docs/automation-and-testing/chrome-for-testing)), log `adapter.info` + Vulkan driver UUIDs alongside the pin to catch OS/driver drift ([BotBrowser](https://botbrowser.io/en/blog/chrome-for-testing-version-pinning-for-automation/)), and assert against silent SwiftShader fallback.
2. **Run a non-blocking weekly CfT Beta canary** (tracking Chrome 160/161 ahead of Stable) so any Dawn/Tint codegen or validation shift is caught 2–4 weeks before a deliberate Stable-pin bump PR.
3. **Adopt Chromium's Skia Gold pattern** ([`gpu_pixel_testing_with_gold.md`](https://github.com/chromium/chromium/blob/main/docs/gpu/gpu_pixel_testing_with_gold.md)): key accepted baselines by `(OS, GPU, driver, CfT version)` rather than one global golden, keep `≤2/255` strict on flat/NV12, and add a Sobel edge mask for 3D/UI AA edges.

## Unverified / Gaps

- Exact per-commit Dawn/Chromium `DEPS` roll logs for Chrome 160–162 were not directly readable (`google:browse` returned `POLICY_DECISION_DENY` on `developer.chrome.com/blog/new-in-webgpu-131` and `-144`; Chrome 131 details came from search snippets).
- Minor schedule discrepancy on `chromestatus.com` homepage snippet (`Chrome 162` Stable projected Jan 20, 2027 vs. `Chrome 161` Stable Jan 19, 2027); verify exact Chrome 162 cut date on `chromiumdash.appspot.com/schedule`.
- Per-test `FuzzyPixelComparator` numeric arguments in Chromium's `content/test/gpu/gpu_tests/pixel_test_pages.py` and Jun–Dec 2026 Dawn Metal/Vulkan reftest churn bugs were not directly browsed.

browser-leg parity risk for the next 3 stables: **low** because Chrome 157–162's WebGPU changes are overwhelmingly opt-in new features (`atomic-vec2u-min-max`, disabled `fragment_depth`, HDR linear color spaces, diagnostic/embedder toggles) with no breaking changes to `depth32float`, `stencil8`, dynamic uniform offsets, or NV12 sampling.
The only realistic pixel-drift vectors are WGSL `pow()` transcendental rounding (already being mitigated by your bounded-polynomial replacement, plus optional `strictMath: true`) and unpinned browser or GPU-driver updates.
Pinning **Chrome for Testing Stable** (`159.0.8154.112/.113`) in the blocking gate with a weekly **CfT Beta** canary and logged driver/UUID metadata eliminates surprise churn across Chrome 160–162.
