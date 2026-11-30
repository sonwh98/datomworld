Created-GMT: 2026-11-29 17:25:00 GMT
Created-Local: 2026-11-30 01:25:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: resizable demo windows — SDL3 resize events -> surface reconfigure -> metrics

Role: Clojure/Jolt engineer. Live mac verification is the ORCHESTRATOR's (this host is
Linux — implement + JVM-verify; the orchestrator runs the real windowed demos on the mac
after fetching your branch).

## Working directory
Jupiter scratch clone ~/ci/datomworld, branch resize-window (origin/master 0930ee38 —
includes everything: input-gui, W3, earth_moon fixes).

## Scope (files you may edit)
- src/jolt/dao/sdl3/sdl3.jolt: create-window gains SDL_WINDOW_RESIZABLE (or expose
  SDL_SetWindowResizable — pick per SDL3 API, document); ADD SDL_EVENT_WINDOW_RESIZED
  extraction (new width/height fields per SDL 3.4 SDL_events.h — the event layout audit
  pattern from the input-gui slice applies: verify offsets against the real header).
- demo/postgraphics_mac.jolt, demo/earth_moon_mac.jolt, demo/postgraphics_input.jolt
  (+ cljc helpers): drain resize events -> gpu/resize (native surface reconfigure +
  depth recreation already implemented in the crate) -> update the metrics used by
  encode-frame (postgraphics: rect/overlay centering at the new extent; earth_moon:
  camera aspect + viewport from live metrics, not a cached constant; input: pointer
  packets carry the updated viewport — coordinate-space-change publication per r4 §2.1-5).
- Additive bb demo flag: --resize-at N W H (scripted self-resize via SDL_SetWindowSize at
  frame N for the machine gate — SDL_SetWindowSize works on occluded windows).
- Unit test where pure (event -> metrics mapping) — additive test file.

Do NOT touch: native/jolt-wgpu/src (the crate's resize/reconfigure is implemented and
probe-covered — STOP and report gaps), voxel_input.cljc (report gaps), docs/, deps.edn.

## Gates (Linux-verifiable subset)
1. JVM: all demo-adjacent suites green (earth-moon-mac-test 8/58, postgraphics family).
2. New unit tests green.
3. bash -lc clojure compile checks for the edited namespaces.
4. Emit /tmp/resize-window.patch (full diff) — the orchestrator runs the LIVE mac gates
   (real window resize + readback at both sizes) after fetching your branch.

Report: files, SDL API choices, event-offset evidence, gates. Begin with
Completed-GMT/Completed-Local stamps.
