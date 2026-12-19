Created-GMT: 2026-12-19 14:35:00 GMT
Created-Local: 2026-12-19 22:35:00 +07
Coding-Agent: qwen
Session-ID: pending (gemini desktop paste)

# Gemini Desktop brief J — Apple Silicon Metal parity risks for P3 probes (web-grounded)

Context: a P3 native proof leg will probe rendering parity on Apple M1 Pro (darkstar) via wgpu-rs's Metal backend (Naga→MSL translation). The same WGSL shader corpus (31 files) and command/fact vocabulary must produce pixels matching Chrome (Dawn/Metal) and WARP (software D3D12) within ≤2/255 SDR. One NVIDIA-specific test-isolation defect is already banked (w0a device-lost contamination).

## Questions (cite gfx-rs/wgpu issues, Apple/Metal docs, Naga source/issues, 2023-2026)
Q1. Naga→MSL translation: known divergences from Dawn's Metal path — float precision/rounding, texture sampling rules, storage buffer alignment, vertex attribute layouts, stencil/depth op mapping. Cite Naga issues and gfx-rs issues.
Q2. Apple silicon (M1/M2/M3 family) Metal feature-set constraints that affect a portable WGSL corpus: memoryless render targets, combined depth-stencil attachment rules, tile-based deferred rendering (TBDR) implications for barrier semantics, argument buffer tiers, read-only vs writable depth-stencil on Apple GPUs.
Q3. Pixel-parity risks specific to Metal on Apple GPUs vs NVIDIA/Vulkan: blending precision, color-space handling (linear vs sRGB surface), MSAA resolve behavior, texture filtering differences — anything where ≤2/255 parity between Metal and other backends is hard or requires explicit tolerances.
Q4. wgpu-rs Metal backend: known open issues for surface handling, device-lifetime across macOS app lifecycle, headless rendering (no window) via Metal texture + blit, and any macOS-version-dependent behavior changes (2024–2026).
Q5. What P3 Metal probes should cover to catch all of the above before the cross-host §9 parity gate closes (probe inventory with expected tolerances).

## Output
Q1-Q5 each: findings + evidence URLs. Then a table: risk | affected P3 probe | severity (blocks parity / needs tolerance / informational). End with 5-line summary "what the Metal leg must handle differently from Vulkan".
## Return artifact (required)
Save the complete answer as `collab/dao-postgraphics/1797697350001-gemini-metal-parity.gemini-4-neon.findings.md` with header: Completed-GMT / Completed-Local / Coding-Agent: gemini-desktop / Model: gemini-4-neon.
