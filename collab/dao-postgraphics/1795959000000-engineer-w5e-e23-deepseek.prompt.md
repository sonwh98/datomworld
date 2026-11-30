Created-GMT: 2026-11-30 10:45:00 GMT
Created-Local: 2026-11-30 17:45:00 +07
Coding-Agent: deepseek
Session-ID: 59b9899c-1339-46db-83b2-79dfd9358231
# Task: W5-E E2/E3 completion — earth_moon offscreen render on the Android emulator

Role: Android/systems engineer (implementation continuation; codex/agy unavailable —
disclosed deviation per the orchestrator; the E1 phase and W5-A probe were codex work).

## Working directory
Local mac worktree /Users/sto/workspace/datomworld (main tree, master 7823045e+). The
emulator (myandroid, API 36 arm64-v8a) is RUNNING locally; adb at
~/Library/Android/sdk/platform-tools/adb.

## Verified so far (by prior engineers + the orchestrator)
- E1 DONE: jolt v0.8.32 runs on the emulator as the shell user — self-contained at
  /data/local/tmp: w5e-jolt (sha256 b80f4344...) + bundled libs in w5e-lib/
  (LD_LIBRARY_PATH) + w5e-e1.clj; runs with HOME=/data/local/tmp;  exit 0.
- W5-A DONE: the wgpu cdylib cross-builds for aarch64-linux-android and the probe
  initialized Vulkan (MoltenVK passthrough) on this emulator.
- The earth_moon encode path works on macOS: src/cljc/datomworld/demo/earth_moon_mac.cljc
  (encode via dao.postgraphics.binary + math + packing) produces the frame bytes the
  wgpu cdylib consumes.

## Your job — E2/E3
**E2**: push the W5-A cross-built libjolt_wgpu.so (find it in the worktree
/Users/sto/workspace/datomworld-pt-android/native/jolt-wgpu/target/aarch64-linux-android/release/
— or rebuild with the documented NDK recipe in native/jolt-wgpu/probes/android/README.md)
to the emulator, re-run the W5-A probe via adb shell (HOME=/data/local/tmp) to confirm
Vulkan init in the current layout.
**E3 — the milestone**: run the earth_moon encode ON-DEVICE under jolt:
push the encode closure's source deps (earth_moon_mac.cljc + dao.postgraphics.binary +
math + packing .cljc sources) to /data/local/tmp, run w5e-jolt with a small driver .clj
that encodes one earth_moon frame to a file; then push that frame to the cdylib render
path (the W5-A probe's offscreen render accepts a framebuffer — adapt minimally or use
the probe's clear/fill with the frame as texture — your call, document); readback
on-device and pull the pixel evidence.

## Constraints
- No Termux, no APK. Everything under /data/local/tmp.
- The 18-symbol ABI frozen.
- adb is LOCAL on this machine (darkstar) — direct adb shell commands.
- Do NOT touch: master tracked files, other seats' files, docs/, deps.edn.
- STOP per phase with adb evidence; genuinely blocked = STOP with exact blockers.

## Gates
E2: probe Vulkan-init PASS via adb shell (paste output).
E3: on-device render: earth/moon pixel evidence pulled from the emulator (paste the
checksums/bytes + the readback assert results). JVM: earth-moon-mac-test green
(encode-path unchanged on mac).
Report per-phase. Begin with Completed-GMT/Completed-Local stamps.
