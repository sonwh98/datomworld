Created-GMT: 2026-12-19 17:55:00 GMT
Created-Local: 2026-12-20 01:55:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (gemini desktop paste)

# Gemini Desktop brief 2 — GPU resource lifetime and memory management in long-running WebGPU apps (web-grounded)

Context: a portable GPU terminal runs continuously for hours/days rendering a stream of command/fact batches (UI + 3D PBR + video planes). Resources are created per-frame or per-scene and retired by a boundary-owned ledger with deterministic teardown ordering. We need web-grounded evidence about lifetime management in Chrome WebGPU for long-running apps.

## Questions (cite Chrome/Chromium issues, spec, published postmortems, 2024–2026):
Q1. How does Chrome's V8/GC interact with WebGPU resource lifetime? When a GPUBuffer/GPUTexture JS object is garbage-collected, does the underlying native resource get destroyed immediately or deferred? Any known leaks where GC lag causes native memory to accumulate?
Q2. What are the best practices for explicit resource destruction in long-running WebGPU apps: destroy() per resource vs batch destroy, onSubmittedWorkDone() gating, or fence-based? What do Chrome engineers recommend?
Q3. Known Chrome bugs where long-running WebGPU apps accumulate native memory despite proper destroy() calls (2024–2026). Cite issue numbers.
Q4. wgpu-rs 29 / Naga: does the Rust-side resource cleanup (Drop impls) interact differently with Chrome than the JS path? Any differences for a CLJS→wgpu-rs FFI boundary vs a pure JS path?
Q5. For a stream-interpreted architecture (commands arrive as facts, resources are created/retired per batch): what are the recommended patterns for a bounded resource ledger that guarantees no leaks over days of continuous operation?

## Output
Q1–Q5 each with evidence URLs. Then a table: pattern | leak risk | recommended approach | evidence. End with 4 lines: "what a long-running stream-interpreted terminal must do to avoid native memory leaks".
## Return artifact (required)
Save the complete answer as collab/dao-postgraphics/1797704497000-gemini-gpu-lifetime.gemini-4-neon.findings.md with header: Completed-GMT / Completed-Local / Coding-Agent: gemini-desktop / Model: gemini-4-neon.
