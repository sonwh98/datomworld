Created-GMT: 2026-11-30 00:35:00 GMT
Created-Local: 2026-11-30 01:35:00 +07
Coding-Agent: deepseek
Session-ID: f83c786d-f203-43b5-8e21-6754aa3b34cb
# Task: adversarial review — resizable-window slice (worktree /Users/sto/workspace/datomworld-pt-resize, committed 3b7caa36ba48e6d387d064ecf6988b99481ca1db)

Role: Review (adversarial). Author: codex gpt-6.1-sol (independent family).

Review the commit (diff vs 0930ee38: sdl3.jolt resizable flag + WINDOW_RESIZED extraction +
SetWindowSize, window_resize.cljc pure mapping + test, three demo integrations, --resize-at
machine gate). Spec: r4 §4.4 (acquisition outcomes/resize), §2.1-5 (coordinate-space
publication), SDL 3.4 SDL_events.h + SDL_video.h ground truth.

Checklist (cite file:line):
1. WINDOW_RESIZED parse: offsets 8/16/20/24 (timestamp/windowid/w/h) vs SDL_events.h — the
   signed w/h claim; no other event types misparse.
2. gpu/resize wiring: crate reconfigure + depth recreation invoked with PHYSICAL pixels
   (retina/DPI honesty — state the simplification if logical sizes are used).
3. Metrics/viewport: earth_moon camera aspect live (not cached); postgraphics overlay
   centering at the new extent; input coordinate-space-change before resized pointer packets.
4. Skip-semantics interaction: resize events don't consume the scripted budget or trip the
   consecutive-skip cap.
5. Run yourself: JVM window-resize suite + earth-moon-mac-test (bash -lc clojure runs from
   the worktree). The orchestrator's live run: RESIZE physical=[1000 700], overlay/readback
   PASS at 1000x700, exit 0 — treat as reported evidence, not re-executable here.
6. Any new defects (esp. resize-during-retry, double-resize, context-loss paths).

Verdict: APPROVE (commit+merge) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
