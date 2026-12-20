# Gemini Desktop brief — HDR parity tolerance pinning (web-grounded, cite sources)

Context: a portable GPU rendering system has an SDR cross-host parity gate (tiered per-channel classes in 1/255 units against CPU oracles). Its design doc mandates: "Pin separate linear HDR tolerances before runs" — i.e., BEFORE any HDR workload is replayed, the parity tolerances for HDR must be chosen and written down. The system would render in linear HDR (scene-referred, likely ITU-R BT.2100 PQ (SMPTE ST 2084) or HLG transfer, Rec.2020 primaries, 10/16-bit targets).

Questions — cite spec sections, GPU-vendor guidance, engine documentation, and published comparisons (2023–2026):
Q1. What tolerance PRACTICE exists for cross-implementation HDR pixel comparison? (wgpu test suite HDR handling, WebGPU CTS HDR checks if any, Unity/Unreal HDR comparison settings, DX12/DirectX toolkit validation, any academic cross-backend HDR comparisons.) Give numbers where published.
Q2. Is per-channel max-delta even meaningful in PQ-encoded space, or must comparison happen in linear light (scene-referred) with relative/luminance-weighted metrics? What do the sources say about PQ's nonlinear quantization interacting with fixed integer tolerances?
Q3. What intermediate representation do engines use for HDR frame comparison (fp16 scRGB? linear Rec.2020 fp16? PQ-encoded)? What precision losses are expected per conversion stage (linear→PQ encode, 10-bit quantization, dithering)?
Q4. Recommend a concrete tolerance scheme for THIS system's gate shape: it can compare (a) fp16 linear-light framebuffers host-to-host, (b) PQ-encoded 10-bit outputs, or both. Scheme = metric (mean/percentile/max-delta/tile), unit (code values vs nits vs relative), tiering by workload class (flat fills vs textured 3D), and the conversion stages to pin. Evidence for each choice.
Q5. What changes when the display pipeline adds tone mapping (the frame compared is pre-tone-map)? Should the gate compare scene-referred pre-tonemap frames only?

Output: Q1-Q5 with citations; then a RECOMMENDED SCHEME box (metric, units, per-class bounds, conversion pins) concrete enough to paste into a design doc as the HDR tolerance row; end with 3 lines: "HDR tolerances: pinned/not-pinned for [scope] because [evidence]".
