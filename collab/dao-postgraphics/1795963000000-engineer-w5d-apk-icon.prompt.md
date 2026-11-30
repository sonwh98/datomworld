Created-GMT: 2026-11-30 08:55:00 GMT
Created-Local: 2026-11-30 15:55:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W5-D — the earth_moon demo as a launchable app icon on the Android emulator

Role: Android systems engineer

## Working directory
Local mac worktree /Users/sto/workspace/datomworld-pt-apk (detached at origin/master
13f79448 — includes everything: the merged stack, the bb demo:earth-moon-android task,
the W5-A Android cross-build, the emulator booted (myandroid AVD, API 36 arm64-v8a, host
GPU; adb at ~/Library/Android/sdk/platform-tools/adb). mise trust first. bb build:jolt-wgpu
first (the dylib must be fresh). Metal/display access available — RUN and EYEBALL the app
(the screen is unlocked; the owner will also check visually).

## Goal (THE milestone)

The earth_moon demo becomes a **launchable app icon on the emulator home screen**: tap the
icon → the app opens → the lit, textured earth/moon scene renders live in the app window →
home button backgrounds it → relaunch resumes. This is the windowed-Android rung (r4 §8
Android row; the offscreen rung is complete).

## The honest architecture (design r4 §8 Android row)

- **SDL3 for Android** cross-built for aarch64-linux-android (NEW build — SDL3 has native
  Android support: its Android entry lives in SDL_android; the standard pattern is an APK
  wrapping SDLActivity, or SDL3's own minimum-activity template).
- The app: AndroidManifest.xml (launcher activity + app icon), the SDL3 Android java shim,
  libSDL3.so + libjolt_wgpu.so + any jolt deps in the APK's lib/arm64-v8a/, the demo assets
  (converted .rgba textures) in the APK assets or pushed to app-internal storage.
- The Chez/jolt runtime question: the E1/E3 milestone ran jolt via adb shell. For the APP,
  the same self-contained jolt binary can be bundled in the APK lib dir and spawned from the
  activity (Runtime.exec) OR the scene can be pre-encoded on the mac and the app renders the
  pre-encoded frame through the cdylib — the SECOND is the minimal honest milestone: the
  app renders the earth_moon scene from bundled encoded-frame assets through the cdylib,
  animating via tick. The full jolt-in-app runtime can be a follow-up (document the choice).
- App icon: a simple earth/moon icon PNG (generate or draw programmatically — no external
  asset dependencies).

## Build system choice (yours, documented)

- NO Gradle if avoidable: the build-tools 36.1.0 (aapt2, d8, apksigner, zipalign) + the NDK
  can build a minimal APK manually (aapt2 compile/link, javac/d8 for the activity classes,
  apksigner sign with a debug keystore via keytool). This keeps the toolchain minimal and
  matches the repo's no-Gradle style. If manual APK assembly proves too gnarly, Gradle is
  acceptable — document.
- Debug keystore: generate once (keytool), reuse.

## Phases (STOP after each with findings; continue if clean)

**D1 — SDL3 for aarch64-linux-android**: fetch/build SDL3 (release tarball) for Android
(aarch64) with the NDK — libSDL3.so. Verify with a trivial native test that SDL3 initializes
video on the emulator INSIDE an app context (this may need the app shell from D2 — sequence
flexibly: D1 may produce the lib + a documented manual test path).
**D2 — the minimal app**: AndroidManifest + launcher activity (the SDL3 app template —
SDLActivity subclass or native activity) + the icon; builds to an unsigned-then-signed APK;
installs on the emulator via adb install; LAUNCHES from the icon; shows the SDL window.
**D3 — earth_moon in the app**: the lit textured earth/moon scene renders live in the app
window (the encoded-frame assets bundled; render through the cdylib in the app's lib dir;
animate via tick — the same encode path as the terminal demo, driven from the SDL frame
loop). Home/relaunch works.
**D4 — polish**: app label "dao.postgraphics", icon polish, clean exit, document the
launch+run in docs/demo/mac-terminal.md (Android section update).

## Gates (report exact outputs + EYEBALL description per phase)

D1: SDL3 builds for aarch64-linux-android (libSDL3.so + java shim).
D2: the APK installs via adb install; the icon appears on the emulator home screen; tap
launches the app (eyeball + screenshot if possible).
D3: the earth_moon scene renders live in the app window (eyeball: earth/moon visible,
lit, textured; describe what you see).
D4: apksigner verify PASS; the icon/label present.
All existing gates stay green (mac demos, native probes, JVM suites).

## Constraints
- The 18-symbol ABI frozen. The W5-A cross-built crate is the GPU engine.
- NO runtime JPEG decode (the converted .rgba assets are the texture path — bundle them in
  the APK assets and copy to internal storage at first run, or read from the APK directly).
- The full jolt-in-app runtime is a FOLLOW-UP (document): the D3 milestone may pre-encode
  frames on the host and bundle them, rendering through the cdylib — the honest minimal
  app. The full live-encode-in-app is a later phase (document the choice).
- Do NOT touch: src/cljc (except earth_moon_mac.cljc if the encode needs a tiny export
  tweak — document), voxel_input.cljc, input-gui files, deps.edn, docs/ (the mac-terminal
  Android section update at D4 is allowed).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
