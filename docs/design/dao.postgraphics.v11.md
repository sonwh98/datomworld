# dao.postgraphics v11 — Visual IR, Yang compilers and WGPU terminals

**Revision 2.1 · Owner-approved compiler framing · Architecture proposal for Owner and Architect review · 14 December 2026 · inspected baseline `4d076c6d`**

The durable interface is a description of a visible world, including its interaction geometry, time and intended appearance. A display, an accessibility reader and an exporter can disagree about which work is necessary while agreeing about that world. Only the selected GPU branch knows about passes, shaders and device lifetime.

Adopt the [four-architect Hybrid / Refined Option 3 decision](../../collab/dao-postgraphics/1797177047262-mob-record-postgraphics-architecture-options.md) for execution. Start Layer 1 afresh. Keep the running baseline isolated until replacement gates pass. No existing packet, compatibility reader, dual-write path or transcoder enters v11. All module moves and gates below describe future implementation work.

## 1. Yang as a stream compiler

Yang traditionally houses syntax frontends (syntax → Yin UAST). This design widens its charter to **pure `dao.stream`-to-`dao.stream` compilers (IR_A → IR_B)**. The transforms are pure. Drivers own cursors, append operations and scheduling. The universal visual IR plays the role of Yin UAST for graphics. `yang.postgraphics.wgpu` compiles it to the command vocabulary of `dao.nao.wgpu.stream`. Any terminal implementing the negotiated WGPU contract can execute that stream without a graphics frontend.

```text
Yang       source → CST → semantic UAST → domain preludes → stream transformers → target ISA
Graphics   source → CST → visual IR     → domain preludes → stream transformers → target IR
```

A frontend preserves syntax, source ranges, authored order and asset references. A direct datom producer may supply the structured input without parsing text. Elaboration binds names and units under a pinned profile to form a root. As in [Yang §2.1–2.2](yang.preludes.md), profile selection participates in elaboration. The prelude column denotes the resolved definitions available for interpreting that root. It does not imply a second parse. Re-pin a descriptor to derive another interpretation of the same source. The compiler uses existing Yang stage and catalog conventions without adding VM instructions or changing the linker.

**Three orthogonal algebras.** World describes an observer-independent scene at pinned revisions. Observation and composition select a view and derive an ordered plan. Device custody reduces generic plans and host facts to batches. These algebras describe meaning and ownership. The three implementation layers below put the declarative part of Observation beside World and its target-specific composition in Yang. Physics advances independently and publishes inputs to World. One World can serve two headsets, a desktop and an exporter without sharing a viewer or device.

[datom.world](datom.world.md) gives four implementation tests.

* **Everything is a Stream.** Source, configuration, clocks, capabilities, frame decisions, commands and observations have explicit inputs and cursors. Only installed local terminals perform I/O.
* **Interpretation Creates Semantics.** A node names a definition. The selected closure supplies its meaning. A target consumes only the projection it can honor.
* **Code and State are Datoms.** Definitions, plans, scheduler state and resource claims are values. Archive authoritative programs, profiles, assets, transaction logs and selected clock/input captures in `dao.jing`. Derived frame, pose and render snapshots are bounded and evictable. Recompute from retained inputs when available. Recording every frame requires explicit capture policy.
* **Everything is a Continuation.** A suspended stage saves input identity and cursor, root, profile, next slot, pending outputs and outstanding request IDs. Resume on explicit facts. Migrating to another device rebuilds from source after fencing the old owner. A pointer, live lease or native stack cannot migrate.

The six invariants have checkable consequences. (1) Inject all providers and budgets, with no hidden registry. (2) Name waits, deadlines and fallback edges explicitly. (3) Convert host callbacks into events before reentry. (4) Assign one owner to each mutable host table and one writer to each device history. (5) Separate interpretation, admission and execution. (6) Construct every edge from ordered children, references, dependencies or declared stream ports. Unitarity additionally requires that a filtered node remain retrievable through its source derivation. A live input that cannot be archived records its identity, interval and replay limitation. Never promise reproducible pixels from a time stamp alone.

## 2. Layer 1 — Universal semantic visual IR

```text
1  dao.gui.compiler / scene authors / physics revisions
      → dao.postgraphics.world  +  dao.postgraphics.view  +  semantic profile
             ├─ independent query cursor → dao.postgraphics.query
             ├─ independent compiler cursors → Yang interaction / a11y / software
             └─ yang.postgraphics.wgpu inputs
2                 sealed definitions → yang.stage transforms → static artifacts
                  World + Observation + cadence + artifacts + telemetry
                                → yang.postgraphics.wgpu.composer
                  independent physics kernel → compute compiler ──┐
                                ↓                               ↓
3                 dao.nao.wgpu.stream logical command plans (separate ports)
                                → dao.nao.wgpu.custodian ← host facts
                                → :local/wgpu-cmds → selected WGPU terminal
                                  :local/wgpu-facts ← native / web / headless / remote
```

Layer 1 owns semantic visual schemas, clocks, query semantics and immutable values, referencing immutable field revisions published by external producers such as `dao.engine`. Neither World nor Observation imports a target compiler, device API, shader language or host window type. Layer 2 owns target selection and compilation. Layer 3 owns physical realization and execution. Dependencies point from Yang to the two data contracts. Neither contract requires Yang or the other contract.

**Compute namespace and dependency boundary.** `dao.nao` is the general compute umbrella. Portable WGPU compute and rendering live in `dao.nao.wgpu.*`, alongside possible future CUDA or ROCm backends. Layer 3 has **zero direct or transitive dependency** on `dao.postgraphics.*`, `yang.*` or the higher-level `yin.vm` and vLLM inference modules described in [dao.nao](dao.nao.md). Namespace ancestry creates no runtime dependency. Any compute or graphics compiler can independently target the stream contract.

### 2.1 Values, identities and admission

The following EDN uses readable aliases such as `:asset/fox` and `:hash/ui` for immutable addresses in a fixture manifest. Resolve and verify them before admission. Examples are fragments, with referenced assets and installed definitions supplied by the enclosing closure. Maps are convenient projections of datoms `[e a v t m]`. An optional `dao.space` index observer projects canonical Jing roots on demand. Scope entities as `[root-addr node-id]`, for example `[[:root/menu :card] :children [[:root/menu :panel] [:root/menu :label] [:root/menu :action]] 71 {:origin :src/card}]`. Children are one ordered vector of scoped references. Nested style and skin maps remain atomic values unless the schema declares reference attributes, target root and cardinality. Source scope belongs to the interpreter.

```edn
{:dao.postgraphics/world :root/menu :frame 71 :dao.postgraphics/profile :profile/menu
 :clocks {:master :clock/audio :anchor-us 2002000
          :clock/audio {:tick 96096 :hz 48000}
          :clock/app {:tick 120120 :hz 60000}
          :clock/physics {:tick 240 :hz 120 :alpha 0.24}
          :clock/media {:tick 180180 :hz 90000 :rate [1 1] :generation 9}}
 :space {:id :space/main :units :dp :origin :top-left :extent [800 600]}
 :roots [:card] :definitions [:asset/arc :font/ui] :source :src/menu}
```

At the common master anchor each tick is a simultaneous reading. Advance by elapsed master seconds × Hz × rational playback rate (default one). Re-anchor on seek, pause or rate change. Physics alpha in [0,1) blends explicitly pinned adjacent samples with one tick of display lag. Tracking extends this mapping only in Observation.

Each node has `:id` and a qualified `:op/kind`. Structural children are ordered, local references resolve uniquely, and instances refer to immutable prototypes with explicit overrides. Derive occurrence identity from root, ordered instance path and node ID. Reject cycles in composition, skin ancestry and same-tick evaluation. Temporal inputs must already resolve to immutable revisions. A profile declares units, numeric precision, working color space, defaults, extension schemas, invariants, exports and a transitive `:requires` DAG. Verify hashes, dependencies and compatible exports before use. Conflicting bindings require an explicit alias or selection. Install a new namespace by supplying a verified descriptor and interpreter binding. Core never switches on a closed domain list. Data referencing code confers no execution authority.

Use [dao.jing.cbor](dao.jing.cbor.md) via `dao.jing/canonical-bytes` and the [hash registry](dao.jing.hash-registry.md) exclusively. Kind and version are ordinary fields. Mint `:segment/<alg>-<hex>` addresses with BLAKE3-256 by default. Before encoding graphics values on every host normalize −0.0 to +0.0 and integral floats to exact integers, including zero. Reject numeric literals outside the safe integer magnitude 2^53−1, nonfinite values and duplicate normalized keys. Nonintegral reals use binary64. Preserve original syntax separately. Jing's signed-zero encoding remains unchanged.

Use a Merkle DAG. Intern immutable nodes by identity and resolved profile/defaults, hash local facts plus ordered child and asset addresses, and verify canonical equality on digest hits from distinct values. Fail closed on unequal bytes. Chunk wide vectors into bounded branching trees. Given a persistent input and explicit change set, revalidate only dirty subtrees, dependent constraints and ancestor paths. Limit digest work to those changes when hashing is required.

**Authoritative identity.** Before publishing an authoritative root, committing an archival capture or replay checkpoint, minting a cache key or replicating remotely, compute the complete incremental Merkle digest using `dao.jing/canonical-bytes` and BLAKE3-256. Resolve sealed fields to canonical content including type, shape and ordered normalized values. Exclude storage addresses and scratch capacity. Reusing verified child digests must yield exactly the same root as a full canonical rebuild.

**Ephemeral local publication.** A 120 Hz producer may immediately publish a sealed immutable structure and field revisions after validation, without synchronously serializing or hashing transient float arrays. Use a producer-generation-scoped immutable revision reference until the canonical address is needed. Never use that reference as a content hash or persistent identity. Compute the same digest lazily from the pinned values on demand or off the display path. Pin dependencies through snapshot leases, pending attempts and digest work. Bound outstanding work and release pins on settlement. Materialize the address before any authoritative use above or indexing in `dao.space`.

**Single-owner assembly.** Within one producer tick, batch spawns and despawns in Clojure transients and write locally owned typed f32 scratch buffers for transforms, poses, joints and parameters. Finalize structural collections with `persistent!`. Seal buffers by exclusive ownership transfer with all writable aliases revoked, or copy into immutable storage. Publish only immutable values and versioned references. No transient, mutable handle or writable view crosses a publication boundary. Reuse storage only after all leases and device readers retire.

Admission returns a value or a diagnostic with stage, source, node path, requirement, reason and available evidence.

1. Structural validation checks finite typed values, ranges, graph closure, references, clocks and declared complexity budget. An unknown definition can round-trip opaquely. Evaluating it requires resolution.
2. Semantic validation checks the profile contract, including colors, lengths, path grammar, channel cardinality, valid poses and temporal dependencies. Reject malformed meaning independently of device availability.
3. Each sink proves coverage of its entire requested projection, including ordering, combinations, output space and limits, before visible effects. Semantic descriptors include `:vector/rich-styling`, `:text/outlined`, `:scene/multilayer-pbr`, `:spatial/stereo-views` and `:media/live-frames`, parameterized by supported spaces, fidelity and ranges. An observer declares exactly what it observes. A display cannot silently skip unsupported content. A policy-approved approximation yields a distinct derived root and diagnostic. Otherwise refuse the frame, preserving the last presented geometry.
4. Lowerers separately check physical feasibility against the current terminal facts. Host failures stay on local facts. Changing adapter must never change semantic validity.

### 2.1.1 Portable profiles and contributor interface

```edn
{:dao.postgraphics/profile
 {:version 1 :requires [:hash/base] :default-color-space :linear-srgb
  :capabilities #{:scene/multilayer-pbr} :limits {:nodes 100000 :loop-bound 64}
  :features {:material/coat :optional :scene/skin :required}
  :models {:material/metallic-roughness :hash/pbr :material/velvet :hash/velvet}
  :contributors [{:domain :scene :schema :hash/scene-schema
                  :module :hash/scene-module :exports {:validate :scene/check
                   :observe :scene/query}}]
  :fallback {:default :refuse :material/coat [:derive :hash/no-coat]}}}
```

Require these fields, allowing empty collections. Resolve each export against its addressed module, role, signature and declared dependencies before binding. Intersect limits and feature gates with sink evidence. Missing required support fails. Optional downgrade requires authorized derivation and a fresh coverage check. The profile-local model map is extensible. The profile declares semantic exports only. A separate Layer 2 manifest binds model addresses to approved implementations and supplies the lowering role. Changing a target binding changes derivation provenance, never the World. Contributors receive immutable occurrence, profile and explicit context. Validators return diagnostics, observers return facts, and compiler contributors return ordered segment descriptors, dependencies and complete fragments. No contributor receives device IDs, ambient effects or a shared writer.

### 2.1.2 Boundary with the Layer 2 compiler

Layer 1 references model definitions by address. The following admission rules apply to the Yang target branch only. P2–P4 support parameterized models from pinned portable `.cljc` generator manifests. A model references an inspectable, typed, first-order `yin.vm` UAST definition per [ADR 0002](adr/0002-share-governed-computation-not-data.md). The manifest binds definition hash, vocabulary revision, CPU evaluator and generator revision. Arbitrary user code compilation is deferred. A new scattering model needs a verified definition and approved binding.

Statically admit only constants, typed field reads within declared bounds, fixed-size vectors and matrices, pure arithmetic, comparisons, selection, declared texture sampling and bounded folds. Inline acyclic named calls. Prove literal or specialized loop bounds, total work and fixed output size. Reject recursion, dynamic allocation, captured functions, indirect calls, effects and unproven indexing. Track uniformity through branches and loops. Reject implicit derivatives or barriers in divergent control and derivative use outside legal stages. Emit typed WGSL expressions in dependency order with explicit precision and bounded loops. Verify generated interfaces and parity against the CPU definition. Specialize by graph and manifest hashes, entry/stage, attribute signature, precision, uniformity variant, feature set and typed constants. Runtime values remain bindings. Include this key in §6.1 pipeline identity.

### 2.2 Negative contract

Test these exclusions at the schema boundary, including nested extension payloads. Domain definitions must explain an observable result independently of one execution strategy. Reject attempts to tunnel commands through metadata. The following are audit counterexamples only.

| Excluded from Layer 1 | Proper owner |
|---|---|
| `:wgpu/unsupported`, C code `-8`, implementation feature bits such as `:layout-2-post`, `:msdf-glyph`, `:stencil-clip`, `:instanced-2d`, `:write-texture-region` and `:lru-eviction` | Local admission and terminal diagnostics |
| `:target/push`, `:rgba16f`, `:rgba32f`, `:sample-count 4`, `:target/resolve-to`, `:target/load`, `:target/mipmap`, `:target/persistent?`, `:target/expected-revision` | Custodian attachment plan and revision ledger |
| `:ssao-r1`, `:taa-resolve-r1`, `:tonemap-reinhard-r1`, `:camera3d/jitter`, `:camera3d/set-v5`, `:state/depth-test`, `:depth-write`, `:lighting-enable` | Camera and material lowerers select algorithms and pipeline state |
| `:atlas/kind`, alpha/MSDF selection, `:atlas/px-range`, `:atlas/pad-px`, glyph UV rectangles, `[:atlas id gen]` or requiring MSDF for a positive halo | Text realization below the semantic boundary |
| `:transform-mode`, `:local` versus `:screen-aa` as a geometry strategy, GPU `:resource/id`, 48-byte instance mirrors or a stencil-depth ceiling at 255 | Geometry, batching and clip planners |
| `:xr/multiview-begin`, `:platform-view` splits, OS handles or upward requires on `dao.gui.event` | XR lowerer, surface adapter and independent event observer |

## 3. Layer 1 domain definitions and their interpretations

### 3.1 Layout, paint and interaction

`dao.gui.compiler` emits `dao.postgraphics` World directly. [GUI v2](dao.gui.v2.md) owns constraints, flex/grid, virtualization, style resolution, editing and stable identity. It emits measured boxes and paint order. Use a shared pinned shaping service for measurement and rendering. Layout retains cluster, caret and baseline metrics and invalidates on font, shaping, scale or constraints changes. No second accessibility tree is authored.

```edn
{:id :card :op/kind :ui/group :transform [:translate 36 24]
 :children
 [{:id :panel :op/kind :vector/shape
   :shape [:rounded-rect [0 0 240 96] 16]
   :shadow {:kind :drop :offset [0 4] :blur 12 :color [0 0 0 0.28]}
   :backdrop {:blur 8} :blend :source-over
   :fill {:kind :linear :from [0 0] :to [240 96] :space :linear-srgb
          :stops [[0 [0.1 0.2 0.5 0.8]] [1 [0.2 0.5 0.7 0.9]]]}}
  {:id :label :op/kind :text/paragraph :align :center
   :path {:segments [[:move 20 64] [:quad 120 4 220 64]] :offset 0}
   :runs [{:text "Lưu " :font :font/ui :size 22 :weight 600}
          {:text "hồ sơ" :font :font/ui :size 22 :italic? true}]
   :language "vi" :fill [1 1 1 1] :outline {:width 1.25 :color [0 0 0 1]}}
  {:id :action :op/kind :meta/region :rect [0 0 240 96]
   :op/meta {:node-id :menu/save :interactive-events #{:tap :key}
             :focus/order 3 :focus/scope :toolbar
             :a11y/role :button :a11y/label "Lưu hồ sơ"
             :a11y/states #{:enabled :focusable} :a11y/actions #{:focus :activate}}}]}
```

* Compose child coordinates by parent × local on column vectors. Support affine and projective scopes, explicit origins, opacity groups, arbitrary intersecting clips and nested alpha or luminance masks. Divide after homogeneous clipping. A singular transform has no inverse hit mapping. Paint siblings in order. Backdrop blur samples the already composed prefix inside the shape. Drop shadow sits behind the source, inner shadow inside it. Layer blur applies to the isolated subtree before group opacity and blend. Specify blur as Gaussian sigma in declared units, transparent exterior, and elevation through pinned style parameters. Define source-over, multiply, screen and further blend functions by profile in a named space. Composite with premultiplied coverage. Untagged RGBA is straight alpha in the required profile default (linear sRGB here). Tag encoded sRGB explicitly. The root, opacity below one, non-normal blending, masks, layer blur and explicit `:backdrop-root? true` establish isolated backdrop roots. A descendant reads only the earlier prefix of the nearest root, transparent elsewhere. Mandatory isolation cannot be disabled.
* Paths contain move, line, quadratic, cubic, arc and close segments. Define fill by signed winding or parity (`:nonzero` or `:evenodd`). Stroke specifies width and units, join, cap, miter limit, dash and phase. Linear, radial (center, focus, radius) and conic (center, start angle) gradients carry ordered stops, spread and interpolation space. At coincident stops the later stop wins on the forward side. Raster and vector images name content, intrinsic orientation, crop, fit and destination. A vector image may resolve to another root.
* Typography preserves Unicode text, styled spans, fallback order, script, direction, language, features, alignment, line breaking, decorations, path distance and outline/halo units. A shaping prelude maps spans to ordered clusters, advances, offsets and caret maps. Preserve logical indices through bidi and ligatures. Place clusters along arc length with tangent rotation and explicit overflow policy. A missing required shaper is a capability refusal. Outline paths and distance fields can realize the same intent.
* An embedded browser, video or foreign compositor is a symbolic surface with extent, fit, clipping, z order, input route and lifecycle identity. A host unable to realize required transforms, opacity or interleaving refuses before painting. Never promote an overlay past a sibling without an explicit equivalent plan.
* A portal such as `{:id :map :op/kind :view/portal :root :root/hangar :camera :lens :extent [240 160] :clip [:rect [0 0 240 160]] :cache-layer? true}` embeds a projected scene into UI or supplies an image on another mesh. A panel maps UI into 3D. Record inverse mappings for input. Reject recursive same-frame dependencies. The cache hint permits reuse only with identical content, view, prefix and extent dependencies and never changes isolation.

### 3.2 World geometry and appearance

```edn
{:id :hangar :op/kind :scene/group :units :metres
 :children
 [{:id :pilot :op/kind :scene/instance :prototype :asset/fox
   :transform [:translate 0 0 -3]
   :attributes {:position :field/p :normal :field/n :tangent :field/t
                :uv/set0 :field/st :uv/set1 :field/lightmap :color/set0 :field/tint
                :sim/heat :field/temperature}
   :skin {:skeleton :rig/fox :joints [:hip :knee :foot]
          :inverse-bind :field/bind :indices :field/j :weights :field/w
          :pose :animation/walk}
   :morphs [{:delta :field/smile :weight 0.35}]
   :material {:model :material/metallic-roughness :base-color :image/cloth
              :alpha-mode :mask :alpha-cutoff 0.5 :double-sided? false
              :metallic 0.1 :roughness 0.42 :normal :image/weave
              :occlusion :image/ao :clearcoat 0.2 :transmission 0.05 :sheen 0.3
              :emissive {:definition :hash/heat-ramp :inputs {:heat :sim/heat}}}}
  {:id :key :op/kind :light/spot :pose :track/lamp :cone-deg [18 32]
   :lumens 1500 :shadows {:casters [:pilot] :softness 0.4}}
  {:id :swarm :op/kind :scene/instances :prototype :asset/mote
   :placements [:field/dust 240] :prior [:field/dust 239] :alpha 0.24}
  {:id :lens :op/kind :scene/camera :projection :perspective
   :vertical-fov-deg 72 :near 0.05 :far 500 :exposure-ev 1 :focus-m 3
   :aperture-f 2.8 :tone :filmic}
  {:id :air :op/kind :scene/environment :probe :image/studio
   :fog {:density 0.02} :bloom 0.15 :ambient-occlusion 0.6 :grade :look/warm}
  {:id :console :op/kind :scene/panel :content :root/menu :anchor :stage
   :pose :pose/console :shape :cylinder :radius-m 1.5 :arc-rad 0.8 :height-m 0.4}]}
```

A scene profile declares handedness (here right-handed, +Y up, forward −Z), topology, index domain, attribute type, units, cardinality and interpolation per semantic name. Validate bounds, finite values, matching vertex domains and nonnegative weights summing to one within profile tolerance. Sample animation tracks at the named tick, accumulate joint transforms in parent order, apply morph deltas before skinning, then instance placement. For mesh-local joint transforms use the weighted sum of posed joint × inverse bind applied to the morphed point. Transform normals by inverse transpose where defined and renormalize. Declare a singularity policy. Share prototypes across bulk placement fields. No stride is implied.

For heterogeneous moving entities keep stable node-to-row bindings in the topology and a fixed-size snapshot table mapping field names to sealed revisions such as `[:field/poses 240]`. Different prototypes and rigs can select distinct ranges in the same revision. Update the table once per tick and validate the changed rows. With fixed field families, moving thousands of entities changes O(1) Merkle topology entries while numeric work scales with changed rows. Spawn, despawn and rig-layout changes rebuild only affected structural paths and row mappings. Publish topology and fields atomically so a recycled row cannot identify another entity in a retained snapshot.

A material closure is a typed, acyclic graph of pure functions with named inputs, output units, color domains and evaluation bounds. For example `:hash/heat-ramp` maps a scalar through a clamped temperature ramp to emitted linear radiance. An admitted custom closure can replace the entire scattering model. Check required attributes and derivative assumptions before lowering. Ambient and image-based environments, directional illuminance, point and spot flux, and area emitters with shape and radiance declare receivers and shadow intent. Orthographic cameras supply extent instead of FOV. Require ordered near/far distances and positive perspective near. Exposure, depth of field, volumetric scattering, grading, highlight rolloff, bloom, contact darkening and atmospheric depth describe appearance. Record selected approximations and history invalidation on cuts. Directional lighting vectors point from surface to light. In depth-resolved scopes declare `:opaque`, `:mask` (discard alpha below `:alpha-cutoff`) or `:blend` and `:double-sided?` for back-face visibility. See §5.2 for ordering.

### 3.2.1 External physics interpreter (`dao.engine`)

```edn
{:dao.engine.simulation/stage :sim/evolve :input :stream/physics :clock :clock/physics
 :retention :complete :step [1 120] :initial :field/seeded :seed 17
 :domain [:particles 100000] :boundary :wrap :precision :f32
 :kernel {:definition :hash/advect :parameters {:drag 0.03}}
 :inputs {:wind :field/wind} :output :field/dust}
```

`dao.engine` (running pure transition continuations in `yin.vm` outside `dao.postgraphics` and World) owns physics simulation. Hot compute ticks compile either to CPU (`yang.postgraphics.software` / host CPU) or to `dao.nao.wgpu.stream` through an independent compute compiler bypassing the display composer. The continuation advances only on a correlated result fact. Consume each ordered tick once from §4.2 complete generations. Start from a verified checkpoint, read the committed previous field and pinned wind, integrate drag and position, then publish immutable `[field-id tick]` revisions referenced by `dao.postgraphics` World only after success. Require disjoint writes or a fixed reduction tree. A gap halts and replays from checkpoint. Display deadlines, dropped frames and missing media have no vote on advancement. Schedule independent compute plans fairly with display work under one device writer and reserve simulation progress capacity.

Resolve revisions through Jing content or a versioned local lease backed by recoverable inputs. Bind both samples before publishing an interpolated snapshot. A local consumer pins them before use. A remote reader needs portable content or exact reconstruction. On expiry adopt a newer complete snapshot. GPU ping-pong reads A and writes B. Apply §6.2 revision rules to buffers, publish after successful completion, and reuse A only after all snapshot leases and submitted readers retire. If both sides are pinned, allocate within budget or backpressure physics without skipping ticks. On unknown acceptance quarantine B and recover before continuing.

Use fixed operation order, binary32 rounding after each operation and no reassociation or contraction in exact mode. Require bitwise CPU parity for deterministic replay or select CPU before starting. A separately declared visual mode permits at most two f32 ULP per component or absolute error ≤ 1e−6 near zero (|reference| < 1e−5) at every fixture tick. Reject nonfinite outputs. A backend change outside exact mode starts a new field generation from a checkpoint, never silently substitutes different bytes under an existing revision.

### 3.2.2 Observation stream

```edn
{:dao.postgraphics.view/viewer :headset/a :dao.postgraphics/world :root/hangar :camera :lens :space :stage
 :extent [2160 2160] :dpi 460 :gamut :display-p3
 :clocks {:anchor-us 2002000 :clock/tracking {:tick 812 :hz 1000}
          :predicted-display-us 2013000}
 :head :pose/head :views [{:id :left :offset-m [-0.032 0 0] :frustum :lens/left}
                          {:id :right :offset-m [0.032 0 0] :frustum :lens/right}]
 :passthrough :requested :occlusion :real-depth :reprojection :motion-stable
 :aa :stable-edges :clarity {:priority :gaze}
 :layers [{:panel :console :prefer :cylinder :order 2}]}
```

Tracking facts give six-degree-of-freedom poses (translation and normalized quaternion), sample time, reference-space generation and validity. Compose stage-to-local calibration, head and eye offsets at one predicted display time. Support `:local`, `:stage` and `:view`, asymmetric frusta, additional observers, world quads and curved UI. Recenter invalidates old mappings. Pin any late pose in the presentation record. Use the same surface parameterization for ray hits. Distinguish required passthrough, physical depth occlusion, reprojection and foveated clarity from preferences. Refuse unavailable required tracking or permissions. Eye replication, multiview and compositor placement are local choices.

### 3.3 Timed media

```edn
{:id :film :op/kind :media/picture :stream :stream/camera :generation 9
 :mode :live :pts 180180 :duration 3003 :timescale 90000 :clock :clock/media
 :crop [0 0 1 1] :destination [0 0 640 360]}
```

Select by presentation time in the declared clock mapping, never decode arrival. Live policy may drop late samples or repeat the last valid picture within a declared age. VOD seeks increment generation and restart from a decodable anchor. Decode order and buffering belong to the provider. Crop is normalized [x y width height] within the unit square. Adaptive resolution or HDR changes leave the authored node intact.

`dao.video` publishes a sample descriptor keyed by stream, generation and PTS, e.g. `{:extent [3840 2160] :primaries :bt2020 :matrix :bt2020 :transfer :pq :range :limited :chroma-siting :left :alpha :opaque}`. Support BT.709, BT.2020, SDR, PQ, HLG and straight or premultiplied alpha. Each local lease carries a color-space fact with delivered space, transfer and completed conversion steps. Native planes normally require shader range/chroma reconstruction, matrix conversion, EOTF and primary conversion. Browser imports declare which steps the provider performed. `yang.postgraphics.wgpu.media` emits operations for only the remaining steps in order, with linear-light composition and one output encoding. Reject unknown conversion ownership. Decoded bytes and lease tokens stay local. The sample descriptor stays with the media provider. The compiler consumes admitted color facts and the custodian manages opaque lease obligations. `dao.video` bounds the decoder pool, queue and outstanding leases. Under pressure the media contributor follows the authored drop/wait policy within the display deadline. Never append decoded frames to semantic logs.

## 4. Attachable interpretations and sibling compilers

[dao.stream](dao.stream.md) is passive. A writer appends a value and readers advance their own non-destructive cursors. A descriptor gives reachability. A local attachment owns a handle. Track logical identity separately from both. Attaching an interpretation changes only its branch.

Each Yang sibling can attach to the same World and Observation descriptors. `yang.postgraphics.interaction` derives each geometry candidate from the exact frozen attempt selection emitted by the display driver or composer (§5.2). It never independently resamples the latest World or tracking ring for that attempt. Unpresented semantic observers and offline exporters retain independent cursors. The presentation driver joins it with actual success before publishing. `yang.postgraphics.a11y` joins semantic roles with confirmed geometry and emits accessibility projections for platform adapters. `yang.postgraphics.software` emits software paint operations for the CPU oracle or a capable Canvas peer. Each branch pins its applicable profile, reports refusals and records derivations. None routes through the WGPU compiler.

```edn
{:control {:action :attach :instance :observer/contrast
           :input :stream/menu :identity :menu/session7 :anchor :dao.stream/oldest
           :output :stream/accessible
           :interpreter :hash/contrast-v2 :profile :profile/contrast
           :capabilities :hash/display7 :parameters {:minimum-ratio 7}}
 :derivation {:source :root/menu :interpreter :hash/contrast-v2
              :profile :profile/contrast :capabilities :hash/display7
              :output :root/menu-hc :input-position [:menu/session7 71]
              :parameters {:minimum-ratio 7} :closure :hash/fonts-and-theme}}
```

This is snapshot-branch control data, independent of concrete Flow syntax. Verify identity, acquire an independent cursor and pin the interpreter revision, resolved closure, inputs and capabilities at a frame boundary. Read one snapshot, adjust foreground and background pairs, retain node IDs and publish a new root with its derivation. Preserve a mapping for any split, merged or omitted occurrence. If the contrast target is impossible, report the affected nodes. Detach fences the last admitted frame, settles or faults pending outputs, releases only owned attachments and leaves other cursors unchanged. Reattach from a verified checkpoint or adopt a new complete snapshot.

A passive inspector or mirror uses `dao.stream/attach!` and starts at `:dao.stream/oldest` on a seeded one-slot snapshot ring. Adopt on gap. For a larger ring drain to a captured tail over bounded turns before first emission. `:dao.stream/newest` waits for future input and cannot bootstrap an idle UI. A passive branch never redirects the live sink.

For live handoff prepare a separate static topology generation, verify a complete replacement, and fence the old sink at its last accepted source position. Settle outstanding attempts or invalidate the old generation. Atomically switch the terminal input binding under a new fencing token, reject delayed old writes and start from the first authorized replacement. Deduplicate by binding generation and source position. A deliberate repaint of an idle source is a new presentation. Before commit a failed preparation leaves the old binding active. After commit recover only through another fenced generation. Flow has no implicit hot splice.

Use the same contract for theme/DPI rewriting (remeasure when metrics change), frustum/LOD selection (record camera, thresholds and excluded instances), morph/pose evaluation (tick and track revisions), projecting UI onto a surface and expanding stereo views (pose and eye mappings), and wireframe/bounds overlays (noninteractive additions). Viewer-specific transformations produce observation-local projections and never mutate or republish the shared World. A culler cannot remove shadow contributors still needed by another view. Derived outputs include `:source`, `:interpreter`, `:profile`, `:capabilities` and `:output` plus all varying input pins. A sink substitutes a plan, export, observation or receipt address for the output root.

### 4.1 Sinks and presented geometry

* Canvas2D, Flutter Canvas and the CPU pixel oracle consume Layer 1 independently through their own interpreters. SVG/PDF export preserves paths and typography where representable. glTF export preserves scene instancing, skins and supported materials. Each reports unsupported nodes and fidelity loss, including unresolved live samples. None decodes GPU commands.
* The presentation driver binds the frozen attempt to a surface and coordinate-space generation. Join the candidate and neutral outcome by attempt ID and generation in either arrival order. Reject mismatches and retain selected revisions until the join settles or the attempt is cancelled. Resolve occurrence transforms, clip/mask coverage, painter order, local shape, bounds, quad, inverse affine, local size and intact `:op/meta` once for the selected effective scene. Projective regions carry an inverse homography or explicit world surface, pose and ray mapping. Keep geometry pending by attempt. Only a matching successful presentation publishes `:dao.terminal/presented-geometry` with frame, surface, space, observer and sample time. A late older acknowledgement must not regress the active scene. Drop failed attempts. Reset invalidates stale spaces. A host lacking display confirmation labels its actual presentation milestone explicitly.

The [event contract](dao.gui.event.md) uses bottom-left Cartesian logical pixels. Apply one shared layout-to-event mapping after viewport/DPI conversion: point (x,H−y), rectangle (x,H−y−h,w,h) for top-left inputs. Compose that reflection into quads and inverse maps once. Apply the same mapping to input. The report carries `:message/kind`, terminal `:generation-id`, `:frame-id` starting at zero and increasing once per successful presentation independent of scene frame, `:coordinate-space-id` and `:nodes`. Each node has logical `:node-id`, full `:interaction/path` with recognizers and per-entry policies, effective `:touch-action` and visible `:regions` with bounds and effective-z paint order. Fully clipped regions disappear. Empty nodes clear the index.

Route by surface, viewer and terminal generation to separate event reducers. A window coordinator transfers drag capture and keyboard focus by explicit release/acquire facts and remaps coordinates via both space generations. Cancel on stale mappings. A derived occurrence carries `:derivation/source-occurrence` links to all original occurrences. A split keeps one declared logical focus owner and routes each hit back to its source. Retain focus, IME and gesture arenas only across an unambiguous eligible continuation of the same logical node and compatible interaction path. On ambiguous merge, omission or loss of eligibility cancel gestures and preedit, release capture and clear focus before normal focus traversal.

A peer **Spatial Query / Raycast** interpreter (`dao.postgraphics.query`) consumes the pinned World, effective observation and presentation identity. Intersect bounds then posed, morphed and skinned triangles per instance, honoring masks, sidedness and scene occlusion of eye-pass panels. Return occurrence, instance, distance, barycentrics and panel coordinates. Follow [v9 strata](dao.postgraphics.v9.md): compositor layers descending by layer order then submission index, then the eye-pass stratum. First stratum with a hit wins. Within it minimize distance rounded half-even to 1e−6 m, then prefer highest effective-z/precedence and canonical node-ID print order. An optional GPU ID-buffer sink uses §6.4 asynchronous readback. Discard stale results and preserve the same tie and occlusion rules.
* [dao.gui.event v2](dao.gui.event.v2.md) joins region semantics to that report. Broad-phase bounds precede exact inverse-local shape and ancestor clip tests in reverse paint order. Focus scopes and order, accessibility roles/actions, caret and preedit rectangles, selection, and foreign input routing use that same revision. Event policy, gesture arbitration, trace construction, input ordering and IME state stay outside graphics. Semantic observers can inspect unpresented roots separately, never route live input from them.

Bind `:shape-text` explicitly. P2 supplies pinned HarfBuzz and font data for JVM/native, a matching WASM shaper on browser for complex runs, and Flutter Paragraph with pinned fonts and UTF-16 range conversion on Dart. Browser Canvas metrics or portable atlas metrics cover verified simple runs only. Normalize to logical Unicode scalar offsets and verify cluster, bidi, caret, preedit and baseline fixtures. Measurement and emission consume the same shaped run and font revision. Refuse unsupported cluster fidelity.

### 4.2 Delivery and scheduling

| Channel | Retention and gap policy | Consequence |
|---|---|---|
| World, Observation, cadence, derived snapshots, advisory telemetry, current geometry | `:evicting-snapshot` with `:adopt` | Adopt one complete replacement, invalidate dependent history, never apply an orphan delta |
| Setup, static compiler inputs and artifacts, ordered edits, physics | finite `:complete` generations with `:halt` | Seal at declared count/byte limits and rotate with checkpoint and next tick. A gap faults the dependent stage |
| Per-domain contributions and closed plan handoffs | finite `:complete` generations with `:halt` | One sealed contribution per producer/frame, explicit empty allowed. A fragment gap aborts the display barrier. An uncertain plan handoff requires disposition or reconciliation |
| `:local/wgpu-cmds` and `:local/wgpu-facts` | finite `:complete` generations with `:halt` or ring `:evicting-command-with-reconcile` with `:reconcile` | A lost command or fact freezes submissions, isolates the epoch and rebuilds from retained sources after host teardown. Never adopt the newest command |

Eviction never waits on readers. No bounded non-evicting transport is assumed. Bound finite logs at the producer, limit generation count with application credits, and drop sealed generations when unreferenced. Use [application leases](dao.lease.md) for retained objects and credits for outstanding ring work. On overrun reconcile even if a lease exists. Bound slots **and** bytes, including output queues, fragments, referenced blobs and suspended continuations. A hot unbounded `:dao.stream/memory-log` is forbidden. Use finite logs for setup/audit only. Validate transport support before boot. On backpressure retain the exact pending output and next cursor, commit progress once append is known, reconcile ambiguous publication by identity before retry. Never blindly replay a submission. Keep lifecycle and completion progress possible under data pressure.

Implement the reducer first. In P4 extend [dao.stream.flow](dao.stream.flow.md) normalization and `validate-ir` with `:single-writer?` on the logical stream. Canonicalize attachment aliases, count external ingress and all output ports, require exactly one writer per protected channel within this topology only. Across topologies inject a writer lease at `boot!` with monotone fencing epoch checked on every append by the boundary. Fail closed on absent, expired or stale authority. No global registry. One host event collector serializes facts. Validate retention per input and actual transport. Schedule bounded round-robin turns with positive event, append and control budgets, bounded polls and resumable preparation. No yield can split an appended batch. Settle tails before closing owned generations.

## 5. Layer 2 — yang.postgraphics compilers

### 5.0 Selection and lossless static compilation

Use the immutable [yang.frontend catalog](../../src/cljc/yang/frontend.cljc) for compiler selection. For SPI 1 the grammar package describes the structured visual input schema and entry shapes. No lexer, parser or text round trip is required. The semantic profile in §2.1.1 and the following target manifest have separate identities. Here the target lowering profile points to a verified bundle of generator revisions, specialization policy and contributor exports such as `{:domain :scene :module :hash/scene-compiler :exports {:lower :scene/segments}}`. Verify role and signature against the semantic schema before compiling.

```edn
{:yang.frontend/id :yang.postgraphics/wgpu
 :yang.frontend/spi 1 :yang.frontend/revision "1"
 :yang.frontend/language :dao.postgraphics/visual
 :yang.frontend/grammar {:yang.grammar/package :hash/visual-schema
                         :yang.grammar/entries {:world :dao.postgraphics/world
                                                :view :dao.postgraphics.view/viewer}
                         :yang.grammar/export-profile :dao.postgraphics/visual}
 :yang.frontend/options-schema :hash/compiler-options
 :yang.frontend/lowering-profile :hash/yang-postgraphics-wgpu-lowering
 :yang.frontend/runtime-profile :hash/nao-wgpu-stream-v1
 :yang.frontend/support-profile :hash/nao-wgpu-support}
```

Validate portable data with `yang.frontend/validate`. Resolve fixture aliases to verified Jing addresses in production. `install` returns a new catalog keyed by [id revision] or a typed refusal on conflict. Keep local function bindings beside manifests and out of portable data. Pin the catalog and select by ID, revision and required profile pins. Consume `{:status :ok :manifest m :binding b}` locally. Forward refusals such as `{:status :refused :reason :yang.frontend/incompatible :id :yang.postgraphics/wgpu}` with evidence. Never guess an ambiguous revision. Separately verify closure exports and compare support requirements with terminal capabilities. Preserve the manifest address, profile, selected revisions and input/output addresses in derivations.

Use [yang.stage](../../src/cljc/yang/stage.cljc) for **one lossless input per stage**. Supply all dependencies as resolved values in a work item or pinned initial state. The transform never reads another port or fetches an address. Its signature is `(transform state value) → [state' [[port value] ...]]`. Example return value after one static work item:

```edn
[{:compiled 1}
 [[:yang.postgraphics/artifact {:source :asset/fox :profile :profile/menu
                                :interpreter :hash/yang-postgraphics-wgpu-lowering
                                :capabilities :hash/display7 :output :hash/mesh}]
  [:yang.postgraphics/diagnostic {:status :ok :source :asset/fox}]]]
```

1. Elaborate schemas, closures and immutable assets from sealed, finite `:complete` generations. Validate versions and the semantic dependency DAG.
2. Specialize restricted Yin UAST to WGSL per §2.1.2. Lower static meshes, paths, fonts and image definitions. Retain reusable data independently of display cadence.
3. Compile explicit static render-graph templates, pass constraints and pipeline descriptors. Preserve authored scope edges. Publish a complete artifact set keyed by input, profile, compiler and capability revisions only after all dependencies succeed. Physical pipelines are created by Layer 3.

`yang.stage/open` uses `stream/anchor-oldest`. `step` flushes the outbox first. A full output retains the identical pending value, a blocked read preserves cursor and state, and end closes this input run. An unexpected read outcome including a gap raises a stage error. The driver faults that compilation generation and never publishes partial artifacts. Bound generation size and fan-out because step runs until blocked, full or ended. Run static work outside the display turn. This API has no multi-input join or evicting-gap adoption.

A transform either emits one atomic artifact-set record for a self-contained dependency-closed item or accumulates a bounded generation in its own state. In the latter case only an explicit in-band data item such as `{:kind :seal :generation 7 :count 12}` triggers validation of membership, count and closure and emission of the single complete record. Reject duplicate seals or trailing members. `yang.stage/step` flushes emissions after each input and transitions directly to `:status :end` on `:dao.stream/end` without calling `transform`. An unsealed pending generation at end is a driver fault, never a commit.

### 5.1 Portable geometry and typography

Preserve the following algorithms from [v10](dao.postgraphics.v10.md) independently of its wire representation.

1. Convert top-left layout to Cartesian once at the space boundary. For Cartesian width W and height H project `(2x/W−1, 2y/H−1)`. Apply model before projection. Convert framebuffer/scissor Y and texture V only at their respective boundaries. Clip homogeneous 3D to `0 ≤ z ≤ w`, guard `w ≤ ε` before division and interpolate clipped attributes consistently. Never remap depth a second time. Reconstruct camera positions with the matching inverse projection for AO. Keep linear intermediates linear and apply output transfer exactly once.
2. Flatten Béziers within a declared projected error bound. Subdivide perspective curves conservatively. Carry winding through sweep, boundary extraction, triangulation, validation and thin-feature recovery. Stroke overlaps use nonzero union. Bevel, round and miter joins respect a miter limit ≥ 1 with bevel fallback. Support butt, square and round caps. Double odd dash patterns, require finite nonnegative lengths with positive sum, reduce signed offset modulo period, advance over zeros, restart per subpath and join closed seams. Chunk long work without truncating dashes or losing phase. Fail explicitly on budget exhaustion.
3. Cache local geometry separately from placement. Include every baked transform, scale tolerance, coverage, color and attribute definition in keys when baked. Keep vertex and index identities distinct. Choose index width by maximum index, pad six-byte writes to eight without drawing padding, skip empty geometry, round half color upward and chunk instance ranges without changing order. Respect sampler mip limits including base-only reads.
4. Plan the full clip sequence before drawing. Use scissors where exact, otherwise a coverage mask or balanced stencil increment/decrement with color and depth writes disabled during clip changes. Preserve depth across interleaved UI and scene segments. Rebuild clip state across pass breaks when necessary. At physical stencil overflow select a mask or refuse the target plan. No semantic nesting limit follows from stencil width.
5. Move Unicode layout realization, path placement, glyph caching and the MSDF engine below Layer 1. Pin one font/atlas snapshot through measurement and emission. Zero-area glyphs advance without drawing. For each glyph compose path rotation, scale, shear and device transform into affine A. The perpendicular pixel scales are `sx=|det A|/length(column 2)` and `sy=|det A|/length(column 1)`. For positive texels per local unit tx,ty set `b=min(range/2,pad)` and L=min(requestPx,b·min(sx/tx,sy/ty)). Follow `font.cljc:678–684` exactly. Set c=floor(100·L+0.5), n=c/100 and q=n if n≤L in pixels, otherwise q=(c−1)/100. This preserves 0.29. Compute halo_tx=min(b,q/max(sx/tx,1e−6)) and analogously halo_ty. Expand local geometry by (halo_tx/tx, halo_ty/ty) and normalized UVs by (halo_tx/atlas_w, halo_ty/atlas_h), clamped to the padded cell. Singular or projective cases require a safe alternative. Group only adjacent equal q values. Include placements, colors, path, generation and ordered expansions in the cache key.
6. For MSDF use `sd=(median(rgb)−0.5)·pixelRange`, saturate `sd+0.5` for fill and `sd+q+0.5` for halo, then composite premultiplied fill over halo. Alpha coverage reads alpha alone. If padding or technique cannot preserve the requested outline, regenerate, use vector outlines or obtain explicit approximation consent. Never silently narrow required text.

### 5.2 Composition across producers

The pure `yang.postgraphics.wgpu.composer` joins World × Observation and derives a sequence of [producer-id segment-id] pairs by walking ordered scopes and splitting at contributor, view, clip, isolation and dependency boundaries. A contributor descriptor from §2.1.1 enters like any other. The composer owns the display barrier, missing-input policy and logical attachment lifetimes. It emits one closed generic plan. Independent compute submits separate plans. Only the graphics-agnostic custodian allocates physical IDs and serializes device submissions.

The composer is a separate **cadence-paced multi-port reducer**. Its driver polls independent cursors with bounded per-port work and passes tagged events to a pure transition. At each 120 Hz or XR cadence tick capture a cutoff, adopt the latest complete World at or before it, select the latest compatible Observation and tracking sample for predicted display time, and join the matching completed static artifacts. Read bounded snapshot rings for replaceable inputs, including surface generation, swapchain availability and lease telemetry. On a gap adopt a complete replacement and invalidate affected history. Keep actual grant, release, acceptance, loss and retirement events on §4.2 reliable or reconciled channels. Telemetry never grants resource ownership.

After final pose sampling, freeze cursor positions and emit one immutable selection record with `:attempt-id`, `:world-addr`, `:effective-view` including the exact pose, `:profile`, surface generation and coordinate-space ID. For local ephemeral snapshots the World reference may be the sealed §2.1 revision pending digest resolution. Both display compilation and geometry lowering consume that same selection. Bind the attempt ID to the submission request within its epoch and surface generation so the outcome can be correlated without changing the codec header. A later pose change requires a new attempt and a new candidate. Reuse an unchanged World on idle ticks. Never wait on an oldest-first compiler backlog. If required artifacts, valid tracking, surface credit or seals are missing by deadline, apply only a declared replacement or skip this display tick. Continue processing lifecycle facts. Recheck epoch, surface generation and lease validity at admission. The following is compiler-private barrier data. Producer names, slot labels and artistic policy end here.

```edn
{:frame 71 :epoch 4 :surface [:window 3] :generation 7 :yang.postgraphics.wgpu.composer/plan :hash/order
 :expected [:scene :media :ui]
 :slots [[:ui :base] [:scene :viewport-a] [:ui :hud]
         [:scene :viewport-b] [:media :screen] [:ui :modal]]
 :deadline [:clock/app 121000] :on-missing :drop-display}
```

A display references already published fields. PBR/animation supplies pose-dependent geometry, lights, shadows and material passes. XR expands the declared view set and layer destinations. `yang.postgraphics.wgpu.media` lowers the remaining §3.3 conversion steps. Its native baseline samples NV12 via R8/RG8 planes and P010 via R16Uint with interleaved chroma words, discarding the six low bits of each word. Direct multi-plane formats require successful feature probes. UI supplies ordered paint segments and regions. Each contributor seals a vector of pass-complete fragments with symbolic reads, writes, extent, format constraints, sample needs, load/store intent and prerequisites. No sibling opens a pass another must close.

Join by full plan identity and producer. Ignore identical duplicates, fault conflicting duplicates or undeclared slots, discard stale generations and release unused claims. Wait for all required seals, including explicit empty contributions. On deadline abort the whole frame unless the authored plan explicitly permits a named replacement such as a still-valid earlier media sample. Record that decision. Bound outstanding barriers. Validate read-before-write, version, alias and simultaneous-use hazards in authored order. Reject contradictions. Preserve strict 2D painter order across segments. Within a depth-resolved scope only, batch opaque and masked geometry with stable equal-depth ties, snapshot background for transmission, then sort blended and transmissive geometry back-to-front per view with authored ties. Split intersecting geometry or refuse required exact transparency when sorting is insufficient. No arrival-order inference or opaque graph reordering.

For each attachment lifetime intersect extent, usage, format and sample constraints across consumers. Share compatible depth/stencil (e.g. Depth24PlusStencil8), match MSAA counts across attachments, preserve required depth and stencil with store/load, clear only on declared first use, resolve color before single-sample reads and reject unsupported depth resolves. At each backdrop read snapshot the nearest isolated prefix before modification at composed device resolution. Round transformed clip bounds outward and intersect with root and surface extents. Match prefix format and working space, resolve MSAA to single sample before blur, and resnapshot on prefix change. Refuse noninvertible projective mappings. Reuse storage only after safe last use. Different eyes and surface generations cannot accidentally alias. Emit a closed `dao.nao.wgpu.stream` command plan with symbolic resources, generic descriptors, ordered operations and lifetime requirements. Preserve semantic provenance in a parallel derivation stream keyed by plan address.

## 6. Layer 3 — dao.nao.wgpu stream, custody and terminals

`dao.nao.wgpu.stream` defines the versioned command and fact vocabulary. The compiler emits logical command streams. `dao.nao.wgpu.custodian` is the sole writer of executable batches after interning, reservation and ID assignment. The runtime accepts any conforming producer, including independent compute. A terminal needs only `dao.nao.wgpu.schema`, negotiated capabilities, trusted module bytes and valid resource bindings. It never loads visual definitions or interprets cameras, UI, scenes or the semantic origin of a shader.

Native wgpu-rs, browser WebGPU, headless readback and remote executors consume the same admitted operations. Headless execution binds offscreen outputs. A remote session over `dao.stream` negotiates schema, limits, features, local surface slots and provider bindings before compilation. Place custody at the executing device, transport logical plans and correlated facts, and fence reconnects by epoch. Never ship host pointers or replay another device's physical IDs. Refuse unmet requirements explicitly. On ambiguous disconnect use §6.2 recovery.

### 6.1 Data vocabulary and batch

The generic schema admits buffers, textures, views, samplers, shader modules, bind group layouts, pipeline layouts, bind groups, render and compute pipelines, external imports and their destruction. Queue operations cover writes, copies, pass begin/end, pipeline and group binding with dynamic offsets, vertex/index slices, stencil reference, viewport/scissor, draw, indexed draw, dispatch, submit and presentation. Control batches handle configure, readback, drain and release. No material, widget, light type or codec selects a terminal opcode.

One `:local/wgpu-cmds` element contains one complete submission or control transaction. From P2, `dao.nao.wgpu.schema` uses interned descriptor tables and flat positional command vectors consumed directly by browser and native codec. Intern pass descriptors too. Inline definitions are immutable structural descriptors only. Their metadata has zero VRAM charge and a separate bounded cache. Reserve any resulting module or pipeline residency under §6.3 before realization, even for inline definitions. Buffers, textures and imports require prior ledger-tracked control requests and acknowledgements. Unknown submission pins their references. The example uses small integer shorthand for u64 pairs, with module 30 and buffers 20 and 21 already live.

```edn
{:dao.nao.wgpu.stream/version 1 :epoch 4 :queue 0 :request 901 :surface [:window 3] :generation 7
 :definitions
 [[:bind-group-layout 10
   {:entries [{:binding 0 :visibility #{:vertex}
               :buffer {:type :uniform :has-dynamic-offset true :min-binding-size 64}}]}]
  [:pipeline-layout 11 {:bind-group-layouts [10]}]
  [:bind-group 12 {:layout 10 :entries [{:binding 0 :buffer 20 :offset 0 :size 64}]}]
  [:render-pipeline 13
   {:layout 11 :vertex {:module 30 :entry "vs_main"
                        :buffers [{:array-stride 8 :step-mode :vertex
                                   :attributes [{:shader-location 0 :offset 0
                                                 :format :float32x2}]}]}
    :fragment {:module 30 :entry "fs_main" :targets [{:format :bgra8unorm}]}
    :primitive {:topology :triangle-list} :multisample {:count 1}}]]
 :passes [[1 {:colors [{:target {:surface [:window 3] :generation 7}
                        :load :clear :clear [0 0 0 1] :store :store}]}]]
 :commands [[:begin-render-pass 1]
            [:set-pipeline 13] [:set-bind-group 0 12 [256]]
            [:set-vertex-buffer 0 21 0 24] [:draw 3 1 0 0]
            [:end-pass] [:submit] [:present {:surface [:window 3] :generation 7}]]}
```

Validate the complete envelope before effects. Require unique typed IDs in the live epoch, exact dependencies, legal usage, alignment, bounds, compatible entry points, pass balance and a single final submit followed only by optional presentation. Here buffer 20 must cover at least 320 bytes and the negotiated alignment must divide 256. A control batch cannot contain a partial draw sequence. Atomic delivery gives no rollback guarantee for already accepted queue work. Stage data copies inside the submission where possible. Independently issued writes need their own acceptance and retirement evidence.

Only the matching symbolic surface can be presented. Reject arbitrary views or mismatched generations. Preflight all dependencies and complete async preparation before acquisition. Inside `execute_batch` in one browser animation task or native call, resolve `getCurrentTexture()` or `get_current_texture()` immediately before encoding the surface pass. Never yield, publish or cache the acquired view. On pre-submit failure drop local references and any unpresented native texture, emit correlated rejection and release the attempt. For outdated surfaces fence the generation, configure a fresh generation and replan after acknowledgement. On timeout retry only as a new bounded attempt. Submit once, then present immediately on native or hand off to browser composition in the same task. Post-submit errors cannot undo acceptance.

Canonicalize explicit **BindGroupLayout**, **PipelineLayout** and vertex-layout descriptors, replacing local references with dependency hashes for hashing. Cache once per device epoch and content hash. Include visibility, binding type, dynamic offsets, minimum size, texture sample type (including unfilterable float), view dimension, distinct `externalTexture` entries for WGSL `texture_external`, sampler kind, storage access, stride, step mode, attributes and location. Pipeline identity also covers an opaque specialization digest supplied by the producer (§2.1.2 for Yang), module hashes, entry points, specialization, target formats, blending, depth/stencil and multisampling. Reject `layout: "auto"` in the portable contract. Reflection validates interfaces but cannot infer intentional sharing, dynamic offsets or unused bindings.

`yang.postgraphics.wgpu` supplies canonical WGSL from portable `.cljc` definitions. Deterministically expand pinned source, constants and variants, hash the exact UTF-8 bytes and send once per epoch on cache miss. Require a trusted local manifest or approved generator, resource limits, Naga validation on native and WebGPU compilation/validation on browser. Correlate asynchronous errors to requests wherever possible. A digest proves identity alone. No arbitrary network shader execution, Rust-embedded sources or CLJS shader fork.

### 6.2 Single-writer state machine

Implement `(step state event) → [state' batch-or-nil]` as a total pure reducer. Store pending notices and continuations in state. An explicit next event drains more work. Inject clock ticks, capabilities, budgets, provider responses and host facts. The driver owns transport and cannot decide eviction, ordering or retry policy. Trace every transition by epoch, request, frame and cause. Device state includes surface generations, monotone ID allocators, descriptor tables, closed plans, claims, reservations, pending revisions, accepted sets, completion watermark and bounded outbox. V1 WebGPU and wgpu 29 use only `:queue 0`. Reserve the queue field for future backends. Graphics terms below describe clients of generic revision, reference and lease tables. The reducer never inspects scene nodes, eye order, glyphs or video policy.

| Evidence | Transition and permitted release |
|---|---|
| Ready with fresh epoch | Bind limits and capabilities, clear device-local identities, rebuild from pinned roots. Never wrap IDs within an epoch |
| Admission | Reserve resources, target transitions and atlas readers before suspension. Pin every referenced allocation including cache hits. Advance to pending only once per request |
| Definite rejection before queue acceptance | Cancel pending revisions and release this attempt's unused claims. Preserve acknowledged allocations and separately accepted writes for normal retirement |
| `:acceptance-unknown`, transport ambiguity or timeout after dispatch | Stop dependent writes, mark affected revisions indeterminate, retain pins and external leases. Query authoritative disposition or drain and reconstruct uncertain content. If evidence is unavailable, isolate and tear down the epoch. No automatic resubmit |
| Correlated `:wgpu/frame-submitted` | Irrevocable queue acceptance. Assign monotone submission sequence, atomically promote pending revisions, transfer claims to in-flight ownership. A subsequent presentation error cannot reject the submit |
| Presentation success or failure | Emit a neutral presentation-outcome fact with epoch, request, attempt ID, surface generation and result. Free only the presentation slot. GPU pins remain. The presentation driver independently observes this fact (§4.1) |
| Successful prefix completion W | Retire accepted work through W on the same queue and epoch. A single-job completion cannot bridge a hole. Coalesce certified prefixes by maximum. Handle completion arriving before its acceptance fact by retaining evidence until correlated |
| Successful blocking drain | Retire only the captured pre-drain request set. Failure retains pins. Draining unknown work proves safety of release, never which image contents committed |
| Loss, reset, unrecoverable gap | Invalidate affected epoch, cancel suspended work, quarantine unresolved imports with the old owner until teardown evidence. Ignore stale acknowledgements. No synthetic completion or destroys against the new device |

A persistent image or field-buffer read names a committed local revision. Validate expected revision and reserve the unique next write in authored order. A later pass can read an earlier ordered write in the same plan. Other submissions cannot observe pending data. Fence conflicting writers. On ambiguous acceptance keep the revision unreadable until resolved or regenerated. Surface resize and XR session loss invalidate affected destinations and histories without inventing a device-wide completion.

### 6.3 Budgets, eviction and claims

**One ledger per device.** Account for every physical allocation once across all domains and surfaces. Count static textures, all mip levels and block-rounded dimensions, layers, samples, depth, resolves, history, atlas, buffers, imports, shader modules and compiled pipeline binaries. P0 negotiates conservative device-residency estimates where exact sizes are unavailable. Reserve estimates on cache misses, charge shared binaries once across surfaces and retain charges through confirmed release. Views and aliases reference their parent. Track imported memory estimates and sublimits explicitly. Use checked wide arithmetic. The admission predicate for each applicable budget is

```text
prospective(needed) = live + pending-create + quarantined-destroy + reserved + needed
admit iff prospective(needed) <= budget
```

1. On a fit move reserved bytes to pending-create on issue, then to live on acknowledgement. A definite failed create drops its charge. Quarantine ambiguous allocations. A reservation is a claim on future capacity. It can take prospective demand above budget during eviction, never authorize actual over-allocation.
2. Otherwise exclude current, pending, suspended, unknown, unretired fenced and unfenced pins, plus non-evictable attachments, active imports and atlases. Select sufficient eligible victims by ascending `[last-used-frame alloc-seq]`. If only an available drain could suffice, suspend and retry after its acknowledgement. Otherwise refuse before partial allocation.
3. Move victims from live to quarantine, remove lookup aliases, reserve the request once and serialize competing frame admissions across surfaces. Release referencing bind groups and **all child views first**. A successful synchronous return code confirms CPU-side child removal. No callback follows. Collect these facts before parent destruction. For wgpu 29 the wrapper returns success after synchronous Buffer::destroy() or Texture::destroy() and table removal. This confirms logical release after pins retire, not driver memory reclamation. Debit only after parent success and zero remaining children. Any failure keeps the allocation charged, releases the waiting reservation and fails that frame. Never count an issued destroy as reclaimed memory.
4. When `prospective(0)` fits, resume the saved continuation exactly once. Continue servicing completion, drain and prerequisite write events while admission is suspended. Avoid deadlock by allowing dependencies of already admitted readers to finish.

**Transient uploads.** Key immutable writes by epoch, usage, layout, size and verified content digest. Re-pin every bound ID even on hits. Dynamic arena slices respect alignment and cannot wrap over pending ranges. Reap unpinned entries after encode, acceptance and retirement once at least four encodes old by default. Remove failed entries from lookup. Quarantine failed destroys and any acknowledged allocation whose write failed until safe cleanup. Bound bytes as well as frames. Default transient in-flight threshold is 16 submissions binding transients. Fenced hosts throttle on completion. A blocking-only adapter drains immediately after the first crossing (17), before further admission. Without either proof count pending work too, refuse new transient allocations at the cap with zero effects, allow already pinned digest reuse only within bounded bookkeeping, and disable eviction and in-place mutation. A pending slot can be released on proven cancellation before dispatch. A timeout alone cannot free GPU ownership.

**Atlas readers and writers.** Reserve generation and revision R at admission, including suspended readers. Arrival of the first valid R→R+1 patch immediately closes R to new readers. Wait for already admitted readers through retirement, triggering a drain when necessary even without eviction. Queue only consecutive successors of the claimed tail. Reject duplicate transitions. Check patch extent, format, row alignment and block constraints before writing. On confirmed ordered write success publish the new revision, then service the FIFO. On uncertain or partial write invalidate the atlas and dependent patches, rebuild from source and signal loss. Never infer safety from presentation.

**External imports.** Pin the opaque lease through every pending and accepted consumer across surfaces. Honor recorded conversion obligations as opaque lease evidence (§3.3) without interpreting their meaning. Record the highest using sequence on queue 0. Release exactly once after the corresponding completion prefix or proven drain and all external consumer fences. A definitely rejected, otherwise unused lease can return immediately. Unknown acceptance retains the lease. Respect expiration by importing just in time or copying into owned storage while valid. The copy has its own completion requirement. Bound outstanding imports.

### 6.4 Host terminals

**Browser.** Target roughly 350–450 LOC in `dao.nao.wgpu.web` for a direct `navigator.gpu` executor. Map IDs to objects, realize explicit descriptors, issue encoder calls, submit, observe validation scopes, queue completion and device loss, and publish correlated facts. DOM, media acquisition, XR session and surface bindings live in separate host adapters. Browser presentation evidence must distinguish handoff from scanout. No second LRU, shader selector or scene walker. Report actual LOC in P2. Size alone never blocks release.

**Native.** Retain the surface and event shell on `wgpu = "=29.0.0"`. The 18 symbols are `abi_version`, `last_error`, `open`, `close`, `capabilities`, `epoch`, `attach_surface`, `configure`, `detach`, `import`, `release`, `define`, `upload`, `execute_batch`, `destroy`, `poll`, `drain` and `readback`. Version and bounded thread-local last error work before open. Capabilities include extension_bits and limits. Configure covers resize and reconfiguration. Definitions and uploads may be staged by control transactions. A submission crosses once. Use `(ctx, id, ptr, len)` copy-in for payloads and explicit bounded caller-owned output buffers for queries. Copy before returning, retain no Chez pointer, never unwind across FFI. Use exact u32 epochs. No per-draw C calls or exposed `webgpu.h` structs.

All reducer u64 values including requests, physical IDs, offsets, sequences and byte totals use unsigned `[lo hi]` u32 pairs in state, traces and hashes on CLJ, CLJS, CLJD and Jolt. Lift the native safe-number ID cap for the new codec. Compare high then low, add/subtract with carry/borrow, multiply with checked 16-bit limbs and reject overflow or underflow before effects. Never flatten through JS Number. Rebuild before ID exhaustion. Check narrower host limits before conversion.

P0 pins the generic codec and golden vectors. The 40-byte little-endian header is magic[4], version u16, flags u16, total bytes u32, epoch u32, surface slot u32, surface generation u32, request u64, record count u32 and batch-relative blob start u32. Bind one surface per submission in a multi-surface context, with zero/zero reserved for offscreen. Align the section and each blob start to eight bytes. References use offsets relative to the blob section and exact byte lengths excluding padding. Each record has generic operation u16, flags u16 and inclusive aligned byte length u32, followed by spec-shaped fields, counted arrays and checked offset/length references into the blob section. Use zero padding to eight bytes. Define scalar widths, enum tables, presence bits and per-version limits in one schema. Reject unknown versions, tags or flags, invalid UTF-8, overflow, truncation, out-of-range IDs, misalignment, overlapping sections, trailing junk and impossible counts before executing. Decode to validated operations independent of scene vocabulary. Golden tests must include an independent Rust reader and portable encoder. Optimize by interning definitions and packing flat records directly.

Keep OS window/display ownership and thread affinity in `surface.rs`. Validate live AppKit, Android and Linux display/window pairings and generation, handle resize, acquisition refusal and detach, and retain the owner through final use. Keep `events.rs` loss and coalesced completion evidence outside saturable diagnostics. A queue submit that succeeded returns acceptance even if present then fails. Report present failure separately. Host callbacks only enqueue facts. Polling has finite budgets and a progress path during admission stalls.

**Readback.** Production uses a ledger-charged staging buffer and ordered copy submission on queue 0. Emit `[:readback epoch request source rect format stride]` with explicit supported format and 256-byte-aligned row stride covering the row. Track submit acceptance and completion normally. Map asynchronously, poll without blocking, and return `[:readback-ready epoch request blob-ref extent format stride]` or a correlated error. Hold the staging charge until copy retirement, unmap and release. Timeout cancels delivery only. Bound output leases and discard stale generations. The separate test-only blocking path on a drained, isolated context permits RGBA8 unorm, padded rows stripped to tight RGBA and a 30-second timeout. Its host-local copy submit never enters production sequencing or frame loops.

**Flutter.** Preserve Canvas as a peer. Fix the P1-severity `:auto` bug in P0. Probe actual initialization and whole-frame support. On definite pre-submit GPU unavailability or failure choose software only if it covers the whole frame, report the reason and selected backend, otherwise refuse. Explicit `:gpu` fails visibly. Never replay uncertain GPU work or report an empty frame as success. Freeze the working Flutter GPU and shaderbundle path until §7 retirement. Acknowledge presentation only after painter success.

A separate `dart:ffi` / `TextureRegistry` project needs a committed Flutter workload that Canvas cannot satisfy and an isolated spike proving all seven gates on each required Android and Apple configuration.

1. Demonstrate compatible texture import/export, format, orientation, alpha and color.
2. Prove producer completion and visibility before Impeller samples.
3. Obtain a real Flutter consumer-release fence, including dropped frames.
4. Prevent reuse or destruction until both sides release, including multiple outstanding frames.
5. Preserve platform-thread ownership, registration, resize generation and unregister ordering.
6. Recover from background, restoration, detach and device loss without stale handles or stranded callbacks.
7. Measure copies, frame latency, memory and pool bounds against the workload budget under sustained load.

## 7. Transplant and deletion ledger

Paths are repository-relative. In this table **P** means `src/cljc/dao/postgraphics/`, **W** means `src/cljs/dao/postgraphics/`, **F** means `src/cljd/dao/postgraphics/` and **N** means `native/jolt-wgpu/src/`. Retire means after replacement gates, never a compatibility shim. **Y** means `src/cljc/yang/postgraphics/`. Paths in the source column describe the baseline unless marked greenfield. Keep implementation-specific code outside the Layer 1 dependency closure.

| Disposition | Source | Destination and responsibility |
|---|---|---|
| Keep and split | P `path.cljc` | Retain `flatten-path`, `triangulate-fill`, `dash-phase` and `expand-stroke`. Move draw-specific vertices to `yang.postgraphics.wgpu.ui` |
| Keep below semantics | P `font.cljc` | Transplant `layout-text-runs`, `path-glyph-placements`, atlas normalization and quad math into Y `wgpu/text.cljc`. Expose pure shaping metrics separately |
| Keep and split | P `math.cljc`, `packing.cljc` | Keep matrix, pose, normal and near-clip math. Reuse `pack-indices!` and numeric packing techniques in descriptor-driven Y `wgpu/packing.cljc`. Retire fixed uniform and vertex assumptions |
| Keep | P `raster.cljc` | Preserve `render-2d!` and shadow, AO and temporal reference functions in the CPU oracle behind Y `software.cljc`, outside the semantic dependency graph. Use independent fixtures for uncovered effects |
| Keep and refactor | P `terminal.cljc` | In the presentation driver keep cursor binding, `begin-submission!`, `submission-accepted!` and `ack-presentation!` separation. Move neutral geometry projection to P `geometry.cljc` and candidate compilation to Y `interaction.cljc` |
| Replace | P `lowering.cljc`, `validation.cljc` | Leave baseline `lowering.cljc` and `validation.cljc` untouched throughout P2. Retire them only at P3 cutover after replacement gates pass. In the candidate retain pure color, dash and segment predicates. Replace `validate-frame!` and `lower-frame` dispatch. Remove current `dao.gui.event.policy` and `dao.gui.event.trace` imports from lowering. Move atlas checks and physical restrictions down |
| Greenfield | P `uast.cljc`, `profile.cljc`, `derive.cljc`, `geometry.cljc`, `{world,view,query}.cljc` | `dao.postgraphics` root admission, closure resolution, transformations, provenance neutral geometry, viewer facts and spatial queries (physics simulation lives in `dao.engine`) |
| Greenfield | Y `{wgpu,interaction,a11y,software}.cljc` | Compiler entry points, immutable manifests and bindings. Use existing `yang.frontend` and `yang.stage`. Exporters attach independently |
| Greenfield | Y `wgpu/{ui,text,packing,scene,xr,media,compute,composer}.cljc` | Domain fragments, independent compute compilation and cadence-paced display composition. Only the composer joins display ports |
| Greenfield | Proposed `src/cljc/dao/{gltf,video}.cljc` | Neither namespace exists in src. P4+ glTF maps parsed assets to prototypes and tracks. Video publishes sample descriptors and local provider leases. P3 uses §9 offline fixtures |
| Migrate | `src/cljc/dao/gui/compiler.cljc` and [GUI v2](dao.gui.v2.md) | P2 add parallel direct `dao.postgraphics` World emission from measured layout, including region metadata, portals and panels. P3 update GUI contract and remove flat-op producer after parity |
| Extract then delete | P `wgpu_renderer.cljc`, `mock_wgpu.cljc` | Transplant encode/admission, event, drain, delayed-fact and retirement cases into `src/cljc/dao/nao/wgpu/{custodian,mock}.cljc`. Delete old effect dispatch |
| Greenfield | `src/cljc/dao/nao/wgpu/{stream,schema,codec,headless,remote}.cljc`, `src/cljs/dao/nao/wgpu/web.cljs`, `src/jolt/dao/nao/wgpu.jolt` | Generic command/fact streams, headless and remote adapters, validation, flat encoding, browser executor and Jolt FFI. Keep the schema independent of graphics |
| Consolidate then retire duplicates | P `wgsl.cljc`, W `web/wgsl.cljs`, N `{ui,mesh,mesh_unlit,post,cascades}.wgsl` | P `wgsl.cljc` contains only the legacy Packed12F fill, image and instanced trio. Retire it wholesale. Consolidate the five suites from browser and native into a single Y `wgpu/shaders/{ui,mesh,mesh_unlit,post,cascades}.cljc` corpus. Migrate specialization and entry-point tests. Delete duplicate sources and `include_str!` use |
| Retire/delete | P `binary.cljc`, `src/jolt/dao/postgraphics/wgpu.jolt` | Preserve checked integer handling, mip arithmetic and dispatch tests only. Replace old descriptor, command and poll codecs outright |
| Keep shell, rewrite internals | N `lib.rs`, `context.rs`, `replay.rs` | Retain context isolation, validation and readback. Replace pipeline selection, decode and encode with generic object tables and replay. Move target revision policy out |
| Keep | N `surface.rs`, `events.rs` | Preserve acquire/present ownership, `AsyncFacts`, completion/loss saturation tests and asynchronous event collection |
| Retire/delete | W `web/gpu.cljs`, `web/gpu/{device,draw,lifecycle,resources}.cljs`, `web/pipeline.cljs` and `web/wgsl.cljs` | Replace browser renderer, resource cache and `dispatch` with `yang.postgraphics.wgpu` and thin executor. Retain browser shell in W `web.cljs` and isolate `web/{xr,platform_view}.cljs` host bindings |
| Keep peers | W `web/canvas.cljs`, F `flutter.cljd` and `flutter/canvas.cljd` | Preserve `submit-software!`, widget/backend selection and Canvas painting including `paint-3d!`. P2 remove the browser renderer import and Flutter shell lowering/renderer imports. Adapt Flutter Canvas pass consumption to the software projection and migrate semantic preflight and region reporting. Verify standalone builds before P3 deletion |
| Freeze then retire | F `flutter/{gpu,texture}.cljd` | Freeze v10 Impeller after P0 honesty repair. Deprecate and remove GPU entry points and GPU-only assets at P3 retirement. Keep any peer texture helpers independently. Removal requires explicit Owner ratification of Android GPU retirement and the disposition of affected workloads at P3 sign-off. Canvas remains supported and explicit unavailable GPU requests fail |

Delete all old wire branches including `:legacy-mock`, Layout-1, Layout-2 kinds 0..23 and opcodes 0x15..0x1e. No universal `Packed12F`, baked Rust shader, per-host shader fork or backwards transcoder survives. Historical fixtures may document old behavior outside v11 execution.

## 8. Delivery plan and stop conditions

| Phase | Work in dependency order | Required exit |
|---|---|---|
| **P0 — Freeze and baseline** | Triage existing worktrees by diff. Take correctness fixes only for near depth, Mac windowed portable demo, Jolt `jolt_wgpu_device_epoch` return (`:int64` currently versus Rust `u32`), Flutter auto failure. Freeze old wire growth. Baseline sparse and game-scale admission and rehearse flat W2 packing. Pin semantic and Yang manifest schemas, static versus cadence ports, `dao.nao.wgpu.stream` schema, limits, fixtures and acceptance semantics for future `dao.nao.wgpu.md` review | Green baseline, working Mac demo, explicit backend failure tests and Architect agreement on device contract |
| **P1 — Shared shader source** | Consolidate five suites under `yang.postgraphics.wgpu.shaders.*` in the isolated candidate, pilot mesh on both hosts. Correct depth, AO reconstruction, cascade w guard, float/sRGB output, glyph and stencil entry points. Freeze comparison traces | Identical hashes for identical inputs, baseline test inventory green, CPU-covered readbacks within 2/255 |
| **P2 — Portable custody, browser first** | Implement `dao.postgraphics` profiles and `dao.gui.compiler` World emission first. Build Yang catalog selection, static stages, sibling compilers and cadence composer against flat `dao.nao.wgpu.schema`, pure custodian and mock. Run candidate Chrome with `yang.postgraphics.wgpu` and dynamic arenas. Migrate GUI producer and Canvas peers in parallel. Keep v10 CLJS fully buildable with baseline `lowering.cljc` untouched | Compiler boundary and cadence checks, cross-runtime traces, both admission benchmarks, custom materials, Chrome parity, browser tests and isolated peer builds pass. Report actual executor LOC and projected net CLJS reduction excluding frozen baseline. Stop on domain dispatch in executor |
| **P3 — Native proof and retirement** | Probe explicit layouts, compute, optional NV12/P010 versus R8/RG8 and R16Uint planes on Metal, Vulkan and D3D12. Check Chrome conversion. Implement codec and replay. Replay Yang output in headless, native and Chrome tests. Run unchanged executors across §9 workloads | Before deletion require three-workload parity, W2, dispatch, Mac demo, GUI compiler and contract migration, standalone Canvas builds and explicit Owner ratification of Flutter Android GPU retirement and workload disposition at P3 sign-off. Hold baseline on any failure. After sign-off remove frozen CLJS, native wire, GPU path and duplicate shaders together, rebuild and audit actual LOC delta |
| **P4 — Flow and production domains** | Audit Flow validation and settlement, enforce one writer, wire bounded static, snapshot and device channels separately. Exercise remote session fencing. Complete GUI rounded shapes, shadows, styled runs, backdrop and blends through semantic definitions. Integrate glTF, video and `dao.engine` simulation field interfaces. Production loaders and decoders may follow | Barrier, recovery, observer and soak tests pass with zero host ABI additions |

P0–P4 do not promise every named effect on every device, a full game engine, media decoder, XR runtime, browser embedding service or Flutter texture bridge. Domain representation is broader than initial implementation coverage. If product scope contracts to baseline rendering, revisit investment after P1 with the Owner. Maintain separate build targets with no shared compatibility decoder until P3 sign-off. A failed pre-cutover proof leaves the isolated baseline available without changing the semantic contract.

## 9. Verification matrix

These are release criteria, not claims of passing runs. Record revision, runtime, adapter, limits, fixture addresses, profile, seed, hashes, raw timing distribution, peak ledger values and refused cases. A skipped platform leaves its gate open. Admission warm-p95 budgets are per-runtime: CLJS carries the absolute reference budget; Jolt carries a no-regression bound against its quiet-host P0 `:spin` anchor, with the absolute millisecond value tracked as a cross-runtime performance goal (Jolt performance track, architect ruling 1797365100000). Correctness falsifiers are absolute on every runtime. Anchor-relative bounds require the quiet-host capture rule; a contended-host p95 is citable for falsification only, never as a quantitative regression baseline.

| Gate | Runtimes and fixtures | Falsifier |
|---|---|---|
| Semantic purity | CLJ, CLJS, CLJD, Jolt replay the same EDN and canonical Jing vectors (1 = 1.0, −0.0 = 0, 0.28, safe integer limit and rejection above it). Install a new profile without core edits. Inject cycles, missing exports, singular shapes and §2.2 leaks | Different semantic hashes, hidden device dependencies, unresolved execution or host error in semantic validation |
| Compiler boundaries | P2 load Layer 1 alone, select all four Yang siblings from immutable catalog snapshots and replay the same root. Test duplicate revision conflict, unknown, ambiguous and incompatible pins. Audit the transitive `dao.nao.wgpu.*` dependency graph and run generic compute without Yang, visual IR or higher-level inference modules | Forbidden Layer 3 dependency, backend import in semantic closure, host binding in manifest, lost typed refusal, sibling cursor interference or terminal requiring semantic dispatch |
| Static stages | P2 seal bounded inputs, stall a second output, unblock and compare exact order with uninterrupted execution. Exercise single-item and in-band `:seal` commits, premature end, a gap and failed specialization | Duplicate, missing or reordered emission, read ahead while full, or publication without a valid commit trigger and complete dependencies |
| Cadence | P2 replay 120 Hz ticks with a stalled static stage, idle World, overwritten tracking ring, late XR pose, delayed geometry candidate, late fragment and surface rollover. P4 repeat through Flow | Blocking on static history, mixed artifact revisions, geometry diverging from the frozen selection, stale pose after gap, unbounded polls, two submissions per attempt or lease grant inferred from telemetry |
| Terminal portability | P3 replay equivalent negotiated plans on browser, native and headless with local bindings. P4 exercise remote reconnect and refused capabilities | Host-specific compiler fork, divergent covered output, physical IDs crossing epochs or retry of uncertain submission |
| Sparse UI admission | P0 baseline and P2 gate on CLJS and Jolt. Warm a balanced 10,000-node tree, change three leaf transforms per frame at 120 Hz for 10,000 frames. Include validation and root hashing. Report allocations, cache misses and p95 on pinned hardware | Warm `:spin` work p95 ≥ 1.5 ms on CLJS (absolute reference budget). On Jolt, warm `:spin` work p95 > 1.10 × the quiet-host P0 Jolt `:spin` anchor (no-regression; quiet-host rule in bench/postgraphics/SPEC.md), with 1.5 ms retained as a tracked cross-runtime performance goal owned by the Jolt performance track, not a P2 admission falsifier. On both runtimes: unchanged subtree rehash or disagreement with periodic full recomputation outside timing |
| Heterogeneous game admission | P0 baseline and P2 gate on CLJS and Jolt. Warm a 10,000-node scene, then update 2,000 dynamic entity transforms and 100 skinned rigs every frame at 120 Hz for 10,000 frames via owner-local scratch and sealed pose fields. Time assembly, validation, sealing and local publication. Report warm p95, allocations and post-GC live bytes on pinned hardware. Retain sampled snapshots across buffer reuse and compare lazy digests with independent full canonical recomputation outside timing | Warm `:spin` work p95 ≥ 2.0 ms on CLJS (absolute reference budget). On Jolt, warm `:spin` work p95 > 1.10 × the quiet-host P0 Jolt `:spin` anchor (no-regression; quiet-host rule in bench/postgraphics/SPEC.md), with 2.0 ms retained as a tracked cross-runtime performance goal owned by the Jolt performance track, not a P2 admission falsifier. On both runtimes: escaping transient or writable alias, changed retained data, lazy digest mismatch, per-entity topology rebuild on motion alone or unbounded post-GC growth |
| Model binding | P2/P3 CPU and WGSL heat-ramp emission and custom velvet scattering, divergent derivative and recursive negative fixtures | Naga or browser rejection of admitted models, stale specialization hit, unsafe acceptance or CPU mismatch beyond declared tolerance |
| Physics | 120 Hz physics versus 60 Hz display, stalled media, dropped display, delayed buffer consumers and device recovery | Lost tick, early A/B reuse, revision aliasing or violations of §3.2.1 exact/visual bounds |
| Streams and observation | All portable runtimes attach two readers, repin contrast, detach one, rotate and clip a region, delay presentation, recenter an eye, verify bidi cluster/caret/preedit maps across providers, hand off an idle UI, split focus, transfer drag across windows and raycast a skinned occluder | Cursor interference, missing source derivation, stale hit/focus/a11y geometry or duplicate input route |
| Geometry | CLJ/CLJS/CLJD path, math, font, packing and raster suites. Exercise parity holes, thin crossings, long zero-containing dashes, closed seams, six-byte indices, empty glyphs, curved shear and 0.29, 0.07 and 0.006 px halos | Truncation, orientation inversion, different winding, expansion beyond padding or q other than 0.29, 0.07 and 0.00 respectively |
| Composition | Nested masked opacity group over contrasting background, moving projective clip, MSAA, overlapping transmission, two portals and HUD | Outside-root bleed, stale snapshot, wrong clip extent, ordering or view alias |
| Cache and custody | CLJ/CLJS/CLJD/Jolt mock traces port `wgpu_renderer_test.cljc` and terminal async tests. Pan 16 images for 1,000 frames after warmup. Exercise two surfaces at full budget including shared and distinct shader modules and pipeline binaries, child failure, parent failure, digest hits and drain failures | New image vertex allocation during pan, omitted residency, double charge, premature debit, stolen reservation, lost pins or duplicate resume |
| Atlas and transients | Same reducer traces, 256 changing uploads, reader A suspended, writer B claims, writer C competes, new reader arrives. Delay write ack, cross cap with and without drain | Reader slips past B, C claims same transition, stale sample, premature reuse, unbounded arena or effects on denied allocation |
| Native boundary | Rust tests and Jolt `test/dao/postgraphics/wgpu_dispatch_check.jolt`. Golden two-surface selection, stale generation, aligned blob offsets, u64 carry/borrow, destroy rc, readback timeout and failed acquisition. Corrupt each record class, saturate diagnostics, inject loss, present failure after acceptance, stale epoch and out-of-order completion | Decoder disagreement, partial replay on malformed input, negative submit after acceptance, missing loss/prefix or stale mutation |
| Peer honesty | Chrome `web/canvas_test.cljs`, `web/gpu_test.cljs`, `web_test.cljs` and CLJD Flutter tests on emulator and real devices. Force initialization failure and unsupported mixed frame | Blank success, partial fallback, silent explicit-GPU downgrade or software claiming unsupported semantics |
| Three workloads | Chrome and native render (A) nested stencil UI with outlined curved text, (B) animated skinned glTF PBR, (C) YUV planes plus 3D and overlapping UI. Include asymmetric orientation, near-plane and shadow probes. Use the offline bundles below and compare compute against CPU | Any workload-specific terminal change, wrong occlusion/order, or fixed deterministic SDR sample error above 2/255 per channel against peer and available CPU reference. Pin separate linear HDR tolerances before runs |
| **W2 encode** | Jolt, 1,000 draws, equal warmed descriptor mix and payload on same machine and build mode. Compare frozen baseline trace with generic flat packing. Warm 200 frames, time 2,000 per run for three runs, monotonic clock from admitted plan through final contiguous bytes, excluding FFI/GPU wait. Report GC and separate end-to-end timing | **Any steady-state p95 > 2 ms or > 1.10 × matched baseline p95**. Require both bounds before deleting baseline |
| Flow and endurance | All portable schedulers plus Chrome/native. Reject aliased second writer. Permute producers, omit a seal, delay video, lose command/fact, reset device and run 10,000 changing XR frames | Split submission, nondeterministic slot order, invalid recovery, premature lease return, memory growth beyond configured bounds, OOM or nonzero outstanding claims after proven teardown |
| Retirement audit | Inspect native shader inventory, browser and Jolt dependency graphs, all 21 baseline test files under `test/dao/postgraphics/` and their mapped replacements | Any native `.wgsl`, old decoder reachability, duplicate browser policy, upward event dependency or lost behavioral coverage |

**P3 offline fixtures.** Pin preparation tool revision, source addresses and golden outputs in Jing manifests. B uses pre-parsed glTF 2.0 EDN nodes, skins, tracks, material bindings and accessor metadata with little-endian typed binary position, joint, weight, index and animation buffers. C uses predecoded NV12 and P010 little-endian plane files plus EDN PTS, stride, extent, siting, range, primaries, matrix and transfer descriptors. Include SDR/HDR switches and matched external-import and plane results. Only fixture providers read bytes. Neither gate needs a production importer or decoder.

### Review decisions still requiring evidence

* P0 must pin per-device memory limits, maximum frame and blob sizes, deadline policy and supported color tolerances. Use measured workloads to size channels. A slot count alone cannot establish bounded residency. The admission-bench deadline policy is pinned by pacing Ruling 3 as corrected (architect ruling 1797365100000): re-anchor after untimed audit/GC; boundary-successor exclusion (Sparse 19, Game 38); raw = boundary-successor-misses + adjusted with dual reporting; unchanged predicate for non-boundary frames; `:deadline-misses` schema marker (scalar=1, map=2).
* Browser handoff, actual display, GPU completion and external release have distinct evidence. Each surface adapter must state which milestone it can prove before enabling input or reuse.
* The browser size target and native symbol count are design budgets. W2, three unchanged-host workloads and correct retirement are the cutover gates. Flutter consumer-release evidence remains outside this roadmap.
