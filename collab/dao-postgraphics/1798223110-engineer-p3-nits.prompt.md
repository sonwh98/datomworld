# Task: Address All 4 P3 Nits from `qwen4-max` Full-Branch Review

You are continuing inside `/Users/sto/workspace/datomworld-earth-moon-effects` on branch `feat/earth-moon-web-flutter-effect-boundary` (review verdict: `READY-WITH-NITS`, 0 P0 / 0 P1 / 0 P2, 4 P3 nits in `collab/dao-postgraphics/1798222213-reviewer-full-effect-boundary.qwen4-max.findings.md`).

## Strict Scope (2 Files Only)
1. `src/cljd/datomworld/demo/earth_moon.cljd`
2. `src/cljs/dao/postgraphics/web.cljs`
(Plus your findings report `collab/dao-postgraphics/1798223110-engineer-p3-nits.findings.md`.)

Do **NOT** modify any other source/test/config files, and do **NOT** commit or push.

## Exact Fixes
1. **P3-1 (`earth_moon.cljd:170`) — Bounded backoff in poll loop**:
   - Inside the 8 ms poll deadline loop, avoid a 100% CPU tight busy-spin between `gpu/poll!` calls by sleeping briefly (`io/sleep (core/Duration .microseconds 250)`) when more work is pending and enough deadline remains (`< (+ now 250) deadline`, or importing `dart:io` as `io`). Preserve the 8,000 μs wall-clock deadline bound.
2. **P3-2 (`earth_moon.cljd:285-303`) — Failed-render teardown parity with Web**:
   - Match Web (`src/cljs/datomworld/demo/earth_moon.cljs:319-320`): when `:earth-moon/render` replies with `{:status :failed ...}` (e.g. mid-session device loss), tear down cleanly via `stop!` (guarded safely against re-entrant close/double-stop) instead of repeatedly replying `:failed` on every subsequent tick. Log the failure concisely before stopping.
3. **P3-3 (`earth_moon.cljd:205-218`) — Robust `decoding?` latch in `decode-frame!`**:
   - Guard `ui/decodeImageFromPixels` with a monotonically increasing decode token and start timestamp (microseconds).
   - Wrap the call in `try`/`catch Object` so synchronous throws immediately clear the in-flight latch.
   - If a prior decode has exceeded 2 seconds (`2000000` μs) without calling back, expire/supersede the latch so rendering can recover; if a late callback arrives for a superseded token (or after `:disposed`), immediately `.dispose` the `ui.Image` without replacing the active frame or clearing the newer decode's latch.
4. **P3-4 (`src/cljs/dao/postgraphics/web.cljs`) — `cljstyle` formatting**:
   - Format the two pre-existing zero-arg `defn` layouts flagged by `cljstyle check` so `cljstyle check` exits **0** across **all** touched Clojure files including `src/cljs/dao/postgraphics/web.cljs`.

## Required Verification (Run All & Report Exact Outputs)
1. `cljstyle check` across ALL touched Clojure files **including** `src/cljs/dao/postgraphics/web.cljs` (must exit 0!).
2. `clj -M:kondo --lint src/cljd/datomworld/demo/earth_moon.cljd src/cljs/dao/postgraphics/web.cljs` (0 errors).
3. CLJS Node (JDK 21, `datomworld.demo.earth-moon` preloaded):
   `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(datomworld[.]demo[.]earth-moon-(session|input|scene)|dao[.]nao[.]wgpu[.](open-gpu|web|boundary))-test$", :devtools {:preloads [datomworld.demo.earth-moon]}, :output-to "target/p3-nits-tests.js"}'`
4. CLJD compile + Dart analysis (proxy unset):
   - `clj -M:clojuredart:cljd compile --offline datomworld.demo.earth-moon`
   - `dart --suppress-analytics analyze --no-fatal-warnings lib/cljd-out/datomworld/demo/earth-moon.dart`
5. CLJD aggregate (proxy unset, no `-Sdeps`):
   - Without dylib: `bb src/dev/cljd_agg.clj --only dao.nao.wgpu.open-gpu-test,dao.nao.wgpu.native-smoke-test,datomworld.demo.earth-moon-session-test,datomworld.demo.earth-moon-input-test,datomworld.demo.earth-moon-scene-test,datomworld.demo.earth-moon-mac-test`
   - With prebuilt dylib (`JOLT_WGPU_LIBRARY="/Users/sto/workspace/datomworld/build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib"`): `bb src/dev/cljd_agg.clj --only dao.nao.wgpu.native-smoke-test`
6. `git diff --check` and `git status -sb`.
7. Write concise findings to `/Users/sto/workspace/datomworld-earth-moon-effects/collab/dao-postgraphics/1798223110-engineer-p3-nits.findings.md`.
