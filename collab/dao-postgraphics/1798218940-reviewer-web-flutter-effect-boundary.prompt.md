# Cross-Family Code Review: Earth/Moon Web CLJS & Flutter CLJD Algebraic Effect Boundary Refactor

You are an independent **Code Reviewer** (`qwen4-max`, read-only) reviewing the uncommitted refactor inside `/Users/sto/workspace/datomworld-earth-moon-effects` (branch `feat/earth-moon-web-flutter-effect-boundary`, branched off `master` @ `19a9a1367`).

Do **not** modify any files. Return your complete structured review directly in your final response (it will be archived to `collab/dao-postgraphics/1798218940-reviewer-web-flutter-effect-boundary.qwen4-max.findings.md`).

## Files to Review Directly (Read Full Contents)
Modified files (4):
1. `src/cljc/datomworld/demo/earth_moon_session.cljc`
2. `src/cljs/datomworld/demo/earth_moon.cljs`
3. `src/cljd/datomworld/demo/earth_moon.cljd`
4. `test/datomworld/demo/earth_moon_session_test.cljc`

Engineer findings (for claimed verification context):
5. `collab/dao-postgraphics/1798218280-engineer-web-flutter-effect-boundary.findings.md`

Reference contracts (read to verify parity & zero regressions):
6. `src/jolt/datomworld/demo/earth_moon_host.jolt`
7. `src/jolt/datomworld/demo/earth_moon_desktop.jolt`
8. `demo/earth_moon_android.jolt`
9. `demo/earth_moon_ios.jolt`
10. `src/cljc/datomworld/demo/earth_moon_input.cljc`
11. `src/cljc/datomworld/demo/earth_moon_runner.cljc` (must remain intact)
12. `src/cljs/datomworld/demo.cljs` and `src/cljd/datomworld/demo/main.cljd` (callers)

## Review Checklist
Check thoroughly and cite exact file:line locations for every finding:
1. **Algebraic-effect boundary parity**:
   - Do Web CLJS and Flutter CLJD run exclusively through `earth_moon_session.cljc` + cap-64 `requests`/`facts` `dao.stream.ringbuffer`s with no bypassed `runner/*` state?
   - Is epoch gating airtight for `:surface`, `:input`, `:tick`, `:stop`, and `:reply`?
   - On resize (epoch advance), are pending `:earth-moon/read-asset` requests cleanly superseded/reissued without leaking pending entries or applying stale callbacks to `textures*` or `facts`?
   - On close/restart, are timers, listeners, observers, input runtimes, and `requests`/`facts` streams closed cleanly in the right order (and what happens if an async image/texture callback fires after close or restart)?
   - Check ringbuffer capacity 64 overflow behavior on rapid pointer moves / resizes / ticks — could `emit!` throw under normal interactive use?
2. **Zero Jolt regression**:
   - `earth_moon_session.cljc` now requires current `:epoch` on `:earth-moon/stop` — confirm `earth_moon_desktop.jolt`, `earth_moon_android.jolt`, `demo/earth_moon_ios.jolt` all pass `:epoch`.
   - Confirm 1-arity `(session/frame state)` and default `:orbit` drag-action on `:earth-moon/open` preserve Jolt behavior unchanged.
   - Confirm `platform-independent-source` check inside `deftest` stays accurate and passes on JVM + CLJD.
3. **Web CLJS specifics**:
   - Reagent reactivity for `animating?*` (Pause/Animate button), `component-did-mount` / `component-will-unmount` lifecycle, `ResizeObserver` initial call & unmount disconnect, canvas pointer capture / coordinate scaling (`dpi-scale` 1.0 vs CSS pixels — verify against `earth_moon_input.cljc`), Pause/Reset button keyboard packets (`:space`, `:key-r`).
   - Any edge case where `window` listeners fire before `start!` finishes or after `stop!`.
4. **Flutter CLJD specifics**:
   - `LayoutBuilder` resize safety (no infinite rebuild loop, no redundant `:surface` facts when constraints stay equal, no side-effect throw during build).
   - `FocusNode` creation inside `view` (check whether recreating `m/FocusNode` on every build matters or if it's unchanged from prior code), `KeyEvent` / `PointerEvent` mapping, `Timer.periodic` and `Future.then` stale-session/epoch guards.
   - Dart types & imports compatibility (`dart:async`, `dart:core`, `dart:typed_data`, `dao.stream`, `dao.postgraphics.terminal`).
5. **Verdict & Severity Classification**:
   - Classify each issue as **P0** (broken/data loss/security), **P1** (correctness bug/regression), **P2** (real edge case/lifecycle bug worth fixing before merge), or **P3** (minor nit/cleanup).
   - End with an explicit verdict line: **`VERDICT: READY`**, **`VERDICT: READY-WITH-NITS`**, or **`VERDICT: CHANGES-REQUESTED`**.
