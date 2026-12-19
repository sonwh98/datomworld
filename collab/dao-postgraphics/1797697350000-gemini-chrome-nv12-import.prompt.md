Created-GMT: 2026-12-19 14:35:00 GMT
Created-Local: 2026-12-19 22:35:00 +07
Coding-Agent: qwen
Session-ID: pending (gemini desktop paste)

# Gemini Desktop brief H — Chrome NV12/P010 video plane import: best practices and per-frame costs (web-grounded)

Context: a WebGPU terminal renders NV12 and P010 video planes by uploading plane data every frame and running YUV→RGB conversion in the WGSL shader. Chromium-only, macOS + Metal adapter. We need the actual Chrome WebGPU mechanism and its real per-frame costs, not general advice.

## Questions (cite spec/Chromium docs/issue numbers)
Q1. What is the most efficient path for video texture updates in Chrome WebGPU today: `copyExternalImageToTexture()` from a `VideoFrame` (WebCodecs), `queue.writeTexture()` with raw plane bytes, or `importExternalTexture()`? Which does Chrome optimize best for per-frame video?
Q2. What are the real per-frame costs (microseconds/milliseconds) of each path on desktop Chrome + Metal, and where do they come from (driver copy, format conversion, upload bandwidth)?
Q3. What are the plane alignment and row-pitch constraints Chrome enforces for NV12 (R8+RG8) and P010 (R16Uint) uploads? Any gotchas with padded rows or chroma offset alignment?
Q4. `VideoFrame` lifetime and `close()` timing: what happens if the texture copy is queued but `close()` fires before the frame executes? What's the safe pattern?
Q5. Color-space conversion: should YUV→RGB happen in the upload path, the WGSL shader, or a Chrome built-in? What does Chrome optimize?

## Output
Q1-Q5 each: answer + evidence URLs. End with a table: path | per-frame cost | suitability for 60fps video | notes.
## Return artifact (required)
Save the complete answer as `collab/dao-postgraphics/1797697350000-gemini-chrome-nv12-import.gemini-4-neon.findings.md` with header: Completed-GMT / Completed-Local / Coding-Agent: gemini-desktop / Model: gemini-4-neon.
