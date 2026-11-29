Created-GMT: 2026-11-28 20:17:00 GMT
Created-Local: 2026-11-29 03:17:00 +07
Coding-Agent: codex
Session-ID: 01a22399-df07-7843-ac93-ab7270900ba8 (resume of your W1 session)
# Task: W2 demo — live macOS SDL3 window via jolt-wgpu (the final gate)

The native crate now supports SURF_WINDOW (merged: commit 4619bb5c — AppKit NSView attach,
present lifecycle, epochs; reviewer APPROVE-FINAL). Your W1 encoder/mock also merged. Implement
the live-window demo slice in worktree /Users/sto/workspace/datomworld-pt-w0a — first rebase:
git fetch origin && git rebase origin/master (master is now c0166266, containing both).

Scope (same allowlist as the stopped W2 attempt, plus the merged crate):
- `src/jolt/dao/postgraphics/wgpu.jolt` (NEW): Chez binding — load the built dylib, defcfn all
  18 symbols per r4 §4.2 (:blocking on the four), layout gate asserting 1 on load,
  with-native memory discipline, negative rc -> last_error -> plain-data error map.
- `src/jolt/dao/sdl3/sdl3.jolt` (NEW, minimal): SDL3 bindings the demo needs
  (Init/CreateWindow/PollEvent/DestroyWindow/GetWindowProperties + the NSView extraction route
  — direct defcfn if feasible, else a tiny ObjC shim under native/jolt-sdl3/shim.m compiled by
  an additive edit to tools/jolt-wgpu-build.sh; document the choice).
- `demo/postgraphics_mac.jolt` (NEW) + `bb.edn` task `demo:postgraphics-mac` (additive only):
  opens an 800x600 window titled "dao.postgraphics", attaches SURF_WINDOW, creates a solid-2d
  pipeline (embedded WGSL), renders clear + one colored rectangle for --frames N (default 300)
  at vsync cadence, drains SDL events each frame, ESC/close exits cleanly, then runs the
  test-readback self-check (rect pixel == expected, background == clear color) and exits 0
  printing a summary line (frames, avg present ms, pixel PASS/FAIL).

Gates (all must pass; report exact outputs):
1. bb build:jolt-wgpu still green (no ABI changes; rebuild if the shim adds a lib).
2. Layout gate positive + a mismatch refusal demonstration (test hook).
3. bb demo:postgraphics-mac --frames 300 --auto-close: real window opens, 300 frames rendered,
   readback PASS, exit 0. Paste the demo summary line into the report.
4. Second run with --frames 10 to show repeatability.
Do NOT touch native/jolt-wgpu/src (if the demo reveals a crate defect, STOP and report it).
Re-run the crate probe once after the demo to prove no regression.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
