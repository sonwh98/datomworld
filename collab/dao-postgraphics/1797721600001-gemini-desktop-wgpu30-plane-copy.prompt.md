# Gemini Desktop brief — wgpu 30 plane-copy milestone (#9551) and the planes-vs-external decision revisit (web-grounded, cite sources)

Context: a portable GPU rendering system chose PLANE UPLOADS for NV12/P010 video (luma/chroma as separate texture planes + WGSL conversion) over zero-copy external-texture import, because wgpu 29 cannot cover all three backends: EXTERNAL_TEXTURE is DX12+Metal only, the NV12/P010 formats are DX12+Vulkan only, and multi-plane copies are "not until 30" (gfx-rs/wgpu issue #9551). Current measurements: plane path exact on Vulkan (≤1/255), exact on Metal and WARP/D3D12. The decision is recorded as correct-for-29; the question is what wgpu 30 changes.

Questions — cite the wgpu repo (CHANGELOG, PRs, issues), release cadence facts, and any ecosystem discussion (2025–2026):
Q1. What is the actual status of #9551 (multi-plane / plane-copy support)? Is it merged, targeted to wgpu 30, or still open? What exactly does it enable (copy_texture_to_buffer per-plane? external-texture plane import? both)?
Q2. Does wgpu 30 (or any 29.x→30 change) alter the NV12/P010 FORMAT feature matrix per backend (DX12/Metal/Vulkan advertised usages)? Any new external-image or zero-copy video paths (DMABUF import on Vulkan, IOSurface on Metal, DXGI 11.4+ on DX12)?
Q3. What is wgpu's actual release cadence (29.0.0 released when? 30.0.0 expected when?) and the MSRV/toolchain implications of upgrading?
Q4. Upgrade-risk scan 29→30: breaking API changes that would touch a batch-ABI seam implementation (submit/poll pattern, texture upload paths, Features bit layout)? Anything in the 30 changelog that would change a capability-matrix probe's results (new advertised features, changed defaults)?
Q5. VERDICT: after 30 lands, is there a reason to REVISIT planes-vs-external (would external-texture import beat plane uploads on any backend that matters — Metal or Vulkan specifically — in correctness or performance), or does the plane path remain the right architecture with 30 merely simplifying it? What evidence would justify the revisit?

Output: Q1-Q5 with citations; end with a 3-line verdict: "planes-vs-external after wgpu 30: revisit/not-worth-revisiting because [evidence]"; plus one line on the upgrade timing recommendation ("upgrade to 30 when X").
