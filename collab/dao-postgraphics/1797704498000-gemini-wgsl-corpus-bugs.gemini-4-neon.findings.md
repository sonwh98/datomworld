Completed-GMT: 2026-12-19 18:27:00 GMT
Completed-Local: 2026-12-20 01:27:00 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# Dawn/Tint & Naga WGSL Compiler Bugs Across the 12 Corpus Construct Categories

## Q1 — Construct-by-Construct Audit (Tint vs. Naga, 2023–2026)

1. **Storage buffers (`vec3`, `@align`, `@size`, pointer params):**
   - **Naga Metal `vec3` stride miscompile:** [`wgpu#5262`](https://github.com/gfx-rs/wgpu/issues/5262) — structs containing `vec3` inside storage arrays can emit stride 24 instead of 32 in MSL due to `metal::packed_uint3`. Workaround: explicitly pad `vec3`-containing structs to a 16-byte multiple (or use `vec4`).
   - **Alignment rules:** `@align(n)` must divide `RequiredAlignOf` ([Chrome 133 Blog](https://developer.chrome.com/blog/new-in-webgpu-133)). Tint SPIR-V stride bug was fixed ([`crbug/516452550`](https://issues.chromium.org/hotlists/5904653)).
   - **Pointer parameters:** Tint shipped `unrestricted_pointer_parameters` in Chrome 123 ([Chrome 123 Blog](https://developer.chrome.com/blog/new-in-webgpu-123)), whereas Naga still lacks support for passing `ptr<storage, ...>` parameters ([`wgpu#5158`](https://github.com/gfx-rs/wgpu/issues/5158) Open, duplicate [`wgpu#8177`](https://github.com/gfx-rs/wgpu/issues/8177)).

2. **Uniform buffers:**
   - **Layout divergence:** Chrome 144 shipped `uniform_buffer_standard_layout`, relaxing the 16-byte array-stride / struct-alignment rules for uniform buffers ([Chrome 144 Blog](https://developer.chrome.com/blog/new-in-webgpu-144), [`crbug/452662924`](https://issues.chromium.org/issues/452662924), [HN 49883913](https://news.ycombinator.com/item?id=49883913)). Naga has **no verified support** — shaders relying on standard layout pass on Tint and fail validation on Naga.
   - **Other issues:** Naga GLSL frontend alignment bug ([`wgpu#8252`](https://github.com/gfx-rs/wgpu/issues/8252), related [`wgpu#3156`](https://github.com/gfx-rs/wgpu/discussions/3156)). Tint D3D12/DXC OOB uniform/workgroup read via `AtomicSub` `sub nsw` + GVN hoist ([`crbug/577334023`](https://issues.chromium.org/issues/577334023), Oct 2026).

3. **Texture sampling (`texture_2d<f32>`, `texture_multisampled_2d<f32>`, depth):**
   - No active desktop Metal/Vulkan WGSL miscompile found for `texture_2d<f32>` or `texture_multisampled_2d<f32>`.
   - Naga WebGL2 backend `textureLoad` on `Depth32Float` returns `0` ([`wgpu#10878`](https://github.com/gfx-rs/wgpu/issues/10878)). Depth/stencil synchronization fixes (`#9763`, `#10002`, `#10060`) landed in [`wgpu/CHANGELOG.md`](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md), and multisample array texture bug [`wgpu#8565`](https://github.com/gfx-rs/wgpu/issues/8565) is fixed.

4. **Storage textures (`rgba8unorm`, `rgba16float`, `r32uint` read-write):**
   - Tint shipped `readonly_and_readwrite_storage_textures` in Chrome 124 ([Chrome 124 Blog](https://developer.chrome.com/blog/new-in-webgpu-124), [`crbug/42240726`](https://issues.chromium.org/issues/42240726), SPIR-V ICE fixed in [`crbug/342840932`](https://issues.chromium.org/issues/342840932), [MDN `WGSLLanguageFeatures`](https://developer.mozilla.org/en-US/docs/Web/API/WGSLLanguageFeatures)).
   - Naga historically gated `ReadWrite` behind `TEXTURE_ADAPTER_SPECIFIC_FORMAT_FEATURES` ([`wgpu#2735`](https://github.com/gfx-rs/wgpu/issues/2735), [docs.rs `StorageTextureAccess`](https://docs.rs/wgpu/latest/wgpu/enum.StorageTextureAccess.html)); newer `wgpu`/Firefox exposes the extension ([`wgpu#8177`](https://github.com/gfx-rs/wgpu/issues/8177)). Open gap: [`wgpu#8962`](https://github.com/gfx-rs/wgpu/issues/8962) — Naga parses tier-1 storage formats without reporting `texture_formats_tier1`. Tint also had an experimental resource-table ICE ([`crbug/576320201`](https://issues.chromium.org/savedsearches/6783217)).

5. **Bind groups (+ `texture_external` planned):**
   - Core bind-group lowering is solid in both (`#11198`/`#11203` fixed in [`wgpu/CHANGELOG.md`](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).
   - `texture_external` is shipped in Chrome ([Chrome 133](https://developer.chrome.com/blog/new-in-webgpu-133), [Chrome 149–150](https://developer.chrome.com/blog/new-in-webgpu-149-150)) but remains incomplete on `wgpu` Vulkan ([`wgpu#4386`](https://github.com/gfx-rs/wgpu/issues/4386)) and feature-flagged ([`wgpu#10769`](https://github.com/gfx-rs/wgpu/issues/10769)).

6. **Vertex inputs:**
   - No active 2023–2026 Tint or Naga WGSL miscompile found. Chrome 133 added 1-component vertex formats ([Chrome 133 Blog](https://developer.chrome.com/blog/new-in-webgpu-133)), and `wgpu` `#9791` zero-initializes Vulkan vertex padding.

7. **Blend state + stencil reference:**
   - No active WGSL compiler miscompile in Tint or Naga. Note backend parity gotchas: `wgpu` Metal swapchain default alpha mode changed to `PreMultiplied` (`#9922`, [wgpu Releases](https://github.com/gfx-rs/wgpu/releases)), and dynamic `set_depth_bias` is unsupported ([`wgpu#9673`](https://github.com/gfx-rs/wgpu/issues/9673)).

8. **MSAA (`4×`, `sample_mask`):**
   - Tint `@builtin(sample_mask)` used as both fragment-shader input and output fails on Qualcomm Android Vulkan ([`crbug/42251115`](https://issues.chromium.org/issues/42251115)). No active desktop Metal/Vulkan Naga bug found.

9. **Compute (workgroup size 256, atomics, barriers):**
   - **High-severity Naga Metal data corruption ([`wgpu#4500`](https://github.com/gfx-rs/wgpu/issues/4500), Open):** Passing `threadgroup uint&` references into entry-point helpers breaks `workgroupBarrier()` / `workgroupUniformLoad()`, leaving only 1 SIMD group executing `atomicAdd`.
   - **Tint Metal M2 barrier reordering ([`crbug/583913675`](https://issues.chromium.org/savedsearches/6783217), New Nov 2026):** Storage reads can be moved across `storageBarrier()` inside constant-bound loops on Apple M2 Metal.
   - **Other compute bugs:** Tint D3D12 `atomicSub` OOB ([`crbug/577334023`](https://issues.chromium.org/issues/577334023)); Tint SPIR-V reader assertion ([`crbug/435502510`](https://issues.chromium.org/issues/435502510)); Naga Adreno 540 `@workgroup_size(1)` bug ([`wgpu#11383`](https://github.com/gfx-rs/wgpu/issues/11383) — unaffected at workgroup size 256).

10. **Math builtins (`smoothstep`, `pow`, `clamp`, `fma`, `reflect`/`refract`):**
    - `smoothstep(edge0, edge1, x)` with `edge0 > edge1` became well-defined in late 2024 ([`gpuweb#4900`](https://github.com/gpuweb/gpuweb/issues/4900), [`gpuweb#4561`](https://github.com/gpuweb/gpuweb/issues/4561), Tint [`crbug/379909620`](https://issues.chromium.org/issues/379909620)), but older Naga versions and backends still treat `edge0 >= edge1` as indeterminate.
    - `pow(x, y)` with `x < 0` or `(0, <=0)` is indeterminate across backends ([`gpuweb#4527`](https://github.com/gpuweb/gpuweb/issues/4527)).
    - Integer `clamp` required a Tint polyfill ([`crbug/42250504`](https://issues.chromium.org/issues/42250504)), `fma` uses a GLSL polyfill ([`crbug/358408571`](https://issues.chromium.org/issues/358408571)), and Naga added `reflect`/`refract` const-eval (`#10258`).

11. **Control flow & uniformity analysis:**
    - Naga lacked `diagnostic(...)` parsing until PR `#6148` ([`wgpu#5320`](https://github.com/gfx-rs/wgpu/issues/5320), [`wgpu#3135`](https://github.com/gfx-rs/wgpu/issues/3135), [GPU Web 2024-10 F2F](https://github.com/gpuweb/gpuweb/wiki/GPU-Web-2024-10-F2F), [2026-01-06 WGSL minutes](https://github.com/gpuweb/gpuweb/wiki/GPU-Web-2026%E2%80%9001%E2%80%9006-WGSL)).
    - `switch` with trailing comma failed in Naga ≤26 ([`wgpu#8126`](https://github.com/gfx-rs/wgpu/issues/8126), fixed in v27).
    - `continue` inside `switch` inside `loop` was fixed in Naga ([`wgpu#4485`](https://github.com/gfx-rs/wgpu/issues/4485), [`continue_forward`](https://wgpu.rs/doc/naga/back/continue_forward/index.html)). Tint had an IR roundtrip ICE ([`crbug/578217006`](https://issues.chromium.org/issues/578217006)).

12. **Derivatives (`dpdx`, `dpdy`, `dpdxFine`, `dpdyFine`):**
    - Both Tint and Naga support standard and fine derivatives ([`naga/keywords/wgsl.rs`](https://wgpu.rs/doc/src/naga/keywords/wgsl.rs.html), [`wgpu#4402`](https://github.com/gfx-rs/wgpu/issues/4402), Tint SPIR-V [`crbug/394879469`](https://issues.chromium.org/issues/394879469)).
    - Uniformity diagnostic directive handling around derivatives diverged on Naga pre-Nov 2024 ([`wgpu#5320`](https://github.com/gfx-rs/wgpu/issues/5320)).

## Q2 — Highest-Risk Silent Pixel-Parity Divergences

- **Naga Metal `vec3` storage-struct stride ([`wgpu#5262`](https://github.com/gfx-rs/wgpu/issues/5262)):** Compiles cleanly on both compilers, then reads shifted memory on Naga/Metal.
- **Naga Metal workgroup barrier + atomic corruption ([`wgpu#4500`](https://github.com/gfx-rs/wgpu/issues/4500)) & Tint Metal M2 `storageBarrier()` hoisting ([`crbug/583913675`](https://issues.chromium.org/savedsearches/6783217)):** Silent data corruption in compute passes feeding render passes.
- **Indeterminate math edges (`smoothstep` with `edge0 >= edge1`, `pow` with negative base):** Can produce different NaN/0/clamped values between Tint and Naga backends ([`gpuweb#4900`](https://github.com/gpuweb/gpuweb/issues/4900), [`gpuweb#4527`](https://github.com/gpuweb/gpuweb/issues/4527)).

## Q3 — Compile-Time Rejections (Passes Tint, Fails Naga)

- `uniform_buffer_standard_layout` (Chrome 144+, [`crbug/452662924`](https://issues.chromium.org/issues/452662924)) — keep all uniform buffers strictly 16-byte aligned.
- `unrestricted_pointer_parameters` for `ptr<storage, ...>` ([`wgpu#5158`](https://github.com/gfx-rs/wgpu/issues/5158)) — avoid passing storage pointers into helper functions.
- `texture_external` on `wgpu` Vulkan ([`wgpu#4386`](https://github.com/gfx-rs/wgpu/issues/4386), [`wgpu#10769`](https://github.com/gfx-rs/wgpu/issues/10769)) — isolate behind a feature-gated test tier.
- `diagnostic(off, derivative_uniformity)` on older Naga builds ([`wgpu#5320`](https://github.com/gfx-rs/wgpu/issues/5320)) and trailing commas in `switch` on Naga ≤26 ([`wgpu#8126`](https://github.com/gfx-rs/wgpu/issues/8126)).

## Q4 — Testing & Mitigation Protocol for Dual-Compiler Parity

- Enforce a portable WGSL subset across the corpus: explicit 16-byte struct padding (no bare `vec3` in arrays), standard 16-byte uniform layout, no `ptr<storage, ...>` helper args, guarded `smoothstep`/`pow` domains, and explicit `diagnostic`-free uniform control flow for derivatives.
- Add targeted regression shaders for `vec3`-free vs. padded structs, compute `workgroupBarrier()` + `atomicAdd` (with no `threadgroup` ref params), and `storageBarrier()` inside constant-bound loops on Apple Silicon Metal.

## Summary Table

| construct category | Tint status | Naga status | known issue # | severity for pixel parity |
| --- | --- | --- | --- | --- |
| Storage buffers (`vec3`, `@align`, `@size`, ptr args) | Full (`unrestricted_pointer_parameters` Chrome 123); SPIR-V stride fixed | Metal `vec3` array stride bug; no `ptr<storage>` helper args | `wgpu#5262`, `wgpu#5158`, `wgpu#8177`, `crbug/516452550` | **High** (silent stride misread on Metal) |
| Uniform buffers | `uniform_buffer_standard_layout` (Chrome 144); D3D12 `atomicSub` OOB | Strict 16-byte layout only; GLSL frontend align bug | `crbug/452662924`, `crbug/577334023`, `wgpu#8252` | **High** (compile fail on Naga if relaxed layout used) |
| Texture sampling (`texture_2d`, MSAA, depth) | Stable on Metal/Vulkan | Stable on Metal/Vulkan; WebGL2 `Depth32Float` returns 0 | `wgpu#10878`, `wgpu#8565` | **Low** (desktop Metal/Vulkan clean) |
| Storage textures (`rgba8unorm`, `rgba16float`, `r32uint` rw) | `readonly_and_readwrite_storage_textures` Chrome 124; SPIR-V ICE fixed | Supported on newer `wgpu`, tier-1 feature reporting gap | `crbug/42240726`, `crbug/342840932`, `wgpu#2735`, `wgpu#8962` | **Medium** (feature-gate & format-tier mismatch) |
| Bind groups (+ `texture_external`) | Core stable; `texture_external` shipped | Core stable; `texture_external` incomplete on Vulkan / flagged | `wgpu#4386`, `wgpu#10769` | **Medium** (for `texture_external` only) |
| Vertex inputs | Stable (1-component formats Chrome 133) | Stable (Vulkan padding zero-init `#9791`) | none active | **Low** |
| Blend + stencil ref | Stable | Stable (Metal default alpha `PreMultiplied` `#9922`; no dynamic depth bias) | `wgpu#9673` | **Low–Medium** (swapchain alpha parity) |
| MSAA (`4×`, `sample_mask`) | Qualcomm Android Vulkan dual input+output `sample_mask` fail | No active desktop Metal/Vulkan bug | `crbug/42251115` | **Low** (desktop); **High** (Qualcomm Android) |
| Compute (256, atomics, barriers) | Metal M2 `storageBarrier()` loop hoist; D3D12 `atomicSub` OOB | Metal `threadgroup` ref breaks `workgroupBarrier` + `atomicAdd` | `wgpu#4500`, `crbug/583913675`, `crbug/577334023`, `wgpu#11383` | **Critical** (silent compute data corruption) |
| Math (`smoothstep`, `pow`, `clamp`, `fma`) | `smoothstep` inverted edges fixed; int `clamp` / GLSL `fma` polyfilled | Older Naga indeterminate on `smoothstep(e0 >= e1)`; `pow` neg base indeterminate | `gpuweb#4900`, `gpuweb#4527`, `crbug/379909620`, `crbug/42250504` | **Medium** (edge-case NaN/value divergence) |
| Control flow & uniformity | Stable (IR roundtrip ICE tracked) | `diagnostic(...)` added PR `#6148`; `switch` trailing comma fixed v27 | `wgpu#5320`, `wgpu#8126`, `wgpu#4485`, `crbug/578217006` | **Medium** (parse/validation divergence on older Naga) |
| Derivatives (`dpdx`/`dpdy`/`Fine`) | Supported | Supported (pre-Nov 2024 `diagnostic` directive gap) | `wgpu#4402`, `wgpu#5320`, `crbug/394879469` | **Low–Medium** |

## Unverified / Gaps

- **`crbug/583913675` & `crbug/576320201` full details:** Surfaced from Chromium saved-search/hotlist metadata; full reproducer code was not browsed directly.
- **Naga `uniform_buffer_standard_layout` roadmap:** No merged PR or tracking issue confirming Naga implementation of `uniform_buffer_standard_layout` was found as of Dec 2026.

## Constructs our corpus must avoid or test specially

1. **Avoid unpadded `vec3` in storage arrays and relaxed uniform layouts:** Always pad `vec3` structs to 16-byte multiples (`wgpu#5262`) and keep uniform buffers strictly 16-byte aligned (do not rely on Chrome 144 `uniform_buffer_standard_layout` or `ptr<storage>` helper arguments `wgpu#5158`).
2. **Test compute barriers and atomics specially on Apple Silicon Metal:** Avoid passing `threadgroup` references to helpers (`wgpu#4500`) and include a dedicated regression test for `storageBarrier()` inside constant-bound loops on M2+ Metal (`crbug/583913675`).
3. **Guard indeterminate math edges and derivative uniformity:** Never pass `edge0 >= edge1` to `smoothstep` or negative/zero bases to `pow`, and keep derivative calls inside structurally uniform control flow rather than suppressing uniformity errors with `diagnostic(...)`.
4. **Isolate `texture_external` and read-write storage textures into capability-gated tiers:** Feature-check `readonly_and_readwrite_storage_textures` / tier-1 formats (`wgpu#8962`) and keep `texture_external` out of the core Vulkan parity suite (`wgpu#4386`).
