Created-GMT: $(date -u '+%F %T') GMT
Created-Local: $(date '+%F %T %z')
Coding-Agent: qwen
Session-ID: pending (gemini desktop paste)

# Gemini Desktop brief 1 — WebGPU CTS coverage audit for §9 gate validation (web-grounded)

Context: a portable GPU rendering system gates its §9 exit on cross-backend pixel parity (≤2/255 SDR) across four backends (Chrome/Dawn Metal, wgpu-rs/Naga Vulkan on NVIDIA, Metal/wgpu-rs on Apple M1 Pro, D3D12/WARP). We need to understand what the WebGPU Conformance Test Suite (CTS) actually covers, what Chrome's pass rate is, and whether known CTS gaps could blind our own gates.

## Questions (cite gpuweb/cts GitHub, Chrome release notes, wgpu CTS adapter docs, 2024–2026):
Q1. What does the WebGPU CTS currently cover: pipeline creation, blending modes, MSAA resolve, depth/stencil formats, storage textures, vertex formats, compute dispatch, device-lost recovery, timestamp queries? Map the coverage to our §9 workload types (flat-color UI, skinned 3D PBR, NV12/P010 video planes).
Q2. What is Chrome's current CTS pass rate on Metal (macOS), Vulkan (Linux/NVIDIA), D3D12 (Windows/WARP)? Are there known failures that overlap with our workload types?
Q3. Are there CTS categories where Chrome/Dawn has known gaps that our ≤2/255 parity gate could inherit? (e.g., certain blend factors, MSAA resolve with sRGB targets, storage texture formats.)
Q4. Are there CTS tests that use the same WGSL constructs as our 31-file corpus (storage buffers, read-write textures, atomic ops, non-uniform derivatives)? List any where CTS is red on any backend.
Q5. What CTS tests are planned or in review that would cover our blind spots (2025–2026 roadmap)?

## Output
Q1–Q5 each with evidence URLs. Then a table: CTS category | Chrome pass/fail on Metal | Chrome pass/fail on Vulkan | Chrome pass/fail on D3D12/WARP | relevance to our ≤2/255 gate. End with 4 lines: "gaps that could blind our §9 gate".
## Return artifact (required)
Save the complete answer as `collab/dao-postgraphics/${BASE}-gemini-cts-coverage.gemini-4-neon.findings.md` with header: Completed-GMT / Completed-Local / Coding-Agent: gemini-desktop / Model: gemini-4-neon.
