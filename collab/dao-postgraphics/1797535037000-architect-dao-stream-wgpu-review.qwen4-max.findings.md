Completed-GMT: 2026-12-17 19:22:02 GMT
Completed-Local: 2026-12-18 02:22:02 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: sess_e5c7742f-bcb5-4e5d-af38-a4275844415f (ZCode qwen4-max architect session recorded for brief 1797535037000 at gate-tracker:69)
# Ruling: Lead System Architect review — `docs/design/dao.stream.wgpu.md` (WGPU as a dao.stream)

Role: Lead System Architect. Read-only review; this findings file is the only write.
No code or spec was edited. Every amendment below is **proposed apply-ready text** for
the orchestrator to commit after owner ratification, per the established pattern of
`1797363858000` / `1797365100000`.

Citation convention: `D:` = `docs/design/dao.stream.wgpu.md` (draft under review);
`S:` = `docs/design/dao.stream.md`; `HB:` = `docs/design/dao.stream.host-boundary.md`;
`DG:` = `docs/design/dao.stream.datagram.md`; `V:` = `docs/design/dao.postgraphics.v11.md`;
`B:` = merged Slice B `src/cljc/dao/nao/wgpu/*`; `C:` = merged Slice C
`src/cljc/yang/postgraphics/*`. Line cites verified against the tree at `3fc58823`.

VERDICT: RATIFY-WITH-EDITS

The architecture is correct and is a genuine simplification of v11 Layer 3. Exposing the
GPU as a `#{:writer :closable}` boundary with a host-composed facts stream is exactly the
ratified datagram pattern (`DG:23-28,:129-166`) applied to a device that satisfies Test 2
(`HB:196-218`, properties 1/2/4/5/6). Moving residency, interning and retirement inside the
boundary is legitimate because the boundary owns the device; it does not weaken any v11
guarantee **provided the invariants in Ruling 3 are stated and enforced**. The five
declarative command kinds cover the P2–P4 workloads once the six vocabulary additions in
Ruling 2 are made. None of the defects below is fatal to the approach; all are repairable
with the exact §-level edits given inline. Ratification is conditioned on applying E1.1–E1.4,
E2.1–E2.6, E3.1, E4.1–E4.2 and the Ruling 5 cutover amendments, and on the owner answering
the OPEN-QUESTIONS in the closing table.

What was read in full: D §§1–9; S (contract); HB §2.1–2.6 + §4.1 (Test 2 and the seam rule);
DG §§1–8; V §§1–9; the implementation snapshot `1797418260000`; the gate tracker
`1797364200000`; the hold brief `1797534711960`; the requirements ratification
`1797363858000`; the Jolt-bound ruling `1797365100000`; and merged Slice B
(`word.cljc` 78L, `schema.cljc` 804L, `ledger.cljc` 193L, `custodian.cljc` 1367L,
`mock.cljc` 104L) and Slice C composer (`composer.cljc` 467L). Targeted probes only; no
`bb test` suites were run, per the brief.

---

## RULING 1 — `dao.stream` & host-boundary conformance: CONFORMS, with four edits

**Decision: the draft's stream shape conforms to `dao.stream.md` and Test 2.** The GPU is an
external IO boundary (world observation, world effect, asynchrony, world-dependent failure,
separate hardware domain — `HB:196-218`), so `dao.stream` is the mandated portable ABI
(`HB:176-179`). A GPU retains no readable command history, so the handle correctly declares
`#{:writer :closable}` with **no reader surface** and deposits inbound facts on a
host-composed stream where interpreters hold independent non-destructive cursors
(`D:30-35`) — this is `S:449-462` (Surfaces) and the datagram reference (`DG:23-28`) verbatim.
The descriptor is pure data with no OS handle / DOM node / pointer / live lease (`D:287-294`),
satisfying `S:326-330`. `create!` returns immediately and defers **local** device acquisition
(`D:280-284`), which `S:350-371` expressly permits (identity minted at once; `full` + `retry?`
until `:ready`). The `append!` outcome set `ok`/`full`/`invalid-value`/`closed`/`transport-error`
(`D:307-313`) is a subset of `S:597-604`; `refused` is excluded with a stated reason (policy is
middleware, `D:316-320`), valid under `S:475-482`. There is no blocking `drain` in the portable
vocabulary (`D:336-342`), conforming to "no operation waits" and the OD-5 host-policy exception
(`S:899-988`). Four gaps must be closed:

### E1.1 — Browser acceptance evidence is unstated (the one real conformance hole)

`D:309` says a `:pass` `ok` means "encoded and submitted to the GPU queue", and `D:254` defines
`:submitted` as "**Irrevocable** queue acceptance". On native wgpu-rs, `Queue::submit` returns a
`SubmissionIndex` synchronously — irrevocable acceptance is knowable at the seam. On Chrome
WebGPU, `queue.submit()` returns void and may raise an **asynchronous** validation error after
`append!` has already returned `ok`; the boundary cannot know irrevocable acceptance at call
time. The draft has no fact for "append returned `ok`, then the queue asynchronously rejected
the submission with zero GPU effect", and no `acceptance-unknown` disposition. Merged Slice B
solved exactly this with `:acceptance-unknown` + `:append-state :unknown` (`B:custodian.cljc:1092-1094`,
`:1300-1301`, `:1314-1315`) and the `:wgpu/frame-submitted` acceptance gate (`B:custodian.cljc:996-1012`).
The draft must not lose that discipline. **Amend `D:254` and add a row + a §4 paragraph:**

Replace the `:submitted` row (`D:254`) with:

> | `:dao.stream.wgpu/submitted` | Irrevocable queue acceptance for `:request`. Carries monotonic `:sequence`. On native, deposited from the synchronous `SubmissionIndex`. On browser, deposited only once the boundary observes the submit cleared its error scope; until then the request is acceptance-unknown. |

Add a row after `:submitted`:

> | `:dao.stream.wgpu/acceptance-unknown` | The boundary dispatched `:request` but cannot yet prove queue acceptance (browser submit pending error-scope observation, or a synchronous FFI failure with unknown effect). Carries `:reason`. The producer must stop dependent writes and retain pins; it must not resubmit. Resolution arrives as `:submitted`, `:refused` (zero-effect rejection) or `:lost`. |

Add to §4, after the outcome table (`D:313`):

> **Acceptance is not `ok`.** For `:pass`, `ok` means the command was validated, encoded and
> handed to the host queue API without a synchronous failure; it does not assert irrevocable
> acceptance. Acceptance is proved only by `:submitted` on the facts stream. A browser
> validation error observed after `ok` is deposited as `:refused` with `:post-submit? true`
> and zero GPU effect; an ambiguous dispatch is `:acceptance-unknown`. A producer that has
> not observed `:submitted` or `:lost` for a request treats its effect as unknown and never
> blindly retries (`S:619-622`, deduplication is the payload's). The boundary isolates the
> epoch on `:lost` and rebuilds from retained World/asset sources on the next `:ready`.

### E1.2 — Deposit-failure → observably-gone rule is missing

`D:327-334` permits a bounded evicting ring **or** a finite complete-history generation as the
facts destination "provided it never refuses boundary deposits". A ring never refuses (verified:
`src/cljc/dao/stream/ringbuffer.cljc:112-132` returns only `ok`/`closed`, evicting instead), so it
satisfies the rule by construction. A **finite complete-history log can return `full`** at capacity
(`S:776-778`), so the draft must state the composition discipline that keeps it from refusing, and
the boundary's behavior if a deposit ever fails. `S:466-473` requires a boundary that can no longer
deposit to make itself **observably gone** by closing the host resource it holds — invoking nothing,
retrying nothing. **Add to §4 "Facts deposit stream retention" (`D:334`):**

> A finite complete-history facts generation satisfies "never refuses" only because the composing
> driver seals and rotates it ahead of its declared capacity (v11 §4.2 bounded-at-producer rule);
> the boundary deposits into the current generation and never interrogates retention. If a deposit
> ever returns non-`ok`, the boundary makes itself observably gone: it closes the GPU resources it
> owns, deposits `:closed` if it still can, and invokes nothing above itself (`S:466-473`). A reader
> that observes `:dao.stream/gap` on `:facts` treats device state as indeterminate and rebuilds
> (`D:332-334`); it never assumes a skipped retirement or presentation succeeded.

### E1.3 — Request/epoch/sequence integer representation is ambiguous

`D:80-82` says request is a "strictly increasing positive integer (or `[lo hi]` u32 pair on 53-bit
hosts)". This re-imports the u64 pair ceremony the owner asked to remove, and leaves the monotonicity
authority undefined. Ruling: correlation IDs are **plain safe integers on every host** (2^53−1 is
unreachable at display cadence within an epoch); checked wide arithmetic survives only inside the
boundary's byte accounting and as native u64 on the Rust seam. **Replace `D:80-82`:**

> - `:dao.stream.wgpu/request` — positive integer, strictly increasing per logical stream within an
>   epoch, used to correlate facts and deduplicate retries. It is a plain safe integer (≤ 2^53−1) on
>   every host; the boundary rebuilds on a new epoch before exhaustion. The boundary refuses a request
>   not strictly greater than the last accepted request in the epoch and never wraps or recycles one
>   within an epoch. `:dao.stream.wgpu/epoch` and the `:sequence` watermark follow the same plain-integer
>   rule. Checked unsigned `[lo hi]` u64 pair arithmetic is retained only inside the boundary's
>   byte-total residency accounting (where aggregates can exceed 2^53) and as native u64 on the Rust
>   seam; it does not appear in the portable command vocabulary.

### E1.4 — Seam rule must be stated explicitly

`D:358-378` describes the seams but never states the governing seam discipline. Add one sentence at
the head of §6 (`D:358`) so the boundary is auditable against `HB:582-588`:

> Each seam entry is implementation-private, called only by the `dao.stream.wgpu` boundary that owns
> it; it takes host arguments and returns or deposits plain data; it never invokes application code;
> it classifies host errors into data; what it cannot do it answers as a qualified unsupported outcome
> (`HB:582-588`). Host callbacks (`onSubmittedWorkDone`, `mapAsync`, `popErrorScope`, `device.lost`,
> wgpu-rs completion/loss) only enqueue facts onto `:facts`; no callback reaches portable code.

---

## RULING 2 — Command vocabulary sufficiency: SUFFICIENT after six additions

**Decision: the five declarative kinds (`:resource`, `:program`, `:pass`, `:readback`, `:surface`)
are the right vocabulary and cover UI quads/text/masks, 3D PBR/skinned scenes, post/composite,
compute, offscreen readback and swapchain presentation.** Load/store ops are present (`D:173-175`),
dynamic offsets are present (`D:146,:180`), MSAA resolve is present (`D:174`), viewport/scissor are
present (`D:185-186`), indexed/instanced draw is present (`D:187`), and compute dispatch is present
(`D:193`). Six primitives required by P2–P4 are missing or underspecified; each is added below with
exact text. Mipmap generation, indirect draw/dispatch and multi-planar/external textures are the
load-bearing gaps (P1 shader corpus, P3 video, and game-scale instancing respectively).

### E2.1 — Mipmap generation (P1/P2 textured UI + PBR)

`D:110` declares `:mips` but nothing generates levels > 1; a texture created with `:mips N` and only
level-0 data is incomplete. Add a `:generate-mips` action to `:resource` and a pass-level op.
**Add to §2.1 resource actions (`D:124`):**

> - `:generate-mips` fills levels 1..N−1 of an existing `:texture` from level 0 by a boundary-owned
>   blit/render chain, serialized after prior readers. Requires `:mips` > 1 and a renderable,
>   single-sample, non-compressed format; otherwise `:refused` (`:reason :unsupported`). It is a
>   queue submission with its own `:request` and `:completed` evidence, charged against the texture's
>   existing residency (no new backing).

### E2.2 — Indirect draw / dispatch (game-scale instancing, P2 heterogeneous admission)

The §9 game workload updates 2,000 entities + 100 rigs per frame (`V:526`); GPU-driven indirect
draws avoid per-entity CPU re-encoding. Add optional indirect operands. **Add to the `:draw` map
(`D:187`) and the compute op (`D:193`):**

> `:draw` may carry `:indirect {:resource id :offset n}` in place of `:count`/`:instances`; the
> buffer must have `:indirect` usage and the offset be 4-byte aligned. A compute op may carry
> `:indirect {:resource id :offset n}` in place of `:dispatch`. Indirect buffers are ordinary
> `:resource` buffers with `:indirect` in `:usage`; the boundary validates the usage bit and
> alignment before submit and refuses otherwise. (Add `:indirect` to the buffer usage enum.)

### E2.3 — Multi-planar / external video textures (P3 NV12/P010, `V:360,:541`)

`:kind :import` (`D:130-132`) binds a single opaque lease token, but NV12/P010 are **two planes**
(R8/RG8 or R16Uint) sampled as separate textures, and `texture_external` is a distinct binding type.
The draft's `:bindings` example (`D:146-148`) has no `:external` entry. **Amend §2.1 import and §2.2
program bindings:**

> `:kind :import` accepts `:planes [{:lease token :extent [w h] :format :r8unorm} {:lease token
> :extent [w/2 h/2] :format :rg8unorm}]` for planar video (NV12/P010), each plane bound under a
> distinct logical sub-id `[:id plane-index]`; or a single `:lease` for an opaque external texture.
> A program `:bindings` entry may be `[n :external #{:fragment} {}]` for WGSL `texture_external`,
> and `[n :texture #{:fragment} {:sample :uint :dim :2d}]` for a planar plane. The boundary pins
> every plane lease through all referencing submissions (Ruling 3) and releases each exactly once
> after the completion prefix. The media lowerer (`yang.postgraphics.wgpu.media`) emits only the
> remaining color-conversion steps (`V:360`); plane sampling and range/chroma reconstruction stay
> in WGSL.

### E2.4 — Storage textures / storage-buffer access in `:bind` (compute, P4 `dao.engine`)

`D:180-182` `:bind` shows uniform/texture/sampler but not storage access, which compute ping-pong
(`V:208`) requires. **Add to the `:bind` description (`D:200-202`):**

> A `:bind` buffer entry may carry `:access :read-only | :read-write | :write-only` for storage
> buffers, and a texture entry may be `{:storage {:resource id :mip 0 :layer 0 :access :write-only}}`
> for storage textures. The program's `:bindings` declares the matching `:storage` /
> `:read-only-storage` / `:storage-texture` kind and access; the boundary validates access against
> the declared layout and the resource's usage bits before submit.

### E2.5 — Stencil reference + depth/stencil state (nested stencil UI, §9 workload A)

Workload A is "nested stencil UI with outlined curved text" (`V:536`); the clip planner uses balanced
stencil increment/decrement (`V:340`). The `:state` map (`D:179`) has topology/cull/blend but no
depth/stencil. **Add to `:state`:**

> `:state` may carry `:depth {:compare :less :write? true}` and `:stencil {:front {:compare :always
> :pass-op :increment-clamp :fail-op :keep :depth-fail-op :keep} :back {...} :read-mask 0xff
> :write-mask 0xff}`; a render op may carry `:stencil-reference n`. The boundary validates these
> against the depth/stencil attachment format and refuses stencil ops on a depth-only attachment.

### E2.6 — `:copies` inline shape is referenced but never specified

`D:198-199` says "Optional inline `:copies` (buffer-to-buffer, buffer-to-texture, texture-to-texture)
may precede `:passes`" but gives no shape. **Add after `D:199`:**

> `:copies` is a vector of `{:kind :buffer->buffer :src {:resource id :offset n} :dst {:resource id
> :offset n} :size n}`, `{:kind :buffer->texture :src {:resource id :offset n :layout
> {:bytes-per-row n :rows-per-image n}} :dst {:resource id :mip 0 :layer 0 :origin [x y z] :extent
> [w h d]}}`, or `{:kind :texture->texture :src {...} :dst {...} :extent [w h d]}`. Copies are
> validated for usage, alignment, block constraints and overlap exactly as the merged custodian's
> `transfer!` (`B:custodian.cljc:302-329`) and run before `:passes` in the same atomic submission.

---

## RULING 3 — Boundary-owned residency & retirement: SUPERSEDES custodian, invariants preserved

**Decision: moving residency, pipeline/bind-group caching and in-flight retirement inside the
`dao.stream.wgpu` boundary legitimately supersedes Slice B's external `custodian`, the 7-tuple
`:requirements` and the u64 wire codec — but only if the boundary enforces the exact invariants
below.** The boundary is the device owner, so admission, interning and retirement belong to it
(Test 2; `HB:176-179`). What is **retired** is the *external producer-facing ceremony*: producers no
longer allocate u64 physical IDs, emit `bind-group-layout`/`pipeline-layout`/`view`/`bind-group`
records, or prove 7-tuple requirement intervals. What is **preserved verbatim, relocated inside the
boundary**, is every safety invariant those mechanisms enforced. The interim requirements contract
(`1797363858000`) and the epoch-local `{:bindings}` bijection are **superseded for new work** the
moment the boundary passes parity gates; they remain the governing text for the merged Slice B/C
until then (Ruling 5).

**What replaces custodian admission:** the boundary's `append!` validation + budget predicate,
returning `full`/`invalid-value`/`refused` with **zero GPU effect**. The admission predicate is
preserved exactly (`V:431-434`, `B:ledger.cljc:109-112`):
`prospective(needed) = live + pending-create + quarantined-destroy + reserved + needed; admit iff
prospective ≤ budget`, per applicable budget class.

**What replaces the epoch-monotone allocator:** there is no portable physical-ID allocator anymore —
physical GPU handles are boundary-internal. The boundary interns derived objects (views, samplers,
layouts, pipelines, bind groups) by **canonical descriptor digest** (the structural-key discipline of
`B:custodian.cljc:213-234`) and assigns host handles privately. The epoch-monotone discipline survives
as (a) portable request/sequence monotonicity (E1.3) and (b) the boundary's internal allocation-sequence
for deterministic eviction ordering (`B:ledger.cljc:144-148`). Logical resource IDs are producer-chosen
keywords/strings/vectors (`D:93`), stable within an epoch, never recycled to a different backing while
pinned.

**Where zero-effect refusal lives:** in `append!`, all-or-nothing. The boundary validates the entire
command (structure, references, usage, alignment, bounds, epoch, generation, budget) **before any GPU
allocation or queue effect**, mirroring `request-plan → activate` ordering (`B:custodian.cljc:660-800`)
and the catch-and-return-original-state refusal (`B:custodian.cljc:1359-1367`). Structural failure →
`invalid-value`; transient pressure → `full`; semantic/epoch/budget/feature failure → `:refused` fact,
zero partial allocation.

### E3.1 — Insert a new §5.1 "Boundary invariants" after the §5 table (`D:354`)

> ### 5.1 Invariants the boundary must enforce
>
> These relocate, verbatim in substance, the guarantees of v11 §6.2–6.3 and merged Slice B. They are
> release criteria, not aspirations; gate 3 (§9) tests them.
>
> 1. **Single writer, one queue.** One writer per logical stream (`dao.stream.flow` `:single-writer?`
>    + `dao.lease` fencing epoch checked on every append; `V:291`). V1 uses only queue 0.
> 2. **All-or-nothing admission.** Validate the whole command before any GPU effect; a refused command
>    leaves device state byte-identical (`B:custodian.cljc:1359-1367`). The admission predicate is
>    `prospective(needed) ≤ budget` per class (`V:431-434`).
> 3. **One residency ledger per device.** Account every physical allocation once across all domains
>    and surfaces: static textures, all mip levels, block-rounded dimensions, layers, samples, depth,
>    resolves, history, atlas, buffers, imports, shader modules and compiled pipeline binaries
>    (`V:429`). Views/aliases reference their parent. Checked wide arithmetic on byte totals.
> 4. **Pin-through-completion.** Every resource referenced by an accepted submission is pinned until
>    the `:completed` prefix watermark covers its `:sequence` (`B:custodian.cljc:960-1021`). Replacing
>    (`:put`) a pinned ID allocates fresh backing and retires the old only after its readers complete;
>    `:patch` serializes after prior readers; `:release` removes the name at once but destroys the
>    backing only after all referencing submissions retire (`D:124-135`). **Zero use-after-free.**
> 5. **Child-before-parent teardown.** Destroy all derived views/bind-groups before the parent texture/
>    buffer; debit residency only after parent success and zero remaining children; a failed destroy
>    keeps the charge (`V:438`, `B:custodian.cljc:803-846`).
> 6. **Deterministic eviction.** When over budget, select eligible victims by ascending
>    `[last-used-frame alloc-seq]`, excluding current/pending/suspended/unknown/unretired pins,
>    non-evictable attachments, active imports and atlases (`V:437`, `B:ledger.cljc:115-135`). Eviction
>    never waits on a reader (`S:712-719`).
> 7. **Revision discipline for mutable buffers/textures.** A read names a committed revision; a write
>    reserves the unique consecutive successor; no pending/accepted reader may hold the old revision
>    when it is overwritten; ambiguous acceptance keeps the revision unreadable until resolved or
>    regenerated (`V:425`, `B:custodian.cljc:559-657`). This is the internal replacement for the
>    producer-facing 7-tuple: the boundary derives it from the command's actual accesses, the producer
>    no longer proves it.
> 8. **External lease pinning.** Pin every import lease (and each video plane, E2.3) through all pending
>    and accepted consumers; release exactly once after the completion prefix or proven teardown and all
>    consumer fences; unknown acceptance retains the lease (`V:445`, `B:custodian.cljc:750-753`).
> 9. **Acceptance evidence.** `:submitted` is irrevocable acceptance; `:acceptance-unknown` stops
>    dependent writes and retains pins; `:lost` isolates the epoch; no synthetic completion, no automatic
>    resubmit (`V:418-423`, E1.1).
> 10. **Transient uploads & atlas readers.** Key immutable writes by epoch/usage/layout/size/digest,
>     re-pin on hits, reap unpinned entries after encode+acceptance+retirement once ≥ 4 encodes old;
>     bound the in-flight transient submission count; atlas R→R+1 closes R to new readers and waits for
>     admitted readers through retirement (`V:441-443`, `B:custodian.cljc:1111-1208`).
> 11. **Readback staging.** Allocate staging within the readback budget, hold the charge until copy
>     retirement + delivery/cancellation, then release; timeout cancels delivery only (`V:459`,
>     `B:custodian.cljc:1102-1108`).
> 12. **Determinism.** Same command sequence + same device facts ⇒ same residency/eviction/retirement
>     decisions on every host (the mock is the oracle). No host-specific ordering leaks into portable
>     decisions.

---

## RULING 4 — Same-task swapchain presentation & backpressure: SOUND, with two seam edits

**Decision: the `:surface`/`:present` contract is sound across Chrome WebGPU and native Jolt and does
not leak host callbacks into portable code — because acquisition, encode, submit and present all happen
synchronously inside one `append!` call (`D:203-207`), which the portable terminal driver invokes from
within its own cadence tick / `requestAnimationFrame` callback.** `getCurrentTexture()` is valid only
within the same JS task; the draft honors this by acquiring "synchronously inside `append!` … without
yielding or caching the acquired texture" (`D:205-207`). The portable code never sees a callback: it
calls `append!` (a question about now, `S:171-176`) and later observes `:presented` on `:facts` via its
own cursor. The host-specific `requestAnimationFrame` cadence lives in the driver/host, not in the
stream vocabulary — exactly the OD-5 inheritance rule (`S:899-988`). Two seams are implied but unstated:

### E4.1 — State the same-task invariant and the driver's obligation

**Add to §2.1 pass presentation (`D:207`):**

> **Same-task present invariant.** When `:present? true`, the boundary acquires the swapchain texture,
> encodes, submits and presents within the single synchronous `append!` call — it never yields, awaits,
> caches the acquired view, or crosses a task boundary between acquisition and present. The portable
> terminal driver is therefore obliged to call `append!` for a presenting `:pass` from within the host
> frame callback (`requestAnimationFrame` on browser, the native frame loop on Jolt). A presenting
> `:pass` appended outside a live frame callback is refused (`:reason :outdated`) with zero effect; the
> driver retries on the next cadence tick. This keeps `getCurrentTexture()`/`get_current_texture()`
> validity a boundary-local fact and never exposes a host callback to portable code.

### E4.2 — Backpressure and outdated-surface recovery

The draft's `full` covers credit/budget backpressure (`D:310`) but not the swapchain-credit case
(a surface may have at most a bounded number of unconsumed presented frames). **Add to §4 `full` row
and §2.2 `:presented`:**

> `full` also applies when the target surface's presentation credits are exhausted (bounded in-flight
> presented frames, `B:custodian.cljc:740`); nothing is executed and the driver retains the exact
> command for the next tick (`D:390-391`). A `:presented` with `:result :outdated` fences that surface
> generation; the boundary marks the surface unconfigured and the driver issues a fresh `:surface
> :configure` with a strictly greater `:generation` and replans (`V:403`, `B:custodian.cljc:1010-1011`,
> `:1054-1055`). Late passes targeting an older generation are refused cleanly (`D:241-242`). Post-submit
> presentation failure cannot undo queue acceptance (`V:403`); it is reported separately as `:presented
> :failed` and frees only the presentation slot, never the GPU pins.

---

## RULING 5 — Cutover & retirement plan for v11 P2/P3

**Decision: adopt `dao.stream.wgpu` as v11 Layer 3. Do NOT revert Slice B/C on master. Retire Slice B
by deprecation-until-parity, re-target Slice C's composer output, and re-scope Wave D onto the new
boundary.** The exact amendments, disposition, re-targeting scope and gate mapping follow.

### 5a. Exact amendments to `docs/design/dao.postgraphics.v11.md`

**A5.1 — §6 head (`V:366-370`).** Replace the Layer-3 framing paragraph (`V:368`) with:

> `dao.stream.wgpu` (`docs/design/dao.stream.wgpu.md`) defines the declarative command and fact
> vocabulary as a `dao.stream` boundary. The compiler emits logical `dao.stream.wgpu` commands; the
> boundary owns interning, residency, admission, retirement and same-task presentation internally
> (§5.1 of that spec). The runtime accepts any conforming producer, including independent compute. A
> terminal needs only the `dao.stream.wgpu` command vocabulary, negotiated capabilities and trusted
> module bytes. It never loads visual definitions or interprets cameras, UI, scenes or shader origin.
> NWGP v1 (`dao.nao.wgpu.schema`) and the external `dao.nao.wgpu.custodian` are superseded; their
> safety invariants are preserved inside the boundary (ruling 1797535037000, Ruling 3).

**A5.2 — §6.1 (`V:372-407`).** Mark the positional-binary subsection superseded. Prepend to `V:376`:

> **Superseded by `dao.stream.wgpu` §2 (ruling 1797535037000).** The interned-descriptor-table /
> flat-positional-vector wire format, the u64 `[lo hi]` physical-ID ceremony and the producer-facing
> 7-tuple `:requirements` below are retired for new work once the boundary passes parity gates. The
> canonicalization, pipeline-identity, trusted-module and same-task-present disciplines they encode
> are preserved inside the boundary (`dao.stream.wgpu` §5.1). Retain this subsection as the historical
> NWGP v1 contract until Slice B retirement (5b).

**A5.3 — §6.2 (`V:409-425`) and §6.3 (`V:427-445`).** Prepend to each:

> **Relocated, not deleted (ruling 1797535037000, Ruling 3).** The single-writer evidence transitions
> (§6.2) and the budget/eviction/claims rules (§6.3) are preserved verbatim in substance as
> `dao.stream.wgpu` §5.1 boundary invariants. The external pure reducer `dao.nao.wgpu.custodian/step`
> is retired; the boundary enforces the same transitions internally. The admission predicate,
> pin-through-completion, child-before-parent teardown, revision discipline and lease pinning are
> unchanged.

**A5.4 — §6.4 native boundary (`V:451,:453,:455`).** Replace the 18-symbol list and u64/header text:

> The native seam (`native/jolt-wgpu`) shrinks to the minimal surface `abi_version`, `last_error`,
> `open`, `close`, `attach_surface`, `detach_surface`, `submit_batch(ptr, len)`, `poll_facts(out_ptr,
> out_cap)` (`dao.stream.wgpu` §6). Object-graph interning and residency live inside the Rust seam.
> Portable correlation IDs are plain safe integers; checked u64 accounting is native inside the seam.
> The 40-byte NWGP positional header is retired with Slice B.

**A5.5 — §9 gates that cite NWGP v1 / custodian / requirements.** The per-runtime admission rows this
seat amended 2026-12-16 (`V:516,:525,:526`, ruling `1797365100000`, owner-ratified §7.1) are
**PRESERVED UNCHANGED** — they measure Layer-1 semantic admission pacing, which is independent of the
Layer-3 wire format. Only the Layer-3-specific gates are re-pointed:

- **Cache and custody (`V:532`):** replace "mock traces port `wgpu_renderer_test.cljc` … through the
  custodian" with "mock traces through `dao.stream.wgpu.mock` exercising §5.1 invariants 3–11". The
  falsifiers (omitted residency, double charge, premature debit, stolen reservation, lost pins,
  duplicate resume) are unchanged.
- **Atlas and transients (`V:533`):** re-point "same reducer traces" to `dao.stream.wgpu.mock`;
  falsifiers unchanged.
- **Native boundary (`V:534`):** replace the NWGP golden-vector / u64-carry / decoder-disagreement
  falsifiers with the minimal-ABI seam tests (`submit_batch`/`poll_facts`, loss/prefix saturation,
  present-failure-after-acceptance, stale epoch/generation). The independent-Rust-reader requirement
  survives as a `submit_batch` round-trip test.
- **W2 encode (`V:537`):** **retire** the NWGP flat-packing-vs-baseline comparison; there is no
  positional wire to encode. Replace with a `dao.stream.wgpu` command-emission benchmark (composer →
  command maps) under the same dual-bound discipline if a packing perf gate is still wanted; otherwise
  drop W2 and record the retirement. **OPEN-QUESTION OQ-5a** below.
- **Three workloads (`V:536`), Composition (`V:531`), Geometry (`V:530`), Semantic purity (`V:520`),
  Compiler boundaries (`V:521`), Static stages (`V:522`), Cadence (`V:523`), Sparse/Game admission
  (`V:525-526`), Model binding (`V:527`), Physics (`V:528`), Streams/observation (`V:529`), Peer honesty
  (`V:535`), Flow/endurance (`V:538`), Retirement audit (`V:539`):** unchanged in substance; the
  "Terminal portability" gate (`V:524`) now replays `dao.stream.wgpu` commands on browser/native/headless.

**A5.6 — §7 transplant ledger (`V:490-491`).** Update the two Slice-B rows:

> | Extract then relocate | P `wgpu_renderer.cljc`, `mock_wgpu.cljc` | Transplant encode/admission, event,
> drain, delayed-fact and retirement cases into `dao.stream.wgpu.mock` + boundary §5.1 tests. The
> merged `dao.nao.wgpu.{custodian,mock}` suites migrate their behavioral coverage, then retire (5b). |
> | Superseded | `dao.nao.wgpu.{stream,schema,codec,headless,remote}` | Replaced by `dao.stream.wgpu`
> (§2–§6) + `dao.stream.wgpu.{mock,web}` + `dao.stream.remote` bridging. Keep schema independent of
> graphics. |

### 5b. Slice B disposition: DEPRECATE-UNTIL-PARITY, then retire (not immediate)

**Ruling: do not retire Slice B immediately.** It is merged, green on four runtimes (Jolt-parity 8/8
closed 2026-12-18, tracker:64), and is the only proven custody implementation until the boundary
exists. Immediate retirement would leave P2 with no admission oracle. Sequence:

1. **Now (ratification):** mark `dao.nao.wgpu.{word,schema,ledger,custodian,mock}` **deprecated** in
   their ns docstrings + a `docs/design/dao.nao.wgpu.md` status banner pointing to `dao.stream.wgpu`.
   No behavior change; Slice B/C stay on master (hold brief `1797534711960:28-29`). The ratified
   interim contracts (`1797363858000`, `1797365100000`) remain governing for merged B/C until parity.
2. **P2:** implement `dao.stream.wgpu` boundary + `dao.stream.wgpu.mock`. **Migrate** the behavioral
   coverage of `test/dao/nao/wgpu/custodian_test.cljc` (19 tests) and `schema_test.cljc` (7 tests) into
   `dao.stream.wgpu.mock` tests asserting §5.1 invariants 2–11 (admission zero-effect, pin-through-
   completion, child-before-parent, eviction determinism, revision discipline, lease pinning,
   acceptance-unknown, readback staging). The *wire-codec* tests (positional framing, u64 carry/borrow,
   golden packets A–F) **die with the wire** — they test a format that no longer exists; their
   *checked-arithmetic* cases survive as `dao.nao.wgpu.word` unit tests (the helper is retained inside
   the boundary, E1.3). `dependency_test.clj` (Layer-3 zero-dependency audit) **survives unchanged**,
   re-pointed at `dao.stream.wgpu`.
3. **Parity gate:** Slice B retires only when `dao.stream.wgpu.mock` passes every migrated custody
   invariant **and** the re-targeted composer (5c) drives the three §9 workloads through the boundary
   to the same 2/255 SDR tolerance. Record in the tracker.
4. **After parity + owner ratification:** delete `dao.nao.wgpu.{schema,custodian,mock}` and the
   positional codec; **retain `dao.nao.wgpu.word`** (checked unsigned-pair arithmetic) as a portable
   helper used by the boundary's byte accounting, and retain `dao.nao.wgpu.ledger`'s pure
   texture-bytes/pipeline-bytes/reclamation functions relocated under the boundary (they are
   graphics-agnostic and already proven). Net: the *ceremony* dies; the *arithmetic and residency
   math* survive relocated.

### 5c. Slice C composer re-targeting scope

**What survives unchanged** (the composer's cadence/selection/barrier core, `C:composer.cljc:225-467`):
- Closed-plan discipline: one immutable selection record per attempt, freeze cursor positions, seal
  per-producer fragments, join by full plan identity (`C:composer.cljc:278-379`; `V:348-364`).
- `:bindings`/symbol resolution **as a concept** — the composer still resolves symbolic resources and
  attributes aliases; what changes is that symbols now map to **logical `dao.stream.wgpu` IDs**
  (keywords/strings/vectors, `D:93`) instead of epoch-local u64 physical IDs.
- The CPU oracle and all Layer-2 algorithms (path flattening/stroking, typography/MSDF, packing,
  scene/UI/media lowering) — `V:405-409` preserved untouched.
- Hazard validation in authored order (read-before-write, alias, simultaneous-use, attachment
  load/store) (`C:composer.cljc:355-372`) — still emitted, now as `dao.stream.wgpu` pass structure.

**What changes shape** (`C:composer.cljc:51-222`, the `link`/`define-object`/`requirements` half):
- `define-object` no longer allocates u64 physical IDs (`word/add last-id`) or builds NWGP positional
  records; it emits `:dao.stream.wgpu/resource` and `:program` command maps with logical IDs and
  inline `:bindings`/`:vertex` signatures (`D:88-150`).
- `requirements` (the 7-tuple proof, `C:composer.cljc:163-174`) is **removed from the producer**: the
  boundary derives revision/access discipline internally from actual command accesses (Ruling 3,
  invariant 7). The composer still validates hazards at composition time but no longer emits
  `:requirements` tuples for an external custodian to re-prove.
- `link` emits a `:dao.stream.wgpu/pass` command (one atomic submission, `D:164-195`) instead of an
  NWGP `{:definitions :passes :commands :blobs}` batch; `:copies` inline (E2.6); `:present?` +
  `:surface {:slot :generation}` for presentation.
- The `:plan`/`:batch` custodian entry (`B:custodian.cljc:1272-1276`) is replaced by
  `dao.stream/append!` on the WGPU handle; the composer's `admit` (`C:composer.cljc:382-395`) calls
  `append!` and retains the exact command on `full` (`D:390-391`).
- The cadence reducer (`transition`/`turn`, `C:composer.cljc:398-467`) is **unchanged** except that
  its `:closed-plan` output is now a `dao.stream.wgpu` command and its `:outcome` correlation joins on
  `:request`/`:attempt` from `:presented` facts instead of NWGP `presentation-outcome`.

### 5d. Updated Wave D scope + verification gates

**Wave D is re-scoped off NWGP v1 onto `dao.stream.wgpu`** (hold brief `1797534711960:27`, tracker:68).
Do **not** build `dao.nao.wgpu.web`. New scope, in dependency order:

1. **`dao.stream.wgpu.mock`** (portable, CLJ/CLJS/CLJD/Jolt): the deterministic boundary oracle +
   fault injection (`:outdated`, `:lost`, `:full`, `:transport-error`, `:acceptance-unknown`).
   Gates: §9.1 dao.stream conformance (surface/envelope/outcome-set/idempotent-close), §9.2
   non-blocking discipline, §9.3 resource-safety/budget (E3.1 invariants 2–11), §9.4 multi-observer
   facts. **Maps to tracker rows 11 (cache/custody) and 19 (cross-runtime traces)** — the Jolt leg
   already closed for B/C (tracker:64) re-runs against the mock; the Chrome leg is new.
2. **`dao.stream.wgpu.web`** (browser seam, ~300–400 LOC, `D:360-364`): direct `navigator.gpu`,
   same-task present (E4.1), error-scope acceptance evidence (E1.1). Gate: §9.5 cross-host visual
   parity, browser leg. **Maps to tracker row 25's browser-executor successor** and the "Terminal
   portability" gate (`V:524`).
3. **Portable `dao.postgraphics.wgpu` terminal** (`D:382-396`): the stepped `.cljc` driver composing
   cadence + `yang.postgraphics.wgpu` lowering + facts observers. Gate: §9.4 exact
   `:attempt → :dao.terminal/presented-geometry` correlation; "Streams and observation" (`V:529`).
4. **P2 visual spot-check demo** (`demo:p2-chrome` / `demo:p2-headless`): the three §9 workloads
   (nested stencil UI + curved outlined text; skinned glTF PBR; YUV media + 3D + UI) through the
   portable terminal to 2/255 SDR. Gate: §9.5 + "Three workloads" (`V:536`). **This is the P2 exit
   sign-off artifact** (status snapshot §4 step 4).
5. **Native Rust seam (`native/jolt-wgpu`) moves to P3** (per `D:425-426`), not Wave D/P2. Wave D is
   browser-first; the minimal-ABI native seam + its §9 "Native boundary" gate land in P3.

**Gate-tracker mapping (draft §9 → existing rows):**
- §9.1 conformance → new row (dao.stream surface/envelope/outcome/close on 4 runtimes via mock).
- §9.2 non-blocking → new row (no append!/close! awaits a promise/parks/invokes a callback).
- §9.3 resource safety/budget → **row 11** (cache/custody) + **row 13** (atlas/transients), re-pointed.
- §9.4 multi-observer facts → **row 19** (cross-runtime traces) + "Streams and observation".
- §9.5 cross-host visual parity → **row 25 successor** (browser executor) + "Three workloads" +
  "Terminal portability"; Jolt leg deferred to P3 native seam.
- The per-runtime admission rows **5/6/7/8** (Jolt-bound, `1797365100000`) and **row 24** (P2-Pre)
  are **unchanged** — they are Layer-1 pacing gates, orthogonal to the Layer-3 cutover. Row 28
  (symbolic lowering + bijection) is **superseded** by 5c: the composer resolves symbols to logical
  IDs and the boundary derives revision discipline; close row 28 with a pointer to this ruling and
  open a new row for the re-targeted composer parity gate.

---

## Closing table — one row per ruling

| Ruling | Decision | OPEN-QUESTIONS the owner must answer before ratification |
|---|---|---|
| **1 — dao.stream & host-boundary conformance** | RULING: CONFORMS-WITH-EDITS (E1.1 browser acceptance evidence; E1.2 deposit-failure observably-gone; E1.3 plain-integer correlation IDs; E1.4 seam rule). Shape is the ratified datagram pattern; Test 2 satisfied. | **OQ-1:** Confirm browser `:submitted` is deposited from error-scope observation (late) rather than at `queue.submit` call time — this is the honest WebGPU semantics and matches Slice B's acceptance gate. |
| **2 — Command vocabulary sufficiency** | RULING: SUFFICIENT-AFTER-ADDITIONS (E2.1 mipmap gen; E2.2 indirect draw/dispatch; E2.3 multi-planar/external video; E2.4 storage access; E2.5 depth/stencil state; E2.6 `:copies` shape). Five kinds cover P2–P4. | **OQ-2:** Is GPU-driven indirect draw in P2 scope, or deferred to P4 (it is an optimization, not required for the §9 game workload which can CPU-encode)? Recommend: add the vocabulary now, gate the workload on CPU-encode, defer indirect *usage* to P4. |
| **3 — Boundary residency & retirement** | RULING: SUPERSEDES-CUSTODIAN-INVARIANTS-PRESERVED (E3.1 §5.1, invariants 1–12). Admission predicate, pin-through-completion, child-before-parent, deterministic eviction, revision discipline, lease pinning all relocated inside the boundary; producer ceremony retired. | **OQ-3:** Confirm the boundary may evict *logical* resources under budget pressure (not just derived caches) — v11 §6.3 permits evicting live allocations; the draft's `:release`/`:put` semantics must say whether a producer's named resource can be evicted and rebuilt, or is pinned for its lifetime. Recommend: named resources are evictable-with-rebuild from retained World/assets, matching v11. |
| **4 — Same-task present & backpressure** | RULING: SOUND-WITH-EDITS (E4.1 same-task invariant + driver obligation; E4.2 swapchain-credit `full` + outdated recovery). No host callback leaks into portable code; acquisition→present is one synchronous `append!`. | **OQ-4:** Confirm the terminal driver, not the stream, owns the `requestAnimationFrame`/native-frame cadence and is obliged to append presenting passes inside it (OD-5 inheritance). This is the only place host frame timing enters, and it stays above the boundary. |
| **5 — Cutover & retirement (v11 P2/P3)** | RULING: ADOPT-DAO.STREAM.WGPU; DEPRECATE-B-UNTIL-PARITY; RE-TARGET-C-COMPOSER; RE-SCOPE-WAVE-D (A5.1–A5.6 v11 edits; 5b sequence; 5c scope; 5d gates). Per-runtime admission rows 5/6/7/8/24 preserved unchanged; row 28 superseded. | **OQ-5a:** Retire the W2 encode gate (`V:537`) outright with the positional wire, or replace it with a `dao.stream.wgpu` command-emission dual-bound benchmark? Recommend retire (no wire to encode). **OQ-5b:** Ratify the Slice B retirement sequence (deprecate → migrate custody suites to mock → parity gate → delete schema/custodian/mock, retain word+ledger math) and the Flutter Android GPU retirement disposition still pending at P3 sign-off (`V:498,:509`). **OQ-5c:** Confirm Wave D is browser-first with the native Rust seam deferred to P3 (`D:425-426`). |

**Bottom line:** RATIFY-WITH-EDITS. The owner's simplification is architecturally sound and strictly
reduces producer ceremony while preserving every v11 safety guarantee inside the boundary. Apply
E1.1–E1.4, E2.1–E2.6, E3.1, E4.1–E4.2 and A5.1–A5.6; answer OQ-1…OQ-5c; then lift the Wave D hold per
`1797534711960` §4 (findings reconciled → owner ratification → tracker updated with the ratified
Layer-3 contract + Slice B/C cutover tasks + new Wave-D acceptance criteria).