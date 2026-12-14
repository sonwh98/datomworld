Created-GMT: 2026-12-14 06:27:00 GMT
Created-Local: 2026-12-14 13:27:00 +07
Coding-Agent: codex
Model: gpt-6.3-astra

# Task: Lead System Architect Clean-Sheet Redesign — `docs/design/dao.postgraphics.v11.md`

Role: Lead System Architect (`docs/agents/roles/architect.md`)
Requestor: Owner (Sonny)

## Scope & Strict Write Constraints
- **Authorized file to write:** Create **ONLY** `docs/design/dao.postgraphics.v11.md`.
- **Forbidden:** Do **NOT** edit, delete, or overwrite `docs/design/dao.postgraphics.v10.md` or any code/doc/config file in `/Users/sto/workspace/datomworld`. Do **NOT** run any git write commands (`commit`, `checkout`, `add`, etc.).
- Read-only inspection of any file in `/Users/sto/workspace/datomworld` is permitted and encouraged so every reference and transplant mapping is exact.

## Authoritative Context to Read First
1. `docs/design/datom.world.md` — all 4 foundational axioms (*Everything is a Stream*, *Interpretation Creates Semantics*, *Code and State are Datoms*, *Everything is a Continuation*) and the 6 non-negotiable invariants.
2. `docs/design/yang.preludes.md` (§2.1–§2.2) — structural model of UAST as pure universal semantics, composable preludes/profiles, no closed language registry, and explicit derivation provenance (`{:source :interpreter :profile :output}`).
3. `docs/design/dao.stream.md` and `docs/design/dao.stream.flow.md` — passive append-only/ringbuffer streams, independent non-destructive cursors, dynamic interpreter attachment, retention policies (`:complete`, `:evicting-snapshot`, `:evicting-command-with-reconcile`), bounded scheduling, and single-writer rules.
4. `docs/design/dao.gui.v2.md` and `docs/design/dao.gui.event.v2.md` — Qt/GTK-class UI toolkit demands (layout-driven paint trees, styled primitives, rich typography, focus/a11y/hit-test `:meta/region`, IME, foreign/embedded surfaces) and event/geometry integration.
5. `docs/design/dao.postgraphics.v10.md` — extract the hard-won math, geometry, custody invariants, and host realities worth transplanting; drop all legacy wire formats and implementation leaks.
6. `collab/dao-postgraphics/1797177047262-mob-record-postgraphics-architecture-options.md` — the 4-architect mob record whose converged Hybrid / Refined Option 3 decisions and resolved fault lines govern the lower execution architecture (`dao.wgpu`).
7. Spot-check the actual code modules you will map into the transplant/delete ledger: `src/cljc/dao/postgraphics/{lowering,validation,path,font,math,raster,terminal,wgpu_renderer,binary,mock_wgpu,wgsl}.cljc`, `src/jolt/dao/postgraphics/wgpu.jolt`, `native/jolt-wgpu/src/{lib,context,replay,surface,events}.rs`, `src/cljs/dao/postgraphics/web/{canvas,pipeline,wgsl}.cljs`, and `src/cljd/dao/postgraphics/flutter.cljd`.

## Mandatory Owner & Architectural Requirements

1. **Zero Legacy Baggage (Clean-Sheet Freedom + Smart Transplant):**
   - Do **NOT** carry forward `:legacy-mock`, Layout-1, Layout-2 (`kind 0..23`, opcodes `0x15..0x1e`), `:camera3d/set-v5`, hardcoded `Packed12F` as a universal vertex ABI, Rust-embedded `include_str!` `.wgsl` files, or backwards-compatibility transcoders.
   - Preserve and explicitly map everything genuinely valuable in the current implementation:
     - `path.cljc` (Bezier flattening, `:evenodd` triangulation, stroke joins/caps/miter/non-truncating dashes),
     - `font.cljc` (Unicode layout + MSDF/path halo engine — relocated **below** the semantic boundary into lowering!),
     - `math.cljc` & `packing.cljc`, `raster.cljc` (CPU pixel oracle),
     - `terminal.cljc` (stream cursor binding & geometry reporting — cleanly decoupling `dao.postgraphics` from `dao.gui.event`),
     - v10's GPU custody/lifecycle state machine (device epochs, `:acceptance-unknown` vs irrevocable acceptance, completion watermarks, disjoint-bucket VRAM/LRU ledger, child-view-before-parent quarantine, transient upload grace/in-flight caps, atlas reader/writer claims),
     - `native/jolt-wgpu/src/{surface,events}.rs` (OS surface handles & async submission callbacks), and
     - Peer semantic interpreters (`web/canvas.cljs`, `flutter/canvas.cljd`).

2. **Yin-Yang Compiler Pipeline Structural Isomorphism (Clean Architectural Spine):**
   Draw and specify the exact isomorphism between **Yang (`Source -> CST -> Semantic UAST -> Domain Preludes -> Stream Transformers -> Target ISA`)** and **`dao.postgraphics` v11**:
   - **Pure Semantic Graphics UAST (Layer 1 — Zero Implementation Leaks):**
     Define the canonical, extensible semantic graphics representation as pure immutable datoms/streams. Explicitly **forbid** every v10 implementation leak caught in our audit:
     - NO `:wgpu/unsupported` or native C error codes (`-8`) in Layer-1 validation;
     - NO GPU framebuffer/render-pass mechanics (`:target/push`, `:rgba16f`/`:rgba32f`, `:sample-count 4`, `:target/resolve-to`, `:target/load`, `:target/mipmap`, `:target/persistent?`, `:target/expected-revision`);
     - NO hardcoded shader kernel names (`:ssao-r1`, `:taa-resolve-r1`, `:tonemap-reinhard-r1`) or `:camera3d/jitter` NDC hacks;
     - NO GPU atlas/MSDF mechanics in text ops (`:atlas/kind :alpha/:msdf`, `:atlas/px-range`, `:atlas/pad-px`, normalized UV rects, raw `[:atlas id gen]` handles, or rejecting `:halo-width > 0` without `:msdf`);
     - NO `:transform-mode` (`:local` vs `:screen-aa`), `:resource/id` GPU buffer cache keys on geometry ops, 48B `:instances` struct mirrors, 8-bit `stencil-depth >= 255` hardware caps, `:xr/multiview-begin`, `:state/depth-test`/`:depth-write`/`:lighting-enable` imperative GPU toggles, `:platform-view` compositor split leakage, or upward `require` on `dao.gui.event`;
     - NO implementation-named capabilities (`:layout-2-post`, `:msdf-glyph`, `:stencil-clip`, `:instanced-2d`, `:write-texture-region`, `:lru-eviction`). Replace them with pure semantic capability descriptors (e.g., rich vector styling, outlined text, multi-layer 3D PBR, spatial stereo views, live media frames).
   - **Complete Domain Coverage — Qt/GTK UI Toolkit through AAA 3D & VR Games (via Open Semantic UAST + Composable Domain Profiles / Preludes, No Closed Registry):**
     Prove concretely how one open semantic IR + prelude system represents **all** of these cleanly without leaking execution details:
     1. **Qt / GTK-class 2D UI & Vector Graphics:** nested coordinate scopes, affine & perspective transforms, arbitrary vector paths (`:nonzero`/`:evenodd`, joins/caps/dashes), gradients (linear/radial/conic + stops/interpolation space), elevation/drop/inner shadows, backdrop/layer blur & compositing blend modes, arbitrary hierarchical clipping/masking, rich semantic typography (runs, styled spans, alignment, text-on-path, semantic outline/halo, Unicode/shaping extension hook without baking rasterization or MSDF details), raster/vector images, semantic interaction/focus/a11y/IME regions (`:meta/region`), and embedded foreign surfaces (video/browser/external compositor intent cleanly separated from OS window hacks).
     2. **AAA 3D Games:** hierarchical scene graphs & instances (skeletons, joints, skinning weights, morph targets as semantic geometry/animation data), semantic cameras (orthographic/perspective, FOV, near/far, exposure/DoF/tone intent — no TAA jitter), arbitrary extensible geometry attribute semantics (positions, normals, tangents, multi-UV sets, vertex colors, custom simulation attributes), physically-based materials (metallic-roughness, emissive, normal/occlusion, clearcoat, transmission/sheen, plus open custom/procedural material graphs via content-addressed semantic definitions — not locked to Blinn-Phong or a closed enum), lights (ambient/IBL environment probes, directional, point, spot, area) + shadow-casting *intent* (not 4-cascade matrix structs), volumetric/post/AA *artistic intent* (bloom, AO, AA, color grading as camera/environment intent), and large-scale instancing/particles/compute simulation declarations (compute as pure declarative data-parallel kernel specs over semantic streams/fields).
     3. **VR / XR Games:** 6-DoF tracking spaces (`:local`, `:stage`, `:view`), stereo/multi-view eye/observer poses as *spatial observer intent* (no `:xr/multiview-begin` GPU strategy flags), spatial UI/quad/cylinder compositor layers, passthrough/depth-occlusion/reprojection/foveated-clarity *intent*.
     4. **Real-Time & VOD Video / Media:** symbolic media stream references with presentation timestamps, color space/transfer metadata (`:bt709`, `:bt2020`, PQ/HLG, alpha mode), never raw byte arrays in the semantic stream.
   - **Dynamic `dao.stream` Pipeline & Attachable Interpreters:**
     Specify how the semantic stream forms a composable multi-interpreter dataflow pipeline structurally parallel to Yang:
     - **Non-destructive Stream Transformers (UAST → UAST / Enriched UAST):** dynamically attachable/detachable interpreters reading with independent cursors — e.g., theme/DPI/high-contrast rewriter, LOD/frustum-culling filter, skeletal/morph pose evaluator, 2D-in-3D/VR stereo view expander, debug wireframe/bounds overlay injector — each preserving Yang-style derivation provenance (`{:source :interpreter :profile :capabilities :output}`).
     - **Terminal / Sink Interpreters (UAST → Target Lowering / Observation):**
       - Primary GPU pipeline: Domain Lowerers (`2D/UI`, `3D PBR/Animation`, `XR/Stereo`, `Video/Media`, `Compute/Sim`) → Single-Writer **`dao.wgpu` Device Custodian** → **`dao.wgpu` Terminal (`WebGPU` & `native/jolt-wgpu`)**
       - Peer Semantic Interpreters: **Canvas2D** (`web/canvas.cljs`), **Flutter Canvas** (`flutter/canvas.cljd`), **CPU Pixel Oracle** (`raster.cljc`), **Hit-Test / Focus / A11y Observer** (`dao.gui.event`), **Vector / Scene Export** (SVG/PDF/glTF).

3. **Execution Substrate (`dao.wgpu` + Single-Writer Custodian + Host Terminals):**
   Fully specify the lower execution contract per the converged 4-architect Mob Record (`1797177047262-mob-record-postgraphics-architecture-options.md`):
   - **Single-writer `dao.wgpu.custodian`:** deterministic authored pass/slot composition (`:draw/custom-slot` / pass-complete domain fragments, frame barrier across multi-producer frames, NO opaque automatic render-graph reordering), shared depth-stencil/MSAA target planning, unified disjoint-bucket VRAM ledger, child-view quarantine, completion watermarks, transient upload grace/in-flight retirement, watermark-coupled external/video frame release.
   - **Explicit `BindGroupLayout` + `PipelineLayout` + vertex-layout descriptors** (content-hash cached once per epoch; reject `layout: "auto"` as default).
   - **Content-addressed canonical WGSL in `.cljc`** (zero baked `.wgsl` in Rust or duplicated WebGPU WGSL files; trusted local admission + Naga/WebGPU validation).
   - **Host boundary:** Browser `dao.wgpu.web` (thin ~350–450 LOC 1:1 `navigator.gpu` executor) and Native `native/jolt-wgpu` (~15–18 coarse `(ctx, id, ptr, len)` `copy-in` C symbols decoding a generic flat `dao.wgpu` batch codec over the existing `surface.rs`/`events.rs` shell; never `webgpu.h` struct soup).
   - **Stream retention & Flow:** 1 atomic whole-submission batch per `:local/wgpu-cmds` element; bounded retention (never unbounded per-frame `memory-log`); pure `(step state event)` custodian first, `dao.stream.flow` with `:single-writer?` validation wired on top.
   - **Flutter / non-WebGPU peers:** `flutter/canvas.cljd` & `web/canvas.cljs` remain first-class Layer-1 interpreters with honest capability refusals; `flutter/gpu.cljd` frozen (P1 `:auto` bug fixed); Flutter `dart:ffi` + `TextureRegistry` bridge cleanly outside core phases, gated by the 7 synchronization/retirement proofs.

4. **Concrete Data Schemas, Module Layout, Migration Map & Verification Matrix:**
   - Include concrete, realistic EDN data examples showing: (a) a Qt/GTK UI subtree with blur, shadow, MSDF-lowerable semantic text-on-path, and `:meta/region`, (b) a skinned PBR + custom material + dynamic-light/shadow-intent + simulation compute AAA 3D scene fragment + VR stereo layer, (c) a dynamically attached stream transformer (e.g., high-contrast/accessibility/LOD), and (d) the lowered `dao.wgpu` custodian batch & explicit `BindGroupLayout` descriptor.
   - Explicit namespace/file **Keep vs Greenfield Write vs Retire/Delete** table.
   - Concrete **Phased Execution Roadmap (`P0`–`P4`)**, falsifiable verification matrix across CLJ/CLJS/CLJD/Jolt/Native (including W2 `<= 2 ms` encode gate), and explicit scope boundaries.

## Deliverable Format
Write the complete specification directly to `docs/design/dao.postgraphics.v11.md` cleanly structured for Architect review and direct Phase-0–4 execution.
In your final assistant message, begin with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report concisely: verification checks you ran against the repo, key architectural sections in `docs/design/dao.postgraphics.v11.md`, and any open questions or tensions identified during authoring.
