# Task: Refactor Web CLJS & Flutter CLJD Earth/Moon Demos onto the `earth_moon_session.cljc` + `dao.stream` Algebraic Effect Boundary

You are a Senior Clojure/ClojureScript/ClojureDart Engineer working inside isolated worktree `/Users/sto/workspace/datomworld-earth-moon-effects` on branch `feat/earth-moon-web-flutter-effect-boundary` (branched off `master` @ `19a9a1367`).

## Goal
Refactor both `src/cljs/datomworld/demo/earth_moon.cljs` and `src/cljd/datomworld/demo/earth_moon.cljd` so they follow the **exact same** `earth_moon_session.cljc` + `dao.stream` algebraic effect host boundary (`requests` and `facts` cap-64 ringbuffers, `interpret!`, epoch-gated `:reply` / `:surface` / `:input` / `:tick` / `:stop`) as the 6 Jolt Earth/Moon demos.

## Required Reading First
1. `src/cljc/datomworld/demo/earth_moon_session.cljc`
2. `src/jolt/datomworld/demo/earth_moon_host.jolt`
3. `src/cljc/datomworld/demo/earth_moon_runner.cljc`
4. `src/cljc/datomworld/demo/earth_moon_input.cljc`
5. `src/cljs/datomworld/demo/earth_moon.cljs`
6. `src/cljd/datomworld/demo/earth_moon.cljd`
7. `test/datomworld/demo/earth_moon_session_test.cljc`

## Scoped Changes & Hard Boundaries
- **Allowed files to edit**:
  - `src/cljc/datomworld/demo/earth_moon_session.cljc`
  - `src/cljs/datomworld/demo/earth_moon.cljs`
  - `src/cljd/datomworld/demo/earth_moon.cljd`
  - `test/datomworld/demo/earth_moon_session_test.cljc`
  - Findings report: `collab/dao-postgraphics/1798218280-engineer-web-flutter-effect-boundary.findings.md`
- Do **NOT** delete or break `src/cljc/datomworld/demo/earth_moon_runner.cljc` (still used by `earth_moon_mac.cljc` for `ring-darkness` and `test/datomworld/demo/earth_moon_input_test.cljc`).
- Do **NOT** modify `demo/*.jolt`, `src/jolt/`, `native/`, `bb.edn`, or `docs/`.
- Do **NOT** commit or push. Leave changes cleanly in the worktree for cross-family review.

### Specific Requirements
1. **`src/cljc/datomworld/demo/earth_moon_session.cljc`** (minimal, backwards-compatible extensions only):
   - Add 2-arity `(frame [state textures])`: 1-arity calls `(frame state {:earth-tex :earth :moon-tex :moon :ring-tex :ring})` so all Jolt callers and existing tests stay identical; 2-arity lets Web/Flutter supply loaded host texture maps (`{:earth-tex ... :moon-tex ... :ring-tex ...}`).
   - In `consume` for `:earth-moon/open`: pass `{:drag-action (or (:drag-action req) :orbit)}` to `input/initial` so Jolt/tests remain `:orbit` by default while Web/Flutter pass `:drag-action :scrub`.
   - Keep `platform-independent-source` clean (no OS checks, no `System/get`).
   - Note: check whether `earth_moon_session.cljc` compiles cleanly on CLJS and CLJD (especially its `earth_moon_mac` require). If anything breaks compilation in CLJS/CLJD, fix cleanly within the scoped files or report immediately.
2. **`src/cljs/datomworld/demo/earth_moon.cljs`** (Web CLJS Algebraic Effect Interpreter):
   - Replace direct `runner/*` runtime/state calls with a `dao.stream` host connection matching `earth_moon_host.jolt`:
     - `requests` and `facts` cap-64 `dao.stream.ringbuffer`s, `frame-stream` cap-4 ringbuffer (for `pg/postgraphics-widget`), `session` atom, `textures*` atom, and a Reagent `animating?*` atom synced on `drain!` so the Pause/Animate button re-renders.
     - `publish!` emits onto `facts` ringbuffer and runs `session/drain!`, syncing `animating?*`.
     - `exchange!` runs `session/request` → emits onto `requests` → reads from `requests` cursor → dispatches `interpret!` → publishes `:earth-moon/reply` (synchronous for `:open`/`:render`/`:close`, synchronous for `:ring` 2D canvas, async on `js/Image.onload` for `:earth`/`:moon`, guarding against closed/stale epoch before publishing async replies).
     - `interpret!` handles `:earth-moon/open` (`:drag-action :scrub`), `:earth-moon/read-asset` (`:earth`, `:moon`, `:ring`), `:earth-moon/render` (`(pg/put-frame! frame-stream frame)` → `{:status :presented}`), and `:earth-moon/close` (clears interval & canvas listeners, runs `session/close-input!`, closes `requests`/`facts` streams → `{:status :closed}`).
     - Event sources (`window` keydown/keyup/focus/blur, canvas `pointer*`, `ResizeObserver`, `setInterval` tick, and Pause/Reset buttons) all publish typed facts (`:earth-moon/surface`, `:earth-moon/input`, `:earth-moon/tick`) onto `facts` and dispatch `:earth-moon/render` on tick/input. (For Pause/Reset buttons, emit `:input` keyboard facts for `:space`/`:key-r` so they go through the same pure `earth_moon_input` state machine — no bypassing `session`!)
     - Keep `runner/ring-darkness` reuse (or pure helper) so ring shading math stays shared.
     - Update the prose inside `main-view` to accurately describe `earth-moon-session` + `dao.stream` request/fact boundary.
     - Export/keep `start!`, `stop!`, `dispose!`, and `main-view` working cleanly for `src/cljs/datomworld/demo.cljs`.
3. **`src/cljd/datomworld/demo/earth_moon.cljd`** (Flutter CLJD Algebraic Effect Interpreter):
   - Mirror the exact same `dao.stream` host connection (`requests` & `facts` cap-64 ringbuffers, `frame-stream` cap-4 ringbuffer, `session` atom, `textures*` atom).
   - `interpret!` handles `:earth-moon/open` (`:drag-action :scrub`), `:earth-moon/read-asset` (`:earth`, `:moon`, `:ring` via `Future.then`, guarding against closed/stale epoch before storing texture and publishing `:earth-moon/reply`), `:earth-moon/render` (`(terminal/put-frame! frame-stream frame)` → `{:status :presented}`), and `:earth-moon/close` (cancels `async/Timer`, runs `session/close-input!`, closes `requests`/`facts` streams → `{:status :closed}`).
   - Event sources (`LayoutBuilder` resize emitting `:earth-moon/surface` only when metrics change, `Focus` `onKeyEvent` / `onFocusChange` → `:earth-moon/input`, `Listener` `onPointer*` → `:earth-moon/input`, `Timer.periodic` → `:earth-moon/tick` + `:earth-moon/render`).
   - Keep `start!`, `stop!`, and `view` working cleanly for `src/cljd/datomworld/demo/main.cljd`.
4. **`test/datomworld/demo/earth_moon_session_test.cljc`**:
   - Move `#?(:clj ...)` inside `deftest platform-independent-source` (fixes CLJD test loader error `Method not found: 'platform_independent_source'`).
   - Add focused tests covering:
     - `:earth-moon/open` with `:drag-action :scrub` vs default `:orbit`
     - 2-arity `(session/frame state custom-textures)`
     - Async `:earth-moon/read-asset` pending/reply matching `:id`/`:epoch` (including stale-epoch reply dropped safely)

## Required Verification (Report Exact Outputs)
1. `cljstyle check src/cljc/datomworld/demo/earth_moon_session.cljc src/cljs/datomworld/demo/earth_moon.cljs src/cljd/datomworld/demo/earth_moon.cljd test/datomworld/demo/earth_moon_session_test.cljc`
2. `clj -M:kondo --lint src/cljc/datomworld/demo/earth_moon_session.cljc src/cljs/datomworld/demo/earth_moon.cljs src/cljd/datomworld/demo/earth_moon.cljd test/datomworld/demo/earth_moon_session_test.cljc`
3. CLJ tests: `clj -M:test -n datomworld.demo.earth-moon-session-test -n datomworld.demo.earth-moon-input-test -n datomworld.demo.earth-moon-scene-test -n datomworld.demo.earth-moon-mac-test`
4. CLJS compile/check: inspect `bb.edn` / `shadow-cljs.edn` and run the minimal CLJS compile/test check covering `datomworld.demo.earth-moon` and `datomworld.demo.earth-moon-session-test` (do NOT run full `bb test`).
5. CLJD check (unset proxy env vars!):
   `env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-session-test`
   Also compile-check `datomworld.demo.earth-moon` CLJD if a `bb`/cljd task exists.
6. Write concise findings to `/Users/sto/workspace/datomworld-earth-moon-effects/collab/dao-postgraphics/1798218280-engineer-web-flutter-effect-boundary.findings.md` with files changed, design notes, any edge cases found, and exact verification outputs.
