Completed-GMT: 2026-12-21 20:29:57 GMT
Completed-Local: 2026-12-22 03:29:57 +0700 (Indochina Time)
Coding-Agent: glm-startplan-subagent
Model: GLM-5.4
Session-ID: sess_subagent_agent_885c0aa7-3f1e-4a6d-b323-e1e87fb81214

# iOS launcher app: findings

Worktree `/Users/sto/workspace/datomworld-ios-app`, branch `feat/ios-launcher-app`. Simulator only
(iPhone 17 Pro, iOS 26.2, UDID CE148143-6605-4730-BD87-7245E99776E6, Xcode 27.2 build 27B52).

**Rebase note (header, as asked).** M1 was first proven on base `f44ee7fbb` (commit `8cd59139e`).
Per DECISION B it was rebased onto origin/master `cd5eebb9f` (commit `d58f8ff21`), the orbit consume
was applied, and everything was re-verified. On the coordinator's wake message it was rebased a second
time onto origin/master `803b63aed` (the M1 commit is now `250896d6e`), conflict-free, and verified a
second time. Everything below marked "final" is on base `803b63aed`. The M2 commit is the one that
carries this file.

## Status

| Item | State |
| --- | --- |
| M1: launcher icon, tap, fullscreen live earth-moon animation on the simulator | DONE, simulator only |
| M2: drag rotates the system (yaw on horizontal drag, pitch clamped) | DONE, simulator only |
| `xcodebuild build` | BUILD SUCCEEDED |
| `xcodebuild test` | 13 tests, 0 failures (final tree; see Verification) |
| Physical device | NOT attempted (out of scope) |
| Launch time | About 170 s from launch to 30 presented frames. Unresolved. Stated plainly below. |

The headline, stated plainly: the app works, and it takes about 170 seconds to show its first
frames. Nothing was faked to cover that: no CPU blit, no software rendering, no placeholder frame.

## THE LAW audit

The binding table as amended by the coordinator, and where each row lives in this app:

| Swift (host effects ONLY) | WGPU (ALL rendering) |
| --- | --- |
| App/scene lifecycle, launcher icon, fullscreen view hosting the CAMetalLayer | Every pixel of the earth-moon scene, every frame |
| CAMetalLayer creation/handoff into the native render path | Swapchain/present to that layer each frame |
| Touch-fact delivery: UITouch events to normalized `:input/pointer` packets (raw facts only) | Camera/scene response computed by the portable program from those facts |
| Archive/process loading, render-thread ownership | All shader execution, all draw calls, all state |

| Law column | Where it lives |
| --- | --- |
| Lifecycle, launcher icon, fullscreen view | `ios/App/SceneDelegate.swift`, `RenderViewController.swift`, `RenderView.swift`, `ios/Resources`, `ios/Support/Info.plist` |
| CAMetalLayer creation and handoff | `RenderView.swift` (`layerClass = CAMetalLayer.self`), `RenderViewController.handOffSurface`, `ios/Native/dao_ios.c` (`dao_ios_set_surface`) |
| Touch-fact delivery | `RenderView.swift`, `ios/App/PointerFact.swift`, `dao_ios.c` (1024-entry fact queue) |
| Archive loading, render-thread ownership | `ios/Native/dao_chez.c` (`dao_ios_run`), `dao_ios_runtime.m`, `tools/earth-moon-ios-app/stage.sh` |
| Rendering, present, camera response | `demo/earth_moon_ios.jolt` and the shared program, through the statically linked `libjolt_wgpu.a` |

FORBIDDEN items, checked: no SwiftUI or SpriteKit scene drawing; no Metal shader outside the portable
program (Swift contains no shader source and no `MTL*` call); no Swift-side camera or scene math (the
only arithmetic in `PointerFact.swift` is `points x scale` into pixels and `force / maximumForce`); no
CPU blit of rendered frames and no software rendering. The gesture is `dao.gui.event`'s pan recognizer
inside the portable program (OWNER LAW ADDITION): Swift delivers identity, phase, position, time,
pressure and nothing else.

## Architecture choice: archive link, not a child process

Chosen: the archive-link shape (the one proven by the Dec-1 gates), not the Android child-process
split.

Why: an iOS app cannot spawn a process, so the "child process" column of the Android mirror has no
equivalent. The runtime is linked into the executable instead: Chez 10.4.1 threaded portable bytecode
`tpb64l`, libffi 3.4.7 for `aarch64-apple-ios-sim`, and the Rust static archive `jolt-wgpu` (layout 1,
features `legacy-abi,test-readback`, 23 exported symbols). Symbols are bound through Chez's static
foreign table: `Sbuild_heap("scheme", dao_ios_register_symbols)`. `JOLT_WGPU_LIBRARY` is set to the
running executable's own path, which satisfies `wgpu.jolt`'s mandatory library load with no
shared-core change.

One consequence that shaped everything: the UIKit surface attach requires the main thread, so the
program's loop runs on the main thread and hands it back to UIKit between ticks (`dao_ios_pump`, a
nested run loop with an 8 ms floor). That is why touches, lifecycle and timers are delivered at all.

## M1: evidence

Two sets, both `xcrun simctl io <udid> screenshot`, both with a pixel oracle in `run.out` (portrait,
more than 0.5% colored pixels).

1. Original base `f44ee7fbb`, committed in the M1 commit:
   `collab/dao-postgraphics/1797729000000-engineer-ios-launcher-app-evidence/m1-base-f44ee7fbb/`
   (`01-home-screen-launcher-icon.png`, `02-launch-boot.png`, `03-live-first-frames.png`,
   `04-live-later.png`, `launch.log`, `run.out`).
   Launch to 30 presented frames 175.6 s. `EARTH_MOON_IOS_MACHINE tpb64l #t runtime-up-ms=160243`.
   `SURFACE UIKit extent=1206x2622 scale=3.0 format=2`. Oracle PASS 27.99% / 28.73% colored, different
   stamps. `EARTH_MOON_IOS_READY drag=scrub` (the orbit consume had not been applied on that base).
2. Final, re-verified on base `803b63aed` with the final app:
   `.../evidence/m1-rebased-803b63aed/` (same four screenshots, `launch.log`, `run.out`,
   `simulator.txt`).
   Launch to 30 presented frames 170.1 s. `EARTH_MOON_IOS_MACHINE tpb64l #t runtime-up-ms=155260`.
   `EARTH_MOON_IOS_READY drag=orbit textures=procedural`. Oracle PASS 28.01% / 27.91%, different
   stamps.

The machine type is reported by the interpreter that is actually running (`(machine-type)` and
`(threaded?)` read through `jolt.scheme/eval-string` one character at a time), never asserted by the
host.

What the frames show, looked at: the home screen with the "Earth Moon" icon; then a fullscreen
WGPU frame of the Earth with its ring seen nearly edge-on.

Under M1 sits the headless gate (`.../evidence/probe-headless.log`, committed): the Jolt source
runtime boots on `tpb64l` inside the simulator and `wgpu.jolt` binds the static batch ABI.

## M2: orbit drag evidence

Directory: `collab/dao-postgraphics/1797729000000-engineer-ios-launcher-app-evidence/m2-orbit/`
(11 PNGs, `status.log`, `live-render.log`).

The screenshots are the UI test's attachments exported from its result bundle (a UI-test runner in
the simulator cannot be handed a directory; `simctl` cannot inject touches). Each line of
`status.log` is the host's own status line, stamped by the runner. Final run (base `803b63aed`):
icon tap to 40 presented frames, 170.9 s.

| Moment | File | presented | simulated s | facts pushed | yaw | pitch |
| --- | --- | --- | --- | --- | --- | --- |
| Zero drag, before | `02-zero-drag-before.png` | 44 | 12.559 | 0 | 0.000 | 0.000 |
| Zero drag, after | `03-zero-drag-after.png` | 61 | 17.679 | 0 | 0.000 | 0.000 |
| Horizontal drag, finger down and moving | `04-yaw-drag-mid.png` | 73 | 21.430 | 71 | -0.768 | 0.000 |
| Horizontal drag, released | `05-yaw-drag-after.png` | 84 | 25.302 | 194 | -2.118 | 0.000 |
| Upward drag, finger down | `06-pitch-drag-up-mid.png` | 95 | 28.702 | 265 | -2.118 | -0.474 |
| Upward drag, released: lower clamp | `07-pitch-drag-up-after.png` | 105 | 32.257 | 368 | -2.118 | -1.200 |
| A further upward drag: clamp holds | `08-pitch-drag-up-further-held.png` | 123 | 38.079 | 483 | -2.118 | -1.200 |
| Long downward drag, finger down | `09-pitch-drag-down-mid.png` | 134 | 41.474 | 556 | -2.118 | -0.635 |
| Long downward drag, released: upper clamp | `10-pitch-drag-down-after.png` | 147 | 46.205 | 721 | -2.118 | 1.200 |
| Zero drag, final | `11-zero-drag-after.png` | 163 | 50.983 | 721 | -2.118 | 1.200 |

(`01-launcher-home-screen-icon.png` is the home screen before the tap.)

These numbers are the shared core's arithmetic, not the host's. A drag across the viewport width turns
pi radians (`earth_moon_input.cljc`), so 0.7 x 402 pt is 2.20 rad; the recognizer starts at its 10 pt
slop, which leaves about 2.12 (observed -2.118). Dragging right decreases yaw; dragging up decreases pitch; pitch is clamped
to +/- `orbit-pitch-limit` 1.2 (`earth_moon_scene.cljc`). Time keeps animating at the scene's
`animation-seconds-per-second` 1.134375 before, during and after every drag.

What the frames show, looked at: before the drag the ring is a thin, nearly edge-on ellipse; mid-drag
it has opened into a wide ellipse; after the 121-degree turn the camera sees mostly the night side
with the lit limb on the right (the shared core does not turn the light with the rig). At the lower
pitch limit the camera sits below the ring plane; at the upper limit it looks down at the pole, where
the procedural texture pinches.

The hosted live render (`live-render.log`, synthetic raw facts through the real queue) reaches the
same values: yaw -1.728 (22 recognizer updates of 10.05 pt = 221.1 pt x pi / 402), pitch 0, then
-1.200, -1.200 held, 1.200.

## Verification

Commands, exact counts. All runs foreground; each phase under its own `timeout` because a full run
takes about 8 minutes and one run's hosted boot took 274 s.

Final tree, base `803b63aed`:
- `IOS_SIMULATOR=<udid> DAO_EVIDENCE_DIR=... timeout 580 tools/earth-moon-ios-app/build.sh test
  -only-testing:DatomWorldTests`: `** TEST SUCCEEDED **`, DatomWorldTests executed 12, 0 failures
  (3 HostBoundaryTests, 1 LiveRenderTests, 8 PointerFactTests).
- `... build.sh test -only-testing:DatomWorldUITests`: `** TEST SUCCEEDED **`, DatomWorldUITests
  executed 1, 0 failures (207.6 s).
- `IOS_SIMULATOR=<udid> timeout 420 tools/earth-moon-ios-app/run.sh`: PASS, oracle PASS.
- `tools/earth-moon-ios-app/build.sh build`: BUILD SUCCEEDED; 23 `jolt_wgpu_*` and 37 `dao_ios_*`
  exports; 35 AOT artifacts in the bundle; 50 MB.

There is no single combined all-tests log on the final tree: the two phases above are the record.
The UI phase ran on the same app binary and the same UI-test source as the final tree; the unit phase
was re-run on the exact final tree. After it, `build.sh` changed only in its evidence export (see
Corrections).

History, every run, because the first three failed:
- Run 1 (base `cd5eebb9f`): 12 unit tests, 3 failures; UI test failed. The 13 tests had never been
  executed before: the M1 commit shipped them unrun.
- Run 2: 12 unit, 0 failures; UI test crashed the runner.
- Run 3: 12 unit, 0 failures; UI test ran its whole flow with every status assertion passing and
  failed on a stray expectation.
- Run 4: 13 tests, 0 failures (base `cd5eebb9f`).
- Run 5u (first on `803b63aed`): 12 unit, 1 failure (stale baseline read). Fixed.
- Runs 6u, 6ui, 7u (final): all green, as listed above.

No assertion was weakened to get here. Each fix is a defect in a test or in a host test hook, listed
under Corrections.

## Numbers

- Launch to 30 presented frames: 175.6 s (base `f44ee7fbb`, tracing on) and 170.1 s (final, tracing
  off). About 155 s of that is the Jolt source runtime booting, before the driver's first log line.
- Steady frame: about 265 ms (30 frames in 7.9 s wall time), about 3.8 fps. About 320 ms while drags
  are being processed.
- First 30 frames: 12.9 s wall, so the first frame carries about 5 s of setup.
- Hosted boot time under the test host varied from 151 s to 274 s across runs.
- Turning tracing off (`JOLT_TRACE=0`) made no measurable difference to launch time or frame rate.

## Known limitations and unproven items

- **Launch time is the open problem.** The Jolt AOT cache is warm (35 artifacts, 9.8 MB, warmed twice
  on the target Chez: 329,066 ms and 321,912 ms, generation `dev-B6-1C4F8E54`) and does not cover the
  runtime's own boot. The identified next step is the dev boot image (`make-devboot.ss`, `flat.so`),
  not attempted this round per the coordinator, with two obstacles: the iOS 26.2 simulator runtime
  root has no `/bin/sh`, and the harness has no raw-Chez mode. The screen shows a plain text label
  meanwhile.
- **Physical device, per chez-ios.md's honest list: unproven.** The simulator has no launch watchdog;
  a 170 s launch on a real device is expected to be killed, and that is untested.
- **Debug configuration only.** Release was not built.
- **Frame rate.** 3.8 fps, and where the 265 ms goes was not profiled.
- **Procedural textures only.** No RGBA texture assets are staged.
- **Untested code paths:** background/foreground detach and reattach, and tap-to-pause, exist but no
  executed test exercises them.
- **One finger**, as on the other hosts.
- **The status file is simulator-only by construction** (`/tmp/<bundle id>/render-status.txt`): it
  relies on the simulator sharing the host filesystem.
- **Xcode 27.2 behaviors the tests had to accommodate:** an accessibility query against the app fails
  hard after about 90 s of a busy main thread (the boot is longer); event synthesis must run on the
  runner's main thread; a `TEST_RUNNER_` variable did not reach the UI-test runner; a screen recording
  is kept only for failed runs, so none is in the evidence.
- **Two identical icons.** A pre-existing app "Datom" on this simulator carries the same mark under a
  different label. Not touched.

## Disclosures

- Two rebases of the feature branch, both directed by the coordinator. No master operation of any
  kind: nothing committed, merged or pushed to master. The branch is pushed to
  `origin/feat/ios-launcher-app` only, after this file is committed.
- Host-boundary facts added this round beyond the M1 commit: `dao_ios_request_stop` /
  `dao_ios_stop_requested` (the host ends a bounded test run from its own thread; loop ownership is
  the host's), the status file (`ios/Shared/RenderStatusFile.swift`, compiled into the app and the UI
  tests through a new `Shared` group), and `JOLT_TRACE=0` in `dao_ios_run`.
- Shared core: no change. The orbit is consumed as master has it, with one argument
  (`{:drag-action :orbit}`) and `:camera/orbit` passed to `frame-from-seconds`.
- Outside the worktree: the app writes `/tmp/world.datom.earthmoon.ios/render-status.txt`; a scratch
  UI test (deleted) wrote `/tmp/dao-scratch-bg.png` (removed); the toolchain lives under
  `/tmp/chez-ios-src` and `/tmp/chez-ios-prefix`. I did not run `mise trust`.
- The coordinator's wake message said I had been idle about two hours. That was not the state: both
  warm runs had completed, and four test runs had been executed. Everything since has been foreground.

## Corrections made during self-review

Test and hook defects found by running the tests (none existed in the camera path, which matched the
shared core from its first run):
- `LiveRenderTests`: a `presented >= 100` bound that my own stop request made unreachable; counters
  read cumulatively across tests in one process (now baselined); a baseline taken before any frame
  had presented, which read the initial zero (now waits for three presented frames).
- `PointerFactTests`: a wrong expectation on a never-run test (`dropLast(1)` on a 6-element argv).
- `LauncherUITests`: an accessibility query during the boot; drag synthesis on a background thread;
  an expectation created for every drag.
- `build.sh`: `export_evidence` defined after its use; an unbound variable under `set -u`; a
  non-zero exit under `set -e`; and a destructive export that deleted the evidence directory's PNGs
  on a unit-only run. That last one did go off once: the eleven UI screenshots and the status log were
  re-exported byte for byte from the UI run's own result bundle (sizes match the `bytes=` lines in
  `status.log`, which was recovered from that bundle's action log). The export no longer removes
  anything, verified against a unit-only bundle.

Comment claims I had written without checking, corrected: the cost of the runtime's tracing (now the
runtime's own words); "the first pump" (the first block runs some ticks later); "playback rate is 1"
(it is 1.134375); simulated seconds presented as wall seconds in the README; a screen recording that
passing runs do not keep.

## Unfinished

- The dev boot image, and therefore the launch time.
- Physical device.
- Release configuration.
- A combined single-log test run on the final tree.
- `run.sh` prints an empty `runtime=` (cosmetic; the runtime is recorded in `simulator.txt`).

## Files

M1 commit `250896d6e` (41 files): the app, native boundary, project, tests, tools, and the first
evidence set.

M2 commit: `demo/earth_moon_ios.jolt`; `ios/App/SceneDelegate.swift`;
`ios/DatomWorld.xcodeproj/project.pbxproj`; `ios/Native/dao_chez.c`, `dao_ios.c`, `dao_ios.h`,
`dao_ios_native.h`; `ios/Shared/RenderStatusFile.swift` (new); `ios/Tests/LiveRenderTests.swift`,
`PointerFactTests.swift`; `ios/UITests/LauncherUITests.swift`; `tools/earth-moon-ios-app/build.sh`;
`tools/earth-moon-ios-app/README.md` (new); `.../evidence/m1-rebased-803b63aed/`;
`.../evidence/m2-orbit/`; this file.

## Suggested commit message

```
feat(ios): launcher app M2 - drag turns the orbit camera; tests green

The controller is opened with {:drag-action :orbit} and the frame publish
passes its camera as :camera/orbit: master's shared core, consumed as is.

- xcodebuild test: 13 tests, 0 failures (hosted live render + UI launcher
  round with real touches: yaw -0.768 mid-drag, -2.118 after; pitch clamped
  at -1.200 and +1.200; time animating throughout)
- host stop request; status file for a test that cannot query the app
  during the runtime's boot; JOLT_TRACE=0
- evidence: m2-orbit/ (11 screenshots + status log), m1-rebased-803b63aed/

Launch to 30 frames is still about 170 s.
```
