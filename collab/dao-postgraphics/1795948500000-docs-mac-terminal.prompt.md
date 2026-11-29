Created-GMT: 2026-11-29 17:30:00 GMT
Created-Local: 2026-11-30 00:30:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: author the mac wGPU terminal build/run guide

Role: Docs engineer

Write `docs/demo/mac-terminal.md` — the user-facing guide to building and running the three
mac wGPU terminal demos introduced by the W2/W3/W4 slices:
- bb demo:postgraphics-mac (clear + rect + title text + stroked path overlay)
- bb demo:earth-moon-mac (lit, textured earth/moon 3D)
- bb demo:postgraphics-input-mac (interactive: rect follows pointer, space toggles clear
  color; --headless machine-gate mode)

## Content requirements

1. **Prerequisites**: mise trust; bb bootstrap:jolt (jolt toolchain materialization);
   Rust toolchain (cargo) for the dylib; macOS + Metal. Note the demos are macOS-only today
   (Windows deferred post-W5; Linux headless build support exists for CI).
2. **Build**: bb build:jolt-wgpu (the dylib; build/ is gitignored — fresh clones MUST build
   before any demo; the FFI error if you forget is "cannot load ... libjolt_wgpu.dylib").
   bb assets:earth-moon-rgba for the earth_moon demo (one-time; sips converts the JPEG
   assets; procedural fallback activates if skipped).
3. **Run**: each demo with its flags (--frames N, --auto-close, --layout-mismatch,
   --headless for the input demo) and the expected output summary lines.
4. **Troubleshooting**: stale dylib after a merge touching native/jolt-wgpu (rebuild), -13
   surface occluded (locked screen: windowed demos abort cleanly after the skip cap — use
   --headless for machine gates), layout-mismatch gate meaning, JOLT_HOME/jolt-env.sh notes
   for fresh worktrees.
5. Keep it under ~150 lines; command blocks exactly as verified; no marketing.

## Verification (MANDATORY — the guide's commands must be run as written)

Run every command block you write, in order, in this worktree: mise trust, bb
bootstrap:jolt (verify only — it should report already-materialized), bb build:jolt-wgpu,
bb assets:earth-moon-rgba, each demo with --frames 30 --auto-close, the --headless input
mode, and the --layout-mismatch refusal. Paste the actual outputs into the guide where a
user would expect them (trimmed to the meaningful lines). If a command fails, FIX THE DOC
(not the code) to describe reality, or STOP and report if the failure means the guide
cannot be truthful.

Constraints: create ONLY docs/demo/mac-terminal.md (mkdir docs/demo is allowed). Do not
edit any other file.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
