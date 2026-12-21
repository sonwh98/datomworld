# Earth/Moon launcher app (Android)

A regular Android app, with a launcher icon, that runs the portable Earth/Moon
demo. Launching it starts the animation; a drag turns the orbit camera; a tap
pauses it. Verified on an aarch64 API 36 emulator; not yet run on a real device.

## What renders

The scene is the portable cljc earth-moon program
(`src/cljc/datomworld/demo/earth_moon_scene.cljc`), run on-device by jolt and
encoded through the same jolt-wgpu batch ABI the macOS and Windows demos use.
Every pixel on the screen is a wgpu swapchain present to the app's SurfaceView.
Kotlin draws nothing and computes no camera or scene math: it is the host
boundary only (`MainActivity.kt`, `Native.kt`).

| Law column | Where it lives |
| --- | --- |
| Activity lifecycle, launcher icon, fullscreen SurfaceView | `app/src/main/java/world/datom/earthmoon/MainActivity.kt`, `res/` |
| Surface creation and handoff (Surface -> ANativeWindow -> attach_surface) | `native/host_shim.c` (`surfaceCreated`, `attach_window`) |
| Touch-fact delivery (MotionEvents -> normalized pointer packets) | `MainActivity.kt` (`onTouchEvent` forwards raw facts), `host_shim.c` (queue), `relay_stub.c` (`jolt_relay_input_poll`) |
| Process and thread management, jolt and cdylib loading | `host_shim.c` (`start`, `spawn_child`, `render_main`) |
| Every frame, swapchain present, camera and scene response, shaders, draw calls | `demo/earth_moon_android.jolt` and the shared program, through `libjolt_wgpu.so` |

No frame is read back and no image is copied to the screen by the app. The
readback oracle stays offscreen-only.

## Process model (v1 transport accommodation)

jolt for Android is a PIE executable, not a shared library, so the app process
cannot load it. The program therefore runs as a child process of the app:

```
  app process  world.datom.earthmoon                    jolt child process
  ┌─────────────────────────────────────────┐           ┌───────────────────────────────┐
  │ MainActivity (Kotlin, UI thread)        │   exec    │ demo/earth_moon_android.jolt  │
  │   SurfaceView ─► ANativeWindow ──┐      │ ────────► │ dao.postgraphics.wgpu         │
  │   onTouchEvent ─► pointer facts ──┤     │           │   └► libjolt_wgpu_relay.so    │
  │ libearthmoon_host.so (JNI)        │     │   Unix     │        the cdylib's 23       │
  │   render thread ◄─────────────────┘     │ ◄─socket─► │        exports, framed       │
  │     libjolt_wgpu.so (the real cdylib)   │  (SOCK_STREAM) │        and two host calls │
  └─────────────────────────────────────────┘           └───────────────────────────────┘
```

The relay (`native/relay_protocol.h`) moves bytes and return codes and nothing
else. Each ABI call is one local socket round trip, which is fine for this demo.
The long-term shape is a direct cdylib path once jolt ships a shared-library
Android build.

The surface belongs to the host. The app process takes the SurfaceView's
surface as an `ANativeWindow`, and the shim keeps the real wgpu surface bound
to it on one dedicated render thread (the cdylib requires every surface call on
the thread that attached). The program asks for a window surface without ever
holding the pointer: its attach carries zero and the shim binds the live window.

## Layout

    settings.gradle.kts, build.gradle.kts, gradle.properties   AGP 8.11.1, Kotlin 2.2.20, Gradle 8.14
    app/build.gradle.kts            targetSdk 36, minSdk 28, arm64-v8a, extracted native libraries
    app/src/main/AndroidManifest.xml
    app/src/main/java/.../MainActivity.kt   Activity + SurfaceView; raw pointer facts only
    app/src/main/java/.../Native.kt         the JNI boundary
    app/src/main/res/                       adaptive launcher icon, strings, fullscreen theme
    native/relay_protocol.h                 wire contract and the ABI function table
    native/jolt_wgpu_abi.h                  prototypes of the real cdylib
    native/relay_stub.c          -> libjolt_wgpu_relay.so   (loaded by the jolt child)
    native/host_shim.c           -> libearthmoon_host.so    (loaded by the app)
    build.sh                                 builds everything into build/android-launcher/

Nothing binary is kept in this directory; `build.sh` stages every native
library, the program archive and the APK under `build/android-launcher/`.

## Build and run

    bash tools/earth-moon-launcher-app/build.sh            build the APK
    bash tools/earth-moon-launcher-app/build.sh install    ... and adb install it
    bash tools/earth-moon-launcher-app/build.sh run        ... install, then launch

Inputs and their overrides are listed at the top of `build.sh`. Two need
saying here:

- `ANDROID_JOLT` / `ANDROID_JOLT_LIBS` are the jolt aarch64-android release
  executable (v0.8.32) and the Termux-built libraries it needs. The script
  ships jolt as `libjolt.so` (the installer only extracts `lib*.so`) and
  renames its ncurses dependency with a same-length edit of the soname
  (`libncursesw.so.6` -> `libncursesw_6.so`), printing the sha256 before and
  after.
- Converted textures are optional, and the default build does not include
  them: `EARTHMOON_ASSETS` defaults to this tree's `build/assets`, which
  `bb assets:earth-moon-rgba` fills. Point it at a directory holding
  `earth_1024.rgba` and `moon_512.rgba` (for example the main checkout's
  `build/assets`) and the app ships them; otherwise the program uses its
  procedural textures. The build log says which it packed.

Do not run the build under `mise exec`: the repository's pinned Rust lacks the
`aarch64-linux-android` target the cdylib needs. The script puts rustup's
stable toolchain first on `PATH`.

Diagnostics: the shim logs under the logcat tag `EarthMoon`; the program's
output goes to `files/home/jolt.log`
(`adb shell run-as world.datom.earthmoon cat files/home/jolt.log`).

## Lifecycle

- **Launch**: the activity extracts `assets/program.zip` into `files/home`
  (once per program version), starts the relay and the jolt child, and hands
  the surface over. The screen stays black until the program presents its
  first frame.
- **Background**: the surface is released on the render thread before
  `surfaceDestroyed` returns; the program keeps running and idles. On return a
  new window is adopted and the swapchain is bound to it again.
- **Rotation**: the activity handles configuration changes itself, so the
  surface is resized in place and the program resizes the swapchain.
- **Back**: launched from the icon, Back moves the app to the background
  (Android 12 and later do not finish a launcher app on Back), which leaves the
  program running and idle, as after Home. Started with `am start` instead, Back
  finishes the activity and the shim stops the child in `onDestroy`.
- **Dismissed from Recents, or killed by the system**: the app process goes
  away and the child exits as soon as the host's socket closes. No jolt process
  is left behind.

## Orbit input

The driver opens the shared input controller with `{:drag-action :orbit}`: a
one-finger drag turns the orbit camera (yaw on the horizontal component, a
pitch clamped to +/- 1.2 rad on the vertical one) while time keeps animating,
and a tap toggles play/pause. Gesture recognition is `dao.gui.event`'s pan
recognizer running inside the program; the app only forwards pointer facts.
With the default drag action the same controller scrubs time, which is what
the desktop demos do.

## Known limitations

- **Start-up latency.** Measured on the emulator: about 41 s from launch to the
  first frame with no compile cache, and 7-8 s with a cache, both under host
  load (15 min average 15 on 8 cores); 2-3 s with a cache on an idle host. jolt's
  AOT cache (about 14 MB) lives under `files/home/.jolt`. The screen is black
  meanwhile. A rebuilt program archive changes `program.version`, which wipes
  the cache: every new build pays the cold start once.
- **Emulator only.** Not run on a real device. All eight bundled native
  libraries have 16 KB-aligned LOAD segments (the cdylib is linked with
  `-z,max-page-size=16384`; `build.sh` checks it), but the emulator runs 4 KB
  pages, so the 16 KB case is met on paper and untested.
- **The program is not stopped by Back or Home.** It idles without a surface
  (polling about ten times a second) until the task is dismissed from Recents
  or the system kills the process.
- **Pitch limit looks down the Earth's pole.** At one limit the camera faces
  the pole, where the equirectangular map is stretched: the northern continents
  smear toward the bright polar cap. The procedural textures pinch harder there.
  The fixed base camera never shows that pole.
- **One finger.** Two-finger twist is not bound: `step-transform` emits the
  rotation value, but the controller declares a pan, not a transform.
- **The first launch of a new build compiles the program.** jolt's AOT worker
  writes its cache under the app's home directory.
- **Launching by tap on the emulator.** On the API 36 emulator's Pixel Launcher a
  tap on the round image of an All apps icon did nothing, for Earth Moon and for
  system apps alike; a tap on the label under the icon, or on the icon in the
  prediction row, launches. This was seen with injected taps only, and the
  cause was not found.
