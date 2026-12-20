# Gemini Desktop Findings — `wgpu-rs` on Android (2025–2026): State of the Art for an Embedded Offscreen Renderer

Date: 2026-12-20
Prompt: `collab/dao-postgraphics/1797724100001-gemini-desktop-wgpu-android-state.prompt.md`

---

## Q1. `wgpu` Backend Support on Android (2025–2026)

- **Vulkan vs. GLES backend posture:**
  - `wgpu_hal` treats **Vulkan** (via `ash`) as the **primary** Android backend and **GLES 3.0+** (`gles` module) as a **secondary, partial** backend whose reduced feature set is exposed via `DownlevelCapabilities` on `ExposedAdapter::capabilities` ([wgpu/wgpu-hal/README.md](https://github.com/gfx-rs/wgpu/blob/trunk/wgpu-hal/README.md), [gfx-rs/wgpu](https://github.com/gfx-rs/wgpu)).
  - Runtime selection can be overridden via `WGPU_BACKEND=vulkan,gl` and `WGPU_ADAPTER_NAME` ([gfx-rs/wgpu](https://github.com/gfx-rs/wgpu)).
  - For ecosystem alignment, Flutter's own **Impeller** engine defaults to Vulkan on Android **API 29+** (since Flutter 3.27) and automatically falls back to OpenGLES when a device lacks Vulkan or hits Vulkan driver blocklists ([Flutter Impeller docs](https://docs.flutter.dev/perf/impeller)).
- **Android / HAL interop status in `wgpu` 30–31:**
  - `wgpu` still has **no portable external-memory import API**; upstream tracking remains in the lineage of [gfx-rs/wgpu#2320](https://github.com/gfx-rs/wgpu/issues/2320) ([water-rs/wgpu-external-frame](https://github.com/water-rs/wgpu-external-frame)).
  - Recent releases added `Texture::mark_externally_initialized()` (#10075) to avoid lazy clears on textures written via `as_hal`, plus `validate_device_descriptor` / `validate_texture_descriptor` (#9967, #9979) ([wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).
  - `wgpu` 31 removed the `parking_lot` feature (#9780) and enabled `no_std` builds for `wgpu-core` (#9859) ([wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).
  - Direct `AHardwareBuffer` import into `wgpu` requires raw Vulkan HAL interop (`as_hal` + `VK_ANDROID_external_memory_android_hardware_buffer`, plus `VkSamplerYcbcrConversion` for external formats), as done in [water-rs/wgpu-external-frame](https://github.com/water-rs/wgpu-external-frame).
- **Vendor / driver landmines (2024–2026 trackers):**
  - **Mali (ARM / MediaTek):** `wgpu` fixed a crash on some Mali Android drivers in PR #8769 ([wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)). On Flutter Impeller/Vulkan, **Mali-G52 MC2** (MediaTek Helio G85, Moto G31, Android 12) reproduces `VK_ERROR_DEVICE_LOST` / `Fence wait failed: ErrorDeviceLost` under repeated surface/video churn; switching to GLES avoids it ([flutter/flutter#187840](https://github.com/flutter/flutter/issues/187840), dup of #180054).
  - **PowerVR (Imagination / MediaTek TV):** **PowerVR B-Series BXE-4-32** (TCL G10 Android TV) exhibits stale, ghosted, uncleared frames under Impeller/Vulkan; forcing `<meta-data android:name="io.flutter.embedding.android.ImpellerBackend" android:value="opengles" />` fixes it ([flutter/flutter#189767](https://github.com/flutter/flutter/issues/189767), Jul 2026).
  - **Adreno (Qualcomm):** On **Adreno 540** (Snapdragon 835, Android 10, Vulkan 1.1.128 `V@0555.0`), compute shaders with `@workgroup_size(1)` writing components of a `var<workgroup>` vector read back wrong values because the driver compiler forwards Naga's zero-initializing `OpStore` past component stores; Adreno 740 passes ([gfx-rs/wgpu#11383](https://github.com/gfx-rs/wgpu/issues/11383), Dec 2026). Earlier Vulkan rendering artifacts were also filed against **Adreno 740** and **Adreno 725** ([gfx-rs/wgpu#6340](https://github.com/gfx-rs/wgpu/issues/6340)).
  - **Samsung Xclipse 920 (Vulkan 1.1):** Image/text corruption reported under Impeller Vulkan ([flutter/flutter#159935](https://github.com/flutter/flutter/issues/159935), referencing #161334).

---

## Q2. Offscreen + External-Texture Architecture on Flutter Android

### `TextureRegistry.SurfaceProducer` lifecycle & crop/rotation semantics (API 29+)
- `SurfaceProducer` is Flutter's recommended Android external-texture API for Impeller, replacing `createSurfaceTexture()` ([New APIs for Android plugins that render to a Surface](https://docs.flutter.dev/release/breaking-changes/android-surface-plugins), updated Jul 2026). Usable in stable **Flutter 3.24+**.
- **Callback migrations:**
  - **Flutter 3.27:** Deprecated `onSurfaceCreated` → **`onSurfaceAvailable`** (old callback fired spuriously on `onResume` even when no surface was destroyed — [flutter/flutter#155131](https://github.com/flutter/flutter/issues/155131)) and added **`handlesCropAndRotation()`**.
  - **Flutter 3.29:** Deprecated `onSurfaceDestroyed` → **`onSurfaceCleanup`** (old callback fired *after* the surface was already invalid, leaving no window to stop rendering).
- **Crop/rotation:** If `handlesCropAndRotation()` returns `false`, the plugin/app must apply rotation explicitly (e.g., `RotatedBox` or shader transform). Late-arriving `rotationCorrection` issues remain active in 2026 ([flutter/flutter#197439](https://github.com/flutter/flutter/issues/197439), Nov 2026).
- **`TRIM_MEMORY` & surface-loss races:** Flutter tracked avoiding overly aggressive external-texture eviction on `TRIM_MEMORY` in [flutter/flutter#156488](https://github.com/flutter/flutter/issues/156488). Because `SurfaceProducer` backing buffers are fixed-size (`setSize()` only applies to a `Surface` fetched *after* the call), production plugins such as `flutter-webrtc` serialize frame-delivery surface creation/resize against main-thread `onSurfaceCleanup()` with a `surfaceLock` ([SurfaceTextureRenderer.java](https://github.com/cloudwebrtc/flutter-webrtc/blob/master/android/src/main/java/com/cloudwebrtc/webrtc/SurfaceTextureRenderer.java)); `GetStream/webrtc-flutter` similarly migrated from `onSurfaceDestroyed` to `onSurfaceCleanup` ([CHANGELOG.md](https://github.com/GetStream/webrtc-flutter/blob/main/CHANGELOG.md)).

### Concrete projects: zero-copy `AHardwareBuffer` vs. `ANativeWindow` vs. CPU readback

| Project / API | Android Zero-Copy Status | Mechanism / Key Caveat | Source |
| :--- | :--- | :--- | :--- |
| `flowsai/flutter_wgpu_texture` (`^0.2.1`) | Not supported | Desktop (Metal/D3D12/DMA-BUF) + Web only; no Android backend | [flowsai/flutter_wgpu_texture](https://github.com/flowsai/flutter_wgpu_texture) |
| `PracticalXR/minigpu` (`minigpu_flutter ^1.5.2`, `gpu_tensor`) | Planned (not implemented) | Dawn-based; `SharedOutputTexture` works on Windows only; Android `AHardwareBuffer` returns `null` → copy fallback | [PracticalXR/minigpu](https://github.com/PracticalXR/minigpu) |
| `irondash/irondash_texture` | Supported (`NativeWindow`) | Exposes JNI `Surface` / NDK `ANativeWindow` on Android, plus cross-platform CPU `BoxedPixelData` | [irondash/texture/README.md](https://github.com/irondash/irondash/blob/main/texture/README.md) |
| `water-rs/wgpu-external-frame` | Import-only crate (raw HAL) | Imports external `AHardwareBuffer` into `wgpu` via `VK_ANDROID_external_memory_android_hardware_buffer` (`as_hal`); not a Flutter plugin | [water-rs/wgpu-external-frame](https://github.com/water-rs/wgpu-external-frame) |
| `wieslawsoltes/ProGPU` | `ANativeWindow` swapchain only | Notes `wgpu-native` renders to `ANativeWindow` (`SurfaceView`) but **cannot import** `AHardwareBuffer` media frames (uses Dawn for that) | [ProGPU/docs/android.md](https://github.com/wieslawsoltes/ProGPU/blob/main/docs/android.md) |
| `rlutter` (beta fork, Nov 2026) | Zero-copy (non-plugin) | Shares Vulkan device with Impeller + `AHardwareBuffer` via **private Flutter engine interfaces** / forked runner; not standard plugin ABI | [r/FlutterDev post](https://www.reddit.com/r/FlutterDev/comments/1xuac0i/rlutter_rust_based_shell_utilizing_wgpu_and_winit/) |
| `ImmutableBuffer` / `decodeImageFromPixels` | CPU readback path | `ImmutableBuffer.fromUint8List` copies into engine memory (must call `dispose()`); `decodeImageFromPixels` decodes packed RGBA into `dart:ui.Image` | [ImmutableBuffer](https://api.flutter.dev/flutter/dart-ui/ImmutableBuffer-class.html); [decodeImageFromPixels](https://api.flutter.dev/flutter/dart-ui/decodeImageFromPixels.html) |

**Verdict on Q2:** Rendering `wgpu` directly to the `ANativeWindow` obtained from `SurfaceProducer.getSurface()` is proven and achieves zero-copy presentation into Impeller's `ImageReader`/`HardwareBuffer` backing on API 29+ **without** needing raw `VK_ANDROID_external_memory_android_hardware_buffer` import/export. Stock Flutter + `wgpu` arbitrary `AHardwareBuffer` texture sharing has **no mature, production-proven off-the-shelf plugin** as of Dec 2026.

---

## Q3. FFI / Threading Model

- **Merged Platform & UI threads (Flutter 3.32+):**
  - Since **Flutter 3.32 stable** (May 2025), Flutter merges the **Platform thread** and **UI (Dart isolate) thread** by default on Android and iOS ([flutter/flutter#150525](https://github.com/flutter/flutter/issues/150525)), and PR #174408 later removed the opt-out flag on Android/iOS.
  - Consequently, Dart FFI calls from the root isolate execute directly on Android's **main/Platform thread**. Any blocking call (`device.poll(Wait)`, `map_async` spin-wait, blocking mutex held across GPU submit, or synchronous surface teardown wait) causes UI jank or ANRs.
  - Flutter's **Raster thread** remains separate. In external-texture plugins (e.g., `irondash_texture`), texture registration occurs on the Platform thread, payload retrieval runs on the Raster thread (`Send + Sync`), and `mark_frame_available()` may be called from any thread ([irondash/texture/README.md](https://github.com/irondash/irondash/blob/main/texture/README.md)).
- **Thread ownership & `Choreographer`:**
  - Keep `wgpu::Instance`, `Adapter`, `Device`, `Queue`, and `Surface` owned by a **dedicated Rust render thread** (matching [ProGPU/docs/android.md](https://github.com/wieslawsoltes/ProGPU/blob/main/docs/android.md)).
  - Drive frame pacing from `Choreographer.FrameCallback` only while the Activity and `Surface` are live; stop scheduling synchronously inside `onSurfaceCleanup()`.
  - Keep the 8-symbol batch ABI non-blocking on the Platform/UI thread: copy-in command batches into a lock-free/bounded queue for the render thread and poll completion facts from an atomic/ring-buffer snapshot.
- **JNI discipline for the render thread:**
  - `JNIEnv*` is strictly thread-local ([Android NDK JNI tips](https://developer.android.com/ndk/guides/jni-tips)).
  - Store `JavaVM*` globally; attach the render thread once via `AttachCurrentThread` and call `DetachCurrentThread` before thread exit ([NDK Teapot sample](https://developer.android.com/ndk/samples/sample_teapot)).
  - Cache `jclass` global references and `jmethodID`s during `JNI_OnLoad` or on the main thread, because natively attached threads have no app stack frames and `FindClass` falls back to the system classloader ([Android NDK JNI tips](https://developer.android.com/ndk/guides/jni-tips)).

---

## Q4. Build / Deploy (NDK LTS 2026, 16 KB Page Size, Link Size, MSRV)

- **16 KB page-size mandate & NDK versions (2025–2026):**
  - Since **November 1, 2025**, Google Play requires 16 KB memory page-size support on 64-bit ABIs for all new apps and updates targeting Android 15+ ([kivy/python-for-android#3165](https://github.com/kivy/python-for-android/issues/3165)).
  - **NDK r28+** emits 16 KB-aligned ELF `LOAD` segments by default. On **NDK r27d LTS** or older, pass `-Wl,-z,max-page-size=16384` via `RUSTFLAGS`/`LDFLAGS` and verify with `llvm-readelf -lW` ([davthecoder](https://www.davthecoder.com/blog/rust-binary-size-android-16kb-page-size/)).
  - **NDK r29** (`29.0.14206865`, rc1 Sep 2025, stable in 2026) upgrades LLVM to `clang-r574158c`, fixes an LTO + nested-exception segfault (Issue 2073), and supports sysroot API up to 37 ([android/ndk releases](https://github.com/android/ndk/releases), [o3de/o3de#19294](https://github.com/o3de/o3de/issues/19294)). API 36 (Android 16) is stable alongside AGP 9.2.1 / Gradle 9.4.1 ([o3de/o3de#19294](https://github.com/o3de/o3de/issues/19294)).
- **MSRV:**
  - `wgpu`, `wgpu-core`, `wgpu-hal`, `naga`, `naga-types`, `wgpu-types`, and `wgpu-native` declare **MSRV 1.87** (workspace tests/examples require **1.95**) ([gfx-rs/wgpu](https://github.com/gfx-rs/wgpu), [gfx-rs/wgpu-native](https://github.com/gfx-rs/wgpu-native)).
- **Link-size discipline for Rust `cdylib`:**
  - Release profile: `opt-level = "z"`, `lto = true` (or `"fat"`), `codegen-units = 1`, `strip = true` ([egui-android-demo/Cargo.toml](https://github.com/fredrik-hammar/egui-android-demo/blob/main/Cargo.toml)).
  - Disable default features on `wgpu`, enable only required HAL backends (`vulkan`, optionally `gles`) and shader frontends, and omit `parking_lot` on `wgpu` 31+ ([wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).

---

## Q5. Structured Recommendation

```text
+------------------------------------------------------------------------------+
| (a) ARCHITECTURE & BUILD ORDER                                               |
+------------------------------------------------------------------------------+
| 1. Build FIRST (production path): `TextureRegistry.SurfaceProducer` (API 29+)|
|    -> `getSurface()` -> `ANativeWindow_fromSurface` -> `wgpu::Surface`       |
|    swapchain on a dedicated Rust render thread. Zero-copy into Impeller's    |
|    `ImageReader`/`HardwareBuffer` backing without immature raw HAL plugins.  |
| 2. Build SECOND (bring-up / CI / fallback flag): offscreen RGBA texture ->   |
|    `map_async` CPU readback -> Dart `ImmutableBuffer.fromUint8List` /        |
|    `decodeImageFromPixels` for headless CI, golden pixel checks, and broken  |
|    driver fallback.                                                          |
| 3. DEFER raw `AHardwareBuffer` import/export (`as_hal` +                     |
|    `VK_ANDROID_external_memory_android_hardware_buffer`) until `wgpu#2320`   |
|    lands or zero-copy external *input* textures (camera/video) are needed.   |
+------------------------------------------------------------------------------+
| (b) TOP-5 RISKS & MITIGATIONS                                                |
+------------------------------------------------------------------------------+
| 1. `onSurfaceCleanup` / resize races & deadlocks                             |
|    -> Serialize `Surface` acquire/recreate/`setSize()` on a single lock or   |
|       render-thread command queue; halt `Choreographer` callbacks inside     |
|       `onSurfaceCleanup()` before dropping `ANativeWindow`.                  |
| 2. Main/UI thread ANRs under Flutter 3.32+ merged Platform+UI thread         |
|    -> Never block on `device.poll`, `map_async`, or GPU fences in the batch  |
|       ABI; enqueue batches async and poll atomic completion snapshots.       |
| 3. Vendor Vulkan driver bugs (Mali-G52 `ErrorDeviceLost`, PowerVR BXE        |
|    ghosting, Adreno 540 `@workgroup_size(1)` miscompile, Xclipse 920)        |
|    -> Maintain a GPU/driver blocklist falling back to `WGPU_BACKEND=gl`,     |
|       avoid `@workgroup_size(1)` component writes to `var<workgroup>` vecs,  |
|       and handle `SurfaceError::Lost` with full Surface+Device recreation.   |
| 4. Google Play 16 KB page-size rejection                                     |
|    -> Build with NDK r28/r29 (or `-Wl,-z,max-page-size=16384` on r27d LTS)   |
|       and gate CI with `llvm-readelf -lW` on `arm64-v8a` and `x86_64`.       |
| 5. Crop/rotation mismatch & JNI thread attachment bugs                       |
|    -> Inspect `SurfaceProducer.handlesCropAndRotation()` and transform when  |
|       `false`; attach/detach render thread via `JavaVM` and cache `jclass`   |
|       global refs in `JNI_OnLoad`.                                           |
+------------------------------------------------------------------------------+
| (c) `android_gpu_probe` MINIMUM VERIFICATION EVIDENCE                        |
+------------------------------------------------------------------------------+
| - Adapter identity: `AdapterInfo` (`name`, `vendor`, `device`, `device_type`,|
|   `backend`, `driver`, `driver_info`), Android API level, ABI, and           |
|   `llvm-readelf -lW` proving 16 KB `LOAD` alignment.                         |
| - Capability words: `wgpu::Features`, `Limits`, `DownlevelCapabilities`,     |
|   active backend (`Vulkan` vs `GLES`), and `handlesCropAndRotation()`.       |
| - Pixel & compute parity: offscreen RGBA readback checksum/golden pass PLUS  |
|   `@workgroup_size(1)` and `@workgroup_size(64)` `var<workgroup>` vector     |
|   write compute test (catching Adreno 540-class driver miscompiles).         |
| - Lifecycle soak: >=100 rapid `onSurfaceCleanup()` -> `onSurfaceAvailable()` |
|   cycles, `setSize()` + reacquire, background/foreground pause/resume, and   |
|   `TRIM_MEMORY` with 0 `VK_ERROR_DEVICE_LOST`, 0 ANRs, bounded RSS/FD count. |
+------------------------------------------------------------------------------+
```

### Unverified / Gaps
- Per-ABI `.so` binary size numbers (MB) and cold-start `Instance::new` / shader-compile latency benchmarks (ms) for `wgpu` 30/31 `cdylib` on Android were not available in retrieved primary sources.
- Exact `cargo-ndk` late-2026 release changelog and exact `flutter/engine` C++ Vulkan blocklist GPU ID table were not directly retrieved.

---

Flutter Android + wgpu-rs offscreen renderer: not-yet for arbitrary `AHardwareBuffer` texture sharing (no mature stock Flutter+`wgpu` plugin exists; `wgpu#2320` is still open), though `SurfaceProducer` -> `ANativeWindow` swapchain rendering is proven
first build: `TextureRegistry.SurfaceProducer` (API 29+) -> `ANativeWindow` -> `wgpu::Surface` on a dedicated Rust render thread, with an opt-in `map_async` CPU readback fallback for CI/broken drivers
top risk: `onSurfaceCleanup`/resize lifecycle races and main-thread ANRs under Flutter 3.32+'s merged Platform+UI thread combined with Mali/PowerVR/Adreno Vulkan driver bugs
