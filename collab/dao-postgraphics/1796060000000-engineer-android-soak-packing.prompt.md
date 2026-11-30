Created-GMT: 2026-12-01 05:10:00 GMT
Created-Local: 2026-12-01 12:10 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W5 finish — Android full-app lifecycle soak + interpreter-mode packing report

Role: Android/Clojure engineer

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-soak (detached at master — check
`git log --oneline -1`; expect master with the live-encode and iOS docs). Emulator
myandroid is local and running; adb at ~/Library/Android/sdk/platform-tools/adb; mise
under `zsh -ic`. The Datom app is installed (world.datom); rebuild per
tools/earth-moon-app/build.sh if needed.

## Spec
docs/design/dao.postgraphics.wgpu.md §9 W5: "full-app mobile soak (backgrounding, surface
churn); interpreter-mode packing measurements with the one-time full-scene pack report
visible (no threshold — regression visibility)." Read §8.2 (threading/GC constraint) and
§3.4/§7.1 (publication laws) as context.

## Part 1 — Android lifecycle soak (falsifiable campaign)
Drive the installed Datom app through a mechanical soak and assert invariants:
1. Cycles: >= 30 rounds of {HOME → recent-apps-switch (at least one other app) → return,
   screen-off/on, rotation lock is portrait so skip rotation}; plus >= 5 low-memory
   simulations if adb supports (`adb shell am send-trim-memory` levels).
2. Instrumentation: capture `adb logcat -s DaoApp:I` per cycle; assert per cycle:
   SURFACE attach result=OK after each foreground, APP_FRAME PASS resumes within 5s of
   foreground, zero APP_EXIT FAIL, zero GPU ERROR, epoch/attach counts consistent
   (attach count == foreground count), no memory leak signal (dumpsys meminfo stable
   within +15% across the campaign).
3. Deliverable: a runnable campaign script (tools/earth-moon-app/soak.sh) with a summary
   line (cycles, failures, max-resume-latency, meminfo delta) + the campaign log from
   YOUR run. The script must be re-runnable by the owner.
4. Any failure: diagnose to root cause; if the fix is small and safe (app-side), apply it
   and re-run; otherwise report with evidence and STOP (no speculative fixes to
   native/jolt-wgpu).

## Part 2 — Interpreter-mode packing report (measurement, no threshold)
Produce the one-time full-scene pack measurement, VISIBLE as a report line:
1. Measure, on the HOST (mac) Jolt interpreter mode, the one-time full-scene pack for
   earth_moon: lower+encode of the complete scene (the pack that static resources come
   from) — wall-clock ms + breakdown (lower / pack / encode) using the existing
   encode path; report median of 5 runs.
2. Also measure the on-device encode wall-clock (the gate-4 live-encode path, tick 0)
   — median of 3 — as the interpreter-multiple data point the design wants visible
   (§10.1's 10-30x expectation vs the 2ms native budget).
3. Deliverable: the measurement script (tools/earth-moon-app/pack-report.sh or extend
   live-encode tooling) + the report lines pasted in your log. NO threshold assertions —
   visibility only, per the spec.

## Constraints
- No C-ABI changes; no src/cljc/ changes; native/jolt-wgpu untouched unless a soak
  failure's root cause provably lives there (then STOP and report instead).
- tools/earth-moon-app/ + tools/chez-android.md (soak/live steps) may be edited; docs/
  otherwise untouched.
- FOREGROUND only, explicit timeouts; do not background any lane.
- Commit on the worktree (report SHA); backup diff /tmp/soak-packing.patch. No push.

## Gates (exact outputs)
1. soak.sh runs green for the full campaign (paste the summary line + failure count 0
   or the diagnosed failures).
2. Pack report lines pasted (host median breakdown; on-device median; the visible
   interpreter multiple).
3. dumpsys meminfo table first-vs-last cycle.
4. cargo/bb gates unaffected: `bb probe:jolt-wgpu` green (exports 22).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
