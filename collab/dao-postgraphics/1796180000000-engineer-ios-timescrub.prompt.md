Created-GMT: 2026-12-01 13:10:00 GMT
Created-Local: 2026-12-01 20:10 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: iOS demo — touch time-scrub interactivity (records-scoped, no encoder needed)

Role: C/SDL3 engineer (macOS host, simulators available)

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-scrub (detached at master).

## Context — read first
The previous interactive lane (collab/dao-postgraphics/1796160000000-engineer-ios-interactive.gpt-6.1-sol.stdout.log,
same directory) established: camera orbit requires live re-encode with the new camera
(records hold CPU-transformed vertices), and iOS live encode needs Jolt's hosted Clojure
integration which the iOS Chez setup does not yet provide (that is a FUTURE slice:
W0b stage-3). It correctly removed its exploratory input-only change and stopped.

What the current records DO support: frameNNN.bin (120 files, 8-second loop) is a
complete pre-transformed animation. Any frame of it can be replayed at any time —
so TIME-SCRUB interaction is fully expressible today.

## Goal
Make the iOS demo scrubbable with touch, inside the existing replay path:
1. **Horizontal drag scrubs scene time**: finger x maps to the loop position
   (x → tick offset within the 120-frame loop); dragging moves the animation
   proportionally (forward/backward).
2. **Tap toggles play/pause** of the loop.
3. **Two-finger drag vertically adjusts playback rate** (0.25x–4x), or pinch adjusts
   rate — pick one, document it.
4. Everything stays in the existing serialized SDL loop (event → scrub state → next
   replay frame), no threads, no callbacks.
5. Subtle HUD affordance: a thin scrub-position bar at the bottom of the scene (drawn
   via the same record path — a fill-rect draw appended, or native overlay if appending
   a 2D record is not possible in the replay path — choose honestly and document).

## Gates (exact outputs)
1. bb demo:earth-moon-ios --frames 0 PASS; drag visibly scrubs the animation both
   directions; tap pauses/resumes (screenshots at loop start / mid / paused saved under
   build/demo/earth-moon-ios/scrub/ and described).
2. Default bb demo:earth-moon-ios (no flags) still passes its oracle.
3. mac demo unaffected: bb demo:earth-moon-mac --frames 60 --auto-close PASS.
4. bb probe:jolt-wgpu green (exports 22 — the default android/mac scripts are the
   oracle); NO C-ABI changes.
5. tools/earth-moon-ios/README.md updated (plain language): gestures, what is
   records-scoped (scrub) vs what needs stage-3 live encode (camera orbit, zoom).

## Constraints
- No src/cljc/, native/jolt-wgpu/, docs/ (except your README) changes. No deps.edn.
- tools/earth-moon-ios/ is yours. tools/earth-moon-app/ (Android) untouched.
- FOREGROUND only, explicit timeouts; commit on the worktree (report SHA); backup diff
  /tmp/ios-scrub.patch; no push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
