# dao.nao.wgpu — portable device streams

## 1. Authority and stream shape

dao.nao.wgpu is essentially reframing WGPU API as a dao.stream API. WGPU functionality is available as a dao.stream.

The declarative command and fact vocabulary is the Layer-3 API. The governing contracts are
[`dao.stream.md`](./dao.stream.md) and [`dao.stream.host-boundary.md`](./dao.stream.host-boundary.md)
(§§2.2–2.3, Test 2). See [postgraphics v11](./dao.postgraphics.v11.md) for the client stack.

Under Test 2 of `dao.stream.host-boundary.md`, a GPU device is an external IO
boundary: it mutates world state, executes asynchronously in a separate
hardware domain, and fails for world-dependent reasons (device loss, swapchain
outdating, VRAM exhaustion). Exposing WGPU directly as a `dao.stream` turns the
`dao.postgraphics.wgpu` terminal—and any `dao.nao` compute producer—into one
portable `.cljc` stream composition across JVM, browser (CLJS), Dart (CLJD),
and Jolt.

```text
host GPU (navigator.gpu | wgpu-rs | headless | mock)
  └─ dao.nao.wgpu              declarative GPU commands & facts as dao.stream: this document
       ├─ dao.postgraphics.wgpu   one portable terminal driver (World + View → GPU stream)
       │    ├─ yang.postgraphics.wgpu   compiles Layer 1 Visual IR → dao.nao.wgpu commands
       │    └─ dao.postgraphics.terminal  observes facts cursor → :dao.terminal/presented-geometry
       ├─ dao.nao.compute         independent compute / physics / ML producers
       └─ dao.stream.remote       remote GPU forwarding, trace capture, deterministic replay
```

A GPU device retains no readable command history, so a `dao.nao.wgpu` handle
declares **`#{:writer :closable}`** (no `reader` surface, per `dao.stream.md`,
*Surfaces*). Inbound GPU facts—readiness, queue acceptance, presentation
milestones, completion prefixes, readback bytes, diagnostics, and device loss—
are deposited by the host boundary adapter onto a **facts stream** supplied by
the composition, where any number of interpreters hold independent
non-destructive cursors.

The stream TYPE (`:dao.stream/type :dao.stream/wgpu`) conforms to the `dao.stream` family
conventions — the `dao.stream.datagram` precedent governs the type axis — while the DATA
identity of commands and facts is `:dao.nao.wgpu/*` per owner ruling; type-family and
data-identity are distinct axes, so the precedent is honored, not violated.

Audit every Layer-3 namespace's transitive dependencies on each target, including generated code.
`dao.nao.wgpu.*` has zero dependencies on `dao.postgraphics.*`, `yang.*`, `yin.vm` or the
`dao.nao` inference/vLLM modules. Standalone compute must run with all four absent.

Following `dao.stream.md` (*Creation and Attachment*, deferred local
acquisition) and `dao.stream.host-boundary.md` (§4.1):

1. **Host-composed constructor.** A host constructs its `dao.nao.wgpu`
   transport entry by closing over non-portable host resources:
   - `:facts` — the deposit writer handle for `:local/wgpu-facts`, together with
     its admission declaration (configuration provenance, never interrogated).
   - `:surfaces` — a map from symbolic `:slot` keywords (e.g. `:main`) to
     host-local surface objects (`HTMLCanvasElement`, `NSView`,
     `ANativeWindow`, `wl_surface`).
   - `:imports` — optional host-local resolver mapping opaque lease tokens to
     external textures (`GPUExternalTexture`, `IOSurface`, `AHardwareBuffer`).
   - `:budgets` — explicit byte/count ceilings (`:device-bytes`,
     `:readback-bytes`, `:max-in-flight`, `:max-resources`).
2. **`create!` returns immediately.** Calling `create!` with
   `{:dao.stream/type :dao.stream/wgpu ...}` mints the logical-stream identity
   and returns `{:dao.stream/outcome :dao.stream/ok :dao.stream/handle h}` at
   once. Actual GPU adapter/device acquisition runs asynchronously at the
   boundary and deposits `:dao.nao.wgpu/ready` (or `:lost`) on `:facts`.
3. **Portable descriptor:**

```clojure
{:dao.stream/type            :dao.stream/wgpu
 :dao.stream/identity        id
 :dao.nao.wgpu/backend    :webgpu} ; :webgpu | :wgpu-rs | :headless | :mock
```

- The descriptor contains **no** OS window handles, DOM nodes, native pointers,
  or live leases.
- `attach!` on another host returns `:dao.stream/not-found` unless a remote
  bridge (`dao.stream.remote`) explicitly forwards this logical stream.

Permanent acquisition failure deposits its reason and closes the logical stream. Close fences
appends immediately and cancels pending acquisition. Late readiness cannot reopen a closed handle.
Closed-to-writes and teardown completion are distinct evidence.

### 1.1 Axiom conformance

**Real WGPU calls happen only in the host seams. Portable code sees only the stream.**

**Axiom 1 — Everything is a Stream (`DW:16`).** `dao.nao.wgpu` exposes WGPU functionality as
a `dao.stream` boundary. The outbound command stream (`:dao.nao.wgpu/*` commands written via
`append!`) and the inbound fact stream (`:dao.nao.wgpu/*` facts deposited by the host adapter
onto the composition-supplied `:facts`) are append-only portable I/O. No portable operation
waits, parks, or invokes a callback; every asynchronous host result arrives solely as a fact
deposit. The host seams are **explicitly local, non-migratable direct-I/O modules**
(`DW:45-46`): **Chrome WebGPU** (`navigator.gpu`, `dao.nao.wgpu.web`,
`src/cljs/dao/nao/wgpu/web.cljs`) and **Jolt wgpu-native** (`wgpu-rs =29.0.0`,
`dao.nao.wgpu.jolt`, `src/jolt/dao/nao/wgpu.jolt` + `native/jolt-wgpu`) are the named hosts;
`:headless` is the browser/native seam with no `:surfaces`; `:mock` is the pure portable
interpreter. The descriptor names its `:backend` explicitly
(`:webgpu | :wgpu-rs | :headless | :mock`); nothing about host availability is implicit, and
portable behavior never assumes a host seam (`DW:46`). Each seam is implementation-private,
called only by the boundary that owns it, and classifies host errors into data
(`HB:582-588`; E1.4).

**Axiom 2 — Interpretation Creates Semantics (`DW:17-20`, `DW:50-60`).** The command and fact
streams are pure syntax; the stream owns no privileged semantics. The boundary is **just one
interpreter** of the command stream. A **mock interpreter** (`dao.nao.wgpu.mock`) constructs
deterministic residency/eviction/retirement accounting; a **replay/trace interpreter**
(`dao.stream.remote` capture) reconstructs the ordered command/fact history; the **real
device executor** (`dao.nao.wgpu.web`/`.jolt`) constructs GPU effects. All three read the SAME
append-only commands and facts and each builds its own semantics; none is the stream's own
meaning, and none consults another to run (`DW:55-60`). Graphics meaning (Visual IR, layout,
typography, scene, composition) stays in Layer 1/2; the `:attempt →
:dao.terminal/presented-geometry` join is constructed by the terminal interpreter, not
privileged by the stream.

**Peer-terminal framing is a DESIGN REQUIREMENT to test, not a metaphor.** Because the
boundary is one interpreter among many, an independent peer terminal reading the same
command/fact streams MUST reconstruct the same presented geometry and final accounting. This
is gated, not asserted: multi-observer facts (zero cursor interference, exact `:attempt`
correlation), the four-runtime mock differential (same canonical command bytes + same
injected fact schedule ⇒ same outcomes/accounting, G5), and the DaoStar peer-demo (`V:535`
peer honesty). A peer that diverges on identical data falsifies the contract.

**No-callbacks invariant (`DW:28`).** Host callbacks (`onSubmittedWorkDone`, `mapAsync`,
`popErrorScope`, `device.lost`, `requestAnimationFrame`, wgpu-rs completion/loss) only enqueue
facts onto `:facts`; no callback reaches portable code (E1.4). Cadence is driver policy (OD-5).
Presentation arrives as a fact. Same-task acquire/encode/submit/present protects the acquired texture's lifetime.

### 1.2 Ergonomic entry point (`dao.nao.wgpu/open-gpu!`)

Per `dao.stream.md` (*Creation and Attachment*), code that knows its transport
statically calls the transport's functions directly—no `dispatch-table` or
ambient global registry is involved. Rather than requiring callers to assemble a
facts stream, mint an initial `:dao.stream/newest` cursor before `create!`, and
wire host transport plumbing by hand, the top-level `dao.nao.wgpu` namespace
provides `open-gpu!`, which accepts a plain declarative map describing the
desired GPU (analogous to opening a file by name):

```clojure
(dao.nao.wgpu/open-gpu!
  {:power    :high-performance  ; :high-performance | :low-power
   :backend  :wgpu-rs           ; :webgpu | :wgpu-rs | :headless | :mock
   :surface  :main              ; symbolic surface slot (omit for headless/compute)
   :features #{}                ; optional requested feature keywords
   :limits   {}})               ; optional requested device limits
```

- **Optional host-composition overrides.** A `:facts` override supplies a
  deposit writer, a reader on the writer’s destination sequence, and that
  destination’s admission declaration, as `{:writer w :reader r :admission a}`.
  The host composition declares that both handles address that sequence. Pass
  the writer and declaration to the boundary. Callers may also pass `:surfaces`
  (explicit symbolic-slot-to-host-surface map), `:imports`, or `:budgets`.
- **Cursor-before-create ordering.** Before calling the selected boundary’s
  `create!`, call `(stream/cursor r :dao.stream/newest)`. This position includes
  the first deposit caused by create while retained. Eviction and gap recovery
  follow §4.1.
- **Default facts stream.** Without a `:facts` override, create a fresh local
  evicting `:local/wgpu-facts` stream per open, following §4.1. The
  implementation declares its finite default entry count, retained payload
  bytes, and maximum fact and diagnostic sizes in one default admission policy.
  Evict oldest entries to enforce both retention ceilings. Bound diagnostics
  and cap readback requests before dispatch so every valid fact, including its
  readback representation and envelope, fits the declaration. The boundary uses
  the supplied declaration. Consumers requiring a complete history supply a
  finite generation and drive rotation under §4.1.
- **Non-blocking open outcome map.** `open-gpu!` returns
  `:dao.stream/invalid-spec` for a malformed selection or override and
  `:dao.stream/not-found` for a recognized backend unavailable on this target.
  Return any non-`ok` result from facts creation, cursor minting, or boundary
  creation unchanged. A failed facts creation or cursor mint does not start
  boundary creation. On success return
  `{:dao.stream/outcome :dao.stream/ok :gpu h :facts r :cursor c}`, where `h`
  is the writer/closable from `:dao.stream/handle` and `c` is the minted facts
  cursor. This local result carries live handles. Each interpreter may use its
  own cursor on `r`. Later acquisition failure arrives as `:dao.nao.wgpu/lost`
  and closes the GPU logical stream as specified in §1.
- **Host-local static dispatch.** `dao.nao.wgpu` is a host-local composition
  namespace. Each target’s `open-gpu!` branches on the explicit `:backend` and
  calls the corresponding owning boundary’s constructor. Real GPU I/O remains
  in that boundary’s private host seam. There is no registry, registration
  side effect, or host discovery. `:webgpu` selects the browser implementation,
  `:wgpu-rs` the Jolt implementation, and `:mock` the command-map interpreter.
  `:headless` selects the target’s compiled-in browser or native implementation
  with no bound surfaces and preserves `:headless` in its descriptor. A target
  with no such implementation returns `:dao.stream/not-found`. A non-headless
  call that names `:surface` must supply its binding in `:surfaces`. A headless
  call requires an empty surface map and no `:surface`.
- **Fresh identity per open.** Each successful open creates a fresh logical GPU
  identity and independent boundary, even if the selected adapter is the same.
  The host supplies exclusive live surface bindings to each boundary and
  handles physical sharing explicitly. Opens never pool or reuse boundaries.
  Caller-supplied facts streams may be shared, with facts correlated by logical
  GPU identity and epoch.
- **Close ownership.** The caller closes the returned GPU handle. On close or
  permanent acquisition failure, the owning boundary releases its default facts
  writer after final owed deposits and closes the owned facts stream so
  retained history remains readable through its tail. It leaves caller-supplied
  facts open. On failure before a GPU handle is returned, the facade closes any
  default facts stream it allocated. Neither discarding the returned reader nor
  reaching a facts gap releases GPU custody. Gap handling follows §4.1.

## 2. Values

The `:dao.nao.wgpu/*` command and fact keys are
`op`, `event`, `device`, `epoch`, `request`, `sequence`, `id`, `action`, `kind`, `usage`,
`size`, `offset`, `data`, `format`, `extent`, `mips`, `samples`, `layout`, `lease`, `digest`,
`wgsl`, `bindings`, `vertex`, `attempt`, `surface`, `steps`, `uploads`, `present?`, `source`,
`slot`, `generation`, `revision`, `expected-revision`, `next-revision`, `stencil-reference`,
`alpha`, `transfer`, `result`, `milestone`, `reason`, `detail`, `stride` and
`backend`. The pass command carries one ordered `steps` vector and bounded inline
`uploads` (§2.1), superseding the earlier separate pass and copy vectors.

Values are plain data compatible with `dao.stream` codecs, including CBOR and Transit.
Binary payloads use immutable host bytes in process or standard padded Base64
(`dao.stream.base64`) across serialization boundaries. The boundary copies or seals host
bytes on append. GPU objects, host handles and writable aliases stay local.

Every command carries `:dao.nao.wgpu/op`, `:dao.nao.wgpu/epoch` and `:dao.nao.wgpu/request`.
The epoch must match the active `:dao.nao.wgpu/ready` epoch.

Assign requests at the single device ingress, after producer arbitration. Use checked unsigned
`[lo hi]` pairs on all four runtimes for requests, sequences, byte totals and wide offsets, with
exact u32 epochs/generations. Reject overflow before effects and rebuild before exhaustion.
`full`/`invalid-value`/`closed` do not consume a request or retain executable work. On `ok`,
record `(device,epoch,request,canonical-command-digest)` once. Identical duplicates replay
recorded disposition without GPU execution. The recorded disposition includes refusal facts:
a refused request replays its refusal, and a corrected payload under the same request is a
conflicting duplicate that refuses. Conflicting duplicates refuse. Maintain bounded
deduplication records plus an eviction floor: requests below it are stale and never executed.
Unknown-effect transport errors freeze dependent work; absent resolution isolate/tear down the
epoch, never infer rejection from silence.
Specify versioned canonical command bytes, including map/set ordering, defaults, UTF-8, numeric
widths/normalization, Base64 equivalence and immutable byte ownership. Copy or seal host bytes
at append; no retained writable alias is legal. Cache identity uses these bytes and dependency
identities, never host map iteration order. One host collector numbers fact deposits and fences
epoch transitions. Retain early completion evidence until correlated acceptance; suppress
duplicate/stale evidence and do not bridge completion holes. Record actual external fact arrival
order for replay; do not demand identical asynchronous hardware schedules. Four-runtime
differential gates compare exact canonical command bytes, mock outcomes, normalized fact traces
and final accounting under the same injected host schedule; physical visuals/compute use
separately declared tolerances. Include u64 carry/overflow, changed map insertion order,
duplicate requests, conflicting retries, early/out-of-order completion, stale epoch and
facts-gap recovery vectors.

### 2.1 Outbound commands (written via `append!`)

Examples illustrate command shape. The versioned schema defines complete signatures and defaults.

#### 1. Resource lifecycle (`:dao.nao.wgpu/resource`)

```clojure
;; Allocate a logical buffer
{:dao.nao.wgpu/op      :dao.nao.wgpu/resource
 :dao.nao.wgpu/epoch   1
 :dao.nao.wgpu/request [10 0]
 :dao.nao.wgpu/id      :mesh/fox-verts       ; logical key (keyword, string, or vector)
 :dao.nao.wgpu/action  :put                  ; :put | :patch | :release
 :dao.nao.wgpu/next-revision [1 0]
 :dao.nao.wgpu/kind    :buffer               ; :buffer | :texture | :import
 :dao.nao.wgpu/usage   #{:vertex :copy-dst}
 :dao.nao.wgpu/size    4096                  ; bytes (for :buffer)
 :dao.nao.wgpu/data    <bytes-or-base64>}    ; optional initial or patched bytes

;; Allocate a logical texture
{:dao.nao.wgpu/op      :dao.nao.wgpu/resource
 :dao.nao.wgpu/epoch   1
 :dao.nao.wgpu/request [11 0]
 :dao.nao.wgpu/id      :tex/cloth
 :dao.nao.wgpu/action  :put
 :dao.nao.wgpu/next-revision [1 0]
 :dao.nao.wgpu/kind    :texture
 :dao.nao.wgpu/format  :rgba8unorm-srgb
 :dao.nao.wgpu/extent  [512 512 1]           ; [w h depth-or-layers]
 :dao.nao.wgpu/mips    1                     ; default 1
 :dao.nao.wgpu/samples 1                     ; 1 or 4, default 1
 :dao.nao.wgpu/usage   #{:sampled :copy-dst}
 :dao.nao.wgpu/data    <bytes-or-base64>
 :dao.nao.wgpu/layout  {:bytes-per-row 2048 :rows-per-image 512}}

;; Patch an existing logical buffer slice
{:dao.nao.wgpu/op                :dao.nao.wgpu/resource
 :dao.nao.wgpu/epoch             1
 :dao.nao.wgpu/request           [13 0]
 :dao.nao.wgpu/id                :buf/existing
 :dao.nao.wgpu/action            :patch
 :dao.nao.wgpu/kind              :buffer
 :dao.nao.wgpu/generation        1
 :dao.nao.wgpu/expected-revision [1 0]
 :dao.nao.wgpu/next-revision     [2 0]
 :dao.nao.wgpu/offset            [0 0]
 :dao.nao.wgpu/data              "AAAAAA=="}

;; Release a logical resource (boundary retires it after in-flight passes complete)
{:dao.nao.wgpu/op      :dao.nao.wgpu/resource
 :dao.nao.wgpu/epoch   1
 :dao.nao.wgpu/request [99 0]
 :dao.nao.wgpu/id      :mesh/fox-verts
 :dao.nao.wgpu/action  :release}
```

- `:put` allocates or replaces the logical resource under `:id`. Replacing an
  ID currently pinned by an in-flight pass allocates fresh backing storage and
  retires the old backing once its readers complete—never mutating in-flight
  memory.
- `:patch` writes a byte slice (buffer) or sub-rectangle (texture) to an
  existing resource, serialized after prior readers on the device queue.
- Reads carry the expected generation and committed revision. Writes to existing resources
  carry the expected generation, `:dao.nao.wgpu/expected-revision` and the unique consecutive
  `:dao.nao.wgpu/next-revision`. A fresh allocation has no expected revision.
- `:kind :import` binds an opaque provider lease token under `:id` with `lease`, extent and
  format. An opaque external texture uses one lease and a WGSL `texture_external` binding.
- Planar video uses separate ordinary plane resources sharing one provider lease/fence obligation,
  or an explicitly atomic plane bundle. For plane uploads, `command/plane-resource` authors a
  single-mip 2D `:texture` with `#{:sampled :copy-dst}` usage and the supplied row stride.
  NV12 uses R8/RG8 unorm planes sampled as float. P010 uses R16Uint for both planes, with Cb
  and Cr in adjacent chroma texels and each 10-bit little-endian code in bits 15:6. Describe the
  physical texture extent and format in the provider's plane table. Color conversion and
  range/chroma reconstruction are authored in WGSL. Pin the provider lease through every
  plane consumer (§5.1).
- `:mips N` allocates the mip levels. Yang authors mip generation as render/compute steps
  with declared filters. The boundary charges derived views, pipelines and staging used by
  those steps. Allocated, unwritten levels are structurally valid.

- `:release` removes the logical name immediately and destroys the underlying
  GPU object (and all derived views/bind-groups) once all referencing
  submissions retire.

#### 2. Program registration (`:dao.nao.wgpu/program`)

```clojure
{:dao.nao.wgpu/op       :dao.nao.wgpu/program
 :dao.nao.wgpu/epoch    1
 :dao.nao.wgpu/request  [12 0]
 :dao.nao.wgpu/id       :prog/ui-quad
 :dao.nao.wgpu/digest   "<blake3-hex>"       ; verified against UTF-8 WGSL bytes
 :dao.nao.wgpu/wgsl     "<canonical-wgsl>"
 :dao.nao.wgpu/bindings [[[0 0] :uniform  #{:vertex :fragment} {:dynamic? true :min-size 64}]
                            [[0 1] :texture  #{:fragment} {:sample :float :dim :2d}]
                            [[0 2] :sampler  #{:fragment} {:kind :filtering}]]
 :dao.nao.wgpu/vertex   [{:stride 16 :step :vertex
                             :attrs [[0 0 :float32x2] [1 8 :float32x2]]}]}
```

- Explicit `:bindings` and `:vertex` declarations are required (no WebGPU
  `layout: "auto"`), preserving deterministic cross-host validation and
  caching.
- The boundary validates WGSL against `:digest` (and any host-configured
  trusted-module policy), compiles the shader module once per epoch/digest, and
  interns `BindGroupLayout`, `PipelineLayout`, and `RenderPipeline` /
  `ComputePipeline` objects lazily on first `:pass` use, keyed by canonical
  pipeline identity below.

#### 3. Pass submission (`:dao.nao.wgpu/pass`)

```clojure
{:dao.nao.wgpu/op      :dao.nao.wgpu/pass
 :dao.nao.wgpu/epoch   1
 :dao.nao.wgpu/request [42 0]
 :dao.nao.wgpu/attempt :attempt/71           ; opaque correlation token for presentation driver
 :dao.nao.wgpu/surface {:slot :main :generation 7} ; optional; required if presenting
 :dao.nao.wgpu/uploads
 [{:resource :buf/uniforms :generation 1
   :dao.nao.wgpu/expected-revision [1 0]
   :dao.nao.wgpu/next-revision     [2 0]
   :offset [256 0] :data "AAAAAA=="}]
 :dao.nao.wgpu/steps
 [{:kind   :render
   :colors [{:target :surface                   ; :surface or {:resource id :mip 0 :layer 0}
             :load   :clear :clear [0 0 0 1] :store :store
             :resolve nil}]                     ; optional MSAA resolve target
   :ops
   [{:program   :prog/ui-quad
     :entry     {:vertex "vs_main" :fragment "fs_main"}
     ;; Explicit pipeline and sampler state fields are listed below.
     :state     {:topology :triangle-list :cull :none}
     :bind      {[0 0] {:resource :buf/uniforms :generation 1 :revision [2 0] :offset [0 0] :size 64 :dynamic-offset 256}
                 [0 1] {:resource :tex/cloth :generation 1 :revision [1 0] :mip 0 :mips 1 :layer 0 :layers 1}
                 [0 2] {:sampler {:min :linear :mag :linear :address :clamp-to-edge}}}
     :vertices  {0 {:resource :mesh/fox-verts :generation 1 :revision [1 0] :offset [0 0] :size 4096}}
     :index     {:resource :mesh/fox-idx :generation 1 :revision [1 0] :format :uint16 :offset [0 0] :size 1024}
     :dao.nao.wgpu/stencil-reference 0
     :viewport  [0 0 800 600 0 1]
     :scissor   [0 0 800 600]
     :draw      {:indexed? true :count 6 :instances 1 :first 0 :base-vertex 0 :first-instance 0}}]}
  {:kind :compute
   :ops  [{:program  :prog/particles
           :entry    "cs_main"
           :bind     {[0 0] {:resource :buf/particles-in :generation 1 :revision [1 0]}
                      [0 1] {:resource :buf/particles-out :generation 1
                               :dao.nao.wgpu/expected-revision [1 0]
                               :dao.nao.wgpu/next-revision [2 0]}}
           :dispatch [256 1 1]}]}]
 :dao.nao.wgpu/present? true}
```

One pass command is one atomic queue submission. It may carry bounded `:dao.nao.wgpu/uploads`
of immutable bytes with explicit buffer slices or texture subresources and layouts. Preflight the complete
command, reserve backing and staging, snapshot versions, then stage uploads and ordered steps
for one submit. If the host uses independent queue writes, record their effects and dispositions
separately from later draw or dispatch failure. The boundary interns inline views, samplers and
bind groups. Measure separate setup, readback and surface controls as well as the frame crossing.

A pass carries one ordered `:dao.nao.wgpu/steps` vector. A step is a complete render pass,
complete compute pass, or copy operation. Copy variants are buffer-to-buffer, buffer-to-texture,
texture-to-buffer and texture-to-texture. Buffer slices declare offset and size. Texture
subresources declare mip, layer, origin, aspect and extent. Buffer/image copies declare the byte
layout, including bytes per row and rows per image. No pass crosses step boundaries. Render
passes have independent depth and stencil load/store/clear/read-only fields. Draw state declares
per-target blend components and write masks, depth compare/write/bias, stencil front/back
compare/fail/depth-fail/pass operations and read/write masks, primitive front
face/cull/topology/strip index format, and multisample count/mask/alpha-to-coverage. Each draw
supplies `:dao.nao.wgpu/stencil-reference`, optional blend constant, viewport and scissor.
Program binding declarations and pass bindings are indexed by `[group binding]`; declarations cover uniform,
storage, read-only storage, sampled/depth/integer/unfilterable/multisampled textures, storage
textures with access/format/dimension, samplers and external textures. Views specify dimension,
format, aspect, mip/layer ranges. Samplers specify U/V/W addressing, min/mag/mipmap filtering,
LOD clamps and comparison. Texture creation declares dimension and legal view formats; texture
patch declares mip, aspect, origin, extent and layout. Pipeline identity includes complete
canonical binding/vertex signatures, WGSL digests, stage entry points, typed specialization
constants and specialization digest, target/depth formats, primitive, blend/depth/stencil and
multisample state. Validate every field and hazard before dispatch. Unknown required fields or
unsupported enum values refuse; do not silently ignore them.

For storage buffers the layout selects read-only storage or read-write storage.
Storage-texture access is feature-gated. Match binding access to WGSL, layout, usage and hazards.
Refuse stencil operations on depth-only attachments. P2 uses CPU-encoded direct or indexed draws and dispatch. Refuse indirect
before dispatch with `:unsupported` until a versioned capability defines argument layouts,
size, bounds, usage, alignment and feature gates.

A presenting pass names the configured slot and its current generation. See §4 for
same-task presentation and credit settlement.

#### 4. Asynchronous readback (`:dao.nao.wgpu/readback`)

```clojure
{:dao.nao.wgpu/op       :dao.nao.wgpu/readback
 :dao.nao.wgpu/epoch    1
 :dao.nao.wgpu/request  [43 0]
 :dao.nao.wgpu/source   {:resource :tex/offscreen :generation 1 :revision [1 0] :mip 0 :layer 0 :rect [0 0 256 256]}
 ;; Buffer source alternative: {:resource :buf/out :generation 1 :revision [1 0] :offset [0 0] :size 1024}
 :dao.nao.wgpu/format   :rgba8unorm}
```

Readback pins the exact source version and participates in normal request, acceptance and
sequence accounting. Allocate ledger-charged MAP_READ/COPY_DST staging and copy on queue 0.
Texture readback requires a single-sample copy source, a valid mip/layer and nonempty in-bounds
rectangle, and one of `:rgba8unorm`, `:bgra8unorm`, `:r32uint` or `:rgba16float`. Row stride is
a multiple of 256 bytes and covers the row. Charge stride × height, cap at one blob and zero
row padding. Report buffer byte range separately from texture extent, format and stride.
Map asynchronously and copy out sealed bytes. Report the exact padded stride and delivered length
for textures or the exact requested buffer byte count. Keep output bytes accounted until delivery
ownership settles and discard stale results.
Timeout cancels delivery only. Hold staging through copy retirement, unmap and confirmed release.
The isolated host-local readback test may wait up to 30 seconds for tight RGBA8 with padding stripped.

#### 5. Surface control (`:dao.nao.wgpu/surface`)

```clojure
{:dao.nao.wgpu/op         :dao.nao.wgpu/surface
 :dao.nao.wgpu/epoch      1
 :dao.nao.wgpu/request    [2 0]
 :dao.nao.wgpu/slot       :main
 :dao.nao.wgpu/action     :configure         ; :configure | :detach
 :dao.nao.wgpu/generation 7
 :dao.nao.wgpu/extent     [800 600]
 :dao.nao.wgpu/format     :bgra8unorm
 :dao.nao.wgpu/alpha      :premultiplied
 :dao.nao.wgpu/transfer   :srgb}
```

- `:slot` names a symbolic surface previously bound in the host-composed seam
  (§3). `:generation` strictly increases on every reconfiguration so late
  passes targeting an older size are rejected cleanly.

## 3. Inbound facts and validation

### 3.1 Inbound facts (deposited onto the facts stream)

Every fact deposited onto the host-composed facts stream carries
`:dao.nao.wgpu/device` (the logical-stream identity),
`:dao.nao.wgpu/epoch`, `:dao.nao.wgpu/event`, and (when correlated)
`:dao.nao.wgpu/request`. The following 14 keywords are the closed set of
`:dao.nao.wgpu/event` values.

| `:dao.nao.wgpu/event` | Meaning and key fields |
|---|---|
| `:dao.nao.wgpu/ready` | Device epoch is live. Carries `:limits`, `:features`, `:budget-bytes`, `:milestone` (`:browser-handoff` \| `:native-present-return` \| `:compositor-confirmed` \| `:displayed`). |
| `:dao.nao.wgpu/dispatched` | Provisional queue-sequence fact prior to validation settlement (G1). The command is dispatched and owns a provisional `:sequence` and pins; acceptance is not yet proved. Carries `:request` and `:sequence`. Resolves to `:submitted`, `:execution-failed`, or `:acceptance-unknown`/`:lost`. |
| `:dao.nao.wgpu/submitted` | Irrevocable acceptance after request-scoped validation. Carries monotonic `:sequence`. |
| `:dao.nao.wgpu/acceptance-unknown` | Dispatch occurred and acceptance remains unproven. Carries `:reason`. Retain pins, freeze dependent work and await correlated evidence. |
| `:dao.nao.wgpu/execution-failed` | Correlated post-dispatch failure. Carries request, sequence, reason and affected revisions. Writes or allocations may already have issued. |
| `:dao.nao.wgpu/presented` | Presentation outcome for `:request` and `:attempt`. Carries `:surface`, `:generation`, `:result` (`:ok` \| `:outdated` \| `:failed`), `:milestone`, and optional `:reason`. |
| `:dao.nao.wgpu/completed` | GPU finished all submissions through `:sequence` (monotonic prefix watermark). |
| `:dao.nao.wgpu/readback-ready` | Async readback succeeded for `:request`. Carries `:data` (bytes/Base64) and either buffer byte range or texture extent, format and stride. |
| `:dao.nao.wgpu/readback-failed` | Async readback failed for `:request`. Carries `:reason` and `:detail`. |
| `:dao.nao.wgpu/refused` | Known rejection before dispatch. Schema, reference and budget rejection leave committed state unchanged and allocate nothing. Carries `:reason` and `:detail`. |
| `:dao.nao.wgpu/evicted` | Correlated eviction/needs-upload fact for an opt-in reconstructible logical resource (OQ-3). Carries `:id`, the evicted version/digest and `:reason :needs-upload`; use is refused until the producer restores the exact version within budget. |
| `:dao.nao.wgpu/diagnostic` | Non-fatal validation warning or shader compilation message. Carries `:reason` and `:detail`. |
| `:dao.nao.wgpu/lost` | Device lost or unrecoverable epoch error. All prior logical resources and sequences are invalid; a new `:ready` with `epoch' > epoch` signals recovery. |
| `:dao.nao.wgpu/closed` | The handle is closed to writes. Host retirement requires separate teardown proof. |

If a diagnostic exceeds the facts destination's diagnostic limit, the boundary
may set `:dao.nao.wgpu/detail` to `:dao.nao.wgpu/detail-omitted`. The bounded
diagnostic keeps its reason and envelope and must fit the declared limit.

### 3.2 Whole-command validation

Validate shape, required fields, closed enums, resource references and the transitive dependency
closure before dispatch. Check usage, alignment, texture blocks, bounds and overlap for all copies,
including texture-to-buffer. Validate resource revisions and leases as in §5.1. Publish the versioned
field, default, enum and limit tables and golden commands for each supported variant before Wave D
implementation.

### 3.3 Closed profile vocabulary

The portable profile uses keyword enums and usage sets. Sample counts are 1 or 4. Storage-buffer
and storage-texture access are constrained by §2.1.

```text
format    rgba8unorm bgra8unorm rgba8unorm-srgb bgra8unorm-srgb rgba16float
          r8unorm rg8unorm r16uint r32uint depth24plus-stencil8 depth32float
          bc1-rgba-unorm bc3-rgba-unorm
vertexFmt float32 float32x2 float32x3 float32x4 uint32 uint32x2 uint32x4
          unorm8x4 uint16x4 sint32
bufferUse copy-src copy-dst index vertex uniform storage map-read
texUse    copy-src copy-dst sampled storage-binding render-attachment
visibility vertex fragment compute
writeMask red green blue alpha
dimension 2d 2d-array cube cube-array
aspect    all depth-only stencil-only
address   clamp-to-edge repeat mirror-repeat
filter    nearest linear
compare   never less equal less-equal greater not-equal greater-equal always
binding   uniform storage read-only-storage sampler texture storage-texture external
samplerKind filtering non-filtering comparison
sampleType float unfilterable-float depth sint uint
access    write-only read-only read-write
stepMode  vertex instance
topology  triangle-list triangle-strip line-list line-strip point-list
indexFmt  uint16 uint32
front     ccw cw
cull      none front back
blendOp   add subtract reverse-subtract min max
factor    zero one src one-minus-src src-alpha one-minus-src-alpha dst
          one-minus-dst dst-alpha one-minus-dst-alpha src-alpha-saturated
stencilOp keep zero replace invert increment-clamp decrement-clamp increment-wrap decrement-wrap
load      load clear
store     store discard
alpha     opaque premultiplied
transfer  srgb linear
milestone none browser-handoff native-present-return compositor-confirmed displayed
result    ok outdated failed
reason    invalid unsupported stale capacity timeout outdated lost validation provider internal gap needs-upload
```

## 4. Single writer, progress and evidence

The handle declares `#{:writer :closable}`. Before and after close, `descriptor` returns
`:dao.stream/ok` with `:dao.stream/descriptor` and `:dao.stream/identity`. The boundary's
`append!` is total and nonblocking.

| Append outcome | Meaning |
|---|---|
| `:dao.stream/ok` | Accepted onto the boundary's ordered execution path. Acceptance by the GPU is proved separately by `:dao.nao.wgpu/submitted`. |
| `:dao.stream/full` | Acquisition pending (`:dao.stream/retry? true`), submission or swapchain credits exhausted, or admission needs certified retirement to fit. No execution. |
| `:dao.stream/invalid-value` | Malformed map, unknown operation, missing required field or non-finite number. No execution. |
| `:dao.stream/closed` | Handle closed to writes. No execution. |
| `:dao.stream/transport-error` | Synchronous host failure with unknown acceptance. Reconcile before dependent work. |

Policy gating at the stream layer is composed as middleware. Device refusals are
`:dao.nao.wgpu/refused` facts. `close!` is idempotent, fences appends, tears down owned
GPU resources and deposits `:dao.nao.wgpu/closed` when the facts writer can still accept it.

| Evidence | Boundary transition |
|---|---|
| Fresh `:dao.nao.wgpu/ready` | Bind the epoch, clear device-local identities and let the producer rebuild from pinned sources. |
| Admitted command | Reserve the complete closure and credit, pin transitive hits and reserve reader/write claims before suspension. Move once to pending on issue. |
| Full or confirmed append | Preserve identical retryable output on full. Record confirmed disposition once. |
| Definite pre-dispatch rejection | Cancel unused claims, pending revisions and presentation credit. Keep realized allocations and separately accepted writes charged. |
| `:dao.nao.wgpu/dispatched` or `:dao.nao.wgpu/acceptance-unknown` | Dispatch owns the provisional sequence and pins. Freeze dependent reads/writes and hold leases while acceptance is unresolved. Isolate the epoch if the effect stays indeterminate. |
| `:dao.nao.wgpu/submitted` | Irrevocable acceptance after request-scoped validation. Transfer claims once to in-flight ownership on queue 0. Publish revisions on validated success evidence. |
| `:dao.nao.wgpu/execution-failed` | Settle correlated post-dispatch failure and affected revisions. Quarantine realized backing through confirmed cleanup. Isolate the epoch for unattributable or indeterminate effects. |
| `:dao.nao.wgpu/presented` | Correlate device, epoch, request, attempt, slot and generation. Release presentation credit only. |
| Certified `:dao.nao.wgpu/completed` prefix W | Retire correlated accepted uses through W once. Coalesce certified prefixes by maximum and retain early evidence until correlated. A single job cannot bridge a hole. |
| Async prefix progress | Service bounded completion, lifecycle and prerequisite work during stalls. Producers pace using the certified prefix and full. Isolated host-local test waits are test policy. |
| Loss, reset or unrecoverable gap | Fence ingress, cancel continuations, quarantine unresolved imports with the old owner until proven teardown, then rebuild at a fresh epoch. Discard stale evidence for current state. |

Native publishes acceptance from the synchronous submission index. Browser publishes it after
request-scoped validation settles. Browser queue return alone leaves acceptance
pending. Publish successful presentation only after validated acceptance and the declared
handoff/present milestone. Completion proves retirement. Successful compute publication also
requires validated writes and successful completion. A boundary collector serializes settlement,
deduplicates equal evidence and reconciles contradictions. Uncertain dispatch retains ownership
and forbids automatic resubmission.

### 4.1 Facts retention and observable closure

Composition supplies a bounded evicting ring or a finite complete-history facts generation.
For finite generations the driver seals and rotates ahead of capacity, accounting for asynchronous
facts still owed by in-flight work. The boundary deposits into the active generation without
interrogating retention. Bound fact payloads, diagnostics and retained bytes including readback
output. Any unexpected non-`ok` deposit fences the device and closes the GPU resources it owns.
Subsequent appends observe closure. Deposit `:dao.nao.wgpu/closed` if possible. A gap on
`:facts` or the command stream freezes ingress and requires teardown and producer rebuild
from retained sources before new work. Skipped facts prove neither retirement nor presentation.

### 4.2 Same-task presentation and surface credits

Prepare dependencies, including asynchronous compilation, before acquisition. Within one
synchronous `append!`, acquire the current surface texture, encode, submit once and immediately
present on native or hand off to browser composition. Hold the view only in that task, with
no yield, wait, caching or publication. On pre-dispatch failure drop the unpresented references.
The driver owns browser/native cadence. Manual, worker and offscreen stepping may use any legal
task. Deadline, credit and generation are explicit data.

If presentation credit is exhausted, return `:dao.stream/full` before execution and retain the
exact command while its attempt remains valid (§7). An outdated presentation fences that
generation and marks the surface unconfigured. The driver configures a strictly greater generation
and replans after acknowledgement. Refuse late passes for older generations before dispatch.
After submit, presentation failure produces a separate `:dao.nao.wgpu/presented` failure,
leaving queue acceptance and GPU pins governed by their own evidence.

## 5. Device residency

The boundary owns physical objects, interning, admission and retirement. Composition supplies one
P2 writer ingress for display and independent compute. The terminal driver owns cadence and
the terminal interpreter joins presentation facts to geometry. Visual IR, layout, typography,
scene and composition stay upstream.

Single ledger shared by compute, all surfaces and domains. P0 hard accounted ceiling **512 MiB
per device**, with overlapping sublimits 128 MiB modules plus pipelines, 128 MiB imports, 64 MiB
transient uploads and 64 MiB readback staging. Apply each applicable predicate in checked pair
arithmetic.

```text
prospective(needed) = live + pending-create + quarantined-destroy + reserved + needed
admit iff prospective(needed) <= budget
```

Count physical backing once, including attachments, reserved swap images, resolves, histories,
depth and every arena. Charge buffers at allocated capacity. For each mip i use
max(1,floor(side/2^i)) independently. Multiply ceil(width/blockW) × ceil(height/blockH) ×
blockBytes × layers × samples, sum all levels. BC1/BC3 use 4×4 blocks of 8/16 bytes. Other
blocks 1×1, R8 one, RG8 and R16 two, RGBA16 and conservative depth24plus-stencil8 eight, others
four. Round each backing to 64 KiB. Use the larger of this estimate and provider-reported
footprint including hidden planes or alignment. Imports need a trustworthy bound. Refuse unknown
backing count or unbounded imports. Aliases and child views reference parent. Structural
metadata has zero VRAM charge in its bounded host cache.

On misses reserve 64 KiB-rounded maxima of negotiated conservative estimate and these floors.
Module 256 KiB + 8 × source bytes, compute binary 1 MiB + 4 × linked source bytes, render binary
2 MiB + 4 × linked source bytes (unique modules per binary). Charge module and binary
separately, each once per shared residency key. Raise estimates for measured larger footprints
before enabling profile. Refuse realization without defensible bounds. Logical budget cannot
certify driver reclamation.

Reserve the complete dependency closure before realization. Keep bounded counts for derived
objects, held command/blob bytes, outstanding requests and delivered bytes as well as per-class
byte budgets. The descriptor/pass metadata cache (32 MiB) and held command and referenced bytes
(128 MiB) are bounded host memory outside the VRAM ledger. Serialize competing admissions across surfaces. On a fit move reserved bytes to
pending-create on issue and live on acknowledgement. Drop a definite failed create's charge
and quarantine ambiguous creates. Recheck `prospective(0)` before spending a reservation.
A reclaiming reservation can exceed prospective capacity while reclamation is pending.
Select the shortest fitting eligible eviction prefix and remove lookup aliases before reclaiming.
If certified prior retirement can make room, suspend and keep servicing lifecycle and dependencies.
Otherwise refuse before partial allocation. Resume exactly once after all applicable budgets fit.

Derived cache objects may be evicted subject to budgets and pins. Named resources remain
resident until release unless the producer opts into a reconstructible version/digest/re-upload
protocol. Opted-in eviction produces a correlated `:dao.nao.wgpu/evicted` fact. Use is
refused until the producer restores the exact version within budget. The producer owns
reconstruction and the boundary has no World or retained-source resolver.

### 5.1 Boundary invariants

1. **Single writer, one queue.** Explicit local P2 ingress arbitrates all producers, including
   display and compute, before append. V1 uses queue 0. P4 adds Flow single-writer checks
   and lease fencing at every append across topologies.
2. **All-or-nothing admission.** Validate the whole command and apply every applicable budget
   predicate before effects. Pure rejection leaves committed state byte-identical with zero
   allocations. If host realization fails, quarantine temporary allocations until cleanup.
   Uncertain dispatch cannot roll back issued effects.
3. **One ledger per device.** Account once for every allocation across surfaces and domains,
   including all mip levels, layers, samples, attachments, resolves, histories, atlases, buffers,
   imports, staging, modules and pipeline binaries. Aliases and views reference their parent.
4. **Pin-through-completion.** Snapshot the transitive generation/revision closure and pin
   pending, accepted and suspended readers, including hits, imports and readbacks. Keep pins
   through certified completion, or proven teardown for unresolved ownership. Replacing a pinned
   ID allocates fresh backing. Patches serialize after prior readers. Release removes the name
   immediately and retires the backing after readers settle. Ambiguous dispatch retains pins.
5. **Child-before-parent teardown.** Remove groups and all child views before the backing,
   and pipelines before modules. Debit only on parent success with zero children. Failed
   destruction keeps the charge quarantined and fails the waiting admission.
6. **Deterministic eviction.** Order eligible victims by ascending `[last-used-frame alloc-seq]`.
   Exclude current, pending, suspended, unknown and unretired pins, protected attachments,
   active imports and atlases. Never wait on a reader to evict a selected victim.
7. **Revision discipline.** Commands carry the expected immutable generation and committed
   revision of each read, and expected and unique consecutive next revision for each write.
   The boundary derives and validates the access closure. Rebinding cannot change a
   pinned snapshot. A successor closes its predecessor to new readers. External readers
   cannot see pending data. Later steps may read earlier ordered writes in the same command.
   Partial or ambiguous writes make destinations unreadable until resolved or rebuilt.
8. **External lease pinning.** Leases are single-acquisition, epoch/provider-scoped tokens with
   bounded bytes/count, validity and opaque conversion and consumer-fence evidence. Import
   just in time or copy while valid. Release once after every pending and accepted consumer,
   including planes and copies, retires or teardown is proven, and all external fences settle.
   Definitely unused rejected leases may return immediately. Unknown acceptance retains
   them with the old owner. Remote import needs a receiving-host token or owned bytes.
9. **Acceptance evidence.** Follow §4. `:dao.nao.wgpu/submitted` is irrevocable.
   Unknown acceptance stops dependent work. Loss isolates the epoch. Completion is
   certified by the queue prefix, never synthesized.
10. **Transient uploads and atlas readers.** Key immutable writes by epoch, usage, layout,
    size and verified digest. Re-pin hits; align slices and avoid wrapping over pending
    ranges. Remove failed hits and retain charges until safe cleanup. Reap eligible unpinned
    uploads after encode, acceptance and retirement once at least four encodes old. Default
    transient in-flight cap is 16. Throttle on async prefixes. Atlas R→R+1 closes R to new
    readers and waits for all admitted readers. Reject duplicate transitions and queue only
    consecutive FIFO successors. Publish after confirmed ordered success. Uncertain atlas
    writes invalidate the atlas and dependents and signal loss.
11. **Readback staging.** Charge staging through retirement, unmap and delivery or cancellation,
    then release on confirmation. Timeout cancels delivery only. See §2.1.
12. **Determinism.** The same commands and injected fact schedule produce the same mock
    dispositions, residency, eviction and retirement accounting on all four runtimes.
    Capture external arrival order for replay.

## 6. Host seams

Each entry is implementation-private and called only by its owning boundary. It takes host
arguments, returns or deposits plain data, classifies errors into data and reports unsupported
capability explicitly. All asynchronous results are stream evidence (§1.1).

- **P2 browser** (`src/cljs/dao/nao/wgpu/web.cljs`). Use direct `navigator.gpu`, explicit
  layouts, same-task presentation and request-scoped validation. Keep host surface, media
  and XR bindings local. Distinguish browser handoff from scanout.
- **P3 native** (`src/jolt/dao/nao/wgpu.jolt` and `native/jolt-wgpu`). Use
  `wgpu-rs =29.0.0` with local surface ownership, event collection and an independent
  native decoder. The earlier v11 proposal listed 18 symbols. The implemented layout-2
  predecessor has 22 production exports (§8).
- **Headless and remote.** Headless uses no bound surfaces and renders to offscreen resources
  with readback. Remote uses `dao.stream.remote` to forward commands and facts. Negotiate schema,
  limits, features and local bindings, and fence reconnections with a fresh epoch.
- **Mock.** Pure command-map interpreter with deterministic accounting and injected
  outdated, loss, full, transport-error and acceptance-unknown schedules.

### 6.1 P3 minimal batch ABI

Use seam-scoped `abi_version`, bounded `last_error`, `open`, `close`,
`attach_surface`, `detach_surface`, `submit_batch` and `poll_facts`. Specify the versioned
context, buffer lengths, statuses and ownership. An opaque context scopes serialized calls.
Open returns the context through a caller-owned out parameter. Batch input supplies context,
pointer and length. Output uses context where applicable, a caller-owned pointer, capacity
and written length. Copy whole output items. A short buffer reports the required length
without copying or consuming the item. Validate pointer, length and nonaliasing.
Version and bounded thread-local last error work before opening a context.

Use fixed-width C arguments and in-band controls for configure, readback, resource, program
and pass commands. Define a bounded versioned flat codec with scalar layout and widths,
enum tables, alignment, blob bounds, counts and per-version limits before native implementation.
The [P3 flat command batch specification](dao.nao.wgpu.flat-codec.md) pins version 1. The
[batch ABI reference](../../native/jolt-wgpu/README.md) pins the seam's fixed-width signatures,
result-code taxonomy and handle-lifetime rules; this section and that reference agree — where
they appear to differ, the reference and the shipped `exports.darwin` are authoritative and the
divergence is a defect to file.
Both independent portable and Rust decoders must validate the complete batch before effects
and agree on golden vectors. Checked u64 arithmetic applies in the portable mock and native
seam. Copy all input before returning, retain no Chez pointers and never unwind across FFI.
Frame uploads and control work can travel with one submission crossing, with object interning
inside Rust. Measure crossing counts and bytes.

Preserve context isolation, local window/display ownership and affinity through final use,
bounded polling and explicit rc-to-fact classification. Short output consumes no fact.
Keep loss and certified prefixes outside saturable diagnostics. Distinguish definite pre-dispatch
failure from unknown acceptance. A known submit remains accepted if later presentation fails.

Result codes are normative here. Zero means success; every nonzero result maps to exactly one
class, and the seam's fact stream carries the corresponding evidence record:

| Code | Class |
|---|---|
| −1 | argument — pointer, length or aliasing fault |
| −2 | invalid context — unknown handle; close of an already-drained context |
| −3 | closed — submit or poll after close drained the context |
| −4 | version — batch or descriptor version mismatch |
| −5 | refused — semantic refusal; the reason rides the fact record |
| −6 | capacity — stall; only this class is eligible for identical resubmission after draining |
| −7 | unavailable — an unadvertised feature or capability, named in the diagnostic |
| −8 | unknown acceptance — queue-call error after copy-in; the epoch is isolated |
| −9 | lost — device loss latched |
| −10 | busy — close while another call holds the context; the handle is preserved |
| −11 | outdated — stale epoch or superseded surface generation |
| −12 | unsupported — structural refusal (e.g. a forbidden depth-aspect upload) |
| −13 | hard limit — a bounded resource exhausted |
| −99 | panic — contained inside the boundary; bounded thread-local diagnostic; the context stays usable |

Until P3, retain the layout-2 ownership, return-code, copy-in and no-unwind disciplines and the
old-seam isolated Rust probe regression. P3 re-targets that probe to the new ABI.

### 6.5 Native wgpu 31 upgrade

The post-U7 batch handler pins `wgpu =31.0.1`. ABI v1 keeps native features in word 0
and the 18 WebGPU features in word 1 in v29 order. Native positions 44 and 45 remain
reserved even though wgpu reused them. The encoder omits the implicit
`CORE_FEATURES_AND_LIMITS` flag. The instance clears `STRICT_WEBGPU_COMPLIANCE` so
probes can discover native capabilities such as NV12, P010 and external textures.
Each adapter still reports its own support.

The portable upload layout keeps its explicit stride. Native staging repacks rows
to a 256-byte boundary by default. With `UNRESTRICTED_BYTES_PER_ROW` enabled, it
rounds to `COPY_BUFFER_ALIGNMENT` (4 bytes) to keep the staging buffer aligned.
The portable readback stride remains 256-byte aligned.

### 6.6 Native batch isolation and acceptance

Logical contexts can share a device. The ABI guard serializes calls across the
pool to isolate device-wide error scopes and polling. Replay checks encoding
errors before queue submission and opens separate validation, out-of-memory and
internal error scopes around `Queue::submit`. For batches with queue work, the
return value decides acceptance.

- `None` proves refusal. Return `REFUSED` and emit `FACT_REFUSED` with the
  validation reason. Discard staged writes, leave the sequence unchanged and
  start no readback mappings.
- `Some(index)` proves acceptance. Advance the sequence, commit the transaction
  and emit `FACT_SUBMITTED` for each request. A concurrent scope error becomes
  a context-local `FACT_DIAGNOSTIC`. Completion follows the queue callback.

After acceptance, `queue.present(frame)` reports its own outcome through
`FACT_PRESENTED`. Presentation failure preserves the accepted submission.
Device loss isolates the epoch and cancels outstanding deliveries. Native
`ACCEPTANCE_UNKNOWN` and `FACT_ACCEPTANCE_UNKNOWN` remain reserved ABI constants.
The native handler emits neither. The portable boundary still handles uncertain
transport handoffs under §4.

## 7. Portable terminal, static stages and cadence

Profile and target-manifest validation belong to Layer 1, in `dao.postgraphics.profile` and
`yang.frontend`. The WGPU boundary interprets the command vocabulary and negotiated capability
data. Preserve v11 §§4.2 and 5.2 static-stage, port and cadence contracts.

| Ports | Contract |
|---|---|
| :static-in → :yang.postgraphics/artifact and :yang.postgraphics/diagnostic | One finite :complete input per stage, :halt on gap. Outputs finite :complete, same policy. |
| :world :observation :tracking :cadence :surface :telemetry :current-geometry | Independent :evicting-snapshot cursors, :adopt complete replacement on gap, invalidate affected history. Telemetry never grants ownership. |
| :artifacts :selection :candidate :contribution :closed-plan :grant :release :outcome | Bounded :complete generations with :halt. Missing fragments abort barrier. Reconcile uncertain handoff before retry. |
| :local/wgpu-cmds :local/wgpu-facts | :complete with :halt or :evicting-command-with-reconcile with :reconcile. Gap freezes and isolates epoch even under lease. |

[yang.stage](../../src/cljc/yang/stage.cljc) open from oldest, all dependencies in work item or
pinned initial state. `(transform state value) → [state' [[port value] ...]]` never reads
another port. Emit one atomic artifact set keyed by source, semantic profile, compiler and
capabilities for a self-contained item. Otherwise accumulate bounded membership and commit only
on in-band `{:kind :seal :generation 7 :count 12}` with matching generation, exact unique
membership, count and dependency closure. Precheck sealed input tail for duplicate seals or
trailing members before exposing output. Fault generation on either, failed specialization, gap
or pending members at end. End bypasses transform. Flush outbox before reading, retain identical
pending emission on full and cursor/state on blocked. Keep static specialization, packing and
template generation outside display turns.

P0 default per finite generation 4096 elements or 64 MiB including reachable bytes, whichever
comes first, two generations per port with producer credits. Rotate only at complete boundaries
with checkpoint. Snapshot rings four slots and 64 MiB per port. Bound suspended work and
outboxes within port credits. One open barrier per surface, two unsettled attempts per surface.
Refuse oversized closures before partial publication. Release unreferenced generations. Measure
occupancy before production sizing. No hot unbounded log. For Flow verify actual retention,
canonicalize aliases and require exactly one writer per protected stream counting ingress and
all outputs. Across topologies check injected boot lease and monotone fence at every append.
Settle tails before close.

Composer pure transition consumes [port position value] events. Driver polls round-robin at most
four per port per turn, ≤64 events and 16 appends, reserving four events and one append for
lifecycle, one bounded host poll per turn. Capture tails at tick. For 120 Hz use rational 1/120
s periods without accumulated rounding, XR uses predicted host display timestamp. Inject
monotone clock. Cutoff is tick time, final tracking latch by predicted display minus 2 ms,
complete barrier and admit by predicted display minus 1 ms (inclusive). Use latest complete
World at cutoff including idle reuse, compatible Observation and artifacts and latest valid pose
for prediction by latch. Skip if backlog prevents proving selection. No waiting on static work.
Late pose requires a new attempt. Freeze once after sampling, for example

```edn
{:attempt-id [901 0] :epoch 4 :world-addr :hash/world
 :effective-view {:observation :hash/view :pose :hash/exact-pose :sample-us [1000 0]}
 :profile :hash/menu :artifacts :hash/set :capabilities :hash/display
 :surface [:window 3] :generation 7 :coordinate-space-id :space/main
 :positions {:world 71 :observation 20 :tracking 82 :cadence 91
             :surface 3 :artifacts 6 :telemetry 4}
 :predicted-us [9333 0] :deadline-us [8333 0] :on-missing :drop-display}
```

Display and geometry consume this identical selection. Bind logical attempt to unique [epoch
request slot generation] before dispatch. Recheck epoch, generation, deadlines and grants. On
missing tracking, seals, artifacts or credit skip whole tick unless an explicitly named
still-valid replacement is authorized, recorded and reflected in both branches. Never submit
twice. Default dispatched evidence timeout 2 s and production readback delivery 5 s. Deadline
expiry never proves retirement.

Walk authored scopes to derive ordered [producer segment] slots split on view, contributor,
clip, isolation or dependency. Key barrier by selection and plan digest. Require one seal [plan
producer fragments] per expected producer, empty explicit. Each fragment names slot, ordered
complete passes, symbolic reads/writes, prerequisites, extent, format, samples and load/store
needs. Ignore identical duplicates, fault conflicts and undeclared slots, release stale claims.
Preserve painter order and depth ties, resolve hazards and attachment lifetimes across slots,
refuse contradictions. Emit one closed plan, with separate compute ingress. Keep producer labels
and artistic policy upstream.

Surface adapter declaration requires slot, generation, coordinate space, milestone, input
threshold, GPU retirement proof and external fence source. Browser canvas declares
browser-handoff, native swapchain native-present-return, headless none with input disabled. XR
or remote must declare proven compositor-confirmed or displayed evidence to claim either.
Configure input only with explicitly accepted milestone, otherwise disabled. Handoff and present
return cannot certify display. GPU reuse requires a certified prefix plus applicable consumer
fences. Join candidate and outcome in either order by full binding and space, pin until
settlement, discard failures and stale generations. Publish :dao.terminal/presented-geometry
only on matching success at required milestone, monotonically by attempt without regression,
frame-id from zero per terminal generation. Reset invalidates stale spaces.


Composer selection, seal, assembly and hazard checks remain pure. The link target emits resource,
program and pass command maps with symbolic resources, ordered steps and inline uploads.
Canonical command bytes supply the BLAKE3 plan address. Drop producer physical-ID allocation,
descriptor/allocation byte calculations, positional encoding and requirement tuple proofs.
`word` cadence timing survives. `admit` returns the closed plan. The driver calls `append!`
and feeds the disposition back into the cadence loop.

Preserve v11 §5.2's bounded multi-port cadence reducer, frozen selection shared with geometry
lowering, compatible artifact join, complete producer seals, authored ordering, hazard checks,
credits and deadline policy. Retarget its output payload construction, link/serialization and
device-fact interfaces. Flush exact pending setup commands on full; retry an unsubmitted display
command only while its original deadline, generation and leases remain valid, otherwise cancel
that attempt and replan with a new identity. Never independently resample World/Observation for
a frozen attempt. Service lifecycle facts during all stalls. Publish presented geometry only for
a validated successful outcome at the declared milestone, correlated by device, epoch, request,
attempt and surface generation. Failures and outdated outcomes settle the attempt without
publishing geometry. Terminal driver also consumes refused/execution-failed/transport-ambiguity
evidence, with explicit recovery and lease settlement.

## 8. Atomic cutover and native coverage audit

The predecessor NWGP positional schema had 57 record kinds (11 definitions, 2 pass descriptors,
21 operations, 8 controls and 15 facts) and a 1,367-line external custodian. The cutover removes
producer physical-ID allocation, child-before-parent ceremony and seven-field requirement proofs.
See the [v11 transplant ledger](./dao.postgraphics.v11.md#7-transplant-and-deletion-ledger) for historical
wire disposition.

### 8.1 Namespace and caller disposition

| Module | Disposition | Role |
|---|---|---|
| `dao.nao.wgpu` | **NEW** | host-local `open-gpu!` composition (§1.2) with declared facts retention, cursor minting before creation, and direct calls to the selected boundary constructor |
| `dao.nao.wgpu.word` (`B:word.cljc`, 78L) | **RETAIN** | internal checked u64 `[lo hi]` math (byte accounting + producer cadence timing); ratified `V:453` |
| `dao.nao.wgpu.ledger` (`B:ledger.cljc`, 193L) | **RETAIN** | internal residency math + policy: sizing, budget defaults/clamp, admission predicate `fits?`, deterministic `reclamation`, 4-phase transitions (the `.residency` home; kept name — `catalog.cljc:3` requires it) |
| `dao.nao.wgpu.command` | **NEW** (replaces `schema.cljc` wire/codec) | declarative command/fact VOCABULARY schema: 5 command kinds + fact table + closed enum/usage tables + canonical descriptor digest + canonical command codec (native P3) + `utf8` helper |
| `dao.nao.wgpu.boundary` | **NEW** (replaces `custodian.cljc`) | boundary reducer / command interpreter: `append!` validation, admission predicate, interning by canonical digest, residency state machine, pin-through-completion retirement, same-task present, fact deposition |
| `dao.nao.wgpu.mock` (`B:mock.cljc`, 104L) | **RETAIN ns, MIGRATE shape** | deterministic command-map oracle + fault injection (`open/accounting/event/execute/replay`) |
| `dao.nao.wgpu.web` | **NEW (P2)** | browser seam `src/cljs/dao/nao/wgpu/web.cljs` (`V:449` name reused) |
| `dao.nao.wgpu.jolt` | **NEW (P3)** | native seam `src/jolt/dao/nao/wgpu.jolt` + `native/jolt-wgpu` (`V:491` name reused) |
| `dao.nao.wgpu.schema` | **RETIRED ns** | wire/codec → `command`; `utf8` → `command`; manifest validators → Layer-1 |
| `dao.nao.wgpu.custodian` | **RETIRED ns** | external reducer → `boundary` |

`word` retains 13 public symbols and `ledger` 23. Cadence timing in composer, compute and media
keeps `word`; catalog budget clamping keeps `ledger/open`. Keep `utf8` in `command` and
re-point its callers. The old enum and mask tables become semantic vocabulary tables. The
positional codec, framing constants and fact unpacker retire. Descriptor and allocation
calculations are internal to interning and residency. Move profile and manifest validators with
their tests to Layer 1. Boundary creation, fact deposition and append validation replace the
three external custodian entries. Mock keeps its five entry names, `open`, `accounting`,
`event`, `execute` and `replay`, with command maps.

The `dao.nao` layer-1 registry shard and both dependency audit roots stay in place.
The `dao.stream` layer-0 shard is unaffected.

### 8.2 Coverage before deletion

Wave D Unit 1 lands the in-place cutover in a single atomic merge unit. Land command vocabulary,
boundary, command-map mock and the retained word/ledger math with migrated tests, re-targeted
composer and Layer-1 manifest validator relocation.
Map Slice B's 19 custodian tests by behavior and failure scenario. Of the seven schema tests,
retire positional codec cases and NWGP packet goldens A–F, carry checked arithmetic into word
tests and move validator cases to Layer 1. Keep the dependency audits. Migrate the five Slice C
test files as applicable and rerun the pinned Jolt eight-suite lane with migrated coverage
and unchanged CBOR tests. The Rust probe remains an old-seam regression until P3.

Before deleting old code in the Unit-1 in-place cutover, require 4-runtime
`dao.nao.wgpu.mock` custody parity on every migrated §5.1 behavioral invariant (the Unit-1
checklist below), the migrated B/C test suites, the pinned Jolt eight-suite lane, and
CPU-oracle pixel parity. For Unit 1, CPU-oracle pixel parity means the executor-free pixel
proofs: (a) the retargeted composer's admitted NV12/P010 plane commands decoded by the
independent P3 CPU decoder against the encoded SDR goldens at ≤2/255 per channel, and
(b) the migrated CPU-oracle raster/material reference suites green on all four runtimes.
The custody mock is a command-map accounting oracle, not a draw executor; Unit 1 neither
builds nor requires one. Full three-workload final-pixel parity (A nested-stencil UI,
B skinned glTF PBR, C video planes + 3D + overlapping UI) is a Unit-2 gate: the browser-leg SDR Chrome spot-check at the v11 §9
parity tiers (strict ≤2/255 probes plus tiered full-workload bounds) (`dao.nao.wgpu.web` +
portable `dao.postgraphics.wgpu` terminal + P2 exit demo) against the CPU oracle and peer, not a Unit-1 deletion
precondition. The cross-host §9 gate stays open until the P3 `dao.nao.wgpu.jolt` leg.

Record the Unit-1 gate in the tracker. Delete the old positional schema/codec, external custodian and
old mock batch shape last in that same atomic unit. The namespace family, consumers, registry and
this contract survive. Master receives one active Layer-3 contract in the cutover.

Wave D Unit 2 follows with the browser seam, portable terminal adapter and three-workload
Chrome visual spot-check. P2 exit also includes custom-material and peer build gates. P3 closes
native codec, dispatch and cross-host gates. Baseline retirement stays behind P3 parity, W2,
Mac demo, GUI/Canvas migration and owner ratification of Flutter Android GPU
retirement and affected workload disposition. Preserve P0 baseline, P1 shared shaders, Slice A,
Slice C algorithms and P3 offline fixtures through their scheduled gates.

### 8.3 Native capability coverage gate

The 22 layout-2 production exports below are audited against `native/jolt-wgpu/exports.darwin`
and the preceding Jolt FFI in `src/jolt/dao/postgraphics/wgpu.jolt`. Command and fact names
in the table abbreviate `:dao.nao.wgpu/*`. Every production WGPU capability has a stream
equivalent. A missing equivalent fails the release gate.

| # | Native export (`exports.darwin`) | Stream command/fact equivalent | Note |
|---|---|---|---|
| 1 | `attach_surface` | `:surface :configure` (`:slot`/`:generation`) + host seam `:surfaces` binding | host surface object bound in the local seam (axiom 1); slot/generation are portable data |
| 2 | `create_buffer` | `:resource :put :kind :buffer` (`:usage`/`:size`) | logical ID replaces u64 physical ID |
| 3 | `create_context` | `dao.stream/create!` → `:ready` fact (epoch/limits/features/budget) | device/queue acquisition deferred-local; identity minted at once |
| 4 | `create_pipeline` | `:program` (WGSL+bindings/vertex) + `:pass` (boundary interns Render/ComputePipeline on first use) | pipeline is boundary-derived, not a producer command; capability reachable |
| 5 | `create_sampler` | `:pass` `:bind` inline `{n {:sampler {...}}}` (boundary interns) | **intentionally not a standalone command** — inline descriptor + interning (Ruling 3); capability reachable |
| 6 | `create_texture` | `:resource :put :kind :texture` (format/extent/mips/samples/usage) | |
| 7 | `create_texture_view` | `:pass` `:bind` texture subresource `{:resource id :mip :mips :layer :layers}` (boundary interns view) | **intentionally not a standalone command** — view is boundary-derived; capability reachable via subresource selection |
| 8 | `destroy_context` | `dao.stream/close!` → `:closed` fact | idempotent close; teardown |
| 9 | `destroy_resource` | `:resource :release` | boundary retires backing after in-flight readers complete (pin-through-completion) |
| 10 | `detach_surface` | `:surface :detach` | |
| 11 | `device_epoch` | `:ready`/`:lost` fact `:epoch` | epoch is a fact, not a query command; recovery `epoch' > epoch` (u32, `V:453`) |
| 12 | `enable_extensions` | `create!` feature negotiation → `:ready` `:features` | features negotiated at open, not toggled mid-stream; capability reachable via negotiation |
| 13 | `extension_bits` | `:ready` `:features` (bitmask) | available features reported as data |
| 14 | `last_error` | `:refused`/`:diagnostic`/`:readback-failed`/`:lost` `:reason`/`:detail` facts | host errors classified into data (E1.4 seam rule); no portable error-query command |
| 15 | `layout_version` | native seam `abi_version` (P3 minimal batch ABI) | **intentionally excluded from portable vocabulary** — seam ABI versioning detail, not a WGPU capability; boundary-internal/native |
| 16 | `poll` | `:facts` stream deposition + portable cursor `poll!` | host adapter deposits facts; interpreters read via independent non-destructive cursors, never poll the device |
| 17 | `query_capabilities` | `:ready` fact `:limits`/`:features`/`:budget-bytes` | |
| 18 | `resize` | `:surface :configure` with strictly greater `:generation` | configure covers resize (`V:451`); late passes on old generation refused |
| 19 | `submit_frame` | `:pass` (one atomic submission; `:present? true` + `:surface` for present) | one crossing per frame; transient writes staged inline (`:dao.nao.wgpu/uploads`, D1) |
| 20 | `write_buffer` | `:resource :patch` (buffer slice) / `:dao.nao.wgpu/uploads` | inline transient staging in the same submission |
| 21 | `write_texture` | `:resource :put`/`:patch :kind :texture` (`:data`/`:layout`) / `:dao.nao.wgpu/uploads` | |
| 22 | `write_texture_region` | `:resource :patch` texture subresource (mip/aspect/origin/extent/layout, G2) | conditionally exported in old seam (`wgpu.jolt:76-77,278-282` throws unsupported if absent); new contract makes it first-class `:patch` |


The portable vocabulary includes production readback, with staging and its own success/failure
facts. The predecessor's readback path was test-only. The layout version is native seam metadata.
A host-local isolated wait is test policy.

### 8.4 Canonical golden vectors

Before Wave D, publish golden command and fact vectors using the §2–§3 vocabulary. Cover
`:dao.nao.wgpu/steps`, `:dao.nao.wgpu/uploads`, `:dao.nao.wgpu/stencil-reference`,
`:dao.nao.wgpu/revision`, `:dao.nao.wgpu/expected-revision`, `:dao.nao.wgpu/next-revision`,
`:dao.nao.wgpu/dispatched` and `:dao.nao.wgpu/evicted`. Use checked `[lo hi]` u64 pairs for
requests, sequences, byte totals and wide offsets, and exact u32 epochs and generations.

## 9. Verification and acceptance

1. **Stream conformance.** On CLJ, CLJS, CLJD and Jolt, run mock surface, envelope,
   outcome-set and idempotent-close checks. No portable append or close waits, parks
   or calls application callbacks. Drive async lifecycle through facts.
   Exercise `open-gpu!` with a constructor fixture that deposits `ready` (and,
   in a separate run, `lost`) before returning. The returned cursor must observe
   that retained fact, and a second reader at the same cursor must observe the
   same fact. In a reversed-order control, minting `:dao.stream/newest` after
   that deposit must skip it. Verify that a failed cursor mint leaves the
   constructor uncalled, that unavailable and malformed selections return the
   declared outcomes, and that forced default-stream eviction yields a gap
   under §4.1.
2. **Canonical goldens and differential.** Use §8.4 vectors. Compare canonical command bytes,
   normalized facts, dispositions and final accounting on all four runtimes under identical
   injected schedules.
   Include map/set order, numeric and Base64 normalization, u64 carry/overflow, dedup/conflicts,
   stale floors and epochs, early/out-of-order completion and facts gaps. P3 requires agreement
   with an independent Rust decoder and full-batch rejection before effects.
3. **Custody and retirement.** Exercise §5.1 and every migrated failure scenario, including
   zero-effect admission, validation settlement, loss, staging, revisions, lease fences,
   child-before-parent and swapchain credits. Gate deletion per §8.2.
4. **Peer interpreters.** An independent terminal and trace observer hold noninterfering
   cursors on the same facts. Require exact attempt correlation and the DaoStar peer demo.
5. **Cross-host visual parity.** The v11 §9 workloads are nested stencil UI with outlined
   curved text, animated skinned glTF PBR and YUV planes plus 3D and overlapping UI. Parity
   probes pin `depth32float` for non-stencil 3D, near-plane and shadow depth attachments
   (stencil passes keep `depth24plus-stencil8`) and the exact piecewise sRGB curve with a
   bounded-error polynomial hi branch, never WGSL `pow`. Dedicated axis-aligned flat-fill
   and affine NV12→RGB probes, and same-hardware cross-API-layer comparisons, require
   deterministic SDR samples within 2/255 per channel with zero outlier pixels against the
   peer and available CPU reference, with matched transfer and alpha conventions under the
   same portable terminal. Cross-hardware full-workload comparisons use the v11 §9 SDR
   parity tiers (per-channel mean and percentile bounds, a bounded outlier-pixel fraction
   above 2/255, and a 32×32 tile local-error cap) instead of a zero-outlier max-delta.
   Unit 2 closes the Chrome leg. Cross-host parity stays open until the P3
   `dao.nao.wgpu.jolt` leg.
   HDR comparisons use the v11 §9 HDR parity tiers (working-unit abs + rel per-channel
   bounds, outlier-fraction and 32×32 tile caps on fp16 linear-light capture, with a
   secondary PQ 10-bit encoding gate). No HDR run is a P3 exit; the tiers unblock future
   P4 media-domain runs once the fp16 capture and comparator plumbing lands.
   Browser-leg maintenance rule (architect disposition of 1797721600002; Chrome 160-162
   risk LOW): Chrome-for-Testing EXACT builds are pinned in the blocking gate
   (159.0.8154.112/.113 at the U5 evidence time) with adapter.info/Vulkan-UUID logging, a
   non-SwiftShader assertion, stable-API/no-shader-f16 guards, depth32float mandatory, and
   lane baselines keyed by (OS, GPU, driver, CfT version) — the CPU oracle stays the single
   portable binary64 reference. Stable-pin bumps are deliberate gated PRs; a weekly CfT Beta
   canary is optional non-blocking hygiene; any Sobel edge masking is post-P3 comparator
   hardening and must never loosen the strict ≤ 2/255 flat/NV12 interior cap.
6. **W2 encode (recalibrated declared-cost bound).** On Jolt compare 1,000 draws with
   matched warmed descriptor/payload mix, machine and build against the frozen general
   layout-2 baseline. Both arms run the same warmed admitted plan through the shared
   renderer to final contiguous bytes; the canonical arm also translates the ordered
   records into command maps at the packing seam. Warm 200 frames, time 2,000 frames per
   run for three runs, monotonic clock from admitted plan through final contiguous
   canonical native bytes, excluding FFI/GPU wait. Report GC, FFI/GPU wait and end-to-end
   timing separately, and report (non-gated, directional) the shared renderer-to-packing-
   seam p95 and the packing-seam canonical/layout-2 p95 ratio so the pure codec cost stays
   visible. Require both canonical steady-state p95 ≤ 500 ms and p95 ≤ 2.50 × the matched
   baseline p95, with per-frame byte parity and an independent Rust reader. The 2.50× /
   500 ms ceilings are calibrated to the declared cost of the ratified declarative wire on
   the frozen trace and host (anchor: canonical p95 415.703 ms, ratio 2.2004× at
   `338e8d577`); they are host-local regression ceilings, not portable budgets and not a
   cadence budget. The original 2 ms absolute is retired to the P3 native codec gate
   (native encoder fed prepared admitted command objects). Baseline deletion stays behind
   P3 parity per §8.2.
7. **Native capability coverage.** Require every §8.3 equivalent. Test dispatch, loss/prefix
   saturation, stale epoch and generation, present failure after acceptance and staged readback.
   Keep v11's per-runtime admission rows 5–8/24 unchanged. A skipped runtime or backend leaves
   its gate open. Record fixture, adapter, clock, limits and revision with acceptance evidence.
