Created-GMT: pending
Created-Local: pending
Coding-Agent: qwen
Session-ID: qwen CLI

# Gemini cross-backend parity finding: gate-design amendment needed
Read collab/dao-postgraphics/1797697445000-gemini-cross-backend-parity.gemini-4-neon.findings.md (the ≤2/255 cross-hardware max-delta gate is NOT achievable for MSAA/3D PBR/transcendental workloads per web-grounded evidence) and docs/design/dao.nao.wgpu.md §9 + docs/design/dao.postgraphics.v11.md §9.
Rule on: (1) replace zero-outlier max-delta ≤2/255 with what bounded distributional metric (cite evidence from the findings: wgpu_test Mean+Percentile, WPT fuzzy matching, Chrome Skia Gold Sobel edge filter, Unity/Unreal local-error caps), (2) which parity probes switch to depth32float, (3) where piecewise exact sRGB replaces pow(), (4) apply-ready §9 row text for both docs. Keep the ≤2/255 for flat-color fills and affine NV12→RGB (it IS achievable there per the findings). READ-ONLY except findings to collab/dao-postgraphics/${N}-architect-gate-design-amendment.qwen4-max.findings.md — wait, use CLI path convention: save to collab/dao-postgraphics/ with your completed answer, I'll rename.
