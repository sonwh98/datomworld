Created-GMT: 2026-12-25 10:38:37 GMT
Created-Local: 2026-12-25 05:38:37 EST
Coding-Agent: qwen
Session-ID: 2d86edab-1f9a-4057-b24c-be15ef9f1090
# Task: review-earth-moon-effects-boundary-phase2

Role: Adversarial Reviewer (read-only / plan mode — resume of Phase 1 review)

Review **Phase 2** of the Earth/Moon `dao.stream` algebraic-effects host-boundary refactor in `/home/sto/workspace/datomworld-earth-moon-effects-boundary` (`feat/earth-moon-effects-boundary`).

Inspect the Phase 2 changes:
- `src/cljc/datomworld/demo/earth_moon_session.cljc` (P3-1 `:close-failed` vs `:closed`, P3-3 epoch-gated metrics)
- `src/jolt/datomworld/demo/earth_moon_host.jolt` & `src/jolt/datomworld/demo/earth_moon_batch.jolt` (P3-7 offscreen depth without native configure!)
- `demo/earth_moon_android.jolt` (migrated to request/fact streams; relay window epoch)
- `demo/earth_moon_ios.jolt` (migrated to request/fact streams; detach/attach, GPU recreate, warmup/evidence)
- Android relay C change (check `git diff` or `git status` for any touched native file)
- `test/datomworld/demo/earth_moon_session_test.cljc` & `test/datomworld/demo/earth_moon_host_test.jolt` (P3-4 regex, P3-6 edge tests, mobile suspend/resume trace)

Observed verification results on this revision:
- `clojure -M:test -n datomworld.demo.earth-moon-session-test -n datomworld.demo.earth-moon-scene-test -n datomworld.demo.earth-moon-input-test -n datomworld.demo.earth-moon-mac-test` → 29 tests, 270 assertions, 0 failures/errors.
- `"$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj datomworld.demo.earth-moon-host-test` → 1 test, 9 assertions, 0 failures/errors.
- `env -u DISPLAY bb demo:earth-moon-linux --headless` → `readback=PASS`.
- `env -u DISPLAY bb demo:earth-moon-linux --headless --orbit` → `camera=PASS`, `distinct=PASS`, `readback=PASS`.
- `xvfb-run -a -s "-screen 0 1024x768x24" bb demo:earth-moon-linux --frames 20 --auto-close --resize-at 5 640 480` → 640×480 resize, 20 presents, 0 skips/occlusions.
- `bb test:earth-moon-linux-x11` → PASS.
- Both mobile drivers loaded under Linux Jolt with temporary FFI stubs; Android relay passed arm64 NDK `-fsyntax-only -std=c11 -Wall -Wextra -Werror`.
- APK / iOS app builds and device execution remain untested on this host.

Check specifically for:
1. Whether P3-1, P3-3, P3-4, P3-6, P3-7 are properly resolved.
2. Whether `demo/earth_moon_android.jolt` and `demo/earth_moon_ios.jolt` keep ALL platform-specific logic inside the host interpreter while driving session transitions, frame requests, input, assets, and close through `earth_moon_session.cljc` over `dao.stream`.
3. Mobile lifecycle hazards: detach/reattach, equal-size surface replacement (epoch bump), stale/retired completions, GPU resource recreation on return, warmup/evidence preservation, close failure retention.
4. Any P0/P1/P2 defects or new regressions.

Report findings with exact `file:line`, severity (`P0`..`P3`), concrete failure scenario, and minimal fix. End with an explicit verdict: `CONFIRMED-FIXED` / `APPROVED` or `CHANGES-REQUESTED`. Do NOT edit any files.
