Reviewed-By: gpt-6.3-astra
Thread-ID: 01a27021-0157-7143-a5a1-863fb03cd984
Prompt-Artifact: collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options-r2.prompt.md
Stdout-Log: collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options-r2.gpt-6.3-astra.stdout.log
Round: 2

Completed-GMT: 2026-12-13 16:43:05 GMT
Completed-Local: 2026-12-13 23:43:05 Asia/Ho_Chi_Minh

# 1. Final Position — HYBRID (Refined Option 3)

**Architectural direction approved. Immediate wholesale replacement of v10 declined.**

After reviewing all four Round 1 findings, I recommend adopting the following architecture:

- `dao.postgraphics` remains the portable semantic graphics language.
- `dao.wgpu` becomes a process-local, WebGPU-shaped execution vocabulary.
- One portable device custodian owns composition, resource allocation, submission and retirement.
- Portable, content-addressable WGSL becomes the authoritative GPU shader source.
- Browser WebGPU becomes the first generalized execution backend.
- Jolt retains a compact, batched native FFI codec.
- Flutter remains an independent semantic interpreter until a demonstrated workload justifies native GPU integration.

### Deltas from my Round 1 position

| Decision | Round 2 ruling |
|---|---|
| Migration ordering | Adopt GLM's browser-first backend migration, following in-place shader consolidation. |
| Custodian extraction | Move earlier, alongside the portable `dao.wgpu` contract and mock. |
| Flow integration | Adopt GLM's recommendation to defer runtime integration until the custodian and execution paths are proven. |
| Native transport | Prefer a versioned flat binary codec over nested FFI descriptors. |
| Performance gates | Use the existing W2 performance requirement alongside comparative benchmarks. |
| Flutter | Explicitly exclude a new native bridge from the initial roadmap. |

**Remaining principled dissent:** I reject GLM's default `layout: "auto"`, Gemini's unconditional Flutter GPU replacement, and Qwen's suggestion that existing Layout-2 bytes can carry the generalized execution contract unchanged.

---

# 2. Peer Cross-Critique

| Reviewer | Strongest contribution | Weakest point |
|---|---|---|
| **GLM-5.4** | Best overall migration decomposition. Correctly separates portable command semantics from native encoding, identifies existing operational gaps, and prioritizes eliminating the browser renderer fork. | `layout: "auto"` optimizes a predominantly cold-path operation at the expense of explicit binding compatibility and dynamic-offset control. Also overstates Flow's enforcement of single-writer ownership. |
| **GPT-6.3-Astra** | Strongest treatment of authoritative data, continuation recovery, resource retirement, Flutter synchronization and measurable migration gates. | Round 1 placed custodian extraction too late and introduced a provisional 10% performance threshold without first incorporating the repository's existing W2 budget. |
| **Qwen4-Max** | Best minimal framing of `dao.wgpu` as an evolution of existing `:wgpu/*` effects. Its explicit frame barrier and scene-order requirement should be adopted. | Existing Layout-2 encoding cannot express arbitrary vertex descriptors, binding layouts and compute pipelines. Its migration plan also underweights explicit browser renderer replacement. |
| **Gemini-4-Carbon-High** | Correctly identifies browser convergence as a major early payoff, separates cold descriptors from hot submission traffic, and recognizes video texture custody as a host integration concern. | Prematurely commits to Flutter native integration and promises complete browser parity. Browser shadows were explicitly removed by owner decision, and shared shaders alone cannot establish lifecycle or feature parity. |

The four positions agree on the architectural destination. The remaining disagreements concern implementation boundaries, evidence requirements and sequencing.

---

# 3. Resolution of the Four Fault Lines

## 3.1 Flutter — Preserve existing paths, defer the native bridge

**Ruling: Adopt the GLM/GPT/Qwen position.**

Retain both existing Flutter execution paths:

- `flutter/canvas.cljd` for supported Canvas and software rendering.
- `flutter/gpu.cljd` for its existing supported GPU functionality.

Feature-freeze the bespoke Flutter GPU implementation for new advanced rendering capabilities. Continue correctness, compatibility and regression maintenance.

Do not retire `package:flutter_gpu/gpu.dart` today. Do not commission `libjolt_wgpu` integration as an unconditional dependency of `dao.wgpu`.

The landed [Flutter capability contract](src/cljd/dao/postgraphics/flutter.cljd#L55) explicitly acknowledges missing completion fences, mixed ordering, stencil, MSDF and other features. This is an honest implementation of independent interpretation under Axiom 2.

### Conditions to authorize a Flutter native bridge

All three entry conditions must hold:

1. A committed mobile workload requires capabilities unavailable through existing Flutter paths, such as PBR, GPU skinning, YUV composition or unified mixed-pass rendering.
2. The generalized native `dao.wgpu` backend has passed its execution and retirement gates.
3. An isolated integration experiment demonstrates a viable presentation path on the required mobile platforms.

Production adoption additionally requires evidence covering:

| Gate | Required evidence |
|---|---|
| Texture interoperability | Correct format, ownership, orientation and color handling. |
| Synchronization | Explicit GPU completion and Flutter consumer-release semantics. |
| Resource retirement | No premature reuse while either renderer or consumer retains a texture. |
| Lifecycle | Resize, backgrounding, restoration, detach and device-loss recovery. |
| Performance | Presentation-copy cost, frame latency and memory consumption measured on target devices. |
| Platform coverage | Independent validation on each required Android and Apple configuration. |

Retire the existing Flutter GPU path only after the replacement satisfies its supported workloads.

**Gemini's proposal is a legitimate future execution backend. It is premature as a foundational architectural commitment.**

---

## 3.2 Bind Group Layouts, Native Codec and Migration Ordering

### A. Explicit layouts are the default

**Ruling: Require explicit `BindGroupLayout`, `PipelineLayout` and vertex-layout descriptors for production shared pipelines.**

Allow `layout: "auto"` as an opt-in convenience for isolated experiments or pipeline-private resources.

| Concern | `layout: "auto"` | Explicit layout |
|---|---|---|
| Entry-point resource usage | Derived from the shader interface. Unused bindings may be absent. | Stable declared resource interface across variants. |
| Dynamic uniform/storage offsets | Cannot request dynamic offsets through automatic inference. | Explicit `hasDynamicOffset` configuration. |
| Cross-pipeline sharing | Automatically derived bind groups are pipeline-exclusive. | Compatible layouts can share bind groups. |
| Camera and lighting globals | May require pipeline-specific bind groups. | Stable reusable bindings across compatible pipelines. |
| Shader specialization | Resource interfaces may vary with shader variants. | Controlled compatibility across variants. |
| Descriptor overhead | Lower initial declaration cost. | Amortized through immutable descriptor caching. |
| Portable mock validation | Requires shader-interface inference or host-derived facts. | Structural compatibility can be evaluated directly. |

These restrictions follow from the [WebGPU default pipeline layout algorithm](https://www.w3.org/TR/webgpu/#default-pipeline-layout), [bind-group compatibility rules](https://www.w3.org/TR/webgpu/#bind-group-layout-creation), and [buffer binding layout definition](https://www.w3.org/TR/webgpu/#dictdef-gpubufferbindinglayout).

The dead-binding issue deserves precision. The governing concern is the statically used resource interface of the selected entry points. The design should avoid relying on incidental Naga optimization behavior.

The existing dedicated native `mesh_unlit.wgsl` illustrates why differing shader resource interfaces already matter.

### Recommended portable ownership

```clojure
{:layout/id :renderer/frame-globals
 :entries
 [{:binding 0
   :visibility #{:vertex :fragment}
   :buffer {:type :uniform
            :has-dynamic-offset true
            :min-binding-size 192}}]}
```

The descriptor is illustrative. Its numeric layout belongs to the applicable renderer profile.

The `dao.wgpu` interpreter understands generic buffer bindings and alignment. It has no intrinsic knowledge of cameras, lighting or 192-byte matrix records.

Cache explicit descriptors by canonical content identity, scoped to their owning device epoch.

This resolves GLM's descriptor-churn concern without sacrificing binding compatibility.

### B. Retain compact native encoding

**Ruling: Adopt GLM's flat binary native batch codec, with GPT's comparative benchmark gates.**

| Layer | Representation |
|---|---|
| Portable `dao.wgpu` | Immutable WebGPU-shaped descriptors and commands. |
| Browser | Direct interpretation into browser WebGPU objects. |
| Jolt cold path | Cached shader, layout, pipeline and resource descriptors. |
| Jolt hot path | Compact, versioned command batches and contiguous bulk payloads. |
| Rust | Generic resource realization and command execution. |

Retain the existing coarse-grained C ABI approach where practical.

Avoid per-draw FFI crossings and construction of deeply nested native descriptor structures on every frame.

Qwen's transitional proposal is valid for the **existing supported subset**. Layout-2 can continue carrying current workloads while shader ownership is consolidated.

It cannot become the general transport for arbitrary WebGPU descriptors without effectively introducing another protocol revision.

Therefore:

- Keep Layout-2 operational during migration.
- Introduce a separate generic codec when required.
- Avoid constructing a permanent Layout-2-to-`dao.wgpu` transcoder.
- Retire legacy encoding only after replacement parity.

### C. Shader consolidation precedes backend replacement

**Ruling: In-place shader consolidation first, browser backend replacement second, native backend replacement third.**

This resolves the apparent disagreement between GPT, GLM and Gemini.

The first cross-host slice should:

1. Settle the native depth convention.
2. Establish portable canonical WGSL and explicit specialization inputs.
3. Run one existing mesh pipeline through that source on native and browser.
4. Compare readbacks against the CPU oracle.
5. Extend the pattern to remaining shared pipelines.

This requires limited native changes early. Deferring every Rust change until after browser replacement would leave the existing semantic divergence unresolved.

The landed [Rust shader selection](native/jolt-wgpu/src/context.rs#L731) overrides supplied shader source for several built-in kinds. Qwen's proposed custom-WGSL route must therefore be verified and selectively adjusted.

The subsequent **generalized backend migration should be browser-first**. Browser WebGPU provides the shortest route to proving the descriptor model without simultaneously redesigning the native codec.

One important qualification applies. A canonical shader template may produce different specialized source hashes for different explicit profiles. Require identical source hashes for identical specialization inputs, alongside equivalent rendering for compatible profiles.

---

## 3.3 Stream Retention and `dao.stream.flow` Timing

### A. Exact topology

```text
        Authoritative semantic / asset streams
                  │       │       │
                  ▼       ▼       ▼
                 UI     glTF    Video
                  │       │       │
                  ▼       ▼       ▼
             Independent contribution streams
                          │
                          ▼
             Single device custodian
                     │          ▲
                     │          │
               GPU batches    GPU facts
                 egress        ingress
                     │          │
                     ▼          │
                 Host GPU terminal
```

Each contributor owns its output stream.

The custodian owns:

- Frame membership and explicit ordering.
- Resource identities and dependency validation.
- Shared attachment planning.
- Physical memory accounting.
- Complete submission construction.
- Submission acceptance and retirement.

The host owns actual native GPU objects, presentation integration and asynchronous device observation.

Optional semantic interpreters remain independent of this GPU topology.

### B. Retention contract

| Stream | Retention | Gap policy |
|---|---|---|
| Authoritative scene deltas and resource declarations | `:complete` | `:halt` |
| Self-contained replaceable semantic frames | `:evicting-snapshot` | `:adopt` |
| Stateful or incremental domain contributions | `:complete` | `:halt` |
| `:local/wgpu-cmds` | `:complete` | `:halt` |
| `:local/wgpu-facts` | `:complete` | `:halt` |
| Flow lifecycle and authoritative settlement records | `:complete` | `:halt` |
| Optional diagnostic snapshots | `:evicting-snapshot` | `:adopt` |

One `:local/wgpu-cmds` element should represent **one complete submission batch or correlated control operation**.

Two distinctions are critical:

1. Atomic stream publication does not imply atomic GPU execution. Creation, submission, asynchronous validation and presentation can still have distinct outcomes.
2. A complete submission batch may depend on previously created resources. It is not automatically a self-contained snapshot.

Consequently, a ringbuffer containing complete submission batches remains unsafe under `:evicting-snapshot` when those batches depend on retained device state.

The repository's [Flow retention contract](docs/design/dao.stream.flow.md#L214) supports explicit command reconciliation. That remains a later optimization contingent on tested recovery behavior.

### C. Bounded memory

A `:complete` memory log with an unlimited lifetime is unsuitable for continuous rendering.

Use bounded execution sessions or generations, limited outstanding work, and explicit retirement of completed stream generations after their required consumers settle. Keep bulk resource storage under separate lifetime accounting.

Do not silently evict authoritative commands to solve memory pressure.

### D. Flow timing

**Design the stream contracts immediately. Integrate the Flow runtime last.**

Begin with:

```clojure
(step device-state input-event)
;; => [next-device-state emitted-effects]
```

Drive this through deterministic traces and existing host dispatch mechanisms before introducing Flow scheduling into the rendering loop.

Later composition should declare:

- `:local/wgpu-cmds` as `:boundary :egress`.
- `:local/wgpu-facts` as `:boundary :ingress`.
- The external GPU responder outside the Flow topology.
- Explicit feedback only for genuine internal feedback edges.

One correction to GLM's findings is necessary. The landed [Flow topology validator](src/cljc/dao/stream/flow.cljc#L289) checks graph ordering, boundary reachability and stream usage. It does not generally prove exclusive GPU-command writer ownership.

**Single-writer enforcement must be a graphics composition invariant**, validated against the canonicalized topology.

---

## 3.4 Immediate v10 Decision and Repository Baseline

**Ruling: Feature-freeze Layout-2 now. Complete its outstanding correctness obligations.**

The requested baseline requires a factual update.

The local checkout currently reports:

| Item | Verified state |
|---|---|
| Current local `master` | `4d076c6d` |
| Requested baseline `30b9d3d8` | Historical commit recording v10 review and handoff artifacts. |
| `wt-postgraphics-v10-p4` | No longer present as a registered local worktree. |
| Phase 3/4/5 integration | Archived orchestration records report merged ancestry and subsequent worktree cleanup. |
| Browser shadow removal | Recorded as merged under owner direction. |

The [Phase 4 orchestration and closure log](orchestrator-logs/1796915407-glm-glm-5.4-flash-postgraphics-v10-phase4.md) explicitly records the later merges, verification and removal of the Phase 3/4/5 worktrees.

Accordingly, **do not commission another Phase 3/4 merge from the historical worktree**. Establish the implementation baseline from the current integrated tree.

### Remaining v10 work to authorize

- Native depth-contract correction, including corresponding shadow depth comparisons.
- Existing correctness and retirement regressions.
- End-to-end portable renderer execution through a windowed native demonstration.
- Outstanding host-boundary ABI discrepancies.

I independently confirmed GLM's reported device-epoch return-type mismatch:

- [wgpu.jolt:69](src/jolt/dao/postgraphics/wgpu.jolt#L69) declares `:int64`.
- [lib.rs:150](native/jolt-wgpu/src/lib.rs#L150) returns `u32`.

These are legitimate baseline corrections regardless of the selected future architecture.

### Work to freeze

- New Layout-2 pipeline kinds.
- New graphics-specific Layout-2 opcodes.
- New independently authored host built-in shaders.
- PBR, skinning, YUV and compute extensions through the existing fixed pipeline registry.

Existing `dao.gui` semantic development may proceed where supported. Unsupported operations require explicit capability handling until the generalized backend implements them.

---

# 4. Agreed Phased Roadmap & Flip Gates

I recommend **five phases, numbered 0–4**.

| Phase | Scope | Go/no-go gate |
|---|---|---|
| **0 — Freeze and stabilize** | Record architectural ruling, confirm integrated v10 baseline, close native depth and ABI correctness issues, preserve existing verification fixtures. | Baseline correctness gates pass. No speculative Layout-2 expansion. |
| **1 — Canonical shaders** | Consolidate WGSL and specialization profiles in portable code. Start with one mesh pipeline, then extend shared shader families. Keep current execution paths operational. | Matching specialization inputs produce matching shader sources. Cross-host readback and CPU-oracle tests pass. |
| **2 — Portable GPU contract and custodian** | Specify explicit descriptors, single-writer batches, resource custody, frame barriers and correlated facts. Extract the portable state machine and evolve the mock. | Existing retirement semantics survive. Two-producer composition, rejection, resource contention, uncertain acceptance and device-loss tests pass. |
| **3 — Browser and native execution** | **3A:** Replace duplicated browser GPU lowering. **3B:** Introduce generic native flat-batch execution. Benchmark representative UI, skinned PBR and YUV composition workloads. | Both execution paths accept the shared model. Existing supported capabilities remain correct. Performance and lifecycle gates pass before legacy retirement. |
| **4 — Flow and production convergence** | Wire proven stages into Flow. Validate retention, bounded execution, recovery and settlement. Introduce specialist producers incrementally. Retire remaining Layout-2 consumers. | Sustained rendering demonstrates bounded memory, correct composition, safe retirement and recovery. No remaining required legacy consumer. |

Flutter native integration remains a separately gated workstream outside these five phases.

## Mandatory decision gates

| Finding | Decision |
|---|---|
| New PBR vertex and material layouts require graphics-specific Rust or browser dispatch | **Stop and revise the `dao.wgpu` boundary.** |
| Generic descriptor creation becomes recurring per-frame work | Investigate descriptor caching and ownership before proceeding. |
| Jolt exceeds the existing W2 budget on its defined workload | Retain the proven compact path while optimizing the generic codec. |
| GPU budget or retirement ownership splits between producers | Reject the implementation. |
| Browser replacement regresses existing supported behavior | Retain the existing browser path until corrected. |
| Complete-retention execution grows memory without bound | Block production Flow rollout pending lifecycle correction. |
| Advanced GPU workloads leave the product roadmap | Stop after shader and correctness consolidation. Continue maintained v10. |
| A committed Flutter workload exceeds existing capabilities | Authorize an isolated native texture integration prototype. |

The existing [W2 requirement](docs/design/dao.postgraphics.wgpu.md#L594) specifies **≤2 ms/frame steady-state lowering, packing and append on macOS Jolt using the in-process ringbuffer**. Preserve its stated measurement scope. Report broader workload benchmarks separately, including p95/p99 latency, FFI crossings, allocations, upload traffic and memory residency.

## Owner decision requested

| Decision | Recommendation |
|---|---|
| Approve refined Option 3 as architectural direction | **GO** |
| Freeze Layout-2 feature growth | **GO** |
| Authorize Phase 0 and Phase 1 implementation | **GO** |
| Authorize Phase 2 contract and custodian design | **GO** |
| Replace all native and browser execution paths immediately | **NO-GO** |
| Default to automatic pipeline layouts | **NO-GO** |
| Commission Flutter native GPU replacement now | **NO-GO** |
| Introduce Flow scheduling before deterministic custody validation | **NO-GO** |

**Final architect ruling:** Preserve the semantic source, consolidate graphics policy in portable interpreters, and restrict host execution to generic device operations. Retire Layout-2 when its replacement demonstrates lower maintenance cost while preserving the correctness guarantees already earned by v10.

*Read-only evaluation completed. All four Round 1 findings were read. Repository state and selected implementation claims were checked. No files were modified, no Git write commands were executed, and no new tests or performance benchmarks were run.*
