Created-GMT: 2026-12-02 01:30:00 GMT
Created-Local: 2026-12-02 08:30 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: port touch time-scrubbing to the Android earth_moon app

Role: C/SDL3 engineer (macOS host; Android emulator myandroid running; adb at
~/Library/Android/sdk/platform-tools/adb; mise via `zsh -ic`)

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-scrubdroid (detached at master).

## Reference implementation (read first)
tools/earth-moon-ios/main.c — the time-scrub interaction landed and reviewed there:
horizontal drag scrubs the 120-frame record loop, tap pauses/resumes, two-finger
vertical drag adjusts rate 0.25x-4x, explicit bool finger_active[2] slot tracking
(NOT -1 sentinels — SDL_FingerID is unsigned; that exact bug was caught in review),
FINGER_CANCELED handled, sample clamped <=119, build enforced with
-Werror=tautological-compare -Werror=type-limits.

## Goal
The same gestures on the Android app (tools/earth-moon-app/main.c), which currently
replays frameNNN.bin without input:
1. horizontal drag scrubs the loop (same mapping),
2. tap pauses/resumes,
3. two-finger vertical drag adjusts rate (same clamp),
4. events consumed in the existing serialized SDL loop (SDL renders Android touch as
   finger events; mouse works on the emulator too),
5. letterbox/scale logic unchanged; no hardcoded viewport assumptions.

## Gates (exact outputs)
1. Rebuild via tools/earth-moon-app/build.sh scene (apksigner PASS), adb install -r,
   launch; APP_FRAME PASS resumes as before.
2. Scrub verification WITHOUT touch injection: drive the gestures with
   `adb shell input swipe`/`input tap` sequences (emulator supports input injection —
   unlike simctl): tap → paused (frame index stops advancing across samples), swipe
   left/right → sample jumps backward/forward, capture logcat DaoApp lines as evidence
   (add a LOG line on scrub/pause state change mirroring the iOS one, e.g.
   APP_SCRUB position=% playing=% rate=%).
3. Screen-off/screen-on still recovers (one cycle) — lifecycle untouched.
4. bb probe:jolt-wgpu green (exports 22); symbol audit unchanged (no C-ABI changes).
5. tools/earth-moon-app/README.md updated (plain language): the gestures + the same
   records-scope note (camera orbit/zoom needs live encode, stage-3).

## Constraints
- No C-ABI changes; no src/cljc/, docs/ (except your README) changes.
- tools/earth-moon-app/ is yours (main.c, README.md; build.sh only if the -Werror
  enforcement flags need adding to its main.c compile — add them, mirroring iOS).
- FOREGROUND only, explicit timeouts; commit on the worktree (report SHA); backup diff
  /tmp/android-scrub.patch; no push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
