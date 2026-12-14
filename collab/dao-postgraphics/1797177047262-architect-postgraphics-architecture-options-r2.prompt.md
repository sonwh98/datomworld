Created-GMT: 2026-12-13 16:43:00 GMT
Created-Local: 2026-12-13 23:43:00 +07

# Round 2: Cross-Critique & Convergence — `dao.postgraphics` Architecture Options

Role: Lead System Architect (Read-Only)
Requestor: Owner (Sonny) via Orchestrator

## Constraints
- **Read-only evaluation.** Do NOT modify repository files or run git write commands.
- Read all four Round 1 findings files below in `/Users/sto/workspace/datomworld/collab/dao-postgraphics/` before writing your Round 2 response:
  1. `collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options.glm-5.4.findings.md`
  2. `collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options.gpt-6.3-astra.findings.md`
  3. `collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options.qwen4-max.findings.md`
  4. `collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options.gemini-4-carbon-high.findings.md`

*(Note: `claude-opus-5-5-high` hit an AGY third-party 429 quota error in Round 1 and was replaced by `gemini-4-carbon-high` so all four seats represent distinct model families: GLM, GPT, Qwen, and Gemini.)*

## Round 1 Synthesis — Agreements & Fault Lines

All four Round 1 evaluations independently converged on the same structural diagnosis and direction:
- **Unanimous verdict:** **Hybrid / Refined Option 3** — preserve `dao.postgraphics` (Layer 1) as the device-agnostic semantic graphics IR on `dao.stream`, extract/generalize v10's GPU residency & retirement state machine into one per-device custodian, unify canonical WGSL shaders in portable `.cljc`, and replace host-embedded graphics policy (Layout-2 builtin kinds `0..23` + duplicated WebGPU lowering) with a local `dao.wgpu` WebGPU-as-data terminal contract. Reject pure Option 1 as the growth path and reject Option 2 (dropping Layer 1).
- **Unanimous codebase correction:** Layout-2 bytes only traverse Jolt → `native/jolt-wgpu` and `mock_wgpu.cljc`. Browser WebGPU (`web.cljs` / `web/gpu/*`, ~3.1–3.8k LOC) and Flutter (`flutter.cljd` / `flutter/*`, ~1.2k LOC) bypassed both `wgpu_renderer.cljc` and Layout-2, creating three divergent renderers today with documented cross-host drift (`z=(z+w)*0.5` depth remap, lighting/shadow differences, `dao.gui` v6 op rejection).
- **Unanimous composition rule:** Never allow multiple sibling stages to append raw WebGPU commands concurrently into one shared `:local/wgpu-cmds` stream. Sibling domains emit pass-complete declarative contributions; **one single-writer device custodian / frame compositor** owns pass sequencing, shared attachments, VRAM accounting, and submission/retirement watermarks.

Four sharp technical disagreements emerged across Round 1 and require explicit resolution or documented dissent in Round 2:

1. **Flutter Strategy (`gemini-4-carbon-high` vs `glm-5.4` / `qwen4-max` / `gpt-6.3-astra`):**
   - `gemini-4-carbon-high` recommends retiring `package:flutter_gpu/gpu.dart` as an architectural dead end and bridging `native/jolt-wgpu` via `dart:ffi` + Flutter `TextureRegistry` (`SurfaceProducer` / `IOSurface`) for full PBR/YUV/2D-3D parity (keeping `ui/Canvas` as a 2D fallback).
   - `glm-5.4`, `qwen4-max`, and `gpt-6.3-astra` warn against commissioning a Flutter `dart:ffi` + `TextureRegistry` bridge now (citing `gpt-6.3-astra` §3.6's 7 synchronization/retirement hazards and Axiom 2's honesty about peer semantic interpreters).
   - **Settle:** Should Flutter stay purely on `flutter/canvas` (+ existing `flutter/gpu` as-is or dropped) until a real workload demands GPU parity, OR is retiring `flutter_gpu` / building `libjolt_wgpu` `TextureRegistry` part of the core roadmap? State exact conditions.

2. **Bind Group Layouts (`layout: "auto"` vs Explicit `BindGroupLayout`) & Native Batch Codec (`glm-5.4` vs `gpt-6.3-astra` / `qwen4-max`):**
   - `glm-5.4` proposes defaulting to `layout: "auto"` in `dao.wgpu` pipelines to minimize descriptor churn across Jolt FFI, while encoding `dao.wgpu` batches through a flat binary internal FFI transport.
   - `gpt-6.3-astra` proposes explicit vertex & bind-group layouts + prototyping 3 benchmarked workloads before retiring Layout-2, whereas `qwen4-max` suggests reusing Layout-2 binary bytes as the transitional wire transport for Phase 3 before changing the codec.
   - **Settle:** Evaluate `layout: "auto"` traps (e.g., dead-binding elimination in Naga/WebGPU, dynamic uniform offset `hasDynamicOffset`, cross-pipeline bind-group sharing for per-frame camera/light/PBR globals) AND settle whether Browser WebGPU + Shader Unification should land **before** touching Jolt/Rust (`gemini-4-carbon-high` Phase 2, `glm-5.4` Phase 1/3) or Shader Unification should land **in place** first (`gpt-6.3-astra` Phase 1).

3. **Stream Retention & `dao.stream.flow` Timing:**
   - `gpt-6.3-astra` §3.4 explicitly warns that `:dao.stream/ringbuffer` with eviction is unsafe for incremental `dao.wgpu` command streams (`[:draw-indexed]` becomes invalid if setup commands were evicted) and recommends `:complete` bounded streams first. `glm-5.4` proposes one atomic submission batch per `:local/wgpu-cmds` element (`:complete`) with `:evicting-snapshot` only for Layer-1 semantic frames, and deferring `dao.stream.flow` integration until after `(step state input)` custodian + host unifications are proven.
   - **Settle:** Confirm the exact stream topology, retention modes, and whether `dao.stream.flow` belongs at the beginning or end of migration.

4. **Immediate Sequence of Decisions for Owner Approval:**
   - Reconcile the proposed migration phase numbering (6 phases in `glm-5.4`, 5 in `gpt-6.3-astra` / `gemini-4-carbon-high` / `qwen4-max`) into one crisp, minimal, non-redundant execution roadmap from today's `master` (`30b9d3d8`) + Phase 3/4 branch state (`wt-postgraphics-v10-p4`), including what happens with remaining v10 work vs freezing Layout-2.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide concisely and decisively (without repeating Round 1 basics verbatim):
1. **Final Position (`HYBRID` / `OPTION 3` / etc. & Deltas from Round 1)** — explicitly state any revisions adopted after reading your peers, and note any remaining principled dissent.
2. **Peer Cross-Critique** — briefly engage the strongest point and weakest point across `glm-5.4`, `gpt-6.3-astra`, `qwen4-max`, and `gemini-4-carbon-high`.
3. **Resolution of the 4 Fault Lines** (Flutter, `layout: "auto"` vs explicit `BindGroupLayout` + migration ordering, stream retention / Flow timing, immediate v10-vs-`dao.wgpu` step).
4. **Agreed Phased Roadmap & Flip Gates** — compact table/list ready for the owner's go/no-go decision.
