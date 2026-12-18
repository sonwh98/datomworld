# DaoStream WGPU: Declarative GPU Execution as a `dao.stream`

Status: **design proposal (follow-up to `dao.postgraphics.v11.md`)**.
Subordinate to [`dao.stream.md`](./dao.stream.md), which is the contract and
wins on any disagreement, and to the governing IO-boundary test of
[`dao.stream.host-boundary.md`](./dao.stream.host-boundary.md) (§2.2–2.3, Test
2). Every normative clause below is a rule.

## 1. Purpose and place in the stack

Under Test 2 of `dao.stream.host-boundary.md`, a GPU device is an external IO
boundary: it mutates world state, executes asynchronously in a separate
hardware domain, and fails for world-dependent reasons (device loss, swapchain
outdating, VRAM exhaustion). Exposing WGPU directly as a `dao.stream` turns the
`dao.postgraphics.wgpu` terminal—and any `dao.nao` compute producer—into one
portable `.cljc` stream composition across JVM, browser (CLJS), Dart (CLJD),
and Jolt.

```text
host GPU (navigator.gpu | wgpu-rs | headless | mock)
  └─ dao.stream.wgpu              declarative GPU commands & facts as dao.stream: this document
       ├─ dao.postgraphics.wgpu   one portable terminal driver (World + View → GPU stream)
       │    ├─ yang.postgraphics.wgpu   compiles Layer 1 Visual IR → dao.stream.wgpu commands
       │    └─ dao.postgraphics.terminal  observes facts cursor → :dao.terminal/presented-geometry
       ├─ dao.nao.compute         independent compute / physics / ML producers
       └─ dao.stream.remote       remote GPU forwarding, trace capture, deterministic replay
```

A GPU device retains no readable command history, so a `dao.stream.wgpu` handle
declares **`#{:writer :closable}`** (no `reader` surface, per `dao.stream.md`,
*Surfaces*). Inbound GPU facts—readiness, queue acceptance, presentation
milestones, completion prefixes, readback bytes, diagnostics, and device loss—
are deposited by the host boundary adapter onto a **facts stream** supplied by
the composition, where any number of interpreters hold independent
non-destructive cursors.

### What this spec simplifies (versus `dao.postgraphics.v11.md` §6)

`dao.postgraphics.v11.md` §6 modeled Layer 3 around a low-level 55-opcode wire
format (NWGP v1, `dao.nao.wgpu.schema`) and a ~580-line external state machine
(`dao.nao.wgpu.custodian`) requiring producers to manually allocate u64 `[lo hi]`
IDs, emit explicit `bind-group-layout` / `pipeline-layout` / `vertex-layout` /
`view` / `bind-group` records, prove 7-tuple requirement intervals, and destroy
child views before parent textures.

This design replaces that ceremony with **five declarative command kinds** over
`dao.stream`:

1. **Resources** (`:dao.stream.wgpu/resource`) — create, update, or release
   logical buffers and textures.
2. **Programs** (`:dao.stream.wgpu/program`) — register WGSL shaders by content
   digest with explicit binding/vertex signatures.
3. **Passes** (`:dao.stream.wgpu/pass`) — self-contained render and/or compute
   submissions referencing logical resources and programs directly.
4. **Readback** (`:dao.stream.wgpu/readback`) — asynchronous GPU-to-host copy
   returning bytes on the facts stream.
5. **Surface** (`:dao.stream.wgpu/surface`) — configure, resize, or detach a
   symbolic presentation surface.

Views, samplers, bind-group layouts, pipeline layouts, bind groups, compiled
pipelines, staging buffers, and child-before-parent teardown are **derived,
interned, and retired automatically** by the WGPU stream boundary within its
declared memory budget. Producers never construct WGPU binding boilerplate or
track physical object handles.

## 2. Values

All keys live under `:dao.stream.wgpu/`. Every value is plain data that
survives `dao.stream` codecs (including CBOR and Transit). Binary payloads
travel as host bytes on in-process streams or standard padded Base64
(`dao.stream.base64`) across serialization boundaries; host GPU objects
(`GPUBuffer`, `GPUTexture`, `NSView`, `ANativeWindow`, `GPUExternalTexture`)
never appear in stream values.

Every outbound command carries:

- `:dao.stream.wgpu/op` — one of the five command keywords below.
- `:dao.stream.wgpu/epoch` — positive integer matching the active `:ready` epoch
  (commands with a stale epoch are refused without effect).
- `:dao.stream.wgpu/request` — strictly increasing positive integer (or
  `[lo hi]` u32 pair on 53-bit hosts) used to correlate facts and deduplicate
  retries.

### 2.1 Outbound commands (written via `append!`)

#### 1. Resource lifecycle (`:dao.stream.wgpu/resource`)

```clojure
;; Create or replace a logical buffer (or update a slice)
{:dao.stream.wgpu/op      :dao.stream.wgpu/resource
 :dao.stream.wgpu/epoch   1
 :dao.stream.wgpu/request 10
 :dao.stream.wgpu/id      :mesh/fox-verts       ; logical key (keyword, string, or vector)
 :dao.stream.wgpu/action  :put                  ; :put | :patch | :release
 :dao.stream.wgpu/kind    :buffer               ; :buffer | :texture | :import
 :dao.stream.wgpu/usage   #{:vertex :copy-dst}
 :dao.stream.wgpu/size    4096                  ; bytes (for :buffer)
 :dao.stream.wgpu/offset  0                     ; for :patch
 :dao.stream.wgpu/data    <bytes-or-base64>}    ; optional initial or patched bytes

;; Create or patch a logical texture
{:dao.stream.wgpu/op      :dao.stream.wgpu/resource
 :dao.stream.wgpu/epoch   1
 :dao.stream.wgpu/request 11
 :dao.stream.wgpu/id      :tex/cloth
 :dao.stream.wgpu/action  :put
 :dao.stream.wgpu/kind    :texture
 :dao.stream.wgpu/format  :rgba8unorm-srgb
 :dao.stream.wgpu/extent  [512 512 1]           ; [w h depth-or-layers]
 :dao.stream.wgpu/mips    1                     ; default 1
 :dao.stream.wgpu/samples 1                     ; 1 or 4, default 1
 :dao.stream.wgpu/usage   #{:sampled :copy-dst}
 :dao.stream.wgpu/data    <bytes-or-base64>
 :dao.stream.wgpu/layout  {:bytes-per-row 2048 :rows-per-image 512}}

;; Release a logical resource (boundary retires it after in-flight passes complete)
{:dao.stream.wgpu/op      :dao.stream.wgpu/resource
 :dao.stream.wgpu/epoch   1
 :dao.stream.wgpu/request 99
 :dao.stream.wgpu/id      :mesh/fox-verts
 :dao.stream.wgpu/action  :release}
```

- `:put` allocates or replaces the logical resource under `:id`. Replacing an
  ID currently pinned by an in-flight pass allocates fresh backing storage and
  retires the old backing once its readers complete—never mutating in-flight
  memory.
- `:patch` writes a byte slice (buffer) or sub-rectangle (texture) to an
  existing resource, serialized after prior readers on the device queue.
- `:kind :import` binds an opaque host-local external lease token (e.g. decoded
  video or XR frame registered in the host seam) under `:id` with
  `:dao.stream.wgpu/lease <token>`, `:extent`, and `:format`.
- `:release` removes the logical name immediately and destroys the underlying
  GPU object (and all derived views/bind-groups) once all referencing
  submissions retire.

#### 2. Program registration (`:dao.stream.wgpu/program`)

```clojure
{:dao.stream.wgpu/op       :dao.stream.wgpu/program
 :dao.stream.wgpu/epoch    1
 :dao.stream.wgpu/request  12
 :dao.stream.wgpu/id       :prog/ui-quad
 :dao.stream.wgpu/digest   "<blake3-hex>"       ; verified against UTF-8 WGSL bytes
 :dao.stream.wgpu/wgsl     "<canonical-wgsl>"
 :dao.stream.wgpu/bindings [[0 :uniform  #{:vertex :fragment} {:dynamic? true :min-size 64}]
                            [1 :texture  #{:fragment} {:sample :float :dim :2d}]
                            [2 :sampler  #{:fragment} {:kind :filtering}]]
 :dao.stream.wgpu/vertex   [{:stride 16 :step :vertex
                             :attrs [[0 0 :float32x2] [1 8 :float32x2]]}]}
```

- Explicit `:bindings` and `:vertex` declarations are required (no WebGPU
  `layout: "auto"`), preserving deterministic cross-host validation and
  caching.
- The boundary validates WGSL against `:digest` (and any host-configured
  trusted-module policy), compiles the shader module once per epoch/digest, and
  interns `BindGroupLayout`, `PipelineLayout`, and `RenderPipeline` /
  `ComputePipeline` objects lazily on first `:pass` use, keyed by canonical
  program + target formats + blend/depth/multisample state.

#### 3. Pass submission (`:dao.stream.wgpu/pass`)

```clojure
{:dao.stream.wgpu/op      :dao.stream.wgpu/pass
 :dao.stream.wgpu/epoch   1
 :dao.stream.wgpu/request 42
 :dao.stream.wgpu/attempt :attempt/71           ; opaque correlation token for presentation driver
 :dao.stream.wgpu/surface {:slot :main :generation 7} ; optional; required if presenting
 :dao.stream.wgpu/passes
 [{:kind   :render
   :colors [{:target :surface                   ; :surface or {:resource id :mip 0 :layer 0}
             :load   :clear :clear [0 0 0 1] :store :store
             :resolve nil}]                     ; optional MSAA resolve target
   :depth  {:target {:resource :tex/depth} :load :clear :clear 1.0 :store :discard}
   :ops
   [{:program   :prog/ui-quad
     :entry     {:vertex "vs_main" :fragment "fs_main"}
     :state     {:topology :triangle-list :cull :none :blend :premultiplied}
     :bind      {0 {:resource :buf/uniforms :offset 0 :size 64 :dynamic-offset 256}
                 1 {:resource :tex/cloth :mip 0 :mips 1 :layer 0 :layers 1}
                 2 {:sampler {:min :linear :mag :linear :address :clamp-to-edge}}}
     :vertices  {0 {:resource :mesh/fox-verts :offset 0 :size 4096}}
     :index     {:resource :mesh/fox-idx :format :uint16 :offset 0 :size 1024}
     :viewport  [0 0 800 600 0 1]
     :scissor   [0 0 800 600]
     :draw      {:indexed? true :count 6 :instances 1 :first 0 :base-vertex 0 :first-instance 0}}]}
  {:kind :compute
   :ops  [{:program  :prog/particles
           :entry    "cs_main"
           :bind     {0 {:resource :buf/particles-in}
                      1 {:resource :buf/particles-out}}
           :dispatch [256 1 1]}]}]
 :dao.stream.wgpu/present? true}
```

- One `:pass` message is one atomic queue submission. Optional inline
  `:copies` (buffer-to-buffer, buffer-to-texture, texture-to-texture) may
  precede `:passes` within the same submission.
- Inline `:bind` entries reference logical resource IDs and inline sampler
  descriptors directly; the boundary resolves or caches the underlying views,
  samplers, and bind groups.
- When `:present? true`, `:surface` must name a configured symbolic surface
  slot and its current `:generation`. The boundary acquires the swapchain
  texture (`getCurrentTexture()` / `get_current_texture()`) synchronously
  inside `append!`, encodes the passes, submits once, and presents immediately
  without yielding or caching the acquired texture.

#### 4. Asynchronous readback (`:dao.stream.wgpu/readback`)

```clojure
{:dao.stream.wgpu/op       :dao.stream.wgpu/readback
 :dao.stream.wgpu/epoch    1
 :dao.stream.wgpu/request  43
 :dao.stream.wgpu/source   {:resource :tex/offscreen :mip 0 :layer 0 :rect [0 0 256 256]}
 ;; or {:resource :buf/out :offset 0 :size 1024}
 :dao.stream.wgpu/format   :rgba8unorm}
```

- The boundary allocates a staging buffer within its readback budget, encodes
  the copy on the device queue, maps it asynchronously, and deposits
  `:dao.stream.wgpu/readback-ready` (or `:readback-failed`) on the facts stream.
  The staging buffer is released immediately after copying bytes out.

#### 5. Surface control (`:dao.stream.wgpu/surface`)

```clojure
{:dao.stream.wgpu/op         :dao.stream.wgpu/surface
 :dao.stream.wgpu/epoch      1
 :dao.stream.wgpu/request    2
 :dao.stream.wgpu/slot       :main
 :dao.stream.wgpu/action     :configure         ; :configure | :detach
 :dao.stream.wgpu/generation 7
 :dao.stream.wgpu/extent     [800 600]
 :dao.stream.wgpu/format     :bgra8unorm
 :dao.stream.wgpu/alpha      :premultiplied
 :dao.stream.wgpu/transfer   :srgb}
```

- `:slot` names a symbolic surface previously bound in the host-composed seam
  (§3). `:generation` strictly increases on every reconfiguration so late
  passes targeting an older size are rejected cleanly.

### 2.2 Inbound facts (deposited onto the facts stream)

Every fact deposited onto the host-composed facts stream carries
`:dao.stream.wgpu/device` (the logical-stream identity),
`:dao.stream.wgpu/epoch`, `:dao.stream.wgpu/event`, and (when correlated)
`:dao.stream.wgpu/request`:

| `:dao.stream.wgpu/event` | Meaning and key fields |
|---|---|
| `:dao.stream.wgpu/ready` | Device epoch is live. Carries `:limits`, `:features`, `:budget-bytes`, `:milestone` (`:browser-handoff` \| `:native-present-return` \| `:compositor-confirmed` \| `:displayed`). |
| `:dao.stream.wgpu/submitted` | Irrevocable queue acceptance for `:request`. Carries monotonic `:sequence`. |
| `:dao.stream.wgpu/presented` | Presentation outcome for `:request` and `:attempt`. Carries `:surface`, `:generation`, `:result` (`:ok` \| `:outdated` \| `:failed`), `:milestone`, and optional `:reason`. |
| `:dao.stream.wgpu/completed` | GPU finished all submissions through `:sequence` (monotonic prefix watermark). |
| `:dao.stream.wgpu/readback-ready` | Async readback succeeded for `:request`. Carries `:data` (bytes/Base64), `:extent`, `:format`, `:stride`. |
| `:dao.stream.wgpu/readback-failed` | Async readback failed for `:request`. Carries `:reason` and `:detail`. |
| `:dao.stream.wgpu/refused` | Pre-submit rejection (validation, stale epoch/generation, budget exceeded, unsupported feature). Zero GPU side effects. Carries `:reason` and `:detail`. |
| `:dao.stream.wgpu/diagnostic` | Non-fatal validation warning or shader compilation message. Carries `:reason` and `:detail`. |
| `:dao.stream.wgpu/lost` | Device lost or unrecoverable epoch error. All prior logical resources and sequences are invalid; a new `:ready` with `epoch' > epoch` signals recovery. |
| `:dao.stream.wgpu/closed` | The WGPU handle closed and host teardown began or completed. |

## 3. Creation, identity, descriptor, and host seam

Following `dao.stream.md` (*Creation and Attachment*, deferred local
acquisition) and `dao.stream.host-boundary.md` (§4.1):

1. **Host-composed constructor.** A host constructs its `dao.stream.wgpu`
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
   boundary and deposits `:dao.stream.wgpu/ready` (or `:lost`) on `:facts`.
3. **Portable descriptor:**

```clojure
{:dao.stream/type            :dao.stream/wgpu
 :dao.stream/identity        id
 :dao.stream.wgpu/backend    :webgpu} ; :webgpu | :wgpu-rs | :headless | :mock
```

- The descriptor contains **no** OS window handles, DOM nodes, native pointers,
  or live leases.
- `attach!` on another host returns `:dao.stream/not-found` unless a remote
  bridge (`dao.stream.remote`) explicitly forwards this logical stream.

## 4. The writer handle and outcome table

Declared surface: **`#{:writer :closable}`**. `descriptor` always returns
`:dao.stream/ok` with `:dao.stream/descriptor` and `:dao.stream/identity`,
before and after `close!`.

`append!` is **total and non-blocking**—it never awaits GPU completion, shader
promises, or `mapAsync`:

| Outcome | When |
|---|---|
| `:dao.stream/ok` | Command validated structurally and accepted by the host boundary (for `:pass`, encoded and submitted to the GPU queue). Implies neither GPU execution completion nor scanout—those arrive on the facts stream. |
| `:dao.stream/full` | Device is not yet `:ready` (carries `:dao.stream/retry? true`), in-flight submission credit cap is reached, or memory budget requires prior GPU work to retire before admitting this command. Nothing was executed. |
| `:dao.stream/invalid-value` | Malformed command map, unknown `:op`, missing required fields, or non-finite numbers. Nothing was executed. |
| `:dao.stream/closed` | The handle has been closed. Nothing was executed. |
| `:dao.stream/transport-error` | Synchronous host/FFI failure whose GPU queue acceptance is unknown. Callers must not blindly retry without observing `:submitted` or `:lost` on the facts stream. |

**Excluded outcomes (with reasons, per `dao.stream.md`, *Surfaces*):**
- `:dao.stream/refused` — excluded at the base transport layer because policy
  gating (e.g. `Shibi` capability/fuel leases) is composed as middleware
  (`dao.stream.middleware.md`) above the handle. Semantic/epoch/budget refusals
  that require inspecting device state are reported via `:dao.stream.wgpu/refused`
  on the facts stream (or `:dao.stream/full` for transient backpressure).

`close!` returns `{:dao.stream/outcome :dao.stream/ok}` idempotently, rejects
subsequent `append!` calls with `:dao.stream/closed`, tears down owned GPU
resources, and deposits `:dao.stream.wgpu/closed` on the facts stream when it
still can.

### Facts deposit stream retention

- The composition supplies `:facts`. A bounded evicting ring
  (`dao.stream.ringbuffer`) or finite complete-history generation is permitted,
  provided it never refuses boundary deposits (`dao.stream.md`, *Surfaces*).
- If a reader observes `:dao.stream/gap` on `:facts`, it must treat device
  state as indeterminate, close/re-sync, and rebuild from retained World/asset
  sources—never silently assume skipped retirements or presentations succeeded.

### No blocking `drain` in the portable contract

`dao.stream.md` forbids any operation from waiting. There is no blocking
`:drain` command in the portable vocabulary. Producers throttle using
`:completed` prefix watermarks and `:dao.stream/full` backpressure. Test-only
headless harnesses on JVM/Jolt may wrap the stepped loop in a host-local
blocking wait driver (per `dao.stream.md` OD-5), clearly marked as host policy.

## 5. Boundary responsibilities vs. portable interpreters

| Concern | Owner | Why |
|---|---|---|
| Physical GPU object table (`GPUBuffer`, `GPUTexture`, views, samplers, layouts, pipelines) | `dao.stream.wgpu` boundary | Host-local non-portable objects; automatic interning and child-before-parent teardown remove boilerplate from every producer. |
| Memory budget & retirement pinning | `dao.stream.wgpu` boundary | Tracks allocated bytes against `:budgets`, pins resources referenced by in-flight submissions until `:completed`, and frees released/evicted objects safely. |
| Swapchain acquisition & same-task present | `dao.stream.wgpu` boundary | `getCurrentTexture()` cannot yield or cross tasks. |
| Semantic Visual IR, layout, typography, scene graph, composition | Layer 1 (`dao.postgraphics.*`) & Layer 2 (`yang.postgraphics.*`) | Graphics meaning is independent of GPU execution. |
| Frame cadence, World/Observation cursor adoption, attempt IDs | Portable terminal driver (`dao.postgraphics.wgpu`) | Cadence and scheduling belong to the driver, never the stream. |
| Presented geometry join (`:presented` + frozen attempt → `:dao.terminal/presented-geometry`) | `dao.postgraphics.terminal` | Independent cursor on `:facts`; zero callbacks from GPU code. |
| Single-writer enforcement across topologies | `dao.stream.flow` (`:single-writer?`) + `dao.lease` | `dao.stream` allows multiple writers; exclusion is composition policy. |

## 6. Host seams

Every host implements the same private seam shape behind `dao.stream.wgpu`:

- **Browser (`src/cljs/dao/stream/wgpu/web.cljs`):** Direct `navigator.gpu`
  implementation (~300–400 LOC). `append!` validates, interns layouts/pipelines,
  encodes passes, calls `queue.submit`, and returns `:dao.stream/ok`.
  `requestAdapter`/`requestDevice`, `onSubmittedWorkDone`, `mapAsync`,
  `popErrorScope`, and `device.lost` only deposit facts onto `:facts`.
- **Native (`src/jolt/dao/stream/wgpu.jolt` + `native/jolt-wgpu`):** Wraps
  `wgpu-rs` (`=29.0.0`). Because commands are encoded as data batches and
  object-graph interning lives inside the Rust seam, the C ABI shrinks from 18
  imperative symbols to a minimal surface: `abi_version`, `last_error`, `open`,
  `close`, `attach_surface`, `detach_surface`, `submit_batch(ptr, len)`, and
  `poll_facts(out_ptr, out_cap)`.
- **Mock (`src/cljc/dao/stream/wgpu/mock.cljc`):** Pure in-memory
  `dao.stream` transport for deterministic CLJ/CLJS/CLJD/Jolt tests, budget
  checks, fault injection (`:outdated`, `:lost`, `:full`, `:transport-error`),
  and headless CI.
- **Headless & Remote:** Headless is just the browser or native seam with no
  `:surfaces` (offscreen `:resource` targets + `:readback`). Remote GPU is an
  ordinary `dao.stream.remote` bridge forwarding the outbound command stream
  and inbound facts stream across hosts.

## 7. Portable `dao.postgraphics.wgpu` terminal

With WGPU exposed as a `dao.stream`, the entire graphics terminal becomes one
portable `.cljc` stepped composition:

1. **Cadence tick** reads the latest complete World and Observation snapshots
   from their `dao.stream` cursors and freezes an `:attempt`.
2. **`yang.postgraphics.wgpu`** lowers dirty assets/shaders to `:resource` and
   `:program` commands and the frozen frame to one `:pass` command.
3. **Terminal step** calls `dao.stream/append!` on the WGPU handle for each
   pending command (retaining the exact command on `:dao.stream/full` for the
   next tick).
4. **Facts observers** advance independent cursors on `:local/wgpu-facts`:
   - The terminal driver tracks `:ready` (epoch/limits), `:completed`
     (in-flight pacing), and `:lost` (rebuild from pinned World/assets).
   - `dao.postgraphics.terminal` observes `:presented`, joins by `:attempt`,
     and publishes `:dao.terminal/presented-geometry` for `dao.gui.event`.

## 8. Relationship to `dao.postgraphics.v11.md` and migration path

Adopting this spec is a deliberate architectural simplification of v11 Layer 3:

- **Preserved untouched:**
  - **P0 & P1:** Baseline freeze and the 31-file shared WGSL shader corpus
    (`src/cljc/yang/postgraphics/wgpu/shaders/`).
  - **Slice A:** Layer 1 Visual IR (`dao.postgraphics.{world,view,query,profile,derive,geometry,uast}`)
    and `dao.gui.compiler` World emission.
  - **Slice C algorithms:** Path flattening/stroking, typography/MSDF, packing,
    and scene/UI/media lowering logic in `yang.postgraphics.*`.
  - **P3 offline fixtures:** glTF and NV12/P010 fixture bundles.
- **Superseded:**
  - **Slice B (`dao.nao.wgpu.{schema,custodian,ledger,mock}`):** Replaced by
    `dao.stream.wgpu` (§2–§6). NWGP v1 positional binary framing and the
    external 7-tuple requirement custodian are retired once the new stream
    boundary passes parity gates.
  - **Slice C output target (`yang.postgraphics.wgpu.composer`):** Re-targeted
    to emit the 5 declarative `dao.stream.wgpu` command maps instead of NWGP v1
    plans + `:bindings`/`:requirements` tuples.
- **Recommended cutover:**
  1. Let **Slice A** finish its running `wave-a` gates and merge to `master`
     (zero overlap).
  2. Hold **Wave D** (`dao.nao.wgpu.web`) until this spec is reviewed and
     ratified, then execute Wave D against `dao.stream.wgpu` directly—avoiding
     building a throwaway NWGP v1 browser executor.
  3. Implement `dao.stream.wgpu` + `mock` + re-targeted composer + browser seam
     (`dao.stream.wgpu.web`) in P2, native Rust seam (`native/jolt-wgpu`) in
     P3, and `dao.stream.flow` single-writer + remote bridging in P4.

## 9. Verification gates

1. **DaoStream contract conformance:** `dao.stream.wgpu` passes every surface,
   envelope, outcome-set, and idempotent-`close!` check in `dao.stream` on
   CLJ, CLJS, CLJD, and Jolt using `dao.stream.wgpu.mock`.
2. **Non-blocking discipline:** No `append!` or `close!` awaits a promise,
   parks a thread, or invokes an application callback; all async results arrive
   solely as deposits on `:facts`.
3. **Resource safety & budget enforcement:** Replacing or releasing a resource
   referenced by an in-flight `:pass` never mutates or destroys live GPU
   memory before `:completed`; exceeding `:budgets` returns `:dao.stream/full`
   or `:dao.stream.wgpu/refused` with zero partial GPU allocations.
4. **Multi-observer facts:** Attaching `dao.postgraphics.terminal` and an
   independent trace/telemetry observer to `:local/wgpu-facts` shows zero
   cursor interference and exact `:attempt` → `:dao.terminal/presented-geometry`
   correlation.
5. **Cross-host visual parity:** The v11 §9 three workloads (nested stencil UI
   + curved outlined text, skinned glTF PBR, YUV media + 3D + UI) render within
   2/255 SDR tolerance across browser (`dao.stream.wgpu.web`) and native
   (`dao.stream.wgpu.jolt`) through the same portable terminal driver.
