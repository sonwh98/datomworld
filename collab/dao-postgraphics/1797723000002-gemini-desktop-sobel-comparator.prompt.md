# Gemini Desktop brief — Sobel edge-masked pixel comparators: practice and falsifier design (web-grounded, cite sources)

Context: a cross-host GPU parity comparator uses tiered distributional bounds (per-channel max/mean/percentile/outlier-fraction + 32×32 tile caps) on 8-bit SDR frames, with a strict ≤2/255 flat/NV12 interior cap. A deferred hardening item considers adding a SOBEL EDGE MASK (excluding or down-weighting edge-adjacent pixels from the interior bounds) — the pattern Chromium's Skia Gold uses to absorb sub-pixel anti-aliasing shifts. The constraint: adopting the mask must NEVER loosen the strict interior cap on flat/NV12 workloads, and the masked comparator needs its own falsifier validation (mutation cases that must still FAIL).

Questions — cite implementation docs, papers, and testing-framework sources (2023–2026):
Q1. Skia Gold's Sobel/edge-diff internals: exact algorithm (kernel, thresholds, dilate radius), and how it combines with fuzzy matching. What do Chromium engineers say about its false-negative risk?
Q2. Best practice for edge-masked image comparison beyond Skia: OpenCV/Perceptual-diff approaches, W3C reftest practice, game-industry golden-test tools — which mask DERIVATION is most robust (derive mask from the reference, from the candidate, or from both)?
Q3. The falsifier-design question: if a comparator excludes edge pixels, what MUTATION cases prove the exclusion cannot hide real defects? (e.g., a defect hidden entirely inside an edge region; a shifted-edge defect that must still fail some bound; chroma-only edge defects in NV12.) What mutation suite would you specify?
Q4. Interaction with distributional bounds: should edge-masked pixels get their OWN tier (separate mean/tile bounds) rather than exclusion — what do sources say about masking vs two-population comparison?
Q5. Recommend: (a) mask derivation + kernel spec, (b) which bounds apply to masked pixels, (c) the exact mutation suite (named cases) that would gate adoption, (d) whether flat/NV12 strict probes should ever be masked (recommend no-with-reason if so).

Output: Q1–Q4 with citations; the recommendation as a structured box; end with 3 lines: "Sobel mask: adoptable-with [mutations] | risky-because [false-negative class]".
