# Gemini Desktop brief — Apple Silicon Metal parity risks for P3 probes (web-grounded)
Context: a portable GPU terminal will run its §9 cross-host parity probes on Apple M1 Pro (darkstar) via wgpu-rs's Metal backend (Naga→MSL). The same WGSL corpus (31 files) and command/fact vocabulary must produce pixels matching Chrome/Dawn and NVIDIA/Vulkan within ≤2/255 SDR.
Questions — cite gfx-rs/wgpu issues, Apple/Metal docs, Naga source/issues, 2023–2026:
Q1. Naga→MSL translation: known divergences from Dawn's Metal path — float precision, texture sampling, storage buffer alignment, vertex layouts, stencil/depth mapping. Cite Naga issues and gfx-rs issues.
Q2. Apple silicon Metal feature-set constraints: memoryless render targets, combined depth-stencil attachment rules, TBDR implications for barrier semantics, argument buffer tiers, read-only vs writable depth-stencil on Apple GPUs.
Q3. Pixel-parity risks on Apple GPUs vs NVIDIA/Vulkan: blending precision, color-space handling, MSAA resolve, texture filtering — anything where ≤2/255 parity is hard or needs explicit tolerances.
Q4. wgpu-rs Metal backend: known open issues for surface handling, device lifetime, headless rendering (no window), and macOS-version-dependent behavior changes (2024–2026).
Q5. What P3 Metal probes should cover to catch all of the above before the cross-host §9 parity gate closes.
Output: Q1–Q5 with evidence URLs; then a risk table | risk | affected P3 probe | severity |. End with 5-line summary "what the Metal leg must handle differently from Vulkan".
## Return artifact (required)
Save as `collab/dao-postgraphics/${N}-gemini-metal-parity.gemini-4-neon.findings.md` with header: Completed-GMT / Completed-Local / Coding-Agent: gemini-desktop / Model: gemini-4-neon.
