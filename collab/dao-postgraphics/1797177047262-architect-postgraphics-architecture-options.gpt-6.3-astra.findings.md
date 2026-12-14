Reviewed-By: gpt-6.3-astra
Thread-ID: 01a27021-0157-7143-a5a1-863fb03cd984
Prompt-Artifact: collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options.prompt.md
Stdout-Log: collab/dao-postgraphics/1797177047262-architect-postgraphics-architecture-options.gpt-6.3-astra.stdout.log
Round: 1

Completed-GMT: 2026-12-13 15:59:55 GMT
Completed-Local: 2026-12-13 22:59:55 Asia/Ho_Chi_Minh

# 1. Recommendation — HYBRID

**Adopt Option 3 as the architectural direction, with a single device-scoped composition and resource interpreter, while retaining Option 1 as the production baseline during migration.** Preserve `dao.postgraphics` as a semantic graphics language and introduce `dao.wgpu` as a local, data-oriented GPU execution vocabulary derived from WebGPU. Prove that this reduces the cost of introducing new graphics capabilities before retiring Layout-2.

The central architectural finding is that **the transformation tax comes from duplicated authority over meaning, not from the number of intermediate representations.**

Yang already establishes this distinction. A CST, a UAST, and target instructions can coexist without compromising the single source of truth, provided their derivation is explicit, their source remains retrievable, and each representation has a clearly restricted responsibility.

The same principle should govern graphics.

## What the repository actually establishes

There are four important corrections to the premises of the evaluation.

| Premise | Finding from landed code |
|---|---|
| Every host interprets Layout-2 | Jolt and the mock consume encoded commands. Web and Flutter already consume portable lowered structures directly. |
| v10 has one canonical shader implementation | Native Rust selects embedded WGSL and specializes it. Web has separate shader definitions. Flutter has its own GPU and software paths. |
| WebGPU provides a complete portable serialization contract | WebGPU provides the conceptual GPU vocabulary. A serializable representation still needs explicit resource identity, ownership, lifetime, submission correlation and host bindings. |
| All fixed binary layouts are architectural debt | Vertex, instance and uniform layouts remain necessary GPU implementation choices. The architectural debt arises when those choices become mandatory across unrelated workloads and independently maintained hosts. |

The first finding is especially consequential. The migration is smaller than a complete replacement of four binary protocol interpreters, but larger than replacing `binary.cljc`.

Relevant implementation evidence:

- [wgpu_renderer.cljc:1987](src/cljc/dao/postgraphics/wgpu_renderer.cljc#L1987) encodes a submission into `:cmd-bytes`.
- [wgpu.jolt:411](src/jolt/dao/postgraphics/wgpu.jolt#L411) injects the native surface slot and submits the encoded payload.
- [mock_wgpu.cljc:138](src/cljc/dao/postgraphics/mock_wgpu.cljc#L138) decodes those commands.
- [web.cljs:168–196](src/cljs/dao/postgraphics/web.cljs#L168) lowers the frame and passes the lowered result to WebGPU.
- [flutter.cljd:405–420](src/cljd/dao/postgraphics/flutter.cljd#L405) similarly consumes lowered frame structures.
- [context.rs:731–766](native/jolt-wgpu/src/context.rs#L731) selects embedded shaders and establishes fixed vertex layouts.

Consequently, **the principal target for elimination is duplicated graphics interpretation inside host implementations.** The binary encoding is a secondary concern.

---

# 2. Axiom-by-Axiom Evaluation

## 2.1 Foundational axioms

Grounded in [datom.world.md](docs/design/datom.world.md#L7) and [yang.preludes.md §2.1–§2.1a](docs/design/yang.preludes.md#L56).

| Axiom | Option 1 — v10 | Option 2 — Direct WebGPU | Option 3 — Refined two-layer |
|---|---|---|---|
| **Everything is a Stream** | Strong. Portable effects and correlated facts already establish a useful boundary. | Strong, provided GPU requests and asynchronous outcomes are explicit stream values. | **Strongest.** Semantic input, local lowering, device facts and alternative interpreters compose independently. |
| **Interpretation Creates Semantics** | Strong at the semantic layer. Weakened by graphics policy embedded independently in Rust, browser and Flutter interpreters. | Valid for GPU instructions, but loses a common graphics-level interpretation point. | **Strongest.** The same semantic source supports multiple independent interpretations, with the GPU representation derived under an explicit profile. |
| **Code and State are Datoms** | Good portable renderer state. Pipeline kinds and implicit host shader selection obscure part of the executable specification. | Good if shader code, descriptors and logical references are data. Native handles remain local. | **Strongest** if compiler configuration, shaders, resource descriptions and provenance are explicit, inspectable data. |
| **Everything is a Continuation** | Portable renderer state can suspend around host effects. Actual GPU execution remains local. | Weakest migration story when the application continuation directly depends on device-specific allocations and partially encoded passes. | **Strongest** when portable computation resumes from semantic state and reconstructs disposable device-local state. |

### The second axiom is decisive

The master architecture explicitly describes a `yin.vm` evaluator and a `dao.space.index` interpreter independently observing one medium. Their independence is load-bearing.

A graphics equivalent is:

```text
                    Semantic graphics stream
                              │
           ┌──────────────────┼──────────────────┐
           ▼                  ▼                  ▼
     GPU lowering       Canvas rendering     Vector export
           │
           ▼
    GPU execution data
           │
           ▼
      GPU terminal
```

Each interpreter owns its cursor. The GPU lowerer does not need to know that an exporter exists. The exporter does not need to understand GPU pipeline layouts.

Option 2 removes this shared graphics-level medium. Applications can still retain their original datoms, but each application must then independently provide whatever interpretation is needed for fallback rendering, export, inspection or interaction.

That recreates transformation work upstream.

### The Yang precedent

[Yang §2.1a](docs/design/yang.preludes.md#L73) establishes an important requirement that Option 3 should inherit.

An interpretation result must identify both its input and the interpreter that produced it.

For graphics, the analogous derivation record would include:

```clojure
{:source             source-address
 :lowerer            lowerer-revision
 :render-profile     profile-address
 :shader-set         shader-set-address
 :capabilities       capability-profile-address
 :output             derived-plan-address}
```

This is an illustrative projection, not a proposal to persist a record for every transient frame.

The architectural requirement is reproducible derivation where needed. Device handles, active render passes and swapchain images remain ephemeral host state.

## 2.2 Non-negotiable invariants

Grounded in [datom.world.md:24–32](docs/design/datom.world.md#L24).

| Invariant | Option 1 | Option 2 | Option 3 — Required refinement |
|---|---|---|---|
| **No hidden global state** | Existing explicit renderer state is a strength. Host registries require continued scrutiny. | Easy to accidentally introduce a global GPU device or resource table. | Explicit device context and resource ledger supplied by composition. |
| **No implicit control flow** | Submission and retirement are already substantially explicit. | Raw command ordering can conceal dependencies between independent producers. | Explicit frame membership, dependency ordering, admission and submission. |
| **No callbacks** | Existing correlated facts provide the right portable model. | Browser promises and native asynchronous completions must become stream facts. | Dedicated reverse fact streams with request IDs and epochs. |
| **No shared mutable state** | Portable state machine is a good foundation. | Multiple libraries manipulating one device registry would violate this. | One logical owner per device ledger. Producers emit immutable declarations. |
| **Separate interpretation and execution** | Partially compromised by host-selected graphics semantics. | Strong at the GPU boundary, weaker when every application combines scene interpretation with GPU planning. | Explicit semantic interpretation, GPU planning and terminal execution. |
| **Construct graphs explicitly from tuples** | Pass sequences are explicit, though some dependencies are encoded by convention. | An ordered command stream alone cannot express all cross-producer dependencies safely. | Explicit resource reads, writes, dependencies and frame membership construct the graph. |
| **Unitarity** | Satisfied when original semantic and asset sources remain available. | At risk if GPU commands become the only retained representation. | Preserve original source and derivation identity. GPU artifacts may be discarded and recreated. |

None of the three options is intrinsically prohibited by the axioms. Option 3 provides the most useful structure for satisfying all of them together.

## 2.3 `dao.stream` and `dao.stream.flow` invariants

The proposed Option 3 needs several corrections before it conforms to the actual Flow contract.

| Contract | Architectural consequence |
|---|---|
| Passive, payload-agnostic streams | Graphics ordering, frame completeness and resource semantics belong to interpreters. |
| Independent, non-destructive cursors | Canvas, GPU and export readers may independently observe the same retained semantic data. |
| Explicit identity and alias canonicalization | A device or surface must not acquire multiple logical owners through different stream aliases. |
| Non-blocking operations and bounded scheduling | Shader compilation, tessellation, uploads and fence waits must respect bounded execution or use independently driven stages. |
| Explicit fan-in | Round-robin and declaration-order scheduling provide no global ordering across independent arrivals. |
| Publication and retry semantics | A successfully appended command does not establish GPU acceptance. Accepted publication prefixes must never be replayed blindly. |
| Retention and gaps | A ringbuffer may carry complete snapshots or commands with explicit reconciliation. Arbitrary differential GPU commands cannot safely use snapshot adoption. |
| Explicit feedback | Internal cycles require declared feedback edges and satisfy local readability and settlement rules. External GPU responders use separate boundary ports. |
| Close authority and fault settlement | Flow lifecycle completion and attachment closure do not establish GPU completion. Outstanding device work requires separate settlement. |
| Process-local replay | Core Flow provides no durable recovery guarantee for device execution. Rebuild from retained sources after process or device loss. |

Sources: [dao.stream.md §Invariants](docs/design/dao.stream.md#L73), [Flow §Lowering and binding](docs/design/dao.stream.flow.md#L56), [§Bounded scheduling](docs/design/dao.stream.flow.md#L181), [§Retention](docs/design/dao.stream.flow.md#L214), [§Port completion](docs/design/dao.stream.flow.md#L255), and [§Close authority](docs/design/dao.stream.flow.md#L299).

A particularly important implication is that **Flow is a composition mechanism, not a graphics synchronization mechanism.** It cannot determine which draws belong in the same render pass or when a texture becomes safe to destroy.

## 2.4 The Trillion Dollar Problem

The architectural question is where authoritative meaning resides.

| Information | Recommended authority |
|---|---|
| UI structure, interaction and accessibility | `dao.gui` or application datoms |
| Authored paths, text and drawing intent | Semantic graphics source |
| Skeletal animation, PBR material and mesh attributes | Original asset and scene datoms |
| Video content, timing and color metadata | Media source and decoder facts |
| Shader behavior | Canonical shader source and explicit specialization profile |
| Device capabilities | Device-originated facts |
| GPU allocations and outstanding submissions | Device-scoped resource interpreter |
| Native pointers and platform objects | Local host terminal |

The existing architecture becomes expensive when the same fact must be authored or maintained in several places.

For example, a lighting convention currently needs consistency across portable rasterization, Rust WGSL, browser WGSL and Flutter shaders. Changing an opcode does little to solve that.

Conversely, compiling one authoritative path into several device-specific vertex buffers is a legitimate derivation. Retaining the path makes the buffers disposable.

**The objective should be one authoritative definition per fact, with as many derived representations as execution requires.**

---

# 3. Sharpest Risks & Stress-Test Findings

## 3.1 Option 1 — Continue v10

### Risk A — Pipeline kinds are becoming a closed graphics instruction set

The present design assigns graphics policy to pipeline kinds `0..23`, including distinctions for meshes, glyphs, gradients, clipping, post-processing and shadows.

The coupling spans:

- Semantic validation.
- Portable lowering.
- Pipeline configuration and binary encoding.
- Shader selection.
- Native resource binding.
- Browser pipeline creation.
- Mock validation.
- Capability negotiation.
- Cross-host fixtures.

See [v10 §1–§2](docs/design/dao.postgraphics.v10.md#L7) and [native context.rs](native/jolt-wgpu/src/context.rs#L727).

Consider introducing a skinned PBR mesh with tangents, joint indices, joint weights, multiple material textures and a joint transform buffer.

The existing fixed vertex and binding conventions would need substantial changes. Supporting an authored WGSL string alone cannot address a fixed vertex layout or predetermined bind-group structure.

The cost grows further as features interact. Skinning, instancing, shadows, alpha testing and material variants introduce combinations that a pipeline-kind enumeration handles poorly.

### Risk B — Cross-host semantic drift is already observable

This is concrete repository evidence, not a hypothetical concern.

[v10 §6](docs/design/dao.postgraphics.v10.md#L257) documents that native mesh shaders remap projected depth while WebGPU and the CPU raster use the projected depth directly.

The native implementation still contains the transformation in [mesh_unlit.wgsl:14](native/jolt-wgpu/src/mesh_unlit.wgsl#L14).

The documented consequence includes geometry appearing in front of the near plane and incorrect occlusion.

This is precisely the transformation tax Sonny is concerned about. One mathematical convention has acquired multiple independently maintained implementations.

No new binary protocol by itself fixes this. Canonical shader ownership and common conformance tests do.

### Risk C — The semantic graphics layer could become a second game engine

Extending `:draw3d/mesh` indefinitely would eventually require decisions about:

- Animation channels and interpolation.
- Skinning and morph targets.
- Material graphs.
- Texture coordinate sets.
- Scene hierarchy.
- Physically based lighting.
- Video decoding and synchronization.
- Compute workloads.

Those domains already have independent sources of meaning. Translating every feature through a mandatory `dao.postgraphics` representation would create a bottleneck.

**Verdict:** Retain v10 for its proven scope. Stop treating its current pipeline vocabulary as the universal growth path.

---

## 3.2 Option 2 — Direct WebGPU-as-Data

### Risk A — The promise of zero bespoke ABI is unattainable

Even with exact WebGPU descriptor correspondence, a data-oriented terminal still needs to answer questions such as:

- How does a portable value identify a buffer?
- Which device epoch owns it?
- How does one command reference an encoder created earlier?
- When is a surface texture acquired?
- How are asynchronous failures correlated?
- Which bytes are owned by the producer after publication?
- How does a consumer recover from a missing creation command?
- How are resource references invalidated after device loss?

These are contracts of the data representation and its execution environment.

The proposed 24–26 operations could form a useful initial subset. They should not be mistaken for a complete implementation of the WebGPU object model.

The more realistic objective is:

**Zero application-specific pipeline kinds in the GPU terminal, with a deliberately small serialization and lifecycle contract.**

### Risk B — GPU commands discard useful semantic information

Once an authored path becomes indexed triangles, the GPU stream cannot reliably recover:

- The original Bézier curves.
- Stroke construction intent.
- Text content and shaping relationships.
- Interaction targets.
- Document structure.
- Alternative rendering resolution.

A zoom operation may require new tessellation. An SVG exporter requires vector structure. Accessibility requires semantic information that even `dao.postgraphics` may not retain.

Option 2 remains attractive for specialist GPU programs whose authoritative input already exists elsewhere. It is a poor universal replacement for a shared drawing language.

### Risk C — Remote GPU execution couples producers to consumers

A remote stream of raw GPU commands may depend on:

- Native or browser device limits.
- Buffer alignment.
- Texture formats.
- Compression support.
- Surface configuration.
- Cached resource identity.
- Device-loss history.

Different clients may require different derived command streams for the same authored scene.

This undermines efficient heterogeneous fan-out.

However, Option 3's bandwidth claim must also be qualified. Semantic commands are often compact, but image payloads, font atlases, complex geometry and video still consume bandwidth. A repeatedly transmitted semantic scene can be more expensive than a cached GPU buffer plus a small transform update.

The WAN policy should favor reusable source data and explicit references, with measured exceptions for efficient derived assets.

### Risk D — The application ecosystem becomes the new duplication point

Without a shared semantic layer, multiple applications may independently implement paths, text, clipping and fallback rendering against WebGPU.

That recreates the same problem at the library level.

**Verdict:** Adopt Option 2 as a supported specialized lowering route within Option 3. Do not make it the sole public graphics model.

---

## 3.3 Option 3 — The pass-composition problem

This is the most serious flaw in the original Option 3 proposal.

The following topology is architecturally unsafe:

```text
postgraphics lowerer ───┐
glTF lowerer ───────────┼──► shared GPU command stream
video lowerer ──────────┘
```

Even if each producer emits individually valid operations, Flow cannot guarantee globally valid GPU execution.

For example:

```text
UI       begin-pass, clear color
glTF     begin-pass, clear depth
UI       set-stencil-reference
video    replace color attachment
glTF     draw-indexed
UI       end-pass
```

The problem persists if individual command sequences are published atomically. Whole passes can still overwrite attachments, disagree on depth conventions, consume incomplete resources or present the same surface twice.

### Required refinement — A single composition interpreter

```text
                     Authoritative source streams

       dao.gui              glTF scene              Media
          │                     │                     │
          ▼                     ▼                     ▼
   dao.postgraphics       glTF lowering         Video lowering
          │                     │                     │
          └──────────────┬──────┴─────────────────────┘
                         ▼
              Device composition interpreter
              • Frame membership and order
              • Resource dependencies
              • Attachment compatibility
              • Capability admission
              • Budget and residency
              • Submission and retirement
                         │
                         ▼
                 Local dao.wgpu batches
                         │
                         ▼
                 Host GPU interpreter
                         │
                         ▼
                 Correlated GPU facts
```

The device composition interpreter owns the authority to produce final executable submissions.

Sibling producers emit independent contributions with explicit inputs, outputs and constraints. They may provide fully specified WebGPU pipeline descriptors and draw instructions without independently owning presentation or shared resources.

An illustrative contribution:

```clojure
{:frame/id 421
 :stage/id :scene/opaque
 :target :frame/color
 :depth-stencil :frame/depth
 :reads #{:mesh/vertices :material/albedo}
 :writes #{:frame/color :frame/depth}
 :after #{:frame/clear}
 :commands [...]}
```

This introduces a small amount of composition vocabulary. That is justified because dependency and ownership information cannot be inferred safely from unrelated asynchronous command arrivals.

The vocabulary must remain generic. Introducing `:pbr-pass`, `:msdf-pass` or `:video-pass` as mandatory terminal kinds would recreate Layout-2's growth problem.

### Frame admission

Each composed frame should have an explicit membership and readiness policy.

For a UI-over-video-with-3D workload:

| Stage | Required behavior |
|---|---|
| Video | Select an available decoded frame according to presentation time. |
| 3D | Render against the declared color and depth attachments. |
| UI | Preserve the intended ordering and stencil behavior. |
| Composition | Resolve attachments and present exactly once. |

The compositor must know whether a missing video frame means reuse, skip or reject. It cannot derive that decision from whichever input stream happened to produce an event first.

Preserve v10's existing **whole-frame capability admission before resource creation**, documented in [§2.5](docs/design/dao.postgraphics.v10.md#L108).

---

## 3.4 Residency, retirement and device loss

The v10 state machine is one of the most valuable results of the work already completed.

It should survive the architectural transition.

The existing design correctly distinguishes several events that are easy to conflate:

| Event | What it establishes |
|---|---|
| Stream append accepted | The stream writer accepted the value. |
| Frame submitted | Submission acceptance and persistent-target revision commitment under the v10 contract. |
| Frame presented | A presentation outcome. |
| Submission completed | Fenced resources may be retired through the completion watermark. |
| Device lost | The current device epoch is invalidated. |

See [v10 §2.2–§2.3](docs/design/dao.postgraphics.v10.md#L85), [wgpu_renderer.cljc:2426](src/cljc/dao/postgraphics/wgpu_renderer.cljc#L2426) and [wgpu_renderer.cljc:2683](src/cljc/dao/postgraphics/wgpu_renderer.cljc#L2683).

### Required ownership model

| Resource or decision | Owner |
|---|---|
| Logical geometry and material definitions | Domain lowerer |
| Physical allocation and aggregate budget | Device resource interpreter |
| Shared depth, stencil and color attachments | Frame composition interpreter |
| Resource pinning and eviction | Device resource interpreter |
| Submission sequence and completion watermark | Device-scoped submission interpreter |
| Surface configuration and acquisition | Host terminal under explicit requests |
| Native resource handles | Host terminal |
| Decoder frame release | Media integration coordinated with GPU completion |

These can be functions operating over one explicit immutable device state value. They need not become separate mutable service objects.

### Failure scenario

Suppose the video producer owns three decoded texture frames, the UI producer owns a font atlas, and the 3D producer owns shadow maps.

If each independently manages its own budget, all three can remain individually within budget while collectively exhausting the device.

If each independently retires work, one producer can release a texture that another producer is still sampling.

Therefore:

- Every physical allocation must appear in one device-scoped accounting model.
- Every submission must pin its complete referenced resource set, including cache hits.
- Unknown acceptance must preserve pins and invalidate uncertain target revisions.
- Device loss must invalidate the epoch without pretending the work completed.
- Reconstructible resources must be recreated from source.
- Unfenced execution must retain the existing conservative restrictions.

This is single ownership without shared mutable state.

### A ringbuffer is particularly dangerous here

A retained entry such as:

```clojure
[:draw-indexed 1024]
```

has no independent meaning if the consumer missed pipeline creation, buffer uploads or bind-group construction.

Under [Flow §Retention](docs/design/dao.stream.flow.md#L214):

- Use `:complete` for authoritative incremental allocation and execution records requiring full coverage.
- Use `:evicting-snapshot` only for self-contained snapshots.
- Use `:evicting-command-with-reconcile` when explicit gap recovery exists.

A local memory log also requires a deliberate lifetime strategy. An indefinitely retained per-frame GPU command history would itself become a resource leak.

I would start the prototype with complete-retention streams of bounded session lifetime and introduce eviction only after recovery semantics are tested.

---

## 3.5 Jolt, Chez Scheme and FFI marshaling

The existing Jolt implementation provides a useful cost baseline.

[wgpu.jolt:100–111](src/jolt/dao/postgraphics/wgpu.jolt#L100) allocates native storage, copies payloads and frees storage around calls. [Lines 394–413](src/jolt/dao/postgraphics/wgpu.jolt#L394) show the current resource operations and batched submission.

Replacing a compact command buffer with hundreds of nested descriptor maps and individual FFI calls could significantly regress performance.

This should be addressed through separation of **logical representation** and **physical encoding**.

| Frequency | Recommended representation |
|---|---|
| Device initialization | Explicit capability and configuration maps |
| Shader creation | Content-addressed WGSL source |
| Pipeline creation | Declarative immutable descriptors |
| Resource creation | Cached logical descriptors and IDs |
| Geometry and texture upload | Contiguous bulk bytes |
| Per-frame commands | Batched, compact device-local encoding |
| Completion and errors | Correlated fact maps |

A WebGPU-shaped command model is compatible with a compact binary FFI transport.

There is no architectural reason to require Rust to parse EDN maps or Chez Scheme to construct a native object graph for every draw.

### What should disappear

- Terminal knowledge of `MESH_LIT`, `fs_glyph` and `fs_shadowed`.
- Terminal decisions about lighting conventions.
- Built-in assumptions that every vertex occupies 48 bytes.
- Binding layouts inferred from graphics-specific pipeline numbers.

### What may legitimately remain

- Numeric command tags for efficient dispatch.
- Native descriptor codecs.
- Batched submission buffers.
- Versioned binary compatibility.
- Resource identifiers.
- Host-specific pointer and lifetime management.

A generated or mechanically derived codec may ultimately be preferable. That decision should follow measurements.

**Do not make removal of every custom binary encoding an acceptance criterion.** That would discard a useful optimization while leaving the underlying ownership problem unresolved.

---

## 3.6 Flutter and non-WebGPU hosts

Option 3 does not eliminate the need for Flutter-specific integration.

The landed [Flutter capability map](src/cljd/dao/postgraphics/flutter.cljd#L55) explicitly declines:

- GPU completion events.
- Blocking drain.
- Interleaved 2D/3D ordering.
- Stencil clipping.
- MSDF glyph rendering.
- Custom font atlases.
- Region texture writes.
- Layout-2 post-processing.
- LRU eviction.

These limitations cannot be removed by changing the portable command representation.

A future native GPU bridge must establish:

1. Device and surface creation ownership.
2. Texture sharing or presentation integration with Flutter.
3. Thread and execution ownership.
4. Synchronization between rendering and Flutter consumption.
5. Resize, teardown and device-loss handling.
6. Actual completion evidence for resource retirement.
7. Whether presentation incurs additional GPU or CPU copies.

A Flutter texture registry entry alone establishes none of the required resource-retirement guarantees.

### Recommended host strategy

| Host | Direction |
|---|---|
| Native Jolt | Existing Rust `wgpu` implementation, progressively generalized. |
| Browser WebGPU | Direct interpretation of shared GPU descriptors and canonical shaders. |
| Browser Canvas2D | Preserve semantic fallback. |
| Flutter Canvas/software | Preserve semantic or lowered-structure fallback. |
| Flutter native GPU bridge | Separate experimental integration with independently demonstrated synchronization. |
| Mock | Preserve deterministic portable validation and event simulation. |

Flutter should not block the initial architecture experiment. It should also receive no unsupported parity claims.

---

## 3.7 Specialized 3D and video workloads

### glTF, PBR and skeletal animation

The source model should remain the original asset and its authored semantic data.

A specialized lowerer can derive:

- Vertex layouts matching available attributes.
- Index buffers.
- Material bindings.
- Joint transform storage.
- Animation-dependent updates.
- Shader variants.
- Device-compatible texture representations.

It can contribute to the same composed frame without translating its complete scene into `:draw3d/mesh`.

Retain `:draw3d/mesh` as a convenient portable facility for its existing scope. It does not need to become a complete asset interchange format.

### Real-time and VOD video

Video is the strongest counterexample to the idea that WebGPU alone solves the terminal problem.

Video involves at least three distinct responsibilities:

```text
Encoded media
      │
      ▼
Decoder and media timeline
      │
      ▼
Decoded frame / planes / external texture
      │
      ▼
GPU conversion and composition
```

The GPU vocabulary can express much of the conversion and composition work. Decoder integration, borrowed texture lifetime, presentation timestamps, color metadata and frame release still require explicit media and host contracts.

The media producer should publish a logical frame reference with timing, color and ownership facts.

The host may realize it through a local external texture or uploaded planes. The compositor must retain the frame until its dependent GPU work has safely completed.

The portable contract should admit both routes. An external texture reference must never be treated as a portable, indefinitely replayable asset.

---

# 4. Recommended Path Forward

## Phase 0 — Stabilize the approved v10 baseline

**Keep v10 r7 as the production compatibility contract.**

Complete outstanding correctness work, especially:

- The documented native depth convention discrepancy.
- Existing submission, persistent-target and retirement correctness gates.
- Host capability accuracy.
- Existing cross-host verification obligations.

Preserve the current tests and fixtures.

Freeze speculative expansion of Layout-2 pipeline kinds for PBR, skinning, compute and video until the architectural prototype supplies evidence.

There is no justification for rewriting the existing path tessellator, typography implementation or working Canvas fallbacks.

## Phase 1 — Establish canonical shader and descriptor ownership

This is the lowest-risk architectural improvement and should precede a wholesale transport change.

Choose one existing pipeline, preferably the unlit textured mesh, and derive from one portable definition:

- WGSL source.
- Vertex layout.
- Binding requirements.
- Uniform layout.
- Depth convention.
- Color-output specialization.

Execute it on native Rust and browser WebGPU.

The initial success criterion is simple:

**A shader behavior change should require one authoritative source change and no independent host shader rewrite.**

This phase can retain Layout-2 underneath.

It also establishes whether `wgsl.cljc` can evolve into the actual shared shader authority. Its present existence alone does not establish that property.

## Phase 2 — Prototype a restricted `dao.wgpu` data vocabulary

Create an experimental, versioned subset covering:

- Buffer and texture creation.
- Buffer and texture upload.
- Samplers and views.
- Shader modules.
- Vertex and binding layouts.
- Render pipelines and bind groups.
- Render passes.
- Draw and indexed draw.
- Submission.
- Completion, error and device-loss facts.

Add compute when a real workload exercises it.

Avoid attempting a complete transcription of the WebGPU API before the execution model is demonstrated.

Use the existing Rust `wgpu` implementation and browser WebGPU as the first two execution targets.

### Three required prototype workloads

| Workload | Architectural question |
|---|---|
| Existing vector UI with stencil clipping and MSDF text | Can existing portable lowering survive without terminal pipeline-kind knowledge? |
| A skinned, textured PBR mesh | Can a substantially new vertex and binding layout execute without graphics-specific host modifications? |
| YUV video planes composited with UI and 3D | Can independent producers safely share attachments, timing and resource retirement? |

Start video with explicit plane uploads to isolate GPU composition. Test external texture integration separately.

## Phase 3 — Extract the device-scoped composition and residency interpreter

Refactor the proven portions of `wgpu_renderer.cljc` into reusable device policy.

The desired conceptual interface is:

```clojure
(step device-state input-fact)
;; => [next-device-state emitted-effects]
```

Its responsibilities should include:

- Capability negotiation.
- Frame assembly and validation.
- Resource dependency resolution.
- Aggregate budget enforcement.
- Physical resource planning.
- Pass ordering and attachment selection.
- Submission admission.
- Pinning and retirement.
- Device-loss reconstruction.

The host interpreter remains responsible for actual GPU objects and operations.

Test this independently using deterministic traces through the mock.

Critical cases include:

- Two producers referencing the same physical texture.
- A delayed video frame.
- A stale surface epoch.
- A missing resource creation record.
- A submission with unknown acceptance.
- A reordered completion watermark.
- Device loss during a pending frame.
- A rejected mixed-capability frame.
- A Flow publication failure after an accepted prefix.
- Composition shutdown with work still in flight.

## Phase 4 — Measure before changing the default

Compare the generalized backend against Layout-2 on identical hardware and workloads.

| Metric | Proposed decision gate |
|---|---|
| Visual correctness | Existing exact and tolerance-based verification gates continue to pass. |
| Host extensibility | New material and vertex layouts require no application-specific Rust or browser terminal branches. |
| Shader authority | Shared GPU behavior originates from one canonical definition. |
| CPU submission cost | No more than 10% regression in representative steady-state workloads, subject to agreed performance budgets. |
| Frame latency | No material deterioration in p95 and p99 frame time. |
| FFI traffic | No unbounded per-draw descriptor allocation or crossing growth. |
| Resource accounting | Existing retirement guarantees hold across all contributing producers. |
| WAN portability | One source stream can feed distinct device capability profiles without sender-side GPU specialization. |
| Recovery | Device recreation and stream-gap tests reconstruct valid execution from retained authoritative data. |

The numerical CPU threshold is my proposed engineering gate, not an existing repository requirement or a measured result.

## Phase 5 — Migrate incrementally

Once the preceding gates pass:

1. Make generalized GPU lowering available alongside Layout-2.
2. Route new specialized workloads through the generalized path.
3. Migrate existing pipeline families individually.
4. Retain semantic fallbacks independently.
5. Deprecate Layout-2 only when its remaining consumers and compatibility obligations permit removal.

Avoid maintaining both graphics execution architectures indefinitely. Dual execution is a migration technique with explicit exit criteria.

---

## Decision criteria that would change my recommendation

| Finding | Decision |
|---|---|
| The product remains primarily 2D UI with limited existing 3D, and generalized workloads are speculative | **Option 1.** Continue v10 and consolidate shader ownership. |
| The generalized backend materially increases submission cost even after reasonable batching and caching | Retain compact Layout-2 or a similarly optimized local encoding for performance-critical execution. |
| Applications become exclusively GPU-native and retain independent authoritative scene data, with no shared drawing-language requirement | **Option 2** becomes reasonable for those applications. |
| Canvas, export and heterogeneous remote interpretation remain strategic requirements | Preserve the semantic layer of **Option 3**. |
| PBR, skinning and video work across native and browser terminals without workload-specific host changes | Accelerate migration toward **Option 3**. |
| Flutter cannot establish reliable native GPU synchronization | Preserve Flutter semantic fallback and explicitly restrict unsupported GPU capabilities. |
| Composition repeatedly requires application-specific pipeline decisions inside the terminal | Reconsider the proposed `dao.wgpu` boundary before further migration. |

## Final architectural ruling

I would approve the following direction:

| Component | Ruling |
|---|---|
| `dao.postgraphics` semantic graphics vocabulary | **Retain.** |
| Portable path, font, validation and lowering algorithms | **Retain and reuse.** |
| GPU residency and retirement state machine | **Retain and generalize.** |
| Layout-2 as current production transport | **Maintain during transition.** |
| Layout-2 as the universal future graphics vocabulary | **Reject.** |
| Additional application-specific terminal pipeline kinds | **Freeze pending prototype evidence.** |
| `dao.wgpu` as a local WebGPU-shaped data vocabulary | **Approve experimental implementation.** |
| Independent producers writing directly into one executable GPU command stream | **Reject.** |
| Single device-scoped composition and submission authority | **Require.** |
| Shared canonical GPU shader definitions | **Prioritize immediately.** |
| Flutter and Canvas semantic fallbacks | **Preserve.** |

**The architectural destination is one authoritative source per domain, many independently composable interpretations, and disposable device-specific execution artifacts.**

That is the graphics equivalent of Yang's interpretation model and the strongest application of *The Trillion Dollar Problem* to `datom.world`.

---

*Evaluation scope — Read-only review of the specified design documents and relevant landed implementation paths. No files were modified, no Git write commands were executed, and no tests or benchmarks were run. Performance thresholds and the proposed migration architecture are recommendations awaiting experimental validation.*
