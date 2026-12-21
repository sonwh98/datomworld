Created-GMT: 2026-12-20 17:35:00 GMT
Created-Local: 2026-12-21 00:35:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (resume engineer-bootstrap 430a3d7a)

# Task: Android launcher app — the earth-moon WGPU animation as a real app, with gesture rotation

Role: Android Systems Engineer
Implementers:
- Model: GLM-5.4 (resume engineer-bootstrap session 430a3d7a — you hold all context) | Status: active

## OWNER DIRECTIVE (verbatim intent)
"I want the animation to have a launcher on android like a regular android app. launching it should start the animation and gesture should rotate the earth moon system."

A regular Android app: launcher icon in the app drawer, tapping it launches fullscreen, the earth-moon WGPU animation renders LIVE ON SCREEN (not offscreen readback), and drag gestures rotate the earth-moon system (camera orbit).

## THE LAW (binding — owner directive 2026-12-21, verbatim: "Kotlin should only be used to implement algebraic effects at the host boundary / the rendering should be completely done in WGPU")

Division of labor — every line of the app must fit one of these two columns:

| Kotlin (host effects ONLY) | WGPU (ALL rendering) |
|---|---|
| Activity lifecycle, launcher icon, fullscreen SurfaceView | Every pixel of the earth-moon scene, every frame |
| Surface creation/handoff: SurfaceView Surface → ANativeWindow → attach_surface | Swapchain present to that ANativeWindow each frame |
| Touch-fact delivery: MotionEvents → normalized :input/pointer packets (raw facts only) | Camera/scene response computed by the portable program from those facts |
| App process/JNI threading, jolt + cdylib loading | All shader execution, all draw calls, all state |

FORBIDDEN anywhere in the app: Skia/dart:ui/Canvas scene drawing, Kotlin-side camera or scene math, GPU-less compositing of scene content, software blits of rendered frames to the display (the readback oracle stays offscreen-only; on-screen pixels come from wgpu present). The scene is the portable cljc earth-moon program via jolt-on-device → batch ABI; a hand-built Kotlin/Dart renderer of the scene is FORBIDDEN. Host-side additions allowed: the Android window descriptor for attach_surface (ANativeWindow) and the gesture→input-event plumbing (input is data, like §7's observation ports).

## Architecture (v1 — decided from your own survey + artifacts)
- Kotlin app: single launcher Activity (icon in the app drawer), fullscreen SurfaceView.
- JNI: SurfaceView's Surface → ANativeWindow → staged into the ABI's attach_surface (NEW Android window descriptor — host addition, mirroring the win32/mac descriptors in src/surface.rs).
- On-device interpreter: the staged jolt v0.8.32 + Termux libs run the earth-moon program loop in a dedicated render thread (JNI attach discipline per your survey; never block the main thread).
- Gestures: Android MotionEvents → normalized `:input/pointer` packets (pointer id, down/move/up/cancel, position, pressure — the canonical facts per docs/design/dao.gui.event.md §Input) → consumed by the portable interpreter (`dao.gui.event`) whose **existing pan recognizer** produces the drag-rotate camera updates → new batch → present. Do NOT hand-roll gesture detection in Kotlin beyond delivering the raw pointer facts: the pan recognizer (one-finger drag → yaw/pitch) and step-transform (two-finger pinch/twist) are already implemented and tested in dao.gui.event/recognizer.cljc. Verify step-transform's rotation-value emission covers two-finger rotate; if the rotation VALUE itself is missing from its payload, note it as a shared-core gap rather than computing rotation Kotlin-side.
- Presentation: real swapchain to the ANativeWindow (wgpu Surface present per frame — NOT offscreen readback). This is the first on-screen presentation on Android.
- Gradle/build: standard app module with the launcher icon; the cdylib + jolt + libs bundled in the APK (jniLibs/assets) so the app is self-contained — no /tmp staging at launch time.

## Phased deliverables (report M1/M2 status honestly)
- M1: launcher icon → tap → fullscreen live earth-moon animation (wgpu present on the emulator screen). The demo owner can SEE it running.
- M2: drag gesture rotates the system (yaw on horizontal drag; pitch clamped on vertical).
- Both on the emulator (myandroid); a real device is NOT required for this round.

## Constraints
- The portable cljc earth-moon program is the scene of record. If it needs a rotation-input extension (consuming a yaw/pitch event), that is a shared-core change — implement it in cljc so ALL hosts get it (check how the win32/mac demos feed input, mirror that shape); no Android-only scene fork.
- The jolt invalid-recur fix (01080b61f) is merged — master's wgpu.jolt loads on-device now.
- Reuse your staged jolt v0.8.32 + Termux libs; bundle them into the APK.
- The readback cdylib (legacy-abi,test-readback, 23 symbols) is what the demo used; for on-screen PRESENTATION you may need the production surface path — verify which cdylib variant supports attach_surface+present on Android and stage accordingly (the 23-symbol superset contains the frozen 18).
- Emulator myandroid (API 36 arm64, host GPU). Real device NOT required.

## Worktree + build
Branch feat/android-launcher-app off current origin/master (worktree /Users/sto/workspace/datomworld-android-app — create it). The Android project shell (android/, MainActivity.kt, gradlew) exists on master. NO master ops — the app module + JNI + descriptor additions land on the branch; gradle build artifacts stay in the worktree.

## Deliver
Commit(s) on the branch; push; findings -> collab/dao-postgraphics/1797728000000-engineer-android-launcher-app.glm-5.4.findings.md
(header Completed-GMT/Completed-Local/Coding-Agent: glm/Model: GLM-5.4)
— include: APK path, screenshots of the launcher + the running animation + mid-rotation (adb screencap; PNGs), the JNI/surface plumbing summary, exactly which shared-core files changed (if any) and why they are law-compliant, and known limitations. M1 and M2 status stated separately. If the on-screen present path needs a piece the seam lacks, say so plainly — do not fake it with readback-to-screen hacks.
