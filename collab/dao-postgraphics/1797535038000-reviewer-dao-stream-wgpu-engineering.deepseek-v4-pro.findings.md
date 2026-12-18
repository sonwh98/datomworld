Completed-GMT: 2026-12-17 19:22:13 GMT
Completed-Local: 2026-12-18 02:22:13 +07 (Indochina Time)
Coding-Agent: deepseek-v4-pro (ZCode subagent)
Session-ID: 1797535038000-reviewer-dao-stream-wgpu-engineering

VERDICT: FEASIBLE-WITH-CHANGES

Scope: engineering-feasibility review of `docs/design/dao.stream.wgpu.md`
(draft) against `docs/design/dao.stream.md`,
`docs/design/dao.stream.host-boundary.md` (Test 2), and the merged codebase
(`src/cljc/dao/nao/wgpu/*`, `src/cljc/yang/postgraphics/wgpu/composer.cljc`,
`src/cljc/dao/postgraphics/terminal.cljc`, `src/cljc/dao/stream/*`,
`native/jolt-wgpu/*`, `docs/design/dao.nao.wgpu.md`). Read-only; the only write
is this file. The direction ("is dao.stream the right direction") is not in
scope; only executability against the owner's decision is reviewed. The
architect review is not consulted; this is independent.

The draft is a sound simplification and nothing in it is architecturally
impossible. It is not buildable as written: the five command kinds cannot carry
two of the three §9 workloads, the append!/facts algebra has a browser async
validation hole, the residency/retirement invariants that the merged Slice B
already encodes have no stated replacement, and §5/§7 cite machinery that does
not exist in the tree. Findings below are ordered P0→P3, each with file:line,
a concrete failure scenario, and a concrete fix.

Note on the brief's perf figure: "Sparse 2.797→1.35 ms won by CUTTING
crossings" could not be located in `bench/postgraphics/results/*` or the design
docs; treated as untrusted (delegate summary). The verified, load-bearing
number is `bench/postgraphics/results/w2-packing-jolt.log:4-10`: flat packing
p95 ≈ 1.21–1.28 ms vs the baseline `binary/encode-commands` p95 ≈ 48–52 ms for
1,000 draws — i.e. the encode-side is cheap once packing is flat; what remains
on Jolt is FFI crossing and GPU wait, which is exactly what the draft must pin
and does not.

---

## Findings

### P0

**P0-1 — Residency/retirement invariants are retired with no stated replacement and no parity gate.**
- `docs/design/dao.stream.wgpu.md:344-354` (table assigns "Memory budget & retirement pinning" to the boundary but states only "Tracks allocated bytes against `:budgets`, pins resources referenced by in-flight submissions until `:completed`, and frees released/evicted objects safely"); `:8` ("superseded … retired once the new stream boundary passes parity gates") vs `:428-447` (§9 defines five gates, none of which is a residency/retirement parity gate).
- What exists today and silently disappears if Slice B retires first:
  - Zero-effect refusal before partial allocation: `src/cljc/dao/nao/wgpu/ledger.cljc:138-149` (`reserve` checks `fits?` and throws `:capacity` before mutating; `:174-187` quarantine/destroyed phase transitions).
  - Budget accounting with distinct phases: `ledger.cljc:109-112` (`fits?` sums `reserved + pending-create + live + quarantined-destroy`); `ledger.cljc:100-106` (`summary` buckets).
  - Deterministic eviction victim selection: `ledger.cljc:121-135` (`reclamation` sorts by `[last-used-frame alloc-seq]`).
  - Checked u64 pair arithmetic: `src/cljc/dao/nao/wgpu/word.cljc:50-78` (add/sub/mul with carry/borrow and overflow refusal; `from-number` caps at 2^53-1 at `:44-47`).
  - Child-before-parent teardown: `src/cljc/dao/nao/wgpu/custodian.cljc:749` ("Destroy children before parent"); 7-tuple requirement intervals `custodian.cljc:621`.
- Failure scenario: Wave D is built against the draft's §5 "boundary pins/frees safely" prose; the boundary is implemented with a simple refcount/GC and no eviction/quarantine phases. The §9 gate 3 ("Resource safety & budget enforcement") passes at the surface level, Slice B is deleted under the §8 "passes parity gates" clause, and the two correctness classes the A/C review cycles previously caught (eviction double-charge, premature debit, destroy-before-reader-retire, u64 overflow) have no test and no spec. That is the exact "silent loss of coverage" the owner is asking about.
- Fix: (a) add to the draft §5 an explicit normative list — zero-effect refusal (`prospective <= budget` before any allocation), the four residency phases, deterministic victim ordering, quarantine-on-ambiguous-destroy, and child-views-before-parent teardown; (b) add a §9 gate "Residency/retirement parity" that requires porting `custodian_test.cljc` + `schema_test.cljc` budget/eviction/destroy-order/u64 cases onto `dao.stream.wgpu.mock` before Slice B deletion; (c) state that §8's "retired once parity gates pass" includes this gate by name.

### P1

**P1-1 — Stencil is absent from the pass vocabulary; workload A is inexpressible.**
- `docs/design/dao.stream.wgpu.md:170-194` (the `:pass` `:depth` map has only `:target/:load/:clear/:store`; `:ops` `:state` has only `:topology/:cull/:blend`; no stencil compare/ops/reference anywhere).
- `docs/design/dao.postgraphics.v11.md:340` (§5.1.4 "balanced stencil increment/decrement with color and depth writes disabled during clip changes"); §9 workload A "nested stencil UI with outlined curved text" (`dao.postgraphics.v11.md:536`).
- The existing wire already carries it: `src/cljc/dao/nao/wgpu/schema.cljc:44-46` (`:stencil-op` incl. `:increment-clamp/:decrement-clamp`), `:83-88` (`depth`/`face` with compare + 3 stencil ops + clearStencil), `:130` (`:set-stencil-reference` op 74).
- Failure: the re-targeted composer cannot emit workload A's nested clips; the frame must be refused or silently flattened, so §9 gate 5 (three-workload 2/255 parity) cannot be reached as drafted.
- Fix: extend `:depth` with `:stencil {:compare … :front […] :back […] :read-mask :write-mask}` and add `:stencil-reference` to the `:ops` `:state`/draw map.

**P1-2 — Binding vocabulary omits storage, storage-texture, and externalTexture; workloads B and C are inexpressible.**
- `docs/design/dao.stream.wgpu.md:146-148` (program `:bindings` only shows `:uniform/:texture/:sampler`); `:180-182` (`:bind` only buffer/texture/sampler).
- `src/cljc/dao/nao/wgpu/schema.cljc:32` (binding enum already includes `:storage :read-only-storage :storage-texture :externalTexture`), `:95` and `:100` (binding-layout and resource variants cover them).
- `docs/design/dao.postgraphics.v11.md:405` (externalTexture entries for WGSL `texture_external` required); `:360` (media lowers NV12/P010); §3.2.1 compute ping-pong (`:206-210`) requires storage buffers.
- Failure: (a) the YUV media workload (C) has no `texture_external` binding, so an imported video frame cannot be sampled; (b) the compute/physics workload has no `:storage` binding, so dispatch with a writable buffer cannot be declared. Both workloads fail admission at the composer→command boundary with no representation, not a policy refusal.
- Fix: extend `:bindings` and `:bind` to `:storage`/`:read-only-storage` (with `:access`), `:storage-texture` (`:access :format :dimension`), `:externalTexture`; specify the exact per-kind fields the schema already pins.

**P1-3 — `append!` outcome table contradicts the browser's asynchronous validation model.**
- `docs/design/dao.stream.wgpu.md:309` (`:ok` for `:pass` = "validated structurally and accepted … encoded and submitted") and `:259` (`:refused` = "Pre-submit rejection (validation …)").
- WebGPU `queue.submit` does not validate synchronously; pipeline/shader/scope validation errors arrive asynchronously via error scope / `uncapturederror`. `docs/design/dao.nao.wgpu.md:284` ("Post-submit errors and readback data arrive via poll") and `:126` ("Naga on native and WebGPU validation on browser") confirm the merged contract already distinguishes sync acceptance from async validation.
- Failure: a `:pass` referencing a pipeline with a bad binding returns `:dao.stream/ok` (submit didn't throw), the GPU executes nothing, the `:completed` watermark still advances, and the failure surfaces only as a generic `:diagnostic` ("non-fatal", `:260`). The presentation driver then joins `:presented` against a frame that silently never rendered, with no fact to correlate.
- Fix: add an async fact (e.g. `:dao.stream.wgpu/validation-failed`) correlated by `:request`/`:sequence`, distinct from pre-submit `:refused`; or redefine `:refused` to admit post-submit delivery with a `:sequence` field and state that `:ok` on `:pass` implies queue acceptance only, never validation.

**P1-4 — No per-frame coalescing rule; Jolt FFI crossing count is left to the implementer and risks growing from 1 to 1+N.**
- `docs/design/dao.stream.wgpu.md:390-391` ("calls `append!` … for each pending command") + five distinct stream element kinds (`:resource/:program/:pass/:readback/:surface`, `:46-64`).
- The merged contract already pins one crossing per submission: `docs/design/dao.nao.wgpu.md:9` ("one copied command packet"), `:282` ("Match function to sole control or complete submission … No … per-draw crossings"), `:162` ("Stage writes inside that submit").
- Failure: a warm frame that updates transient uniforms + submits a pass emits N `:resource :patch` elements + 1 `:pass` element. If the native seam issues one `submit_batch` per appended element (the draft never says it coalesces), per-frame crossings become 1+N instead of v11's single `execute_batch`; on Jolt that is the known cost center. Also, transient uploads can no longer be staged inside the pass submission (v11 `:write-buffer` inline, `dao.nao.wgpu.md:162`), because the draft only allows inline `:copies`, not inline data writes.
- Fix: add a normative rule that the terminal driver appends exactly one frame submission per tick (a vector of commands as a single stream element) or that the boundary coalesces consecutive `append!`s into one `submit_batch` crossing, and that transient writes are staged inline in the same submission. Pin "one crossing per frame" as a §9 gate for Jolt.

**P1-5 — Fact-ordering and single-writer on the facts stream are unspecified.**
- `docs/design/dao.stream.wgpu.md:244-262` (facts deposited onto a host-composed facts stream) names no single-writer/ordering rule, yet `:31-34` lists multiple concurrent async deposit sources (ready, submitted, presented, completed, readback-ready, lost).
- `docs/design/dao.postgraphics.v11.md:291` ("One host event collector serializes facts") and §4.2 `:local/wgpu-facts` reliability rules are the merged norm.
- Failure: on Jolt, `poll_facts` returns `:completed` (onSubmittedWorkDone) and `:presented` (present return) in host order that can differ run-to-run; two observers with independent cursors on `:facts` then see divergent `:attempt → :presented-geometry` joins, violating §9 gate 4's "exact correlation". Cross-host fact ORDERING diverges even when the command encoding is byte-identical.
- Fix: state that `:facts` is single-writer (the boundary adapter is the sole depositor) and that deposit order is defined (facts ordered by `:sequence` for submitted/completed/presented; `:lost`/`:closed` terminal). Gate §9 on a mock that replays a fixed fact sequence identically on all four runtimes.

### P2

**P2-1 — §5/§7.4 cite machinery that does not exist or is not wired to the new fact vocabulary.**
- `docs/design/dao.stream.wgpu.md:353-354` ("Single-writer enforcement … `dao.stream.flow` (`:single-writer?`) + `dao.lease`"): `src/cljc/dao/stream/flow.cljc` contains no `:single-writer?` symbol (grep empty); it is a v11 P4 extension (`docs/design/dao.postgraphics.v11.md:291`), not yet present.
- `docs/design/dao.stream.wgpu.md:395-396` ("`dao.postgraphics.terminal` observes `:presented`, joins by `:attempt`, publishes `:dao.terminal/presented-geometry`"): `src/cljc/dao/postgraphics/terminal.cljc:224-231` dispatches on v10 fact names (`:wgpu/frame-presented`, `:wgpu/device-lost`, `:wgpu/ready`, `:surface/tick`) and `:144-157`/`:160-199` correlate by `:submission-id` + `:req-id`, not `:attempt`; there is no `:presented` → `:presented-geometry` join in the new fact vocabulary.
- Failure: Wave D assumes single-writer enforcement is available and that `terminal` already consumes the new facts; both are false, so the "portable terminal driver" §7 describes is greenfield work mislabeled as reuse.
- Fix: mark `:single-writer?` as a P4 dependency (and gate the browser terminal's single-writer claim on it), and add a §7.4 step to re-target `terminal.cljc`'s `handle-event!` to the `:dao.stream.wgpu/*` fact names or add an adapter, with the `:attempt` join stated explicitly.

**P2-2 — Native seam (8-symbol ABI) is incomplete for the five command kinds.**
- `docs/design/dao.stream.wgpu.md:367-370` lists `abi_version, last_error, open, close, attach_surface, detach_surface, submit_batch, poll_facts`, and `:365` says it "shrinks from 18 imperative symbols".
- The built crate exports 22 symbols (`native/jolt-wgpu/exports.darwin`: `create_buffer/create_texture/create_pipeline/…/submit_frame/write_*/…`), the r4/v10 layout-2 ABI (`src/jolt/dao/postgraphics/wgpu.jolt:1-16`); `docs/design/dao.nao.wgpu.md:275` names `execute_batch(U64 ctx, U64 id, In ptr, U32 len)`.
- Failure: the 8-symbol list has no `configure`/`resize`, no `readback`, and no `capabilities`/`epoch` path, yet §2.1.5 (`:surface :configure`) and §2.1.4 (`:readback`) are first-class commands and §2.2 `:ready` must carry `:limits/:features/:budget-bytes`. Those must ride in-band in `submit_batch` bytes or be smuggled through `poll_facts`, and the draft does not say which; an implementer will invent a divergent ABI.
- Fix: specify that `submit_batch` carries a batch-type discriminator covering configure/readback/resource/program/pass, that `open`+`poll_facts` deliver `:ready` (limits/features/budget), and state the total symbol count including a `readback` path (or its in-band batch form). Correct "18" to the actual current surface (22 exported in layout-2) to avoid the premise error.

**P2-3 — Map-keyed command fields risk runtime-divergent encode/ordering.**
- `docs/design/dao.stream.wgpu.md:180-183` (`:bind` is a map `{0 … 1 … 2 …}`), `:183` (`:vertices` map), `:178` (`:entry` map `{:vertex … :fragment …}`).
- `docs/design/dao.postgraphics.v11.md:74` (normalize/reject duplicate keys; canonical hashing) and the four-runtime byte-identical requirement (`:9`) apply to the command stream.
- Failure: if the boundary folds `:bind`/`:vertices` by map iteration, JVM hash-map order vs JS object key order vs Chez association order diverge, so the same composer output encodes to different bytes on different runtimes — breaking §9 gate 5's byte-parity premise and any content-hash over the command.
- Fix: specify that `:bind`/`:vertices`/`:colors` are semantically order-insensitive and are iterated by ascending numeric key, or change them to ordered vectors (as `:bindings` already is, `:146`).

**P2-4 — Draft factual premise errors.**
- `docs/design/dao.stream.wgpu.md:40-41` says "~580-line external state machine (`dao.nao.wgpu.custodian`)"; the file is 1,367 lines. `:39` says "55-opcode wire format"; `src/cljc/dao/nao/wgpu/schema.cljc` defines 59 record kinds.
- Not a correctness issue in itself, but the load-bearing claim "the custodian is ~580 lines of ceremony" is the draft's own justification for the rewrite; an implementer sizing the replacement against 580 lines will under-scope it by ~2.4×.
- Fix: correct the counts; the retirement-justification argument should cite the 7-tuple + child-before-parent + u64-pair machinery (accurate) rather than a line count.

### P3

**P3-1 — `:request` monotonicity and non-wrap are unstated.**
- `docs/design/dao.stream.wgpu.md:80-82` ("strictly increasing positive integer (or `[lo hi]` u32 pair on 53-bit hosts)") but no boundary enforcement of monotonicity, no wrap/rebuild policy. The merged word arithmetic (`src/cljc/dao/nao/wgpu/word.cljc:44-78`) and v11 §6.2 ("Never wrap IDs within an epoch", `dao.postgraphics.v11.md:415`) are the existing norm.
- Failure: a producer that reuses a `:request` (or the boundary that accepts a non-increasing one) breaks `:submitted`/`:readback-ready` correlation and dedup; on a 53-bit host using the `[lo hi]` pair, unchecked addition can silently wrap.
- Fix: state the boundary refuses non-increasing `:request` within an epoch, and that `[lo hi]` requests use checked carry arithmetic with rebuild-before-exhaustion.

**P3-2 — Readback stride/alignment and staging usage are not pinned.**
- `docs/design/dao.stream.wgpu.md:209-223` (`:readback` carries `:source/:format`; `:readback-ready` carries `:stride`) but no row-stride alignment. `docs/design/dao.postgraphics.v11.md:459` requires a 256-byte-aligned row stride; a staging buffer for readback must carry `:map-read` usage, which is not in the `:usage` example at `:96`.
- Failure: readback bytes are mis-strided on native (256-byte alignment) vs browser (tight), breaking cross-host readback parity; the staging buffer is created without MAP_READ and `mapAsync` rejects it.
- Fix: pin the readback row-stride alignment (256) in the draft, add `:map-read` to the resource usage set, and state the tight-copy rule for `:readback-ready :data`.

---

## BUILD-ORDER-IF-RATIFIED

Wave D against this contract, ordered:

1. **Freeze the vocabulary delta before any executor.** Extend the five command kinds to close P1-1/P1-2 (stencil, storage/storage-texture/externalTexture, indirect dispatch, inline transient staging), pin P2-3 (ascending-key or vector iteration), and pin P1-5 (single-writer `:facts` + `:sequence`-ordered deposit). This is a spec edit; no code ships until the three §9 workloads can each be written in one submission.

2. **Build `dao.stream.wgpu.mock` + a residency/retirement parity suite first** (P0-1). Port `custodian_test.cljc` + `schema_test.cljc` budget/eviction/destroy-order/u64-carry cases onto the mock, with the §9 parity gate added by name. This is the evidence that retiring Slice B does not silently drop the correctness the A/C cycles already caught.

3. **Implement the browser seam (`dao.stream.wgpu.web`) + re-target `yang.postgraphics.wgpu.composer`** to emit the five command maps. Gate on mock parity, the non-blocking discipline (§9 gate 2), and the P1-3 async-validation fact.

4. **Rewrite `native/jolt-wgpu` to the minimal batch ABI** (P2-2) with the P1-4 coalescing rule pinned (one crossing per frame, transient writes staged inline), and rebuild the Jolt adapter.

5. **Cut over Slice B only after** the three-workload 2/255 cross-host parity (§9 gate 5), W2 no-regression (≤2 ms and ≤1.10× baseline, `dao.postgraphics.v11.md:537`), and the new residency parity gate all pass on unchanged hosts.

6. **P4 dependency, not Wave D**: implement `dao.stream.flow` `:single-writer?` (or the equivalent composition policy) and re-target `dao.postgraphics.terminal` to the new fact vocabulary with the `:attempt` join (P2-1) before the browser terminal ships its single-writer/presented-geometry claim.
