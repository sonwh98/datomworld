Completed-GMT: 2026-12-31 10:33:59 GMT  
Completed-Local: 2026-12-31 17:33:59 +07

# Architecture review — Earth/Moon → Unified `dao.star` v3

**Verdict — `REQUEST_PLAN_REVISIONS`**

Reviewed against `master` at `53246d56961e875308a6df43a10b98c36094c9cc`.

The architectural direction is sound. A portable Stage 0 application, semantic Stage 2 viewport and HUD, independently paced terminals, and shared occurrence custody fit the ratified architecture.

The proposed sequencing underestimates three substantial implementation gaps. The current GPU UI compiler cannot realize the proposed viewport, the Flutter adapter cannot deliver the requested GPU execution path, and the generic driver's Mode 2 transitions require additional correctness work before they can replace the existing migration guarantees.

This was a read-only source and specification review. No files were edited, and no builds, device runs, or tests were executed. Runtime compatibility and performance remain unverified wherever explicitly identified below.

## 1. BLOCKER findings

### B1. The current WebGPU UI compiler cannot render the proposed 3D viewport

**Affected decisions:** D1, D5  
**Brief:** `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.prompt.md:43–48,69–77,89–92`

The semantic viewport contract exists, but the executable GPU composition path is incomplete.

| Stage | Verified behavior | Evidence |
|---|---|---|
| GUI compilation | Emits viewport operations and supports scoped scene construction | `src/cljc/yang/gui.cljc:2085–2105,3429–3456` |
| Inline portal | Emits `:view/portal` with `:children [root-ref]` | `src/cljc/yang/gui.cljc:3476–3485` |
| General draw2d planning | Explicitly refuses a portal containing `:children` | `src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3681–3683,4728–4734` |
| Executable UI fragment | Accepts only `:ui/group`, `:vector/shape`, `:text/paragraph`, and `:meta/region` | `src/cljc/yang/postgraphics/wgpu/draw2d.cljc:4914–4918,4986–4992` |
| Public WGPU API | Delegates `lower-ui-fragment` directly to draw2d | `src/cljc/yang/postgraphics/wgpu.cljc:309–315` |
| Browser host | Calls that restricted lowering API | `src/cljs/dao/postgraphics/web_ui.cljs:667–674,732` |
| Reference dual peer | Calls the same API and throws on refusal | `src/cljc/dao/star/dual_peer.cljc:242–253` |

The external portal alternative also encounters the executable fragment's closed node set. Switching to an external root alone cannot resolve this.

The general portal planner at `draw2d.cljc:4745–4768` produces isolation metadata. That does not prove an indexed scene draw, a populated color attachment, or HUD composition.

This conflicts directly with the requested Slice 1 dual-peer proof.

**Required amendment**

Make a dedicated Layer 2 scene-and-UI composition milestone mandatory in Slice 0:

1. Resolve the viewport's scoped or external scene and camera.
2. Lower scene geometry, lighting, textures, transforms, and depth into executable device commands.
3. Compose the resulting scene with sibling HUD nodes in their declared order.
4. Preserve clipping, viewport translation, DPI conversion, and hit-region correspondence.
5. Establish complete coverage before submission, including explicit refusal for unsupported combinations.

The acceptance gate must inspect actual command output and rendered pixels. Successful `yang.gui/compile` or World validation is insufficient.

**Contract:** `docs/design/dao.postgraphics.v11.md:86–87,104,156`; `docs/design/dao.gui.v2.md:421–434`; `docs/design/dao.star.v3.md:111`.

---

### B2. The legacy scene cannot be embedded unchanged in the inline viewport

**Affected decisions:** D1, D3  
**Brief:** `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.prompt.md:44–48,59–61,83–90`

`earth_moon_scene.cljc:200–253` emits several operations and properties that current semantic lowering either rejects or discards.

| Legacy feature | Current inline path | Consequence |
|---|---|---|
| `:frame/clear` | No corresponding case | Refusal |
| `:state/depth-test` | No corresponding case | Refusal |
| `:state/depth-write` | No corresponding case | Refusal |
| `:state/lighting-enable` | No corresponding case | Refusal |
| `:light/ambient` | No corresponding case | Refusal |
| `:light/directional` | Converted into a World light | Representation available |
| `:material/specular` | Omitted by mesh conversion | Appearance changes |
| `:material/shininess` | Omitted by mesh conversion | Appearance changes |
| Texture source | Converted to a qualified address | Resource realization remains unresolved |

**Evidence**

- `src/cljc/yang/gui.cljc:3369–3395` constructs light and mesh nodes.
- `src/cljc/yang/gui.cljc:3398–3420` enumerates accepted scene operations and rejects unknown kinds.
- `src/cljc/dao/postgraphics/world.cljc:1941–1944` defines the closed geometry and instance schemas.
- `docs/design/dao.gui.v2.md:337–363` describes the initial inline geometry scope and explicitly defers richer material semantics to the prototype path.

There is also an independent portability issue. Sphere and ring UVs use integer division in `earth_moon_scene.cljc:80–83,109–110`. On JVM Clojure, nonintegral results can be ratios. `dao.stream.codec/finite-number?` accepts specific integer classes and finite doubles, excluding `clojure.lang.Ratio` (`src/cljc/dao/stream/codec.cljc:15–35`). Recursive Stage 2 admission checks these values (`src/cljc/dao/star/ui.cljc:47–85`).

Publishing the existing mesh literals directly therefore introduces a real JVM admission risk even before GPU lowering.

**Required amendment**

Choose and document one complete representation:

- A qualified external scene root with an explicitly supplied, versioned World producer and scene-capable observer.
- An inline geometry extension with ratified material, ambient-light, and appearance semantics.

Normalize all published numeric data into the portable domain. Prefer keeping static mesh data behind stable semantic addresses, especially for the shared sphere.

Specify clear and depth behavior at the proper observation/composition boundary. Do not copy the legacy render-state operations into Stage 2.

---

### B3. `dao.postgraphics.flutter` cannot deliver the requested GPU path

**Affected decision:** D5  
**Brief:** `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.prompt.md:70–75,92–94`

The current Flutter adapter declares:

- `:mixed-2d-3d-order false`
- `:offscreen-target-transitions false`
- `:gpu-completion-events false`
- `:write-texture-region false`

See `src/cljd/dao/postgraphics/flutter.cljd:55–72`.

More decisively, `resolve-backend-mode` maps `:auto` to software and explicitly refuses `:gpu` at lines `406–413`. Submission requires host-resident `PgTexture` RGBA bytes at lines `428–441`.

The existing Earth/Moon Flutter implementation already has a distinct native GPU path:

- Native device integration at `src/cljd/datomworld/demo/earth_moon.cljd:11–18,83–89`.
- Asynchronous texture loading at lines `68–80`.
- Guarded RGBA image decoding and disposal at lines `98–115`.
- GPU rendering and decoded-image presentation at lines `142–166,231–249`.

Replacing that path directly with `dao.postgraphics.flutter/postgraphics-widget` would change the backend and could lose supported behavior.

The proposed Slice 3 additionally omits desktop Flutter despite D5 requiring Flutter on macOS, Linux, and Windows.

**Required amendment**

Declare separate terminal strategies:

1. Retain and adapt the native WGPU offscreen submission/readback/presentation edge for CLJD.
2. Treat the current Flutter software adapter as an explicitly admitted fallback.
3. If direct Flutter GPU presentation is required, scope it as its own implementation milestone.
4. Add desktop Flutter to the acceptance matrix and assign its implementation to a named slice.

Establish GPU-versus-software capability evidence and measured presentation throughput independently on all five Flutter targets.

---

### B4. The current generic driver has unsafe Mode 2 handoff edges

**Affected decision:** D4  
**Brief:** `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.prompt.md:63–66,90`

The reference dual-peer implementation is a useful local proof. It does not establish end-to-end correctness of the generic driver's handoff protocol.

`src/cljc/dao/star/dual_peer.cljc:381–404,436–475` uses an immutable session, local logs, a queued input, and explicit checkpoint operations. The driver uses different state, publication, and pending-input machinery.

Four concrete issues require resolution.

#### B4.1. Export can begin without proving publication completed

`src/cljc/dao/star/driver.cljc:701–713` calls `publish!` once when `:unpublished` exists, then marks the session exporting.

The publication path only clears `:unpublished` after a successful fact append (`driver.cljc:435–443`). Export does not check the result or reject a yielded `:running-request`.

A blocked publication can therefore coexist with the exporting state.

#### B4.2. A yielded request can continue through ordinary dispatch

`driver.cljc:668–684` resumes a running request when the holder is active. That branch has no Mode 2 export-state guard.

The spec requires ordinary source execution to stop before lift.

#### B4.3. Held direct canonical inputs can lose their payload

`driver.cljc:566–572` normalizes direct canonical input into `:input`.

Ordinary consumption uses `(:input m)` at lines `467–477`.

The machine branch of `admit-successor!` instead appends `(:event matching)` at lines `752–755`. A direct canonical request need not contain `:event`.

This creates a concrete nil-payload replay path.

#### B4.4. Held input eligibility and cancellation are underspecified

`driver.cljc:724–729` removes export markers on cancellation without draining or explicitly disposing of pending inputs.

`driver.cljc:731–756` finds a request matching the previous public token, installs a successor token, clears pending inputs, and can resume the selected request. The visible branch does not independently recheck exchange expiry before the replay.

A request against an already-consumed predecessor must never become valid merely because custody moved.

**Required amendment**

Add a generic custody-hardening milestone before Earth/Moon integration:

- Export only from a verified, published, parked state.
- Fence every ordinary dispatch and resume path.
- Preserve the canonical invocation representation across normal and held delivery.
- Revalidate the public occurrence, custody grant, and applicable exchange lifetime at delivery.
- Define cancellation, expiry, restart, and stale-request outcomes.
- Prove publication after hand-back follows the same fact barrier as normal execution.

**Ratified contracts:** `docs/design/dao.star.v3.md:86–87`; `docs/design/dao.star.mode2.md:56–59,63,75`.

---

### B5. Terminal-only drag preview conflicts with the existing active-gesture migration guarantee

**Affected decisions:** D2, D4  
**Brief:** `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.prompt.md:53–57,87–94`

Current tests explicitly lift and lower a continuation after pointer-down and the first active drag movement. They then continue with subsequent movements and release.

`test/datomworld/demo/earth_moon_vm_test.cljc:379–457` requires equality with uninterrupted execution for:

- Orbit.
- Scrub.
- Resized coordinate-space gestures.

A terminal-local preview that has never reached Stage 0 cannot be reconstructed by lifting Stage 0 alone.

Conversely, `docs/design/dao.star.v3.md:87` excludes terminal-local input arenas, presentation attempts, device writers, and live host resources from the portable migration cut.

**Required amendment**

Choose a migration policy explicitly, with Owner ratification if existing behavior changes.

The preferred zero-regression policy is:

- Terminal owns capture, pointer packets, and speculative high-frequency updates.
- Stage 0 owns a bounded, portable semantic gesture checkpoint where continuity requires one.
- A migration barrier settles or records the accumulated semantic delta before initiating handoff.
- The new terminal establishes fresh capture and coordinate-space authority.
- Subsequent updates use gesture identity and sequence information to prevent duplicate application.

If the intended policy is cancellation or deferred handoff until release, document it as a deliberate behavioral change. It cannot simultaneously be described as lossless mid-gesture migration.

## 2. MAJOR findings

### M1. Asset identity is representable, but asset realization needs a defined contract

**Affected decision:** D3

`src/cljc/dao/postgraphics/world.cljc:1941–1942,2460–2462` permits a qualified texture address on semantic geometry.

`src/cljc/yang/gui.cljc:3384–3395` preserves selected mesh attributes and converts a texture reference to a qualified keyword.

This is enough to represent identities such as `:earth-moon/earth`. It does not establish ownership of decoding, resource upload, invalidation, or procedural generation.

Current behavior includes:

| Responsibility | Existing implementation |
|---|---|
| Earth/Moon dimensions and exact RGBA length validation | `src/cljc/datomworld/demo/earth_moon_session.cljc:10–26` |
| Procedural generation and ring coloring | `src/cljc/datomworld/demo/earth_moon_mac.cljc:47–64` |
| Sampled texture creation and fallback | `src/cljc/datomworld/demo/earth_moon_batch_core.cljc:108–119` |
| Web image conversion and ring canvas | `src/cljs/datomworld/demo/earth_moon.cljs:57–75,136–157,334` |
| Flutter texture loading | `src/cljd/datomworld/demo/earth_moon.cljd:50–80` |
| JVM procedural ring | `src/clj/datomworld/demo/earth_moon_jvm.clj:24–25,84,131` |

There is already a potential parity difference. The batch fallback generates `128×64` textures, whereas explicit Web, JVM and CLJD ring generation uses `4×256`.

**Required amendment**

Define an injected terminal asset provider with:

- Semantic asset address and immutable revision.
- Expected dimensions and color interpretation.
- Procedural generator identity, version, and sampling convention.
- Loading, ready, failed, and retired states.
- Device-generation-aware upload and resource lifetime.
- Rejection of late completions from retired generations.
- Explicit fallback policy.

GPU handles and decoded bytes remain downstream. The portable application may observe a semantic asset failure if the HUD needs to explain it.

The generic device layer must remain unaware of Earth/Moon asset names.

---

### M2. D2 needs a portable time model and a deterministic sampling rule

The proposed split correctly assigns presentation cadence to terminals.

`public/chp/blog/daostar-unified-app-development.blog:250–256` explicitly permits independently paced terminals.

However, a raw absolute `:anchor-ms` originating from one monotonic host clock cannot safely be interpreted on another host.

The existing playback implementation has additional semantics:

- `src/cljc/datomworld/demo/earth_moon_scene.cljc:7–9` defines `0.01815` animation seconds per `16` milliseconds, equivalent to `1.134375` animation seconds per real second.
- `src/cljc/datomworld/demo/earth_moon_input.cljc:443–454` supports negative rates and pauses advancement while scrubbing.
- `src/cljc/datomworld/demo/earth_moon_session.cljc:124–131` suppresses advancement while unavailable and applies scripted seconds in offscreen mode.

**Required amendment**

Define the semantic sampling function explicitly:

```text
sampled-seconds =
    base-seconds
    + elapsed-seconds × 1.134375 × rate
```

Apply advancement only while the semantic playback policy permits it.

Specify:

- The authority and clock domain of the published anchor.
- How each receiver reconstructs a local monotonic baseline.
- Pause, resume, rate change, scrub, reconnect, and migration rebasing.
- Whether background suspension advances simulation.
- The permitted phase difference between attached peers.

For scripted operation, make the supplied time authoritative and bypass all elapsed-time accumulation.

`src/cljs/dao/postgraphics/web_ui.cljs:238–277,299–316` already supports cadence scheduling. It still needs an Earth/Moon sampling integration that changes scene realization without manufacturing new application occurrences.

---

### M3. The generic browser input path does not implement Earth/Moon drag semantics

`src/cljs/dao/postgraphics/web_ui.cljs:1177–1190` treats pointer movement as terminal-local hover and emits no application input.

Pointer-down can independently emit a focus commit at lines `1192–1222`.

The existing Earth/Moon reducer supports substantially more behavior:

- Orbit and scrub accumulation at `src/cljc/datomworld/demo/earth_moon_input.cljc:385–416`.
- Tap-to-toggle at lines `417–420`.
- Reverse playback, rate changes, and reset at lines `423–441`.

A focus commit triggered by pointer-down can advance the public occurrence before the drag commit arrives. A preview pinned to the original occurrence then becomes stale.

**Required amendment**

Define a semantic gesture protocol with:

1. Capture against a presented frame and valid coordinate space.
2. Terminal-local preview using the existing orbit and scrub mathematics.
3. Explicit handling of concurrent focus changes and successor snapshots.
4. One ordinary semantic commit on release, with a separately specified migration checkpoint exception.
5. Cancellation on scope invalidation, input loss, or incompatible surface changes.
6. Reconciliation of the optimistic preview against authoritative state.

Preserve keyboard and tap behavior as part of zero regression.

**Contract:** `docs/design/dao.gui.event.v2.md:160,167–169,178–182`.

---

### M4. Dual-peer composition needs one authoritative fact publisher and ordered ingress

The reference implementation stages an HTML snapshot and appends router facts in `src/cljc/dao/star/dual_peer.cljc:253–261`.

The generic driver independently publishes consumption facts and fans out snapshots in `src/cljc/dao/star/driver.cljc:435–464`.

`src/cljc/dao/html/router.cljc:2183–2206` maintains its own staged append-before-publication protocol.

Blindly composing these paths risks duplicate fact publication, incompatible occurrence histories, or an HTML projection with a different commit boundary.

Additionally, stream-peer publication at `driver.cljc:459–462` does not inspect the result of `stream/append!`. A saturated peer needs a stated recovery policy.

**Required amendment**

Draw the exact authority topology:

```text
GPU semantic actions ─┐
                      ├─ ordered ingress → driver → VM
HTML semantic actions ┘                      │
                                      committed facts
                                              │
                                      shared snapshot
                                         ┌────┴────┐
                                      GPU peer  HTML peer
```

Specify which component owns:

- Public occurrence minting.
- Complete-history session facts.
- Lease observation.
- HTTP exchange lifecycle.
- HTML projection staging.
- SSE resubscription.
- Stream-peer overflow and resynchronization.

Require exactly one committed successor when both peers submit against the same occurrence. The losing input must receive or recover the authoritative projection without advancing the VM.

**Contract:** `docs/design/dao.star.v3.md:86`; `docs/design/dao.star.mode2.md:17`.

---

### M5. Peer View B produces a stable slot, but WebGPU attachment is additional work

`docs/design/yang.html.md:104` requires honest degradation for GPU-only nodes.

The implementation in `src/cljc/yang/html.cljc:2577–2598` produces a stable `div`, a slot identity, `data-ignore-morph`, fallback content, and an unsupported-GPU-node diagnostic.

It does not itself create a mounted WebGPU terminal for the viewport.

Explicit canvas lowering exists separately at `src/cljc/yang/html.cljc:2909–2925`.

**Required amendment**

Specify the browser composition lifecycle:

- Stable viewport node identity.
- DOM fallback and accessible controls.
- Canvas mounting inside the reserved slot.
- Ownership of sizing, DPR, pointer events, and disposal.
- Preservation across SSE morphs.
- Recovery after device loss, reconnect, and slot removal.

Include two separate browser gates. One exercises a DOM-only browser without WebGPU, and the other exercises simultaneous DOM and live WebGPU attachment.

---

### M6. The pixel oracle does not establish bit-exact rendering

The brief requests bit-exact reproducibility at line `57`.

The current oracle computes sample means and threshold comparisons in `src/cljc/datomworld/demo/earth_moon_mac.cljc:151–169`:

- Lit RGB sum exceeds shadow RGB sum by more than 30.
- Lit blue exceeds lit red by more than 10.
- Shadow blue exceeds shadow red.

It does not compare complete RGBA images byte-for-byte.

The existing renderer additionally specializes color transfer and texture modulation at `earth_moon_mac.cljc:36–44`. The legacy batch explicitly selects `:rgba8unorm` for offscreen and `:bgra8unorm` for presentation, with a linear sampler and depth32float at `earth_moon_batch_core.cljc:139–159`.

A new renderer can pass the two threshold checks while changing ring visibility, specular highlights, Moon placement, or occlusion.

**Required amendment**

Separate four guarantees:

1. Exact scripted semantic state.
2. Repeatable geometry, camera, and resource inputs.
3. Existing hemisphere and texture-tint oracle compatibility.
4. Image parity against pinned backend-specific references, with an explicit tolerance or exact-match policy.

Include Moon-front/Moon-behind, ring visibility, non-default orbit, and resized viewport fixtures.

Retain same-backend byte comparison where feasible. Cross-backend bit identity needs independent evidence and Owner-approved acceptance criteria.

---

### M7. Jolt namespace loadability and CLJD portability must move into preflight

The mobile scripts already stage broad source trees:

- Android — `tools/earth-moon-android/run.sh:77–86`.
- iOS — `tools/earth-moon-ios-app/stage.sh:45–50`.

Source availability alone does not prove successful evaluation of the entire dependency closure.

`src/cljc/dao/star/dual_peer.cljc:4–29` imports GUI compilation, theme expansion, HTML routing, WGPU lowering, multiple VM facilities, and UCF code.

The driver already needs target-specific dereference implementations at `src/cljc/dao/star/driver.cljc:81–84`.

The existing host tests explicitly check CLJD reader-conditional precedence at `test/datomworld/demo/earth_moon_host_test.cljc:459–477`. The portable codec documents the same constraint at `src/cljc/dao/stream/codec.cljc:15–34`.

**Required amendment**

Before feature migration, prove on JVM, Node/CLJS, compiled CLJD, and Jolt:

- Namespace cold loading.
- Creation of the application program and first park.
- Snapshot admission.
- One viewport compilation.
- One input transition.
- UCF lift/lower.
- Clean teardown.

Add restricted mobile-bundle execution, startup-time, peak-memory, and bundle-size measurements.

Do not require the production native terminal to load the entire HTML compiler and router merely to satisfy a shared dual-peer test. Keep peer dependencies injectable.

---

### M8. Retirement risks deleting existing correctness guarantees

`src/cljc/datomworld/demo/earth_moon_host.cljc` currently owns substantial lifecycle and recovery behavior:

- Retirement and nested dispatch fencing at lines `438–470`.
- Migrated VM attachment at lines `588–629`.
- Connection cleanup at line `835`.
- Asynchronous presentation and readback at lines `1387–1572`.
- Texture-cache and rendering behavior at lines `1654–1746`.

Existing regression coverage includes:

| Guarantee | Test location |
|---|---|
| Unified driver round trip | `test/datomworld/demo/earth_moon_host_test.cljc:970` |
| Resize during asynchronous rendering | `:1100` |
| No replay of settled requests | `:1256` |
| Ownership transfer and cursor validation | `:1366` |
| Busy handoff guard | `:1497` |
| Nested dispatch fencing | `:1584` |
| Outstanding reads during surface handoff | `:1668` |
| Atomic retirement | `:1802` |
| Bounded input overload | `:2112` |
| Retryable close and drained state | `:2369` |

The migration must identify the successor owner of each invariant.

**Required amendment**

Create a legacy-to-replacement coverage ledger before implementation. Slice 5 must require replacement evidence for every retained guarantee, including failure, teardown, and migration cases.

Keep the legacy path selectable until every platform has passed its replacement gates.

## 3. Verified 3D parity matrix

The matrix distinguishes representation support from executable GPU support. The same shared World-to-device composition deficiency affects all four proposed runtime paths.

| Feature | Legacy evidence | Current unified representation | JVM | JS | CLJD | Jolt |
|---|---|---|---|---|---|---|
| Indexed sphere and ring | `earth_moon_scene.cljc:69–123` | Geometry and indices supported | Partial | Partial | Partial | Partial |
| Normals and UVs | `earth_moon_scene.cljc:80–95,108–119` | Preserved by mesh conversion | Partial | Partial | Partial | Partial |
| Transform hierarchy | `earth_moon_scene.cljc:174–182` | Translation, rotation, scale supported | Partial | Partial | Partial | Partial |
| Perspective camera | `earth_moon_scene.cljc:201–208` | Camera pose, FOV, near/far supported | Partial | Partial | Partial | Partial |
| Directional light | `earth_moon_scene.cljc:213–216` | World light conversion exists | Partial | Partial | Partial | Partial |
| Ambient light | `earth_moon_scene.cljc:212` | Missing inline case | Gap | Gap | Gap | Gap |
| Specular and shininess | `earth_moon_scene.cljc:224–225,234–235,246–247` | Dropped by inline mesh conversion | Gap | Gap | Gap | Gap |
| RGBA texture identity | `earth_moon_batch_core.cljc:108–119` | Qualified address supported | Partial | Partial | Partial | Partial |
| Procedural ring resolution | `earth_moon_mac.cljc:47–64` | No demonstrated unified resolver | Gap | Gap | Gap | Gap |
| Depth test and write | `earth_moon_batch_core.cljc:149–159` | Missing inline state translation | Gap | Gap | Gap | Gap |
| Scene and HUD composition | `yang/gui.cljc:3476–3496` | Semantic hierarchy exists | Gap | Gap | Gap | Gap |
| Offscreen RGBA8 oracle | `earth_moon_batch_core.cljc:212`; `earth_moon_host.cljc:1478–1555` | Existing device machinery is reusable | Unproven | Unproven | Unproven | Unproven |

**Shared implementation references**

- `src/cljc/yang/gui.cljc:3116–3141,3336–3395,3398–3456`.
- `src/cljc/dao/postgraphics/world.cljc:1941–1944,2460–2462,2497–2511`.
- `src/cljc/yang/postgraphics/wgpu/draw2d.cljc:4914–4918,4986–4992`.

`src/cljc/yang/postgraphics/wgpu/scene.cljc:946–989,1248,2194,2389` already contains valuable texture sampling, shading, rasterization, prototype, and glTF facilities. These reduce implementation risk. Their presence does not establish a working `:scene/geometry` → viewport → composed device submission pathway.

**Slice 0 must therefore be mandatory.**

## 4. Six-platform host audit

| Platform | Verified host constraint | Required acceptance gate |
|---|---|---|
| Web | Existing demo owns texture conversion and batch integration. Web UI uses restricted draw2d lowering. `src/cljs/datomworld/demo/earth_moon.cljs:4–12,57–75`; `src/cljs/dao/postgraphics/web_ui.cljs:667–732` | Real WebGPU scene and HUD, DOM fallback, SSE updates, DPR resize, device loss, detach and remount |
| macOS | SDL must pump AppKit activation before Metal attachment. `demo/earth_moon_mac.jolt:7–19` | Cold launch, occlude, restore, resize, present again, and verify no black-screen regression |
| Linux | SDL descriptor, native file loading, and X11 evidence path. `demo/earth_moon_linux.jolt:2–13` | Real window presentation, resize, input, Vulkan evidence, and offscreen oracle |
| Windows | Scheme asset reader, DX12 selection, explicit DLL paths, custom hash provider. `demo/earth_moon_windows.jolt:2–12`; `tools/earth-moon-windows/run.ps1:5–17,28–36` | Actual DX12 device, ABI version, indexed submissions, shader compilation, polling, capture and resize |
| Android | Relay exports host facts and input polling independently of the WGPU batch ABI. `demo/earth_moon_android.jolt:22–27,64–83,99–105` | Real relay execution, surface loss/recreation, touch, asset reload, shutdown, stale completion rejection |
| iOS | Static UIKit `dao_ios_*` bindings and native pointer layout. `demo/earth_moon_ios.jolt:10–34,70–82,205–218` | Staged application launch, UIKit surface lifecycle, touch, background/foreground, native presentation and teardown |

### Additional host findings

**iOS and Android do not share an identical relay API.** Android uses `jolt_relay_host_facts` and `jolt_relay_input_poll`. The inspected iOS entrypoint binds `dao_ios_surface_get`, `dao_ios_pointer_pop`, `dao_ios_activity`, and related functions. `tools/earth-moon-ios/run.sh:14–15` delegates to the iOS application build and run scripts.

Retain distinct adapters behind a shared portable interface.

**Windows ABI compatibility needs an executable proof.** `src/jolt/dao/nao/wgpu/native.jolt:13–21,55–60` binds the native batch API and refuses a version other than 1. Preserve this contract. I found no evidence establishing that new composed scene and HUD batches already pass DX12 backend validation.

**macOS recovery is more than startup order.** `src/cljc/datomworld/demo/earth_moon_batch_core.cljc:174–183,201–209` implements bounded occlusion handling. Preserve its recovery semantics and distinguish occlusion from fatal submission failure.

**JVM interactive presentation has its own scheduling boundary.** `src/clj/datomworld/demo/earth_moon_jvm_swing.clj:137–172,272–293` uses a dedicated 60 Hz worker. The migration needs to preserve asynchronous presentation and UI-thread separation. A 120 Hz requirement for this host needs explicit implementation and measurement.

## 5. MINOR findings

### m1. Distinguish semantic `:scene` terminology from executable viewport syntax

The brief should avoid implying that adding a literal `:scene` attribute is sufficient.

`src/cljc/yang/gui.cljc:2085–2105` reads `:ops`. External resolution searches those operations for `:portal/root` or the World key at lines `3464–3475`.

The existing external fixture uses `:ops [{:portal/root :root/hangar} cam-op]` at `test/yang/gui/world_test.cljc:154`.

Document the supported executable form alongside the conceptual terminology from `docs/design/dao.gui.v2.md:367–394,413–434`.

### m2. Keep semantic playback data inside the admitted snapshot envelope

`src/cljc/dao/star/ui.cljc:9–13,107–144` defines a closed snapshot field set and admits `:dao.gui/state` and `:dao.gui/clock-policy`.

Do not introduce arbitrary Earth/Moon keys at the snapshot root. Put appropriate semantic state under `:dao.gui/state` and declare actions through `:dao.gui/actions`.

The action registry has its own closed schema at `ui.cljc:93–105`.

### m3. Driver snapshot rejection needs observable handling

`src/cljc/dao/star/driver.cljc:205–214` extracts `:snapshot` from admission without surfacing the diagnostic there.

A malformed scene or nonportable numeric value can leave downstream consumers without an admitted snapshot. Add a failure gate demonstrating explicit diagnostics and recovery without silent advancement of an invisible successor.

### m4. Use the existing subsystem classifications

The current registry assigns:

- `dao.postgraphics` and `dao.nao` to Layer 1 at `src/dev/subsystems.edn:36–45`.
- `yang.postgraphics` to Layer 3 at lines `89–92`.
- `yang.html` and `dao.html` to the HTML subsystem at lines `94–97`.
- `datomworld` applications to the demo subsystem at lines `99–102`.

The enumeration does not show a dedicated `dao.star` subsystem entry. Verify test-selection coverage before claiming that a subsystem command includes the generic Star stack.

Keep Earth/Moon-specific code under `datomworld.demo.*`. Add generic features to their actual owning layers.

### m5. Preserve the device dependency closure

The proposed `dao.postgraphics.web-ui` and `dao.html.router` namespaces agree with the current source organization.

`src/cljs/dao/postgraphics/web_ui.cljs:13–25` correctly imports GUI, semantic snapshot, and compiler dependencies outside the device namespace.

`test/dao/nao/wgpu/dependency_test.clj:71–101` checks device dependency reachability across four targets. The closure remediation is documented in `collab/general/1798639000000-engineer-dao-nao-dependency-closure.findings.md:5–13`.

No shopping-cart dependency was found in the inspected generic driver, facts, lease, custody, UI, dual-peer, or HTML-router namespaces.

Add a separate transitive Earth/Moon-to-cart exclusion gate. Keep the existing device closure assertion intact.

## 6. NIT findings

### N1. Name the runtime and platform axes separately

The brief combines four language runtimes, six operating environments, and several presentation backends. Use separate columns for runtime, host, GPU backend, presentation mode, and evidence.

### N2. Distinguish reference code from reusable infrastructure

`src/cljc/dao/star/dual_peer.cljc:32–37,223–261` contains fixed viewport, mount, and application-specific adaptations.

Use this namespace as an integration example. Earth/Moon should depend on generic runtime contracts and its own small composition module.

### N3. Preserve the repository's API-size discipline

`docs/agents/malleability.md:72–84,107` establishes the target of two to five public entry points per focused namespace.

Avoid replacing the existing large host with another all-purpose namespace.

## 7. Recommended replacement slice plan

The original ordering at brief lines `87–94` should be revised as follows.

| Slice | Scope | Exit condition |
|---|---|---|
| **0A** | Freeze current behavior and establish baseline artifacts | Existing oracle, gesture migration, lifecycle, and host suites recorded against the pinned revision |
| **0B** | Four-runtime namespace and portability preflight | Cold load, first park, admitted snapshot, numeric portability, lift/lower, and teardown on JVM, JS, CLJD, Jolt |
| **0C** | Semantic scene and asset contract | Ratified representation, materials, lighting, texture identities, provider lifecycle, and deterministic procedural generation |
| **0D** | Executable GPU scene composition | Indexed textured scene, perspective camera, depth, clipping, HUD ordering, offscreen capture, and refusal tests pass |
| **0E** | Generic driver and custody correctness | Publication fencing, yielded execution, held canonical input, expiry, cancellation, and hand-back tests pass |
| **1** | Portable Earth/Moon core and dual-peer integration | Single ordered ingress, admitted snapshots, exact scripted state, race tests, and gesture-migration policy verified |
| **2** | Browser realization | Real WebGPU and DOM peers attached to a live session with HTTP/SSE recovery |
| **3A** | Desktop Jolt and JVM | macOS, Linux, Windows native evidence and oracle parity |
| **3B** | Shared CLJD/Flutter presentation | Explicit native GPU or admitted software strategy, desktop targets exercised |
| **4** | Mobile Jolt and Flutter | Android relay and iOS UIKit tests, lifecycle restoration, touch, asset and device generation recovery |
| **5** | Legacy retirement | All matrix cells green, replacement coverage ledger complete, rollback path deliberately retired |

Slices 0C–0D and 0E can proceed independently once their respective contracts and fixtures are established.

### Suggested application namespace boundaries

These are proposed responsibilities, not existing namespaces.

| Namespace | Responsibility | Suggested public surface |
|---|---|---|
| `datomworld.demo.earth-moon-model` | Portable semantic transitions | `initial`, `transition`, `sample` |
| `datomworld.demo.earth-moon-star` | VM application and snapshot projection | `program`, `snapshot`, `open` |
| `datomworld.demo.earth-moon-world` | Semantic scene and immutable geometry | `scene`, `observation` |
| `datomworld.demo.earth-moon-assets` | Asset manifest and deterministic procedural descriptors | `manifest`, `ring-spec` |
| `datomworld.demo.earth-moon-preview` | Terminal-local gesture preview and reconciliation | `begin`, `update`, `commit`, `cancel` |
| `datomworld.demo.earth-moon-peers` | Generic driver and peer composition | `attach`, `step`, `detach` |

Keep platform-specific asset I/O, presentation, and native callbacks in platform adapters. Generic scene lowering belongs in `yang.postgraphics.*`. Device execution belongs in `dao.nao.wgpu`.

## 8. Mandatory falsifiable gates

The final architect plan should provide exact executable commands for every new gate. The following existing command is grounded in the repository's dependency-closure evidence:

```sh
clojure -M:test -n dao.nao.wgpu.dependency-test \
  -v dao.nao.wgpu.dependency-test/device-source-import-closure
```

The existing host launchers also provide concrete starting points:

```sh
bash tools/earth-moon-linux/test-x11.sh
bash tools/earth-moon-ios/run.sh --gate
```

```powershell
powershell -File tools/earth-moon-windows/run.ps1
```

These commands are references for the implementation plan. They were not executed during this review.

| Gate | Required measurable outcome |
|---|---|
| Negative contract | Recursive rejection of GPU IDs, raw buffers, shader strings, device handles, physical layout leakage, and host closures |
| Portable mesh | Sphere and ring fixtures admitted and serialized on all four runtimes, including JVM fractional UVs |
| World coverage | Every required scene and HUD node is realized or causes an explicit pre-submission refusal |
| GPU submission | Three indexed mesh draws, correct texture bindings, perspective camera, lighting, depth writes, and ordered HUD composition |
| Scripted oracle | Identical sampled semantic state for a supplied time regardless of host clock, scheduling, or handoff |
| Presentation cadence | Measured presented frames, frame intervals, missed frames, and submission latency per target and refresh rate |
| Occurrence isolation | Continuous animation with zero semantic actions produces zero new application occurrences |
| Drag boundedness | A long move sequence produces bounded semantic transitions with the specified release/checkpoint behavior |
| Dual-peer race | Two valid simultaneous inputs against one occurrence yield one consumption fact and one accepted successor |
| Publication backpressure | Blocked fact append publishes no successor and permits no premature export |
| Held input | Direct and routed invocations preserve identical payloads across export, cancellation, grant, expiry, and replay |
| Active gesture migration | Orbit, scrub, and resized-coordinate cases match the approved continuity policy |
| SSE recovery | Full buffers, disconnect, stale input, and reconnect converge on the latest committed snapshot |
| Asset lifecycle | Delayed decode after device or surface replacement cannot install stale resources |
| Native lifecycle | Occlusion, resize, backgrounding, surface recreation, and shutdown produce no duplicated presentation or leaked ownership |
| Dependency isolation | Device closure remains clean and the transitive Earth/Moon dependency graph excludes `dao.star.cart` |
| Retirement | Every legacy invariant has a passing replacement test before deletion |

Frame-rate acceptance should use real presentation evidence. Counting scheduled callbacks would not establish display throughput.

## 9. Owner decisions required

| Decision | Recommended direction |
|---|---|
| Scene representation | Prefer a stable external semantic scene identity for reusable geometry, subject to proving external resolution and composition. Preserve inline coverage separately. |
| Material and ambient-light representation | Ratify the minimum appearance contract needed to reproduce the existing scene without smuggling device state into Layer 1. |
| Gesture continuity | Preserve active-gesture migration through bounded portable semantic checkpoints. Require explicit approval for cancellation or deferred handoff semantics. |
| Playback synchronization | Define the authoritative clock domain, suspension behavior, and maximum permissible peer phase difference. |
| Pixel fidelity | Separate deterministic state, existing threshold oracles, same-backend exact comparisons, and cross-backend tolerance. |
| Flutter backend | Retain native WGPU presentation where available and explicitly identify software fallback. Decide whether direct Flutter GPU integration is required. |
| Performance | Specify supported hardware, resolution, refresh-rate targets, frame-time percentiles, startup and memory budgets. |
| Procedural textures | Pin generator version, dimensions, sampling convention, and missing-asset behavior. |

## 10. Final assessment

| Review area | Assessment |
|---|---|
| D1 — Semantic viewport and HUD | Architecturally valid, executable composition blocked |
| D2 — Terminal-paced animation | Sound direction, incomplete time and gesture semantics |
| D3 — Declarative assets | Identity supported, lifecycle and appearance contract incomplete |
| D4 — Mode 1 / Mode 2 integration | Generic driver correctness gaps require dedicated remediation |
| D5 — Six-platform delivery | Existing host constraints are recoverable, Flutter strategy and platform gates need revision |
| Shopping-cart isolation | Consistent with inspected generic namespaces |
| Device dependency boundary | Correct namespace direction, retain closure enforcement |
| Strangler sequencing | Requires mandatory preflight and replacement coverage before retirement |

The principal change is to make the shared rendering and custody gaps explicit prerequisites. Once those are resolved, Earth/Moon can serve as a meaningful integration proof of unified `dao.star` v3 across independently paced GPU and HTML peers.

**Final verdict — `REQUEST_PLAN_REVISIONS`**
