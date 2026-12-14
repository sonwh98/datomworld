Created-GMT: 2026-12-13 15:50:47 GMT
Created-Local: 2026-12-13 22:50:47 +07
Coding-Agent: codex
Model: gpt-6.2-astra

# Task: Lead System Architect Evaluation — `dao.postgraphics` Architecture Options Against `datom.world` Axioms

Role: Lead System Architect
Requestor: Owner (Sonny)

## Constraints
- **Read-only architectural evaluation.** Do NOT modify any files or run git write commands.
- All file paths below are relative to `/Users/sto/workspace/datomworld`.

## Background & Problem Statement
The owner is re-evaluating the architectural framing of `dao.postgraphics` before investing further in bespoke graphics protocols and additional 3D/video capabilities.

The motivating concern comes from the owner's core thesis (*The Trillion Dollar Problem*): **transforming data across incompatible intermediate representations is the highest hidden cost in software because there is no single source of truth.**

During recent evaluation of `dao.postgraphics` v10 against future workloads — specifically:
1. 2D UI, vector paths, stencil clipping, and Unicode MSDF typography (`dao.gui`),
2. 3D models authored in Blender and game engines (glTF 2.0, PBR materials, skeletal animation), and
3. Real-time and VOD/YouTube-style video compositing (YUV/external textures),

a central architectural question emerged: **Is `dao.postgraphics` v10 recreating the transformation tax by inventing a custom mid-level binary protocol (Layout-2 opcodes, 24 hardcoded pipeline kinds, custom `Packed12F` / `Instance2D` / 192B uniform ABIs, and duplicated host shaders across Rust, WebGPU, and Flutter) when WebGPU/`wgpu` already exists as an industry-standard, serializable GPU vocabulary?**

## Authoritative Context to Read
Read these repository documents to ground your evaluation strictly in `datom.world`'s actual axioms, invariants, and landed code:
1. `docs/design/datom.world.md` — foundational axioms (*Everything is a Stream*, *Interpretation Creates Semantics* [2nd axiom], *Code and State are Datoms*, *Everything is a Continuation*), invariants, and host boundaries.
2. `docs/design/dao.stream.md` and `docs/design/dao.stream.flow.md` — passive streams, independent cursors, local/remote stream boundaries, and composable multi-interpreter dataflow topologies.
3. `docs/design/dao.postgraphics.v10.md` — current v10 architecture (semantic ops, Layout-2 binary protocol, 24 hardcoded pipeline kinds `0..23`, built-in WGSL shaders, host parity matrix across `wgpu.jolt` / `native/jolt-wgpu`, `web.cljs`, `flutter.cljd`, and `mock_wgpu.cljc`, GPU residency/retirement state machine).
4. `docs/design/yang.preludes.md` (§2.1–§2.1a) — how the Yang compilation pipeline applies the 2nd axiom (*Interpretation Creates Semantics*) and separates semantic IR from target lowering.

## The Three Design Options to Evaluate

### Option 1: Continue Current `dao.postgraphics` v10 (Semantic Ops → Custom Layout-2 Binary Protocol → Multi-Host Interpreters)
- **Architecture:**
  - Portable `.cljc` core (`validation`, `lowering`, `path`, `font`, `binary`, `wgsl`, `wgpu_renderer`, `mock_wgpu`) lowers semantic ops (`:draw/path`, `:draw/text`, `:draw/image`, `:draw3d/mesh`, `:clip/*`, post-processing) into a custom Layout-2 binary command stream (`0x15..0x1e`, 24 hardcoded pipeline kinds `0..23`, fixed 48B `Packed12F` vertices, 48B `Instance2D`, 192B uniforms, custom `Lighting`/`Shadows`).
  - Host terminals (`native/jolt-wgpu` in Rust, `web.cljs` in WebGPU + Canvas2D, `flutter.cljd`) implement the Layout-2 contract and host built-in shaders (`ui.wgsl`, `mesh.wgsl`, `mesh_unlit.wgsl`, `post.wgsl`, `cascades.wgsl`).
- **Pros:**
  - Already designed, signed off (v10 r7), and substantially implemented + tested across JVM, CLJS, Flutter, and Rust (`native/jolt-wgpu`).
  - Compact binary wire format; supports non-WebGPU fallbacks (Canvas2D, Flutter Canvas/software raster).
- **Cons / Risks:**
  - Custom mid-level graphics dialect requires ongoing parity maintenance across 4+ hosts (as evidenced by v10's extensive cross-host capability/deviation tables).
  - Adding PBR, normal maps, GPU skinning, 3D instancing, YUV video textures, or custom compute shaders requires revising the Layout-2 spec, adding new pipeline kinds/opcodes, and updating every host terminal.
  - Forces external 3D assets (glTF/Blender) through a lossy compiler into bespoke `Packed12F` / Blinn-Phong ops.

### Option 2: Reframe `dao.postgraphics` as Direct WebGPU-as-Data over `dao.stream` (Drop Semantic Graphics IR)
- **Architecture:**
  - Eliminate both the custom Layout-2 wire protocol *and* the semantic `dao.postgraphics` op layer.
  - `dao.postgraphics` (or `dao.wgpu`) becomes a 1-to-1 data representation of standard WebGPU primitives (~24–26 ops: `create-buffer`, `write-buffer`, `create-texture`, `write-texture`, `create-shader-module` [WGSL as data], `create-render-pipeline`, `create-compute-pipeline`, `create-bind-group`, `begin-render-pass`, `set-*`, `draw`, `draw-indexed`, `copy-texture-to-texture`, `submit`) paired with binary bulk payloads, a symbolic `:surface/current` target, and a small reverse `dao.stream` for async GPU facts (`:surface-resized`, `:submitted-work-done`, `:buffer-mapped`, `:error`, `:device-lost`).
  - Host GPU terminals become thin, dumb passthroughs to `navigator.gpu` (Web) and `wgpu` / `webgpu.h` (Native), with zero hardcoded pipeline kinds and zero built-in shaders.
  - Higher-level capabilities (2D paths, MSDF text, glTF PBR, video YUV, `dao.gui`) are pure `.cljc` libraries compiling app datoms directly into WebGPU-as-data + WGSL.
- **Pros:**
  - Zero bespoke graphics vocabulary or custom binary ABI; W3C WebGPU spec is the sole contract.
  - Unlimited GPU expressiveness (PBR, skinning, video, compute) with zero terminal protocol changes.
  - Smallest possible host terminal implementation.
- **Cons / Risks:**
  - Drops a shared semantic graphics IR, making non-WebGPU fallbacks (Canvas2D, Flutter Canvas, SVG/PDF export, native accessibility/hit-testing) harder to share across apps.
  - If raw WebGPU streams cross a network boundary, dynamic 2D/UI geometry has higher wire bandwidth and leaks device-specific GPU limits (alignment, surface format, compressed texture features) to the producer.
  - Rewrites existing v10 host adapters and `mock_wgpu.cljc`.

### Option 3: Yang-Style Two-Layer Pipeline over `dao.stream.flow` (`dao.postgraphics` Semantic IR → `dao.wgpu` WebGPU-as-Data)
- **Architecture:**
  - Mirrors the Yang compilation pipeline (`CST → UAST → target ISA`) using the 2nd axiom (*Interpretation Creates Semantics*) and `dao.stream.flow`:
    1. **Layer 1 — `dao.postgraphics` (Semantic Graphics IR):** Remains compact, declarative, inspectable, and transport-friendly (2D paths, MSDF text, images, clips, basic 3D). Because what crosses the WAN is the semantic datom / `dao.postgraphics` stream (never pre-tessellated vertex buffers), network bandwidth stays tiny and device-agnostic.
    2. **Layer 2 — `dao.wgpu` (Local WebGPU-as-Data Terminal ABI):** Replaces custom Layout-2 (`0x15..0x1e`, 24 pipeline kinds, duplicated built-in shaders) with standard WebGPU-as-data over a **process-local** `dao.stream` (`:dao.stream/memory-log` or `:dao.stream/ringbuffer`) feeding a dumb 1-to-1 `wgpu` / `navigator.gpu` terminal interpreter.
  - **Local `dao.stream.flow` composition on the terminal:**
    - A portable `.cljc` lowering interpreter (`path.cljc`, `font.cljc`, `wgsl.cljc`, residency/retirement state machine) runs **local to the terminal**, querying *that* terminal's exact GPU capabilities and lowering `dao.postgraphics` into `:local/wgpu-cmds`.
    - Independent sibling `dao.stream.flow` interpreters can tap the same passive semantic stream with their own cursors for Canvas2D/Flutter-Canvas fallbacks, SVG/PDF export, accessibility, hit-testing, or pinch-zoom re-tessellation.
    - Specialized GPU workloads (glTF PBR, skeletal animation, YUV video shaders, compute) can bypass `dao.postgraphics` and lower directly into the same `dao.wgpu` stream as sibling `dao.stream.flow` stages, avoiding bloating `dao.postgraphics` into a full game-engine spec.
- **Pros:**
  - Preserves a clean semantic layer *and* eliminates the proprietary Layout-2 wire protocol + duplicated host shaders.
  - Solves network bandwidth, heterogeneous device fan-out, and terminal semantics via local `dao.stream.flow` placement (directly applying the 2nd axiom).
  - Reuses most of the hard `.cljc` algorithmic work already written (`path.cljc`, `font.cljc`, `wgsl.cljc`, residency/retirement).
- **Cons / Risks (please scrutinize these hard):**
  - **Pass & resource composition hazard:** If `dao.postgraphics` and a sibling `gltf` or `video` stage both emit into `dao.wgpu`, who owns the shared `RenderPass`, depth/stencil attachment, swapchain synchronization, and unified VRAM budget/retirement ledger?
  - **Host marshaling overhead:** Wrapping WebGPU's full descriptor schema (bind group layouts, render pipeline descriptors, WGSL modules) across Jolt/Chez Scheme FFI → `wgpu` (`webgpu.h` / `wgpu-core`) vs. a compact binary ABI.
  - **Flutter & non-WebGPU mobile story:** Does `dao.wgpu` work cleanly on Flutter (via FFI texture registry) or force maintaining a separate semantic Flutter Canvas interpreter anyway?
  - **Transition / migration cost:** Cost and risk of migrating from the landed/approved v10 Layout-2 baseline vs. finishing v10 first or evolving incrementally.

## Questions for the Lead System Architect
1. **Axiom alignment:** Evaluate Options 1, 2, and 3 against every core axiom and invariant in `docs/design/datom.world.md` and `docs/design/dao.stream.flow.md` (and against *The Trillion Dollar Problem* / single-source-of-truth principle). Which option is most faithful to `datom.world`'s architecture, and why?
2. **Critical failure modes:** Identify the sharpest architectural flaws, hidden coupling, or complexity traps in **each** of the three options — especially stress-testing Option 3's multi-stage `dao.wgpu` pass/resource composition, Jolt FFI boundary, and residency/retirement ownership.
3. **Clear recommendation:** Recommend one primary architecture (or a concrete hybrid/refinement) with explicit decision criteria for when the recommendation would flip.
4. **Pragmatic transition path:** Given that v10 is already implemented and tested in this repository, recommend the concrete next step (e.g., finish v10 as-is, freeze v10 and prototype `dao.wgpu`, or evolve v10 incrementally toward Option 3) without unnecessary churn.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide:
1. **Recommendation** (`OPTION 1`, `OPTION 2`, `OPTION 3`, or `HYBRID` — with a 2–3 sentence executive rationale).
2. **Axiom-by-Axiom Evaluation** (compact comparison of Options 1, 2, and 3 against `datom.world`'s axioms and *The Trillion Dollar Problem*).
3. **Sharpest Risks & Stress-Test Findings** (concrete technical flaws/traps in each option, including the pass-composition, residency, FFI, and Flutter questions).
4. **Recommended Path Forward** (concrete, phased next steps from the current repository state).
