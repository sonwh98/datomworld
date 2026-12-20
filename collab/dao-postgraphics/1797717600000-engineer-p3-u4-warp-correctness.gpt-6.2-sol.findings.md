Completed-GMT: 2026-12-20 00:12:42 GMT
Completed-Local: 2026-12-20 07:12:42 +07
Coding-Agent: codex
Model: gpt-6.2-sol

# P3 U4 — D3D12/WARP correctness on kraken

The serialized Windows build and all 142 tests passed on the OS-bundled WARP adapter. A second serialized pass with `WGPU_VALIDATION=0` also passed 142/142. This is offscreen correctness evidence for P3 §9. The Microsoft native debug layer remained unavailable. The run exercised wgpu's validation and the U2 software loss hook.

## Revision and build

- Branch `feat/p3-u4-warp-correctness`, based on `9e2601b81`. This contains U2's eight-entry batch ABI and the fast-follow changes. The two-crate scratch tree on kraken also included the committed codec schema `src/cljc/dao/nao/wgpu/flat_v1.cljc` and `test/fixtures/postgraphics/p1/`. An initial partial archive omitted those files. Restoring them resolved the missing-input build failures.
- Kraken reported Windows 11 `10.0.26300` x64, `rustc 1.100.1 (20ddd0171 2026-11-25)`, and `cargo 1.100.1 (3acc79c0c 2026-11-05)`. The unmodified base passed `cargo build --locked` once the codec schema was present. Repository host notes also record earlier v10 Windows builds. The base and final build use wgpu `29.0.0` with Naga, wgpu-core, wgpu-hal and wgpu-types `29.0.4`. There were no production Windows compilation fixes, toolchain changes or wgpu upgrades.
- Windows instance creation now accepts wgpu's environment settings for the batch seam and legacy regression targets. The gate pins DX12 and dynamic DXC. It uses the matching x64 `dxcompiler.dll` and `dxil.dll` from Windows SDK `10.0.26100.0`. The adapter checks require DX12, CPU, and the Microsoft WARP vendor/device IDs when `JOLT_WGPU_EXPECT_WARP=1`.
- The capability probe formerly assumed `FLOAT32_BLENDABLE` when opening its second context. It now reads the supported feature words, verifies the explicit unavailable status for unadvertised HDR features, and uses an advertised optional feature for context isolation. The shared media peer accepts WARP through the explicit gate and applies a one-code tolerance. The new Windows-only probe uses the lockfile's existing Windows bindings for read-only D3D12 capability queries.
- Windows Graphics Tools reported `NotPresent`. `Add-WindowsCapability` returned `Access is denied`. The pinned Microsoft Agility SDK `1.621.0` was also tried app-locally with validation requested and runtime fallback disabled. Its tests passed, but the native device still returned `E_NOINTERFACE (0x80004002)` for `ID3D12InfoQueue`. This leaves the native debug-layer evidence open. [Microsoft Agility SDK package](https://www.nuget.org/packages/Microsoft.Direct3D.D3D12/1.621.0)

## Live adapter and capabilities

Verbatim `ready` adapter string as a JSON string, including one trailing ASCII space before the closing quote for the empty driver-info field.

```json
"Microsoft Basic Render Driver / Dx12 / 10.0.26100.10248 "
```

`ready` backend tag `3`. Adapter `Cpu`, vendor/device `0x1414:0x008c`. Supported little-endian u64 words in ABI order `[0x307d4c61f4eebdea, 0x0000000000035f8f]`, verified against `adapter.features()`. The default enabled words are both zero. The plane/external capability byte is `0x37`.

| Capability | Live WARP observation |
|---|---|
| Native feature level and shader model | D3D feature level 12_1 and device shader model 6.8. The latter is the native query, independent of the compiler's selected profile. |
| Native resource tiers | Resource binding 3, resource heap 2, tiled resources 3, conservative rasterization 3, sampler feedback 1.0. Additional typed UAV loads and ROVs advertised. 32 GPU virtual address bits per resource. |
| **f16** | `SHADER_F16` and native 16-bit shader operations advertised with DXC. |
| **Bindless-related** | Texture binding arrays, storage-resource binding arrays, partial binding, sampled-texture/storage-buffer non-uniform indexing, storage-texture non-uniform indexing and acceleration-structure binding arrays advertised. The separate `BUFFER_BINDING_ARRAY` flag is absent. |
| **Mesh** | Native mesh shader tier 1 and wgpu `EXPERIMENTAL_MESH_SHADER` plus `EXPERIMENTAL_MESH_SHADER_MULTIVIEW` advertised. |
| Alignment and buffer sizes | Uniform/storage offsets 256/32 B. Max buffer 2,147,483,647 B, uniform binding 65,536 B, storage binding 2,147,483,644 B. |
| Texture and binding limits | Max 1D/2D/3D 16,384/16,384/2,048, 2,048 array layers, 8 bind groups, 8 color attachments. Binding-array elements per shader stage 1,048,576, sampled textures 393,212, storage buffers and textures 262,144 each, samplers 2,048. |
| Compute limits | 1,024 invocations per workgroup, dimensions 1,024 × 1,024 × 64, 32,768 B workgroup storage and 65,535 workgroups per dimension. |
| Integer format queries | R16Uint and R32Uint advertise copy, sampled, storage and render usage. Both advertise read-only, write-only and read-write storage. R32Uint also advertises storage atomics. |
| Other format queries | R32Float, Rgba16Float, Bgra8Unorm, R8Unorm and Rg8Unorm advertise sampled, filterable, blendable and storage usage. Adapter-level NV12 and P010 queries advertise texture binding. Both format features and `EXTERNAL_TEXTURE` are present. Depth32Float advertises copy source and passed direct depth-aspect readback. |
| HDR, timestamps and subgroups | `FLOAT32_FILTERABLE` passed the enabled path. `FLOAT32_BLENDABLE` is unavailable. Timestamp and subgroup bits were recorded as capabilities. Reported subgroup width is 4–4. |

Additional advertised feature flags include 16-bit normalized textures, adapter-specific format features, BC and sliced-3D BC compression, BGRA8 storage, depth clip control, Depth32FloatStencil8, indirect-first-instance, multi-draw indirect count, RG11B10Ufloat renderability, dual-source blending, immediates, primitive index, mappable primary buffers, clamp-to-zero/border, line polygon mode, writable vertex storage, clear texture, multiview, selective multiview, shader int64 and its atomic families, texture atomics and texture int64 atomics, experimental ray query, extended acceleration-structure vertex formats, passthrough shaders, shader barycentrics and coherent memory decoration. These are adapter observations.

## Suite counts and correctness

| Cargo target | kraken WARP passed / failed | darkstar Metal passed / failed |
|---|---:|---:|
| Library | 23 / 0 | 22 / 0 |
| Android probe binary | 0 / 0 | 0 / 0 |
| macOS demo binary | 0 / 0 | 0 / 0 |
| Win32 demo binary unit tests | 23 / 0 | 22 / 0 |
| Batch ABI capability matrix | 41 / 0 | 40 / 0 |
| Batch ABI lifecycle | 24 / 0 | 23 / 0 |
| P1 shared mesh | 1 / 0 | 1 / 0 |
| P3 plane media | 1 / 0 | 1 / 0 |
| Legacy w0a capability matrix | 29 / 0 | 28 / 0 |
| **Total** | **142 / 0** | **137 / 0** |

The library includes seven existing U2 FFI cases and one Windows integer/capability case. Several Cargo targets include the shim as a module and rerun its unit tests. The capability matrix has 18 target-specific cases, and the lifecycle target has one. The matrix covered 23 malformed record fixtures and the real FFI run rejected every truncated prefix of the test batch before any work. Short output reported record size without consumption. Capacity backpressure accepted the same bytes after drain. A failed batch tail left the earlier upload uncommitted. Offscreen teardown settled accepted work, delivered completion before the final `closed` fact, fenced the old handle and rejected the old epoch on reopen.

The existing `loss_fences_submit_and_is_delivered` test ran on a WARP-backed context. It called the test build's U2 `lose` hook after an accepted submission, observed `LOST` on the next submit, read `FACT_LOST`, and drained close. This is the seam's injected loss path.

The integer WGSL probe loaded R16Uint and R32Uint, rotated and combined the words, then wrote R32Uint in one dispatch followed by a copy transition. Readback matched the CPU exactly at all four texels, `[00000000, 9a546688, 00000000, 03ff033f]`. The batch plane tests matched the independent CPU oracle exactly. In the direct peer, 13 fixtures × 2 shader stages gave zero per-channel error on all 26 comparisons, including limited/full-range NV12, NV12 with alpha and padded P010. All 20 available opaque external reference comparisons also matched exactly. The batch and peer WARP plane tests enforce ±1 code, within the task's Strict ≤2/255 criterion. The sRGB attachment samples in the P1 peer also matched exactly. Direct Depth32Float readback had zero error. The Depth24Plus fragment-to-R32Uint fallback differed by one 24-bit depth step.

## §9 backend evidence rows

Metal results are from the same U4 implementation. Vulkan reference points are from the U0 Shiva run on the NVIDIA GeForce RTX 4070 SUPER, driver 580.196.07. A new Vulkan run was outside this leg.

| Case | D3D12/WARP | Vulkan / Metal comparison |
|---|---|---|
| Encoder validation and refusal | The wgpu diagnostic said `In a CommandEncoder` then `Copying from textures with format Depth24Plus is forbidden`. The bypass test produced validation reason 8. The seam's ordinary depth-aspect preflight produced unsupported reason 2. | Identical encoder wording to U0 Vulkan and current Metal. The comparable Metal refusal trace matched WARP by reason and detail, including invalid resource, epoch and overlap refusals. |
| Optional float32 blending | Open returned `UNAVAILABLE (-7)` with `open: unsupported features Features { features_wgpu: FeaturesWGPU(0x0), features_webgpu: FeaturesWebGPU(FLOAT32_BLENDABLE) }`. Legacy open returned `-4`. The disabled blend and filter operations still refused as unsupported, and enabling filter succeeded. | Both optional features enabled and verified on Vulkan and Metal. |
| NV12 and P010 capabilities | Both plane tests exact. DX12 advertises external texture and both native formats. | U0 Vulkan differed by ≤1 code on each plane test and exposed the native formats with binding support. Metal was exact and exposes external texture without the native NV12/P010 formats. |
| Depth readback | Depth32Float exact. Depth24Plus R32Uint fallback maximum absolute error `5.9604645e-8`. | Depth32Float exact on both peers. Fallback error matches Vulkan. Metal fallback was exact. |
| Depth sampling and 8-bit UNORM blending | Depth red values `[255,64,64,128,191]`. Half white and half red results `[128,128,128,255]` and `[128,0,0,128]`. | Matches Metal. U0 Vulkan yielded 127 for the half-code samples. |
| Dynamic uniform offsets | 256 B stride. Draws gave `[230,51,26,255]` and `[26,204,230,255]`. | Metal at 256 B gave `[229,51,26,255]` and `[26,204,229,255]`. U0 Vulkan at 192 B gave RGB `[229,51,25]` and `[25,204,229]`. Per-channel differences are at most one code. |
| Lighting and shared mesh | Zero channel error in the 12-light case. The P1 fixture maximums and plane peer output matched the corresponding Metal measurements. | U0 Vulkan and Metal also had zero 12-light error. |

[U0 Vulkan and Metal evidence](1797708730377-engineer-p3-u0-abi-probe.glm-5.4-startplan.findings.md)

## Reproduction and evidence boundary

From the repository root, generate the direct media peer inputs with `clojure -M test/dao/postgraphics/p3_plane_probe.clj`. The Windows commands below use PowerShell.

```powershell
$sdk = Join-Path ${env:ProgramFiles(x86)} "Windows Kits\10\bin\10.0.26100.0\x64"
$env:PATH = "$sdk;$env:PATH"
$env:WGPU_BACKEND = "dx12"
$env:WGPU_DX12_COMPILER = "dxc"
$env:JOLT_WGPU_EXPECT_WARP = "1"
$env:WGPU_VALIDATION = "1"
cargo build --locked --manifest-path native/jolt-wgpu/Cargo.toml
cargo test --locked --manifest-path native/jolt-wgpu/Cargo.toml --features test-readback,test-panic -- --nocapture --test-threads=1
```

Darkstar also passed `cargo check --locked --manifest-path native/jolt-wgpu/Cargo.toml --all-targets --features test-readback,test-panic`.

All GPU submits were serialized and offscreen. Every write-only storage-texture compute case has a single dispatch followed by a copy transition, in accordance with [wgpu #10632](https://github.com/gfx-rs/wgpu/issues/10632). The evidence excludes UAV/coherency completeness, subgroup execution, bit-exact transcendentals, hardware device removal/TDR, physical swapchain presentation and every form of timing. WARP results are excluded from W2 and admission anchors. Capability bits, including f16, mesh, bindless, timestamp and subgroup bits, certify only what the driver exposes unless a separate exercise is recorded above.
