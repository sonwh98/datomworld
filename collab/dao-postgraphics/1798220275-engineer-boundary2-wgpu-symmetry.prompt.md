# Task: Implement Boundary 2 Two-Adapter Symmetry (`dao.nao.wgpu` → `.native` [Jolt + Flutter `dart:ffi`] & `.web`)

You are a Senior Systems/Clojure/ClojureDart Engineer working inside `/Users/sto/workspace/datomworld-earth-moon-effects` (branch `feat/earth-moon-web-flutter-effect-boundary`, which already contains the verified Boundary 1 `earth_moon_session.cljc` + `dao.stream` refactor for Web CLJS and Flutter CLJD).

## Authoritative Blueprint (Follow §1–§4 Verbatim)
Read `collab/dao-postgraphics/1798219655-architect-boundary2-wgpu-symmetry.qwen4-max.findings.md` first — it is the approved **`READY-FOR-IMPLEMENTATION`** blueprint.

## Exact Scoped File List (9 Files — Zero Edits Outside)
**Add (4):**
1. `lib/jolt_wgpu/ffi.dart` — monomorphic `dart:ffi` shim (binds 8 `jolt_wgpu_*` exports from `native/jolt-wgpu/src/batch/ffi.rs` + libc `malloc`/`free` via `DynamicLibrary.process()`, zero new pub dependencies).
2. `src/cljd/dao/nao/wgpu/native.cljd` — ClojureDart `dao.nao.wgpu.native` adapter mirroring `src/jolt/dao/nao/wgpu/native.jolt`.
3. `src/cljc/datomworld/demo/earth_moon_batch_core.cljc` — portable batch core extracted from `earth_moon_batch.jolt`.
4. `test/cljd/dao/nao/wgpu/native_smoke_test.cljd` — live dylib smoke test (skips cleanly when `native/available?` is false).

**Edit (5):**
5. `src/cljc/dao/nao/wgpu.cljc` — unified `:jolt` / `:cljs` / `:cljd` facade arms for `open-stream`, `poll!`, `open-gpu!`.
6. `src/cljs/dao/postgraphics/web.cljs` — migrate `dao.nao.wgpu.web/open-stream` → `dao.nao.wgpu/open-stream`.
7. `src/jolt/datomworld/demo/earth_moon_batch.jolt` — thin wrapper delegating to `earth_moon_batch_core.cljc` while keeping `send!` and `with-native`.
8. `src/cljd/datomworld/demo/earth_moon.cljd` — render through `dao.nao.wgpu` → `dao.nao.wgpu.native` (offscreen RGBA readback → `ui/decodeImageFromPixels` → managed widget with `ui.Image` disposal), with software fallback when `native/available?` is false.
9. `.gitignore` — replace `/lib/` with `/lib/*` and add `!/lib/jolt_wgpu/` (verify `git status` shows `lib/jolt_wgpu/ffi.dart` unignored while `lib/cljd-out/` and `lib/antlr/` stay ignored).

**Explicitly Untouched:** `native.jolt`, `library.jolt`, `src/cljs/dao/nao/wgpu/web.cljs`, `batch_abi`/`boundary`/`word`/`command`/`flat_codec`/`ledger`/`mock`/`device` (unless CLJD compilation proves a real fault — then minimal `:cljd`-first fix in place and note it), `flutter.cljd`, `earth_moon_mac.cljc`, `earth_moon_session.cljc`, `p2_browser.cljs`, `web_test.cljs`, `earth_moon_batch_test.jolt`, `pubspec.yaml`, and all Rust under `native/`. Do **NOT** commit or push.

## Critical Gotchas to Enforce
1. **CLJD load-safety**: `native/available?` and all shim lookups MUST be lazy inside `try`/`catch` — zero top-level FFI calls! `open_gpu_test.cljc` must stay green on CLJD without the dylib.
2. **`with-redefs` var preservation**: `earth_moon_batch.jolt` wrappers must pass `send!` and `configure!` at call time (never close over core references), so `earth_moon_batch_test.jolt`'s `with-redefs [batch/send! batch/configure!]` keeps biting.
3. **Full-frame readback admission**: Default `:max-fact-bytes` (131072) is too small for full-frame 800×800 RGBA base64 readback (~2.5 MB). Supply an explicit `:facts` admission override in `earth_moon.cljd` (e.g. 4–8 MiB `:max-fact-bytes` / `:max-retained-bytes`) and record the exact chosen budget in findings.
4. **`ui.Image` disposal**: Dispose the previous `ui.Image` on frame replacement and on widget unmount.
5. **Bounded main-isolate pump**: Use an 8 ms wall-clock deadline loop (`DateTime.now().microsecondsSinceEpoch`) in Flutter's `send` — never `Thread/sleep` or unbounded spin.
6. **Reader-conditional ordering**: Name `:cljd` before `:clj` in every shared `#?(...)` conditional (e.g. `f32-bits` in `earth_moon_batch_core.cljc`).
7. **Prebuilt macOS dylib**: Available at `/Users/sto/workspace/datomworld/build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib` (and `.../lib/demo/libjolt_wgpu.dylib`) — use it via `JOLT_WGPU_LIBRARY` for the live macOS Dart FFI smoke test & Jolt live batch check!

## Required Verification (Run All & Report Exact Outputs)
Run every command in Blueprint §4.3 & §4.4 (using the proxy-unset env prefix for Dart/Flutter lanes, and note any sandboxed loopback / offline ANTLR accommodations honestly):
1. `cljstyle check` & `clj -M:kondo --lint` on all touched Clojure files.
2. JVM: `clj -M:test -n dao.nao.wgpu.open-gpu-test -n dao.nao.wgpu.batch-abi-test -n dao.nao.wgpu.boundary-test -n datomworld.demo.earth-moon-session-test -n datomworld.demo.earth-moon-mac-test`
3. CLJS Node: `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^dao[.]nao[.]wgpu[.](open-gpu|web)-test$", :devtools {:preloads [datomworld.demo.earth-moon]}, :output-to "target/boundary2-tests.js"}'`
4. CLJD (without dylib): `bb src/dev/cljd_agg.clj --only dao.nao.wgpu.open-gpu-test,datomworld.demo.earth-moon-session-test,datomworld.demo.earth-moon-mac-test`
5. CLJD demo compile + analysis:
   - `clj -M:clojuredart:cljd compile --offline datomworld.demo.earth-moon`
   - `dart --suppress-analytics analyze --no-fatal-warnings lib/cljd-out/datomworld/demo/earth-moon.dart`
   - `dart --suppress-analytics analyze lib/jolt_wgpu/ffi.dart`
6. Live macOS Dart FFI smoke test (with dylib):
   `JOLT_WGPU_LIBRARY="/Users/sto/workspace/datomworld/build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib" bb src/dev/cljd_agg.clj --only dao.nao.wgpu.native-smoke-test`
   (Also run once without `JOLT_WGPU_LIBRARY` or confirming clean skip when unavailable.)
7. Jolt regression: `earth_moon_batch_test.jolt` + `wgpu_batch_check.jolt` (with `JOLT_WGPU_LIBRARY`) + `bb demo:earth-moon-mac --frames 120 --auto-close` (if Jolt env is present in this checkout or note cleanly).
8. `git diff --check` and `git status -sb` confirming `.gitignore` properly exposes `lib/jolt_wgpu/ffi.dart` and ignores `lib/cljd-out/` & `lib/antlr/`.

Write concise findings to `/Users/sto/workspace/datomworld-earth-moon-effects/collab/dao-postgraphics/1798220275-engineer-boundary2-wgpu-symmetry.findings.md`.
