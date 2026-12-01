Created-GMT: 2026-12-01 07:30:00 GMT
Created-Local: 2026-12-01 14:30 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: iOS demo app (simulator-first) — Datom earth_moon on the iOS Simulator + bb task

Role: C/SDL3/Clojure engineer (macOS host; Xcode 27.2 + iPhone simulators installed;
no physical iPhone — simulator-first per owner)

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-iosapp (detached at master; check
`git log --oneline -1`). Everything the Android side proved is on master:
tools/earth-moon-app/ (SDL3 shell pattern, main.c, encode.clj, build.sh, soak.sh),
tools/chez-android.md + tools/chez-ios.md (recipes), tools/chez-ios-sim/ (the proven
simulator harness: registration.c/.h, runtime-gates.ss), and bb demo:earth-moon-android
as the task pattern. Read those before coding.

## Goal
The iOS equivalent of the Android demo: a runnable simulator app that renders the
bundled earth_moon scene through the production staticlib + embedded Chez path proven
in W0b, wrapped in a one-command bb task.

## Scope
1. **tools/earth-moon-ios/** (NEW, mirror the Android app's structure):
   - SDL3-for-iOS shell: an Xcode-free build (compile + link into a .app bundle for the
     simulator via clang -isysroot $(xcrun -sdk iphonesimulator --show-sdk-path)
     -target arm64-apple-ios-simulator; reuse the proven chez-ios-sim harness pattern
     for the embedded interpreter: Sforeign_symbol registration + the staticlib
     (aarch64-apple-ios-sim staticlib, built per tools/chez-ios.md).
   - main.c: port of tools/earth-moon-app/main.c — same serialized SDL event/render
     loop, the same SURF_WINDOW descriptor but with the UIKit platform row (§5.4
     platform 2, UIView*; the surface.rs UIKit path does NOT exist yet — see constraint:
     if a UIKit SURF_WINDOW branch is required, that IS in scope for this slice, minimal
     and documented, since the demo cannot run without it; native-view semantics per
     SDL3's UIKit window properties).
   - Orientation: portrait, mirroring the Android app's ROTATION_0 lesson; viewport from
     actual SDL measurements (no hardcoded extents).
   - Replay first: bundled record envelope (init.bin + frame*.bin at the simulator
     viewport, produced by encode.clj with portrait-camera-scale logic like the Android
     encode) — the proven replay path, NOT live encode (live encode on iOS is a later
     slice; the W0b runtime gates already prove the interpreter runs).
2. **bb task** `demo:earth-moon-ios` in bb.edn (mirror demo:earth-moon-android):
   builds the app, boots a simulator (xcrun simctl boot, pick an available iPhone),
   installs (simctl install), launches (simctl launch), captures the screen
   (simctl io screenshot) to build/demo/earth-moon-ios/, and runs a falsifiable check —
   the screenshot must contain rendered scene pixels (compare against a reference frame
   or assert non-black + expected aspect; define the oracle precisely).
   `--auto-close` shuts down the simulator iff this task booted it (never kill a
   shared/owner-booted one).
3. **Docs**: tools/earth-moon-ios/README.md (plain language, no slice codenames) +
   a short section in docs/demo/mac-terminal.md mirroring the Android app section.
4. **Texture mode**: real textures if build/assets/*.rgba exist (bb assets:earth-moon-rgba),
   procedural fallback with the one-line notice — same as Android.

## Constraints
- No C-ABI changes to the frozen 18+4 (the UIKit SURF_WINDOW branch is a new internal
  cfg path using EXISTING ABI surface; symbol list must stay 18+4 — verify with the
  exports allowlist).
- No src/cljc/ changes. tools/chez-ios.md may gain an app section (plain language).
- The UIKit surface branch in surface.rs: keep it symmetric with the Android branch
  (acquire/release the UIView appropriately, same descriptor validation, same policy).
- bb probe:jolt-wgpu must stay green (exports 22) and mac demos unaffected.
- FOREGROUND only, explicit timeouts, no backgrounding. Simulator lifecycle: never shut
  down a simulator you did not boot.
- Commit on the worktree (report SHA); backup diff /tmp/ios-app.patch. No push.

## Gates (exact outputs)
1. Staticlib (ios-sim) + app bundle build PASS; `file`/`lipo -info` shows arm64 sim slice.
2. bb demo:earth-moon-ios PASS: app installs, launches, renders >= 100 presented frames
   (logcat-equivalent: your stdout/log evidence), screenshot captured, oracle PASS.
3. Screenshot saved at build/demo/earth-moon-ios/ and visually described (earth/moon
   visible, correct orientation — upright, portrait, no 90-degree rotation; compare
   against the mac ground-truth frame orientation).
4. Symbol audit: production exports still exactly 18+4=22 after the UIKit branch.
5. bb probe:jolt-wgpu green; existing tests untouched.
6. Re-run task idempotently (second run reuses booted simulator).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
