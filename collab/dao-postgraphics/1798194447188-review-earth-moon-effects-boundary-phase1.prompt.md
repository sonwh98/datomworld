Created-GMT: 2026-12-25 10:27:27 GMT
Created-Local: 2026-12-25 05:27:27 EST
Coding-Agent: qwen
Session-ID: 2d86edab-1f9a-4057-b24c-be15ef9f1090
# Task: review-earth-moon-effects-boundary-phase1

Role: Adversarial Reviewer (read-only / plan mode)

Review Phase 1 of the Earth/Moon `dao.stream` algebraic-effects host-boundary refactor in `/home/sto/workspace/datomworld-earth-moon-effects-boundary` (`feat/earth-moon-effects-boundary`, branched from `master@fa7dc65b`).

Design reference:
- `collab/dao-postgraphics/1798192098897-architect-earth-moon-effects-boundary.gpt-6.2-sol.findings.md`

Changed / added files:
- `src/cljc/datomworld/demo/earth_moon_session.cljc` (new)
- `src/jolt/datomworld/demo/earth_moon_desktop.jolt` (new)
- `src/jolt/datomworld/demo/earth_moon_host.jolt` (new)
- `src/jolt/datomworld/demo/earth_moon_scheme_assets.jolt` (new)
- `demo/earth_moon_mac.jolt`
- `demo/earth_moon_windows.jolt` (new)
- `demo/earth_moon_linux.jolt` (new)
- `demo/earth_moon_headless.jolt`
- `tools/earth-moon-linux/run.sh`
- `bb.edn`
- `test/datomworld/demo/earth_moon_session_test.cljc` (new)
- `test/datomworld/demo/earth_moon_host_test.jolt` (new)

Observed verification results on this revision:
- `clojure -M:test -n datomworld.demo.earth-moon-session-test -n datomworld.demo.earth-moon-scene-test -n datomworld.demo.earth-moon-input-test -n datomworld.demo.earth-moon-mac-test` → 27 tests, 243 assertions, 0 failures/errors.
- `"$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj datomworld.demo.earth-moon-host-test` → 1 test, 9 assertions, 0 failures/errors.
- `env -u DISPLAY bb demo:earth-moon-linux --headless` → `readback=PASS`.
- `env -u DISPLAY bb demo:earth-moon-linux --headless --orbit` → `camera=PASS`, `distinct=PASS`, both RGBA files 1,920,000 bytes.
- `xvfb-run -a -s "-screen 0 1024x768x24" bb demo:earth-moon-linux --frames 20 --auto-close --resize-at 5 640 480` → resized to 640x480, `presented=20 skipped=0 occluded=0`.
- `bb test:earth-moon-linux-x11` → PASS.
- Zero OS-branch check on `src/cljc/datomworld/demo/earth_moon_session.cljc` → CLEAN.

Check specifically for:
1. **Algebraic-effects / host-boundary leakage:** Does `earth_moon_session.cljc` stay strictly pure over `dao.stream` request/fact payloads (no OS branches, no direct host function callbacks, no FFI/file/platform imports)? Are platform differences truly isolated in `demo/earth_moon_{mac,windows,linux,headless}.jolt` and host interpreters?
2. **Lifecycle / epoch / close invariants:** Request ID correlation, retired-epoch late completions ignored, skipped presentation never advances last-presented frame or hit geometry, close stops input and settles/rejects in-flight work, GPU close strictly precedes native window destruction, window retained on GPU close failure.
3. **Asset validation & procedural fallback:** Complete-set fallback, invalid RGBA byte-length rejection, Windows Scheme bytevector reader vs POSIX reader isolation.
4. **Cross-platform regressions:** macOS and Windows entrypoints (`demo/earth_moon_mac.jolt`, `demo/earth_moon_windows.jolt`, `bb.edn` `demo:earth-moon-win`, `src/dev/jolt_win_demo.clj`), Linux launcher flags and output markers.
5. **Test quality:** Do `earth_moon_session_test.cljc` and `earth_moon_host_test.jolt` genuinely exercise failure/edge paths?

Report findings with exact `file:line`, severity (`P0`..`P3`), concrete failure scenario, and minimal fix. Do NOT edit any files.
