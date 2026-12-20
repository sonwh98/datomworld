Created-GMT: 2026-12-19 17:45:00 GMT
Created-Local: 2026-12-20 01:45:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (gemini desktop paste)

# Gemini Desktop brief — cross-backend deterministic pixel parity: reality check (web-grounded)

Context: a portable GPU rendering system gates its §9 exit on "the same command stream produces pixels within ≤2/255 SDR per channel across four backends: Chrome/Dawn (Metal on macOS), Vulkan/wgpu-rs (NVIDIA on Linux), Metal/wgpu-rs (Apple silicon), and D3D12/WARP (Windows VM software rasterizer)." The workloads include: flat-color fills, texture-mapped quads with alpha blending, MSAA resolve (4×), depth-tested 3D PBR with skinning, sRGB output encoding, NV12→RGB color conversion in a shader, and UI stencil compositing.

Questions — cite WebGPU spec sections, Dawn/Naga/Metal/DX12 issue trackers, Khronos guidance, published cross-backend comparisons, CTS results (2023–2026):

Q1. Is ≤2/255 per-channel cross-backend parity achievable for: (a) flat-color fills, (b) alpha-blended texture quads, (c) MSAA-resolved geometry, (d) depth-tested opaque 3D, (e) shader-computed color (sRGB encoding, gamma correction)? For each: is 2/255 realistic, or do real backends differ by more?
Q2. Where do cross-backend pixel differences CONCENTRATE: blending (premultiplied vs straight alpha ordering), MSAA sample patterns (standard vs custom), depth precision (24-bit fixed vs 32-bit float), sRGB conversion curves, texture filtering (bilinear vs anisotropic on different hardware), shader float precision (fp32 vs fp16 internal), or color-space handling?
Q3. What tolerances do OTHER cross-backend rendering systems use in practice? (wgpu's own test suite, WebGPU CTS thresholds, Unity/Unreal cross-platform parity targets, Servo/WebRender, any published academic comparisons.) Cite numbers.
Q4. Is ≤2/255 achievable ON THE SAME HARDWARE (e.g., Metal on an M1 Pro accessed via Dawn vs accessed via wgpu-rs/Metal) — i.e., same GPU, different API layers? And what changes when the HARDWARE also changes (NVIDIA vs Apple vs WARP)?
Q5. What single change to the gate design would most improve achievability without losing the parity guarantee: (a) use a reference-image diff instead of cross-backend diff, (b) tolerate per-region tolerances (strict in center, loose at edges), (c) compare quantized/downsampled images, (d) use SSIM/PSNR instead of per-channel max-delta? Give evidence for your recommendation.

Output: Q1–Q5 each with evidence URLs; then a verdict table per workload (a)–(e): "≤2/255 achievable: yes/no/conditional" + the realistic tolerance if not 2/255. End with 5 lines: "the parity gate is [realistic/not realistic] for [scope] because [evidence]".
## Return artifact (required)
Save as `collab/dao-postgraphics/1797697445000-gemini-cross-backend-parity.gemini-4-neon.findings.md` with header: Completed-GMT / Completed-Local / Coding-Agent: gemini-desktop / Model: gemini-4-neon.
