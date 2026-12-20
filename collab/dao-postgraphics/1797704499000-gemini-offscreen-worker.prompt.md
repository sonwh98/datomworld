Created-GMT: 2026-12-19 17:55:00 GMT
Created-Local: 2026-12-20 01:55:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (gemini desktop paste)

# Gemini Desktop brief 4 — WebGPU OffscreenCanvas + Worker patterns for render-off-main-thread (web-grounded)

Context: a WebGPU terminal renders in requestAnimationFrame on the main thread. The owner reports noticeable lag (fine for a demo, optimize later). We want evidence-based guidance for render-off-main-thread patterns before scheduling optimization work.

## Questions (cite Chrome docs, spec, published benchmarks, 2024–2026):
Q1. OffscreenCanvas + transferControlToOffscreen: does it improve latency for WebGPU rendering, or just isolate from DOM? What's the transfer mechanism and its cost?
Q2. Web Worker + WebGPU: can wgpu/CLJS WebGPU code run in a Worker context? What are the constraints (no DOM access, canvas proxying, message passing for input events)?
Q3. SharedArrayBuffer + Atomics ring buffer for frame data transfer between main thread and render worker: what's the measured transfer cost vs postMessage? COOP/COEP requirements.
Q4. Published benchmarks: main-thread rAF WebGPU vs Worker OffscreenCanvas WebGPU — what's the measured latency difference for simple scenes (UI quads) and moderate scenes (3D PBR)?
Q5. For a stream-interpreted terminal (commands arrive via SSE, reducer runs on main thread, GPU commands encode per frame): where would a Worker-based render loop help, and where would it hurt (e.g., input responsiveness on the main thread)?

## Output
Q1–Q5 each with evidence URLs. Then a table: approach | latency gain | complexity | COOP/COEP needed | recommended for our demo.
## Return artifact (required)
Save the complete answer as collab/dao-postgraphics/1797704499000-gemini-offscreen-worker.gemini-4-neon.findings.md with header: Completed-GMT / Completed-Local / Coding-Agent: gemini-desktop / Model: gemini-4-neon.
