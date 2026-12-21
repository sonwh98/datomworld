Created-GMT: 2026-12-20 18:05:00 GMT
Created-Local: 2026-12-21 01:05:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (engineer-startplan subagent)

# Task: iOS launcher app — the earth-moon WGPU animation on the iOS simulator, with drag rotation

Role: iOS Systems Engineer
Implementers:
- Model: GLM-5.4 (Z.AI Start Plan) | Status: active | Rationale: iOS lane free; the chez-ios simulator gates were proven 2026-12-01

## OWNER DIRECTIVE (verbatim intent)
An iOS equivalent of the Android earth-moon demo: a launcher icon on the iOS simulator's home screen, tapping it launches fullscreen, the earth-moon WGPU animation renders LIVE on screen, and drag gestures rotate the earth-moon system.

## THE LAW (binding — owner directive 2026-12-21, verbatim: "the iOS native code is only responsible for executing host boundary algebraic effects like the android version / the rendering should be completely done in WGPU")

Division of labor — every line of the app must fit one of these two columns:

| Swift (host effects ONLY) | WGPU (ALL rendering) |
|---|---|
| App/scene lifecycle, launcher icon, fullscreen Metal view (CAMetalLayer) | Every pixel of the earth-moon scene, every frame |
| CAMetalLayer handoff into the native render path | Swapchain/present to that layer each frame |
| Touch-fact delivery: UITouch events → normalized :input/pointer packets (raw facts only) | Camera/scene response computed by the portable program from those facts |
| Archive loading, render-thread ownership | All shader execution, all draw calls, all state |

FORBIDDEN: SwiftUI/SpriteKit scene drawing outside the portable program, Swift-side camera or scene math, CPU blits of rendered frames to the display, software rendering of scene content. The scene is the portable cljc earth-moon program; a hand-built Swift renderer is FORBIDDEN.

## PROVEN GROUND (read first — do not re-derive)
- tools/chez-ios.md: threaded Chez 10.4.1 (`tpb64l`) + arm64 Simulator libffi were linked with the Rust Simulator archive and EXECUTED in an iOS 26.2 simulator (2026-12-01 gates green). Unproven (your work): UIKit presentation, lifecycle, GPU path on the sim.
- darkstar: Xcode 27.2, rustup target aarch64-apple-ios-sim installed, tools/chez-ios-sim/registration.c present.
- The Android launcher app (feat/android-launcher-app, in flight) is the architectural mirror: child-process/native-render split, raw-touch-fact delivery, attach_surface presentation. Its brief collab/dao-postgraphics/1797728000000-engineer-android-launcher-app.prompt.md shows the law table + gesture routing shape to mirror.
- dao.gui.event: pan recognizer implemented (one-finger drag = yaw/pitch is the rotation interaction); hosts deliver normalized :input/pointer facts only.

## Architecture
- iOS app (Swift/UIKit, launcher icon, single fullscreen view hosting a CAMetalLayer).
- The native render side: the proven Chez+jolt+Rust simulator archive executes the earth-moon program on-device (in-sim), presenting to the CAMetalLayer per frame — mirroring the Android child-process/relay shape with the iOS equivalents (or the direct archive-link shape already proven in the Dec-1 gates — your choice; state it).
- Gestures: UIKit touches → :input/pointer facts → the portable dao.gui.event pan recognizer → orbit camera (mirror earth_moon_input.cljc's {:drag-action :orbit} opt-in shape — that shared-core change is MERGED on master; consume it, don't fork). OWNER LAW ADDITION (2026-12-21): the iOS demo MUST use dao.gui.event for the gesture — the Swift/UIKit layer delivers only the raw normalized :input/pointer facts (touch identity, phase, position, time); no Swift-side gesture recognition, no UIKit gesture recognizers for the rotation interaction. If the iOS delivery path needs an extra fact field (e.g. force/pressure), deliver it as an additional fact field — still raw facts, still interpreted portably by dao.gui.event.

## Worktree + build
Worktree PRE-CREATED at /Users/sto/workspace/datomworld-ios-app, branch feat/ios-launcher-app off origin/master current tip. NO master ops. Build/test with xcodebuild against the iOS 26.2 simulator (Xcode 27.2 present).

## Phased deliverables
- M1: launcher icon on the sim home screen → tap → fullscreen live earth-moon animation (wgpu present to the CAMetalLayer on the iOS simulator).
- M2: drag rotates the system (yaw on horizontal drag; pitch clamped).

## Verify
- xcodebuild build/test green for the app target
- The animation visibly renders on the simulator (screencap evidence: xcrun simctl io booted screenshot)
- Touch-drag rotation demonstrated (screencap before/mid/after)

## Deliver
Commit(s) on feat/ios-launcher-app; push; findings -> collab/dao-postgraphics/1797729000000-engineer-ios-launcher-app.glm-5.4.findings.md
(header Completed-GMT/Completed-Local/Coding-Agent: glm-startplan-subagent/Model: GLM-5.4)
— include: M1/M2 status separately, screencap paths, the architecture choice (archive-link vs child-process) + why, what remains unproven (physical device per chez-ios.md's honest list). If the simulator GPU path (Metal-on-sim) cannot present, SAY SO — do not fake with CPU blits.
