# Cross-Family Code Review: Complete Earth/Moon Boundary 1 + Boundary 2 Symmetry Refactor

You are an independent **Code Reviewer** (`qwen4-max`, read-only) reviewing the complete uncommitted branch state inside `/Users/sto/workspace/datomworld-earth-moon-effects` (`feat/earth-moon-web-flutter-effect-boundary`, branched off `master` @ `19a9a1367`).

Do **not** modify any files. Return your complete structured review directly in your final response (it will be archived to `collab/dao-postgraphics/1798222213-reviewer-full-effect-boundary.qwen4-max.findings.md`).

## Target Architecture Being Reviewed
- **Boundary 1 (App ↔ Host OS)**: All 8 Earth/Moon targets run through `earth_moon_session.cljc` + `dao.stream` cap-64 request/fact ringbuffers. Obsolete `earth_moon_runner.cljc` is deleted (`0` grep hits).
- **Boundary 2 (Host ↔ GPU)**: `dao.nao.wgpu` (`dao.nao.wgpu.boundary` + `dao.stream`) is the single shared GPU protocol facade:
  - `dao.nao.wgpu.native`: shared by 6 Jolt targets (`native.jolt` via `jolt.ffi`) and Flutter CLJD (`native.cljd` + `lib/jolt_wgpu/ffi.dart` via `dart:ffi`) → Rust `native/jolt-wgpu` (`libjolt_wgpu`) → `wgpu 31.0.1`.
  - `dao.nao.wgpu.web`: Web CLJS (`earth_moon.cljs` primary WebGPU via `dao.nao.wgpu/open-stream` + `earth_moon_batch_core.cljc`).
  - Canvas2D (`dao.postgraphics.web`) and `dart:ui` 2D Canvas (`dao.postgraphics.flutter`) remain strictly as no-WGPU fallbacks.

## Files to Review Directly (Read Full Contents / Diffs)
Added (4):
1. `lib/jolt_wgpu/ffi.dart`
2. `src/cljd/dao/nao/wgpu/native.cljd`
3. `src/cljc/datomworld/demo/earth_moon_batch_core.cljc`
4. `test/dao/nao/wgpu/native_smoke_test.cljd`

Modified (12) + Deleted (1):
5. `.gitignore`
6. `src/cljc/dao/nao/wgpu.cljc`
7. `src/cljc/dao/nao/wgpu/boundary.cljc`
8. `src/cljc/datomworld/demo/earth_moon_mac.cljc`
9. `src/cljc/datomworld/demo/earth_moon_scene.cljc`
10. `src/cljc/datomworld/demo/earth_moon_session.cljc`
11. `src/cljd/datomworld/demo/earth_moon.cljd`
12. `src/cljs/dao/postgraphics/web.cljs`
13. `src/cljs/datomworld/demo/earth_moon.cljs`
14. `src/jolt/datomworld/demo/earth_moon_batch.jolt`
15. `test/datomworld/demo/earth_moon_input_test.cljc`
16. `test/datomworld/demo/earth_moon_session_test.cljc`
17. Deleted: `src/cljc/datomworld/demo/earth_moon_runner.cljc`

Engineer findings (for claimed verification context):
18. `collab/dao-postgraphics/1798218280-engineer-web-flutter-effect-boundary.findings.md`
19. `collab/dao-postgraphics/1798220275-engineer-boundary2-wgpu-symmetry.findings.md`
20. `collab/dao-postgraphics/1798221609-engineer-web-wgpu-and-runner-delete.findings.md`

## Review Checklist (Cite Exact `file:line` Locations)
1. **Architecture & Boundary 1 / 2 Symmetry**:
   - Unified `dao.nao.wgpu` facade dispatch (`:jolt`, `:cljs`, `:cljd`), no circular requires, load-safe on CLJD when `libjolt_wgpu` is absent.
   - `earth_moon_session.cljc` epoch gating on `:surface`, `:input`, `:tick`, `:stop`, `:reply`; 1-arity `frame` and `:orbit` default preserved for Jolt.
   - `earth_moon_runner.cljc` completely gone, `ring-darkness` math identical in `earth_moon_scene.cljc`.
2. **Dart FFI & Native Safety (`lib/jolt_wgpu/ffi.dart`, `src/cljd/dao/nao/wgpu/native.cljd`)**:
   - Verify all 8 C-ABI signatures match `native/jolt-wgpu/src/batch/ffi.rs` (`u32`, `u64`, `i64`, pointers).
   - Check memory management (`malloc`/`free` in `finally`, zero pointer escapes, `Uint8List.fromList` copy-out before free, null-check).
   - Check lazy `isAvailable()` try/catch, u64 sign round-trip, `boundary.cljc` CLJD base64 validator equivalence (alphabet, padding, length, no regex stack overflow).
3. **Web CLJS & Flutter CLJD GPU Drivers**:
   - Web (`earth_moon.cljs`): async `:dao.nao.wgpu/ready` gating, single frame in flight, callback/fact-driven `send` correlation by queue sequence, RGBA `getImageData` conversion, resize generation advance, missing-adapter / `:lost` / `:refused` cleanup, Canvas2D fallback when `navigator.gpu` absent, Reagent `animating?*` reactivity, `window` / `ResizeObserver` unmount cleanup.
   - Flutter (`earth_moon.cljd`): offscreen context lifecycle, 8 MiB readback `:facts` admission override, 1024px cap, 8 ms poll deadline loop, in-flight readback identity across ticks, `ui.Image` dispose-on-replace and dispose-on-unmount (including late decode after teardown), software fallback when dylib absent, `LayoutBuilder` resize safety.
4. **Zero Jolt Regression**:
   - `earth_moon_batch.jolt` wrapper passes `send!` / `configure!` at call time so `earth_moon_batch_test.jolt` `with-redefs` still works.
   - Check all `:earth-moon/stop` emitters pass `:epoch`.
5. **Tests & `.gitignore`**:
   - `.gitignore` exposes `lib/jolt_wgpu/ffi.dart` while keeping `lib/cljd-out/` and `lib/antlr/` ignored.
   - `earth_moon_input_test.cljc` preserves equivalent coverage after runner removal; `native_smoke_test.cljd` skips cleanly when unavailable.
6. **Severity & Verdict**:
   - Classify each issue **P0** (broken/data loss/crash/security), **P1** (correctness bug/regression), **P2** (edge case worth fixing before merge), or **P3** (minor nit).
   - End with explicit line: **`VERDICT: READY`**, **`VERDICT: READY-WITH-NITS`**, or **`VERDICT: CHANGES-REQUESTED`**.
