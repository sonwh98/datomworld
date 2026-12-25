Created-GMT: 2026-12-25 16:43:06 GMT
Created-Local: 2026-12-25 23:43:06 +07
Coding-Agent: qwen
Session-ID: 5b5c7a2b-e985-47cd-87dd-080ed65f66ad
# Task: Review fix/mac-surface-event-pump (demo/earth_moon_mac.jolt)
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: qwen4-max | Assigned: 2026-12-25 23:43:06 +07 | Status: active | Rationale: Independent cross-family review (author is Gemini Helium) of the macOS AppKit event-pump fix preventing permanently occluded black screen

Review the uncommitted change in `/Users/sto/workspace/datomworld-mac-surface-pump` (branch `fix/mac-surface-event-pump` based on `master@b186f3344`). Read-only review; do not modify files. Produce the complete deliverable without waiting for a human.

Root cause (proven live on macOS Apple M1 Pro / Metal):
- Without pumping SDL/AppKit events between `sdl/open!` and `batch/open-device!` (which attaches `CAMetalLayer` to the `NSView` via `wgpu::Instance::create_surface_unsafe`), macOS leaves the Metal drawable permanently occluded: even after the main event loop runs, 1501/1501 frames returned `wgpu::CurrentSurfaceTexture::Occluded` (`:skipped`), producing a black screen.
- Pumping SDL events (`sdl/drain-input!`) in `open-window!` right after `sdl/open!` and before `open-gpu!` fixes it completely.

Verified live on this host (do not re-run):
- Probe without event pump before `open-device!`: 1501/1501 `:skipped`, `occluded=1501`, permanent black screen.
- Probe with event pump before `open-device!`: 10/10 `:dao.nao.wgpu/presented :result :ok`.
- Full worktree script run (`jolt -Srepro -M:jolt /Users/sto/workspace/datomworld-mac-surface-pump/demo/earth_moon_mac.jolt --frames 5 --auto-close`):
  `EARTH_MOON_READBACK tick=0 lit=[28.971046770601337 38.32739420935412 56.84409799554566] shadow=[1.5217391304347827 6.978260869565218 19.934782608695652] hemisphere=PASS texture-tint=PASS`
  `EARTH_MOON_MAC frames=5 presented=5 skipped=0 occluded=0 avg-present-ms=977.4 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real`

Files to inspect:
- `demo/earth_moon_mac.jolt`
- Optionally `src/jolt/datomworld/demo/earth_moon_host.jolt` (`:earth-moon/open` handler) and `src/jolt/dao/sdl3/sdl3.jolt` (`open!` / `drain-input!`).

Review questions:
1. Is placing the pump inside `demo/earth_moon_mac.jolt`'s `open-window!` clean, minimal, and safe (including cleanup on exception before returning the window to `earth_moon_host.jolt`)?
2. Are there any P0-P3 defects or edge cases (e.g., dropped quit event during startup pump, window leak, cross-platform blast radius)?
3. Verdict: `READY`, `READY-WITH-NITS`, or `BLOCKED`.
