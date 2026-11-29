Created-GMT: 2026-11-28 19:17:00 GMT
Created-Local: 2026-11-29 02:17:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W2 (macOS subset) — SDL3 window + Chez wgpu.jolt binding + live clear/rect demo

Role: Systems engineer (Jolt FFI + SDL3 shell + first live pixels on macOS)

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 02:17 +07 | Status: active | Rationale: authored r4 §7/§8; W2 mac rung owner

## Working directory
Git worktree /Users/sto/workspace/datomworld-pt-w0a (detached at cc360153 — includes the
merged native/jolt-wgpu crate with its built dylib at
build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib after `bb build:jolt-wgpu`; SDL3 3.4.20
installed via Homebrew; Chez 10.4.1 via build/tools/jolt-env.sh). Run `mise trust` if needed.

## Scope (r4 §2.2 mac subset + §7.2 + W2 gate, MINIMAL live-pixels goal)

Files you may create/edit:
- `src/jolt/dao/postgraphics/wgpu.jolt` (NEW): the Chez binding — load
  build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib via jolt.ffi; `defcfn` all 18 symbols
  per r4 §4.2 (exact signatures; :blocking on create-context/create-pipeline/submit-frame/
  poll); layout gate asserting layout_version==1 on namespace load; with-native copy-in/copy-out
  memory discipline (mirror file.jolt/hash.jolt precedent); negative rc -> last_error read into
  a 512-byte buffer -> {:event/kind :wgpu/error :code ... :message ...}; NO raw pointers onto
  any stream.
- `src/jolt/dao/sdl3/sdl3.jolt` (NEW, minimal): defcfn bindings for the SDL3 functions the
  demo needs (SDL_Init/SDL_CreateWindow/SDL_DestroyWindow/SDL_PollEvent/SDL_GetWindowProperties
  or the NSView path you determine for Metal interop — the wgpu surface needs the NSWindow/
  NSView/CAMetalLayer handle chain; you may use a tiny Objective-C shim file
  `native/jolt-sdl3/shim.m` compiled by the build task if direct defcfn is insufficient —
  document whichever route).
- `native/jolt-wgpu/probes/` or a new `demo/` file (NEW): the demo driver — Chez script run via
  `bb jolt` (or bb task `demo:postgraphics-mac`) that: loads wgpu.jolt + sdl3.jolt, opens a
  800x600 SDL3 window titled "dao.postgraphics", creates the wgpu context on the window surface,
  and renders a solid color clear + one colored rectangle (solid-2d WGSL embedded in the demo
  or via create-pipeline cfg+wgsl) at ~60fps in a bounded loop (e.g. 300 frames), then exits 0.
  Include a `--frames N` argument and a screenshot-free self-check: after N frames, readback
  (test-readback symbol) asserting the rect pixel color.
- `bb.edn`: add ONLY a `demo:postgraphics-mac` task (and build glue if the shim needs
  compiling into the build script — edit tools/jolt-wgpu-build.sh additively if required).

Do NOT touch: native/jolt-wgpu/src core logic (if an ABI gap blocks the demo, STOP and report
the exact gap instead of changing the ABI), src/cljc, deps.edn.

## Acceptance gates

1. `bb build:jolt-wgpu` still green (no ABI changes).
2. Layout gate: loading wgpu.jolt asserts layout==1 (test both pass and a mismatched-version
   refusal — e.g. temporarily via a test hook, not by editing the dylib).
3. THE GATE: `bb demo:postgraphics-mac --frames 300` opens a real window, renders 300 frames
   without crashing, self-check readback passes, exit 0. Capture the demo's own stdout summary
   (frames rendered, present latency average, pixel check result) into the report.
4. Event loop: SDL_PollEvent drained each frame; ESC or window-close exits cleanly (assert via
   a --auto-close flag variant run).
5. No Chez warnings about unmapped FFI results; no leaked native allocations per the demo run
   (best-effort: report if unverifiable).

This is a REAL window on the machine — that is the point. If Metal surface creation from SDL3
needs a specific NSWindow view extraction, implement it in the shim and document it in the
README section you add under native/jolt-wgpu/README.md ("macOS window path").

FOREGROUND only, explicit timeouts. Report: files changed, the shim-vs-direct decision, exact
commands + outputs (esp. the demo summary + pixel check), STOP items.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
