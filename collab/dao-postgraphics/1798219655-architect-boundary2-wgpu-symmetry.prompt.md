# Architect Blueprint: Boundary 2 Two-Adapter Symmetry (`dao.nao.wgpu` → `.native` [Jolt + Flutter `dart:ffi`] & `.web`)

You are the **Architect** (`qwen4-max`, read-only) designing the concrete implementation blueprint for refactoring Boundary 2 in `/Users/sto/workspace/datomworld-earth-moon-effects` (`feat/earth-moon-web-flutter-effect-boundary`, which already contains the verified Boundary 1 `earth_moon_session.cljc` + `dao.stream` refactor for Web CLJS and Flutter CLJD).

Do **not** modify any files. Return your complete structured blueprint directly in your final response (it will be archived to `collab/dao-postgraphics/1798219655-architect-boundary2-wgpu-symmetry.qwen4-max.findings.md`).

## Architectural Mandate (User Decision)
- **`dao.nao.wgpu`** (`dao.nao.wgpu.boundary` + `dao.stream`) is the single shared GPU protocol facade across all 8 Earth/Moon targets.
- Boundary 2 has **two** adapters:
  1. **`dao.nao.wgpu.native`**:
     - `src/jolt/dao/nao/wgpu/native.jolt` (existing, `jolt.ffi` — 6 Jolt targets)
     - `src/cljd/dao/nao/wgpu/native.cljd` (new, `dart:ffi` — Flutter CLJD calls `libjolt_wgpu` directly!)
  2. **`dao.nao.wgpu.web`**:
     - `src/cljs/dao/nao/wgpu/web.cljs` (existing, Browser WebGPU)
- All callers (Jolt, Web CLJS, Flutter CLJD) go through `dao.nao.wgpu` (`open-stream`, `poll!`, `open-gpu!`) rather than bypassing into `dao.nao.wgpu.web` directly or rendering via `dart:ui` 2D software `Canvas` in the Earth/Moon Flutter demo.

## Required Reading (Read Directly)
1. `src/cljc/dao/nao/wgpu.cljc`
2. `src/cljc/dao/nao/wgpu/batch_abi.cljc`, `boundary.cljc`, `word.cljc`
3. `src/jolt/dao/nao/wgpu/native.jolt` and `src/jolt/dao/nao/wgpu/library.jolt`
4. `src/cljs/dao/nao/wgpu/web.cljs` and `src/cljs/dao/postgraphics/web.cljs`
5. `src/cljd/dao/postgraphics/flutter.cljd` and `src/cljd/datomworld/demo/earth_moon.cljd`
6. `src/jolt/datomworld/demo/earth_moon_batch.jolt`
7. `pubspec.yaml` (check dependencies — e.g., is `package:ffi` present or should `native.cljd` bind `libc` `malloc`/`free` via `dart:ffi`?)
8. `native/jolt-wgpu/src/lib.rs` (verify exact C-ABI signatures of the 8 `jolt_wgpu_*` exports)

## Deliverable Sections
1. **Unified `dao.nao.wgpu` Facade (`src/cljc/dao/nao/wgpu.cljc`)**:
   - Exact `#?(:jolt ... :cljs ... :cljd ...)` reader conditionals for `open-stream`, `poll!`, and `open-gpu!` without breaking JVM/CLJS/CLJD compilation or introducing circular requires.
   - How `src/cljs/dao/postgraphics/web.cljs` migrates from `dao.nao.wgpu.web/open-stream` to `dao.nao.wgpu/open-stream`.
   - Any reader-conditional changes needed inside `batch_abi.cljc`, `boundary.cljc`, or `word.cljc` so they compile and pass on CLJD (watch out for `dao.host.bytes`, `bit-shift-*`, unsigned 32-bit math, and `#?(:jolt ...)` vs `#?(:cljd ...)`!).
2. **`src/cljd/dao/nao/wgpu/native.cljd` (`dart:ffi` Implementation)**:
   - Exact ClojureDart `dart:ffi` binding signatures matching the 8 `jolt_wgpu_*` `extern "C"` exports in `native/jolt-wgpu/src/lib.rs`.
   - Library resolution (`JOLT_WGPU_LIBRARY` env via `dart:io` `Platform.environment`, default `build/native/macos/jolt-wgpu/lib/demo/libjolt_wgpu.dylib` / `.so` / `.dll`, or `DynamicLibrary.process()` fallback).
   - Native memory allocation/freeing strategy compatible with current `pubspec.yaml` (zero new pub dependencies unless strictly required; e.g., `libc` `calloc`/`malloc`/`free` via `DynamicLibrary.process()` or `dart:ffi` `calloc` if `package:ffi` is already present).
   - Byte-buffer marshaling between `dao.host.bytes` / `Uint8List` and `Pointer<Uint8>`, mirroring `native.jolt`'s `copy-in`, `last-error`, `open-stream`, `poll!`, and `create!`.
3. **Flutter Earth/Moon Rendering Through `dao.nao.wgpu` → `dao.nao.wgpu.native`**:
   - How `src/cljd/datomworld/demo/earth_moon.cljd` drives `dao.nao.wgpu/open-stream` with the shared `earth_moon_batch` / `dao.postgraphics.canvas` scene encoding (check whether `earth_moon_batch.jolt` has pure logic that should live in `.cljc` or be shared cleanly so Flutter doesn't duplicate batch encoding!).
   - Concrete frame presentation path on Flutter (e.g., offscreen RGBA readback from `libjolt_wgpu` → `dart:ui.decodeImageFromPixels` → `RawImage`, with clean disposal of `ui.Image`), keeping headless `flutter test` runnable when `libjolt_wgpu` is absent (using `:mock` backend via `dao.nao.wgpu/open-gpu!` or explicit test override).
   - What happens to `src/cljd/dao/postgraphics/flutter.cljd` (leave untouched if other callers/tests depend on it, or state exact impact).
4. **Exact File List, Public Signatures, & Risks**:
   - Minimal scoped file list for `gpt-6.2-sol` to edit/add (zero edits outside scope).
   - Exact CLJ, CLJS, CLJD (`cljd_agg.clj` + `dart analyze`), and live macOS `libjolt_wgpu.dylib` Dart smoke-test commands.
   - Top risks/gotchas (ClojureDart `dart:ffi` `NativeFunction` / `Pointer` interop quirks, main-isolate blocking on readback, macOS library rpath/signing, `f32-bits` IEEE-754 encoding in Dart via `ByteData`).
