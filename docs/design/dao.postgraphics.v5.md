# Design: `dao.postgraphics` v5 — Forward PBR Game Baseline

Status: **design/plan** (2026-11-28). Lead System Architect proposal; no implementation or conformance claim. The vocabulary, layout=2, kernel revisions, and gates below require adversarial review. This document does not amend v1–v4 or the native terminal r4 contract.

Authorities, in precedence order:
- [datom.world.md](./datom.world.md): streams, explicit causality, no hidden shared mutable state, interpretation separate from execution.
- [datom.world.abi.md](./datom.world.abi.md), especially §§3–7: `dao.stream` is the portable boundary; effects out, events in; custody and adapter discipline.
- [dao.stream.host-boundary.md](./dao.stream.host-boundary.md), §§2.2–2.4: Test 2, pure synchronous internal work, exclusive mutation right, transitive freezing on publication.
- [dao.postgraphics.md](./dao.postgraphics.md), [v2](./dao.postgraphics.v2.md), [v3](./dao.postgraphics.v3.md), [v4](./dao.postgraphics.v4.md): complete frame vectors, sequential paint, matrices/camera/depth, precision, Blinn-Phong, textures and frame-local targets.
- [dao.postgraphics.wgpu.md](./dao.postgraphics.wgpu.md), **r4**, especially §§2.1, 3–7, 9: P0 prerequisites; ordered pass segments; frozen effect buffers; 18-symbol native implementation interface; layout=1; enabled-device capabilities; two-phase validation; W0–W5.
- Current shared implementation: [`lowering.cljc`](../../src/cljc/dao/postgraphics/lowering.cljc), [`packing.cljc`](../../src/cljc/dao/postgraphics/packing.cljc), [`raster.cljc`](../../src/cljc/dao/postgraphics/raster.cljc), [`math.cljc`](../../src/cljc/dao/postgraphics/math.cljc), [`validation.cljc`](../../src/cljc/dao/postgraphics/validation.cljc), [`terminal.cljc`](../../src/cljc/dao/postgraphics/terminal.cljc). Source observations below refer to the inspected tree, not presumed W5 completion.

External references are supporting mechanisms, not new repository authority: [Khronos glTF 2.0](https://registry.khronos.org/glTF/specs/2.0/glTF-2.0.html) §§3.7–3.11 supplies material, morph, skin and animation terminology; [WebGPU](https://www.w3.org/TR/webgpu/) supplies binding, compute and device-limit terminology; [WGSL](https://www.w3.org/TR/WGSL/) supplies shader execution and numerical constraints. Consulted 2026-11-28. Their current drafts do **not** prove support in r4's pinned `wgpu = "=29.0.0"`; native probes against that pin remain mandatory.

---

## 1. Answer, Scope & Meaning of “Half”

**V1–v4 cannot promise modern AAA game rendering.** Their substrate can draw useful 2D/3D scenes, but authored PBR materials, efficient animated crowds, defined post kernels and scalable lighting/visibility are missing. AAA quality also depends on assets, animation, art direction, tooling and a measured platform budget; vocabulary alone cannot confer it.

The starting point is more capable than “no post-processing infrastructure.” V4 specifies HDR targets, depth targets and sampling a completed target into another pass. It suggests tone mapping, bloom and shadow comparisons, but supplies neither programmable fragment code nor the comparison/tone-map kernels needed to express those operations fully at the frame-program boundary. A textured full-screen quad alone copies/modulates a texture; it does not define bloom or a BRDF. R4 makes execution of v4 concrete; it does not fill those semantic gaps.

V5 targets **a complete glTF-class forward PBR, skeletal/morph animation, post-processing, and bounded-compute game baseline (~50% of a classic forward-renderer checklist; ~15-20% of a modern AAA rendering engine)**. This is the reviewer's scope characterization, not a measured fraction of implementation effort or perceptual quality, and not a glTF importer/conformance claim. The 24-row table in §3 retains 12 in-scope rows, but S11 sorting and S12 LOD selection are **producer utilities**, not terminal capability families: only 10 rows add VM/GPU capability families. Twelve rows remain deferred; two separately listed requirements are incompatible with the determinism laws. Substantial modern AAA rendering remains absent.

V5 layers onto the shared lowerer and r4 renderer. There is no second render graph, Rust scene interpreter, native animation service, alternate submission path or direct GPU call from portable code. Implementation starts **after P0 and W0a–W5 close**. This ordering is a dependency, not a claim that they have closed today.

## 2. Grounded Baseline & Compatibility Envelope

| Layer | What is grounded | Consequence for v5 |
|---|---|---|
| v1–v3 contracts | Complete vector of op maps; no implicit reordering; common transform/clip stack; v2 column-major matrices and NDC z `[0,1]`; camera changes clear depth; metadata cannot alter paint | Keep all legacy defaults, clear/split behavior and metadata rules. No automatic transparent sorting inside the terminal |
| v4 contract | Immediate mesh arrays, base-color textures, Blinn-Phong, frame-local HDR/depth targets; native-target-space blending | Opt into PBR and linear HDR explicitly; do not reinterpret existing `:fill`, `:material/specular` or `:draw/image` |
| r4 §§2.1, 5.2 | Ordered segments, not per-target graph sorting; A→B→A can sample inactive ancestors; attachment views and mip/aspect overlap validation | Insert new segments in bytecode order; no dependency-graph topological rewrite |
| r4 §§3.1, 5.2–5.3 | Logical resource IDs, immutable dynamic uniform snapshots, read-only light storage; `DRAW` and `DRAW_INDEXED` already carry `instance_count` | Instancing needs instance inputs and shader indexing, not a new draw symbol; skinning needs palette data, not `SkinPush` native policy |
| r4 §§3.2–3.4, 7.1 | Correlated effects/outcomes, epoch checks, recovery from frozen bytes, one bounded pending effect on stream-full | Reuse this state machine, including bootstrap readiness and acknowledgment-gated resources |
| Current `lowering.cljc` | `validate-frame!` at line 219; `lower-frame` at 492 groups draws in `:passes`; target validation at 391 uses `:target/size`; source resolver at 465 uses `[:target/id id]` | These are **P0 reconciliation work**, not evidence that normative keyword target sources or ordered segments already work |
| Current `packing.cljc` | `max-packed-lights` at 22 is eight; 192-byte matrix payload at 38; injected destination writers and 48-byte vertex layout at 112 | Preserve legacy vertex layout; r4 removes truncation through storage lights before v5; v5 must not reinstate eight-light loss |
| Current `raster.cljc` | Positive directional sign at 237 and non-linearized specular at 287 are the normative convention since 2026-12-11 (`dao.postgraphics.v10.md` §6); strict `<` depth at 448/535 is still a deviation; shader result is clamped for its 8-bit sink | P0 fixes and independent equations precede reference use. This file is not a current HDR/PBR oracle |
| Current `math.cljc` / `validation.cljc` | Plain vectors and host transcendental functions; finite-number predicates | Pure host math is not automatically a proof of identical bits after arbitrary animation/camera derivation |
| Current `terminal.cljc` | Synchronous presented accounting at 108–164; signal append outcome ignored at 20 | R4's async accounting/back-pressure work is a prerequisite. V5 cannot use the current synchronous return as a GPU completion fence |

No `wgsl.cljc`, `binary.cljc` or `wgpu_renderer.cljc` exists among the six inspected shared files. Their roles here refer to the r4 plan. Layout=1 itself freezes only after its W0a/W0b/W1 gates. This proposal preserves that process and adds a separate layout=2 freeze gate.

Compatibility rules:

1. A legacy frame without v5 ops/fields retains its v1–v4 meaning and uses legacy pipelines. On a layout=1 handler its cfg/cmd and payload fixtures remain byte-identical to r4 for equal explicit inputs.
2. V5 adds qualified op kinds and fields. Missing optional v5 fields have defaults below; unsupported features reject explicitly. Old terminals may reject new ops with `:unsupported-op`; they must not silently paint a v5 frame as v4.
3. Resource declarations are frame-local names for immutable descriptions. GPU caches may retain derived resources under bounded budgets as in r4; they add no authored cross-frame state. Every frame remains complete.
4. Layout=1 and layout=2 are distinct handler registration profiles. R4's exact `layout_version = 1` check continues to reject a library returning 2. A v5 handler expects exactly 2. Keep a layout=1 artifact/profile available; no implicit decoder guessing or registration against the wrong library. A layout=2 handler can render legacy EDN by encoding its layout=2 equivalent; that path promises equal semantics, not identical layout=1 wire bytes.

## 3. Capability Gap Table

**S** = in scope for v5, with the bound stated; **D** = explicitly deferred. S11 and S12 are in-scope **producer utilities**, excluded from the terminal capability-family count. “V4 status” distinguishes a recipe a producer could implement outside the vocabulary from an operation actually specified by v4. All S rows are proposed, not implemented.

| # | Modern rendering capability | V4 status / r4 mechanism | V5 target and verdict |
|---|---|---|---|
| 1 | Metallic-roughness PBR and normal/emissive/occlusion maps | Blinn-Phong, diffuse texture only; r4 kinds 2/3 | **S**: fixed revisioned GGX material, tangent normals, metallic/roughness and emissive maps; forward lighting |
| 2 | Image-based lighting (IBL) | No environment vocabulary; 2D sampled textures exist | **S**: supplied diffuse SH9 + prefiltered specular 2D atlas + BRDF LUT; no runtime convolution/bake |
| 3 | Skeletal animation sampling + skinning | Producer may deform CPU arrays; no clips, joints or GPU palette bindings | **S**: pure explicit-time clip sampler upstream; four-weight linear blend vertex skinning; no animation state machine or physics rig |
| 4 | Blend shapes / morphs | Producer can re-emit modified vertices | **S**: at most four dense position/normal/tangent delta targets, applied before skinning |
| 5 | GPU instancing | No authored instance data; r4 draw records already include count | **S**: immutable transform/tint/palette-base records indexed by instance; one mesh/material per draw |
| 6 | Compute shaders | Not in v4; r4 has storage usage bits but no compute pass grammar | **S**: finite revisioned kernels, storage-buffer input/output, direct bounded dispatch; presentation-only outputs, no arbitrary shader authoring |
| 7 | HDR tone mapping + bloom | HDR target/quad recipe, no kernel | **S**: explicit exposure, Reinhard + sRGB output and fixed separable bloom; no temporal exposure |
| 8 | SSAO / screen-space occlusion | Depth sampling infrastructure, no reconstruction/kernel contract | **D**: depth reconstruction, sample pattern, blur and occlusion composition uncommissioned |
| 9 | Depth of field (DOF) | Offscreen recipe only | **D**: circle-of-confusion, depth-aware gather and quality controls |
| 10 | MSAA | v1/v2 permit host 3D AA quality variation; r4 texture `sample_count=1`, no resolve record | **D**: explicit multisample attachments and resolve; do not infer support from the descriptor field |
| 11 | Producer utility: transparency depth sorting | Straight-alpha source-over, explicit depth-test/write; op order | **S** producer utility: stable back-to-front object/instance sorting with explicit keys; no new terminal sorting capability. PBR opaque/mask/blend state belongs to S1; intersecting transparent geometry remains approximate |
| 12 | Producer utility: discrete geometry LOD selection | Producer can choose arrays; no automated scene policy | **S** producer utility: pure selection from authored discrete meshes using an explicit integer projected-size key; no new terminal capability, camera heuristic or hysteresis |
| 13 | Decals | Can draw geometry manually; no decal projection, bias or blend vocabulary | **D**: projected/deferred decals and robust coplanar handling; an authored mesh sticker earns no decal-system claim |
| 14 | Particles | CPU-authored quads possible; no particle semantics | **S**: seeded, explicit-time analytic billboard particles via instancing and a compute kernel; bounded count; no persistent GPU simulation/collision |
| 15 | Baked global illumination (GI) | Texture modulation/ambient may approximate it; no lightmap semantics | **S**: supplied linear diffuse lightmap + UV1, plus IBL ambient; no bake service and no double-counted ambient |
| 16 | Dynamic GI / reflections | No bounce tracing, scene probes or temporal history | **D**: dynamic probes, screen-space GI/reflections, voxel GI, path tracing |
| 17 | Volumetrics | No density resource or integration kernel | **D**: volumetric fog/clouds and multiple scattering; translucent quads are not volumetric transport |
| 18 | Direct-light shadows | Depth target/sample recipe; no projection/comparison kernel; no PCF | **S**: one explicit directional shadow map, manual fixed 2×2 PCF in PBR; explicit matrix/bias; no cascades or point shadows |
| 19 | Temporal AA / temporal upscaling / motion blur | Targets reset each frame; no motion/history contract | **D**: history ownership, velocity buffers, jitter and disocclusion |
| 20 | Ray tracing | No acceleration structures, rays or ABI support | **D**: any hardware or software ray pipeline |
| 21 | GPU-driven visibility / indirect draws | CPU-authored ordered draws; no indirect grammar | **D**: occlusion queries, indirect counts, cluster/meshlet culling; compute does not imply these |
| 22 | Virtual geometry / massive-world rendering | Immediate meshes, bounded static cache; no paging | **D**: virtual geometry, world streaming and multi-scale coordinates |
| 23 | Texture compression / virtual texturing | Complete mip uploads, 2D formats 1–5 only | **D**: BC/ASTC/ETC formats, sparse residency and demand paging |
| 24 | Advanced transparency | Source-over only | **D**: order-independent transparency, refraction/transmission, subsurface scattering and hair BRDFs |

The following **I = incompatible** requirements are excluded from the 24-family denominator. The algorithms may be usable as effects; the demanded guarantees are not compatible:

| Requirement | Verdict | Reason / lawful alternative |
|---|---|---|
| GPU float reductions/float atomics as a pure synchronous authoritative simulation primitive, byte-exact across hosts | **I** | External asynchronous device work fails Test 2; execution/numerical order is not a portable pure result. Use pure CPU simulation or a future explicit result event and accept its provenance. Float atomics are not proposed kernel features |
| Hidden device/clock feedback or mutation of published palettes/instance/command bytes to obtain deterministic adaptive rendering | **I** | Violates explicit input/effect causality or freezing-publication. Record observations as events; derive a new frame with fresh storage |

## 4. Determinism Contract & Feature Pricing

### 4.1 Three different equalities

**L — lowering bytes.** Equal normalized numerical draw data, realized immutable asset bytes, selected capability profile, resolved extents/alignments, ordered cache/ID state, epochs and `:req/id` produce equal LE descriptor/cmd/upload bytes across handlers/hosts. This is r4 §§3.1, 5, 7.2 extended to v5. Extending that guarantee back to equal authored frames additionally requires the strict CPU derivation profile below; a serializer alone cannot prove it. Different alignment limits, feature profiles, request IDs or resource histories are different inputs; full traces need not match. Do not compare command bytes while ignoring these inputs.

**A — authored simulation/animation.** Equal explicit inputs to a specified portable pure sampler yield equal published sample bytes. Arbitrary host `sin`, quaternion interpolation or matrix math does not inherit this guarantee just because the result is packed by r4's `:f32-bits` seam. RNE conversion makes equal numeric inputs encode equally; it cannot erase earlier numerical differences. V5's strict sampler (§5.3) is separately gated. Legacy host-math derivation retains its existing proof limits.

**P — GPU pixels or computed storage.** No cross-device bit equality is promised. Floating-point evaluation, normalization, texture filtering, derivative LOD, depth precision and raster/sample coverage introduce device-dependent results. R4 W4 already uses named pixel tolerances; v3's stronger precision aspiration is not a proven universal GPU pixel guarantee. V5 retains legacy behavior and gives **new** GPU features an explicit presentation tolerance contract. CPU decisions must never secretly read GPU output.

No v5 feature waives L for equal fully specified inputs. “Degraded” below refers to feature availability/profile changes or an upstream computation, never permission for the same encoder to produce arbitrary bytes. “Waived P” does not waive purity, freezing, validation or outcome accounting.

**Strict CPU derivation (`:numeric/strict-r1`, proposed).** New v5 draw lowering uses binary64 RNE rounding after each scalar operation, no fused multiply-add/reassociation, and r4's final f32 conversion. Pin the literal expression trees of `math.cljc`'s `mat4-mul` (currently lines 119–127) and unpivoted cofactor `mat4-invert` (159–213): evaluate children in source order; variadic `+` and `-` fold left; unary negation occurs where printed. Each matrix dot product is `(((p0+p1)+p2)+p3)` with separately rounded products. Keep the source's twelve 2×2 minors, six-term determinant accumulation in printed order, and sixteen cofactor expressions followed by multiplication by `1/det`; no pivoted/LU substitution. Reject exactly when `abs(det) < 1.0e-6`, and reject nonfinite intermediates/results. V5-1 freezes these expression trees in the reference corpus so later source refactoring cannot change the profile implicitly. It accepts explicit matrices and performs no host transcendentals. A reference implementation plus bit-corpus is required; optimized host arithmetic is admitted only after equality against that corpus. Add `:camera3d/set-v5` with required `:camera3d/view-matrix`, `:camera3d/projection-matrix` and `:camera3d/position`; it composes the supplied matrices and clears depth exactly as a legacy camera change does. V5 draws require this camera form and explicit-matrix transform ancestry (identity permitted); legacy Euler/FOV camera ops remain available to legacy draws. This avoids claiming host `tan`/`sin` is strict. The draw's model inverse and viewport/clip derivations are included in this profile, not exempted as packing details. Host conformance and cost remain **Open until v5-1**; until proven, L applies at the normalized-draw boundary, and authored-frame byte equality is a blocked acceptance claim. No existing pure-primitive profile is silently amended.

| V5 feature | Byte-exact cross-host lowering | Where nondeterminism/price enters | Boundary/replay rule |
|---|---|---|---|
| PBR/maps | **Preserved L** for fixed kernel/source/assets | **Waived P**; shader float/filter results; reference tolerances, not pixel hashes | GPU execution is an effect; no framebuffer feedback to simulation |
| IBL | **Preserved L** with supplied frozen SH/atlas/LUT bytes | **Waived P** sampling/BRDF results; baking on different tools would change explicit assets | Bake outputs are inputs; acquiring them is IO, not a new pure bake guarantee |
| Animation + skinning | **Preserved L/A** for strict sampler or supplied palette; host-math sampler **degrades A** unless independently proven | **Waived P** vertex deformation/rasterization; optional faster sampler changes authored bytes/profile | Sampler remains internal pure work; palette upload and draw cross stream |
| Morphs | **Preserved L**, deltas/weights in fixed order | **Waived P** float accumulation; fixed morph-before-skin order removes scheduling ambiguity | Never replace frozen base mesh in place |
| Instancing | **Preserved L**, authored record order and full ranges | **Waived P** as for ordinary draws; host-dependent culling is excluded | Counts/order explicit; same palette per record, no live array alias |
| Compute | **Preserved L** commands/source/input uploads; **waived cross-host result bytes** | Device execution/float math, no races/atomics admitted; no claim that an integer test kernel proves all compute deterministic | Output remains device-local presentation data; submit errors are events, no invented readback success |
| Tone map/bloom | **Preserved L**, fixed parameters/pass expansion | **Waived P** float/filtering; no auto exposure, temporal history or clock | Explicit ping-pong targets; no hidden per-device quality adaptation |
| Sorted transparency | **Preserved L** for integer sort keys + tie index | Visual approximation for intersecting meshes; CPU float depth-key generation **degrades A** if unspecific | Sort upstream, publish actual resulting order; terminal never sorts |
| Discrete LOD | **Preserved L** for explicit integer key/thresholds | Profiles may deliberately choose different LOD: equality **degraded across different profiles**, not within one | Selected mesh is visible in frame; no implicit query of device load |
| Particles | **Preserved L/A** for seed/count/tick/strict CPU reference | Compute float output **waived P**; exact analytic CPU particle path available as a different explicit profile | No entropy/clock calls in kernel or sampler; no authoritative collision feedback |
| Baked GI | **Preserved L**, immutable lightmap/UV1 | **Waived P** filtering; bake reproducibility is outside this proposal | Lightmap multiplies diffuse indirect only; no dynamic GI promise |
| Directional shadows | **Preserved L**, supplied light matrix/bias/map size | **Waived P** depth precision and edge comparisons; no byte-exact shadow pixels | Depth rendering and consumption ordered in same frame |

Capabilities, surface changes, errors, ticks and presentation scheduling remain recorded world facts using r4 events. Replaying a recorded outcome sequence reproduces portable state transitions; re-executing effects on another GPU can produce different facts/pixels. A recording/mock handler can verify bytes and causality, not GPU quality.

Production v5 includes **no GPU readback effect**. R4's `jolt_wgpu_test_readback` remains feature-gated test infrastructure and must not become application IO by accident. If GPU results later affect gameplay, they require a separately reviewed asynchronous readback/copy/result-event vocabulary with frozen bytes, correlation, epoch, bounds and failure outcomes. Recording those bytes permits replay of that observation; it does not make recomputation cross-host deterministic.

## 5. Proposed Plain-Data Vocabulary

### 5.1 Frame declarations, mesh inputs & defaults

Keep `[op*]`. New `:resource/define` declarations introduce **frame-local keyword IDs** before first use; duplicates, forward references and cycles reject. These IDs are not native `:res/id`s. Jolt derives/reuses bounded cache entries from complete immutable descriptions and mints r4 numeric IDs in stable declaration/first-use order. Map iteration never assigns IDs. Targets retain normative v4 keyword IDs and `:target/width` / `:target/height`; resource and target names cannot collide in a frame.

Proposed resource kinds: `:mesh`, `:skin-palette`, `:instances`, `:material`, `:environment`, `:storage`. Static texture sources continue through the r4 realized resource cache; no URI acquisition inside validation/lowering. Descriptions include explicit byte schema, dimensions and counts; opaque content references must resolve to already-admitted frozen bytes before lowering. No closures, GPU pointers, host arrays with a remaining writer, native handles or executable host objects are admissible.

Meshes have two mutually exclusive forms: inline vectors below for small dynamic meshes, or a **pre-admitted mesh asset reference**. `:mesh/asset` is a canonical content-hash key; declared counts, index format, schema and attribute mask must equal cached admission metadata. Attribute bits are position=1, normal=2, UV0=4, tangent=8, color=16, UV1=32, joint+weight=64, morph=128. Admission verifies the hash, all vertex/index values and auxiliary arrays once, freezes packed bytes plus metadata (including maximum joint index), and records the schema. Frame validation resolves the bounded-size key in O(1), compares fixed-size metadata, and checks draw/palette compatibility from that metadata; it neither rehashes nor traverses static vertex vectors. Cache misses reject preparation explicitly; asset acquisition/admission happens upstream. Static-mesh caching and §9's ≤2 ms corpus apply to this asset form, not million-vertex inline submissions.

```clojure
;; Illustrative pre-admitted content key; cache admission must precede the frame.
{:op/kind :resource/define :resource/id :triangle-asset :resource/kind :mesh
 :mesh/asset {:hash/algorithm :blake3
              :hash/hex "0000000000000000000000000000000000000000000000000000000000000000"}
 :mesh/schema :pbr64-r1 :mesh/vertex-count 3 :mesh/index-count 3
 :mesh/index-format :u32 :mesh/attribute-mask 15}
```

```clojure
;; Complete declarations for a small unskinned triangle.
{:op/kind :resource/define :resource/id :triangle :resource/kind :mesh
 :vertices [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]
 :indices [[0 1 2]]
 :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]]
 :uvs [[0.0 0.0] [1.0 0.0] [0.0 1.0]]
 :tangents [[1.0 0.0 0.0 1.0] [1.0 0.0 0.0 1.0] [1.0 0.0 0.0 1.0]]}

{:op/kind :resource/define :resource/id :paint :resource/kind :material
 :material/model :pbr-metallic-roughness-r1
 :base-color [0.7 0.2 0.1 1.0] :metallic 0.15 :roughness 0.6
 :emissive-linear [0.0 0.0 0.0] :alpha/mode :opaque
 :alpha/cutoff 0.5}

{:op/kind :draw3d/mesh-v5 :mesh/source :triangle :material/source :paint}
```

`:draw3d/mesh-v5` is a separate new kind, with required `:mesh/source` and `:material/source`, optional `:skin/source`, `:morph/weights`, `:instances/source`, `:environment/source`, `:lightmap/source`, `:shadow/source`, and ordinary `:op/meta`. A `:camera3d/set-v5` camera is required (§4.1); its supplied matrices use the same v2 handedness, depth range and column-major convention. It inherits model transform, clip, lights and explicit depth-test/write state. Unlike legacy `:draw3d/mesh`, PBR lighting is selected by this material, not by the legacy `:state/lighting-enable` switch. Legacy draws keep their exact behavior when interleaved. The triangle draw map above is an op example, not a complete camera-bearing frame.

All numeric geometry must be finite; singular model/instance matrices reject. Positions, triangle indices and normals are required; mesh attribute counts must agree. UV0 is required for any UV0 map, otherwise defaults to `[0 0]`; vertex color defaults to opaque white. `:tangents` are four-vectors with handedness `+1` or `-1`, required when using a normal map; absent unused tangents pack `[1 0 0 1]`. There is no hidden tangent generator. Optional `:uvs1` is required for a lightmap. Optional `:joints` / `:weights` are four entries per vertex, with nonnegative finite weights summing to one within `1e-6`, at least one nonzero, and in-range joint indices. The renderer does not renormalize malformed weights silently. The canonical asset path supplies normalized weights. Morph target vector order and the draw's weight vector order agree and have length 0–4; targets contain dense deltas matching vertex count. Skin/morph buffers are not installed as mutable scene objects.

New mesh packing adds a 16-byte tangent to r4's 48-byte vertex, giving a **64-byte vertex** (position/UV0/normal/color at old offsets, tangent at 48). Optional UV1 and deformation data use read-only storage indexed by vertex index; legacy vertex/index layouts stay unchanged. V5 uses `vertex_offset=0` and whole-mesh vertex indexing initially, avoiding ambiguous auxiliary indexing under base-vertex draws.

### 5.2 Materials, linear HDR, IBL, GI & shadows

Material r1 defaults: base-color white, metallic `0`, roughness `1`, emissive linear `[0 0 0]`, normal scale `1`, occlusion strength `1`, alpha mode `:opaque`, cutoff `0.5`. Scalar metallic/roughness/occlusion and cutoff are `[0,1]`. Base color remains sRGB RGB + linear alpha. Emissive-linear is explicitly linear nonnegative radiance, permitted above one. Map fields are `:base-color/map`, `:metallic-roughness/map`, `:normal/map`, `:emissive/map`, `:occlusion/map`. These are immutable realized texture-source descriptions, not shader functions.

Base/emissive map RGB is decoded from sRGB; base alpha is linear. Metallic-roughness G=roughness/B=metallic, occlusion R, and normal XYZ are linear data. Map factors multiply the declared factors. A normal sample maps RGB to `2*x-1`, scales XY, normalizes, and transforms through the authored tangent basis. Factors/colors are decoded before material multiplication. Mip generation for new color maps averages **linear** RGB then encodes sRGB; data maps average their linear channels. This is a new explicit map profile, not a change to v4's mip policy. Imported prefiltered IBL mips are consumed as supplied, never replaced by generic downsampling.

For 8-bit color-map mips add pipeline kind **11=SRGB_LINEAR_DOWNSAMPLE** (`:srgb-linear-downsample-r1`). It uses `textureLoad` on four individual parent-mip texels at `2*dst + [0,0]/[1,0]/[0,1]/[1,1]`, clamping integer coordinates to parent bounds; decode each RGB with `srgbToLinear`, average the four in linear space, encode with `linearToSrgb`, and write to the RGBA8_UNORM child view. Alpha averages linearly. Mip extents follow r4's halving rule. Hardware bilinear sampling on RGBA8_UNORM cannot implement this rule because it averages stored sRGB values before the shader; legacy kind 6 stays unchanged for legacy/data-map downsampling. Each kind-11 pass retains r4's disjoint-mip view rule.

Proposed BRDF r1: energy-conserving Lambert diffuse plus GGX microfacet specular, Schlick Fresnel, Smith GGX masking, dielectric `F0=0.04`, `F0=mix(0.04, baseLinear, metallic)`, perceptual roughness `r`, `alpha=max(r*r, 0.0025)`. Diffuse is multiplied by `(1-metallic)*(1-F)`; radiance terms are evaluated in linear HDR. Specular response is zero when N·L or N·V is nonpositive. Exact equation ordering, denominator guards and all numerical constants must be pinned in the r1 equation fixtures at v5-2; this paragraph is not yet a frozen shader specification. No clearcoat, anisotropy or transmission.

With single-sample PBR plus normal maps and bloom, v5-2 must specify normal-variance roughness clamping and a high-frequency specular stability fixture. Pin its variance estimator/clamp in the owning r1 shader corpus; until that is closed, authoring guidance is perceptual roughness `r >= 0.1` for high-frequency normal-mapped surfaces. This mitigation does not imply MSAA or temporal AA support.

`:draw3d/mesh-v5` is allowed on explicit `:rgba16f`, `:rgba32f` and `:depth` targets; `:rgba8` and the default swapchain reject. Color output uses linear HDR and a final tone-map pass. Depth targets select **DEFORM_DEPTH** (kind 10), applying the same morph/skin/instance order. For `:alpha/mode :mask`, bind base-color factor/map and UV0 (neutral white map if omitted), multiply their linear alpha with vertex/instance alpha, and discard when the result is `< :alpha/cutoff`; the depth-only fragment stage has no color output. Opaque mode ignores coverage alpha. **Blend mode rejects** on a depth target, regardless of depth-write state, rather than silently casting opaque shadows. Depth-test/write flags remain explicit. No global change to v1's sRGB-space blending. Overlay UI is drawn after tone mapping with its legacy semantics.

```clojure
;; Resource-cache keys below are illustrative already-realized asset names.
;; This declaration consumes supplied bake products; it does not bake them.
{:op/kind :resource/define :resource/id :studio :resource/kind :environment
 :diffuse-sh9/source :asset/studio-sh9-linear-r1
 :specular-atlas/source :asset/studio-prefiltered-atlas-r1
 :brdf-lut/source :asset/ggx-split-sum-r1
 :environment/layout :latlong-roughness-atlas-r1
 :atlas/width 1024 :atlas/height 516
 :atlas/slices [{:rect [2 2 1020 254] :padding 2 :roughness 0.0}
                {:rect [2 260 1020 254] :padding 2 :roughness 1.0}]
 :atlas/coordinates :latlong-y-up-r1
 :intensity 1.0}
```

Environment r1 uses SH9 diffuse irradiance and a 2D atlas of lat-long prefiltered specular slices; r4 has only 2D views, so cube/array/3D textures are not presumed. The **environment declaration** carries `:atlas/width`, `:atlas/height`, `:atlas/slices` and `:atlas/coordinates`; these are Jolt/kernel parameters, not hidden additions to r4's texture descriptor. Each slice has an interior integer `:rect [x y w h]`, nonnegative `:padding` and finite `[0,1]` roughness. Validate against the realized texture extent: padded rectangles are in bounds and disjoint; roughness values increase strictly and cover endpoints 0 and 1. Interpolate adjacent slices explicitly, sampling texel centers within each interior plus its declared padding. `:latlong-y-up-r1` fixes Y as up, longitude zero at +Z, increasing toward +X, and latitude top-to-bottom from +Y to -Y; v5-2 freezes the seam/pole sampling equations, SH basis/normalization and LUT axes. All handlers use identical supplied tables. No on-device convolution. The IBL diffuse contribution and baked lightmap are alternatives per draw: a lightmap replaces SH diffuse; specular IBL remains. Legacy ambient lights are excluded from PBR indirect accumulation to avoid double counting; explicit directional/point lights retain r4 order/sign/attenuation conventions.

`:lightmap/source` supplies a linear irradiance texture sampled with UV1; multiply by diffuse reflectance/π, with no second SH/ambient diffuse term. Baked products are acquired through ordinary asset IO and admitted as frozen input data. Asset production/import tooling is outside this plan.

`:shadow/source` is `{:target/id :sun-depth :world-to-shadow matrix16 :bias 0.001 :filter :pcf-2x2-r1}`. Render the map using ordinary depth target push/draw/pop; v5 deformation is allowed in the depth pipeline. Matrix is explicit column-major and maps world positions to homogeneous light clip coordinates with v2 NDC depth. Shader compares projected depth minus the explicit nonnegative bias against four clamped neighboring depth texels, averages the four visibility bits, and applies it to the **first directional light only**. Outside the light frustum is lit. This bounded convention avoids inventing stable light IDs or a cascade system. No hardware comparison sampler is required. The kernel must pin texel-center and edge rules in v5-2.

### 5.3 Animation, skin palettes, morphs & instances

Animation is a pure producer function, not a GPU host service or terminal scene evaluator. Inputs are admitted clip bytes, explicit integer `:time/tick`, explicit rate, skeleton hierarchy, inverse-bind matrices and explicit blend weights. Clock/vsync observations arrive as stream events; sampling never queries a clock. Output is a new palette plus new instance/morph data. The frame vocabulary carries **sampled results**, so import formats and animator state machines need not become graphics ops.

Strict proposed sampler profile `:animation/fixed-r1` uses integer ticks and **pinned binary64 non-FMA arithmetic**, with no Q16.16/Q2.30 quantization. “Fixed” names the fixed operation recipe, not fixed-point storage. Keyframes are finite binary64 translation/scale/XYZW quaternion values; STEP or linear translation/scale and shortest-path normalized linear quaternion interpolation (nlerp) are supported. Exact integer tick differences convert with RNE before computing interpolation fraction; each component lerps as `a + t*(b-a)` with separately rounded subtraction, multiplication and addition. Dot/norm sums fold XYZW left, flip the next quaternion only when the dot is negative (zero keeps original key sign), then normalize by correctly rounded binary64 sqrt/division. TRS composition and parent-before-child hierarchy evaluation use §4.1's pinned matrix expression trees; no FMA, reassociation, slerp/transcendentals or cubic curves. Reject cyclic hierarchies, zero-length quaternion results and nonfinite intermediates/results. V5-3 freezes quaternion-to-matrix expressions and the complete sampler corpus, including long hierarchies and coordinates above 32767, before calling A preserved; until then **Open**, and supplied frozen palettes are the exact-byte path. An unpinned host-float sampler is an explicitly weaker upstream profile; it must not claim A by borrowing r4's f32 writer.

Palette matrices are column-major mesh-local joint transforms:

`P[j] = inverse(meshWorld) * jointWorld[j] * inverseBind[j]`.

The outer draw model is applied once after skinning. Each palette entry contains position matrix plus an explicit inverse-transpose normal matrix; no GPU inversion is hidden in the ABI. First v5 profile requires rigid joints with positive uniform scale and rejects singular transforms; nonuniform joint scale/dual-quaternion skinning are deferred. Morph position/normal/tangent deltas accumulate in authored target order before skinning; four joint influences then accumulate in slot order, normals/tangents renormalize, then the instance and outer model transforms apply. All shader variants, including shadow depth, use this order.

The `:skin-palette` rigidity predicate is explicit: for each position matrix P, require affine last row `[0 0 0 1]` within absolute `1.0e-6`. Let c0,c1,c2 be its upper-left basis columns, `dot(a,b)=((ax*bx+ay*by)+az*bz)`, `s2=((dot(c0,c0)+dot(c1,c1))+dot(c2,c2))/3` and `tau=1.0e-6*max(1,s2)`, evaluated under strict binary64 rules. Require `s2 > 1.0e-12`, `abs(dot(ci,ci)-s2) <= tau` for all i, `abs(dot(ci,cj)) <= tau` for i≠j, positive 3×3 determinant, and acceptance by the strict 4×4 inverse threshold. Thus positive uniform scale is admitted; reflection, shear and nonuniform scale are rejected at this tolerance. Supplied normal matrices must match the strict inverse-transpose upper-left 3×3 with per-element error ≤`1.0e-6*max(1,abs(expected))`, zero translation/perspective and last element one within `1.0e-6`. Jolt validates this predicate, never Rust replay.

```clojure
{:op/kind :resource/define :resource/id :pose :resource/kind :skin-palette
 :palette/schema :position-normal-mat4-f32-le-r1
 :joint-count 1
 :position-matrices [[1 0 0 0  0 1 0 0  0 0 1 0  0 0 0 1]]
 :normal-matrices [[1 0 0 0  0 1 0 0  0 0 1 0  0 0 0 1]]}

{:op/kind :resource/define :resource/id :crowd :resource/kind :instances
 :instance/schema :model-normal-tint-palette-r1
 :records [{:model [1 0 0 0  0 1 0 0  0 0 1 0  0 0 0 1]
            :normal [1 0 0 0  0 1 0 0  0 0 1 0  0 0 0 1]
            :tint [1.0 1.0 1.0 1.0] :palette/base 0}]}
```

Example palette/instance declarations above are self-contained data; a skinned draw additionally needs a mesh with matching joint/weight arrays. Instance records use model(64 B), normal(64 B), tint(16 B), palette-base u32 plus three zero u32s(16 B), **160 B** total. Tint RGB is sRGB decoded for PBR, alpha linear. Position+normal palette entries are **128 B/joint**. Skin attributes use four u32 indices + four f32 weights (**32 B/vertex**) in a separate storage slice. Morph deltas use three padded vec4s (**48 B/vertex/target**); UV1 uses a padded vec4 (**16 B/vertex**). Missing optional resources bind fixed read-only neutral data with a zero count; bounds still validate.

Jolt packs immutable per-draw parameter blocks selecting palette/morph/instance slices. Instance count is the record count (one identity instance if omitted); `first_instance=0`, with explicit slice bases in the parameter block. Per-instance palette base must leave the mesh's entire joint range in bounds. No sparse per-instance material changes, palette pointers or shader-generated draw counts. Transparent instances are sorted upstream and their packed record order follows that sort.

### 5.4 Post chain as explicit sequential operations

New `:draw/post` selects a revisioned fixed kernel and reads inactive target/source views; it draws a full-screen triangle to the current target. It ignores model/camera/depth state, uses full active-target viewport, respects resolved scissor/clip, and disables depth test/write without changing subsequent authored state. It writes replacement color (no source-over). A post draw on a target with depth must bind a compatible disabled-depth pipeline as r4 §6.1 requires.

```clojure
;; Complete frame skeleton; actual geometry can be inserted inside :hdr.
[{:op/kind :target/push :target/id :hdr
  :target/width 1280 :target/height 720 :target/format :rgba16f
  :target/clear [0.0 0.0 0.0 1.0]}
 {:op/kind :target/pop}
 {:op/kind :target/push :target/id :bright
  :target/width 640 :target/height 360 :target/format :rgba16f}
 {:op/kind :draw/post :post/kernel :bloom-extract-r1
  :post/inputs {:color :hdr} :post/params {:threshold 1.0}}
 {:op/kind :target/pop}
 {:op/kind :target/push :target/id :blur-x
  :target/width 640 :target/height 360 :target/format :rgba16f}
 {:op/kind :draw/post :post/kernel :blur5-x-r1
  :post/inputs {:color :bright} :post/params {}}
 {:op/kind :target/pop}
 {:op/kind :target/push :target/id :blur-y
  :target/width 640 :target/height 360 :target/format :rgba16f}
 {:op/kind :draw/post :post/kernel :blur5-y-r1
  :post/inputs {:color :blur-x} :post/params {}}
 {:op/kind :target/pop}
 {:op/kind :draw/post :post/kernel :tonemap-reinhard-bloom-r1
  :post/inputs {:color :hdr :bloom :blur-y}
  :post/params {:exposure 1.0 :bloom-strength 0.08}}]
```

Kernel r1 choices: extract per channel `max(c-threshold,0)`; blur at integer texel offsets `[-2 -1 0 1 2]` with weights `[1 4 6 4 1]/16`, clamp at edges; tone-map `x=max(0,exposure*(color+bloomStrength*bloom))`, `y=x/(1+x)`, then standard sRGB transfer to r4's non-sRGB UNORM presentation view, alpha one. Exposure is a positive finite **linear multiplier**, avoiding an implicit `exp2` CPU dependency. Tone-map without bloom has an explicit `:tonemap-reinhard-r1` kernel and one input. No “ACES” label without an actual specified transform. Non-tone-map kernels require linear HDR destinations; tone-map kernels require the default presentation target. Inputs use normalized target coordinates with the r4 image orientation; v5-4 pins resampling-center equations and numeric fixtures. Every active source/destination overlap rejects, including under aliases.

This explicit chain uses v4 targets and r4 load/store segments. It neither persists HDR targets across frames nor introduces an optimizer that reorders passes. Every `:target/push` uses a **unique logical `:target/id` within the frame**, retaining `lowering.cljc:393`'s same-ID rejection. “A/B ping-pong” means physical pool reuse after the prior logical target's last consuming segment, using fresh logical IDs, or nested stack resumption (`push A -> push B -> pop B` resumes A); it does not permit pushing A twice. Distinct live logical targets retain distinct allocations while needed. Sampling the active attachment remains invalid.

### 5.5 Compute and analytic particles

New `:compute/dispatch` emits a standalone compute segment. Only if prior draws/explicit clears have materialized the current render segment does Jolt close it and later resume the prior target with color/depth LOAD and complete rebindings. If no draw/clear exists yet, no empty render segment is opened/closed: retain pending initial color/depth CLEAR (and any other pending load/store actions) for the first actual render segment after compute. Camera, transforms and clips remain authored state; dispatch itself uses none of them. Compute passes cannot nest or overlap render passes.

```clojure
{:op/kind :resource/define :resource/id :particle-instances
 :resource/kind :storage :storage/schema :model-normal-tint-palette-r1
 :storage/count 1024 :storage/access :read-write
 :storage/lifetime :frame :storage/init :zero}

{:op/kind :compute/dispatch :compute/kernel :particles-analytic-r1
 :compute/groups [16 1 1]
 :compute/inputs {}
 :compute/outputs {:instances :particle-instances}
 :compute/params {:count 1024 :seed 7 :time/tick 120 :time/rate 60
                  :camera-right [1.0 0.0 0.0]
                  :camera-up [0.0 1.0 0.0]
                  :origin [0.0 0.0 0.0] :gravity [0.0 -9.8 0.0]}}
```

The particle kernel has fixed workgroup size `[64 1 1]`; invocation `i<count` writes exactly record i, with padded invocations doing nothing. A subsequent `:draw3d/mesh-v5` may use `:instances/source :particle-instances` if the schema/count matches. A new `:state/blend-v5` op with `:mode :source-over` or `:additive` affects only v5 blended meshes; frame default is source-over. Additive uses color `{SrcAlpha, One}`, alpha `{One, OneMinusSrcAlpha}`. Particle mode may use additive composition; source-over particles require an explicitly authored order and are not GPU-sorted.

Kernel r1 derives initial velocity/color/lifetime from a pinned u32 seed hash and particle index, evaluates bounded-age ballistic position from integer tick, and builds billboards from explicit camera axes; no hidden emitter clock, random source or previous-frame storage. Exact hash constants/range mapping/age rules are **Open until v5-6**; the implementation cannot substitute host randomness. CPU analytic expansion from the same inputs is a pure alternative profile. Count, lifetime and dispatch product are bounded; output is frame-local and never feeds gameplay. There are no float/integer atomics, cross-workgroup reductions, indirect dispatch/draw, storage textures, arbitrary WGSL or persistent GPU simulations in v5.

For all admitted kernels, every output byte read later is initialized this frame (zero initialization plus defined record writes), and each computed output element has one writer. `:storage/init :zero` selects the **CLEAR_BUFFER cmd v2 opcode** (§7.3): Jolt allocates outputs with STORAGE | COPY_DST usage and emits a GPU clear of the declared output range before its producer, outside any pass, every frame including pooled buffers. There is no per-frame CPU zero-byte upload or additional FFI symbol. Consuming draws have `instance_count <= count`; padded invocations do nothing and their nonexistent/unused records are never consumed. Jolt validates kernel count/schema/output capacity and clear emission, not replay inspection of opaque uniforms.

Each `:storage` resource has at most **one producing compute segment per frame**, and no producer/clear may occur after any read of that resource; subsequent segments are read-only consumers. Jolt rejects repeated producers/write-after-read, and Phase 2 enforces the corresponding encoded buffer access order. Compute RW outputs occupy separate `wgpu::Buffer` allocations from inputs and from other binding entries in the same segment; disjoint arena slices do not make RW aliasing legal. Ordinary pass boundaries and WebGPU ordering handle inter-pass resource transitions. This is a restricted compute capability, not a general GPGPU API.

### 5.6 Sorting and LOD stay upstream

Opaque/masked PBR draws use blending disabled; `:alpha/mode :mask` discards below cutoff. Blended PBR uses straight-alpha source-over or the explicit additive state; producer sets depth-test true and depth-write false for ordinary transparency. The inherited depth flags remain independent as in r4; the renderer never secretly toggles them based on alpha mode. Opaque material forces coverage alpha one. No change to legacy depth/blend semantics.

Stable sorting is a pure producer utility over explicit integer camera-depth keys (farthest first) with original draw/instance index as the tie-breaker. Sorting must occur before frame publication; metadata is not a sorting control. LOD chooses the highest-detail threshold passed by an explicit integer projected-size key; equality uses a pinned `>=` test and authored vector order breaks equal thresholds. No runtime LOD op is needed: the result is an ordinary selected `:mesh/source`. Float projection to a key needs its own exact arithmetic profile or a declared weaker upstream guarantee. No hidden history/hysteresis; if later desired, previous choice must be explicit input.

## 6. Effects, Ownership & Publication

| Work | Location / classification | Published data |
|---|---|---|
| Asset acquisition, timing, capability facts | World IO via existing composed streams/handler bootstrap | Frozen bytes and ordinary events; no native resource in a frame |
| Clip sampling, hierarchy evaluation, sorting/LOD, validation, packing, shader-template generation | Pure synchronous Jolt/portable code on admitted values (Test 2) | New complete frame / resource descriptions; no effect merely for matrix work |
| GPU buffer/texture/pipeline creation, uploads | Existing r4 `:wgpu/create-*`, `:wgpu/write-*` | Descriptor/cfg/upload **bytes**, not native objects or an unencoded descriptor map |
| Render + compute execution + presentation | One existing `:wgpu/submit-frame` per admitted frame | One frozen cmd buffer containing ordered render/compute segments |
| Device/surface state, submit failure, scheduling acknowledgment | Existing r4 `:wgpu/*` events | Correlated `:req/id`, epochs, terminal submission/generation provenance |

The following is a **schema illustration**, with symbols denoting already-packed frozen byte values, not literal EDN asset handles:

```clojure
{:effect :wgpu/write-buffer :req/id 104 :device-epoch 3
 :res/id 27 :offset 0 :data-bytes frozen-palette-bytes}

{:effect :wgpu/submit-frame :req/id 109 :device-epoch 3
 :submission-id 8 :generation-id "generation-a" :cmd-bytes frozen-frame-bytes}
```

No `:wgpu/dispatch` side channel is added. Compute submission errors follow the submit's r4 scoped error rules; C return zero is admission, not `:wgpu/frame-presented`. Presentation still means queue submission + presentation scheduling, not GPU completion or scanout.

Freezing responsibilities, in order:

1. The asset producer owns fresh decoded arrays until it publishes a description/frame or hands it to a seam/content handle. That first publication freezes all nested base geometry, keys, inverse binds and source bytes transitively. A sampler reading them has no mutation right.
2. The sampler owns its **new** output palette/morph/instance storage until it returns fresh storage to its caller (ownership transfer). The owner that appends the frame freezes the entire palette/instance tree **at append**, not at the eventual GPU upload. Retaining a reference confers no right to rewrite next tick's pose.
3. The renderer reads frozen samples, packs into new owned uniform/storage/upload/cmd buffers, prevalidates all writes, then publishes effects. That publication freezes them for renderer, handler, cache and every observer. Stream implementations need not copy. A blocked append must retain exactly the same pending effect under r4's retry discipline; do not overwrite its nested buffers while waiting.
4. The handler copies into handler-owned `ffi/alloc` memory, never exposes a moving Chez bytevector to Rust, frees in `finally`, and emits fresh copied-out facts. Its private FFI copy is not a license to mutate the published source. Same four collect-safe blocking entries and single step owner as r4 remain.
5. GPU storage is an external resource named by logical ID. GPU writes change that external resource under the submitted effect, **not** the frozen CPU upload value. Retained recovery bytes stay read-only. Frame-local compute output is regenerated after device loss, not reconstructed from an unrecorded device buffer.

GPU arenas can be reused as external resources under r4's same-queue ordering, but CPU packing destinations are always fresh. Within one submission all CPU-authored draw palettes, parameters and instance slices are immutable disjoint snapshots; upload once before submission, never overwrite one slice for two draws. A compute-produced instance slice has one explicit producing segment and remains read-only in subsequent consuming segments. Dynamic offsets and zero-filled alignment padding follow enabled-device limits, not assumed 256-byte/16-byte constants. Resource lifetime follows last use, epoch and r4 retirement rules, never `frame-presented` mistaken for completion.

## 7. Native Implementation Interface: Layout=2 Proposal

### 7.1 Symbols, compatibility and policy ownership

**Proposed production symbol count remains eighteen.** No new `InstancedDraw`, `SkinPush`, compute-dispatch function or bind-group allocation symbol is necessary. `jolt_wgpu_create_pipeline` already takes length-delimited cfg bytes; `jolt_wgpu_submit_frame` already takes length-delimited cmd bytes. Extend their **versioned data**, and keep dispatch coarse-grained. Rust creates bind groups/pipelines and replays validated records mechanically; Jolt chooses kernels, layouts, source text, passes, workgroups and all rendering policy.

| Existing symbol / mechanism | Layout=2 change |
|---|---|
| `jolt_wgpu_layout_version` | Returns exactly 2 for this artifact; v5 handler gate expects 2; no weakening of r4's gate |
| `jolt_wgpu_create_pipeline` | cfg v2 includes shader source, entry names, explicit binding schema, new pipeline kinds/fixed state |
| `jolt_wgpu_submit_frame` | cmd v2 includes compute begin/end, generic binding records, direct dispatch and GPU CLEAR_BUFFER |
| `jolt_wgpu_create_buffer` / `write_buffer` | Same signatures and usage bits; existing STORAGE bit supports read-only and read-write bind layouts; RW is a binding property, not a new usage bit |
| `create_texture`, `create_texture_view`, `create_sampler` | Same signatures; v2 descriptors keep existing field order/size, version word 2; 2D, single sample only; existing formats/aspects |
| `query_capabilities` | v2 blob extends enabled-device facts (§7.4) |
| `poll`, context/surface lifecycle, errors | Existing signatures, event kinds/sizes and no-context diagnostics; ordinary scoped compute errors share submit correlation |
| Export allowlists + iOS static registration | Still exactly eighteen production symbols, nineteen only with `test-readback`; rebuild/check all four platforms |

R4 says WGSL lives in Jolt, yet its 16-byte cfg carries no shader text/source ID and the eighteen symbols contain no shader-upload function. **Ungrounded in r4: source delivery to Rust.** Layout=2 explicitly proposes a cfg tail for UTF-8 source and entry names. This is not a silent repair of layout=1; W0/W1 must establish the legacy path independently. For v5, sources are generated from a finite kernel registry in portable code, included in goldens/cache keys, and admitted as backend shader-description data under this graphics effect protocol; no host closure or yin continuation becomes executable shader input. Arbitrary user source is out of scope and requires a separate custody/security decision.

### 7.2 cfg v2 and packed resource payloads

Wire conventions are exactly r4 §5: **little-endian, one-byte aligned, tightly packed**, explicit offset decoders, checked lengths/products, zero reserved bytes; never cast a blob to an aligned C/Rust struct. GPU payload alignment is separate.

Proposed cfg v2 starts with this **48-byte** fixed header:

| Offset | Type | Meaning |
|---|---|---|
| 0 | u32 | version=2 |
| 4 | u32 | kind: legacy 0–6; 7=PBR, 8=POST, 9=COMPUTE, 10=DEFORM_DEPTH, 11=SRGB_LINEAR_DOWNSAMPLE |
| 8–11 | 4×u8 | color_format, depth_attachment, depth_state, texture_sample_kind (legacy meaning for kinds 0–6; offset 11 must be 0 for kinds 7–11) |
| 12 | u32 | sample_count=1; other counts unsupported in v5 |
| 16 | u8 | blend: 0=legacy source-over, 1=disabled/replacement, 2=additive |
| 17 | u8 | alpha: 0=legacy, 1=opaque, 2=mask, 3=blend |
| 18 | u16 | vertex_profile: 0=legacy48, 1=PBR64, 2=generated-fullscreen, 3=none/compute |
| 20 | u32 | binding_count |
| 24 | u32 | source_len (UTF-8 byte count) |
| 28/30/32 | 3×u16 | vertex/fragment/compute entry-name byte lengths |
| 34 | u16 | reserved=0 |
| 36 | u32 | kernel_revision (1 for new r1 templates) |
| 40 | u64 | reserved=0 |

Tail order: `binding_count × 20 B` binding records, source bytes, then vertex/fragment/compute entry bytes in that order, with no padding/NUL. Each binding record is `group:u8, binding:u8, visibility:u8, type:u8, flags:u32, min_size:u64, format:u16, reserved:u16`. Visibility bits: vertex=1, fragment=2, compute=4. Types: 0=uniform, 1=read-only storage, 2=read-write storage, 3=filterable color texture, 4=depth texture, 5=filtering sampler, 6=non-filtering sampler. Flags bit0=dynamic buffer offset, others zero. Format is zero unless the selected type/profile requires a format constraint; exact allowed combinations freeze with fixtures. Bindings are sorted by `(group,binding)`, duplicates reject. Non-buffer min_size and flags must be zero; RW storage is compute-only in v5. No storage texture type.

Compute cfg requires color/depth absent (`255`, `0`, depth_state=0), sample kind=0, blend disabled, alpha=0, vertex profile=3, empty vertex/fragment entries, nonempty compute entry. Render cfg has no compute entry. For every new kind 7–11, `texture_sample_kind` at offset 11 is **zero**; each binding record independently describes its color/depth sample type, permitting mixed PBR map/shadow bindings. Kind 11 uses generated-fullscreen vertices, RGBA8_UNORM replacement output and its source-mip texture binding. Legacy kinds encoded under v2 still have their legacy fixed states and vertex layouts. All source/schema combinations must match the revisioned portable template corpus; unknown kernel/kind or undeclared source is rejected before execution. Cache key includes the complete cfg/source, resolved surface format, capability profile and epoch, not just `kind`.

For new render templates, proposed group allocation is group 0 matrices + draw/material parameters, group 1 sampled maps/samplers, group 2 geometry/palette/morph/instance/UV1 read-only storage, group 3 lights/environment coefficients. Template variants omit unused bindings to fit actual enabled limits; a requested unsupported combination refuses. V5-1 freezes **only the layout=2 container grammar, two-phase decoder validation, strict CPU derivation and minimal probe shader corpus**. Per-domain binding numbers/parameter offsets, `-r1` WGSL and complete `cfg_bytes` goldens freeze with their kernels in v5-2 (PBR/IBL/GI/shadows/color mips/alpha variants), v5-3 (deformation), v5-4 (post), and v5-6 (particles/compute). Do not freeze unprovided domain shader bytes in v5-1; later domain variants must not mutate already-frozen variants implicitly. The immutable matrix slice remains exactly 192 B and obeys r4's dynamic uniform alignment. Palette, instance and auxiliary sizes are specified in §5.3 and get their own aligned storage ranges; no reinterpretation of a legacy light segment.

### 7.3 cmd v2: ordered render and compute segments

Keep the **12-byte** header `u32 version=2, u64 req_id`. Retain r4 opcodes `0x0001`–`0x000C` with the same field sizes/meanings. Existing `DRAW` / `DRAW_INDEXED` already carry `instance_count`; use them. All new v5 template bindings use the following generic record; legacy templates can continue using the existing specialized bind records.

| Opcode | Record | Total bytes | Fields |
|---|---|---|---|
| `0x0010` | BEGIN_COMPUTE | 2 | none |
| `0x0011` | END_COMPUTE | 2 | none |
| `0x0012` | BIND_GROUP_DATA | `8 + 32*n` | group:u8, reserved:u8=0, entry_count:u32, then entries |
| `0x0013` | DISPATCH | 14 | x:u32, y:u32, z:u32 workgroup counts |
| `0x0014` | CLEAR_BUFFER | 26 | res_id:u64, offset:u64, size:u64; explicit nonzero byte range |

Each 32-byte entry: `binding:u8, kind:u8, reserved:u16=0, res_id:u64, offset:u64, size:u64, dynamic_offset:u32`. Kinds mirror cfg types 0–6. **BIND_GROUP_DATA buffer validity (Phase 2, -7):** `offset` **and** `dynamic_offset` must each individually be multiples of the kind's enabled alignment (kind 0: `min_uniform_buffer_offset_alignment`; kinds 1/2: `min_storage_buffer_offset_alignment`). An aligned sum of two misaligned values is invalid. `dynamic_offset=0` is mandatory when cfg flags bit 0 is unset. Require positive `size`, `cfg.min_size <= size <= max_uniform_buffer_binding_size` (kind 0) or `max_storage_buffer_binding_size` (kinds 1/2), and checked `offset + size <= buffer.size` **and** `offset + dynamic_offset + size <= buffer.size`. These binding-entry contract defects return `-7`. Texture entries name a **view**, sampler entries a sampler; offset/size/dynamic_offset are zero for both. Group entries are strictly binding-sorted, complete for the template, with no extra bindings. Texture and sampler are separate entries. Group selection is not a native resource ID; Rust may cache derived bind groups under bounded cache budgets without exporting handles.

`BIND_PIPELINE` is legal within either segment kind, with a matching pipeline, and must precede `BIND_GROUP_DATA` (`-7` otherwise). Legacy opcodes `0x0008`–`0x000A` (`BIND_UNIFORMS`, `BIND_TEXTURE`, `BIND_LIGHTS`) reject with `-7` inside compute segments or under new kind 7–11 pipelines; those pipelines bind exclusively through `BIND_GROUP_DATA`. Viewport/scissor/vertex/index/draw records are render-only; DISPATCH is compute-only. CLEAR_BUFFER is legal **outside both render and compute passes**, requires COPY_DST usage and 4-byte-aligned offset/size, and clears only its in-bounds declared range; no implicit clear-to-end sentinel. Every segment begins with fresh binding state. No nested passes, no implicit carry-over bind groups, no raw barriers. On compute insertion or target/camera/clear changes Jolt applies r4's independent color/depth load/store semantics, preserving pending initial CLEAR when there was no materialized render segment (§5.5). All GPU commands still go through one submission effect.

**Validation ownership:** Jolt `validate-frame!` owns authored semantics: finite vertex values, triangle index values/ranges, joint indices versus palette count, rigidity, CPU instance `:palette/base` bounds, mesh admission metadata, kernel count/schema/capacity, `:storage/init :zero` CLEAR_BUFFER emission, and one-producer/no-write-after-read per logical storage resource. Static asset contents are checked once at admission; frame checks use immutable metadata. For GPU-produced instance records, Jolt admits only audited kernels whose declared output schema proves safe values (particles use palette-base zero and unskinned meshes); replay cannot inspect same-submission GPU results or opaque uniforms to prove them. No CPU zero-upload obligation remains (§5.5).

Rust `replay.rs` validates **only encoded facts** from cfg/cmd and Context registries; it does not inspect triangle/joint/instance values or infer kernel counts hidden in buffers. Its two-phase validation extends r4 §5.6, **before any command submission**:

1. Structural: walk the entire cmd/cfg, checked arithmetic and full-buffer consumption, lengths/UTF-8/enums/reserved fields, safe-integer ID domain and sentinels only where r4 allows, balanced disjoint pass grammar, valid fixed count domains, no truncated generic entry. Unknown/truncated records return `-7`; no partial submit even when the bad record is last.
2. Semantic: current-epoch resource existence (`-2` for in-domain unknown/stale); kind/usage/byte-range/alignment and cfg-schema compatibility (`-7`), including the binding-entry rules above, whole-buffer RW exclusivity, encoded producer/read ordering and CLEAR_BUFFER bounds. Validate complete groups against cfg and byte capacities via checked stride arithmetic: nonindexed vertices `vertex_offset_bytes + (first_vertex + vertex_count)*vertex_stride <= buffer.size`; indices `index_offset_bytes + (first_index + index_count)*index_element_size <= buffer.size`; instance bindings accommodate `instance_count*160` bytes. Indexed vertex values/max joint indices/palette bases remain Jolt's responsibility; v5's `vertex_offset=0` remains enforced from cmd. Well-formed pipeline/dispatch requests exceeding enabled-device capabilities/limits (binding counts, workgroup dimensions/invocations/storage, format/features) return **`-8` / `:wgpu/unsupported`**, never silent substitution; structural/schema/bounds violations return `-7`. The specific BIND_GROUP_DATA entry validity checks, including its size ceiling, retain `-7` as specified above. Draw/dispatch **each** validates a snapshot of its bindings.

Texture hazards compare underlying texture subresources **mip range × aspect**, as r4 requires, not resource ID equality. A view alias cannot evade read/write overlap rejection; disjoint mip downsampling stays legal. **Whole-buffer RW exclusivity is mandatory in Phase 2 (-7):** within a compute segment, any underlying buffer bound kind 2 may appear in **no other binding entry anywhere in that segment**, even in disjoint byte ranges, another group or a later dispatch. Rebinding the same logical group entry is not another entry; distinct entries or input/output roles sharing that buffer reject. Jolt must allocate compute RW outputs separately from compute-input arenas. Across the frame, record each encoded buffer's reads, CLEAR_BUFFER and producing compute segment: at most one producer, clears only before that producer, no clear/producer after a read, and only read-only consumers after production. Jolt also checks the logical `:storage` resource rule, including aliases in its allocation plan. Across sequential passes a compute-written buffer may become vertex-read storage. No dispatch output controls later CPU validation, draw count or dispatch size.

Operation-scoped GPU validation resolves before the submit success fact; unscoped diagnostics do not retroactively reject an acknowledgment. `poll` retains whole-record non-destructive capacity retries and its non-evictable device-loss slot. No new outcome can advance terminal presented truth twice.

### 7.4 Enabled-device capability additions

Proposed v2 capabilities retain r4's five format rows and five scalar limits. Serialize: `u32 version=2`, `u64 enabled_features`, five u8 format rows, the same five u32 limits in r4 order, then `u64 renderer_feature_mask`, `u32 extension_word_count`, then that many u32 extension words. Proposed extension word order:

```clojure
[:max_buffer_size_lo :max_buffer_size_hi
 :max_uniform_buffer_binding_size
 :max_storage_buffers_per_shader_stage :max_uniform_buffers_per_shader_stage
 :max_sampled_textures_per_shader_stage :max_samplers_per_shader_stage
 :max_bindings_per_bind_group :max_dynamic_uniform_buffers_per_pipeline_layout
 :max_dynamic_storage_buffers_per_pipeline_layout
 :max_vertex_attributes :max_vertex_buffer_array_stride
 :max_compute_workgroup_storage_size :max_compute_invocations_per_workgroup
 :max_compute_workgroup_size_x :max_compute_workgroup_size_y
 :max_compute_workgroup_size_z :max_compute_workgroups_per_dimension]
```

For the proposed 18 words the blob is **121 B** (`37 + 8 + 4 + 72`); mismatch/unknown version refuses, not prefix guessing. `max_buffer_size` is decoded as `[lo hi]` where needed; actual allocated offsets/sizes remain within the r4 portable safe-integer domain. Feature masks likewise remain `[lo-u32 hi-u32]` in EDN. Renderer feature bits describe supported protocol/kernel profiles, distinct from native WebGPU feature bits: bit0=v5 PBR/maps, 1=IBL/baked GI, 2=vertex deformation/instancing, 3=post-r1, 4=bounded buffer compute, 5=directional PCF. Bits report the **enabled device plus handler implementation**, never adapter-only availability. Required-but-missing capability rejects with `:wgpu/unsupported`; a producer may publish a new explicit reduced frame in response.

No claims are made for sample counts >1, cube textures, storage textures, float atomics, indirect draws or timestamp queries. If those are later commissioned, descriptor/resolve/event changes need their own review. Current WebGPU limit names guide this proposal; v5-0 must verify their pinned-wgpu mappings and any stage-specific limits missing here before freezing layout=2.

## 8. Slice Plan After W0–W5

Every slice has an artifact and a falsifiable gate; mock-only checks prove causality/bytes, native checks prove GPU mechanisms. Implement shared `.cljc` validation/lowering/packing in place, preserving legacy consumers. This proposal creates no implementation files.

| Slice | Dependency / deliverable | Acceptance gate |
|---|---|---|
| **v5-0** | W5 + all P0; baseline ledger, capability/source-transport and native layout=2 spikes | Attach W0a/W0b/W1–W5 evidence, or slice cannot start implementation. Run pinned native probes on macOS/Linux/iOS/Android for vertex storage palette+instances, multiple map bindings, HDR post, RW compute→render storage, GPU clear, whole-buffer RW conflict rejection and late invalid-record rejection. Enabled caps must predict success/refusal. No layout=2 freeze; failed platform/profile stays unsupported |
| **v5-1** | v5-0; freeze ONLY layout=2 container grammar, two-phase decoder validation, strict CPU derivation and minimal probe shader corpus; mock + Rust + browser decoders | Shared container/probe goldens on JVM/Jolt/CLJS (Dart encoder if claiming support), including minimal probe WGSL/cfg, alignment padding, IDs and f32 edges; domain kernels/goldens are not frozen here. Strict CPU matrix/inverse/viewport corpus includes cancellation, signed zero, the pinned cofactor/left-fold expressions, `abs(det)<1e-6` refusal boundary and nonidentity transforms; full probe authored-frame bytes must agree, not only serializer input. Truncate at every byte; corrupt counts/lengths/enums/ranges; test separately misaligned offset/dynamic offset, disabled dynamic flag, binding-size rules, missing pipeline, forbidden legacy bindings, whole-buffer RW alias, CLEAR_BUFFER placement/bounds and limits; assert specified `-7`/`-2`/`-8` class and zero submits. Legacy layout=1 W1 goldens unchanged; exactly 18 production symbols; wrong-layout refuses. Container freezes only after all v5-0 native legs pass |
| **v5-2** | v5-1; PBR/maps, environment/lightmap, directional PCF, color-map mip and alpha/blend kernels + neutral resources | Freeze owning `-r1` WGSL, binding/parameter schemas and complete `cfg_bytes` goldens, including equations/SH/atlas/LUT/PCF, DEFORM_DEPTH mask and normal-variance roughness clamp. Mock checks completeness, no dropped lights and A→B→A order. Native: dielectric/metal roughness grid, normal/emissive maps, high-frequency specular stability fixture (HDR values; bloom integration at v5-7), supplied environment, lightmap replaces SH diffuse, masked occluder shadow and blend-on-depth rejection. Kind 11's 2×2 black/white color mip yields sRGB ≈0.735±1/255, not 0.5. Independent linear reference interior error ≤0.02 direct light, ≤0.05 named filtered IBL/PCF, excluding documented 1-pixel silhouettes. HDR >1 survives; bounds/invalid maps reject; legacy W4 green |
| **v5-3** | v5-2; binary64 sampler, skin/morph/instance storage and deformation shader variants | Freeze sampler operation corpus plus owning `-r1` WGSL/binding schemas/`cfg_bytes` goldens. Integer ticks/keys produce identical palette bytes on JVM/Jolt/CLJS, including loop endpoints, sign ties, 64-joint hierarchy, coordinates >32767, nonfinite refusal and rigidity tolerance boundaries. Two poses, distinct instances and four morphs retain immutable slices (mock/GPU). Object-space positions match independent CPU within 1e-4 on bounded fixtures; normals/shadow pose correct. Jolt joint/index/palette-base/count/weight failures precede effects; replay tests only encoded byte facts. No static asset-mesh re-upload or vertex traversal over 100 animated frames |
| **v5-4** | v5-2; explicit tonemap + bloom chain | Freeze owning `-r1` WGSL, binding/parameter schemas and `cfg_bytes` goldens including center/resampling rules. Mock records hdr→extract→X→Y→tone order, target sizes/loads/stores and active-source rejection. Native gray ramp matches Reinhard+sRGB within 2/255; HDR blur impulse within 0.002. Disable bloom changes only explicit chain. UI half-white-over-black stays 0.5±1/255; no unintended hardware sRGB conversion |
| **v5-5** | v5-3; producer sorting/LOD helpers and integration of v5-2's frozen alpha/blend variants | Equal integer keys preserve original-index ties; near-threshold LOD selects documented mesh, byte-identical across hosts. Mock preserves authored order/depth flags. Native transparent quads/masked cutouts match independent composition within 2/255; additive fixture checks factors. No new terminal sorting/LOD capability or shader freeze is attributed to these utilities; intersecting-mesh limitation documented |
| **v5-6** | v5-1 + v5-3 + v5-5; bounded compute and analytic particles | Freeze seed hash/age rules plus owning `-r1` WGSL/binding schemas/`cfg_bytes` goldens. CLEAR_BUFFER precedes `[16 1 1]` count1024 producer with no CPU zero upload; bounded outputs consumed later. Integer diagnostic readback exact; particle positions within 1e-4 on bounded fixtures, no universal compute equality claim. Mock covers leading-compute pending CLEAR, post-draw LOAD/rebind, same-buffer disjoint-range RW conflicts, repeated producer/write-after-read, products/limits and last-record invalidity with zero submits. No production readback export/effect |
| **v5-7** | v5-2–v5-6; integrated recovery, performance, lifecycle and review report | On all four active platforms: 10,000-frame soak, forced surface churn/device-loss injection, delayed/duplicate/stale acks, stream-full at every effect/outcome step; no double presentation/geometry, no ID reuse, bounded queues/cache/bytes. Re-mint all resources from frozen sources, regenerate compute outputs; freeze audit finds no post-publication writer. Meet §9 profile budgets or explicitly fail that platform/profile; no AAA claim inferred from a demo |

All pixel/position tolerances above are proposed initial gates for the **bounded fixture coordinates and pinned kernels**; v5-0 may show they cannot hold. A changed tolerance requires a reviewed fixture rationale, not silent widening until green. CPU reference equations must be independent of the shader generator; existing raster code is not the new reference by default. Source and ABI gates cannot be replaced by screenshots.

## 9. Performance Posture & Measured Relaxation Gates

No benchmark was run for this design. R4 W2's ≤2 ms steady-state encode gate is specifically macOS Jolt, with static uploads cached; W5 reports mobile interpreter packing with no threshold. It is not evidence that an animated PBR scene meets 60 Hz. New targets below are engineering proposals, not achieved numbers.

R4 `max-in-flight=1` counts submissions awaiting scheduling acknowledgment. Its `frame-presented` is **not GPU completion**. Multiple submissions can still be executing on the same queue after those acks. Same-queue buffer writes and refcounted retirement remain safe, but GPU latency/backlog and memory residency need measurements independent of pending-ack count. V5 retains 1; compute and every post pass stay inside one frame submission.

| Proposed profile | Reference workload (assets resident, no pipeline compile during timed window) | Proposed budget / limit |
|---|---|---|
| Desktop baseline | 1920×1080, 1000 v5 draws, 1M visible triangles via pre-admitted mesh assets, 32 animated actors ×64 joints, up to 10k instances, 4 direct lights + IBL, one 1024² shadow map, three half-resolution bloom intermediates | 60 Hz target: 16.67 ms interval, CPU encode p95 ≤2 ms, total CPU rendering including sample/pack/effect-copy p95 ≤4 ms, GPU p95 ≤10 ms. Uncompressed resident textures ≤1024 MiB total mip bytes, map dimension ≤4096; retained CPU recovery bytes ≤1024 MiB. Remaining interval is headroom, not guaranteed overlap |
| Mobile baseline | 1280×720, 250 draws, 250k triangles via pre-admitted mesh assets, 8×64-joint actors, up to 2k instances, 2 direct lights, same pipeline with 512² shadow | 30 Hz target: 33.33 ms, total CPU rendering p95 ≤8 ms, GPU p95 ≤20 ms. Uncompressed resident textures ≤192 MiB total mip bytes, map dimension ≤2048; retained CPU recovery bytes ≤256 MiB. Report encode separately; desktop ≤2 ms gate is not an interpreter-mode mobile claim |
| Optional desktop particle profile | Desktop baseline plus up to 65,536 analytic billboards | Same interval/CPU targets; GPU count/resolution must be reduced explicitly if failing, never by hidden handler policy |

These workloads define a commissioning corpus, not a maximum supported scene. Acceptance uses 6000 measured frames after 300 warm-up frames per named device; report p50/p95/p99, thermal state, resolution, present mode, skipped frames, bytes uploaded/copied, static cache entries/bytes, and frame latency. A high-end desktop result grants no mobile claim. GPU timing may come from **test/profiling instrumentation**; production timestamp-query ABI is not silently introduced. CPU encode timers/OS profiler facts are world observations recorded through the harness, not clock reads inside pure lowering.

Texture ceilings count all application-owned resident material maps, full mip chains, IBL atlases/LUTs, lightmaps, offscreen/depth/shadow targets and pool entries at their uncompressed allocation sizes; report handler-owned swapchain/default-depth separately. CPU recovery ceilings count all retained frozen texture/mesh/auxiliary upload bytes, not just currently visible assets; report other heap and transient allocations separately. Byte accounting must not hide duplicate retained copies. All dimensions and totals are admission limits, not permission to exceed enabled-device limits. Exceeding a ceiling **fails the baseline profile and triggers commissioning D23 compression (BC/ASTC/ETC2) and residency work**; it never silently changes formats. Pending that separate work, a producer must explicitly reduce assets/resolution or receive a resource-budget refusal. Ten 2048² five-map RGBA8 materials with full mips already require about 1.04 GiB each for GPU textures and retained CPU source bytes, before geometry/targets.

Cost examples (not benchmarks): 1000 legacy matrix slots at 256-B alignment upload 256 KB/frame; 32×64 joints ×128 B upload 256 KiB/frame; 10k instance records ×160 B upload 1.6 MB/frame before alignment and other buffers. At 60 Hz the latter alone is 96 MB/s decimal, and native copy-in adds CPU memory traffic. Instancing cuts draw/encode count; it does not make instance upload free. New mesh vertices cost 64 B vs legacy 48 B plus optional auxiliary buffers. At 1080p one RGBA16F color attachment is 16.59 MB decimal; three half-resolution color intermediates add 12.44 MB, before depth, shadow, mips, surface and driver overhead. Pool budgets must include every live intermediate, not just texture-cache entries.

Batch immutable CPU-authored palette/instance/material data into a small fixed number of aligned read-only storage arenas and uploads per frame; compute RW outputs remain separate buffers under §7.3's mandatory exclusivity. Retain r4's single uniform-arena upload and skip static asset geometry/map re-uploads and per-frame static vertex traversal. GPU CLEAR_BUFFER handles zero initialization without CPU/FFI zero copies. Warm pipeline variants before timing; avoid compilation/resource creation in steady-state ticks while retaining r4 readiness outcomes. No per-joint/per-instance FFI call is permitted.

**Relaxation R1 — CPU encode budget (Open, not required by default).** Keep ≤2 ms for the stated desktop corpus. If p95 exceeds 2 ms in three 6000-frame runs on a named reference host, profile separately sampling, validation, packing, encoding, effect append, FFI copies and submission. First reduce allocations/duplicate packing and cache static derivations without changing output bytes. A proposal to permit encode p95 ≤4 ms must demonstrate total CPU rendering p95 ≤6 ms, frame interval p95 ≤16.67 ms, no added input starvation and bounded memory on the same corpus, with the measured failing ≤2 ms path attached. It is an explicit per-profile contract revision; until accepted that profile fails. Test 2 never moves pure packing to an IO service to hide its cost.

**Relaxation R2 — outstanding acknowledgments (Open, not required by default).** Raising 1 to 2 helps only if measured scheduling/ack latency starves submission; it does not cure a GPU taking >16.67 ms/frame or fix expensive Jolt encoding. Require tracing showing GPU idle gaps attributable to the one-ack window in ≥1% of frames, plus an experiment with 2 that raises sustained presented throughput ≥10%, increases p95 input-to-scheduled-presentation latency by ≤one target interval, and respects a declared memory cap. A future revision must specify two pending slots, immutable per-slot CPU/GPU ranges, strictly ordered terminal presented IDs/geometry, duplicate/stale/error handling, per-attempt req IDs and bounded admission. Current r4 has not authorized this change; v5-7 keeps 1 if no reviewed amendment closes those gates.

Even with 1 pending ack, resource budgets and a slow-GPU stress harness must demonstrate bounded application allocations and continued input/event servicing. R4 exposes no GPU-completion event or timestamp in production, so a strict bound on GPU queue residency/physical completion latency cannot be grounded here. If measurements reveal runaway queue residence despite scheduling acks, a separate completion/back-pressure event proposal is required; do not invent a completion meaning for `frame-presented` or block the SDL tick with `poll {:wait? true}`.

## 10. Open Decisions, Risks & Reviewer Grounding Ledger

| Item | What could not be grounded / decision needed | Closure criterion |
|---|---|---|
| Baseline delivery | This inspection does not establish P0/W0–W5 implementation or passing evidence; r4 is itself a design | v5-0 attaches actual baseline reports before implementation commissioning |
| Shader source delivery | R4's Jolt-owned source assertion has no visible source field in its fixed cfg | Establish layout=1 mechanism separately; accept/reject cfg v2 tail explicitly |
| Exact v5 shader/ABI tables | Domain binding numbers, draw-parameter offsets, complete BRDF guards, SH/atlas/LUT conventions and pinned-wgpu reflection checks are not existing infrastructure | v5-1 freezes container/decoder/strict-CPU/probes only; v5-2/3/4/6 freeze their own r1 WGSL/schema/cfg goldens plus native proofs |
| Strict animation arithmetic | Pinned binary64 non-FMA sampler/normalization recipe and clip import/conversion require implementation evidence | v5-3 exact arithmetic corpus including long hierarchies and large coordinates; supplied palettes until closed |
| Strict frame derivation | Existing host transcendental/matrix code does not establish equal authored-frame lowering on every host; proposed strict binary64 operation semantics are not implemented | v5-1 reference arithmetic and full-frame byte corpus; normalized-draw equality alone cannot pass the stronger gate |
| Asset pipeline | No inspected importer, tangent baker, SH/prefilter/lightmap baker or content-admission path proves these products | Supply frozen assets with schemas; commission tools separately. No new service implied |
| GPU numerical conformance | New PBR, PCF, morph and compute tolerances unmeasured on target devices | Native reference gates; record device/kernel versions and reviewed exclusions |
| Limits and supported devices | Vertex storage/binding counts, enabled formats and compute availability under pinned wgpu are unproven here | v5-0 complete enabled-device matrix; refuse unsupported combinations |
| General compute | Race freedom is supportable only for finite audited kernels; descriptor validation cannot prove arbitrary WGSL pure or bounded | No arbitrary shaders/atomics/readback/persistence in v5; future vocabulary requires separate custody and validation design |
| Performance / concurrency | No measured v5 encode, interpreter-mode animation or GPU queue latency; single-ack window is not completion pacing | v5-7 measurements; R1/R2 only after their evidence gates; completion protocol remains Open if needed |
| Transparency / missing quality | Producer sorting/LOD utilities, one shadow map, baked GI, no SSAO/MSAA/temporal AA/dynamic GI/volumetrics limit achievable quality | State limits in demos; use §1's forward-baseline characterization, not half-modern-AAA or 12 new terminal families |
| Platform breadth | Browser is a parallel effect handler in r4; this task does not prove v5 browser/mobile hardware support; Windows remains post-W5 deferred | Same bytes/decoders, explicit capability refusals; native four-platform probes, separate Windows commission |
| Ownership enforcement | Host-boundary §2.4 says freezing is not fully mechanically enforceable | Review every mutating caller/alias path; retain pending-effect byte snapshots; property tests plus code audit, never assume stream copying |

No determinism-law amendment is requested to execute presentation-only GPU effects. Accepting nondeterministic GPU results as hidden authoritative machine state, mutating a published sample, or claiming universal pixel equality would require changing the task's invariants and is rejected here. Any later relaxation must name the exact guarantee, explicit profile and observable outcomes it changes.

## 11. Review Checklist for Commissioning

- Is each S row expressible through the proposed data and the ordered r4 path, with S11/S12 counted as producer utilities and D/I rows still excluded?
- Are equal-input byte guarantees distinguished from pure-sampler arithmetic and device pixel results?
- Can two poses/draws/instances coexist in one submission without one upload overwriting another's snapshot?
- Do texture alias checks use underlying mip/aspect, buffer RW checks enforce whole-buffer exclusivity across the compute segment, and every invalid late record prevent submission?
- Are unsupported capabilities explicit outcomes, and retries, device loss and presentation truth still governed by r4?
- Are the layout=2 container/probe freeze and subsequent owning-slice shader/schema/cfg freezes distinct, supported by native proofs, and is the legacy layout=1 profile intact?
- Do measurements justify the claimed profile budget, with any R1/R2 revision reviewed explicitly?

Until these answers have evidence, this remains a design/plan for §1's glTF-class forward game baseline (~50% of a classic forward-renderer checklist; ~15-20% of a modern AAA rendering engine), not a declaration of modern AAA capability.
