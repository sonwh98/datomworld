# Android headless GPU probe (W5-A)

From the repository root:

```sh
mise trust
bash native/jolt-wgpu/probes/android/build.sh
adb -s emulator-5554 push native/jolt-wgpu/target/aarch64-linux-android/release/android-gpu-probe /data/local/tmp/w5a-android-gpu-probe
adb -s emulator-5554 shell 'chmod 755 /data/local/tmp/w5a-android-gpu-probe && /data/local/tmp/w5a-android-gpu-probe'
```

The script runs `cargo build --release --locked --target aarch64-linux-android`
for both the production cdylib/staticlib and the standalone binary. It uses
NDK 27.0.12077973's `aarch64-linux-android28-clang` through the target-specific
Cargo linker environment variable. API 28 is the chosen build floor, not a
claim that lower API levels have been validated. Set `ANDROID_NDK_HOME` for
another NDK location; otherwise it uses `ANDROID_HOME` and then the supplied
mise SDK installation. Install the Rust `aarch64-linux-android` target first.
No host linker flags or Cargo defaults change.

The binary uses the same default instance, adapter selection, device defaults,
and RGBA8 offscreen render/copy/map mechanism as SURF_HEADLESS. It performs a
render-pass clear, checks every pixel, and prints a deterministic FNV-1a-64
checksum. It is a standalone wgpu smoke test, not a call through the crate's
18-symbol ABI and not an Earth/Moon scene or shader/draw test. No APK, Activity,
window, SDL, or emulator lifecycle operation is needed.

## Observed emulator result

API 36 arm64 emulator `emulator-5554`, shared AVD `myandroid`, host GPU mode.
Guest Vulkan driver: `/vendor/lib64/hw/vulkan.ranchu.so`. The default adapter
selected Vulkan, reporting the host Apple M1 Pro and MoltenVK 1.4.0. GLES was
enumerated but rendering on it was not tested. Adapter/device creation,
RGBA8 render-attachment clear, copy to buffer, and CPU mapping all passed.
No capability gap was found in that scope. Window/swapchain presentation,
Android native-window integration, scene shaders, and the full native ABI
corpus on Android remain outside this phase; no support claim is made for them.

Exact adb shell output (exit 0):

```text
/vendor/lib64/hw/vulkan.ranchu.so
36
available_adapter=AdapterInfo { name: "Apple M1 Pro", vendor: 4203, device: 436601351, device_type: IntegratedGpu, device_pci_bus_id: "", driver: "MoltenVK", driver_info: "1.4.0", backend: Vulkan, subgroup_min_size: 4, subgroup_max_size: 32, transient_saves_memory: true }
available_adapter=AdapterInfo { name: "Android Emulator OpenGL ES Translator (Apple M1 Pro)", vendor: 4203, device: 0, device_type: IntegratedGpu, device_pci_bus_id: "", driver: "", driver_info: "OpenGL ES 3.0 (4.1 Metal - 90.5)", backend: Gl, subgroup_min_size: 4, subgroup_max_size: 128, transient_saves_memory: false }
selected_adapter=AdapterInfo { name: "Apple M1 Pro", vendor: 4203, device: 436601351, device_type: IntegratedGpu, device_pci_bus_id: "", driver: "MoltenVK", driver_info: "1.4.0", backend: Vulkan, subgroup_min_size: 4, subgroup_max_size: 32, transient_saves_memory: true }
downlevel=DownlevelCapabilities { flags: DownlevelFlags(COMPUTE_SHADERS | FRAGMENT_WRITABLE_STORAGE | INDIRECT_EXECUTION | BASE_VERTEX | READ_ONLY_DEPTH_STENCIL | NON_POWER_OF_TWO_MIPMAPPED_TEXTURES | CUBE_ARRAY_TEXTURES | COMPARISON_SAMPLERS | INDEPENDENT_BLEND | VERTEX_STORAGE | ANISOTROPIC_FILTERING | FRAGMENT_STORAGE | MULTISAMPLED_SHADING | DEPTH_TEXTURE_AND_BUFFER_COPIES | WEBGPU_TEXTURE_FORMAT_SUPPORT | BUFFER_BINDINGS_NOT_16_BYTE_ALIGNED | UNRESTRICTED_INDEX_BUFFER | FULL_DRAW_INDEX_UINT32 | DEPTH_BIAS_CLAMP | VIEW_FORMATS | UNRESTRICTED_EXTERNAL_TEXTURE_COPIES | SURFACE_VIEW_FORMATS | NONBLOCKING_QUERY_RESOLVE | SHADER_F16_IN_F32), limits: DownlevelLimits, shader_model: Sm5 }
render=PASS size=64x64 rgba=[255,0,0,255] bytes=16384 checksum_fnv1a64=79d66447807a4325
```

The Android cdylib is an ELF64 AArch64 shared object with exactly 18 exported
`jolt_wgpu_*` symbols. Its dynamic dependencies are `libandroid.so`, `libdl.so`,
`libm.so`, and `libc.so`. NDK clang resolves the Android platform stubs; no
manual `liblog` link flag or shim was necessary for these pinned dependencies.
The only Android build warning is the existing unused `surface::configuration`
function (the window path is macOS-only).

## Verification gates

All commands exited 0 on 2026-11-30.

`bash native/jolt-wgpu/probes/android/build.sh (cargo build --release --locked --target aarch64-linux-android)`

```text
    Finished `release` profile [optimized] target(s) in 0.13s
```

`cd native/jolt-wgpu && cargo build --release --locked`

```text
    Finished `release` profile [optimized] target(s) in 1m 06s
```

`bb build:jolt-wgpu`

```text
    Finished `release` profile [optimized] target(s) in 0.17s
    Finished `release` profile [optimized] target(s) in 0.05s
    Finished `release` profile [optimized] target(s) in 0.05s
```

`bb probe:jolt-wgpu` (selected exact output):

```text
W0A_CHECK {"check":"validator_structure","status":"pass","cases":274,"accepted":2,"rejected":272}
test result: ok. 8 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.00s
test result: ok. 0 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.00s
W0A_CHECK {"check":"validator_structure","status":"pass","cases":274,"accepted":2,"rejected":272}
headless adapter: Apple M1 Pro (Metal)
MESH_READBACK lit=[51, 85, 202, 255] shadow=[2, 19, 68, 255] hemisphere=PASS texture-tint=PASS
test result: ok. 9 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.08s
W0A_CHECK {"check":"exports","status":"pass","abi":18,"runtime":4,"total":22}
```
