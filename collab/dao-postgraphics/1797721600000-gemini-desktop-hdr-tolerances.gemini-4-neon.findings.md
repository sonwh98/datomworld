Completed-GMT: 2026-12-20 03:18:00 GMT
Completed-Local: 2026-12-20 10:18:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# HDR Parity Tolerance Pinning (Linear Scene-Referred vs. PQ 10-Bit)

## Q1 — Cross-Implementation HDR Pixel Comparison Practice

| Framework / Metric | Comparison Space & Metric | Published Tolerance / Parameter Values | Notes | Source |
| :--- | :--- | :--- | :--- | :--- |
| **`wgpu` (`wgpu_test`)** | `ComparisonType` (`Mean`, `Percentile`) | Example ray-scene test uses `wgpu_test::ComparisonType::Mean(0.02)` (2% normalized mean error). | Internal `image.rs` defaults not directly browsable. | [wgpu_examples/ray_scene/mod.rs](https://wgpu.rs/doc/src/wgpu_examples/ray_scene/mod.rs.html) |
| **WebGPU CTS** | Exact/sub-pixel render-pass diff; `PredefinedColorSpace` (`"srgb"` default) | Compares source vs. destination textures pixel-by-pixel; no universal HDR/PQ tolerance table published in retrieved CTS docs. | `rgba16float` / `f16` validation tested separately. | [WebGPU CTS](https://gpuweb.github.io/cts/standalone/?q=webgpu:api,*), [W3C WebGPU WD](https://www.w3.org/TR/2023/WD-webgpu-20230118/) |
| **WebGPU GPU↔CPU Parity (`rullino`, Nov 2026)** | Linear light (`rgba16float`, values `>1` = HDR): `\|gpu - cpu\| ≤ abs + rel · \|cpu\|` + outlier fraction | Pointwise: `abs=1e-7..1e-6`, `rel=0.000977` (1 fp16 ULP @ 1.0). General pointwise/blur: `abs=1e-4..2e-4`, `rel=0.00195..0.002`. Multipass bloom/sharpen/bilateral: `abs=0.001..0.002`, `rel=0.002`. Real-GPU overrides (RTX 40 / M1 / Mali): local tone-map `abs=0.004, rel=0.02`; iterative/threshold filters allow `0.3%–1.3%` outliers. | Quantizes test inputs to `float16` before CPU vs. GPU diff so both read identical inputs. | [rullino/docs/parity.md (Nov 2026)](https://github.com/Stocastico/rullino/blob/main/docs/parity.md) |
| **Unity Graphics Tests Framework** | `ImageComparisonSettings` with `UseHDR` (`DefaultHDR` RT); `AverageCorrectnessThreshold`, `IncorrectPixelsThreshold`, `PerPixelCorrectnessThreshold` (deltaE) | Defines threshold fields and perceptual deltaE option; no universal numeric defaults listed on API page. | Uses deltaE + ratio of incorrect pixels rather than single max-delta. | [Unity ImageComparisonSettings](https://docs.unity3d.com/Packages/com.unity.testframework.graphics@7.8/api/UnityEngine.TestTools.Graphics.ImageComparisonSettings.html) |
| **Unreal Engine Automation** | `AutomationScreenshotOptions` | `tolerance=ComparisonTolerance.ZERO` in Python API (`Low` recommended for TAA), `disable_noisy_rendering_features=True`, `disable_tonemapping=True`, `maximum_local_error=0.1` + `maximum_global_error`. | Separates per-channel RGBA, global error, and local-tile hotspot error; keys baselines by `Platform_RHI_ShaderModel`. | [UE Screenshot Comparison Tool](https://dev.epicgames.com/documentation/unreal-engine/screenshot-comparison-tool-in-unreal-engine), [UE AutomationScreenshotOptions](http://dev.epicgames.com/documentation/en-us/unreal-engine/python-api/class/AutomationScreenshotOptions?application_version=5.0) |
| **DirectX 12 / Windows HDR** | `scRGB` (`R16G16B16A16_FLOAT`, linear `1.0 = 80 nits`) vs. HDR10 (`R10G10B10A2_UNORM`, PQ BT.2020) | No built-in DX12 parity tolerance constant; reference scale `1.0 = 80 nits` (`12.5 = 1,000 nits`, `125.0 = 10,000 nits`). | scRGB linear fp16 is standard intermediate before display encoding. | [Microsoft Learn: DirectX HDR (Dec 2026)](https://learn.microsoft.com/en-us/windows/win32/direct3darticles/high-dynamic-range) |
| **NVIDIA HDR-FLIP (v1.7)** | Multi-exposure LDR-FLIP over linear HDR (`tonemapper="aces"`, `ppd=67.02`) | Auto exposure when unset; no single universal pass/fail threshold mandated — projects calibrate mean/weighted-median/max-FLIP. | v1.7 fixes auto-exposure when median reference luminance is `0`. | [NVlabs/flip](https://github.com/NVlabs/flip), [FLIP.h](https://github.com/NVlabs/flip/blob/main/src/cpp/FLIP.h), [Andersson et al. 2021](https://portal.research.lu.se/en/publications/visualizing-errors-in-rendered-high-dynamic-range-images/), [OpenImageIO v3.2.1.1](https://openimageio.readthedocs.io/en/v3.2.1.1/oiiotool.html) |
| **HDR-VDP-3 & ColorVideoVDP** | Perceptual CSF/visual-difference model in **JOD** (max `10.0`) | `1.0 JOD` = 75% of population notices difference; a 2026 rendering study uses `≤ 0.1 JOD` as "no perceptible loss." | Good secondary perceptual audit; too display-condition-dependent for primary numeric gate. | [HDR-VDP-3 (2023)](https://www.researchgate.net/publication/370295932_HDR-VDP-3_A_multi-metric_for_predicting_image_differences_quality_and_contrast_distortions_in_high_dynamic_range_and_regular_content), [gfxdisp/ColorVideoVDP](https://github.com/gfxdisp/colorvideovdp), [arXiv:2604.07959 (2026)](https://arxiv.org/html/2604.07959v1) |

## Q2 — Why Fixed Per-Channel Max-Delta in PQ Space Is Insufficient Alone

- **Primary comparison must happen in linear light** with an absolute + relative (`abs + rel · |ref|`) model; 10-bit PQ code-value (CV) max-delta is only valid as a secondary encoding/plumbing check.
- **Exact SMPTE ST 2084 / ITU-R BT.2100 PQ step sizes (`10-bit full [0..1023]`):** Using `m1 = 2610/16384`, `m2 = 2523/32`, `c1 = 3424/4096`, `c2 = 2413/128`, `c3 = 2392/128` ([Emby Learn](https://emby.media/learn/articles/video/color-standards/transfer-functions/Transfer-Function-PQ.html)):

| Target Nits | 10-bit Full CV | `L(CV)` (nits) | `+1 CV` Step (nits) | `+1 CV` Relative % | `+2 CV` Relative % |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 0.0001 | 2 | 0.000131 | 0.000131 | **+100.11%** | +229.12% |
| 0.0010 | 6 | 0.000880 | 0.000279 | **+31.68%** | +67.51% |
| 0.0100 | 22 | 0.010018 | 0.000933 | **+9.31%** | +19.10% |
| 0.1000 | 64 | 0.100854 | 0.003777 | **+3.75%** | +7.58% |
| 1.0000 | 153 | 0.992458 | 0.019205 | **+1.94%** | +3.90% |
| 10.0000 | 307 | 10.050671 | 0.125177 | **+1.25%** | +2.50% |
| 80.0000 | 497 | 79.975090 | 0.795039 | **+0.99%** | +2.00% |
| 100.0000 | 520 | 100.229886 | 0.980510 | **+0.98%** | +1.97% |
| 203.0000 | 594 | 202.915105 | 1.906236 | **+0.94%** | +1.89% |
| 1000.0000 | 769 | 998.932391 | 8.997767 | **+0.90%** | +1.81% |
| 4000.0000 | 923 | 3987.984646 | 36.351742 | **+0.91%** | +1.83% |

- **Three concrete failure modes of PQ-only integer tolerances:**
  1. **Tight 10-bit Barten margin:** 12-bit PQ achieves ~`0.9 JND/codeword`, whereas 10-bit PQ already crosses above the Barten contouring threshold on clean synthetic graphics ([ITU-R BT.2246-7](https://www.itu.int/dms_pub/itu-r/opb/rep/R-REP-BT.2246-7-2020-PDF-E.pdf), [Miller/Dolby SMPTE 2012](https://pdfs.semanticscholar.org/e946/68cd54571e419a4440b85bc6e3f23ab99cb3.pdf), [whyitlookslikethat.com, Jun 2026](https://whyitlookslikethat.com/articles/tv-bit-depth-8-bit-vs-10-bit-banding-hdr), [MDPI Electronics 2025](https://www.mdpi.com/2079-9292/14/6/1202)). Thus `±2 CV` allows `~1.8%–2.0%` error above 80 nits (visible on smooth gradients) while permitting `+67%` to `+229%` relative error below `0.001 nits`.
  2. **Non-linear rounding amplification:** A `1e-5` linear delta near `0.0001 nits` flips a PQ codeword, while a `36 nits` error at `4,000 nits` stays `< 1 CV`.
  3. **Range mismatch trap:** Full `[0..1023]` vs. narrow `[64..940]` shifts `100 nits` by 11 CVs (`520` vs. `509`) and `1,000 nits` by 46 CVs (`769` vs. `723`) ([ITU-T H Suppl. 15](https://www.itu.int/epublications/publication/itu-t-h-suppl-15-2017-01-conversion-and-coding-practices-for-hdr-wcg-y-cbcr-4-2-0-video-with-pq-transfer-characteristics), [Princeton Optical, Dec 2026](https://princetonoptical.com/blog/perceptual-quantizer-pq-camera-hdr)).

## Q3 — Intermediate Representation & Per-Stage Precision Losses

- **Standard intermediate:** Linear `RGBA16F` (`IEEE 754 binary16`: 10-bit mantissa, `ε = 2^-10 ≈ 9.77e-4` at `1.0`, smallest normal `2^-14 ≈ 6.10e-5`, max `65,504`, [Wikipedia](https://en.wikipedia.org/wiki/Half-precision_floating-point_format), [kmapgen](https://kmapgen.com/ieee-754-converter/half-precision/)) — either scRGB (`1.0 = 80 nits`, [Microsoft Learn](https://learn.microsoft.com/en-us/windows/win32/direct3darticles/high-dynamic-range)) or linear Rec.2020 (`1.0 = 203 nits` BT.2408 diffuse white). OpenEXR stores offline references ([NVlabs/flip](https://github.com/NVlabs/flip)). 10-bit PQ is strictly a delivery format.
- **Critical fp16 scaling trap (subnormal collapse):** Never normalize `1.0 = 10,000 nits` in fp16—everything below `~0.61 nits` falls into subnormals (`+596%` ULP at `0.0001 nits`, `+5.96%` at `0.01 nits`). Anchoring `1.0 = 80 nits` or `1.0 = 203 nits` keeps `0.01–10,000 nits` at `~0.05%–0.12%` relative ULP.
- **Per-stage losses:** (1) Linear fp16 storage: `~0.05%–0.10%` relative step; (2) cross-GPU `pow`/`exp`/`div` drift: expands pointwise error from `1 ULP (~0.001)` to `~0.002` (`0.2%`) and higher in multipass passes ([rullino/docs/parity.md](https://github.com/Stocastico/rullino/blob/main/docs/parity.md)); (3) linear→PQ 10-bit quantization: `±0.5 CV` ideal (`±0.45%–0.97%` above 1 nit), with narrow range `[64..940]` losing ~14% of codewords; (4) dithering adds deliberate `±0.5–1.0 LSB` noise and must be disabled for deterministic parity runs.

## Q4 — Concrete Tolerance Scheme for This System's Gate

Use a **dual-gate design**: (a) **linear-light fp16 host-to-host** as the **primary parity gate** using `|host_a - host_b| ≤ abs + rel · |ref|` plus outlier-fraction and 16×16 tile-mean caps (matching `rullino` + Unreal `maximum_local_error`), and (b) **PQ-encoded 10-bit output** as a **secondary encoding/plumbing gate** with exact fp32 ST 2084 math, pinned range, and dithering OFF.

## Q5 — Pre-Tone-Map vs. Post-Tone-Map Comparison

- **Always gate pre-tone-map (scene-referred linear HDR) first:** Tone mapping is nonlinear and many-to-one, compressing highlight luminance so a 10× specular error can shrink to a tiny display-referred delta ([arXiv:2604.02787](https://arxiv.org/html/2604.02787v1)). Unreal's `AutomationScreenshotOptions` explicitly sets `disable_tonemapping=True` for baseline parity ([UE Python API](http://dev.epicgames.com/documentation/en-us/unreal-engine/python-api/class/AutomationScreenshotOptions?application_version=5.0)).
- **Post-tone-map as a separate tier:** Pin the exact tone-mapping operator, peak display nits, and exposure. Global pointwise tone-mappers fit Tier 1/2 bounds; local/auto-exposure tone-mappers show wider real-GPU divergence (e.g., `rullino` widens `localToneMap` from `abs=0.001, rel=0.006` on SwiftShader to `abs=0.004, rel=0.02` on real GPUs, [rullino/docs/parity.md](https://github.com/Stocastico/rullino/blob/main/docs/parity.md)) and should be paired with HDR-FLIP or ColorVideoVDP (`≤ 0.1 JOD`).

## RECOMMENDED SCHEME (Design-Doc Ready)

```text
=== HDR CROSS-HOST PARITY TOLERANCE SCHEME ===
1. PINNED CONVERSIONS & INTERMEDIATE FORMAT
   - Primary gate buffer: Linear-light Rec.2020 (or scRGB), IEEE 754 binary16 (RGBA16F).
     Scale anchor: 1.0 = 203 nits (BT.2408 diffuse white) OR 1.0 = 80 nits (scRGB).
     FORBIDDEN: 1.0 = 10,000 nits in fp16 (subnormal collapse below ~0.61 nits).
   - Reference alignment: Quantize fp32 CPU/oracle outputs to fp16 before diffing
     (or promote both fp16 buffers to fp32 for metric evaluation).
   - Secondary PQ gate: Exact ITU-R BT.2100 / SMPTE ST 2084 inverse-EOTF in fp32
     (no fast-pow approximations), full-range 10-bit [0..1023] (or explicitly pinned
     narrow [64..940]), dithering OFF, RGB 4:4:4 (no chroma subsampling).
   - Pre-tone-map FIRST: Tone mapping disabled for primary linear gate; post-tone-map
     gated separately with pinned operator, exposure, and peak display nits.

2. PRIMARY METRIC (Scene-Referred Linear-Light fp16, Host-to-Host)
   - Per-channel bound: |host_a - host_b| <= abs + rel * |ref|
   - Units: normalized linear units (log equivalent nits on failure).
   - Spatial checks: outlier_fraction cap + 16x16 tile-mean hotspot cap.

3. TIERED BOUNDS BY WORKLOAD CLASS (Linear fp16, Primary Gate)
   - Tier 0 (Flat fills / clear / copy / blit):
       abs = 1e-6, rel = 0.001 (~1 fp16 ULP), outlier_fraction = 0.0%
   - Tier 1 (Pointwise shader math, color matrix, PQ/HLG encode):
       abs = 1e-4 (~0.02 nits @ 203-nit scale), rel = 0.002 (0.2%), outlier_fraction = 0.0%
   - Tier 2 (Textured 3D / filtering / mipmaps / blending):
       abs = 2e-4 (~0.04 nits @ 203-nit scale), rel = 0.005 (0.5%), outlier_fraction <= 0.2%,
       16x16 tile mean <= 0.002
   - Tier 3 (Multipass HDR / bloom / local tone-map / hard thresholds):
       abs = 1e-3..4e-3, rel = 0.01..0.02 (1%–2%), outlier_fraction <= 0.5%–1.0%

4. SECONDARY METRIC (PQ 10-Bit Output Gate, Dithering OFF, Range Pinned)
   - Tier 0 (Flat/exact): max |dCV| <= 0 (bit-exact)
   - Tier 1–2 (Standard 3D): |dCV| <= 1 for >= 99.5% of pixels, max |dCV| <= 2
   - Perceptual audit (non-blocking / Tier 3): HDR-FLIP (default ACES, ppd=67.02)
     and/or ColorVideoVDP (target delta <= 0.1 JOD).
```

## Unverified / Gaps

- Internal `wgpu_test::image::ComparisonType` source (`wgpu.rs/doc/src/wgpu_test/image.rs.html`) was not directly browsable; only the `Mean(0.02)` call site in `ray_scene/mod.rs` was verified.
- Unity `ImageComparisonSettings` API reference does not publish default numeric thresholds for `UseHDR = true`; W3C WebGPU CTS has no published universal HDR/PQ tolerance table; NVIDIA HDR-FLIP leaves pass/fail mean cutoffs project-calibrated.
- Quantitative error bounds for vendor-specific fast GPU `pow` approximations of SMPTE ST 2084 OETF/EOTF were not found in a primary vendor benchmark.

HDR tolerances: **pinned** for scene-referred linear-light fp16 (scaled at `1.0 = 80` or `203` nits, tiered `abs + rel · |ref|` bounds) because IEEE 754 `binary16` ULP behavior, cross-GPU `pow`/`exp` divergence (`rullino` 2026), and PQ 10-bit step-size math are fully deterministic and published.
HDR tolerances: **pinned (secondary only)** for ST 2084 10-bit PQ outputs (`±1 CV` @ 99.5%, `±2 CV` max, dithering OFF, range pinned) because a fixed CV tolerance maps to `+100%` relative error near `0.0001 nits` and `~1.8%` at `1,000 nits`.
HDR tolerances: **not-pinned (deferred to calibration)** for post-tone-map local/auto-exposure HDR workloads and HDR-FLIP/JOD pass/fail cutoffs because no universal cross-vendor numeric threshold is mandated by W3C, WebGPU CTS, DirectX, Unity, or NVIDIA.
