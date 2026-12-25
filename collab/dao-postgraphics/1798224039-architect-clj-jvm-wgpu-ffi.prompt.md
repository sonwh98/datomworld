# Architect Blueprint: JVM Clojure (`:clj`) `dao.nao.wgpu.native` FFI & Earth/Moon JVM Demo

You are the **Lead System Architect** (`qwen4-max`, read-only) designing the concrete implementation blueprint for adding **JVM Clojure (`:clj`)** as a third consumer of **`dao.nao.wgpu.native`** (alongside Jolt `jolt.ffi` and Flutter CLJD `dart:ffi`), plus a runnable **JVM Earth/Moon demo** using the exact same two-stage algebraic effect architecture (`earth_moon_session.cljc` + `dao.stream` at Boundary 1; `earth_moon_batch_core.cljc` + `dao.nao.wgpu` → `dao.nao.wgpu.native` → Rust `libjolt_wgpu` → `wgpu 31.0.1` at Boundary 2).

Do **not** modify any files. Return your complete structured blueprint directly in your final response (it will be archived to `collab/dao-postgraphics/1798224039-architect-clj-jvm-wgpu-ffi.qwen4-max.findings.md`).

## Environment Ground Truth
- `mise.toml` pins `java = ["21", "17"]` (`openjdk 21.0.2` active).
- `net.java.dev.jna/jna` **`5.16.0`** is already cached locally in `~/.m2/repository/net/java/dev/jna/jna/5.16.0`.
- Prebuilt `libjolt_wgpu.dylib` (`5.5M`) exists at `/Users/sto/workspace/datomworld/build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib`.
- Current worktree `/Users/sto/workspace/datomworld-earth-moon-effects` (`feat/earth-moon-web-flutter-effect-boundary`) already has the Architect-approved Boundary 1 + Boundary 2 refactor (`earth_moon_session.cljc`, `earth_moon_batch_core.cljc`, `dao.nao.wgpu.cljc`, `src/cljd/dao/nao/wgpu/native.cljd`, `lib/jolt_wgpu/ffi.dart`).

## Required Reading (Read Directly)
1. `deps.edn`, `bb.edn`, `mise.toml`
2. `src/cljc/dao/nao/wgpu.cljc`
3. `src/cljc/dao/nao/wgpu/boundary.cljc`, `batch_abi.cljc`, `word.cljc`
4. `src/jolt/dao/nao/wgpu/native.jolt` and `src/jolt/dao/nao/wgpu/library.jolt`
5. `src/cljd/dao/nao/wgpu/native.cljd` and `lib/jolt_wgpu/ffi.dart`
6. `src/cljc/datomworld/demo/earth_moon_session.cljc` and `src/cljc/datomworld/demo/earth_moon_batch_core.cljc`
7. `src/cljd/datomworld/demo/earth_moon.cljd` and `src/jolt/datomworld/demo/earth_moon_desktop.jolt`
8. `native/jolt-wgpu/src/batch/ffi.rs`
9. `test/dao/nao/wgpu/open_gpu_test.cljc` and `test/dao/nao/wgpu/native_smoke_test.cljd`

## Deliverable Sections
1. **JVM FFI Mechanism (`deps.edn` & JDK 17/21 Compatibility)**:
   - Evaluate **JNA (`net.java.dev.jna/jna {:mvn/version "5.16.0"}`)** vs JDK 21 FFM (`--enable-preview`) vs JNI under `java = ["21", "17"]` and `bb test:clj` / CI constraints. Recommend the cleanest zero-friction path (confirming whether JNA should live in top-level `:deps` or an alias — remember `open_gpu_test.cljc` and `dao.nao.wgpu` must remain load-safe when `libjolt_wgpu` is absent or when JNA is/isn't loaded!).
2. **`src/cljc/dao/nao/wgpu.cljc` Reader-Conditional Ordering (CRITICAL)**:
   - Remember **ClojureDart enables BOTH `:cljd` AND `:clj`**, and **Jolt** may also interact with `#?(...)`! Specify the exact `#?(:jolt ... :cljd ... :clj ... :cljs ...)` ordering for `(:require ...)`, `open-stream`, `poll!`, `create-native!`, and `open-gpu!` so CLJD never accidentally reads the JVM `:clj` arm, Jolt never reads `:clj`, and JVM `open_gpu_test.cljc` stays green when `libjolt_wgpu` is absent!
3. **`src/clj/dao/nao/wgpu/native.clj`**:
   - Exact 8-symbol `jolt_wgpu_*` JNA binding signatures (`com.sun.jna.NativeLibrary` / `Function` or `Library` interface — note `u64` / `long` sign-bit round-trip, `Pointer` / `Memory` allocation & freeing, `u32` as `int`, `i64` as `long`).
   - Library path resolution (`JOLT_WGPU_BATCH_LIBRARY` → `JOLT_WGPU_LIBRARY` → `build/native/{macos,linux,windows}/jolt-wgpu/lib/libjolt_wgpu.{dylib,so}` / `jolt_wgpu.dll`) with lazy `available?` try/catch (zero top-level FFI calls!).
   - Mirror `native.jolt` / `native.cljd` (`available?`, `INativeProgress`/`poll!`, `open-stream`, `create!`).
4. **JVM Earth/Moon Demo (`src/clj/datomworld/demo/earth_moon_jvm.clj` + `bb demo:earth-moon-jvm`)**:
   - Exact Boundary 1 (`earth_moon_session.cljc` + cap-64 `requests`/`facts` ringbuffers) + Boundary 2 (`earth_moon_batch_core.cljc` + `dao.nao.wgpu` → `dao.nao.wgpu.native` → `libjolt_wgpu` → `wgpu 31.0.1`) driver.
   - **Windowed interactive mode**: Swing `JFrame` + `BufferedImage` (`TYPE_INT_ARGB` / `TYPE_4BYTE_ABGR` converted from GPU offscreen RGBA readback) with `MouseListener` / `MouseMotionListener` / `KeyListener` / `ComponentListener` emitting `:earth-moon/surface` & `:earth-moon/input` facts (`dao.gui.event`), `ScheduledExecutorService` or Swing `Timer` ticking at 60 Hz, clean `WindowListener` close (`:earth-moon/close`), and real `.rgba` asset loading from `build/assets/` with procedural fallback — zero SDL3 / macOS `-XstartOnFirstThread` friction!
   - **Headless / oracle mode (`--headless --frames N --auto-close`)**: runs offscreen GPU rendering without Swing/AWT display, verifies `session/capture-oracle` (`:pass? true`, `:hemisphere true`, `:texture-tint true`) on real Metal/Vulkan!
   - Exact `bb.edn` task `demo:earth-moon-jvm` definition.
5. **Exact File List, Public Signatures, Tests & Verification Commands**:
   - Include `test/dao/nao/wgpu/native_clj_smoke_test.clj` (clean skip when dylib absent; live Metal readback + idempotent close when `JOLT_WGPU_LIBRARY` is set).
   - Verify zero regressions on CLJ, CLJS, CLJD, and Jolt (`open_gpu_test`, `cljd_agg.clj`, `earth_moon_batch_test.jolt`).
   - Top risks/gotchas (Swing EDT vs GPU thread, RGBA→ARGB pixel conversion endianness, `open_gpu_test.cljc` when `build/native/.../libjolt_wgpu.dylib` exists in a dev checkout!).
