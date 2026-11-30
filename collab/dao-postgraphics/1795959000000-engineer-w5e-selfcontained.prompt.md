Created-GMT: 2026-11-30 02:00:00 GMT
Created-Local: 2026-11-30 09:00:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W5-E (revised) — earth_moon demo self-contained on the emulator (NO Termux)

Role: Android/systems engineer

## Revised approach (owner direction)

A build of the demo must be SELF-CONTAINED: no Termux, no APK, no emulator-side installs.
The W5-A probe already proved this path: adb push to /data/local/tmp + adb shell execution
with HOME=/data/local/tmp (the probe initialized wgpu Vulkan/MoltenVK that way). The jolt
Android binary is likewise self-contained ("runtime, compiler, and standard library
packaged in a single file"; Android reads $HOME per the CHANGELOG).

## Working directory
Local mac worktree /Users/sto/workspace/datomworld-pt-android (origin/master+ — everything
merged incl. W3 text/paths, real textures, resize, input). bb build:jolt-wgpu works here.

## Goal (revised run book)

earth_moon offscreen rendering on the emulator, self-contained:
1. Push to /data/local/tmp/: the jolt aarch64-android binary, the demo sources
   (earth_moon_mac.cljc + binary.cljc + any requires, as source tree), the cross-built
   libjolt_wgpu cdylib, the converted .rgba textures (bb assets:earth-moon-rgba output),
   the jolt boot files if needed.
2. adb shell with HOME=/data/local/tmp: run jolt with the demo — render the earth_moon
   frame offscreen through the cdylib, readback on-device.
3. Pull the verification (pixel evidence + checksums).

## Phases (STOP after each with findings)

**E1 — jolt self-contained via adb shell**: push the jolt binary + a trivial expression;
run via adb shell with HOME set; capture the output. (The binary is built for bionic per
the changelog — adb shell executes bionic binaries as the shell user. If the binary has
Termux-specific path assumptions, document and adapt: everything must live under
/data/local/tmp.)
**E2 — wgpu cdylib via adb shell**: push the cross-built cdylib + the W5-A probe; run the
probe via adb shell (HOME=/data/local/tmp); Vulkan init on-device confirmed (W5-A
evidence — re-verify in this layout).
**E3 — earth_moon offscreen on-device**: assemble the full self-contained artifact set
(jolt + sources + cdylib + textures + any jolt boot files), run the demo frame offscreen
via adb shell, readback the earth/moon pixels on-device, pull the evidence.

## Constraints
- The 18-symbol ABI frozen (the W5-A cross-built cdylib; rebuild only for linkage fixes —
  report if needed).
- NO Termux, NO APK, NO Gradle. Self-contained artifact set only.
- STOP per phase with findings; genuinely blocked = STOP the slice with exact blockers.
- If jolt's Android binary requires Termux paths fundamentally (despite $HOME being
  settable), STOP the slice and report the exact constraint — that is a valid finding.

## Gates
Per-phase outputs pasted (adb shell outputs, the on-device readback checksum + earth/moon
pixel evidence). Native mac gates stay green (bb build:jolt-wgpu, bb probe:jolt-wgpu,
JVM earth-moon suite).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
