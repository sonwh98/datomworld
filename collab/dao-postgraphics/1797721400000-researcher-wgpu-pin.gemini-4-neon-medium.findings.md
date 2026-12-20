Completed-GMT: 2026-12-20 03:11:00 GMT
Completed-Local: 2026-12-20 10:11:00 +07 (Indochina Time)
Coding-Agent: agy
Model: gemini-4-neon-medium

# Findings: `wgpu` Facade `29.0.0` → `29.0.4` Changelog Verification

> **Web verification status:** Web search was available and used throughout this run (verifying `gfx-rs/wgpu` `CHANGELOG.md` on `trunk`, GitHub PRs/issues, `crates.io`, and `docs.rs`). Local `native/jolt-wgpu/Cargo.toml` and `native/jolt-wgpu/Cargo.lock` were also inspected directly: `Cargo.lock` indeed resolves `wgpu-core`, `wgpu-hal`, `wgpu-types`, and `naga` to `29.0.4`, with only the `wgpu` facade pinned at `29.0.0`.

---

## Q1. What changed in the `wgpu` FACADE crate vs. `wgpu-core` / `wgpu-hal` / `wgpu-types` between `29.0.0` and `29.0.4`?

### Summary of the Facade-Only Delta (`wgpu` crate, `29.0.0` → `29.0.4`)
The `wgpu` facade crate itself has **only one public API change** across the entire `29.0.0` → `29.0.4` range, and it is strictly additive:
- **v29.0.2 (`#9349`, `@TornaxO7`):** Re-exported `wgpu_types::texture::format::TextureChannel` as `wgpu::TextureChannel` in the facade crate.
  - Citation: [gfx-rs/wgpu CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md), [PR #9349](https://github.com/gfx-rs/wgpu/pull/9349).

All other functional changes in `29.0.1`–`29.0.4` live in the lower crates (`wgpu-core`, `wgpu-hal`, `wgpu-types`), which `native/jolt-wgpu/Cargo.lock` **already resolves to `29.0.4`**.

### Release-by-Release Breakdown (with crate attribution)

1. **v29.0.1 (2026-03-26)** — *CHANGELOG notes updates specifically to `wgpu-core`, `wgpu-hal`, and `wgpu-types` (no facade code changes).*
   - **General / Validation (`wgpu-core`):** Fixed limit comparison logic for `max_inter_stage_shader_variables` ([PR #9264](https://github.com/gfx-rs/wgpu/pull/9264), `@ErichDonGubler`); prevented overflow crashes in `Display` for `CreateTextureViewError::TooMany{MipLevels,ArrayLayers}` ([PR #8808](https://github.com/gfx-rs/wgpu/pull/8808), `@ErichDonGubler`).
   - **Metal (`wgpu-hal`):** Added guards to avoid calling unimplemented feature-detection methods on `CaptureMTLDevice` ([PR #9284](https://github.com/gfx-rs/wgpu/pull/9284), `@andyleiserson`); fixed overly conservative buffer limits regression on native ([PR #9287](https://github.com/gfx-rs/wgpu/pull/9287)).
   - **GLES (`wgpu-hal`):** Fixed incorrect texture height initialization in `create_texture` ([PR #9302](https://github.com/gfx-rs/wgpu/pull/9302), `@umajho`).
   - Citation: [gfx-rs/wgpu CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md), [gfx-rs/wgpu Releases](https://github.com/gfx-rs/wgpu/releases).

2. **v29.0.2 (2026-05-01)** — *Facade + core/hal fixes (`wgpu-core 29.0.2` later yanked).*
   - **Facade (`wgpu`):** Made `wgpu_types::texture::format::TextureChannel` accessible as `wgpu::TextureChannel` ([PR #9349](https://github.com/gfx-rs/wgpu/pull/9349), `@TornaxO7`).
   - **General (`wgpu-core` / `wgpu-hal`):** Fixed late bindings not updating for identical pipeline layouts ([PR #9341](https://github.com/gfx-rs/wgpu/pull/9341), `@kristoff3r`); fixed missing dependency feature activations when building `wgpu-hal` with isolated `gles`/`dx12` features ([PR #9325](https://github.com/gfx-rs/wgpu/pull/9325), `@wumpf`).
   - **Metal (`wgpu-hal`):** Fixed a crash on fence creation when running inside a macOS sandbox ([PR #9415](https://github.com/gfx-rs/wgpu/pull/9415), `@wumpf`).
   - **DX12 (`wgpu-hal`):** Fixed a `debug_assert` during stride validation for indirect multi-draws ([PR #9332](https://github.com/gfx-rs/wgpu/pull/9332), `@kristoff3r`); fixed incorrect `max_binding_array_sampler_elements_per_shader_stage` limit ([PR #9330](https://github.com/gfx-rs/wgpu/pull/9330), `@kristoff3r`).
   - **Vulkan (`wgpu-hal`):** Only request `shaderDrawParameters` when `SHADER_DRAW_INDEX` is requested, avoiding device creation failures on drivers such as V3DV and SwiftShader ([PR #9331](https://github.com/gfx-rs/wgpu/pull/9331), `@mohamedtahaguelzim`).
   - Citation: [gfx-rs/wgpu CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md).

3. **v29.0.3 (2026-05-01 / 2026-05-02)** — *No facade API changes.*
   - **Bug fix (`wgpu-core`):** Fixed a compilation error when `cfg(debug_assertions)` is not active (i.e., release builds), superseding the yanked `wgpu-core v29.0.2` ([PR #9352](https://github.com/gfx-rs/wgpu/pull/9352), `@Elabajaba`).
   - Citation: [gfx-rs/wgpu CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md), [PR #9352](https://github.com/gfx-rs/wgpu/pull/9352).

4. **v29.0.4 (2026-07-01)** — *No facade API changes; backend fixes in `wgpu-hal`.*
   - **GLES (`wgpu-hal`):** Added support for XCB window handles to initialize OpenGL on Linux ([PR #9271](https://github.com/gfx-rs/wgpu/pull/9271), `@reflectronic`).
   - **Metal (`wgpu-hal`):** Restored `wgpu_hal::metal::Queue::as_raw` returning `&ProtocolObject<dyn MTLCommandQueue>` ([PR #9560](https://github.com/gfx-rs/wgpu/pull/9560), `@andyleiserson`).
   - **Vulkan (`wgpu-hal`):** Fixed `VUID-RuntimeSpirv-vulkanMemoryModel-06265` validation errors by enabling `vulkanMemoryModelDeviceScope` whenever the Vulkan memory model is enabled ([PR #9741](https://github.com/gfx-rs/wgpu/pull/9741), `@francisdb`).
   - Citation: [gfx-rs/wgpu CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md), [PR #9271](https://github.com/gfx-rs/wgpu/pull/9271), [PR #9560](https://github.com/gfx-rs/wgpu/pull/9560), [PR #9741](https://github.com/gfx-rs/wgpu/pull/9741).

### Confirmation / Refutation of Prior Unverified Claims
| Prior Claim | Status | Correction / Detail |
|---|---|---|
| `29.0.2` = Metal fence crash fix (`#9415`) + late-bindings fix (`#9341`) | **Confirmed** | Both landed in `29.0.2` (alongside `#9325`, `#9330`, `#9331`, `#9332`, and facade re-export `#9349`). |
| `29.0.3` = release-build compile fix | **Confirmed** | `#9352` fixed compile error when `cfg(debug_assertions)` is disabled. |
| `29.0.4` = `vulkanMemoryModelDeviceScope` (`#9741`) | **Confirmed** | Landed in `29.0.4` (`wgpu-hal` Vulkan backend). |
| Facade delta `29.0.0→29.0.4` = restored Metal `Queue::as_raw` (`#9560`) + GLES XCB item | **Refined / Partially Refuted** | `#9560` and `#9271` are `29.0.4` **`wgpu-hal`** changes (not `wgpu` facade source changes). The only `wgpu` facade API delta is `wgpu::TextureChannel` (`#9349`, in `29.0.2`). |

---

## Q2. Was any `wgpu` 29.0.x version YANKED from crates.io, and which crate exactly?

- **Confirmed:** **`wgpu-core` v29.0.2** was **yanked** on crates.io because of the release-build compilation error when `cfg(debug_assertions)` is inactive (fixed in `#9352` / `v29.0.3`).
- The **`wgpu` facade crate** itself has **no yanked 29.0.x versions** — `29.0.0`, `29.0.1`, `29.0.2`, `29.0.3`, and `29.0.4` are all present and active on crates.io (`29.0.4` is the final patch on the 29.x track; MSRV 1.87.0).
- Citations: [crates.io/crates/wgpu/versions](https://crates.io/crates/wgpu/versions), [crates.io/crates/wgpu-core/versions](https://crates.io/crates/wgpu-core/versions), [gfx-rs/wgpu CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md) (v29.0.3 entry explicitly states `wgpu-core v29.0.2` was yanked).

---

## Q3. Is `Queue::as_raw` present in the `29.0.4` facade's public API?

- **Nuanced answer: Not directly on `wgpu::Queue`, but reachable through the facade's `as_hal` escape hatch.**
  - On the facade struct `wgpu::Queue` (`docs.rs/wgpu/29.0.4/wgpu/struct.Queue.html`), there is **no** direct `Queue::as_raw` method. Instead, `wgpu::Queue` exposes:
    ```rust
    pub unsafe fn as_hal<A: Api>(
        &self,
    ) -> Option<impl Deref<Target = A::Queue> + WasmNotSendSync>
    ```
    (available when using the `wgpu_core` backend, with `wgpu::hal` re-exported by the `wgpu` facade).
  - The restored `Queue::as_raw` from `#9560` lives on **`wgpu_hal::metal::Queue`** (`docs.rs/wgpu-hal/29.0.4/wgpu_hal/metal/struct.Queue.html`) with signature:
    ```rust
    pub fn as_raw(&self) -> &ProtocolObject<dyn MTLCommandQueue>
    ```
  - For an IOSurface / Metal interop hook, callers access the raw `MTLCommandQueue` from the `29.0.4` facade via:
    ```rust
    unsafe { queue.as_hal::<wgpu::hal::api::Metal>().map(|q| q.as_raw() /* ... */) }
    ```
  - Because `wgpu-hal` is already `29.0.4` in `Cargo.lock`, `wgpu_hal::metal::Queue::as_raw` is already compiled into the dependency graph; flipping `wgpu` to `=29.0.4` keeps the facade and re-exported `wgpu::hal` at the exact same patch version.
- Citations: [docs.rs/wgpu/29.0.4/wgpu/struct.Queue.html](https://docs.rs/wgpu/29.0.4/wgpu/struct.Queue.html), [docs.rs/wgpu-hal/29.0.4/wgpu_hal/metal/struct.Queue.html](https://docs.rs/wgpu-hal/29.0.4/wgpu_hal/metal/struct.Queue.html), [PR #9560](https://github.com/gfx-rs/wgpu/pull/9560).

---

## Q4. Safety Assessment & Regression Check (`29.0.1`–`29.0.4`)

- **Effective diff in our build:** In `native/jolt-wgpu/Cargo.lock`, `wgpu-core`, `wgpu-hal`, `wgpu-types`, and `naga` are **already at `29.0.4`**. Flipping `wgpu = "=29.0.0"` → `"=29.0.4"` changes **zero backend code** on Metal, Vulkan, or D3D12 — it only updates the `wgpu` facade crate (adding the `wgpu::TextureChannel` re-export from `#9349` and aligning crate metadata/dependency version bounds).
- **Regressions in `29.0.1`–`29.0.4` on Metal fences, surface presentation, readback, or command encoding:**
  - **Metal fences:** **Improved, not regressed** — `#9415` (v29.0.2) specifically *fixed* a crash on Metal fence creation inside a macOS sandbox.
  - **Surface presentation / readback / command encoding:** No regressions introduced by the `29.0.1`–`29.0.4` patch series. (Pre-existing v29-series upstream issues to remain aware of, none introduced by `29.0.0→29.0.4`: Metal 4 timestamp queries returning zeros on newer macOS, `Surface::drop` panicking on an in-use `SwapchainAcquireSemaphore` after device loss during `unconfigure()`, and ongoing soundness audits of `BufferViewMut` on write-combining memory.)
  - Citation: [gfx-rs/wgpu Issues](https://github.com/gfx-rs/wgpu/issues), [gfx-rs/wgpu CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md).

---

## Verdict (Pin Flip: `wgpu = "=29.0.0"` → `"=29.0.4"`)

**SAFE — APPROVE the pin flip to `wgpu = "=29.0.4"` in `native/jolt-wgpu/Cargo.toml`.**
`Cargo.lock` already runs `wgpu-core`/`wgpu-hal`/`wgpu-types`/`naga` at `29.0.4`, and the `wgpu` facade delta (`29.0.0→29.0.4`) is strictly additive (`wgpu::TextureChannel` in `#9349`) with zero Metal/Vulkan/D3D12 regressions and no yanked `wgpu` facade versions (only `wgpu-core 29.0.2` was yanked).
For Metal IOSurface interop, `Queue::as_raw` (`&ProtocolObject<dyn MTLCommandQueue>`) is available in `29.0.4` via `wgpu::Queue::as_hal::<wgpu::hal::api::Metal>()` → `wgpu_hal::metal::Queue::as_raw()`.
