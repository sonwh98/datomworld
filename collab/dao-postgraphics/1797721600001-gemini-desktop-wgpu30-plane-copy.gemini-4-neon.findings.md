Completed-GMT: 2026-12-20 03:18:00 GMT
Completed-Local: 2026-12-20 10:18:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# wgpu 30 Plane-Copy Milestone (`#9551`) & Planes-vs-External Revisit

## Temporal Anchor (as of 2026-12-20)

- **`wgpu 30` is already shipped, and `wgpu 31` is now latest:** `30.0.0` released `2026-07-01`, `30.0.1` on `2026-08-22` (`CHANGELOG.md`: `2026-08-21`), and `30.0.2` on `2026-11-12`; **`31.0.0`** (`2026-12-04`) and **`31.0.1`** (`2026-12-05`) are already on crates.io ([wgpu 31.0.1 - Docs.rs](https://docs.rs/crate/wgpu/latest), [wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).

## Q1 — Actual Status & Scope of `gfx-rs/wgpu#9551`

- **Type & status:** `#9551` is a **merged PR** (not an open issue) titled **`fix(dx12): Handle multi-planar formats in texture copy operations`** by `@AdrianEddy`, referenced in the CHANGELOG/release notes and tracked in [Issue #9646](https://github.com/gfx-rs/wgpu/issues/9646) (`Multi-planar textures tracking issue`, opened `2026-06-04`) ([Releases · gfx-rs/wgpu](https://github.com/gfx-rs/wgpu/releases), [wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).
- **What `#9551` and adjacent multi-planar PRs enable:**
  - `#9551` fixes **DX12** multi-planar texture copy operations (it does **not** add external-texture plane import).
  - Release notes / CHANGELOG also extend `copy_texture_to_texture` to allow copying a **single plane** of a multi-planar source (`NV12`, `P010`) into a matching single-plane destination (e.g., `NV12` `Plane0` → `R8Unorm`, `NV12` `Plane1` → `Rg8Unorm`) and fix copy-extent validation for subsampled chroma planes ([Releases · gfx-rs/wgpu](https://github.com/gfx-rs/wgpu/releases), [wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).
  - **Related items tracked under [#9646](https://github.com/gfx-rs/wgpu/issues/9646):**
    - `#9624` (`Add NV12 and P010 textures support to Metal` by `@jerzywilczek`) — merged (see Q2).
    - `#8205` (**Open**, `2025-09-10`): `Allow RENDER_ATTACHMENT on multi planar texture formats` ([Issue #8205](https://github.com/gfx-rs/wgpu/issues/8205)).
    - `#8491` (**Open**, `2025-11-06`): Per-mip-level size calculation for multi-planar textures is incorrect ([Issue #8491](https://github.com/gfx-rs/wgpu/issues/8491)).
    - `#9344` (**Closed** via `#9703`): `TextureAspect::All` view on multi-planar Vulkan texture caused validation errors ([Issue #9344](https://github.com/gfx-rs/wgpu/issues/9344)).
    - `#10711` (**Open**, `2026-10-22`, tagged `tag: data corruption`): Rendering to one plane of a multi-planar texture with `StoreOp::Discard` corrupts the texture ([Issue #10711](https://github.com/gfx-rs/wgpu/issues/10711)).

## Q2 — NV12 / P010 Format Matrix & Zero-Copy Video Paths

- **Metal `NV12` / `P010` (`#9624`):** Merged with the explicit CHANGELOG caveat: ***"Due to no native support, they're implemented using separate textures for each plane."*** ([wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)). Ecosystem notes indicate `NV12`/`P010` are *"sampled only in wgpu 30"* ([craft-libs/crates/gpu-device/README.md](https://github.com/storytold/craft-libs/blob/main/crates/gpu-device/README.md)), and `RENDER_ATTACHMENT` remains open ([Issue #8205](https://github.com/gfx-rs/wgpu/issues/8205)). Note `#9624` also appears in a `v31.0.0` changelog mirror snippet ([SourceForge wgpu v31.0.0 mirror](https://sourceforge.net/projects/wgpu.mirror/files/v31.0.0/)); confirm the exact tag before assuming it is in `30.0.2`.
- **`Features::EXTERNAL_TEXTURE` still DX12 + Metal only (no Vulkan):** As of commit `7c970ea` cited in [Issue #10769](https://github.com/gfx-rs/wgpu/issues/10769) (`2026-10-27`, `Make Features::EXTERNAL_TEXTURE a downlevel flag`, parent `#4386`), `wgpu-types/src/features.rs` still lists **Supported platforms: DX12, Metal** only.
- **External-image / zero-copy video paths:**
  - **Vulkan DMA-BUF:** [Issue #9801](https://github.com/gfx-rs/wgpu/issues/9801) (`2026-07-03`) documents that `vulkan::Device::texture_from_dmabuf_fd` takes only a single `offset` and `row_pitch`, so it cannot import multi-planar (`NV12`/`P010`) dma-bufs directly (downstream [moq-dev/moq#2819](https://github.com/moq-dev/moq/issues/2819) copies Y/UV planes into `R8`/`RG8` textures on wgpu 30). Moreover, [Issue #10705](https://github.com/gfx-rs/wgpu/issues/10705) (`2026-10-22`) proposes **removing** `texture_from_dmabuf_fd` rather than stabilizing it.
  - **Ecosystem confirmation:** [`water-rs/wgpu-external-frame`](https://github.com/water-rs/wgpu-external-frame) (updated `2026-12-10`) explicitly states *"This exists because wgpu has no portable external-memory import API yet"* and drops to `wgpu-hal` per platform (`VK_EXT_external_memory_dma_buf` on Linux, `MTLDevice newTextureWithDescriptor:iosurface:plane:` per-plane on macOS/iOS, `ID3D12Device::OpenSharedHandle` on Windows).

## Q3 — Release Cadence & MSRV (`27 → 28 → 29 → 30 → 31`)

| Version | Release Date | Notes | Source |
| :--- | :--- | :--- | :--- |
| **27.0.0** / `27.0.1` | Oct 2025 (`27.0.1`: `2025-10-02`) | ~3-month cadence; MSRV `1.88` | [wgpu 31.0.1 - Docs.rs](https://docs.rs/crate/wgpu/latest), [Releases](https://github.com/gfx-rs/wgpu/releases) |
| **28.0.0** | `2025-12-18` | ~2.5 months after 27 | [wgpu 31.0.1 - Docs.rs](https://docs.rs/crate/wgpu/latest) |
| **29.0.0** (`29.0.4`) | `2026-03-19` (`2026-07-01`) | ~3 months after 28 | [crates.io wgpu 29.0.0](https://crates.io/crates/wgpu/29.0.0) |
| **30.0.0** | `2026-07-01` | **Avoid:** macOS 10.x dyld abort on CoreGraphics HDR symbols (`#10067`) + Vulkan fence validation error (`#9855`) | [Issue #10067](https://github.com/gfx-rs/wgpu/issues/10067), [wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md) |
| **30.0.1** / **30.0.2** | `2026-08-22` / `2026-11-12` | Fixes `#9819` (macOS dyld) and `#9855` (Vulkan `VUID-vkAcquireNextImageKHR-fence-10066`); `30.0.2` is latest 30.x | [wgpu 31.0.1 - Docs.rs](https://docs.rs/crate/wgpu/latest) |
| **31.0.0** / **31.0.1** | `2026-12-04` / `2026-12-05` | Current latest major (~5 months after `30.0.0`) | [wgpu 31.0.1 - Docs.rs](https://docs.rs/crate/wgpu/latest) |

- **MSRV impact:** Crate MSRV for `wgpu`, `wgpu-core`, `wgpu-hal`, `naga`, and `wgpu-types` stays at **Rust `1.87`** across `29.0.0`, `30.0.0`, and `31.0.1` (zero crate MSRV bump). Workspace/repo MSRV (tests/examples) moved from `1.93` (v29) to `1.95` (v31) ([crates.io wgpu 29.0.0](https://crates.io/crates/wgpu/29.0.0), [wgpu 31.0.1 - Docs.rs](https://docs.rs/crate/wgpu/latest), [gfx-rs/wgpu README](https://github.com/gfx-rs/wgpu)).

## Q4 — Upgrade-Risk Scan (`29 → 30`, plus `30 → 31` Distinctions)

**Verified `29 → 30` breaking changes & capability-probe impacts:**
- **Presentation seam:** `frame.present()` moved to **`queue.present(frame)`** (`#9109`, [Issue #9109](https://github.com/gfx-rs/wgpu/issues/9109), [issoh.co.jp wgpu 30 migration guide](https://www.issoh.co.jp/tech/details/4094/)).
- **Naga WGSL integer I/O (`#9351`):** Integer-typed shader inputs/outputs no longer default to `@interpolate(flat)` and fail validation unless explicitly annotated `@interpolate(flat)` ([Releases](https://github.com/gfx-rs/wgpu/releases), [issoh.co.jp](https://www.issoh.co.jp/tech/details/4094/)).
- **`Features` internal split:** `wgpu 30.0.0` splits `Features` into `features_webgpu: FeaturesWebGPU` and `features_wgpu: FeaturesWGPU` ([Features in wgpu 30.0.0](https://wgpu.rs/doc/wgpu/struct.Features.html)) — audit any FFI/bit-layout assumptions in a batch-ABI seam.
- **`InstanceFlags::STRICT_WEBGPU_COMPLIANCE`:** Added in v30; if enabled during a capability probe, native-only features (`NV12`, `P010`, `EXTERNAL_TEXTURE`) disappear ([wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).
- **Point-release floor:** Skip `30.0.0` (macOS 10.x dyld crash `#10067`, Vulkan per-frame fence error `#9855`); target **`30.0.2`** minimum.

**Distinct `30 → 31` changes (do not confuse with 30, relevant if evaluating a direct jump to `31.0.1`):**
- `Queue::submit` returns **`Option<SubmissionIndex>`** (`#10218`) — directly changes submit/poll batch-ABI seams ([Releases](https://github.com/gfx-rs/wgpu/releases)).
- **`Features::UNRESTRICTED_BYTES_PER_ROW`** (`#10619`) relaxes the 256-byte row-pitch alignment in `copy_buffer_to_texture` / `copy_texture_to_buffer` on Vulkan, Metal, GL, and supported DX12 — directly simplifies unaligned video plane uploads ([wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).
- Metal `CompositeAlphaMode` default changed to `PreMultiplied` (`#9922`); Metal `max_binding_array_sampler_elements_per_shader_stage` lowered from `1024` to `996` on Apple7/Apple8/Mac2 (`#10649`); `TEXTURE_COMPONENT_SWIZZLE` (`#9553`), `DeviceDescriptor::default_queue` (`#10109`), `parking_lot` Cargo feature removed (`#9780`) ([Releases](https://github.com/gfx-rs/wgpu/releases), [wgpu/CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).

## Q5 — Verdict on Revisiting Planes-vs-External After `wgpu 30`

- **Plane uploads remain the right architecture:** Vulkan still lacks `Features::EXTERNAL_TEXTURE` (`#10769`), wgpu has no portable multi-planar DMA-BUF/IOSurface/DXGI import API (`#9801`, `#10705`, `wgpu-external-frame`), and Metal's new `NV12`/`P010` support (`#9624`) is literally emulated via separate per-plane textures under the hood while carrying open multi-planar bugs (`#8491`, `#10711`). Meanwhile, your explicit plane-upload path is already `≤1/255` exact across Vulkan, Metal, and WARP/D3D12.
- **Evidence that would justify revisiting:** (1) `EXTERNAL_TEXTURE` (or its replacement `DownlevelFlags`) shipping on Vulkan in addition to DX12+Metal (`#10769`/`#4386`), or (2) a hardware-decoded zero-copy video pipeline where measured CPU→GPU upload bandwidth is the bottleneck (requiring a thin `wgpu-hal` import layer rather than WebGPU `ExternalTexture`).

## Unverified / Gaps

- Direct browsing of `github.com/gfx-rs/wgpu` URLs was denied by tool policy; all GitHub facts come from verbatim search snippets across `github.com`, `docs.rs`, `crates.io`, and `wgpu.rs`.
- Exact diff of PR `#9551` (exact `copy_buffer_to_texture` vs. `copy_texture_to_buffer` codepaths and whether it backported to `29.0.1` vs. `30.0.0`) and exact release tag for `#9624` (`30.0.0` vs. `31.0.0`) should be checked in a local git checkout before cutting the upgrade PR.
- Issue `#9627` (listed in `#9646`), exact `v27.0.0` release date, and whether multi-planar DMA-BUF commits under `#9801` landed before `#10705` proposed removing `texture_from_dmabuf_fd` were not directly verified.

planes-vs-external after wgpu 30: **not-worth-revisiting** because `Features::EXTERNAL_TEXTURE` is still DX12+Metal only with no Vulkan support (`#10769`), Metal's `NV12`/`P010` (`#9624`) is emulated via separate per-plane textures anyway, and wgpu still has no portable multi-planar DMA-BUF/IOSurface/DXGI import API (`#9801`, `#10705`).
Your explicit plane-upload path is already `≤1/255` exact on Vulkan, Metal, and WARP/D3D12 while avoiding open multi-planar texture bugs (`#8491` mip sizing, `#10711` `StoreOp::Discard` corruption).
Revisit only if `EXTERNAL_TEXTURE` ships on Vulkan across all primary backends or measured CPU→GPU video upload bandwidth forces a dedicated `wgpu-hal` zero-copy import layer.
upgrade to 30 when you are ready for `queue.present(frame)` and explicit WGSL `@interpolate(flat)` — target `30.0.2` minimum (skip `30.0.0`/`30.0.1` due to `#10067`/`#9855`), or consider jumping directly to `31.0.1+` (released `2026-12-05`) to get `Features::UNRESTRICTED_BYTES_PER_ROW` (`#10619`) for unaligned plane uploads and only pay the `Queue::submit -> Option<SubmissionIndex>` migration once.
