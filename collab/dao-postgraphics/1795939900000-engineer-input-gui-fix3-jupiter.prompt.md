Created-GMT: 2026-11-29 10:20:00 GMT
Created-Local: 2026-11-29 17:20:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: input-gui fix — window-close audit + headless scripted-gate mode

Role: Clojure + Jolt engineer (by-state continuation of the input-gui slice; its author thread
01a226b8 produced the current working tree state — r2 patch applied on the laptop)

## Context

The orchestrator ran bb demo:postgraphics-input-mac --frames 300 --auto-close on the mac with
a LOCKED screen: INPUT_GUI_CHECK PASS (incl. skipped-frame), LAYOUT PASS, but the window
closed after 3 frames -> check! aborted "Window closed before scripted gate finished". Two
problems:
1. Under occlusion macOS may deliver window-close/quit-class events (or the sdl3.jolt event
   parsing misreads one); either way quit detection fired at frame 3.
2. The scripted gate depends on real presentation, which a locked screen cannot provide.

## Working directory
Jupiter scratch clone ~/ci/datomworld-input, branch input-gui, working tree = the r2 state
(bb.edn, sdl3.jolt, demo/postgraphics_input.{cljc,jolt} present). bash -lc for clojure/bb.
NOTE: the codex sandbox makes .git read-only — do NOT commit; leave the working tree + write
the full diff to /tmp/input-gui-fix3.patch.

## Tasks
1. **Event-parse audit**: check sdl3.jolt event extraction offsets against the SDL 3.4
   SDL_events.h layout for the event types that can arrive while occluded (WINDOW_OCCLUDED,
   WINDOW_CLOSE_REQUESTED, QUIT). Fix any misparse; ensure quit detection only fires on real
   SDL_EVENT_QUIT / WINDOW_CLOSE_REQUESTED.
2. **Occlusion-resilient gate**: skipped frames must not consume the scripted sequence budget
   (extend the frame budget by skipped count, or gate on presentation count instead of frame
   count); raise the consecutive-skip abort cap; keep the clear abort message.
3. **--headless mode** (NEW): bb demo:postgraphics-input-mac --headless --frames 60 runs the
   scripted gate on a SURF_HEADLESS surface (no window, no occlusion) — machine-verifiable on
   any seat, any screen state. Windowed mode stays for humans.
4. Extend INPUT_GUI_CHECK with the headless scripted-gate transition.
5. Run all JVM/pinned-Jolt checks (bash -lc) + emit /tmp/input-gui-fix3.patch + report.

Do NOT touch: native/jolt-wgpu/src (SURF_HEADLESS exists), src/cljc/dao/postgraphics/*,
voxel_input.cljc, docs/, deps.edn.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
