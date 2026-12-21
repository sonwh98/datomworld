# Earth/Moon launcher app (iOS)

A regular iOS app, with a launcher icon, that runs the portable Earth/Moon
demo. Launching it starts the animation; a drag turns the orbit camera.
Verified on an iPhone 17 Pro simulator (iOS 26.2, Xcode 27.2); not run on a
real device.

## What renders

The scene is the portable cljc earth-moon program
(`src/cljc/datomworld/demo/earth_moon_scene.cljc`), run in-process by jolt and
encoded through the same jolt-wgpu batch ABI the macOS, Windows and Android
demos use. Every pixel on the screen is a wgpu swapchain present to the app's
`CAMetalLayer`. Swift draws nothing and computes no camera or scene math: it is
the host boundary only (`ios/App`).

| Law column | Where it lives |
| --- | --- |
| App/scene lifecycle, launcher icon, fullscreen view hosting the CAMetalLayer | `ios/App/SceneDelegate.swift`, `RenderViewController.swift`, `RenderView.swift`, `ios/Resources`, `ios/Support` |
| CAMetalLayer creation/handoff into the native render path | `RenderView.swift` (`layerClass`), `RenderViewController.handOffSurface`, `ios/Native/dao_ios.c` (`dao_ios_set_surface`) |
| Touch-fact delivery: UITouch events to normalized `:input/pointer` packets (raw facts only) | `RenderView.swift`, `ios/App/PointerFact.swift`, `dao_ios.c` (fact queue) |
| Archive/process loading, render-thread ownership | `ios/Native/dao_chez.c` (`dao_ios_run`), `dao_ios_runtime.m`, `tools/earth-moon-ios-app/stage.sh` |
| Every pixel of the earth-moon scene, every frame; swapchain/present to the layer; all shader execution, all draw calls, all state; the camera response to the facts | `demo/earth_moon_ios.jolt`, the shared program, through the statically linked `libjolt_wgpu.a` |

No frame is read back and no image is copied to the screen by the app.

## Archive link, not a child process

The Android app runs the program in a child process. iOS apps cannot spawn
processes, so here the runtime is linked into the executable: Chez 10.4.1
threaded portable bytecode `tpb64l`, libffi for the simulator, and the Rust
static archive `jolt-wgpu`. The symbols are bound through Chez's static foreign
table (`Sbuild_heap` with `dao_ios_register_symbols`), and `JOLT_WGPU_LIBRARY`
is set to the running executable's own path, which satisfies `wgpu.jolt`'s
mandatory library load without a shared-core change.

The program's loop runs on the main thread, because the UIKit surface attach
requires it, and hands the thread back to UIKit between ticks
(`dao_ios_pump`, a nested run loop with an 8 ms floor) so touches, lifecycle
notifications and timers are delivered.

## Orbit input

The driver opens the shared input controller with `{:drag-action :orbit}`: a
one-finger drag turns the orbit camera (yaw on the horizontal component, pitch
clamped to +/- 1.2 rad on the vertical one) while time keeps animating. Gesture
recognition is `dao.gui.event`'s pan recognizer running inside the program; the
app only forwards pointer facts. With the default drag action the same
controller scrubs time, which is what the desktop demos do.

## Build and run

```sh
bb bootstrap:jolt                                   # the pinned Jolt sources
tools/earth-moon-ios-app/toolchain.sh all           # libffi, Chez tpb64l, Rust archive (once)
tools/earth-moon-ios-app/warm.sh                    # the jolt AOT cache, warmed ON THE TARGET Chez (a cold run: about 5.5 minutes)
tools/earth-moon-ios-app/build.sh build             # xcodebuild build
tools/earth-moon-ios-app/run.sh                     # install, launch, screenshots (xcrun simctl io screenshot), pixel oracle
DAO_EVIDENCE_DIR=<dir> tools/earth-moon-ios-app/build.sh test   # unit + live render + UI tests
```

`probe.sh` is the headless gate under all of this (the runtime boots on
`tpb64l` in the simulator and binds the static batch ABI) and does not need
Xcode. `stage.sh` lays the runtime out like an app bundle for both the app and
the command-line harnesses.

## Tests

- `DatomWorldTests` (hosted in the app): the host column's fact mapping, the
  native fact queue, and one bounded live render that presents to the handed-off
  view and injects drags as raw facts, asserting on the camera the portable
  program relays.
- `DatomWorldUITests`: the launcher round with real synthesized touches: icon
  tap, zero-drag advance, a horizontal drag, a vertical drag to each pitch
  limit, and a further drag past the limit.

The tests never inspect pixels. They read the controller's camera through
observation accessors, and, in the UI test, the status line the host writes to
`/tmp/<bundle id>/render-status.txt` (`ios/Shared/RenderStatusFile.swift`):
the boot keeps the main thread busy for minutes, and XCUITest fails any
accessibility query made against the app meanwhile.

## Known limitations

- **Start-up latency.** Launch to 30 presented frames: about 170 s, of which
  about 155 s is the jolt source runtime booting (measured on the simulator;
  150-274 s under test hosts). The jolt AOT cache is warm (35 artifacts, 9.8 MB)
  and does not cover that boot. A dev boot image is the identified next step.
  The screen shows a plain text label meanwhile.
- **Frame rate.** About 265 ms per frame in steady state with no input (30
  frames in 7.9 s; the driver's heartbeat shows 9.0 s for them because the
  scene runs at 1.134 simulated seconds per second), about 320 ms while drags
  are being processed. The first 30 frames take 12.9 s: the first frame carries
  about 5 s of setup. The main thread is busy between pumps, so the app never
  looks idle to XCUITest.
- **Simulator only.** The simulator has no launch watchdog; a 170 s launch on a
  real device is expected to be killed, and is untested. The shared status file
  relies on the simulator sharing the host filesystem.
- **Pitch limit looks down the Earth's pole.** At the upper limit the procedural
  equirectangular texture pinches at the pole.
- **One finger.** Two-finger twist is not bound, as on the other hosts.
