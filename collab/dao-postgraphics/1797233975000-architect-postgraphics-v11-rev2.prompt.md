You are resuming as Lead System Architect (`docs/agents/roles/architect.md`) for Revision 2 of `docs/design/dao.postgraphics.v11.md`.

Two independent cross-family reviews of Revision 1 are complete:
1. Independent Architect Review (`glm-5.4`, Verdict: `CHANGES REQUESTED` — 3 BLOCKERs, 7 MAJORs, 5 MINORs, 1 NIT):
   `collab/dao-postgraphics/1797231620000-architect-postgraphics-v11-review.glm-5.4.findings.md`
2. Graphics & Systems Engineer Review (`qwen4-max`, Verdict: `APPROVE WITH ENGINEERING CONDITIONS` — 0 BLOCKERs, 8 MAJORs, 6 MINORs, 2 NITs):
   `collab/dao-postgraphics/1797231620000-graphics-engineer-postgraphics-v11-review.qwen4-max.findings.md`

Read BOTH review files in full before making edits. Where needed to verify exact names, equations, schemas, or line numbers cited by the reviewers, inspect the referenced repo files directly (read-only).

## Hard Constraints
- Edit **ONLY** `/Users/sto/workspace/datomworld/docs/design/dao.postgraphics.v11.md`.
- Do **NOT** modify `docs/design/dao.postgraphics.v10.md` or any source/test/doc/collab file.
- Do **NOT** run any git write commands (`git add`, `git commit`, `git checkout`, `git reset`, etc.).

## Required Resolution Scope (Revision 2)
Address EVERY finding from both reviews cleanly and completely, preserving Revision 1's clean architecture and clarity without creating contradictions across sections:

### A. All 3 BLOCKERs (`glm-5.4`)
1. **Lift stateful simulation (`:sim/evolve`) out of Layer-1 display scenes and presentation barriers:**
   - Remove `:sim/evolve` (`[:previous :dust]`) from Layer-1 `:evicting-snapshot` world scenes and remove `:on-missing :abort` presentation-thread barriers on sim history.
   - Define an explicit stream-level stateful interpreter over `:complete` / deterministic sim stream on `:clock/physics` (and clarify ping-pong buffer retirement + deterministic compute vs CPU fallback ULP/tolerance boundary per `qwen4-max` MINOR #4) that publishes immutable field revisions `[field-id tick]` (content-addressed or versioned immutable handle) referenced purely by `:scene/instances` in Layer 1.
2. **Split World Description (Layer 1) from Observation / Viewing Context (and complete the 3-algebra model):**
   - Separate `dao.postgraphics.world` (or Layer 1a pure observer-independent World scene: objects, lights, materials, animations, clocks, diegetic spatial panels `:ui/surface` / `:scene/panel` as ordinary world nodes) from Observation / Viewing Context (Layer 1b or explicit Composition/Observation algebra: viewer optics, stereo eye offsets, asymmetric frusta, tracking/pose samples, passthrough/occlusion policies, `:reprojection`, foveation `:clarity`, XR compositor `:layers`, and `:aa` strategy).
   - Remove `:aa :stable-edges` (TAA euphemism) from World camera; place anti-aliasing, reprojection, foveation, stereo views, and XR composition explicitly in Observation / Viewing Context.
   - Update §4 / §5 / §6 accordingly ("Three Orthogonal Algebras" — World × Observation/Composition × Device Custody, aligned with `dao.stream`).
3. **Eliminate out-of-band swapchain `acquire` yielding persistent handles (`view 40`):**
   - Remove persistent swapchain texture/view handle (`view 40`) from outside the pass.
   - Reference swapchain presentation targets symbolically in `:begin-render-pass` and `:present` (e.g., `{:surface [:window 3] :generation g}` per `glm-5.4` BLOCKER #3 and `qwen4-max` MINOR #2) and specify atomic acquire inside native `execute_batch` immediately before pass encoding (`getCurrentTexture()` / `get_current_texture()`), dropping before `submit` cleanly on error/outdated surface with deterministic recovery/reconfigure.

### B. All MAJORs (`glm-5.4` 7 MAJORs + `qwen4-max` 8 MAJORs)
1. **Closure IR, static GPU expressivity confinement, cache keys & portable profile schema:**
   - Explicitly specify the restricted pure bounded-loop `yin.vm` UAST subset for GPU shader/material closures (ADR 0002 compliant: no recursion, no dynamic allocation, bounded loops, pure algebraic ops, divergence/specialization keys) vs profile-parameterized PBR/shader models backed by a pinned `.cljc` WGSL generator manifest for P2–P4.
   - Define the concrete portable `:dao.postgraphics/profile` schema and open contributor SPI (capabilities, limits, feature gates, default color space, material/shader model registry, fallback/downgrade behavior).
   - Define open material closure compilation, specialization key, and pipeline cache key (`qwen4-max` MAJOR #6).
2. **Canonical encoding, content addressing & CLJS numeric normalization + Merkle structural sharing:**
   - Delegate canonical encoding and content-addressing to `dao.jing` (`dao.jing.cbor` + BLAKE3-default `:segment/<alg>-<hex>` registry) rather than redefining CBOR/SHA-256 (`glm-5.4` MAJOR #2).
   - Pin integral-float normalization and `-0.0 -> +0.0` normalization at elaboration before hashing so CLJ/CLJS/CLJD match (`integer.cljc:66-70` cannot distinguish `1` from `1.0` in JS — pin RFC 8949-style canonicalization or tagged carrier + golden boundary vectors, `qwen4-max` MAJOR #1).
   - Specify Merkle/DAG structural sharing (cache by value identity / content hash, equality check on hash lookup/collision, O(dirty-subtree) elaboration per frame) and add a 10k-node 120 Hz admission benchmark gate (`qwen4-max` MAJOR #2).
3. **`dao.stream` & Flow semantics reconciliation (4 contradictions, `glm-5.4` MAJOR #3):**
   - Replace reader-gated reclamation (`dao.stream.md:712-719`) with bounded sealed-generation `:complete` streams or `:evicting-command-with-reconcile` ringbuffers + app credits/leases (`dao.lease.md`).
   - Scope `:single-writer?` to a single stream topology and require injected writer-lease / fencing epochs across topologies.
   - Replace non-existent `:start :next-snapshot` on idle UIs with valid `dao.stream` anchors (1-slot snapshot ringbuffer / bounded drain-to-tail) + fenced sink-rebind protocol.
   - Separate passive observer attach (read-only tap/mirror/inspector) from live terminal sink handoff.
4. **Split `dao.postgraphics.composer` from `dao.wgpu.custodian` and delete `:draw/custom-slot` (`glm-5.4` MAJOR #4):**
   - Split graphics-aware `dao.postgraphics.composer` (dynamically derives interleaved `[producer-id segment-id]` slots from Layer-1 order, frame barriers, attachment lifetimes, backdrop/translucency planning) from graphics-agnostic `dao.wgpu.custodian`.
   - Delete `:draw/custom-slot` outright and replace any extensibility hook with composable Layer-1 / composer descriptors.
5. **Reconcile with `dao.gui.event` + Layer-1 Spatial Query / Raycast (`glm-5.4` MAJOR #5):**
   - Explicitly resolve `:top-left` y-down vs `dao.gui.event.md:547` Cartesian bottom-left y-up origin in `:dao.terminal/presented-geometry` (canonical transform at the boundary).
   - Preserve `:generation-id`, monotone presentation `:frame-id`, `:coordinate-space-id`, `:interaction/path`, `:touch-action`, `v9` strata, and multi-surface drag/focus routing.
   - Define `:derivation/source-occurrence` mapping and focus cancel/retain rules on node split, merge, or omission.
   - Add Layer-1 Spatial Query / Raycast interpreter (plus optional GPU ID-buffer sink) for 3D, skinned, and instanced picking.
6. **Fill remaining spectrum gaps (`glm-5.4` MAJOR #6 + `qwen4-max` MAJOR #8):**
   - Explicitly separate painter-ordered 2D scopes from depth-resolved 3D scopes (`:alpha-mode :opaque|:mask|:blend`, `:alpha-cutoff`, `:double-sided?`, opaque sorting/batching + back-to-front translucent/transmission passes).
   - Replace singular `:time` with multi-clock `:clocks` / `:timebase` snapshot (`app`, `physics`, `tracking`, `media`, playback rate, interpolation `alpha`).
   - Add `:view/portal` (`:image/scene-view`) for 2D↔3D and 3D↔3D nested scene embedding + pure layer-caching hint.
   - Move decoded media metadata (`:matrix`, `:range`, chroma siting, native pixel dimensions) onto `dao.video` sample descriptor; use normalized `[0..1]` `:crop` in Layer 1; add `externalTexture` (`texture_external`) binding entry type, pin YUV→RGB + EOTF conversion ownership on the lease color-space fact, and make P3 probe NV12/P010 vs R8/RG8(+R16Uint) on `wgpu 29` (`qwen4-max` MAJOR #8).
7. **`Font` cent-boundary & halo UV wording (`qwen4-max` MAJOR #3 + `glm-5.4` NIT):**
   - Preserve `font.cljc:678-684` round-to-nearest-cent with pixel-unit comparison & 1-cent step-down (no `floor` regression that breaks `0.29`!); fix `halo_tx/tx` (local-unit) vs `halo_tx/atlas_w` (normalized UV) wording.
8. **Binary Codec header, schema layout & canonical reducer `u64` (`qwen4-max` MAJORs #4 & #5):**
   - Pin surface slot `u32` + surface generation `u32` in the native generic codec header (or pin one-context-per-surface) + pin blob-section-relative 8-byte-aligned offsets.
   - Shape `dao.wgpu.schema` columnar/flat from P2 (`glm-5.4` §4.4).
   - Pin a single canonical reducer `u64` representation across CLJ/CLJS/CLJD/Jolt (`[lo hi]` u32 pair OR `<= 2^53-1` cap with epoch rebuild on exhaustion) so cross-runtime reducer traces match bit-for-bit.
9. **Migration plan, v10 isolation, non-existing dependencies & repo inventory (`glm-5.4` MAJOR #7 + `qwen4-max` MAJOR #7):**
   - Keep `dao.postgraphics` v10 CLJS baseline isolated and intact until P3 passes parity + W2 gates (prove Chrome parity & LOC delta in P2 without irreversible deletion prior to P3 gate).
   - Add explicit migration/cleanup rows in §7 & §8 for `dao.gui.compiler` (`dao.gui.v2.md`), decoupling `web/canvas.cljs` & `flutter/canvas.cljd` from `lowering.cljc`/`wgpu_renderer.cljc`, and disposing frozen `flutter/gpu.cljd` upon v10 retirement.
   - Explicitly mark `dao.gltf` and `dao.video` as greenfield (not currently in `src/`) and specify offline-prepared P3 fixture formats for Workloads B & C so P3 isn't blocked on unbuilt full importers.

### C. All MINORs & NITs (`glm-5.4` 5 MINORs + 1 NIT; `qwen4-max` 6 MINORs + 2 NITs)
- `§1:31` typo: fix `[Yang §2.1–2.2]` markdown syntax.
- `§1:37`: distinguish archival of authoritative World/stream inputs vs ephemeral derived frame/render snapshots.
- `§2.1:46`: define `dao.space` entity scoping `[root-addr node-id]`.
- `§3.1:106`: state explicit `:backdrop-root?` / group isolation rule, plus nested backdrop snapshot device-space extent/format (`qwen4-max` MINOR #6).
- `§3.1–§3.2`: state profile-specified default color space (linear vs sRGB) and explicit light-direction sign convention (`v10 §6:260` surface-to-light).
- `§4.1` / `§5`: specify concrete `:shape-text` per-host provider strategy (JVM/native HarfBuzz/cosmic-text or Atlas vs JS Canvas/browser text metrics vs Flutter Paragraph, `qwen4-max` MINOR #5).
- `§6.1–§6.4`:
  - Map the C ABI split cleanly (`16 -> 18` functions, accounting explicitly for `last_error`, `abi_version` / `extension_bits`, and `configure` covering resize — `glm-5.4` NIT & `qwen4-max` MINOR #1).
  - Clarify non-blocking async `readback` envelope + ledger staging budget vs blocking test-only readback (`glm-5.4` MINOR #4, `qwen4-max` MINOR #2).
  - Separate zero-VRAM structural descriptors (bind group layouts, pipeline layouts, shader modules) from VRAM buffer/texture allocations in the custody ledger (`glm-5.4` MINOR #4).
  - Note single `:queue 0` in WebGPU / `wgpu 29` (`glm-5.4` MINOR #4).
  - Document `wgpu 29` synchronous `Buffer::destroy()` / `Texture::destroy()` rc-ack semantics (`qwen4-max` MINOR #3).
  - Clarify browser LOC budget is non-blocking (`qwen4-max` NIT #1) and `wgsl.cljc` currently contains only the Legacy Packed12F trio (`qwen4-max` NIT #2).

## Output
After editing `docs/design/dao.postgraphics.v11.md`, verify `git status --short docs/ src/ native/ test/ tools/ bb.edn` shows only `docs/design/dao.postgraphics.v11.md` changed/added among tracked/workspace dirs (other pre-existing untracked files aside) and provide a concise structured summary mapping every BLOCKER, MAJOR, MINOR, and NIT from both reviews to the exact updated section(s) and line range(s) in `docs/design/dao.postgraphics.v11.md`.
