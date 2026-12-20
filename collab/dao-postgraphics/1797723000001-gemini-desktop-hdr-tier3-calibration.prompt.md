# Gemini Desktop brief — HDR Tier-3 and post-tonemap comparison: calibration pre-research (web-grounded, cite sources)

Context: a portable GPU rendering system pinned its SDR parity tiers and HDR parity Tiers 0–2 (linear-light fp16 working-unit abs+rel per-channel bounds, outlier fraction, 32×32 tile caps, 203-nit anchor, secondary PQ 10-bit gate — already normative). Two things were deliberately left OPEN pending calibration evidence, to be pinned by a future amendment when HDR effects work begins: (1) Tier 3 — multipass HDR effects, bloom, iterative/threshold filters; (2) post-tone-map comparison (operator, exposure, peak display nits). This pre-research shortens that future amendment.

Questions — cite papers, engine docs, HDR testing frameworks (2023–2026):
Q1. Bloom/multipass HDR effect comparison: what tolerance practice exists (HDR imaging test suites, game-engine golden tests, film/VFX QC)? Separability argument — if each pass meets Tier-2-class bounds at fp16, what composed error bound follows statistically (error accumulation/compounding math for N passes)?
Q2. Tone-map operator comparison: ACES, Reinhard, Hable/Uncharted2, AgX — which have EXACT reference implementations suitable as binary64 oracles (vs approximation families)? What input scale assumptions does each make (scene-linear nits vs normalized)?
Q3. Exposure/peak-nits pinning practice: how do HDR test frameworks pin exposure before comparison (fixed exposure constants, nominal diffuse white, mastering metadata)? What does FLIP (NVIDIA) require as inputs, and are its error thresholds portable across exposure choices?
Q4. JOD / ColorVideoVDP: are these practical for CI-gated comparison (runtime, determinism, versioning), or advisory-only?
Q5. Recommend: (a) the comparison pipeline for Tier-3 scenes (per-pass gating vs composed-frame gating, or both), (b) the tone-map pin package (operator + exact oracle implementation + exposure constants), (c) which calibration runs are needed before bounds can be numbers (list the experiments).

Output: Q1–Q4 with citations; the recommendation as a structured box; end with 3 lines: "Tier 3 / post-tonemap: pinnable-with [experiments] | not-pinnable-without [missing evidence]".
