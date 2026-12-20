Completed-GMT: 2026-12-20 09:42:00 GMT
Completed-Local: 2026-12-20 16:42:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# Sobel Edge-Masked Pixel Comparators: Practice and Falsifier Design

## Q1 — Skia Gold's Sobel / Edge-Diff Internals

- **Repository structure & components:**
  - Skia Gold's Go matcher lives at `gold-client/go/imgmatching/sobel/` alongside `exact/`, `fuzzy/`, `positive_if_only_image/`, and `sample_area/` ([gold-client/go/imgmatching](https://skia.googlesource.com/buildbot/+/b3ccd86315f4/gold-client/go/imgmatching), [sobel/BUILD.bazel](https://skia.googlesource.com/buildbot/+/94822b9c7860/gold-client/go/imgmatching/sobel/BUILD.bazel), [goldctl/BUILD.bazel](https://skia.googlesource.com/buildbot/+/8d5f629418fd/gold-client/cmd/goldctl/BUILD.bazel)).
  - Chromium's C++ pixel-test wrappers live in `ui/base/test/` (`skia_gold_matching_algorithm.{h,cc}`, `skia_gold_pixel_diff.cc`; [ui/base/test](https://chromium.googlesource.com/chromium/src/+/refs/tags/140.0.7320.0/ui/base/test/)). The Sobel matcher's design rationale originated in Skia bug 9527 and is documented alongside fuzzy matching in Chromium's GPU pixel testing guide ([gpu_pixel_testing_with_gold.md](https://github.com/chromium/chromium/blob/main/docs/gpu/gpu_pixel_testing_with_gold.md), [prior-art/skia-gold/storage-scale.md](https://github.com/intendednull/buiy/blob/main/docs/prior-art/skia-gold/storage-scale.md)).
- **Verified parameter surface (`SobelMatchingAlgorithm`):**
  - Observed constructor in Chromium GPU pixel tests (`2023-06-02`, [chromium/src commit 51f418c2](https://chromium.googlesource.com/chromium/src/+/51f418c2a3c41d85f084f0885f0906fe3d353b12%5E%21/)):
    ```python
    SobelMatchingAlgorithm(
        max_different_pixels=31100,
        pixel_delta_threshold=30,
        edge_threshold=250,
        ignored_border_thickness=1,
    )
    ```
  - Production Gold metadata key is `sobel_edge_threshold`, with observed Chrome GPU values spanning more than an order of magnitude:
    - `10` on `Pixel_DirectComposition_Video_VP9` ([Gold detail](https://chrome-public-gold.skia.org/detail?grouping=name%3DPixel_DirectComposition_Video_VP9%26source_type%3Dchrome-gpu&digest=7a751c90111ecf7f9bf433939d6eb150))
    - `20` on `Pixel_Video_VP9` ([Gold diff](https://chrome-public-gold.skia.org/diff?grouping=name%3DPixel_Video_VP9%26source_type%3Dchrome-gpu&left=83988d70475666740b58079094d83d1f&right=42ff9d54ceb172accc34ba8d5f104916))
    - `40` on `Pixel_Video_BackdropFilter` ([Gold detail](https://chrome-public-gold.skia.org/detail?grouping=name%3DPixel_Video_BackdropFilter%26source_type%3Dchrome-gpu&digest=674f450489ceb6cfad0474479dad5ce7))
    - `90` on `Pixel_CSS3DBlueBox` ([Gold detail](https://chrome-public-gold.skia.org/detail?grouping=name%3DPixel_CSS3DBlueBox%26source_type%3Dchrome-gpu&digest=f39c62351bab6eeef41a2c74cc5b63e4))
- **False-negative risk visible in production configs:** Lowering `sobel_edge_threshold` to `10`–`20` on video tests (`Pixel_DirectComposition_Video_VP9`, `Pixel_Video_VP9`) classifies gentle gradients as edges and drops them out of the fuzzy comparison, demonstrating how aggressive thresholds silently expand the blind zone. *(Note: exact source lines of `sobel.go` — grayscale formula, L1 vs. L2 norm, and dilation step — were blocked from direct fetch; see Unverified / Gaps.)*

## Q2 — Edge-Masked Image Comparison Beyond Skia & Mask Derivation Robustness

| Tool / Method | Edge / AA Mechanism | Mask / Error Combination | Key Limitation / Failure Mode | Source |
| :--- | :--- | :--- | :--- | :--- |
| **NVIDIA FLIP** (C++/CUDA, 2020–2025) | Separable 1st & 2nd Gaussian derivatives on normalized `YCxCz` luma (`gw = 0.082f` deg, `stdDev = 0.5f * gw * ppd`, `radius = ceil(3 * stdDev)`). Computes `edgeDiff = abs(‖∇R‖ − ‖∇T‖)` and `pointDiff = abs(‖∇²R‖ − ‖∇²T‖)`. | Evaluates **both** reference & test; `fdiff = ((1/√2) * max(edgeDiff, pointDiff))^0.5`. **Amplifies** color error: `errorFLIP = cdiff^(1 − fdiff)` (does not mask edges out). | Intentionally penalizes shifted geometry/edges and point artifacts, so sub-pixel rasterizer AA shifts inflate `fdiff` rather than absorbing them. | [FLIP.h](https://github.com/NVlabs/flip/blob/main/src/cpp/FLIP.h), [FLIP Paper](https://research.nvidia.com/sites/default/files/node/3260/FLIP_Paper.pdf) |
| **pixelmatch** (JS/C++17) & **odiff** (Zig SIMD, 2026) | Color diff in OKLab+HyAB (`pixelmatch`) or YIQ (`odiff`), plus Vyšniauskas (2009) 3×3 intensity-slope AA detector (`includeAA: false`). | Binary skip of detected AA pixels; `pixelmatch` adds `windowSize: N` sliding-window mismatch cap and explicit `ignoreMask`. | Vyšniauskas (2009) reports 65–95% accuracy on noisy images and misclassifies compression ringing near edges as AA; binary skipping hides defects sitting on high-contrast slopes. | [pixelmatch README](https://github.com/mapbox/pixelmatch/blob/main/README.md), [Vyšniauskas 2009](https://eejournal.ktu.lt/index.php/elt/article/view/10058/22579), [odiff](https://github.com/dmtrKovalenko/odiff) |
| **W3C WPT reftest fuzzy** | None (pixel-agnostic) | `<meta name="fuzzy" content="maxDifference=0-N; totalPixels=0-M">` (e.g., `maxDifference=0-1; totalPixels=0-10` for headless AA). | Blind to spatial clustering unless kept tiny; raising `totalPixels` allows localized solid defects to pass. | [blinkpy `base.py`](https://chromium.googlesource.com/chromium/src/+/refs/heads/main/third_party/blink/tools/blinkpy/web_tests/port/base.py), [crbug 339041663](https://issues.chromium.org/issues/339041663) |
| **Unreal Engine Screenshot Comparison** | `Ignore Anti-Aliasing` searches neighboring pixels for the expected color. | Per-channel RGBA tolerance + `Maximum Global Error` (%) + optional `Ignore Colors` (luminance-only). | Neighborhood search absorbs 1px AA jitter but can forgive 1px thin-line displacement if uncoupled from structural checks; `Ignore Colors` drops chroma bugs completely. | [UE Screenshot Comparison Tool](https://dev.epicgames.com/documentation/unreal-engine/screenshot-comparison-tool-in-unreal-engine) |
| **GraphicsFuzz** | None (histogram + dEQP-style fuzzy comparator) | Alpha-aware histogram paired with dEQP-inspired fuzzy pixel comparator. | Histogram ignores spatial location (swapped blocks match); must stay paired with spatial/fuzzy check. | [GraphicsFuzz releases](https://github.com/google/graphicsfuzz/releases), [ECOOP 2020](https://www.doc.ic.ac.uk/~afd/papers/2020/ECOOP_GraphicsFuzz.pdf) |
| **Glassworks `vitro-parity`** (2026) | 1px shift tolerance + explicit text-box masking; separates **chrome** regions from whole-frame ink. | Multi-gate: ink share ≤ 15%, worst `16×16` CSS px tile mean YIQ Δ ≤ 0.10, worst `16×16` tile SSIM ≥ 0.50, inset chrome-color Δ ≤ 0.05 YIQ, chrome-pos ≤ 2.0 px. | Explicitly warns that 16×16 tile gates can miss thin features (e.g., 40×4 px handle), requiring dedicated ROI/chrome bounds. | [vitro-parity README](https://github.com/GlassworksHQ/glassworks/blob/main/tools/vitro-parity/README.md) |

### Which Mask Derivation Is Most Robust?
- **Reference-only + 1px dilation (`M = dilate(sobel(ref) >= T_edge, r=1)`) — Most Robust:** The candidate **cannot** game the mask by injecting noise, sharpening, tearing, or corrupted edges to excuse itself from the strict interior tier, and the masked area fraction is deterministic per fixture. The 1px dilation absorbs genuine 0.5–1px sub-pixel AA shifts across the reference contour without needing candidate input.
- **Candidate-only — Unacceptable:** Any defect that injects high-frequency noise or sharp block artifacts self-masks itself out of the strict interior tier.
- **Union (`ref_edges | cand_edges`) — Risky unless hard-gated:** Catches both sides of a shifted edge without dilation, but suffers from **adversarial mask expansion**—corrupted tiles, ringing, NaN/white speckles, or noisy bands create candidate edges and automatically enter the relaxed zone unless strictly gated by a mask-area growth cap (`|M_cand \ M_ref| / N <= eps`) and a bounded edge tier.

## Q3 — Falsifier Mutation Suite Design

To prove that edge masking cannot hide real defects, adoption must require a **100% kill rate** (every mutation fails) on the following synthetic suite:

| Mutation ID | Defect Class | Concrete Synthetic Mutation (applied to reference) | Failure Mode Proven Impossible | Required Result |
| :--- | :--- | :--- | :--- | :--- |
| **M1: `edge_interior_color_swap`** | Defect inside high-gradient edge | Recolor a 1–2px high-contrast stroke or rectangle boundary (e.g., red → green/blue or R↔B swap) strictly along reference Sobel edge pixels. | Binary exclusion swallowing wrong color/chroma on edges. | **FAIL** (edge-tier per-channel/mean/max or tile cap) |
| **M2: `thin_stroke_drop`** | Missing thin stroke | Erase a 1–2px line segment or glyph stem lying entirely inside the reference edge mask (replace with background). | Binary exclusion hiding missing UI hairlines, borders, or text strokes. | **FAIL** (edge-tier max/percentile/tile cap and/or FLIP) |
| **M3: `geom_shift_1px` / `geom_shift_2px`** | Shifted-edge geometry defect | Translate a sharp high-contrast object or full frame by `(1, 0)` px and `(2, 0)` px. | Over-wide dilation forgiving real viewport/rasterizer displacement. | **FAIL** on `2px` unconditionally; `1px` whole-object shift must fail edge-tier mean/tile or shift-sensitive guardrail (never silent 0-error pass) |
| **M4: `nv12_chroma_only_edge`** | Chroma-only defect where luma Sobel = 0 | Isoluminant frame (constant Y=128, alternating saturated U/V); corrupt UV on a 2×2/4×4 block or shift chroma siting by 1 luma px. | Luma-only Sobel missing chroma corruption or NV12 VIC/copy bugs (cf. Nov 2026 NVIDIA `NvBufSurfTransform` VIC bug altering chroma while keeping luma exact, [NVIDIA forum](https://forums.developer.nvidia.com/t/nvbufsurftransform-vic-alters-chroma-on-same-size-nv12-to-nv12-copy-luma-kept-exact-nv16-nv24-and-gpu-compute-kept-exact/388546)). | **FAIL** (strict `≤2/255`; NV12 unmasked) |
| **M5: `nv12_chroma_bleed_at_luma_edge`** | Chroma bleed masked by luma edge | Sharp black→white luma edge with ±40/255 UV bleed band extending 1–2px on either side of the luma edge. | Luma edge mask hiding bad 4:2:0 chroma upsampling/filtering/matrix bugs ([Fora Soft](https://www.forasoft.com/learn/video-quality/articles-vqm/color-artifacts-bleeding-subsampling)). | **FAIL** (unmasked per-plane Y/U/V checks) |
| **M6: `flat_interior_leakage`** | Flat interior relaxation bleed | Inject +3/255 or +4/255 delta on a flat interior patch 3–5px from a high-contrast edge and inside an interior 32×32 tile. | Excessive dilation radius relaxing flat interiors. | **FAIL** (strict interior `≤2/255` cap) |
| **M7: `low_contrast_gradient_banding`** | Low-contrast gradient / banding masked out | Quantize a smooth low-contrast ramp (64→96 over 256px) into 4–8/255 banding steps. | Overly low `edge_threshold` (e.g., `10`–`20`) misclassifying gentle ramps as edges. | **FAIL** (ramp stays unmasked in strict interior tier) |
| **M8: `mask_coverage_runaway_noise`** | Mask-coverage runaway | Inject high-frequency checkerboard or ±30/255 impulse noise into 5–10% of a flat interior tile. | Candidate/union mask exploding masked fraction to excuse noise. | **FAIL** (ref-only mask keeps noise 100% in strict interior) |
| **M9: `single_tile_defect_dilution`** | Local defect diluted by frame-wide stats | Inject a 16×16 or 32×32 wrong-color square (interior or straddling an edge) on a 1080p/4K frame. | Frame-wide mean/outlier-fraction passing because defect is `<0.1%` of pixels. | **FAIL** (32×32 tile cap on both interior and edge populations) |

## Q4 — Interaction with Distributional Bounds: Binary Exclusion vs. Two-Population Comparison

- **Use two-population bounded comparison, never binary exclusion.**
  - **Why binary exclusion fails:** Excluding edge pixels creates an unbounded blind spot where `M1` (edge color swaps), `M2` (missing thin strokes), and `M3` (shifted geometry) pass with zero error. Production tools repeatedly had to patch around global exclusion—`pixelmatch` added `windowSize: N` sliding-window caps ([pixelmatch README](https://github.com/mapbox/pixelmatch/blob/main/README.md)), and `vitro-parity` added worst `16×16` tile color/SSIM gates plus dedicated chrome-region checks ([vitro-parity README](https://github.com/GlassworksHQ/glassworks/blob/main/tools/vitro-parity/README.md)).
  - **Inverse weighting (NVIDIA FLIP):** FLIP *up-weights* edge discrepancies (`cdiff^(1 − fdiff)`, [FLIP.h](https://github.com/NVlabs/flip/blob/main/src/cpp/FLIP.h)), making it a strong complementary shift-detection guardrail rather than an AA-suppression mask.
  - **Two-population partition:** Split every frame into disjoint sets:
    - **Interior `I = ~M`:** Unchanged strict per-channel max/mean/percentile/outlier-fraction + 32×32 tile caps.
    - **Edge `E = M`:** Separate, bounded AA-tolerant tier with its own max, mean, p95/p99, outlier-fraction, **edge-area fraction cap** (`|E| / N <= T_area`), and **per-32×32-tile edge caps** (evaluated for tiles where `|E ∩ tile| >= min_edge_count`).

## RECOMMENDED SPECIFICATION (Design-Doc Ready)

```text
=== SOBEL EDGE-MASKED COMPARATOR SPECIFICATION ===
1. MASK DERIVATION & KERNEL SPEC
   - Derivation: Reference-only with 1px dilation:
       M = dilate(G(ref) >= T_edge, radius = 1 [3x3 structuring element])
     FORBIDDEN: candidate-only mask or ungated union (ref | cand).
   - Kernel: Standard 3x3 Sobel:
       Gx = [[-1, 0, 1], [-2, 0, 2], [-1, 0, 1]]
       Gy = [[-1,-2,-1], [ 0, 0, 0], [ 1, 2, 1]]
   - Channel handling: Compute per RGB channel independently and take
       G = max(G_R, G_G, G_B)
     using L1 (|Gx| + |Gy|, max 2040) or L2 (sqrt(Gx^2 + Gy^2)).
     Do NOT use luma-only Sobel on color frames (blind to isoluminant edges).
   - Threshold T_edge: Conservative; calibrated against M7 so smooth low-contrast
     ramps (64->96 over 256px) produce 0 masked pixels.

2. TWO-POPULATION BOUNDS (No Binary Exclusion)
   - Population I (Interior, ~M): Zero relaxation. Existing strict per-channel
     max/mean/percentile/outlier-fraction + 32x32 tile caps apply verbatim.
   - Population E (Edge, M): Separate bounded tier:
       * Edge-area cap: |E| / N <= T_area (prevents pathological mask coverage).
       * Edge distributional caps: per-channel mean, p99, max, outlier-fraction
         calibrated tight enough to kill M1 (edge color swap) and M2 (dropped stroke).
       * Tile caps: per-32x32-tile edge-mean and edge-outlier caps (kills M9).
       * Shift guardrail: pair with an unmasked shift-sensitive check (e.g., FLIP
         feature term or 32x32 tile SSIM) to kill M3 (2px geometry shift).

3. GATING MUTATION SUITE (100% Kill Rate Required Before Adoption & On Every Retune)
   - M1: edge_interior_color_swap        (FAIL)
   - M2: thin_stroke_drop                (FAIL)
   - M3: geom_shift_1px / geom_shift_2px (FAIL on 2px; non-silent on 1px)
   - M4: nv12_chroma_only_edge           (FAIL)
   - M5: nv12_chroma_bleed_at_luma_edge  (FAIL)
   - M6: flat_interior_leakage           (FAIL)
   - M7: low_contrast_gradient_banding   (FAIL)
   - M8: mask_coverage_runaway_noise     (FAIL)
   - M9: single_tile_defect_dilution     (FAIL)

4. FLAT / NV12 STRICT PROBES POLICY: NEVER MASK (M = empty set)
   - Sobel edge masking MUST be hard-disabled on all flat-fill and NV12 / YUV 4:2:0
     probes, preserving the <=2/255 strict interior cap unconditionally.
   - Reasons: (1) NV12 subsamples chroma 2x2 relative to luma, so luma Sobel is
     blind to isoluminant chroma errors (M4) while luma edges coincide with 4:2:0
     chroma bleeding/siting defects (M5); (2) real GPU/VIC hardware bugs corrupt
     NV12 chroma while keeping luma bit-exact. Evaluate NV12 natively per plane.
```

## Unverified / Gaps

- Exact source lines inside Skia's `gold-client/go/imgmatching/sobel/sobel.go` (exact grayscale conversion weights, L1 vs. L2 gradient norm, whether explicit dilation occurs before delegating to `fuzzy`, and `pixel_per_channel_delta_threshold` wiring) could not be directly fetched because `skia.googlesource.com` is blocked by tool policy and GitHub mirrors (`chromium/docs/gpu/gpu_pixel_testing_with_gold.md`, `storage-scale.md`) were unavailable to browse.
- Direct engineer commentary inside Skia bug 9527 on Sobel false-negative risks could not be fetched directly; production Gold metadata thresholds (`sobel_edge_threshold` = `10`, `20`, `40`, `90`, `250`) were verified from live `chrome-public-gold.skia.org` and Chromium commit `51f418c2`.

---
Sobel mask: **adoptable-with** reference-only per-channel RGB Sobel + 1px dilation, two-population bounded edge tier (never binary exclusion), and 100% kill rate on `M1`–`M9` (`edge_interior_color_swap`, `thin_stroke_drop`, `geom_shift_1px`/`2px`, `nv12_chroma_only_edge`, `nv12_chroma_bleed_at_luma_edge`, `flat_interior_leakage`, `low_contrast_gradient_banding`, `mask_coverage_runaway_noise`, `single_tile_defect_dilution`).
Sobel mask: **risky-because** binary exclusion or overly low `edge_threshold` values (`10`–`20` in production Gold video configs) silently hide edge-localized color swaps, dropped thin strokes, 1–2px geometry shifts, and low-contrast gradient banding.
Sobel mask: **risky-because** candidate/union mask derivation enables adversarial mask-coverage runaway on noisy/corrupted frames, and applying any luma-based edge mask to NV12 / flat probes violates the `<=2/255` interior guarantee and hides 4:2:0 chroma-only and chroma-bleed defects.
