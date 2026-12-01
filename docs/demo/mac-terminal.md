# Mac wGPU Terminal — build & run guide

The `bb demo:*-mac` tasks run the `dao.postgraphics` terminal natively on macOS through the
full stack: Jolt (Clojure on Chez Scheme) → 18-symbol Rust/wgpu C ABI → Metal.
All three demos are self-checking: the final readback asserts actual rendered pixels.

Platform: **macOS only today** (Windows deferred post-W5; Linux has headless build support
for CI lanes). Commands below were verified end-to-end on Apple Silicon.

## Prerequisites (once per clone)

```sh
mise trust                 # trust the repo toolchain
bb bootstrap:jolt          # materialize the jolt toolchain (build/tools/jolt + jolt-env.sh)
bb build:jolt-wgpu         # build the native dylib (build/ is gitignored — required after
                           # every fresh clone AND after any merge touching native/jolt-wgpu)
```

For the earth_moon demo, also build the file-wrapper (reads the converted textures):

```sh
clj -M:antlr-gen --target cpp   # ANTLR C++ parser (build/ artifact)
bb build:jolt-native            # jolt-file wrapper dylib
```

Rust/cargo must be installed (`rustup`); macOS Metal needs no extra packages.

## Demos

### Solid 2D + text + path overlay

```sh
bb demo:postgraphics-mac --frames 300 --auto-close
```

Expected output:

```text
LAYOUT PASS actual= 1
OVERLAY title-glyph= [255 255 255 255] path-fill= [51 204 102 255] path-stroke= [51 102 255 255] assertion= PASS
READBACK offscreen-identical-scene rect= [204 102 51 255] background= [26 51 77 255] pixel= PASS
DEMO frames=120 skipped=0 avg-present-ms=73.65 pixel=PASS overlay=PASS readback=offscreen-identical-scene
```

### Lit, textured earth/moon (3D, Blinn-Phong)

One-time asset conversion (raw RGBA from the JPEGs; sips is macOS-native):

```sh
bb assets:earth-moon-rgba
```

Then run:

```sh
bb demo:earth-moon-mac --frames 600 --auto-close
```

Expected output (real textures):

```text
LAYOUT PASS actual= 1
EARTH_MOON_READBACK tick=0 lit=[18.04 70.65 125.45] shadow=[0.52 2.22 14.74] hemisphere=PASS texture-tint=PASS
EARTH_MOON_MAC frames=600 presented=600 occluded=0 avg-present-ms=75.9 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
```

Without the conversion the demo falls back to procedural textures and prints
`procedural textures (assets not converted; run bb assets:earth-moon-rgba)` once.

### Interactive input (mouse + keyboard through dao.gui.event)

```sh
bb demo:postgraphics-input-mac
```

The rectangle follows your pointer; **space** toggles the clear color; **ESC** or the window
close button exits. Machine-checked variant (scripted packet sequence, no window needed):

```sh
bb demo:postgraphics-input-mac --headless --frames 60
```

Expected: `rect-moved=PASS clear-toggled=PASS pixel=PASS`.

### Resizable windows

All demos accept `--resize-at N W H`: the window resizes itself at frame N and the scene
re-renders at the new extent (surface reconfigure + depth recreation; the readback then
asserts at the new size). Dragging the window edge works the same way via the live resize
event path.

```sh
bb demo:postgraphics-mac --frames 120 --auto-close --resize-at 60 1000 700
```

Expected: `RESIZE physical= [1000 700]` mid-run, overlay/readback PASS at 1000×700.

### ABI layout gate (negative test)

```sh
bb demo:postgraphics-mac --layout-mismatch
```

Expected: `LAYOUT mismatch REFUSED expected=2 actual=1` — the gate refusing a wrong ABI
layout version instead of rendering with mismatched expectations.

## Troubleshooting

- **`jolt.ffi/load-library: cannot load .../libjolt_wgpu.dylib`** — the dylib isn't built in
  this checkout: run `bb build:jolt-wgpu`. `build/` is gitignored, so fresh clones and fresh
  worktrees always need this.
- **Same class of error after a merge that touched `native/jolt-wgpu`** — the dylib is
  stale: rebuild (`bb build:jolt-wgpu`). Symptom example: `-6 pipeline cfg must be followed
  by UTF-8 WGSL (W0a convention)` on a demo that otherwise passes after a rebuild.
- **`jolt-file refused: the wrapper is not built (bb build:jolt-native)`** on earth_moon —
  run the prerequisite chain above (`clj -M:antlr-gen --target cpp` first if ANTLR outputs
  are missing, then `bb build:jolt-native`).
- **Locked screen / covered window** — windowed demos may skip frames (occluded surfaces)
  or abort after the consecutive-skip cap with a clear `Window closed/persistently
  occluded` message. Use `--headless` (input demo) for machine gates; the offscreen
  readback is presentation-independent.
- **`LAYOUT mismatch REFUSED`** — expected output of the `--layout-mismatch` mode: the ABI
  layout gate refusing a deliberately wrong layout version (it is a negative test, not an
  error).
- **Fresh worktrees** — `build/` is gitignored, so rerun the build steps; `jolt-env.sh`
  resolves `JOLT_HOME` per worktree after `bb bootstrap:jolt`.

## Android emulator

```sh
mise trust
bb assets:earth-moon-rgba        # optional: real textures; otherwise procedural
bb demo:earth-moon-android --tick 0
bb demo:earth-moon-android --tick 30
```

Requires Android SDK adb/emulator, the `myandroid` API 36 arm64-v8a AVD,
W5-E's Android Jolt binary and bundled bionic libraries, and the W5-A cross-built
demo/readback build of `libjolt_wgpu.so` (submission uses the frozen eighteen-symbol ABI). Existing W5-E
artifacts under `/data/local/tmp/` can be reused. For a fresh device, set
`ANDROID_JOLT` to the binary, `ANDROID_JOLT_LIBS` to the bundled library directory,
and `ANDROID_WGPU_LIBRARY` to the cross-built cdylib. Defaults use the W5-E local
`/tmp/w5e-e1/` artifacts and
`/tmp/w5e-demo-target/aarch64-linux-android/release/libjolt_wgpu.so`.
The readback image must enable `test-readback`; the production image deliberately
exports only eighteen symbols and cannot perform the demo pixel oracle.
`ADB` overrides adb; `ANDROID_SERIAL` selects an emulator explicitly.
The SDK environment variables are honored with a fallback to `~/Library/Android/sdk`.

The driver starts `myandroid -gpu host` if no emulator is connected, waits for
boot, compares SHA256 before pushing local artifacts and sources, then runs
Clojure lowering/encoding and production-ABI offscreen rendering/readback on-device.
No Android application or Termux installation is required. It generates the
isolated W5-E classpath config on-device; repository `deps.edn` is unchanged.

Expected output ends with:

```text
PHASE encode tick=0
LAYOUT PASS actual= 1
PHASE render tick=0
LAYOUT PASS actual= 1
EARTH_MOON_READBACK tick= 0 ... hemisphere= PASS texture-tint= PASS
W5E_E3_READBACK bytes= 1920000 chk= ...
<sha256>  build/demo/earth-moon-android/earth-moon-gpu-tick0.rgba
EARTH_MOON_ANDROID frames=1 tick=0 textures=real readback=PASS device-pull=ok
```

Without converted assets, `textures=procedural`. Pulled frames are top-first
800×600 RGBA8. `--tick N` uses N/60 seconds of scene time; `--frames N` renders
sequential ticks starting at that tick, encoding and validating every frame.
`--no-pull` keeps readback on-device and reports `device-pull=skipped`.
`--auto-close` is accepted but always leaves the shared emulator running.
Failures exit nonzero: 2 arguments, 3 device/boot, 4 artifacts, 5 encode/render,
6 pull. A missing remote cdylib is pushed automatically when its local source exists.

### Android app (interactive APK)

The offscreen demo above drives a headless cdylib over adb. The installable app
renders the same earth/moon scene in a real window on the emulator through
SDL3 + the production `libjolt_wgpu.so` (ANativeWindow surface, Vulkan), with an
app icon you can launch from the home screen. Details and the record-envelope
format live in [`tools/earth-moon-app/README.md`](../../tools/earth-moon-app/README.md).

Prerequisites: the same Android SDK/adb/emulator via mise as the demo above,
plus `bb assets:earth-moon-rgba` for real textures (otherwise procedural).
One-time per build host: the mise Android SDK + NDK 27 toolchain (`mise trust`).

Build, install, and launch:

```sh
bash tools/earth-moon-app/build.sh scene    # APK at build/android-app/dao-postgraphics.apk
                                            # ("smoke" mode = SDL video-only gate)
~/Library/Android/sdk/platform-tools/adb install -r build/android-app/dao-postgraphics.apk
~/Library/Android/sdk/platform-tools/adb shell am start -n world.datom/.MainActivity
```

Expected: the earth/moon scene renders and animates in portrait (ROTATION_0) with
the same timeline and rotation directions as `bb demo:earth-moon-mac`, real
textures when the `.rgba` assets were converted first, and the launcher icon on
the home screen. The app logcats under the `DaoApp` tag (`SURFACE attach ... OK`,
`APP_FRAME PASS presented=N`); `adb logcat -d -s DaoApp:I` shows them.

Troubleshooting:

- **App exits to the home screen immediately** — check `adb logcat -d -s DaoApp:I`:
  a `GPU ERROR -7 ... NSView` / `SURFACE attach result=FAIL` line means the installed
  APK predates the Android surface path (rebuild + reinstall; `build/` is gitignored,
  so a stale APK from an older tree is the usual cause).
- **Scene rotated 90°** — the build must run in portrait ROTATION_0; a forced
  landscape orientation inside the physically-portrait emulator makes SurfaceFlinger
  rotate the activity (and `adb screencap` hides it). Fixed on master; rebuild if
  you see it.
- **Moon orbits the wrong way** — must match the mac demo's direction; a stale
  landscape-era timeline negation in `encode.clj` caused this (fixed on master).
- **Stale cdylib in the APK** — rebuild the Android cdylib first (`cargo build
  --release --locked --target aarch64-linux-android` via the NDK toolchain, as
  wired in `tools/earth-moon-app/build.sh`), then rerun `build.sh scene`.
- Keep the debug keystore under `build/android-app/` so reinstalls keep the same
  signing identity (update-in-place installs).

### iOS Simulator app

The simulator app packages SDL3, the production iOS simulator static library,
embedded Chez, and the recorded Earth/Moon scene into an installable app bundle.
It keeps the scene upright in portrait and derives the surface extent from SDL's
pixel measurements. UIKit `UIView` ownership is retained for the lifetime of the
wgpu surface. The task requires the local iOS Chez build from `tools/chez-ios.md`.

```sh
bb assets:earth-moon-rgba     # optional; procedural textures work without it
bb demo:earth-moon-ios
```

The task chooses an available iPhone simulator, boots it only when needed,
installs and launches the app, checks the app's presentation count, captures a
screenshot under `build/demo/earth-moon-ios/`, and verifies a portrait image
with non-dark colored pixels. `--auto-close` shuts the simulator down only when
this invocation booted it. Build details and the screenshot oracle are in
[`tools/earth-moon-ios/README.md`](../../tools/earth-moon-ios/README.md).
