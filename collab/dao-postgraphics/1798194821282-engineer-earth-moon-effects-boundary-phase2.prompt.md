Created-GMT: 2026-12-25 10:33:41 GMT
Created-Local: 2026-12-25 05:33:41 EST
Coding-Agent: codex
Session-ID: 01a2acb4-94e0-7072-91fd-772aaebe9302
# Task: earth-moon-effects-boundary-phase2

Implement **Phase 2** of the Earth/Moon `dao.stream` algebraic-effects host-boundary refactor inside `/home/sto/workspace/datomworld-earth-moon-effects-boundary` (`feat/earth-moon-effects-boundary`), keeping all Phase 1 changes intact.

Read first:
- `collab/dao-postgraphics/1798194447188-review-earth-moon-effects-boundary-phase1.qwen4-max.findings.md`
- `collab/dao-postgraphics/1798194782580-architect-signoff-effects-phase1.gpt-6.2-sol.findings.md`
- `demo/earth_moon_android.jolt`
- `demo/earth_moon_ios.jolt`
- `tools/earth-moon-launcher-app/build.sh`
- `tools/earth-moon-ios-app/stage.sh`

Required changes:
1. **Address Architect pre-Phase-2 conditions & key P3s from `qwen4-max`:**
   - **P3-1 (`earth_moon_session.cljc`, `earth_moon_host_test.jolt`):** Distinguish failed close from successful close in session state (e.g. `:phase :close-failed` when reply status is not `:closed`, instead of unconditionally `:closed`). Update tests accordingly.
   - **P3-3 (`earth_moon_session.cljc`, `earth_moon_session_test.cljc`):** Prevent same-epoch metrics updates from desyncing hit geometry from the presented frame — only update `:metrics` when epoch strictly advances (`>`), or carry the request's metrics into the `:presented` geometry update. Add a test covering this.
   - **P3-4 (`earth_moon_session_test.cljc`):** Tighten the purity guard regex to also catch `mac\?`, `linux\?`, `windows\?`, `android\?`, `ios\?`.
   - **P3-6 (`earth_moon_session_test.cljc`):** Add focused tests for `:failed` render reply mid-session, stale/wrong `render-id` capture refusal, and render rejection while `:available?` false / `:stop?` true.
   - **P3-7 (`earth_moon_host.jolt`):** Skip `batch/configure!` when mode is `:offscreen`.
2. **Migrate Android and iOS onscreen interpreters to `earth_moon_session.cljc`:**
   - `demo/earth_moon_android.jolt`: Keep relay polling, native window descriptor creation, `host-facts!`, `pointer-packets!`, `read-rgba!`, and host pacing inside the Android host interpreter. Emit surface availability/metrics/epoch transitions (including detach/reattach on surface loss/return), input packets, ticks, and stop requests as `dao.stream` facts; drive frame requests, texture reads, and close through `earth_moon_session.cljc`.
   - `demo/earth_moon_ios.jolt`: Keep `surface!`, UIKit descriptor construction, activity/stop polling, pointer queue draining, bundle reads, and `c-pump` inside the iOS host interpreter. Preserve `detach!` and `attach!` on backgrounding and epoch change (including GPU resource recreation), plus warmup and evidence hooks, driving session transitions through `earth_moon_session.cljc`.
   - Update `tools/earth-moon-launcher-app/build.sh` and `tools/earth-moon-ios-app/stage.sh` ONLY if they need to copy/include the new `src/cljc/datomworld/demo/earth_moon_session.cljc` (and any shared helper namespaces you require) so packaging stays intact!
   - Keep `src/cljc/datomworld/demo/earth_moon_session.cljc` strictly free of OS branches (`windows?`/`linux?`/`mac?`/`android?`/`ios?`).
3. **Verification:**
   - Run `clojure -M:test -n datomworld.demo.earth-moon-session-test -n datomworld.demo.earth-moon-scene-test -n datomworld.demo.earth-moon-input-test -n datomworld.demo.earth-moon-mac-test`
   - Run `"$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj datomworld.demo.earth-moon-host-test`
   - Add or extend a focused stream trace test verifying mobile-style lifecycle: surface unavailable -> suspend presentation (no new presents) -> surface returns with new epoch -> late completion from old epoch ignored -> resume presenting cleanly.
   - Verify `env -u DISPLAY bb demo:earth-moon-linux --headless`, `--headless --orbit`, `xvfb-run` 20-frame resize, and `bb test:earth-moon-linux-x11` remain green.
   - Check syntax / loadability of `demo/earth_moon_android.jolt` and `demo/earth_moon_ios.jolt` as far as possible on Linux without Android SDK / Xcode, and report clearly what remains unexecuted on mobile devices.
   - Do NOT commit any changes.

Begin the final response with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then summarize changed files, exact commands run, observed outputs, and any limitations.
