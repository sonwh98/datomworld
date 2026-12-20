Completed-GMT: 2026-12-20 09:42:00 GMT
Completed-Local: 2026-12-20 16:42:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# HDR Tier-3 and Post-Tonemap Comparison: Calibration Pre-Research

## Q1 — Bloom & Multipass HDR Effect Comparison and Error Propagation

### Industry & Engine Tolerance Practice
- **Film / VFX QC (`OpenImageIO` / `oiiotool`):** Floating-point EXR comparisons pair per-pixel thresholds with an outlier-fraction gate rather than a single global MSE. `oiiotool --diff` exposes `--fail`, `--failpercent`, `--hardfail`, and `--warn` (official example: `--fail 0.004 -failpercent 1 --hardfail 0.008`; common VFX tuning: `--fail 0.01 --warn 0.001`) ([oiiotool documentation](https://openimageio.readthedocs.io/en/stable/oiiotool.html), [vfx-oiio](https://sokolinski.com/skille/en/s/vfx-oiio-928963)).
- **Game-Engine Bloom Pipelines:**
  - **Mip-chain downsample/upsample (Jimenez, *Call of Duty: Advanced Warfare*, 2014):** Progressive downsample with Karis-average firefly weighting ($w_i = \frac{1}{1 + L_i}$) on the first downsample + tent upsample, commonly thresholdless with a small global blend factor (3–8%) ([GameDev Superpowers — HDR Bloom](https://gamedevsuperpowers.com/lessons/hdr-bloom/)).
  - **Unreal Engine:** Post Process Volume Bloom supports *Standard* (6-level mip chain; default `Threshold = 1`, `-1` disables threshold) and *Convolution*; since UE 5.1, local exposure is applied during bloom calculation ([UE 5.1 Release Notes](https://dev.epicgames.com/documentation/unreal-engine/unreal-engine-5.1-release-notes?application_version=5.1&rj7vWfcmnPDT3=1jBnVylU), [GameDev Superpowers](https://gamedevsuperpowers.com/lessons/hdr-bloom/)).
  - **Unity:** Bloom exposes `Threshold` ($T$), `Soft Knee` ($s \in [0, 1]$), `Radius`, and `Anti Flicker`, with standard soft-knee prefilter:
    $$b = \max(C_r, C_g, C_b), \quad k = T \cdot s, \quad \text{soft} = \frac{\operatorname{clamp}(b - T + k,\; 0,\; 2k)^2}{4k + 10^{-5}}, \quad C' = C \cdot \frac{\max(\text{soft},\; b - T)}{\max(b,\; 10^{-5})}$$
    ([Unity Bloom Manual](https://docs.unity3d.com/560/Documentation/Manual/PostProcessing-Bloom.html), [Catlike Coding — Bloom](https://catlikecoding.com/unity/tutorials/advanced-rendering/bloom/), [LIGHT11 — Soft Knee](https://light11.hatenadiary.com/entry/2018/02/15/011155)).
  - **Kawase (2003) & Dual Kawase (Bjørge, SIGGRAPH 2015):** Multi-pass bilinear-tap downsample/upsample pyramids widely used for bandwidth-efficient real-time bloom ([Bjørge SIGGRAPH 2015 slides](https://www.froyok.fr/blog/2024-01-breakdown-syndicate/resources/presentations/siggraph2015-mmg-marius-slides.pdf), [FrostKiwi — Dual Kawase Blur](https://blog.frost.kiwi/dual-kawase/)).

### Separability & fp16 Error Composition ($N$ Passes)
For IEEE 754 `binary16` (10-bit explicit mantissa), unit roundoff is $u = 2^{-11} \approx 4.88 \times 10^{-4}$ and machine epsilon is $\varepsilon = 2^{-10} \approx 9.77 \times 10^{-4}$.

| Pass Class | Operator Property | Worst-Case Composed Bound ($L_\infty$ / $L_1$) | Uncorrelated Statistical Behavior (RMS) |
| :--- | :--- | :--- | :--- |
| **Linear normalized positive-weight** (separable Gaussian, Kawase, Dual-Kawase, Jimenez tent upsample) | $w_i \ge 0,\; \sum w_i = 1 \implies \|K\|_1 = \|K\|_\infty = 1$ (non-expansive) | Additive error $\delta_{\text{pass}}$ compounds at most linearly: $\le N \cdot \delta_{\text{pass}}$. Relative error $\rho$ compounds as $(1+\rho)^N - 1 \approx N\rho$. | Zero-mean fp16 rounding variance grows at most as $\propto \sqrt{N}\,\sigma_{\text{pass}}$, and is **strictly attenuated** spatially by each smoothing pass ($\sum_i w_i^2 < 1$ contracts uncorrelated pixel noise). |
| **Karis average** (Jimenez firefly suppression) | $w(x) = \frac{1}{1 + L(x)}$ ($C^\infty$ for $L \ge 0$) | Smooth and strictly compressive for bright highlights ($L \gg 1$); suppresses single-pixel fp16 spikes rather than amplifying them. | Bounded; reduces variance of extreme outliers across the mip chain. |
| **Hard bright-pass threshold** | $C \cdot \mathbb{1}[b > T]$ (discontinuous at $b = T$) | Lipschitz constant $L = \infty$ at $b = T$. A $1\text{-ULP}$ fp16 perturbation ($\approx 9.77\times 10^{-4} T$) flipping $b$ across $T$ produces a local step error of size **$T$**. | Not captured by RMS; creates sparse high-magnitude outlier clusters that break tight `max_abs` and 32×32 tile-max gates. |
| **Soft-knee prefilter** | $C^1$ ramp over $[T-k, T+k]$ (hard knee is $C^0$ kink at $T$) | Local derivative scales inversely with knee width $k$: narrower $k$ amplifies sensitivity near $T$. | Outliers concentrate along the iso-luminance band $b \in [T-k, T+k]$; subsequent blur passes dilute peak magnitude while widening the spatial footprint across adjacent 32×32 tiles. |

**Separability conclusion:** Tier-2-class per-pass bounds compose predictably **only** across linear non-expansive passes and smooth Karis weights. Any bright-pass threshold breaks naive $N$-pass composition along the $b \approx T$ contour and requires either thresholdless reference paths or explicit threshold-band handling.

## Q2 — Tone-Map Operator Comparison (Binary64 Oracle Suitability & Input Scale)

| Operator | Exact Binary64 Oracle? | Primary / Reference Source | Input Color Space & Scale Assumption | Notes / Gotchas |
| :--- | :--- | :--- | :--- | :--- |
| **ACES 2.0 Output Transform** | **Yes** (reference = OCIO / `aces-core`, complex JMh pipeline) | Released Apr 4, 2025; `aces-aswf/aces-core` relicensed Apache 2.0 Sep 26, 2025. OCIO 2.4.2 removed "Preview"; OCIO 2.5.0 (Sep 2025) & `OpenColorIO-Config-ACES` v3.0.0/v4.0.0 bundle built-in ACES 2.0 configs ([OCIO Releases](https://github.com/AcademySoftwareFoundation/OpenColorIO/releases), [Config-ACES Releases](https://github.com/AcademySoftwareFoundation/OpenColorIO-Config-ACES/releases), [ACES Licensing](https://community.acescentral.com/t/licensing-and-patent-questions-about-aces-1-3-and-2-0/6053)). | Scene-linear `ACES2065-1` (AP0) for built-in OCIO view transforms; 18% middle gray = `0.18`; explicit display targets (`SDR-100nit`, `HDR-300/500/1000/2000/4000nit`, P3-D65 / Rec.2020) ([OCIO 2.4 Docs](https://opencolorio.readthedocs.io/en/latest/releases/ocio_2_4.html), [Radiance HDR Docs](https://www.fxtdstudios.com/comfyu-radiance-docs/radiance-docs-nodes-hdr.html)). | ACES Central notes OCIO is the de facto VFX reference to match ([ACES 2.0 Implementation](https://community.acescentral.com/t/aces-2-0-implementation/5677)). Track open 2026 `aces-core` edge-case bugs (`#166` NaN at `limit_J_max`, `#168` upper-hull gamma lookup, `#169` discontinuity in `remap_M`, [aces-dev issues](https://github.com/ampas/aces-dev/issues)). |
| **ACES 1.3 (RRT+ODT)** | **Yes** (reference = OCIO `aces-v1.3` config) | `OpenColorIO-Config-ACES` v2.1.0–v2.2.0 (`studio-config-v2.2.0_aces-v1.3_ocio-v2.4`) ([OCIO 2.4 Docs](https://opencolorio.readthedocs.io/en/latest/releases/ocio_2_4.html)). | Scene-linear AP0 (`ACES2065-1`) / AP1 (`ACEScg`), 18% middle gray = `0.18` ([Prolost — ACES](https://prolost.com/blog/aces)). | Pre-Sep 2025 ACES 1.3 code remains under the legacy ACES license ([ACES Licensing](https://community.acescentral.com/t/licensing-and-patent-questions-about-aces-1-3-and-2-0/6053)). |
| **Narkowicz ACES Fit (2016)** | Closed-form rational, **approximation only** | $f(x)=\operatorname{sat}\!\left(\frac{x(2.51x+0.03)}{x(2.43x+0.59)+0.14}\right)$ ([Narkowicz blog](https://knarkowicz.wordpress.com/2016/01/06/aces-filmic-tone-mapping-curve/)). | Linear sRGB/Rec.709, per-channel; author explicitly notes multiplying input by **`0.6`** to match original ACES. | Omits AP1 gamut mapping and HDR ODTs; inaccurate at extreme ends. |
| **Stephen Hill ACES Fit** | Closed-form matrix + rational, **approximation only** | `ACESInputMat` → `RRTAndODTFit` → `ACESOutputMat` → `saturate` ([TheRealMJP/BakingLab `ACES.hlsl`](https://github.com/TheRealMJP/BakingLab/blob/master/BakingLab/ACES.hlsl)). | Scene-linear sRGB/Rec.709 transformed via D65→D60→AP1→RRT_SAT; clamped `[0, 1]`. | Better SDR sRGB match to ACES 1.x than Narkowicz; does not model HDR peak-nits ODTs. |
| **Reinhard (2002)** | **Yes** (exact closed-form in binary64) | Simple: $\frac{L}{1+L}$; Extended white-point: $\frac{L(1 + L / L_{\text{white}}^2)}{1+L}$ ([OxideAV image-filter](https://github.com/OxideAV/oxideav-image-filter)). | Scene-linear relative luminance (normalized `1.0` = white or exposure-scaled). | Must pin **luminance vs. per-channel** and $L_{\text{white}}$; lacks wide-gamut/HDR display appearance modeling. |
| **Hable / Uncharted 2** | **Yes** (exact closed-form polynomial, parameterized) | $f(x)=\frac{x(Ax+CB)+DE}{x(Ax+B)+DF}-\frac{E}{F}$, normalized by $f(W)$; canonical constants $A{=}0.15, B{=}0.50, C{=}0.10, D{=}0.20, E{=}0.02, F{=}0.30, W{=}11.2$ ([Filmic Worlds](https://filmicworlds.com/blog/filmic-tonemapping-operators/)). | Scene-linear RGB, typically pre-multiplied by an unstandardized exposure bias. | Approximation family with per-engine tweaks; hard to control curve shape analytically ([SIGGRAPH 2025 PDI slides](https://blog.selfshadow.com/publications/s2025-shading-course/pdi/s2025_pbs_pdi_slides.pdf)). |
| **AgX** | **No single short closed-form**; requires pinned OCIO config + LUTs | Troy Sobotka (`AgX-S2O3`), Blender 4.x (Eary Chow), `google/filament` (`ToneMapper.cpp`) ([iolite discussion](https://github.com/MissingDeadlines/iolite/discussions/12), [Filament `ToneMapper.cpp`](https://github.com/google/filament/blob/main/filament/src/ToneMapper.cpp), [Three.js Tone Mapping Overview](https://discourse.threejs.org/t/tone-mapping-overview/75204)). | Scene-linear BT.709/Rec.709 in Blender default OCIO config, log2 open-domain encoding + inset/outset + LUT. | Multiple incompatible "minimal AgX" shader fits exist; only reproducible as an oracle when pinned to exact OCIO config commit + LUT hashes. |

*(For neutral SDR product rendering without filmic look shifts, Khronos PBR Neutral is an additional closed-form candidate; [Three.js Overview](https://discourse.threejs.org/t/tone-mapping-overview/75204).)*

## Q3 — Exposure / Peak-Nits Pinning Practice & NVIDIA HDR-FLIP

- **Standardized Anchors:**
  - **ITU-R BT.2408-9 (03/2026):** Nominal HDR diffuse/graphics white = **203 cd/m²** (58.1% PQ, 10-bit video-range code `573`; 75% HLG), 18% grey card = **26 cd/m²** (38% PQ/HLG), and SDR 100-nit scaling maps $\text{HDR} = \text{SDR} \times 2.03$ ([CineMath HDR Guide, Dec 2026](https://www.cinemath.app/guides/formats/hdr)).
  - **ICC.1 Amendment: HDR Profiles (Dec 2026) & ISO 22028-5:** When mastering display metadata (MDCV) is absent, defaults are **reference white = 203 cd/m²** and **peak luminance = 1000 cd/m²** (75.2% PQ, 10-bit video-range code `723`, providing 2.3 stops of highlight headroom above diffuse white) ([ICC.1 HDR Amendment PDF](https://media.color.org/ICC.1_amendment_HDR_Profiles.pdf)). Note that 203 nits is a deterministic broadcast/graphics anchor rather than a universal cinema creative target ([Daejeon Chronicles](https://daejeonchronicles.com/2021/02/13/hdr-reference-white/)).
- **NVIDIA HDR-FLIP (`NVlabs/flip`, Andersson et al. 2021):**
  - **Required inputs & defaults:** Linear nonnegative RGB reference and test images (`width × height × 3`), `ppd = 67.02` (or viewing distance + monitor width/resolution), `tonemapper = "aces"` (also supports `"hable"`, `"reinhard"`), plus exposure range `startExposure` (`cstart`), `stopExposure` (`cstop`), and `numExposures` (auto-computed from the reference HDR image when omitted) ([FLIP.h](https://github.com/NVlabs/flip/blob/main/src/cpp/FLIP.h), [NVlabs/flip C++ README](https://github.com/NVlabs/flip/blob/main/src/cpp/README.md), [oiiotool docs](https://openimageio.readthedocs.io/en/stable/oiiotool.html), [FlipBinding.CSharp](https://www.nuget.org/packages/FlipBinding.CSharp)).
  - **Algorithm & threshold portability:** HDR-FLIP multiplies both images by $2^c$ across $[c_{\text{start}}, c_{\text{stop}}]$, tone-maps each exposure, computes LDR-FLIP per exposure, and takes the **per-pixel maximum** across all exposures (emitting an `exposure_map` showing which exposure triggered the max). As Andersson et al. explicitly state, *"errors in HDR images that are visible using a certain exposure compensation value may be invisible at another exposure compensation value, and vice versa,"* and manually pinning `cstart`/`cstop` eliminates unnecessary calculations and error indications ([Andersson et al., Ray Tracing Gems II Ch. 19](https://www.researchgate.net/publication/354064991_Visualizing_and_Communicating_Errors_in_Rendered_Images)). Consequently, **HDR-FLIP error thresholds are NOT portable across different exposure ranges or auto-exposure shifts**: widening $[c_{\text{start}}, c_{\text{stop}}]$ monotonically increases or maintains the per-pixel max FLIP score, so any regression gate must pin explicit `(cstart, cstop, numExposures, tonemapper, ppd)` per fixture.

## Q4 — JOD / ColorVideoVDP (`pycvvdp`): CI-Gated vs. Advisory-Only

- **Model & JOD Scale:** Mantiuk et al., *ColorVideoVDP: A visual difference predictor for image, video and display distortions* (ACM TOG / SIGGRAPH 2024, Art. 129; [PDF](https://www.cl.cam.ac.uk/~rkm38/pdfs/mantiuk2024_ColorVideoVDP.pdf), [arXiv HTML v2](https://arxiv.org/html/2401.11485v2), [GitHub](https://github.com/gfxdisp/colorvideovdp)). `10.0 JOD` = identical; **1.0 JOD drop ≈ 75% of observers noticing a difference** ([HDR-VDP-3](https://www.researchgate.net/publication/370295932_HDR-VDP-3_A_multi-metric_for_predicting_image_differences_quality_and_contrast_distortions_in_high_dynamic_range_and_regular_content)).
- **Display-model footgun:** Passing linear HDR images normalized to max `1.0` without `--display standard_hdr_linear` makes `pycvvdp` assume a **1-nit peak** and emit invalid JOD scores ([GitHub README](https://github.com/gfxdisp/colorvideovdp)).
- **Runtime, dependencies & determinism:** Requires **PyTorch**, `ffmpeg`, and `freeimage` (CUDA or macOS MPS with `torch>=2.1.0`); CPU mode is explicitly documented as slow ([GitHub README](https://github.com/gfxdisp/colorvideovdp), [`run_cvvdp.py`](https://github.com/gfxdisp/ColorVideoVDP/blob/main/pycvvdp/run_cvvdp.py)). Release notes previously documented a GPU-memory batch-size discrepancy affecting predictions.
- **Active 2024–2026 calibration churn:** `v0.4.0` (recalibration), `v0.4.3` (base-band heatmap weights), `v0.5.0` (ML saliency/transformer variants), `v0.5.6`–`v0.5.7` (Jun–Aug 2026: Apple Silicon MPS default, YUV/422 & symmetric temp padding fixes), and `dev_0_6_0` (Oct–Dec 2026: **Laplacian pyramid symmetric padding bug fix, `max_bands` fix, updated band peak frequencies**) ([GitHub Activity](https://github.com/gfxdisp/ColorVideoVDP/activity)).
- **Verdict:** **Advisory-only diagnostic.** Heavy PyTorch/CUDA/MPS dependencies, slow CPU runtime, backend nondeterminism, and active 2026 pyramid/calibration changes make `pycvvdp` unsuitable as a hard cross-host CI gate. Always pin container/wheel versions and log the full reproducibility string (e.g., `"ColorVideoVDP v0.5.7, 75.4 [pix/deg], ..."`).

## RECOMMENDED CALIBRATION PLAN (Design-Doc Ready)

```text
=== HDR TIER-3 & POST-TONEMAP CALIBRATION PACKAGE ===
1. TIER-3 COMPARISON PIPELINE (Multipass HDR / Bloom / Thresholds)
   - Dual-stage gate:
       (a) Per-pass isolation: Gate each linear pass (separable Gaussian, Kawase /
           Dual-Kawase, Jimenez downsample/upsample) at Tier-2 fp16 bounds
           (abs + rel + outlier_fraction + 32x32 tile cap). Composed linear error
           is bounded by <= N * delta_pass worst-case and ~sqrt(N) attenuated RMS.
       (b) Threshold / prefilter isolation:
           * Primary deterministic Tier-3 bloom probe: thresholdless Jimenez
             mip-chain + Karis average (smooth, compressive, firefly-safe).
           * Thresholded / soft-knee probes: partition pixels into away-from-
             threshold (|b - T| > delta_band -> Tier-2 bounds) vs. threshold band
             (|b - T| <= delta_band, 2-4 fp16 ULPs around T -> bounded outlier
             fraction + dilated-band tile cap). Never use unmasked max_abs across
             a hard binary threshold b > T.
       (c) Composed-frame gate: Compare final scene-linear composite against
           binary64/fp32 oracle with calibrated N-pass budget + 1-px emitter
           sub-pixel translation firefly test.

2. POST-TONEMAP PIN PACKAGE
   - Primary canonical oracle: ACES 2.0 Output Transform pinned to an exact
     OpenColorIO release (v2.5.0+) + built-in config
     (`studio-config-v4.0.0_aces-v2.0_ocio-v2.5` or `cg-config-v4.0.0_aces-v2.0_ocio-v2.5`),
     evaluated in CPU reference mode (`OPTIMIZATION_NONE`) as binary64/fp32 oracle.
     Track `aces-core` issues #166/#168/#169 via pinned OCIO patch level.
   - Secondary closed-form shader unit oracle (optional, zero-LUT):
     Stephen Hill ACES fit (SDR sRGB only) or Reinhard Extended (pinned luminance
     mode + fixed L_white) — explicitly labeled approximation/baseline, not canonical ACES.
     Do NOT pin AgX without committing exact OCIO config commit + LUT binary hashes.
   - Pinned exposure & display constants:
     * Working scene-linear scale: 18% middle gray = 0.18 (ACES 2.0 / BT.2408).
     * Nominal HDR diffuse white: 203 cd/m^2 (ITU-R BT.2408-9).
     * Default HDR peak target (no MDCV): 1000 cd/m^2 (ICC.1 HDR Dec 2026 / ISO 22028-5),
       Rec.2020/P3-D65 PQ; SDR target: `SDR-100nit-REC709_2.0`.
   - Advisory perceptual companions (non-blocking):
     * HDR-FLIP with explicit per-fixture `(cstart, cstop, numExposures, tonemapper="aces", ppd=67.02)`.
     * ColorVideoVDP (`pycvvdp` pinned version, `--display standard_hdr_linear`, full
       reproducibility string logged).

3. REQUIRED CALIBRATION EXPERIMENTS (Before Pinning Numeric Bounds)
   - Exp 1 (Linear N-pass sweep): Measure max_abs, max_rel, p99.9, and 32x32 tile
     error for N in {4, 6, 8, 10} mip levels (fp16 vs fp32 vs binary64) on smooth
     ramps, high-contrast edges, and 1-px emitters (L = 10^2, 10^3, 10^4) across
     all target GPU hosts (Metal, Vulkan, D3D12, Chrome/Dawn, software reference).
   - Exp 2 (Threshold-band sensitivity sweep): Evaluate ramps straddling
     T in {0.5, 1.0, 2.0} with soft knee s in {0.0, 0.25, 0.5, 1.0} to measure
     empirical boundary-band outlier counts and post-blur tile footprint growth.
   - Exp 3 (ACES 2.0 OCIO vs. GPU shader parity): Diff OCIO CPU `OPTIMIZATION_NONE`
     against GPU shader backends (fp32 and fp16) across neutral ramps, saturated
     out-of-gamut primaries, and `limit_J_max` corner inputs to confirm zero NaNs
     and derive post-tonemap abs/rel/tile bounds.
   - Exp 4 (Perceptual correlation baseline): Run pinned HDR-FLIP and `pycvvdp`
     over the Exp 1-3 corpus to map numeric fp16 deltas to JOD / FLIP scores and
     set advisory warning bands.
```

## Unverified / Gaps

- Internal golden-image numeric tolerance constants for Frostbite, Filament CI, and Dawn/wgpu CTS bloom tests, as well as `exrdiff` default CLI thresholds, were not published in retrieved sources.
- Exact `Andersson et al. HPG 2021` automatic `cstart`/`cstop` quantile equation and default `numExposures` formula inside `NVlabs/flip` could not be browsed directly (GitHub raw fetch blocked by policy), though `FLIP.h` parameter defaults and the Ray Tracing Gems II Ch. 19 exposure-portability mechanics were verified.
- Exact `pycvvdp` wall-clock ms/frame and VRAM footprints across CPU vs. CUDA vs. MPS were not present in retrieved documentation.

---
Tier 3 / post-tonemap: **pinnable-with** Exp 1 (N-pass fp16 mip-chain sweep across target GPUs), Exp 2 (bright-pass threshold/soft-knee band sweep), Exp 3 (ACES 2.0 OCIO `v2.5.0+` CPU oracle vs. GPU shader parity), and Exp 4 (exposure-pinned HDR-FLIP / `pycvvdp` advisory correlation).
Tier 3 / post-tonemap: **not-pinnable-without** empirical cross-host fp16 multipass divergence measurements across Metal/Vulkan/D3D12/Chrome (linear attenuation vs. threshold-contour outlier footprint), because no universal cross-vendor numeric bloom or post-tonemap tolerance table is published by W3C, WebGPU CTS, OCIO, or NVIDIA.
Tier 3 / post-tonemap: **not-pinnable-without** pinning an exact OCIO + ACES 2.0 config version and explicit HDR-FLIP `(cstart, cstop, numExposures)` constants, because auto-exposure shifts invalidate FLIP threshold portability and `pycvvdp` (`v0.5.7`/`0.6.0`) remains an advisory-only diagnostic under active pyramid/calibration churn.
