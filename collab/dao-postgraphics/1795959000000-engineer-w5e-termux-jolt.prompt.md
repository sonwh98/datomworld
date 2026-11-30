Created-GMT: 2026-11-30 01:45:00 GMT
Created-Local: 2026-11-30 08:45:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W5-E — jolt + earth_moon rendering on the Android emulator via Termux

Role: Android/systems engineer

## Working directory
Local mac worktree /Users/sto/workspace/datomworld-pt-android (origin/master 19f763f1+ —
includes everything: the native crate with the Android cross-build (W5-A verified
on-emulator via Vulkan/MoltenVK), the demos, the docs).

## Environment (ready)
- The emulator "myandroid" is BOOTED (API 36, arm64-v8a) on this machine; adb at
  ~/Library/Android/sdk/platform-tools/adb. Guest: vulkan.ranchu.so + GLES 3.0 translator;
  wgpu Vulkan/MoltenVK passthrough verified by the W5-A probe.
- The W5-A cross-built artifacts may still be in the worktree's target dir; the W5-A
  probes/android/README.md documents the cross-build recipe.

## Goal

earth_moon offscreen rendering on the emulator through the full Clojure stack:
jolt (Clojure-on-Android) runs the scene -> lowers -> encodes -> the cross-built wgpu
cdylib renders offscreen -> readback verified on-device.

## Phases (STOP after each with findings; continue if clean)

**E1 — Termux on the emulator**: download the Termux APK (from F-Droid or the GitHub
releases — network available on this mac; adb install the APK; launch it). Verify a shell
in the Termux environment works (run-as com.termux or input-based interaction — pick the
most scriptable path; Termux also supports adb input into its terminal).

**E2 — jolt arm64 in Termux**: get the jolt Android arm64 binary into Termux
(the jolt releases page publishes jolt-<ver>-aarch64-android.tar.gz; download INSIDE
Termux via curl/pip or push via adb into the Termux home) and run a trivial Clojure
expression. This proves Clojure-on-Android per the jolt README's Termux support.

**E3 — the wgpu cdylib into Termux**: push the cross-built libjolt_wgpu dylib
(aarch64-linux-android from W5-A) + its probe into Termux, and run the W5-A probe inside
the Termux environment (or directly via adb shell as before) — confirm Vulkan init in
this context.

**E4 — earth_moon offscreen on-device**: push the demo prerequisites (the earth_moon_mac
CLJC + binary.cljc encode path run under jolt-in-Termux), encode a frame, push the encoded
bytes + the wgpu cdylib calls through the same FFI path (jolt.ffi on Android per the
CHANGELOG's bionic FFI fixes), render offscreen, readback on-device, and verify the
earth/moon pixels. THIS IS THE MILESTONE: the earth_moon scene rendered by dao.postgraphics
.wgpu on the Android emulator through Clojure.

## Constraints
- The 18-symbol ABI is frozen; the cdylib is the W5-A cross-built one (rebuild only if
  Termux's bionic version requires different linkage — report if so, do NOT silently
  rebuild with different symbols).
- NO Gradle/APK/window work this phase (deferred rung).
- STOP after each phase with findings; continue only if the phase is clean. If a phase
  is genuinely blocked (e.g. Termux policy limits), STOP the whole slice with the exact
  blockers and what a future run needs.
- Long timeouts on downloads. adb device interaction at will.

## Gates
Per-phase outputs pasted (Termux shell outputs, probe outputs, the final on-device
readback checksum + earth/moon pixel evidence). Native mac gates stay green.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
