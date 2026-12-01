Created-GMT: 2026-12-01 08:00:00 GMT
Created-Local: 2026-12-01 15:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: make the iOS demo interactive — touch to play with the earth_moon scene

Role: C/Clojure engineer (macOS host, Xcode 27.2, iPhone simulators available)

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-iosplay (detached at master; check
`git log --oneline -1`). tools/earth-moon-ios/ is the current demo (replays bundled
records; the app DOES embed Chez — tpb64l boot + chez_entry.c + registration.c are in
the bundle, proven by tools/chez-ios-sim/ and the W0b runtime gates). bb
demo:earth-moon-ios [--frames N] runs it; owner wants to PLAY with it.

## Goal
One finger drag orbits the camera around the scene (yaw + pitch); pinch (or two-finger
drag) zooms. The scene re-renders continuously under the new camera. This is the
owner's ask: "change it so that I can play around with the demo."

## Approach (choose, in order of preference — verify what the current code does first)
1. **Live encode with camera override through the embedded Chez**: if the app already
   encodes through the embedded interpreter (check how init.bin/frame*.bin are produced —
   on-host vs on-device via ios_chez_start + encode.clj), extend the encode entry to
   accept a camera override (yaw/pitch/distance around the scene center — compute the
   camera3d position/look-at from spherical coordinates, then use scene/frame-from-seconds
   with that camera). The interpreter re-encodes each frame whose camera moved (or on
   a timer, ~15 Hz while moving, decaying to idle when static).
2. **If the replay path cannot carry a camera** (records have CPU-transformed vertices),
   the camera op `:camera3d/set` IS in the vocabulary — the encode emits it per frame;
   so live re-encode is the correct path. Do NOT try to byte-patch camera values into
   pre-encoded records (fragile, wrong layer).
3. Keep the bundled-records replay as the FALLBACK when the interpreter path cannot
   init (same degradation behavior as textures today), and keep --frames semantics.

## Touch handling (SDL3, simulator: mouse drag = touch)
- One-finger drag: yaw += dx * k1, pitch += dy * k2 (clamp pitch, e.g. ±80°).
- Two-finger pinch: distance scale (clamp zoom).
- Mouse works too on the simulator (SDL maps it); double-tap or a swipe gesture resets
  to the default camera (nice-to-have).
- Events are read in the existing serialized SDL loop — no threads, no callbacks; feed
  deltas into the camera state and let the encode path consume it (matches the app's
  existing single-loop discipline and §2.2's step-owner contract).

## Performance note
Live encode on-device was measured at ~2.3s/frame for the full scene (the packing
report). That is TOO SLOW for interactive orbit. Options, in scope:
- encode only when the camera actually moved, accept a low-ish interactive rate, and
  document the latency honestly (the owner knows the interpreter-multiple numbers); or
- find a cheaper interactive path: e.g., pre-encode the scene ONCE from multiple camera
  angles? No — combinatorial. Honest option: reduce the encoded scene complexity for the
  interactive mode (fewer rings segments / lower mesh resolution via the existing
  encode knobs if any) OR encode at tick granularity but re-project via the GPU:
  if the vocabulary's camera3d/set op is applied on the GPU in the shader, then camera
  moves only need a new uniform/camera record, NOT a full re-encode — CHECK whether
  camera3d/set is a per-frame draw-stream op (it is, in v1: `:camera3d/set` splits
  passes). If yes, the cheap correct path is: keep the recorded static uploads
  (buffers/meshes) and emit ONLY a new frame program with the camera3d/set + draw
  commands referencing the SAME buffer ids — tiny records, fast. Prefer this: reuse
  uploaded resources, re-emit command stream per camera state. Verify resource-id
  semantics support reuse across frames (they do — persistent resource ids, §3.1).
Deliver whichever path you prove; report the measured interactive frame latency.

## Gates (exact outputs)
1. bb demo:earth-moon-ios --frames 0 PASS; dragging orbits the camera in the simulator
   (capture before/during/after drag screenshots showing the camera moved — save under
   build/demo/earth-moon-ios/ and describe them).
2. Pinch/zoom visibly changes scene scale.
3. Measured interactive latency: time from touch-move to presented frame (paste numbers).
4. Default bb demo:earth-moon-ios (no flags) still passes its oracle.
5. mac demo unaffected: bb demo:earth-moon-mac --frames 60 --auto-close PASS.
6. Symbol audit still 18+4=22; bb probe:jolt-wgpu green.
7. tools/earth-moon-ios/README.md updated (plain language): what touch gestures do,
   which encode path is used, measured latency.

## Constraints
- No C-ABI changes (frozen 18+4). No src/cljc/ changes (the CLJC encode stack is
  consumed as-is; camera math happens via its existing scene/camera functions or the
  camera3d op encoding that already exists). docs/ untouched except your README.
- tools/earth-moon-ios/ is yours. tools/earth-moon-app/ (Android) untouched this slice.
- The serialized single-loop discipline stays: no new threads, no callbacks.
- FOREGROUND only, explicit timeouts. Commit on the worktree (report SHA); backup diff
  /tmp/ios-play.patch. No push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
