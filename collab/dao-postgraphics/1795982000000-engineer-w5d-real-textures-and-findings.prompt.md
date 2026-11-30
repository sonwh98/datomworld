Created-GMT: 2026-11-30 12:55:00 GMT
Created-Local: 2026-11-30 19:55 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W5-D follow-up — real textures in the Android APK + reviewer findings

Role: Rust/Android + Clojure engineer

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-tex2 (detached at master c6945bb4 —
includes the full tools/earth-moon-app project, the ANativeWindow surface path, and the
portrait fix). Emulator myandroid is local and running; adb at
~/Library/Android/sdk/platform-tools/adb. Install tools resolve under `zsh -ic` (mise).
DISPLAY available — install and launch the app as part of verification.

## Part 1 — real earth/moon textures in the APK (owner-approved)

The mac demo loads real imagery via `bb assets:earth-moon-rgba`
(tools/convert-earth-moon-assets.sh -> build/assets/earth_1024.rgba, moon_512.rgba).
The APK build currently bundles procedural textures.

- Wire tools/earth-moon-app/build.sh to run (or reuse) the converted assets and embed
  earth_1024.rgba / moon_512.rgba into the APK (assets/ inside the APK, read via
  SDL3's asset/iostream API or AAssetManager — pick the path that matches the existing
  main.c asset loading for init.bin/frame*.bin and say which).
- encode.clj: load the real textures in place of the procedural stand-ins (keep the
  procedural fallback + its one-line notice if the .rgba files are absent, mirroring the
  mac demo's behavior).
- The ring stays procedural by design. No runtime JPEG decode; no new dependencies.
- Mind texture row alignment and orientation exactly as the mac path does (top-row-first;
  the mac readback is ground truth).
- If `bb assets:earth-moon-rgba` hasn't been run in this worktree, run it (needs sips —
  macOS-native, fine locally).

## Part 2 — reviewer findings (deepseek, non-blocking, ride-along)

1. tools/earth-moon-app/main.c: derive the window/attach extent from the actual SDL
   window size (SDL_GetWindowSize / SDL_GetWindowSizeInPixels) instead of the hardcoded
   1080x2160, so the app is not AVD-specific; encode.clj needs the matching change
   (the bundled frames are recorded at a fixed extent — if re-recording at a different
   extent is out of scope, scale/letterbox via the viewport config instead and document).
2. main.c stale_android_surface: add a TODO comment noting the error-string match on
   wgpu's diagnostic text is fragile (safe fallthrough exists).
3. native/jolt-wgpu/src/surface.rs: simplify/silence the dead non-macOS main_thread()
   branch flagged by review (behavior unchanged, no ABI change).

## Constraints

- No C-ABI symbol changes (frozen 18 + 4). No deps.edn changes. mise toolchains only.
- Do NOT touch: src/cljc/, demo/, docs/, the macOS surface branches (beyond the tiny
  main_thread cleanup), the cljs/cljd demos.
- The mac path must stay green: run bb demo:earth-moon-mac --frames 120 --auto-close and
  confirm pixel/hemisphere/texture-tint PASS with textures=real.

## Gates (report exact outputs)

1. cargo build --release --locked && cargo test --locked green; bb probe:jolt-wgpu green
   (exports 22) — host dylib must be rebuilt for the probe if build/ is empty (bb
   build:jolt-wgpu; fresh worktree also needs bb bootstrap:jolt).
2. bash tools/earth-moon-app/build.sh scene PASS (apksigner verify), APK installs
   (adb install -r), app launches and stays alive >= 30s, logcat shows APP_FRAME PASS.
3. On-device screencap shows the REAL earth texture (recognizable continents) — compare
   against a mac reference frame; save /tmp/w5d-real-tex.png and /tmp/w5d-mac-ref.png.
4. Simulated non-mydroid extent: launch the app in a resized/emulator window with a
   different native resolution (e.g. adb shell wm size) and confirm the app still
   attaches and renders (extent no longer hardcoded) — restore the emulator size after.
5. mac demo green with textures=real.

FOREGROUND only, explicit timeouts; do NOT background any lane. Commit on the worktree
(detached HEAD is fine, leave HEAD on the commit and report the SHA); also write the
full diff to /tmp/w5d-tex.patch as backup. No push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
