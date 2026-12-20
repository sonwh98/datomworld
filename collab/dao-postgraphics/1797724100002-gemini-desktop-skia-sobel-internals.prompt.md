# Gemini Desktop brief — Skia Gold's sobel.go internals: the exact algorithm (web-grounded, cite sources)

Context: a cross-host GPU parity comparator is designing a Sobel edge-masked mode per an architect specification (reference-only mask + 1px dilation, two-population bounded tiers, 9-case mutation suite with 100% kill rate). The specification's remaining gap is the EXACT Skia Gold implementation: the Go matcher at `gold-client/go/imgmatching/sobel/sobel.go` in the Skia buildbot repository (chromium.googlesource.com/buildbot). Prior attempts to fetch it were blocked by tool policy; production metadata confirmed the parameter surface (`max_different_pixels`, `pixel_delta_threshold`, `edge_threshold`, `ignored_border_thickness`) and live `sobel_edge_threshold` values of 10/20/40/90/250 across Chrome GPU tests.

Questions — find and cite the ACTUAL SOURCE (chromium.googlesource.com/buildbot or GitHub mirrors like `luci-go`, `skia-buildbot` mirrors, documentation, or any vendored copy; any 2023–2026 discussion):
Q1. The grayscale conversion used before Sobel (weights — e.g., 0.299/0.587/0.114 or Rec.709 — and bit depth).
Q2. The Sobel kernel application: Gx/Gy kernels (standard or modified), gradient norm (L1 = |Gx|+|Gy| or L2 = sqrt), and any normalization/scaling of the gradient magnitude before the threshold comparison.
Q3. The edge threshold semantics: is `edge_threshold` compared against the RAW gradient magnitude (which for L1 on 8-bit inputs spans 0..2040, explaining the 10–250 production values), or normalized?
Q4. Dilation: does sobel.go dilate the edge mask (structuring element size, radius) before handing it to the fuzzy matcher, or does the fuzzy matcher handle edge-adjacent pixels separately? How exactly do masked pixels interact with `pixel_delta_threshold` and `max_different_pixels` — are masked pixels EXCLUDED from the different-pixel count, or counted under a relaxed threshold?
Q5. The total-diff mechanics: how `max_different_pixels` counts (per-channel vs aggregate), and any deterministic-ordering guarantees (the comparator must be reproducible for CI).

Output: Q1–Q5 with citations (quote the actual Go code lines if you can retrieve them); end with a structured box giving the EXACT algorithm as code (grayscale → sobel → norm → threshold → mask → fuzzy-integration) so it can be ported 1:1; flag anything still unverifiable.
