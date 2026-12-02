# Design: `dao.postgraphics` v8 — Game-Scale 3D & GPU Memory

Status: **design/plan** (2026-12-02). Game-engine GPU memory, anti-aliasing, and temporal rendering specification commissioning key deferred rows from [dao.postgraphics.v5.md](./dao.postgraphics.v5.md).

Authorities, in precedence order:
- [dao.postgraphics.v5.md](./dao.postgraphics.v5.md): forward PBR baseline, `layout_version = 2`, determinism classes (`L`/`A`/`P`), resource budgets (§9), and deferred rows `D8`, `D10`, `D18` (cascades), `D19` (TAA), `D23` (texture compression).
- [dao.postgraphics.v7.md](./dao.postgraphics.v7.md): persistent cross-frame render targets (prerequisite for temporal history).
- [dao.postgraphics.wgpu.md](./dao.postgraphics.wgpu.md) (`r4`): enabled-device capability reporting and explicit `-8` / `:wgpu/unsupported` refusal.

---

## 1. Summary & Scope

`dao.postgraphics.v5.md` delivers a glTF-class forward PBR baseline (~50% of a classic forward renderer) but explicitly defers two capabilities that hit hard ceilings in real-world 3D games and CAD/editor viewports:

1. **Block-Compressed Textures & Residency Budgets (`v5` D23):** `v5` §9 calculates that just ten `2048²` five-map RGBA8 PBR materials consume ~1.04 GiB of GPU memory and ~1.04 GiB of retained CPU recovery bytes. Compression (`BC7`/`BC5`/`BC4` on desktop, `ASTC`/`ETC2` on mobile) cuts GPU and CPU memory by **4–8×**.
2. **Explicit Multisample Anti-Aliasing (`v5` D10):** Crisp 3D geometric edges and thin CAD wireframes without supersampling the entire framebuffer.
3. **Scalable Shadows & Temporal/Screen-Space Quality (`v5` D8, D18-cascades, D19):** Cascaded directional shadow maps (CSM), screen-space ambient occlusion (SSAO), and opt-in temporal anti-aliasing (TAA) built cleanly on `v7`'s explicit persistent targets.

---

## 2. Block-Compressed Textures & Residency (`v5` D23)

### 2.1 Admitted Compressed Formats
Extend texture format codes (`wgpu.md` §4.3) and `query_capabilities` v2 format rows with explicit enabled-device feature gating (`TEXTURE_COMPRESSION_BC`, `TEXTURE_COMPRESSION_ETC2`, `TEXTURE_COMPRESSION_ASTC`):

| Format Keyword | Wire Code | Target Use | Platform Feature |
|---|---|---|---|
| `:bc7-rgba-unorm` / `:bc7-rgba-srgb` | `10` / `11` | Base color, emissive, packed PBR maps | Desktop (macOS/Linux/Windows) + WebGPU BC |
| `:bc5-rg-unorm` | `12` | Two-channel tangent-space normal maps (reconstruct $z = \sqrt{\max(0, 1 - x^2 - y^2)}$) | Desktop + WebGPU BC |
| `:bc4-r-unorm` | `13` | Single-channel occlusion / roughness / masks | Desktop + WebGPU BC |
| `:astc-4x4-unorm` / `:astc-4x4-srgb` | `14` / `15` | High-quality mobile PBR maps (8 bpp) | iOS / Android / Apple Silicon / WebGPU ASTC |
| `:astc-6x6-unorm` / `:astc-6x6-srgb` | `16` / `17` | Medium-budget mobile maps (3.56 bpp) | iOS / Android / WebGPU ASTC |
| `:etc2-rgba8-unorm` / `:etc2-rgba8-srgb` | `18` / `19` | Universal mobile fallback | Android / iOS / WebGPU ETC2 |

### 2.2 Contracts & Determinism
- **Pre-encoded mip chains only:** Compressed textures are admitted as pre-baked, frozen mip bytevectors (e.g., from KTX2/Basis transcoding upstream via asset IO). V8 never compresses textures on the GPU or CPU during frame lowering; `:texture/mipmap true` on a compressed texture requires all mip levels to be uploaded via `:wgpu/write-texture`.
- **Capability gating (no silent decode):** If a producer submits a `:bc7-*` texture to a device that only advertises ASTC/ETC2, the handler returns `-8` / `:wgpu/unsupported`. Asset selection across profiles is an explicit producer decision based on `:wgpu/ready` `:capabilities`, preserving `v5` §4.1 determinism (`L`).
- **Explicit residency budgets:** Enforce configurable GPU-resident texture byte caps and CPU recovery byte caps; exceeding a cap returns `:wgpu/resource-budget-exceeded` rather than OOM-crashing mobile processes.

---

## 3. Explicit Multisample Anti-Aliasing (`v5` D10)

### 3.1 Target & Resolve Grammar
Extend `:target/push` (and `v7` persistent targets) with `:target/sample-count` (`1` default, or `4`):

```clojure
{:op/kind :target/push
 :target/id :scene-msaa
 :target/width 1920 :target/height 1080
 :target/format :rgba16f
 :target/sample-count 4
 :target/resolve-to :scene-hdr         ; single-sample target ID receiving hardware MSAA resolve on pop
 :target/clear [0.0 0.0 0.0 1.0]}
```

- **Explicit resolve target:** Multisampled targets (`sample-count = 4`) cannot be sampled directly by `v4`/`v5` shaders. On `:target/pop`, the hardware render pass resolves `:scene-msaa` into the single-sample `:target/resolve-to` target (`:scene-hdr`), which downstream `:draw/post` (bloom/tonemap) or `:draw/image` ops then sample normally.
- **Pipeline matching:** `cfg v2` offset 12 (`sample_count`) admits `4` in addition to `1`; Phase 2 validation rejects any mismatch between a pass's attachment `sample_count` and the bound pipeline's `sample_count` with `-7`.
- **Capability gating:** Devices/formats that do not support 4× multisampling for `:rgba16f` or `:depth` advertise it in `capabilities` and reject unsupported requests with `-8`.

---

## 4. Cascaded Shadows, SSAO & Opt-In Temporal AA (`v5` D8, D18, D19)

1. **Cascaded Directional Shadows (CSM, up to 4 cascades):**
   - Extends `v5` `:shadow/source` to accept `:cascades [{:target/id :c0 :world-to-shadow m16 :split-depth d0 :bias b0} ...]` (1..4 explicit cascades computed purely upstream from the camera frustum).
   - Fixed 2×2 PCF per cascade with deterministic depth-split selection; no automatic cascade fitting inside the terminal.
2. **Screen-Space Ambient Occlusion (`:draw/post` kernel `:ssao-r1` + `:ssao-bilateral-blur-r1`):**
   - Fixed revisioned hemisphere-kernel post pass reading `:depth` (and explicit projection inverse parameters), writing a half- or full-resolution single-channel occlusion target, blurred via depth-aware bilateral filter and multiplied into PBR ambient/IBL indirect lighting.
3. **Opt-In Temporal Anti-Aliasing (`:draw/post` kernel `:taa-resolve-r1`):**
   - Built explicitly on **`v7` persistent targets** (two alternating persistent history targets `:taa/hist-a`, `:taa/hist-b`) plus an explicit per-frame sub-pixel jitter offset in `:camera3d/set-v5` and a velocity/motion-vector attachment.
   - Zero hidden GPU history state: init vs temporal accumulation is **producer-selected op data**. When `:taa/history` is `:none` (or history-read is absent), `:taa-resolve-r1` initializes the write target without reading history; when history-read is present, `:target/expected-revision` is mandatory and any mismatch rejects per `v7` §2 without mutating the target. History advances only on successful writes (revision published at `queue.submit`), and the producer reacts to `:dao.terminal/frame-skipped` or `:dao.terminal/reset` by emitting `:taa/history :none`.

---

## 5. Failure Semantics (v8 additions)

- Uploading a compressed texture with misaligned block dimensions or truncated mip byte length rejects with `-7` (and poisons the `:res/id` per r4 §3.1).
- Attempting to sample an unresolved multisampled target (`sample-count > 1`) rejects with `:validation-failure` / `-7`.
- Passing `:target/sample-count 4` without `:target/resolve-to` (or resolving into a target with mismatched width/height/format) rejects with `:validation-failure`.
- Exceeding 4 shadow cascades or non-monotonic `:split-depth` values rejects with `:validation-failure`.

---

## 6. Compatibility Matrix & Falsifiable Acceptance Gates

| Terminal | Bytecode / Layout | Capabilities | Status |
|---|---|---|---|
| `w3` (native 2D) | `v1`/`v3`, `layout_version = 1` | 2D pipelines 0–1 | Conformance-tested |
| `wgpu` (`r4`) | `v1`–`v4`, `layout_version = 1` | 2D + 3D + targets | W0–W3 implemented; W4–W5 gated |
| `v5`–`v8` (layout=2 handler artifact) | `v5`–`v8`, `layout_version = 2` (v6/v7 wire form open) | PBR, persistent targets, BC/MSAA/CSM/TAA | Specified (v8-1..v8-4 gated) |

At the EDN lowering layer, `v1`–`v4` frames are re-encoded onto `layout_version = 1` or `2` registration profiles; at the binary wire layer, `layout_version = 1` and `2` are distinct profiles. New-producer/old-terminal submissions (`layout_version = 2` or unknown v8 ops on `r4`/`w3` lowering) refuse explicitly with `:unsupported-op` (lowering) or `-7` / `-8` (handler).

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **v8-1** | Block-compressed texture formats (`BC4`/`BC5`/`BC7`, `ASTC`, `ETC2`) + residency accounting | 10-material 2048² PBR scene (BC7 albedo/emissive, BC5 normal, BC4 rough/AO/mask on desktop; ASTC 4×4/6×6 on mobile) drops from ~1.04 GiB (RGBA8) to ≤260 MiB; unsupported format on a host returns `-8` cleanly; `BC5` normal reconstruction matches RGBA8 normal reference within ±3/255. |
| **v8-2** | 4× MSAA attachments + hardware resolve | Reference diagonal-edge cube + 1px wireframe CAD fixture (1280×720, static camera) achieves SSIM ≥ 0.98 against 4× supersampled reference in the silhouette ROI; pipeline/attachment `sample_count` mismatch returns `-7` with zero submits; unsupported format returns `-8`. |
| **v8-3** | Cascaded directional shadows (2–4 cascades) + `:ssao-r1` | 4-cascade shadow fixture (100m ground plane, 1m/10m/50m/100m poles) shows texel-density step-down across splits with max seam luminance delta ≤ 2/255; Cornell-box crevice fixture SSAO luminance matches reference within ±4/255 RMSE. |
| **v8-4** | `:taa-resolve-r1` over `v7` persistent history targets | Sub-pixel Halton-jittered 8-frame sequence on moving-cube + static-grid fixture (vs 8× supersampled static-grid reference) converges to PSNR ≥ 38 dB and moving-cube trail region max-diff ≤ 4/255 after neighborhood clamping; dropped middle frame or `:wgpu/device-lost` triggers producer `:taa/history :none` init without stale reads. |
