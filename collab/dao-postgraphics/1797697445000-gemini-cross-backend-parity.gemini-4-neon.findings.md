Completed-GMT: 2026-12-19 18:09:00 GMT
Completed-Local: 2026-12-20 01:09:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# Cross-Backend Deterministic Pixel Parity: Reality Check (`≤ 2/255` SDR Across 4 Backends)

Prompt: `collab/dao-postgraphics/1797697445000-gemini-cross-backend-parity.prompt.md`

Backends under test: Chrome/Dawn (Metal, macOS), Vulkan/`wgpu-rs` (NVIDIA Linux), Metal/`wgpu-rs` (Apple Silicon M1 Pro), and D3D12/WARP (Windows VM software rasterizer).

## Q1. Is `≤ 2/255` Per-Channel Max-Delta Achievable Across All 4 Backends?

- **(a) Flat-color fills (including UI stencil compositing): Conditional (`0/255` interior, `255/255` on non-axis-aligned edges).**
  - Axis-aligned, integer-snapped quads/rects produce `0/255` across all four backends.
  - Arbitrary/diagonal edges or stencil-clipped silhouettes can flip single-pixel coverage (`0 → 1`) due to subpixel vertex-snapping grids and edge tie-breaking rules, producing up to **`255/255`** max-delta on a single pixel ([Vulkan Rasterization](https://docs.vulkan.org/spec/latest/chapters/primsrast.html), [D3D11.3 Functional Spec](https://microsoft.github.io/DirectX-Specs/d3d/archive/D3D11_3_FunctionalSpec.htm)).
- **(b) Alpha-blended texture quads (bilinear, premultiplied vs straight, sRGB): Conditional (`0–2/255` interior, `3–4/255` borderline on sRGB/half-texel boundaries).**
  - Interior texels with identical premultiplication and sampler state generally land within `0–2/255` (`≤ 1` LSB sRGB LUT + UNORM8 rounding).
  - Differences can cross `2/255` (typically `3–4/255`) on half-texel boundaries, chained multi-layer blends, or where `subTexelPrecisionBits` (4-bit minimum in Vulkan 1.0–1.3, raised to 8-bit in Vulkan 1.4) and hardware sRGB LUTs (`0.5–0.6` ULP in D3D11.3) diverge ([VK_VERSION_1_4](https://registry.khronos.org/vulkan/specs/latest/man/html/VK_VERSION_1_4.html), [Vulkan Roadmap](https://docs.vulkan.org/spec/latest/appendices/roadmap.html), [D3D11.3 Functional Spec](https://microsoft.github.io/DirectX-Specs/d3d/archive/D3D11_3_FunctionalSpec.htm)).
- **(c) MSAA-resolved geometry (4× MSAA): No.**
  - A single flipped subsample in 4× MSAA produces a **`~64/255`** step (1/4 coverage) — up to **`255/255`** on thin/subpixel triangles — whenever default sample locations, subpixel snapping, or resolve rounding differ (e.g., Apple Silicon rounds `1/255` half-coverage up per `metal2vulkan` conformance notes) ([Vulkan Rasterization](https://docs.vulkan.org/spec/latest/chapters/primsrast.html), [D3D11_STANDARD_MULTISAMPLE_QUALITY_LEVELS](https://learn.microsoft.com/en-us/windows/win32/api/d3d11/ne-d3d11-d3d11_standard_multisample_quality_levels), [metal2vulkan API.md](https://github.com/steelbrain/metal2vulkan/blob/master/docs/API.md)).
- **(d) Depth-tested opaque 3D PBR with skinning: No.**
  - Silhouette edges and near-coplanar Z-fighting pixels produce **`255/255`** max-delta (`depth24plus` has no mandated memory representation: 24-bit fixed-point UNORM on WARP/NVIDIA vs 32-bit float on Apple Silicon Metal — [WebGPU Spec](https://www.w3.org/TR/webgpu/), [gpuweb/gpuweb#652](https://github.com/gpuweb/gpuweb/issues/652)).
  - Shaded PBR interiors can still diverge **`3–8+/255`** on specular/Fresnel peaks and grazing normal-mapped surfaces due to WGSL transcendental error bounds (`pow` = `exp2(y * log2(x))`, `sin`/`cos` `2^-11`, `atan` `4096 ULP`), unbounded `dpdx`/`dpdy` derivatives, `fma` contraction, and Metal's default `MTLMathMode.relaxed` ([WGSL Spec](https://www.w3.org/TR/WGSL/), [WGSL Built-ins](https://frogmarks.com/learn/wgsl-in-depth/built-ins/), [MTLMathMode.relaxed](https://developer.apple.com/documentation/metal/mtlmathmode/relaxed)).
- **(e) Shader-computed color (sRGB encoding, gamma, NV12→RGB): Conditional (`0–2/255` for affine NV12→RGB; borderline `>2/255` for `pow()` gamma).**
  - Linear matrix `NV12→RGB` conversion stays within `0–2/255` when chroma siting, range, and filtering match.
  - Using `pow(x, 1.0/2.2)` instead of a piecewise polynomial/exact sRGB curve can exceed `2/255` near the dark toe because WGSL `pow(x, y)` inherits `exp2(y * log2(x))` without a mandated IEEE rounding mode ([WGSL Spec](https://www.w3.org/TR/WGSL/), [WGSL Built-ins](https://frogmarks.com/learn/wgsl-in-depth/built-ins/)).

---

## Q2. Where Cross-Backend Pixel Differences Concentrate

- **Rasterization & subpixel snapping (dominant `255/255` failure):** D3D11/12 specifies an **8-bit subpixel grid** (1/256 px) with top-left fill ([D3D11.3 Functional Spec](https://microsoft.github.io/DirectX-Specs/d3d/archive/D3D11_3_FunctionalSpec.htm), [Conservative Rasterization Spec](https://microsoft.github.io/DirectX-Specs/d3d/ConservativeRasterization.html)); Vulkan defines shared-edge exclusivity and vendor-reported `subPixelPrecisionBits` ([Vulkan Rasterization](https://docs.vulkan.org/spec/latest/chapters/primsrast.html), [VkPhysicalDeviceLimits](https://registry.khronos.org/vulkan/specs/latest/man/html/VkPhysicalDeviceLimits.html)). One vertex snapping across a sample center flips a pixel by up to `255/255`.
- **MSAA 4× sample patterns & resolve:** Vulkan 1.4 mandates `standardSampleLocations = VK_TRUE` with 4× locations `(0.375, 0.125)`, `(0.875, 0.375)`, `(0.125, 0.625)`, `(0.625, 0.875)` ([VK_VERSION_1_4](https://registry.khronos.org/vulkan/specs/latest/man/html/VK_VERSION_1_4.html), [Vulkan Rasterization](https://docs.vulkan.org/spec/latest/chapters/primsrast.html)); D3D12 uses `D3D11_STANDARD_MULTISAMPLE_PATTERN` / `1/16`-pixel programmable coordinates ([D3D12 Programmable Sample Positions](https://microsoft.github.io/DirectX-Specs/d3d/ProgrammableSamplePositions.html)); Apple Silicon resolve rounding differs on half-coverage ([metal2vulkan API.md](https://github.com/steelbrain/metal2vulkan/blob/master/docs/API.md)).
- **Depth precision (`depth24plus`):** Fixed-point 24-bit UNORM has uniform step `2^-24`, while 32-bit float depth (Apple Silicon) has exponent-scaled step `2^(e-23)` — reversing depth tests on near-coplanar surfaces ([WebGPU Spec](https://www.w3.org/TR/webgpu/), [Vulkan Rasterization](https://docs.vulkan.org/spec/latest/chapters/primsrast.html)).
- **Texture filtering & mipmap LOD (`dpdx`/`dpdy`):** Vulkan raised `subTexelPrecisionBits` from 4→8 and `mipmapPrecisionBits` from 4→6 in Vulkan 1.4 ([VK_VERSION_1_4](https://registry.khronos.org/vulkan/specs/latest/man/html/VK_VERSION_1_4.html), [Vulkan Roadmap](https://docs.vulkan.org/spec/latest/appendices/roadmap.html)); WGSL leaves `dpdx`/`dpdy` accuracy **unbounded** (coarse 2×2 quad vs fine row/column), so mip-level selection on angled textures can jump by 1 full mip (`5–30+/255`) ([WGSL Built-ins](https://frogmarks.com/learn/wgsl-in-depth/built-ins/)).
- **Blending & sRGB LUTs:** D3D11.3 allows **`0.5–0.6` ULP** on sRGB conversion and round-to-nearest on float→UNORM/sRGB ([D3D11.3 Functional Spec](https://microsoft.github.io/DirectX-Specs/d3d/archive/D3D11_3_FunctionalSpec.htm)); Vulkan framebuffer blending is not bit-exact across vendors ([Vulkan Framebuffer](https://docs.vulkan.org/spec/latest/chapters/framebuffer.html)).
- **Shader float precision & fast-math:** WGSL specifies no rounding mode even for `+`/`-`/`*`, allows `2.5 ULP` on `/`, `2 ULP` on `inverseSqrt`, `3 + 2|x| ULP` on `exp`/`exp2`, `2^-11` absolute on `sin`/`cos`, `4096 ULP` on `atan`, `3 ULP` on `unpack4x8unorm`/`snorm`, and unfused or fused `fma` ([WGSL Spec](https://www.w3.org/TR/WGSL/), [WGSL Built-ins](https://frogmarks.com/learn/wgsl-in-depth/built-ins/)). Apple Silicon Metal defaults to `MTLMathMode.relaxed` (no WGSL toggle to disable fast-math — [MTLMathMode.relaxed](https://developer.apple.com/documentation/metal/mtlmathmode/relaxed), [gpuweb/gpuweb#2076](https://github.com/gpuweb/gpuweb/issues/2076)).

---

## Q3. Tolerances Used by Other Cross-Backend Rendering Systems in Practice

- **`gfx-rs/wgpu` (`wgpu_test`):** Uses `ComparisonType::Mean(f32)` + `ComparisonType::Percentile { percentile, threshold }` (no strict `MaxDiff <= 2/255` gate):
  - `cube`: `Mean(0.05)` + `Percentile { ..., threshold: 0.36 }` ([wgpu_examples/cube](https://wgpu.rs/doc/src/wgpu_examples/cube/mod.rs.html)).
  - `msaa_line` (`1024×768`): `Mean(0.065)` + `Percentile { percentile: 0.5, threshold: 0.29 }` ([wgpu_examples/msaa_line](https://wgpu.rs/doc/src/wgpu_examples/msaa_line/mod.rs.html)).
  - `bunnymark`: `Mean(0.05)` + `Percentile { percentile: 0.99, threshold: 0.37 }` ([wgpu_examples/bunnymark](https://wgpu.rs/doc/src/wgpu_examples/bunnymark/mod.rs.html), [wgpu_test/image.rs](https://wgpu.rs/doc/src/wgpu_test/image.rs.html)).
- **W3C WebGPU CTS (`gpuweb/cts`):** Uses per-builtin ULP/absolute intervals (`checkElementsBetween`, `checkElementsPassPredicate`, e.g., `3 ULP` for `unpack4x8unorm` per [gpuweb/cts#2482](https://github.com/gpuweb/cts/issues/2482)) and targeted single-pixel/texel-view comparisons (`expectSinglePixelComparisonsAreOkInTexture`) rather than whole-frame `max_delta <= 2/255` ([gpuweb/cts tsdoc](https://gpuweb.github.io/cts/docs/tsdoc/), [depth_clip_clamp.spec.ts](https://github.com/gpuweb/cts/blob/main/src/webgpu/api/operation/rendering/depth_clip_clamp.spec.ts)).
- **WPT (Web Platform Tests):** Uses two-parameter `<meta name="fuzzy" content="maxDifference=0-X;totalPixels=0-Y">`, e.g. `maxDifference=0-100; totalPixels=0-236` on `800×600` (`0.049%` of pixels) ([WPT Reftests Docs](https://web-platform-tests.org/writing-tests/reftests.html), [WPT image-orientation](https://github.com/web-platform-tests/wpt/blob/master/css/css-images/image-orientation/image-orientation-none-image-document.html)).
- **Chromium / Flutter Skia Gold:** Pairs `fuzzy_max_different_pixels` + per-channel or sum delta threshold with a **Sobel edge-ignoring filter (`sobel_edge_threshold`)**:
  - `Pixel_PrecisionRoundedCorner`: `max_different_pixels=10`, `per_channel_delta=15`, `sobel_edge_threshold=100` ([Chrome Gold](https://chrome-public-gold.skia.org/detail?grouping=name%3DPixel_PrecisionRoundedCorner%26source_type%3Dchrome-gpu&digest=4c9834753319b5b867b2146b237f3677)).
  - `Pixel_Video_BackdropFilter`: `max_different_pixels=1000`, `per_channel_delta=10`, `sobel_edge_threshold=40` ([Chrome Gold](https://chrome-public-gold.skia.org/detail?grouping=name%3DPixel_Video_BackdropFilter%26source_type%3Dchrome-gpu&digest=c780152b174e5ccc679b4680255b15e0)).
  - `Pixel_DirectComposition_Video_VP9_BGRA`: `max_different_pixels=30400`, `per_channel_delta=20`, `sobel_edge_threshold=10` ([Chrome Gold](https://chrome-public-gold.skia.org/diff?grouping=name%3DPixel_DirectComposition_Video_VP9_BGRA%26source_type%3Dchrome-gpu&left=86b4bd8f9ace0d06b90573456ad1a363&right=448d4b888fb511b275304c403a287e68)).
  - `FirstRunIntroPixelTest`: `max_different_pixels=20`, `pixel_delta_threshold=765` (any single-pixel delta allowed if `≤ 20` pixels differ — [Chrome Gold](https://chrome-public-gold.skia.org/detail?grouping=name%3DFirstRunIntroPixelTest_FirstRunIntroPixelTest_InvokeUi_default_RefreshDefault_8836146_windows%26source_type%3Dgtest-pixeltests&digest=14e4ac9ad08decd9bc2fdb8467867144)).
  - Flutter `engine.ui_draw_atlas`: `max_different_pixels=9000`, `pixel_delta_threshold=3` (up to `21` on alternate backend — [Flutter Gold](https://flutter-gold.skia.org/detail?grouping=name%3Dengine.ui_draw_atlas%26source_type%3Dflutter&digest=2347307d743cc0893a14254875113723)).
- **WebRender / Firefox Reftests:** Uses `fuzzy(maxDiff, numPixels)` and platform-conditional `fuzzy-if(...)`, e.g., `fuzzy(16,460)`, `fuzzy-if(Android,10,3673)`, `fuzzy-if(skiaContent,57,374)` ([Firefox WebRender Testing Docs](https://github.com/mozilla-firefox/firefox/blob/main/testing/docs/webrender/index.md), [reftest.list diff](https://cgit.freebsd.org/ports/commit/?id=3bc831e5ab010280176c17ed8788d040b0bb3201)).
- **Unity, Unreal Engine, & NVIDIA ꟻLIP:**
  - **Unity Graphics Test Framework:** Splits per-pixel ΔE/gamma/alpha tests (`ActivePixelTests`) from whole-image `AverageCorrectnessThreshold` + `IncorrectPixelsThreshold` ([Unity ImageComparisonSettings](https://docs.unity3d.com/Packages/com.unity.testframework.graphics@7.8/api/UnityEngine.TestTools.Graphics.ImageComparisonSettings.html), [Unity PixelEvaluationGuide 2026](https://docs.unity3d.com/Packages/com.unity.testframework.graphics@9.0/api/UnityEngine.TestTools.Graphics.LegacyColorDifference.PixelEvaluationGuide.html)).
  - **Unreal Engine `FAutomationScreenshotOptions`:** Pairs `maximum_global_error` (allowing a few percent of pixels outside tolerance for triangle edges) with **`maximum_local_error = 0.1`** (sub-image chunk check to catch localized hotspots) and `ignore_anti_aliasing` neighbor search ([UE 5.3 AutomationScreenshotOptions](https://dev.epicgames.com/documentation/en-us/unreal-engine/python-api/class/AutomationScreenshotOptions.html?application_version=5.3)).
  - **NVIDIA ꟻLIP:** Perceptual `[0, 1]` error map + pooled mean (e.g., `erhe` uses mean FLIP **`≤ 0.05`**; must decode sRGB PNGs to display-linear first to avoid inflating mean FLIP — [FLIP paper](https://www.researchgate.net/publication/354064991_Visualizing_and_Communicating_Errors_in_Rendered_Images), [erhe](https://github.com/tksuoran/erhe/blob/main/doc/erhe/graphics_test_coverage.md), [pmndrs/pathtracer](https://github.com/pmndrs/pathtracer/blob/main/CLAUDE.md)).

---

## Q4. Same Hardware / Different API Layers vs Different Hardware

- **Same M1 Pro GPU (Chrome/Dawn Metal vs `wgpu-rs`/Naga Metal): `≤ 2/255` IS generally achievable (`0–1/255` typical).**
  - Because the physical rasterizer, MSAA sample pattern, filter weights, depth format (`Depth32Float_Stencil8`), and sRGB LUT hardware are identical, same-GPU differences narrow to: (1) Tint vs Naga MSL lowering / polyfills / `fma` contraction (CrossTL, Oct 2026, documented 40 Tint-vs-Naga WGSL disagreements — [CrossTL arXiv:2508.21256v2](https://arxiv.org/html/2508.21256v2)), (2) `fastMathEnabled` / `MTLMathMode` flag parity (Dawn enables fastMath by default — [e4b-webgpu](https://github.com/Verilean/e4b-webgpu/blob/main/DG_PORT_LOG.md)), and (3) surface/alpha/colorSpace config (bypassed by offscreen readback).
- **Cross-Hardware (Apple Silicon Metal vs NVIDIA Vulkan vs D3D12 WARP): `≤ 2/255` max-delta breaks fundamentally.**
  - Changing the silicon/rasterizer activates all five non-eliminable hardware divergences simultaneously: subpixel snapping edge flips (`255/255`), MSAA 4× sample positions & resolve rounding (`~64/255` steps), `depth24plus` UNORM24 vs F32 (`255/255` Z-fights), `dpdx`/`dpdy` + mip precision shifts (`5–30+/255`), and transcendental / fast-math differences (`3–8/255` on PBR highlights).

---

## Q5. Single Best Change to the Gate Design

- **Evaluation of options:**
  - **(a) Reference-image diff instead of pairwise cross-backend diff:** Halves interior triangle-inequality drift (`2ε → ε`), **but still fails identically (`255/255`) on a single 1-px rasterizer/MSAA/Z-edge flip**.
  - **(b) Per-region / edge-aware tolerances (strict interior, loose/Sobel at edges):** Proven in Chromium Skia Gold (`sobel_edge_threshold`), **but** requires tuning edge thresholds per scene and still needs a pixel-count cap so geometry shifts don't hide in the edge mask.
  - **(c) Quantized / 2×2 downsampled diff:** A single `255/255` edge flip averaged over 2×2 is still **`~64/255`** (still fails `≤ 2/255`), while blurring masks 1-px lines, crisp UI text, and sub-pixel regressions. No surveyed production suite uses this.
  - **(d) Replace raw `max_delta <= 2/255` (0 outlier pixels) with a bounded distributional metric — specifically `Mean` + `Percentile` (like `wgpu_test`) or `(maxDifference, totalPixels)` + local-chunk check (like WPT / WebRender / Unreal `maximum_local_error`) or display-linear `FLIP`:** **RECOMMENDED SINGLE CHANGE.**
- **Why (d) wins:** It directly eliminates the 1-px edge-flip deadlock (`255/255` on 0.05% of pixels) while keeping the interior error tight (`Mean` / `p99` / `p95 <= 2/255` or `FLIP <= 0.05`), matches the consensus of every major cross-backend test harness (`wgpu`, WPT, WebRender, Unity, Unreal), and—when paired with a localized tile/chunk cap (`maximum_local_error`)—still catches small-region shader, color-space, or missing-draw regressions that a pure global average would dilute.

---

## Verdict Table by Workload (4-Backend Cross-Hardware Gate)

| Workload | `≤ 2/255` Max-Delta Achievable? | Realistic Cross-Backend Tolerance (if not `≤ 2/255` max-delta) |
| :--- | :--- | :--- |
| **(a) Flat-color fills (incl. UI stencil compositing)** | **Conditional** (`Yes` for axis-aligned integer-snapped rects; `No` for diagonal/arbitrary edges) | `0/255` interior; for non-axis-aligned / stencil-clipped edges allow `≤ 0.1–0.5%` edge outlier pixels (up to `255/255`) or `Mean ≤ 0.01`, `p99 ≤ 2/255` |
| **(b) Alpha-blended texture quads (bilinear, sRGB)** | **Conditional** (`Yes` on clean interior linear texels; `No`/borderline on sRGB half-texel boundaries) | `≤ 2/255` at `p99` (or `≤ 4/255` max-delta on interior sRGB/bilinear gradients, plus `≤ 0.5%` edge outlier pixels) |
| **(c) MSAA-resolved geometry (4× MSAA)** | **No** | `≤ 2/255` interior, `Mean ≤ 0.05–0.065` + `p50/p95` or `≤ 1–2%` silhouette pixels up to `~64–255/255` (mirroring `wgpu_test`'s `msaa_line`) |
| **(d) Depth-tested opaque 3D PBR with skinning** | **No** | `Mean FLIP ≤ 0.05` (linear) or `Mean ≤ 0.05`, `p95 ≤ 4–8/255`, `≤ 1–2%` silhouette/Z-edge pixels up to `255/255` + `maximum_local_error` tile cap (and switch `depth24plus` → `depth32float` for parity probes) |
| **(e) Shader-computed color (sRGB encoding, gamma, NV12→RGB)** | **Conditional** (`Yes` for affine `NV12→RGB`; borderline `No` for `pow()` gamma near dark toe) | `≤ 2/255` max-delta for affine `NV12→RGB` & piecewise exact sRGB; `≤ 3–4/255` max-delta if using WGSL `pow()` gamma |

---

## Unverified / Gaps
- Official Apple Developer numeric coordinates for M1 Pro's default 4× `MTLSamplePosition` and Microsoft's text coordinate table for `D3D11_STANDARD_MULTISAMPLE_PATTERN` were not extractable from indexed pages.
- Exact default `MTLCompileOptions.mathMode` flags inside upstream `wgpu-hal/src/metal` and `dawn/src/dawn/native/metal` as of Dec 2026 were not read directly from source.
- No published 2023–2026 benchmark dataset measuring exact pixel max-delta across all four specific named backends (Chrome/Dawn Metal, NVIDIA Vulkan, M1 Pro Metal, D3D12 WARP) was found.

---

## Verdict
1. The parity gate is **realistic** for **same-hardware / different-API-layer** comparison (Chrome/Dawn Metal vs `wgpu-rs` Metal on M1 Pro) and for **axis-aligned flat fills & affine NV12→RGB interiors** across all four backends because identical silicon shares rasterizer/MSAA/LUT hardware and linear affine color math stays within `0–2/255`.
2. The parity gate is **not realistic** as a strict zero-outlier `≤ 2/255` per-channel `max_delta` for **MSAA 4× geometry, depth-tested 3D PBR with skinning, or arbitrary diagonal/stencil edges** across heterogeneous hardware (NVIDIA, Apple Silicon, WARP) because a single subpixel edge flip, MSAA subsample flip (`~64/255`), or `depth24plus` UNORM24-vs-F32 Z-fight produces `64–255/255` max-delta on valid spec-compliant implementations.
3. The parity gate is **not realistic** for **`pow()`-based gamma or angled mipmapped textures** under strict `≤ 2/255` max-delta because WGSL allows `exp2(y * log2(x))` ULP drift, `2^-11` `sin`/`cos` error, unbounded `dpdx`/`dpdy` derivatives, and Metal's `MTLMathMode.relaxed`.
4. The parity gate is **realistic** across all four backends and all workloads (a)–(e) **if reformed via option (d)** — replacing zero-outlier `max_delta <= 2/255` with a two-part bounded metric (`p95`/`p99 <= 2–4/255` or `Mean` + `Percentile` / `totalPixels` + `maximum_local_error` tile cap, or linear `FLIP <= 0.05`) — because every production cross-backend suite (`wgpu_test`, WPT, Skia Gold, WebRender, Unity, Unreal) relies on outlier-bounded metrics rather than zero-outlier `max_delta`.
5. The parity gate is **significantly tighter and cleaner** if P3 parity probes also replace `depth24plus-stencil8` with `depth32float` (where depth precision matters) and use piecewise exact sRGB math instead of `pow()`, because doing so eliminates avoidable format and transcendental drift before applying the bounded diff metric.
