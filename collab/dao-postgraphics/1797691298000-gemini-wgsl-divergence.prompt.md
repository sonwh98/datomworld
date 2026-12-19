# Gemini Desktop brief 1 — Dawn vs Naga WGSL divergence inventory (web-grounded)
Context: one shared WGSL shader corpus (31 files, static uniforms, storage buffers, MSAA resolve, stencil ops, texture_external NV12/P010 planned) compiles for Chrome (Dawn) AND wgpu-rs 29 (Naga) targeting Metal/Vulkan/D3D12.
Question: inventory REAL, currently-open cross-compiler divergences and validation differences between Chrome's Dawn WGSL compiler and wgpu-rs's Naga WGSL frontend that could change rendered output or validation verdicts for such shaders. Cover: float precision/rounding in shader math; texture filtering & sRGB/unorm/snorm sampling rules; storage-buffer alignment (256B std140-style vs 16B); packing rule differences; stencil/depth op support and read-only depth/stencil attachments; MSAA resolve shader constraints; derivative-op restrictions in non-uniform control flow; enable-surface-derivatives & subgroups availability; atomic semantics on storage textures; any known Metal/Vulkan/D3D12-backend-specific WGSL miscompiles open in Dawn or Naga issue trackers (cite issue numbers/URLs, 2024-2026).
Output: table — divergence | affected construct | severity for pixel-parity work (≤2/255 SDR budget) | source URL. Then 5-line summary: "what a portable shader corpus must avoid to survive both compilers today". Cite only; no recommendations beyond listing.

## Return artifact (required)
Save the complete answer as `collab/dao-postgraphics/1797691298000-gemini-wgsl-divergence.gemini-4-neon.findings.md` with header:
```
Completed-GMT: <UTC time of completion>
Completed-Local: <local time + zone>
Coding-Agent: gemini-desktop
Model: gemini-4-neon
```
Then the Q-table and summary per the format above. One file, complete answer inside it.
