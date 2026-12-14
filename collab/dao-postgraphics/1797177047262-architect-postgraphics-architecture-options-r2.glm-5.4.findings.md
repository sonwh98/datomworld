Reviewed-By: glm-5.4
Session-ID: 2ecf72da-68ec-4705-af05-b17183ed30b3
Prompt-Artifact: collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options-r2.prompt.md
Stdout-Log: collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options-r2.glm-5.4.stdout.log
Round: 2

Completed-GMT: 2026-12-13 16:59:01 GMT
Completed-Local: 2026-12-13 23:59:01 Asia/Ho_Chi_Minh

## 1. Final Position & Deltas from Round 1

**Final Verdict: `HYBRID` (Refined Option 3 Target, Reached Incrementally on Top of Landed v10 — 5 Phases, 0–4)**

After cross-examining all four Round 1 evaluations and re-checking the codebase, I retain `HYBRID` as the core verdict and make **four explicit revisions** to my Round 1 submission:

1. **Retract `layout: "auto"` as default (adopt `gpt-6.3-astra` / explicit `BindGroupLayout`):** Explicit, content-hash-cached `BindGroupLayout` + `PipelineLayout` descriptors must be the **only** pipeline layout model in `dao.wgpu` (details in §3.2).
2. **Retract `:dao.stream/memory-log` for per-frame GPU commands/facts (adopt `gpt-6.3-astra` §3.4's memory-leak warning):** `dao.stream.memory-log` is structurally unbounded (`memory_log.cljc:9-14`) and would OOM a 60–120 Hz render loop. Hot GPU command/fact channels must use bounded `:dao.stream/ringbuffer` with `:retention :evicting-command-with-reconcile` (`gap => epoch-loss reconciliation`) and strictly **one atomic submission batch per element** (§3.3).
3. **Adopt `gemini-4-carbon-high`'s spatial-slot skeleton (`:draw/custom-slot`) and symbolic external/planar video custody, plus `gpt-6.3-astra`'s 3-workload prototype gate** before retiring Layout-2 — while explicitly constraining slot composition to deterministic authored order (no automatic render-graph reordering).
4. **Collapse 6 phases into a tighter 5-phase roadmap (Phases 0–4)** grounded in the **actual** repository state (`master` is at `4d076c6d`, not `30b9d3d8`, with 4 uncommitted post-v10 worktrees at `a19e2107` needing immediate disposition; §3.4).

**Remaining Principled Dissent (against `gemini-4-carbon-high` on Flutter, and against `qwen4-max` on transitional Layout-2 bytes):**
- I dissent from `gemini-4-carbon-high` on commissioning a Flutter `dart:ffi` + `TextureRegistry` → `libjolt_wgpu` bridge in the core roadmap (§3.1).
- I dissent from `qwen4-max` on reusing Layout-2 bytes as the transitional wire transport for a generic WebGPU native interpreter (§3.2).

---

## 2. Peer Cross-Critique

- **`gpt-6.3-astra`**
  - *Strongest:* Sharpest root-cause framing (*duplicated authority over meaning, not intermediate representation count*), explicit separation of logical `dao.wgpu` vocabulary from physical FFI encoding (*"do not make removal of every custom binary encoding an acceptance criterion"*), catching the unbounded `memory-log` leak hazard (`:462`), the 7-point Flutter `TextureRegistry` synchronization/retirement checklist (`:532-542`), the video media-timeline/borrowed-frame release analysis (`:579-605`), and the disciplined 3-workload benchmark gate before deleting Layout-2.
  - *Weakest:* Under-harvests the immediate **browser WebGPU consolidation** win — leaving `web.cljs`'s ~3.1–3.8k LOC fork alive until late instead of making browser `navigator.gpu` the first zero-FFI-codec proof of `dao.wgpu` and deleting ~2,500+ LOC upfront. Also, Phase 1 ("unify one pipeline: unlit textured mesh") is too narrow to resolve the actual divergences (`fs_glyph`, `fs_stencil`, `post`, depth remap), and its illustrative `:after` / `:reads` / `:writes` map (`:360-369`) risks creeping toward an implicit render-graph scheduler unless pinned to deterministic authored pass order (`v5.md:264`).

- **`gemini-4-carbon-high`**
  - *Strongest:* Concrete 4K60 video bandwidth arithmetic (`~2.0 GB/s` RGBA8, `~746 MB/s` NV12) proving why hardware video must travel as symbolic `:media/frame-ready` facts + zero-copy external/planar texture references rather than raw pixel uploads; the clean `:draw/custom-slot` spatial frame skeleton in `dao.postgraphics` for interleaving `2D → 3D glTF → video PIP → 2D stencil dropdown`; and flagging `jolt-guile`'s no-aggregate-struct FFI limit (`known-gaps.md:588`).
  - *Weakest:* **Over-reaches on Flutter** (`:78-82,110`): estimating `~150 LOC` in `surface.rs` for `dart:ffi` + `TextureRegistry` (`IOSurface` / `SurfaceProducer` / DMA-BUF) underestimates cross-OS threading, lifecycle, and GPU completion-fence hazards catalogued by `gpt-6.3-astra` §3.6, and adds multi-OS native plugin debt when Jolt+SDL3 already targets native platforms directly and Layer 1 preserves Flutter Canvas. Also prematurely couples `dao.wgpu.web` (Phase 2) to `dao.stream.flow` (`:101`).

- **`qwen4-max`**
  - *Strongest:* Spotting `src/cljs/dao/postgraphics/web/pipeline.cljs` as proof that WebGPU-descriptors-as-data already works idiomatically in this repo; framing Flutter Canvas as a **first-class peer semantic interpreter** under Axiom 2 (rather than a degraded fallback); explicitly citing the 2026-10-23 owner ruling classifying local direct-I/O GPU legs as host-local/non-migratable; and naming the multi-producer **frame barrier** rule (`:57`).
  - *Weakest:* **Technical contradiction in Phase 3 (`:59,77`):** proposing to *"keep Layout-2 bytes as the transitional FFI transport"* while replacing `replay.rs`'s per-kind policy with a generic WebGPU interpreter. Layout-2 `cfg` (`binary.cljc:176-213`) has no vertex-attribute table, no bind-group-layout table, no compute-pipeline form, and `replay.rs:38-74` hardcodes opcodes `0x08..0x0a`/`0x1c`/`0x1d` to fixed 3-group schemas; generic WebGPU cannot ride Layout-2 bytes. It also omits browser WebGPU consolidation from its roadmap entirely.

- **`glm-5.4` (Self-Critique)**
  - *Strongest:* Pinpointing the exact `dao.stream.flow` multi-writer interleaving failure (`flow.cljc:867-925`, default 64-append tick yield) and `:boundary-feedback-cycle` topology rule (`:306-308`); auditing concrete code-level drift (`wgpu_renderer.cljc` emitting only 9 of 24 kinds, `dao.gui/compiler.cljc` emitting v6 ops rejected by `lowering.cljc:1313`, `wgpu.jolt:69` `u32` vs `:int64` ABI mismatch, 118-test triage); and ordering Browser WebGPU before Rust codec work while deferring Flow.
  - *Weakest:* Made two concrete technical mistakes retracted above: recommending `layout: "auto"` as default (`:83`) and suggesting unbounded `:dao.stream/memory-log` for hot per-frame GPU channels (`:148`). Also omitted `gemini-4-carbon-high`'s 4K60 symbolic video-custody analysis and stretched the roadmap to 6 phases where 5 suffice.

---

## 3. Resolution of the 4 Fault Lines

### Fault Line 1 — Flutter Strategy
**Resolution: Keep `flutter/canvas.cljd` as a first-class Layer-1 semantic interpreter; freeze (do not expand) `flutter/gpu.cljd`; defer any `dart:ffi` + `TextureRegistry` → `libjolt_wgpu` bridge out of the core roadmap.**

- `gemini-4-carbon-high` is right on the diagnosis: `package:flutter_gpu/gpu.dart` (Impeller offline GLSL `.shaderbundle`, no WGSL, no mixed 2D/3D, no stencil/MSDF/offscreen targets, broken Apple manifests per `known-gaps.md:606-608`) is a dead end for unified 2D/3D/PBR/video. Do **not** invest another line in Flutter GPU feature parity.
- `gpt-6.3-astra`, `qwen4-max`, and `glm-5.4` are right on the prescription: because Layer 1 (`dao.postgraphics`) survives, `flutter/canvas.cljd` remains an honest 2D/basic-3D peer interpreter that refuses unsupported GPU features with `:wgpu/unsupported` (`datom.world.abi.md:99-101`).
- **Action on existing `flutter/gpu.cljd`:** Close only its active P1 silent-black-screen defect (refuse explicitly or fall back cleanly to software when `FLTEnableFlutterGPU` is absent — check `postgraphics-v10-hosts` first), then **freeze it**; delete `flutter/gpu.cljd` once native mobile apps run via Jolt+SDL3+`libjolt_wgpu` or once a Flutter bridge replaces it.
- **Exact gate to commission a separate Flutter `libjolt_wgpu` `TextureRegistry` slice:** Only when a concrete Flutter-hosted product workload requires GPU parity that `flutter/canvas` refuses **and** a dedicated spike proves all 7 of `gpt-6.3-astra` §3.6's invariants (device/surface ownership, zero-copy `IOSurface`/`SurfaceProducer` sharing, UI-vs-render thread custody, GPU completion fences before texture reuse/destruction, resize/teardown/device-loss recovery).

### Fault Line 2 — `layout: "auto"` vs Explicit `BindGroupLayout`, Native Codec & Migration Ordering
**Resolution: Explicit `BindGroupLayout` + `PipelineLayout` only; spec-shaped flat binary FFI codec (not Layout-2 bytes); sequence Shader Unification → Browser `dao.wgpu` → Native `dao.wgpu`.**

1. **Why `layout: "auto"` is rejected (hard WebGPU / Naga traps already proven in this repo):**
   - **Breaks dynamic uniform offsets:** W3C WebGPU default layout derivation always sets `hasDynamicOffset: false`. That breaks native's single 192B dynamic uniform arena (`native/jolt-wgpu/src/context.rs:847`) and is precisely why `web/gpu/resources.cljs:478` + `draw.cljs:231-479` allocates a fresh `GPUBuffer` + `createBindGroup` on every draw.
   - **Breaks `rgba32f` / unfilterable textures:** `layout: "auto"` infers filterable `float` texture sample types, which is why `web/gpu/resources.cljs:438-455` *already* had to abandon `"auto"` and build an explicit `post-layout!`.
   - **Forbids cross-pipeline bind-group sharing:** Under WebGPU, an auto-derived `GPUBindGroupLayout` is exclusive to its single pipeline — making it illegal to share `@group(0)` camera/scene/lights or `@group(1)` PBR material bind groups across opaque, alpha-masked, shadow-depth, and skinned pipelines.
   - **Naga dead-binding elimination:** Unused bindings in a shader variant vanish from auto layouts, causing `createBindGroup` validation failures against standard group schemas.
   - **Zero hot-path penalty for explicit layouts:** `BindGroupLayout`, `PipelineLayout`, `ShaderModule`, and `Pipeline` are cold-created once and content-hash cached; steady-state frames emit only integer IDs, dynamic offsets, and draw counts.

2. **Native Batch Codec (rejecting `qwen4-max`'s Layout-2 reuse):**
   - Layout-2 `cfg`/`cmd` cannot represent arbitrary vertex attributes, explicit bind-group layouts, generic bind groups, or compute dispatches.
   - Keep `native/jolt-wgpu`'s ~15–18 flat `(ctx, id, ptr, len)` `copy-in` C symbols (honoring `jolt-guile` and Chez GC constraints; never `webgpu.h` and never per-draw FFI calls). Encode cold descriptors (WGSL, vertex layouts, bind-group/pipeline layouts, bind groups) via canonical Jing CBOR or a flat 1:1 spec-shaped table, and pack hot per-frame pass commands into one contiguous bytevector per frame (`submit_batch`). Treat the binary format strictly as an internal codec of the Jolt import surface (`datom.world.abi.md:89-92`), not a portable protocol.

3. **Migration Ordering (reconciling `gpt-6.3-astra` Phase 1 with `glm-5.4` / `gemini-4-carbon-high`):**
   - **First (Phase 1): Fix native depth contract + unify all 5 WGSL shaders in `.cljc` *in place*** (closing `known-gaps.md:600,601,611,612` immediately and eliminating shader duplication before touching any wire protocol).
   - **Second (Phase 2): Build `dao.wgpu` schema + single `dao.wgpu.custodian` + `dao.wgpu.mock` + thin `dao.wgpu.web` (`navigator.gpu`) *before* touching Rust's codec.** Browser WebGPU consumes `dao.wgpu` maps directly with zero binary encoder, proves the schema and unified custodian on real Chrome GPU readbacks, and immediately deletes ~2,500+ LOC of forked `web/gpu/*` + `web/wgsl.cljs`.
   - **Third (Phase 3): Build the generic `dao.wgpu` codec in `native/jolt-wgpu` + `wgpu.jolt`**, verify it on `gpt-6.3-astra`'s 3 workloads (UI+stencil+MSDF, skinned PBR, YUV video+UI+3D) and Jolt encode benchmarks (`<= 2 ms` W2 budget / `<= 10%` regression vs Layout-2), then retire Layout-2 cleanly.

### Fault Line 3 — Stream Retention & `dao.stream.flow` Timing
**Resolution: Bounded `:evicting-command-with-reconcile` ringbuffers (1 atomic batch per element) for hot local GPU channels; wire `dao.stream.flow` in Phase 4 (last, not first).**

| Local Channel | Transport | `dao.stream.flow` Retention & Gap Policy | Granularity & Ownership |
| --- | --- | --- | --- |
| Layer 1 semantic frames (`app → custodian`) | `:dao.stream/ringbuffer` | `:evicting-snapshot` (`:gap-policy :adopt` → `:dao.terminal/frame-skipped`) | 1 complete frame vector per element; 1 writer |
| Sibling domain fragments (`postgraphics`, `gltf`, `video` → custodian) | Per-producer `:dao.stream/ringbuffer` | `:evicting-snapshot` for complete frame fragments; `:evicting-command-with-reconcile` for media frame-ready/release facts | 1 writer per stream; explicit `:frame/id` + slot/pass order |
| `:local/wgpu-cmds` (`custodian → host GPU`, `:boundary :egress`) | Bounded `:dao.stream/ringbuffer` (cap `>= 256`, well above `max-in-flight`) | `:evicting-command-with-reconcile` (`:gap-policy :reconcile` → **epoch loss + rebuild from retained sources**, `dao.postgraphics.wgpu.md:203,217`) | **Strictly 1 atomic frame-or-control batch per element; single writer enforced by `validate-ir`** |
| `:local/wgpu-facts` (`host GPU → custodian`, `:boundary :ingress`) | Bounded `:dao.stream/ringbuffer` | `:evicting-command-with-reconcile` (`gap => epoch loss`) | Correlated `:wgpu/*` fact maps; host adapter is sole writer |
| Static asset/shader admission & `:lifecycle` | `:dao.stream/memory-log` | `:complete` (`:gap-policy :halt`) | Bounded-count session records only — **never** per-frame |

- **Why `dao.stream.flow` goes last (Phase 4):** `flow` is a composition topology, not a GPU synchronization primitive (`gpt-6.3-astra`:141). Building the custodian from Phase 2 as a pure reducer `(step device-state input-fact) -> [next-state emitted-effects]` guarantees clean Flow integration later without blocking Phases 1–3 on `flow`'s zero production callers, missing single-writer `validate-ir` check (`flow.cljc:928-931`), missing vsync cadence driver, or auditing commit `5fa4e2b3` against the 2026-12-08 review P2s.

### Fault Line 4 — Immediate Decisions & Actual Repository Baseline
**Critical factual correction to the Round 2 prompt:**
- `master` is currently at **`4d076c6d`** (39 commits past `30b9d3d8`). **All five v10 phases**, merge reviews (`0d8c0f62`), Flutter Apple depth fix (`443ae699`), transient buffer retirement (`7e9d1403`), and browser shadow deletion (`13fd8d52`) are **already merged into `master`**. `wt-postgraphics-v10-p4` no longer exists.
- However, **4 uncommitted Codex worktrees branched from `a19e2107`** (9 commits behind `master`) exist on disk right now:
  - `postgraphics-v10-native` (16 uncommitted entries: `cascades.wgsl`, `context.rs`, `events.rs`, `lib.rs`, probes)
  - `postgraphics-v10-complete` (19 uncommitted entries: `bb.edn`, `demo/postgraphics_mac.jolt`, `wgpu.jolt`, `wgpu_dispatch_check.jolt`)
  - `postgraphics-v10-hosts` (18 uncommitted entries: Apple `Info.plist`/Xcode, `flutter.cljd`, `flutter/gpu.cljd`)
  - `postgraphics-v10-renderer` (6 uncommitted entries: `lowering.cljc`, `mock_wgpu.cljc`, `terminal.cljc`, `wgpu_renderer.cljc`, `layout2_pass_test.cljc`)
- **Immediate Owner Decision (Pre-Phase 0 Triage):**
  1. **Land from those worktrees only what carries forward:** the native depth-remap fix (`postgraphics-v10-native`), the Mac portable-renderer demo + `wgpu.jolt` fixes incl. `jolt_wgpu_device_epoch` `:uint32` fix (`postgraphics-v10-complete`), and the Flutter Apple `Info.plist`/silent-failure fix (`postgraphics-v10-hosts`).
  2. **Stop/drop Layout-2 expansion in `postgraphics-v10-renderer`** (e.g., do not build new Layout-2 post/pass plumbing that Phase 3 deletes; keep only pure bug fixes to existing v10 invariants).
  3. **Freeze Layout-2** (`kind 0..23`, opcodes `0x15..0x1e`, Rust `include_str!` shaders) effective immediately.

---

## 4. Agreed Phased Roadmap & Flip Gates (Owner Go/No-Go)

| Phase | Concrete Deliverables | Mandatory Exit Gate (Falsifiable) | Flip / Stop Gate |
| --- | --- | --- | --- |
| **Phase 0: Triage & Freeze** | Disposition the 4 `a19e2107` worktrees (land depth-remap, Mac portable demo `known-gaps.md:596`, `jolt_wgpu_device_epoch` `u32` fix, Flutter P1 hygiene; drop Layout-2 expansion). Freeze Layout-2 (`kind >= 24`, `op >= 0x1f`, new Rust shaders forbidden). Author `docs/design/dao.wgpu.md` (explicit `BindGroupLayout`/`PipelineLayout`, single-writer custodian, `:draw/custom-slot`, symbolic video custody, retention table). | `master` green across JVM/CLJS/CLJD/Jolt/Rust probes; Mac windowed demo runs portable renderer end-to-end; `dao.wgpu.md` Architect-signed. | **Flip to Option 1** if owner caps scope at v10 2D/UI + Blinn-Phong 3D (no glTF PBR, YUV video, or compute). |
| **Phase 1: Canonical WGSL Corpus (In Place)** | Lift all 5 Rust-baked shaders (`ui`, `mesh`, `mesh_unlit`, `post`, `cascades`) into portable content-addressed `.cljc` modules (`dao.postgraphics.wgsl`); delete Rust `include_str!` (`context.rs:737-758`) and duplicate `web/wgsl.cljs` copies; unify `[0, w]` depth (`known-gaps.md:612`), SSAO (`:600`), cascade `w <= eps` (`:601`), float-target sRGB (`:611`), and `fs_glyph`/`fs_stencil`. | One WGSL source hash executes on both Chrome WebGPU and native Metal/Vulkan/D3D12 readback probes within tolerance against `raster.cljc`; all 21 test namespaces green. | None (unconditional win under every option). |
| **Phase 2: `dao.wgpu` + Single Custodian + Browser Unification** | Build `dao.wgpu.{schema,custodian,mock}` (extracting v10's residency/quarantine/watermark/transient/atlas kernel as pure `(step state input) -> [state' fx]` with explicit `BindGroupLayout` + `PipelineLayout`); build portable `dao.postgraphics.lower->wgpu`; build thin (~350–450 LOC) `dao.wgpu.web` 1:1 `navigator.gpu` executor. **Delete ~2,500+ LOC** of forked `web/gpu/*`, `web/pipeline.cljs`, `web/wgsl.cljs`, and browser's duplicate LRU (`web/gpu/resources.cljs:193-221`). Keep `web/canvas.cljs` & `flutter/canvas.cljd` untouched. | All ~35 v10 custody/retirement/atlas/transient tests pass on `dao.wgpu.{custodian,mock}` (4 hosts); `web/gpu_test.cljs` (32 deftests incl. Chrome GPU readback) + `web_test.cljs` green; net negative CLJS LOC. | **Halt / redesign `dao.wgpu`** if browser consolidation requires domain-specific pipeline kinds inside `dao.wgpu.web`. |
| **Phase 3: Generic Native `dao.wgpu` Codec, 3-Workload Proof & Layout-2 Retirement** | **First (probe):** Verify explicit `BindGroupLayout`, `ComputePipeline`, and `R8`/`RG8` multi-plane sampling on pinned `wgpu = "=29.0.0"` (Metal/Vulkan/D3D12) and benchmark flat-table `dao.wgpu` batch encoding in Jolt/Chez vs Layout-2. **Then:** Replace `native/jolt-wgpu`'s hardcoded kinds `0..23`, `Packed12F`, 3-group tables, and domain opcodes (`0x08..0x0a`/`0x1c`/`0x1d`) with generic `dao.wgpu` batch replay over ~15–18 flat `copy-in` C symbols; move persistent-target revision checks into `dao.wgpu.custodian`. Prove **3 workloads** on both Chrome WebGPU and native `jolt-wgpu` with zero host changes: (1) 2D UI + stencil + MSDF, (2) skinned PBR glTF mesh, (3) YUV video planes + UI + 3D. Retire Layout-2 (`binary.cljc` legacy codecs + `wgpu_renderer.cljc`). | All 3 workloads pass pixel/oracle gates on native + Chrome; Jolt steady-state encode p95 `<= 2 ms` (W2 budget) and `<= 10%` regression vs Layout-2; Phase 0 Mac windowed demo + `wgpu_dispatch_check.jolt` green; Layout-2 deleted cleanly (no permanent dual engine). | **Keep compact binary optimization or halt Layout-2 deletion** if Jolt encode p95 violates `<= 2 ms` after flat-table batching and layout caching. |
| **Phase 4: `dao.stream.flow` Wiring & Production Sibling Domains** | Add single-writer stream validation to `dao.stream.flow/validate-ir` and verify `5fa4e2b3` closed the 3 2026-12-08 flow P2s. Wire `dao.wgpu.custodian` into `dao.stream.flow` using the §3.3 retention table (`:evicting-command-with-reconcile` for `:local/wgpu-cmds`/`:local/wgpu-facts`, 1 atomic batch/element). Land `dao.gui` v6 ops (`:draw/rrect`, `:draw/box-shadow`, `:draw/glyph-run`, `:backdrop/blur`, `:state/blend-2d`) once in Layer 1 + portable lowerer; onboard `dao.gltf` (PBR/skinning), `dao.video` (external/NV12 frames), and compute as sibling `:draw/custom-slot` / offscreen-target contributors. | Two-producer (UI + 3D/video) frame-barrier, shared-attachment, and unified-VRAM-eviction tests pass; `dao.gui` v6 ops render identically on WebGPU and native with zero terminal changes; zero OOM over 10,000-frame soak. | **Open separate Flutter `TextureRegistry` track** only if a real Flutter app fails on an unsupported GPU capability and funds the 7-invariant spike (§3.1). |
