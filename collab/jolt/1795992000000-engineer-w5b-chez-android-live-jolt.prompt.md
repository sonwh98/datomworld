Created-GMT: 2026-11-30 13:40:00 GMT
Created-Local: 2026-11-30 20:40 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W5-B — Chez Scheme on Android: live Jolt encoding on-device

Role: Scheme/C + Android NDK engineer

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-w5b (detached at master — check `git
log --oneline -1`; expect the Datom app + real-textures state). Emulator myandroid is
local and running; adb at ~/Library/Android/sdk/platform-tools/adb. mise toolchains
resolve under `zsh -ic`. A prior Chez cross-build spike script exists at /tmp/w5b-run.sh
(clones ChezScheme v10.4.1, configures --machine=tarm64le --toolprefix=aarch64-linux-android21-,
NDK 27 at ~/.local/share/mise/installs/android-sdk/1.0/ndk/27.0.12077973) — check whether
/tmp/chez-android already has a built `bin/*/scheme` and reuse rather than rebuilding.

## Context
The Datom app currently replays 120 pre-recorded frames (encode.clj, 8-second loop).
W5-E proved Jolt+Clojure encode runs on-device via the adb pipeline with bundled bionic
libs. The missing rung: a Chez Scheme (tarm64le) binary that RUNS on the emulator, so
Jolt can execute live on-device — arbitrary scene time instead of the 8-second loop.
Jolt is known to run and build for Android; consult the jolt documentation when needed.

## Milestone (scoped, demo-grade is fine)
1. Build Chez Scheme 10.4.1 tarm64le (cross, NDK 27, android21+); document the exact
   recipe in tools/w5b/README.md (or docs/ if more apt — do NOT edit other docs).
2. Push the scheme binary + its boot heap (.boot) + needed .so files to the emulator;
   verify `(display "hello")` runs under adb shell (W5-A-style probe). If it needs the
   bundled bionic libs trick from W5-E, reuse that pattern.
3. Run a minimal Jolt expression live on-device through that scheme (load the jolt
   sources from the worktree push, evaluate e.g. a scene/lowering call or a small
   arithmetic/vectors proof) — enough to demonstrate LIVE Clojure-on-Jolt evaluation,
   not the recorded replay. Exact passing expression + output in the report.
4. If steps 1-3 pass cleanly AND time permits: wire the on-device scheme into a live
   encode of one earth_moon frame (the W5-E encode path but running under Chez), else
   STOP after 3 and report. Do NOT integrate into the APK app — this is the adb-pipeline
   rung; app integration is a later slice.

## Constraints
- No changes to src/cljc/, native/jolt-wgpu ABI, tools/earth-moon-app/, demo/, deps.edn.
  New files under tools/w5b/ (+ worktree-local scratch). The worktree's bb tasks may be
  ADDITIVELY extended only if genuinely needed.
- mise toolchains only. FOREGROUND only, explicit timeouts, no backgrounding.
- Commit on the worktree (report the SHA); backup diff /tmp/w5b.patch. No push.

## Gates (report exact outputs)
1. Cross-build recipe documented and reproducible (paste the build lines + `file` output
   of the scheme binary).
2. adb shell probe: hello-world passes (paste output).
3. Live Jolt expression on-device passes (paste expression + output).
4. (stretch) live encode of one earth_moon frame on-device via Chez: paste the frame
   summary/readback line.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
