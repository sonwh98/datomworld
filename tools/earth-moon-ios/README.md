# Earth/Moon on the iOS Simulator

This app presents the shared Earth/Moon scene in an iPhone simulator. SDL3 owns
the iOS window and event loop, Chez is embedded in the app, and recorded scene
data is replayed through the production static GPU library. The scene stays
upright in portrait; its viewport is letterboxed using the SDL pixel size
reported by the simulator.

## Touch controls

- Drag one finger left or right to scrub through the 120 recorded frames. The
  animation continues at the selected position when you lift your finger.
- Tap once to pause; tap again to resume.
- Drag two fingers vertically to adjust playback speed from 0.25× to 4×.
  Moving them upward speeds playback; moving them downward slows it.
- A thin native UIKit layer at the bottom marks the current loop position.

Scrubbing works with the existing records: each `frameNNN.bin` already contains
the transformed vertices for that point in the eight-second loop, so replay can
select any frame without running an encoder. The frame records do not contain a
camera-independent scene. Camera orbit and zoom require live re-encoding with
the new camera and belong to the future W0b stage-3 hosted Clojure integration.

## Build and run

```sh
bb assets:earth-moon-rgba   # optional: real Earth and Moon maps
bb demo:earth-moon-ios
bb demo:earth-moon-ios --frames 0  # leave the simulator interactive
```

The build expects the Chez iOS simulator source and ffi prefix described in
[`../chez-ios.md`](../chez-ios.md); defaults are `/tmp/chez-ios-src` and
`/tmp/chez-ios-prefix`. SDL3 3.2.28 is downloaded once and verified by SHA256.

The task builds `build/ios-app/app/Payload/DatomWorld.app`, selects an available
iPhone simulator, installs and launches the app, then saves
`build/demo/earth-moon-ios/screen.png`. It requires at least 100 logged GPU
presentations. Its screenshot oracle requires portrait pixel dimensions and
more than 0.5% colored pixels (pixels with a channel above 36 and channel range
greater than 12), rejecting a black or empty capture. On iPhone 17 Pro the
simulator reports a 402×874 SDL surface and the screenshot is 1206×2622; the
scene appears upright with Earth centered and the Moon to its right. `--auto-close` shuts down
the simulator only if this task booted it.

When converted RGBA files exist, the app uses real textures. Otherwise the
encoder prints one procedural-texture notice and generates the same scene with
procedural Earth and Moon maps.

For a touch session, `--frames 0` leaves the simulator app running and saves a
baseline at `build/demo/earth-moon-ios/scrub/start.png`. Capture mid-loop and
paused screenshots from the simulator after dragging and tapping; `simctl` does
not provide touch injection, so those gestures are performed on the simulator.
