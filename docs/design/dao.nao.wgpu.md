# dao.nao.wgpu v1 — portable device streams

P0 Track A contract for [postgraphics v11](dao.postgraphics.v11.md) §§2,4–6,8–9. The numbers below select a first interoperability profile for review and testing. They make no claim about measured performance or installed ABI. Keep the baseline isolated until P3 gates pass. No legacy decoder, safe-number ID ceiling or compatibility dispatch enters v1.

## 1. Authority and stream shape

Under [datom.world](datom.world.md), commands and evidence are immutable stream values. A single pure custodian interprets them per device. Only a local terminal performs device I/O. Audit the entire import closure of **every** `dao.nao.wgpu.*` namespace on each target, including generated code. Zero direct or transitive dependencies on `dao.postgraphics.*`, `yang.*`, `yin.vm` or [dao.nao](dao.nao.md) inference/vLLM modules. Run standalone compute with all four absent. The two source contracts are independent. Yang consumes both. §7 describes clients only.

`dao.nao.wgpu.stream` owns version 1. Separate producers append closed plans on independent reliable ports. A plan has version, queue 0, producer-scoped plan key, optional symbolic surface and generation, definitions, passes, commands and requirements. Requirements are ordered tuples [symbol descriptor-key expected-revision next-revision-or-nil first-command last-command lease-or-nil] per use interval, inclusive, with explicit dependencies in descriptors. Fresh allocations have no expected revision. Symbols are immutable local keys. P2 interim contract (architect-ratified 2026-12-16, collab/dao-postgraphics/1797363858000): the controller/composer resolves symbols to epoch-local physical IDs and supplies {:bindings {symbol id}} with the resolved batch; bindings never enter the wire envelope.
The custodian validates every requirement tuple and checks declared accesses against actual uses including transitive references before issue; no proposed ID becomes live except through custodian admission under its monotone epoch allocator.
Generic symbolic lowering and alias attribution are deferred to the Wave C composer (dao.postgraphics.v11.md §5.2); the custodian-side proof obligation is not deferred.
This interim split is recorded in the P2 gate tracker and closes when the Wave C composer slice lands with lowering and bindings proof. Remote peers negotiate version, limits, features, surface and provider bindings first. Execute custody on the device side. Never transmit foreign physical IDs or pointers. Fence reconnects by session and fresh epoch.

One append on `:local/wgpu-cmds` is one whole executable transaction. Example in canonical positional form (vector head is the keyword spelling of the operation below).

```edn
{:dao.nao.wgpu.stream/version 1 :epoch 4 :queue 0 :request [1 2097152]
 :surface 0 :generation 0 :definitions [] :passes []
 :commands [[:write-buffer [20 0] [0 0] [0 4]] [:submit]]
 :blobs [[17 34 51 68]]}
```

All keys required. Blobs are ordered sealed byte strings (octets shown). Header surface is the resolved slot. The symbolic current target and present operation inherit this sole binding. Reject disagreement before erasing explicit source operands. Definitions and passes are interned tables in dependency order, then flat positional command vectors, no nested command trees. A control has empty tables and one command (standalone define uses one definition and empty commands). Normalize optional operands to nil or their value, counted arrays to vectors and enum keywords to their listed codes. Record the opcode as the vector head, followed by fields in dictionary order. Expand products inline. For op 32 derive count and mask from a vector of [selector load store clear resolve-or-nil] and depth-or-nil. A selector is [:surface] or [:view id]. Facts on `:local/wgpu-facts` use the same version/epoch/request/surface/generation envelope with `:facts` replacing the three tables/commands. Fact tuples follow §3 with epoch and request implicit after the tag. Expand those fields when publishing individual events. Device-wide unsolicited facts use request zero. One event collector serializes callbacks as data, retaining loss and maximal certified prefix outside bounded diagnostics. Protect correlated events by credits or signal a gap.

## 2. Representation and framing

Every reducer u64 including IDs, timestamps, totals, revisions, sequences, offsets and request keys is an unsigned **[lo hi]** pair of u32 in CLJ, CLJS, CLJD and Jolt, including traces and hash inputs. Compare unsigned high then low. For addition reduce low sum modulo 2^32 and carry its quotient into high. For subtraction add 2^32 to a negative low difference and borrow one from high. Reject high outside 0..4294967295. Multiply four little-endian base-65536 limbs by schoolbook convolution into eight, normalize carries and reject any upper four nonzero. Use checked shifts or long division for rounding. Never flatten through JS Number or signed bit operations. Check destination range before narrowing at host boundaries. Encode low word first. [4294967295 0]+[1 0]=[0 1], reverse subtraction restores the first operand. All-ones plus one and zero minus one fail. Rebuild before exhaustion, never wrap or recycle IDs within epoch.

All integers and IEEE floats little-endian. Absolute offsets in bytes.

```text
 0 magic[4] ASCII NWGP      4 version u16 = 1       6 flags u16
 8 total_bytes u32         12 epoch u32            16 surface_slot u32
20 surface_generation u32  24 request u64          32 record_count u32
36 blob_start u32          40 first record
record +0 op u16   +2 flags u16   +4 aligned_byte_len u32   +8 payload
```

Header flags exactly 0 commands or 1 facts. Record flags always zero. Queue implicit 0. Epoch positive, surface pair both positive or both zero for offscreen/device scope. Request positive unique increasing per issued transaction within epoch, echoed by replies. No native struct padding. Pack fields consecutively even at unaligned offsets, read bytewise. Round each record including header up to eight with zero bytes. Records cover [40,blob_start) exactly. Blob section starts at aligned batch-relative blob_start. Each B reference is two u32 [section-relative offset, exact length]. Pack nonempty blobs in first-reference traversal order at the next eight-byte boundary starting at zero, zero-pad each including last. One reference per stored span, repeat bytes if necessary. No unreferenced content. Empty section starts at total_bytes. Total equals supplied length and is eight-aligned.

### Payload notation and closed enumerations

Bare fields (including passId), counts, masks, tags within payloads and enums are u32. I = positive u64 physical object ID in one typed namespace, U = u64 including zero, F = finite binary32 round nearest ties even, S = i32 two's complement, T = B strict UTF-8 without NUL, H = inline 32 raw BLAKE3-256 bytes. Normalize float zero positive. `[x ...]` means u32 count then that many packed tuples, `F4` four scalars. `?x` means u32 presence 0 absent or 1 followed by x. No implicit presence or null IDs. Listed enum values start at **zero** in order. Mask lists start at **bit zero** in order. Reject all spare values and bits. The readMask and writeMask of depth are bare stencil masks, not the color writeMask list. `bool` fields encode as u32, 0 false and 1 true. Fields named format, aspect, dimension, compare, topology, stepMode, front (primitive), cull, indexFmt, alpha (configure), transfer, milestone, result, reason and their explicitly typed variants use the corresponding lists. An absent strip index format disables indexed strip draws. Positive integer counts such as samples are literal, samples only 1 or 4. V1 is a restricted portable subset, refuse unsupported combinations.

```text
format    rgba8unorm bgra8unorm rgba8unorm-srgb bgra8unorm-srgb rgba16float
          r8unorm rg8unorm r16uint r32uint depth24plus-stencil8 depth32float
          bc1-rgba-unorm bc3-rgba-unorm
vertexFmt float32 float32x2 float32x3 float32x4 uint32 uint32x2 uint32x4
          unorm8x4 uint16x4 sint32
bufferUse mask copy-src copy-dst index vertex uniform storage indirect map-read
texUse    mask copy-src copy-dst texture-binding storage-binding render-attachment
visibility mask vertex fragment compute
writeMask mask red green blue alpha
dimension 2d 2d-array cube cube-array
aspect    all depth-only stencil-only
address   clamp-to-edge repeat mirror-repeat
filter    nearest linear
compare   never less equal less-equal greater not-equal greater-equal always
binding   uniform storage read-only-storage sampler texture storage-texture externalTexture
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
result    success failure
reason    invalid unsupported stale capacity timeout outdated lost validation provider internal gap
features  mask bc external-texture float16-filterable storage-read-write prefix blocking-drain hdr
```

## 3. Record dictionary

Decimal opcodes. Hyphenated names map directly to keywords. Fields named for an enum use that enum. Common products expand inline.

```text
extent = width height layers                origin = x y layer
image = texture:I mip origin aspect         layout = offset:U bytesPerRow rowsPerImage
entry = module:I name:T [constantName:T value:F]
blend = blendOp src:factor dst:factor       target = format writeMask ?(color:blend alpha:blend)
face = compare fail:stencilOp depthFail:stencilOp pass:stencilOp
depth = format write:bool compare front:face back:face readMask writeMask bias:S slope:F clamp:F
resource = bindingNumber kind:binding variant
  0..2 buffer:I offset:U size:U | 3 sampler:I | 4,5 view:I | 6 import:I
bindingLayout = bindingNumber visibility kind:binding variant
  0..2 dynamic:bool minSize:U | 3 samplerKind | 4 sampleType dimension multi:bool
  5 access format dimension | 6 empty
```

### Definitions and pass tables

```text
 1 buffer             id:I size:U bufferUse
 2 texture            id:I extent mips samples format texUse
 3 view               id:I texture:I dimension aspect baseMip mipCount baseLayer layerCount
 4 sampler            id:I u:address v:address w:address mag:filter min:filter mip:filter
                      minLod:F maxLod:F ?compare
 5 shader-module      id:I digest:H wgsl:T
 6 bind-group-layout  id:I [bindingLayout]
 7 pipeline-layout    id:I [groupLayout:I]
 8 vertex-layout      id:I stride:U stepMode [location offset:U vertexFmt]
 9 bind-group         id:I layout:I [resource]
10 render-pipeline    id:I layout:I specialization:H vertex:entry [vertexLayout:I]
                      ?(fragment:entry [target]) topology ?indexFmt front cull ?depth
                      samples sampleMask alphaToCoverage:bool
11 compute-pipeline   id:I layout:I specialization:H compute:entry
32 render-pass        passId colorCount mask (selector body) × colorCount optionalDepth
33 compute-pass       passId
```

For op 32 the mask follows the count and precedes the colors. Selector 0 = header surface, 1 = followed by view:I. Mask bit 0 depth attachment present, bits 1..8 resolve view present for color 0..7 respectively. Color body = load store clear:F4 followed by a second selector when the color's resolve bit is set (single-sample resolve destination, including the current surface). Bits for nonexistent colors must be zero. Depth attachment = view:I depthLoad:load depthStore:store clearDepth:F stencilLoad:load stencilStore:store clearStencil. Unused clears zero, unused stencil on depth-only uses load/store and zero. Require at least one attachment. Pass IDs positive unique batch-local u32. Textures are 2D arrays including one-layer, views inherit format. Pipelines use explicit required layouts even for empty groups. No implicit vertex streams.

Canonicalize BindGroupLayout by ascending unique binding with full variant fields, PipelineLayout by **ordered** group slots including empty layouts, VertexLayout by stride, step and unique attributes sorted by location with offsets and formats. Sort group resources by binding, constants by UTF-8 name, reject duplicates. Preserve vertex slot, color and pass order. Require the encoded order. Reject `layout: "auto"` and inferred sharing. Validate reflected shader interfaces including texture_external separately from sampled views. Dynamic offsets follow binding order. Include explicit unused bindings in identity.

Hash canonical descriptor payloads without assigned id, prefixed by version and op (both u16), substituting dependency digests for I and length u32 plus actual bytes for B. Use BLAKE3-256 and compare canonical content on hits. Mutable storage and leases carry distinct allocation identity (include epoch u32 and I in their dependency keys), never merge by shape. Pipeline keys cover all state above including exact module bytes via digest, entry, constants and opaque specialization. Cache by epoch and key. Send exact WGSL once per resident miss, verify digest, trusted manifest or approved generator and limits, Naga on native and WebGPU validation on browser. Hash equality gives no execution authority. Reserve before inline realization. Intern pass shapes with symbolic surface generation and dependencies, rebind local indices per batch.

### Queue and controls

```text
64 write-buffer       buffer:I offset:U data:B
65 write-texture      dst:image extent bytesPerRow rowsPerImage data:B
66 copy-buffer        src:I srcOffset:U dst:I dstOffset:U bytes:U
67 copy-texture       src:image dst:image extent
68 begin-render-pass  passId
69 begin-compute-pass passId
70 set-pipeline       pipeline:I
71 set-bind-group     slot group:I [dynamicOffset]
72 set-vertex-buffer  slot buffer:I offset:U size:U
73 set-index-buffer   buffer:I indexFmt offset:U size:U
74 set-stencil-reference value
75 set-viewport       x:F y:F width:F height:F minDepth:F maxDepth:F
76 set-scissor        x y width height
77 draw               vertices instances firstVertex firstInstance
78 draw-indexed       indices instances firstIndex baseVertex:S firstInstance
79 end-pass           —
80 submit             —
81 present            —
82 dispatch           x y z
83 buffer-to-texture  src:I layout dst:image extent
84 texture-to-buffer  src:image dst:I layout extent
96 configure          width height format texUse alpha transfer
97 drain              timeoutMs
98 release            lease:I
99 readback           source:I staging:I mip layer x y width height format stride
100 destroy           id:I
101 import            id:I providerKey:U lease:I bytes:U width height format evidence:H
102 attach-surface    localBinding:U
103 detach            —
```

Configure, attach and detach require a surface header. Attach resolves a live owner-local binding token. Configure activates matching initial or strictly newer resize generation on ack. Fence old uses through settlement before detach or rebind. Release returns an import by lease and removes its ID. Provider and lease tokens are positive, evidence opaque. Other standalone controls are offscreen. One op 1..11 is define, one 64 or 65 is independent upload. Inline only 3..11 before passes, followed by queue commands ending in exactly one submit and only then mandatory present for surface batches, forbidden offscreen. Require actual use of matching current target. Stage writes inside that submit. Independent uploads and readbacks have own acceptance sequence. No controls mixed with queue work.

### Fact records

```text
128 ready              extension_bits:U features milestone budget:U frameMax blobMax
                       bufferMax:U dimensionMax layersMax uniformAlign storageAlign
129 acknowledged       commandOp subject:U
130 rejected           commandOp reason
131 acceptance-unknown commandOp reason
132 wgpu/frame-submitted sequence:I
133 presentation-outcome attempt:I result milestone ?reason
134 completed-prefix   sequence:I
135 job-complete       sequence:I
136 drained            —
137 lost               reason
138 readback-ready     data:B width height format stride
139 readback-error     reason
140 diagnostic         reason message:T
141 external-released  lease:I
142 surface-ready      milestone
```

Sequence and attempt use positive u64 encoding independent of object IDs. Set physical attempt equal to request and retain logical correlation in custody. Reason present iff failure on 133. Subject is object ID, release lease or zero for surface operations. For control acknowledgements and rejections commandOp is the decimal opcode itself. Ack each realized definition (including hits), import, destroy, release, attach, configure and detach. Surface-ready accompanies configure with actual milestone overriding device default. Echo original command opcode, use 80 for submission rejection. Independent queue work uses 132 too. Drain success uses 136. Ready, loss, prefix and external fences may be unsolicited. Extension bits zero in v1. One facts packet per correlation header, no command records. Map transport failure separately when no valid header exists.

### Whole-packet validation and limits

Validate header and transport length first. In a bounded first walk require 1..65536 records and count ≤ (blob_start−40)/8 after checking bounds. Require aligned lengths ≥8, checked ends, exact payload-derived round-up, legal presence and masks, zero padding and exact section exhaustion. Check each count before allocation against remaining bytes divided by minimum element size and its cap. Check all additions, products, strides and range ends before slicing. Require strict scalar UTF-8 (reject overlong, surrogates and truncated sequences). Reject unknown versions, magic, tags, enums or flags, misalignment, overlap, aliases, gaps, overflow, truncation and trailing junk. Never skip extensions.

Second walk resolves the entire packet against a shadow table. Require current epoch, authorized request, live surface generation, distinct IDs of proper kind, prior dependencies, no dangling or cyclic references and exact live revisions. Check positive extents, mip/layer ranges, negotiated features and usage, block boundaries (partial only at mip edge), nonoverlapping copies, 4-byte buffer writes/copies, 256-byte buffer-image row pitch, index width, vertex fetch and binding ranges including dynamic offset and negotiated alignment. Check shader interfaces, group completeness, render target formats, sample counts, resolve compatibility, attachment initialization, read/write hazards, balanced unnested passes and command context. Copies outside passes, dispatch only with compute pipeline, draws only with compatible render state. Require valid viewport, depth range [0,1], scissor and dispatch bounds. No host effects on malformed input. After validation, preparation failures report actual realized objects. No transactional rollback of accepted effects.

P0 common maxima (MiB = 2^20 bytes). Lower negotiated limits win. Reject incompatible requirements before issue.

| Scope | Ceiling |
|---|---|
| Packet including framing / padded blob section / single blob | 64 MiB / 48 MiB / 32 MiB |
| WGSL / other T / generic array / total decoded array elements | 1 MiB / 4096 bytes / 65536 / 262144 |
| Live IDs / definitions per packet / passes / surfaces | 65536 / 4096 / 1024 / 16 |
| Groups / bindings per group / vertex slots / total attributes / color targets | 4 / 32 / 8 / 16 / 8 |
| Texture side / layers / mips / buffer / dispatch per axis | 8192 / 256 / 14 and ≤ full chain / 256 MiB / 65535 |
| Device outstanding requests / readback leases / imports / drains | 256 / 4 / 32 / 1 |
| Host descriptor and pass metadata / held packet and referenced payload bytes per device | 32 MiB / 128 MiB |

Both bounds of the last row are host memory outside the §5 device ledger. The 32 MiB descriptor and pass metadata cache and the 128 MiB of held packet and referenced payload bytes never add to or reserve against the 512 MiB VRAM ceiling. Realizing an inline definition still reserves its module and pipeline residency under §5. Ready advertises variable limits in §3, remaining ceilings fixed for this profile. Require stricter adapter checks locally, publish additional constraints in pinned session support data before plan selection or refuse. No unbounded decode, metadata or error queues.

## 4. Single writer, progress and evidence

`dao.nao.wgpu.custodian/step` is total and pure. `(step state event) → [state' batch-or-nil]`. State holds session and fencing token, epoch, queue, capabilities, limits, surface generations and credits, monotone allocators, interning tables, §5 ledger, plan FIFO, revision claims, pending and accepted maps, prefix and holes, leases, deadlines, outbox and continuation. Inputs are tagged plan, control, host fact, provider fence, clock, append disposition, gap or next-turn events. Trace epoch/request/frame/cause. Driver delivers at most one whole batch per transition and drains notices via explicit next turns. No private retry or eviction policy.

| Evidence | Required transition |
|---|---|
| Fresh ready | Bind epoch, clear physical identities, rebuild from pinned sources. Never reuse old IDs as references. |
| Plan admitted | Validate all requirements, hold surface credit, reserve bytes, readers and next writes, pin transitive hits before yielding. Save continuation. Move once to pending on issue. |
| Append full / confirmed | Preserve identical pending output and next cursor / commit once. Ambiguous append requires identity reconciliation. |
| Definite pre-submit rejection | Cancel only unused claims, pending revisions and presentation slot. Keep realized allocations and separately accepted writes charged. |
| Unknown acceptance, uncertain dispatch timeout | Freeze dependent writes and reads of uncertain content. Hold pins and leases. Query authoritative disposition or drain and reconstruct content. Without evidence isolate and tear down epoch. Never resubmit uncertain work. |
| Correlated frame-submitted | Host assigns consecutive queue sequence starting at one at acceptance. Atomically promote revisions, transfer claims to in-flight pins once. A later error cannot revoke acceptance. |
| Presentation outcome | Publish neutral [:presentation-outcome epoch request attempt slot generation result milestone reason-or-nil]. Release only presentation credit. No geometry or GPU retirement inference. |
| Certified prefix W | Take max in same epoch and queue. Retire accepted uses ≤ W once. Buffer early evidence until correlated. Job completion covers only that job, never a hole. |
| Blocking drain | Snapshot issued pre-drain request set at dispatch. On success retire only this set, retain unknown contents as invalid. Failure frees nothing. |
| Loss, reset, unrecoverable command/fact gap | Freeze admission, cancel continuations, isolate old resources and unresolved imports until owner teardown proof. Fence fresh epoch. Ignore stale replies for current state. No invented completion or cross-epoch destroys. |

Deduplicate equal evidence, reconcile contradictions. Retain early outcome by correlation until submit disposition. A read must name a committed revision or an earlier ordered write in the same plan. Reserve unique consecutive successors, forbid external reads of pending data. Resize, outdated acquisition or XR loss fences affected destinations and histories. Reconfigure, await ack and replan. Timeout permits a new attempt only on definite pre-submit failure.

Prepare dependencies including async compilation before acquisition. In one native call or browser animation task acquire immediately before encoding the surface pass, retain only within that call, never suspend or publish the view. On failure before submit drop unpresented references and reject. Submit once then present immediately or hand off in that task. Emit separate failure if presentation fails. Device loss and queue evidence must progress during admission stalls.

Production `[:readback epoch request source rect format stride]` resolves to op 99 with a reserved MAP_READ|COPY_DST staging buffer, mip/layer and nonempty in-bounds rectangle. Single sample copy-src, exact format rgba8unorm, bgra8unorm, r32uint or rgba16float. Stride multiple of 256 ≥ width × bytes per pixel. Charge stride × height, cap at one blob. Copy on queue 0 with normal acceptance and completion. Map asynchronously and poll without blocking. Copy out sealed rows, zero row padding, emit `[:readback-ready epoch request blob-ref [width height] format stride]` or correlated readback-error. Bind source generation and output lease to request. Timeout cancels delivery only. Discard stale results. Hold staging until retirement, unmap and confirmed release. Separate drained isolated test harness only may block up to 30 seconds for tight RGBA8 unorm with padding stripped, outside production sequence and frame loop.

## 5. Device residency

Single ledger shared by compute, all surfaces and domains. P0 hard accounted ceiling **512 MiB per device**, with overlapping sublimits 128 MiB modules plus pipelines, 128 MiB imports, 64 MiB transient uploads and 64 MiB readback staging. Apply each applicable predicate in checked pair arithmetic.

```text
prospective(needed) = live + pending-create + quarantined-destroy + reserved + needed
admit iff prospective(needed) <= budget
```

Count physical backing once, including attachments, reserved swap images, resolves, histories, depth and every arena. Charge buffers at allocated capacity. For each mip i use max(1,floor(side/2^i)) independently. Multiply ceil(width/blockW) × ceil(height/blockH) × blockBytes × layers × samples, sum all levels. BC1/BC3 use 4×4 blocks of 8/16 bytes. Other blocks 1×1, R8 one, RG8 and R16 two, RGBA16 and conservative depth24plus-stencil8 eight, others four. Round each backing to 64 KiB. Use the larger of this estimate and provider-reported footprint including hidden planes or alignment. Imports need a trustworthy bound. Refuse unknown backing count or unbounded imports. Aliases and child views reference parent. Structural metadata has zero VRAM charge in its bounded host cache.

On misses reserve 64 KiB-rounded maxima of negotiated conservative estimate and these floors. Module 256 KiB + 8 × source bytes, compute binary 1 MiB + 4 × linked source bytes, render binary 2 MiB + 4 × linked source bytes (unique modules per binary). Charge module and binary separately, each once per shared residency key. Raise estimates for measured larger footprints before enabling profile. Refuse realization without defensible bounds. Logical budget cannot certify driver reclamation.

* On fit reserve once, transfer to pending-create on issue and live on ack. Definite create failure removes its charge. Quarantine ambiguity. Recheck all budgets with needed zero before spending a reservation.
* On miss exclude all current, pending, suspended, unknown, unretired fenced or unfenced references, protected attachments, active imports and atlases. Select sufficient eligible victims in ascending [last-used-frame alloc-seq] satisfying every deficit. If only drain can make room, suspend for proven drain and recompute. Otherwise refuse before partial allocation. Serialize competing admissions across surfaces. A waiting reservation may put prospective above ceiling only while reclaiming. Keep servicing prior reader prerequisites, lifecycle and completion.
* Remove lookup aliases and move victims live → quarantined-destroy. Drop referencing groups and **all child views before parent**, pipelines before modules. Collect each synchronous destroy rc as removal evidence, no callback. For wgpu 29 buffer/texture success follows destroy and table removal. Debit only on parent success with zero children. Failure keeps unresolved charge, drops waiting reservation and fails frame. Resume saved continuation once when prospective(0) fits.
* Transients key [epoch usage layout size verified-content-digest]. Re-pin hits. Align arena slices, never wrap over pending ranges. After encode, acceptance and retirement reap unpinned entries aged ≥4 encodes. Remove failed hits, quarantine failed destroys and acknowledged storage after failed write until safe cleanup. Default cap 16 submissions using transients. Prefix hosts throttle at cap. Blocking-only drain immediately on crossing to 17 before another admission. With neither proof count pending too, deny new allocations at cap with zero effects, allow bounded already-pinned digest reuse only, disable eviction and in-place mutation. Proven predispatch cancellation returns slot.
* Atlas barrier keys by generation and revision. First valid R → R+1 claimant immediately shuts R to new readers. Count suspended readers. Wait through retirement, drain if needed even without pressure. Reject duplicates, FIFO only consecutive successors of claimed tail. Validate extent, format, row and block alignment before claim. Publish successor on confirmed ordered write success, then service FIFO. On partial or uncertain patch invalidate atlas and dependents, signal loss and rebuild.
* External lease pins every consumer across surfaces. Record opaque conversion evidence, expiration and highest using sequence. Import just in time or copy while valid and pin through copy completion. Return exactly once after all pending claims settle, prefix covers highest use or proven drain covers all, and all external consumer fences arrive. Definitely unused rejected leases can return immediately. Unknown work retains leases. Release ack ends residency.

## 6. Native boundary

Candidate wgpu-rs =29.0.0. Exact 18 C exports below, scoped to the loaded library (resolve by library handle, including open and close). C11 fixed widths, C calling convention, no struct ABI. Bind Jolt epoch as unsigned 32 bits. Local binding tokens resolve platform handles only in the owning shell.

```c
#include <stdint.h>
typedef uint32_t U32;
typedef uint64_t U64;
typedef int32_t RC;
typedef const uint8_t *In;
typedef uint8_t *Out;

U32 abi_version(void);
RC last_error(Out dst, U32 cap, U32 *written);
RC open(U64 *ctx);
RC close(U64 ctx);
RC capabilities(U64 ctx, Out dst, U32 cap, U32 *written);
U32 epoch(U64 ctx);
RC attach_surface(U64 ctx, U64 id, In ptr, U32 len);
RC configure(U64 ctx, U64 id, In ptr, U32 len);
RC detach(U64 ctx, U64 id, In ptr, U32 len);
RC import(U64 ctx, U64 id, In ptr, U32 len);
RC release(U64 ctx, U64 id, In ptr, U32 len);
RC define(U64 ctx, U64 id, In ptr, U32 len);
RC upload(U64 ctx, U64 id, In ptr, U32 len);
RC execute_batch(U64 ctx, U64 id, In ptr, U32 len);
RC destroy(U64 ctx, U64 id, In ptr, U32 len);
RC poll(U64 ctx, Out dst, U32 cap, U32 *written);
RC drain(U64 ctx, U64 id, In ptr, U32 len);
RC readback(U64 ctx, U64 id, In ptr, U32 len);
```

ABI version 1 and bounded thread-local last_error available before open. The message is at most 4096 UTF-8 bytes without terminator; an overlong native message is cut at the last scalar boundary that fits, never splitting a UTF-8 scalar. Open returns positive opaque context via out pointer, epoch returns zero on error. Serialize calls per context. Retain live AppKit, Android or Linux window/display pairing with correct affinity until final use. Close fences and settles context or reports failure. Every input is one copied command packet, id equals request. Match function to sole control or complete submission. No retained Chez pointers, callbacks across ABI, per-draw crossings or unwinding. Check non-null, size and nonaliasing caller contract. Queries copy one ready packet or oldest fact packet respectively for capabilities or nonblocking poll. Every `(dst, cap, written)` output follows one rule. Success copies the whole item and sets written to the byte length copied; no pending message or fact succeeds with written zero. Short output returns −7, sets written to the required byte length and copies nothing, without consumption or partial copy. last_error copies all of the pending message or none of it: a short buffer returns −7 with the required length and leaves the message pending for a retry with a larger cap, so a 4096-byte buffer never truncates.

RC 0 success, −1 bad context, −2 invalid packet/arguments, −3 unsupported, −4 capacity, −5 stale, −6 definite host failure, −7 short output, −8 unknown acceptance. Convert synchronous control results to facts once in the adapter (destroy included), drain blocks only to declared timeout. Queue rc 0 means irrevocable acceptance, sequence via poll. Inline realization facts via poll even on subsequent failure. Negative definite rc maps to rejection, −8 requires reconciliation. Never report a negative submit after known acceptance. Post-submit errors and readback data arrive via poll. Reserve event capacity before dispatch.

## 7. Client manifests and ports

### Semantic profile

Required portable EDN shape under `dao.postgraphics`. Example addresses below and in the frontend are fixture aliases. Resolve to verified canonical Jing segment addresses before admission.

```edn
{:dao.postgraphics/profile
 {:version 1 :requires [:hash/base] :default-color-space :linear-srgb
  :capabilities #{:scene/multilayer-pbr}
  :limits {:nodes 100000 :loop-bound 64}
  :features {:material/coat :optional :scene/skin :required}
  :models {:material/metallic-roughness :hash/pbr}
  :contributors [{:domain :scene :schema :hash/scene-schema
                  :module :hash/scene-module
                  :exports {:validate :scene/check :observe :scene/query}}]
  :fallback {:default :refuse :material/coat [:derive :hash/no-coat]}}}
```

Version exactly 1. Requires ordered distinct addresses forming a closed DAG. Resolve units, precision, defaults, invariants, color space and reference cardinalities from schema closure. Color keyword, capabilities set of qualified keywords, limits keyword → positive safe integer, features qualified keyword → required or optional, models qualified keyword → definition address, contributors ordered vector with keyword domain, schema and module addresses and semantic role → qualified export map. Empty collections allowed. Fallback default refuse, per-feature refuse or named derivation. Verify hashes, dependency exports, role and signature, resolve conflicting bindings by explicit alias or selection. Preserve unknown data opaquely, refuse unresolved evaluation. Intersect limits and features with whole-projection sink evidence. Missing required support fails. Authorized optional derivation creates a new root, diagnostic and fresh coverage check.

Use dao.jing/canonical-bytes and registered BLAKE3-256 default. Normalize negative zero and integral floats to exact integers, reject duplicate normalized keys, nonfinite and magnitudes above 2^53−1, retain nonintegral binary64 and original syntax separately. Verify equality on digest hits. Immutable sealed local [producer generation revision] references may defer digest with pinned dependencies and revoked writable aliases per [v11 §2.1](dao.postgraphics.v11.md#21-values-identities-and-admission) "Ephemeral local publication" (never a content hash or persistent identity, pins released on settlement, outstanding work bounded). Resolve before persistent identity or indexing.

Pure exports take [occurrence resolved-profile context] with scoped node, ordered instance path and immutable explicit dependencies. Validate returns ordered diagnostics [stage source path requirement reason evidence], observe returns facts. Separate Yang lowering bundle includes `{:domain :scene :module :hash/scene-compiler :exports {:lower :scene/segments}}` and approved model bindings by definition address to vocabulary, CPU evaluator, generator revision and specialization policy. Lower returns ordered segments, dependencies and pass-complete fragments. No ambient authority, physical IDs or shared writer. Add domains by verified bindings without changing core.

### Target catalog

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

All shown fields required. Structured input, no text pass. Use [yang.frontend](../../src/cljc/yang/frontend.cljc) validate, install immutable [qualified id nonempty revision string] entries with separate local bindings and select from a pinned catalog by id, revision and profile pins. Consume `{:status :ok :manifest m :binding b}` locally. Preserve typed refused reason and evidence including revision-conflict, unknown, ambiguous and incompatible. Verify closure signatures and support against current terminal facts separately. Interaction, a11y and software use independent catalog entries and cursors. Persist parallel derivations with source, manifest, interpreter, profiles, capability and all varying revision pins, positions and output address. Target changes never rewrite World.

### Static and cadence contracts

| Ports | Contract |
|---|---|
| :static-in → :yang.postgraphics/artifact and :yang.postgraphics/diagnostic | One finite :complete input per stage, :halt on gap. Outputs finite :complete, same policy. |
| :world :observation :tracking :cadence :surface :telemetry :current-geometry | Independent :evicting-snapshot cursors, :adopt complete replacement on gap, invalidate affected history. Telemetry never grants ownership. |
| :artifacts :selection :candidate :contribution :closed-plan :grant :release :outcome | Bounded :complete generations with :halt. Missing fragments abort barrier. Reconcile uncertain handoff before retry. |
| :local/wgpu-cmds :local/wgpu-facts | :complete with :halt or :evicting-command-with-reconcile with :reconcile. Gap freezes and isolates epoch even under lease. |

[yang.stage](../../src/cljc/yang/stage.cljc) open from oldest, all dependencies in work item or pinned initial state. `(transform state value) → [state' [[port value] ...]]` never reads another port. Emit one atomic artifact set keyed by source, semantic profile, compiler and capabilities for a self-contained item. Otherwise accumulate bounded membership and commit only on in-band `{:kind :seal :generation 7 :count 12}` with matching generation, exact unique membership, count and dependency closure. Precheck sealed input tail for duplicate seals or trailing members before exposing output. Fault generation on either, failed specialization, gap or pending members at end. End bypasses transform. Flush outbox before reading, retain identical pending emission on full and cursor/state on blocked. Keep static specialization, packing and template generation outside display turns.

P0 default per finite generation 4096 elements or 64 MiB including reachable bytes, whichever comes first, two generations per port with producer credits. Rotate only at complete boundaries with checkpoint. Snapshot rings four slots and 64 MiB per port. Bound suspended work and outboxes within port credits. One open barrier per surface, two unsettled attempts per surface. Refuse oversized closures before partial publication. Release unreferenced generations. Measure occupancy before production sizing. No hot unbounded log. For Flow verify actual retention, canonicalize aliases and require exactly one writer per protected stream counting ingress and all outputs. Across topologies check injected boot lease and monotone fence at every append. Settle tails before close.

Composer pure transition consumes [port position value] events. Driver polls round-robin at most four per port per turn, ≤64 events and 16 appends, reserving four events and one append for lifecycle, one bounded host poll per turn. Capture tails at tick. For 120 Hz use rational 1/120 s periods without accumulated rounding, XR uses predicted host display timestamp. Inject monotone clock. Cutoff is tick time, final tracking latch by predicted display minus 2 ms, complete barrier and admit by predicted display minus 1 ms (inclusive). Use latest complete World at cutoff including idle reuse, compatible Observation and artifacts and latest valid pose for prediction by latch. Skip if backlog prevents proving selection. No waiting on static work. Late pose requires a new attempt. Freeze once after sampling, for example

```edn
{:attempt-id [901 0] :epoch 4 :world-addr :hash/world
 :effective-view {:observation :hash/view :pose :hash/exact-pose :sample-us [1000 0]}
 :profile :hash/menu :artifacts :hash/set :capabilities :hash/display
 :surface [:window 3] :generation 7 :coordinate-space-id :space/main
 :positions {:world 71 :observation 20 :tracking 82 :cadence 91
             :surface 3 :artifacts 6 :telemetry 4}
 :predicted-us [9333 0] :deadline-us [8333 0] :on-missing :drop-display}
```

Display and geometry consume this identical selection. Bind logical attempt to unique physical [epoch request slot generation] before dispatch. Recheck epoch, generation, deadlines and grants. On missing tracking, seals, artifacts or credit skip whole tick unless an explicitly named still-valid replacement is authorized, recorded and reflected in both branches. Never submit twice. Default dispatched evidence timeout 2 s, production readback delivery 5 s, blocking drain 1..2000 ms. Deadline expiry never proves retirement.

Walk authored scopes to derive ordered [producer segment] slots split on view, contributor, clip, isolation or dependency. Key barrier by selection and plan digest. Require one seal [plan producer fragments] per expected producer, empty explicit. Each fragment names slot, ordered complete passes, symbolic reads/writes, prerequisites, extent, format, samples and load/store needs. Ignore identical duplicates, fault conflicts and undeclared slots, release stale claims. Preserve painter order and depth ties, resolve hazards and attachment lifetimes across slots, refuse contradictions. Emit one closed plan, with separate compute ingress. Keep producer labels and artistic policy upstream.

Surface adapter declaration requires slot, generation, coordinate space, milestone, input threshold, GPU retirement proof and external fence source. Browser canvas declares browser-handoff, native swapchain native-present-return, headless none with input disabled. XR or remote must declare proven compositor-confirmed or displayed evidence to claim either. Configure input only with explicitly accepted milestone, otherwise disabled. Handoff and present return cannot certify display. GPU reuse requires prefix or proven drain plus applicable consumer fences. Join candidate and outcome in either order by full binding and space, pin until settlement, discard failures and stale generations. Publish :dao.terminal/presented-geometry only on matching success at required milestone, monotonically by attempt without regression, frame-id from zero per terminal generation. Reset invalidates stale spaces.

## 8. Golden packets and review gates

Hex groups are bytes in wire order. Every case boots a fresh session and epoch instance at epoch 4, so requests never run backwards when the cases replay in sequence; only F is E's reply inside one session. Numbers below decimal. Independent portable encoder and Rust reader must compare exact bytes and decoded operations, including zero effects for every rejection.

**A. Offscreen.** Live COPY_DST buffer 20 capacity 16. Request [1 2097152] exercises >2^53. Write four bytes at offset zero then submit. Records start 40,72. Blob at absolute 80, section-relative offset 0, length 4 and four pad bytes. Total 40+32+8+8 = 88.

```hex
4e574750 01000000 58000000 04000000 00000000 00000000 01000000 00002000 02000000 50000000
40000000 20000000 14000000 00000000 00000000 00000000 00000000 04000000
50000000 08000000 11223344 00000000
```

**B. Two surfaces.** Both (1,6) and (2,7) configured. Request 902 clears only slot 2 to opaque black, stores and presents. Pass 1, one color, mask 0, selector 0. Starts 40,88,104,112,120. Blob start = total = 40+48+16+8+8+8 = 128.

```hex
4e574750 01000000 80000000 04000000 02000000 07000000 86030000 00000000 05000000 80000000
20000000 30000000 01000000 01000000 00000000 00000000 01000000 00000000
00000000 00000000 00000000 0000803f
44000000 10000000 01000000 00000000 4f000000 08000000 50000000 08000000 51000000 08000000
```

**C. Control.** Request 903 reads live 8×8 RGBA8 copy source 21 into staging 22 capacity 1024. Mip and layer zero, rectangle (1,2,3,4), stride 256. One record at 40. Blob start = total = 40+8+16+32 = 96.

```hex
4e574750 01000000 60000000 04000000 00000000 00000000 87030000 00000000 01000000 60000000
63000000 38000000 15000000 00000000 16000000 00000000 00000000 00000000
01000000 02000000 03000000 04000000 00000000 00010000
```

**D. Rejections.** Full bad record length (7) followed by additional exact patches. Each patch independently overwrites the indicated decimal byte offset of the named packet (E and F below), keeping every other byte.

```hex
4e574750 01000000 30000000 04000000 00000000 00000000 01000000 00000000 01000000 30000000
50000000 07000000
```

| Base | Offset | Replacement hex | Reject |
|---|---:|---|---|
| A | 4 | 0200 | version |
| A | 6 | 0200 | reserved flag |
| A | 32 | ffffffff | count |
| A | 36 | 48000000 | record overlap |
| A | 40 | ffff | opcode |
| A | 42 | 0100 | record flags |
| A | 48 | 0000000000000000 | null ID |
| A | 64 | 01000000 | blob alignment |
| A | 68 | ffffffff | blob overflow |
| A | 87 | ff | nonzero padding |
| B | 20 | 06000000 | stale generation |
| B | 56 | 00020000 | spare mask |
| C | 92 | 0c000000 | invalid pitch |
| E | 144 | 02000000 | spare presence |
| E | 708 | 02000000 | spare boolean |
| F | 6 | 0000 | fact opcode in command packet |
| F | 296 | 01000000 | reason on success |

Also truncate A after byte 86 inclusive, or append eight zero bytes and patch offset 8 to 60000000 (trailing junk). Reject malformed text even when structurally framed, e.g. fact diagnostic with invalid UTF-8 C0 AF below (reason invalid, blob at 64, total 72).

```hex
4e574750 01000100 48000000 04000000 00000000 00000000 01000000 00000000 01000000 40000000
8c000000 18000000 00000000 00000000 02000000 00000000 c0af0000 00000000
```

**E. Definitions and MSAA pass.** Fresh session with (2,7) configured 64×64 rgba8unorm and live 64×64 four-sample render attachments: depth24plus-stencil8 texture 25, rgba8unorm texture 26 and rgba16float texture 27. Request 904 inlines in dependency order module 30 (digest is BLAKE3-256 of its WGSL), sampler 31 (u clamp-to-edge, v mirror-repeat, w repeat, mag and min linear, mip nearest, LOD 0 to 8, compare less-equal), 2d all-aspect single-level single-layer views 32, 33 and 34 of textures 25, 26 and 27 at mip 0 and layer 0, bind-group-layout 35 (binding 0 sampler comparison visible to fragment, binding 1 uniform minSize 256 not dynamic visible to vertex and fragment), pipeline-layout 36 [35], vertex-layout 37 (stride 8, vertex step, location 0 offset 0 float32x2) and render-pipeline 38.

Pipeline 38 has layout 36, opaque specialization bytes 00..1f, vertex entry vs_main without constants and vertex layout 37, fragment entry fs_main with constant scale 2.0, targets rgba8unorm writing all channels blended color [add src-alpha one-minus-src-alpha] and alpha [add one one-minus-src-alpha], then rgba16float writing red and alpha without blend, topology triangle-list without index format, front ccw, cull back, depth24plus-stencil8 with depth write, compare less, front face [less-equal keep keep replace], back face [always zero invert increment-clamp], read and write mask 255, bias −2, slope 1.5, clamp 0, four samples, sample mask all ones and alpha-to-coverage. Pass 1 has two colors and mask 3: color 0 is view 33, clear, discard, [0.5 0.25 0.125 1], resolving to the surface by second selector 0; color 1 is view 34, clear, store, zero; depth is view 32 with both loads clear, both stores discard, depth 1 and stencil 0. Commands begin-render-pass 1, set-pipeline 38, end-pass, submit, present.

Records start 40,96,152,200,248,296,360,392,440,712,840,856,872,880,888. Blob start 896. Blobs in reference order sit at section offsets 0, 256, 264 and 272 with lengths 256, 7, 7 and 5: the WGSL `override scale:f32; struct Out {@location(0) a:vec4f, @location(1) b:vec4f} @vertex fn vs_main(@location(0) p:vec2f) -> @builtin(position) vec4f {return vec4f(p*scale, 0., 1.);} @fragment fn fs_main() -> Out {return Out(vec4f(1., .5, .25, 1.), vec4f(.5));}`, vs_main, fs_main and scale, zero-padded to eight. Total 896+280 = 1176.

```hex
4e574750 01000000 98040000 04000000 02000000 07000000 88030000 00000000 0f000000 80030000
05000000 38000000 1e000000 00000000 786384e4 69794afb a51f0daf d03fd064 8d4bdefa d58a6675
19af23cf d4011101 00000000 00010000 04000000 38000000 1f000000 00000000 00000000 02000000
01000000 01000000 01000000 00000000 00000000 00000041 01000000 03000000 03000000 30000000
20000000 00000000 19000000 00000000 00000000 00000000 00000000 01000000 00000000 01000000
03000000 30000000 21000000 00000000 1a000000 00000000 00000000 00000000 00000000 01000000
00000000 01000000 03000000 30000000 22000000 00000000 1b000000 00000000 00000000 00000000
00000000 01000000 00000000 01000000 06000000 40000000 23000000 00000000 02000000 00000000
02000000 03000000 02000000 01000000 03000000 00000000 00000000 00010000 00000000 00000000
07000000 20000000 24000000 00000000 01000000 23000000 00000000 00000000 08000000 30000000
25000000 00000000 08000000 00000000 00000000 01000000 00000000 00000000 00000000 01000000
0a000000 10010000 26000000 00000000 24000000 00000000 00010203 04050607 08090a0b 0c0d0e0f
10111213 14151617 18191a1b 1c1d1e1f 1e000000 00000000 00010000 07000000 00000000 01000000
25000000 00000000 01000000 1e000000 00000000 08010000 07000000 01000000 10010000 05000000
00000040 02000000 00000000 0f000000 01000000 00000000 04000000 05000000 00000000 01000000
05000000 04000000 09000000 00000000 00000000 00000000 00000000 02000000 01000000 09000000
01000000 01000000 03000000 00000000 00000000 02000000 07000000 01000000 03000000 04000000
ff000000 ff000000 feffffff 0000c03f 00000000 04000000 ffffffff 01000000 20000000 80000000
01000000 02000000 03000000 01000000 21000000 00000000 01000000 01000000 0000003f 0000803e
0000003e 0000803f 00000000 01000000 22000000 00000000 01000000 00000000 00000000 00000000
00000000 00000000 20000000 00000000 01000000 01000000 0000803f 01000000 01000000 00000000
44000000 10000000 01000000 00000000 46000000 10000000 26000000 00000000 4f000000 08000000
50000000 08000000 51000000 08000000 6f766572 72696465 20736361 6c653a66 33323b20 73747275
6374204f 7574207b 406c6f63 6174696f 6e283029 20613a76 65633466 2c20406c 6f636174 696f6e28
31292062 3a766563 34667d20 40766572 74657820 666e2076 735f6d61 696e2840 6c6f6361 74696f6e
28302920 703a7665 63326629 202d3e20 40627569 6c74696e 28706f73 6974696f 6e292076 65633466
207b7265 7475726e 20766563 34662870 2a736361 6c652c20 302e2c20 312e293b 7d204066 7261676d
656e7420 666e2066 735f6d61 696e2829 202d3e20 4f757420 7b726574 75726e20 4f757428 76656334
6628312e 2c202e35 2c202e32 352c2031 2e292c20 76656334 66282e35 29293b7d 76735f6d 61696e00
66735f6d 61696e00 7363616c 65000000
```

**F. Facts.** Reply to E in the same session, flags 1 and the same epoch, slot, generation and request. Nine acknowledged records carry [commandOp subject] [5 30] [4 31] [3 32] [3 33] [3 34] [6 35] [7 36] [8 37] [10 38], then wgpu/frame-submitted sequence 1, presentation-outcome attempt 904 success at native-present-return without reason and completed-prefix 1. Records start 40,64,88,112,136,160,184,208,232,256,272,304. Blob start = total = 40+9×24+16+32+16 = 320.

```hex
4e574750 01000100 40010000 04000000 02000000 07000000 88030000 00000000 0c000000 40010000
81000000 18000000 05000000 1e000000 00000000 00000000 81000000 18000000 04000000 1f000000
00000000 00000000 81000000 18000000 03000000 20000000 00000000 00000000 81000000 18000000
03000000 21000000 00000000 00000000 81000000 18000000 03000000 22000000 00000000 00000000
81000000 18000000 06000000 23000000 00000000 00000000 81000000 18000000 07000000 24000000
00000000 00000000 81000000 18000000 08000000 25000000 00000000 00000000 81000000 18000000
0a000000 26000000 00000000 00000000 84000000 10000000 01000000 00000000 85000000 20000000
88030000 00000000 00000000 02000000 00000000 00000000 86000000 10000000 01000000 00000000
```

### Acceptance

Run [v11 §9](dao.postgraphics.v11.md#9-verification-matrix) with pinned fixture, adapter, clock, limits and revision evidence. Fixed deterministic SDR samples after matching transfer and alpha convention require absolute error ≤2/255 per channel against peer and available CPU reference. HDR profile linear RGBA16Float, linear sRGB primaries, reference white 1, RGB [0,16], alpha [0,1]. Require each RGB absolute error ≤ max(0.002, 0.002 × |reference|), alpha ≤0.002, finite values, before tone mapping. Refuse unnegotiated HDR. No averaging away failed samples.

Cross-review the residency bounds, deadlines and actual adapter milestones against measured workloads. Require standalone compute and dependency audit, replay of saturation, failed acquisition, early prefix, ambiguous submit, stale generation, child failure, transient cap and atlas contention. Preserve W2 gates (1000 draws, 200 warmup, three runs of 2000, every p95 ≤2 ms and ≤1.10× matched baseline) and unchanged-host UI, skinned PBR and YUV composition proof before retirement. These packets freeze representation only. Platform evidence and independent decoder conformance remain implementation gates.
