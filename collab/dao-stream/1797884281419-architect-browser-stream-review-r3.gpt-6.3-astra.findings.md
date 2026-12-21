# `dao.stream.browser` r3 — Re-review & Commissioning Sign-Off

## 1. Verdict

**REVISE BEFORE COMMISSIONING — focused amendment required.**

The r3 revision resolves the major architectural disagreements identified in r2. The ownership model, principal projections, CPU pixel representation, and GPU custody model are substantially stronger.

Two remaining blockers prevent unconditional Phase 0 approval. Both concern observable DaoStream semantics and can be corrected without changing the overall architecture.

| Review outcome | Count |
|---|---:|
| Resolved | 4 |
| Partial | 4 |
| Open | 0 |

**Remaining findings:** 2 Blockers, 3 High, 2 Medium.

## 2. Disposition of B2-1 through B2-8

All target citations below refer to `docs/design/dao.stream.browser.md` at the requested r3 SHA-256.

| Finding | Disposition | r3 lines | Verification |
|---|---|---|---|
| **B2-1** — Executable bounded retention | **Partial** | `83–85, 95–98, 117–126, 423` | Interpreter-managed credits are a sound approach. Byte-based eviction, atomic multi-principal admission, and gap settlement still require clarification. |
| **B2-2** — Per-principal authority | **Resolved** | `100–112, 164–165, 209–218, 240, 424` | Owner-only close authority, trusted context, non-closable principal writers, provenance stamping, scoped reader streams, and discharge-time revalidation address the original objection. |
| **B2-3** — Terminal settlement | **Partial** | `124, 368–379, 426` | Bulk generation settlement solves terminal-capacity exhaustion. Caller-supplied destinations can still leave observers indefinitely blocked after catastrophic failure. |
| **B2-4** — G9 ownership and mapping | **Partial** | `18–21, 248–263, 338, 432` | Single lifecycle owner and explicit G9 translations are established. Sequence mapping, correlation domains, and the renderer entry point need correction. |
| **B2-5** — Pre-import GPU custody | **Resolved** | `125, 294–313, 371, 379, 447–454` | Bounded pending adoption, abandonment retirement, a single acquiring interpreter, and post-adoption custody directly address the original leak. |
| **B2-6** — Delta encoding and incarnation | **Resolved** | `183–185, 267–292, 433–435` | Complete backing-image layout, exact byte length, physical dirty rectangles, viewport/output generations, and full-frame resynchronization are specified. |
| **B2-7** — Command taxonomy | **Partial** | `138–154, 159–197, 425, 462` | The three classes, bounded deduplication, keyframe outcomes, and takeover protocol are established. Duplicate admission contradicts DaoStream append semantics. |
| **B2-8** — Cross-stream replay | **Resolved** | `385–395, 427` | The authoritative merged recorder and preloaded content map satisfy the original requirement. The optional independently recorded fallback introduces a separate determinism issue. |

“Resolved” denotes sufficient design-level reconciliation of the original finding. Implementation conformance remains subject to acceptance testing.

---

## 3. Remaining blockers and regressions

### B3-1 — Duplicate admission returns a false successful append

**Severity — Blocker · Phases 0, 2, 3B**

**Target:** `docs/design/dao.stream.browser.md:123, 161–171, 425`

**Governing and live evidence**

- `docs/design/dao.stream.md:595–609, 614–625, 680–686`
- `src/cljc/dao/stream.cljc:90–99, 174–181`
- `src/cljc/dao/stream/middleware.cljc:25–38, 54–63`
- `src/cljc/dao/stream/ringbuffer.cljc:130–149`

Line 170 specifies that an identical duplicate returns:

```clojure
{:dao.stream/outcome :dao.stream/ok
 :duplicate? true}
```

The accompanying semantics suppress repeated execution and terminal deposition.

The governing DaoStream contract defines successful `append!` as acceptance at the next position of the writer surface's sequence.

If the projection suppresses the duplicate before appending, returning `:dao.stream/ok` misrepresents the stream history.

**Concrete failure**

An interpreter records two successful appends of request 42. The command log contains only one record. A recorder reconstructing acknowledged deposits cannot reconcile its observations with the actual sequence.

**Required amendment**

Choose one explicit contract:

| Approach | Required behavior |
|---|---|
| Admission-time deduplication | Return `:dao.stream/refused` with a qualified duplicate reason. Nothing is appended. |
| Interpreter-time deduplication | Append the duplicate at a new position, return `:dao.stream/ok`, and suppress repeated execution when draining it. |
| Separate browser admission API | Return a browser-specific duplicate acknowledgment above the DaoStream writer surface. |

I recommend admission-time refusal for the initial protocol. It requires the fewest additional accounting rules.

Also define precedence between an identical duplicate inside the deduplication window and the general below-high-water rejection rule at line 171.

**Acceptance gate:** Every successful `append!` corresponds to one observable command position. Repeated requests produce at most one external execution and one original terminal disposition.

---

### B3-2 — Catastrophic settlement remains unobservable on borrowed streams

**Severity — Blocker · Phases 0, 2, 3B**

**Target:** `docs/design/dao.stream.browser.md:88–90, 97–98, 124, 211, 372–377, 426`

**Governing and live evidence**

- `docs/design/dao.stream.md:572–585, 628–648`
- `src/cljc/dao/stream/ringbuffer.cljc:113–125, 154–164`
- `src/cljc/dao/stream.cljc:79–88`

The new generation-wide settlement is a sound improvement. The catastrophic fallback still assumes that an observer will eventually see a terminal transport outcome.

That assumption fails for caller-supplied destinations which remain independently open.

**Concrete failure**

1. Composition supplies a bounded `:control` destination.
2. Its writer rejects a required disposition with `:dao.stream/full`.
3. The signal destination also rejects the diagnostic.
4. The browser tears down and correctly leaves both borrowed streams open.
5. The control observer reaches the retained tail.
6. `next` returns `:dao.stream/blocked` indefinitely.

The live ring buffer returns `:dao.stream/end` only when its stream or attachment is closed and the visible tail has been reached.

There is a second vocabulary issue. `:dao.stream/closed` is an append outcome. It is absent from the governing `next` outcome set.

**Required amendment**

Provide an observable session-owned termination mechanism independent of borrowed destination availability.

The smallest solution is to make the session-owned public reader projections authoritative for termination. On catastrophic failure:

- Fence admission.
- Close session-owned projection writers.
- Preserve borrowed destination ownership.
- Treat projection `:dao.stream/end` without the corresponding settlement fact as definitive evidence loss.
- Ensure the owner observer receives equivalent terminal evidence.

If raw shared readers remain supported, provide another session-owned lifecycle observation surface.

Define how projected readers learn about source gaps and projection failures.

**Acceptance gate:** Keep both borrowed destinations open while forcing every terminal write to fail. Every affected observer must reach a terminal outcome deterministically, with no fabricated command success.

---

### B3-3 — Entry credits do not independently prevent byte-based eviction

**Severity — High · Phases 0, 1, 2**

**Target:** `docs/design/dao.stream.browser.md:83–85, 95–98, 123–125, 210, 423`

**Governing and live evidence**

- `docs/design/dao.stream.md:678–699, 701–724`
- `src/cljc/dao/stream/ringbuffer.cljc:49–60, 135–149`

The proposed capacity inequality correctly covers the maximum number of outstanding command records:

\[
C_{\text{entries}} \geq
C_{\text{outstanding}} + C_{\text{input-window}}
\]

The actual ring buffer also evicts older entries when its retained-byte budget is exceeded.

**Concrete failure**

The ring has capacity for 320 records, as in the example. A small number of large, individually valid evaluation or interception commands exhausts its byte budget. An undrained command is evicted while credits remain available.

The spec's guarantee that no undrained command is overwritten consequently depends on an unstated byte invariant.

A related concurrency issue arises because each principal serializes its own gate. Two different principals can still contend for the last global credit.

**Required amendment**

Establish one of these invariants:

- Allocate sufficient retained bytes for the worst-case admitted command window.
- Reserve both count and encoded-byte credits before append.
- Declare the internal command ring entry-bounded with a validated per-record limit that supplies an independently proven total memory bound.

Require a single atomic admission transition covering:

1. Session and generation validity.
2. Principal authorization.
3. Deduplication decision.
4. Global and principal credit reservation.
5. Command append.
6. Reservation rollback on unsuccessful append.

Specify release of input-window credits when the drainer retires Class B records, including rejected stale input.

**Acceptance gate:** Race two principal writers for the last available credit while submitting maximum-size valid commands. No successful command may disappear before the drainer observes it.

---

### B3-4 — Gap recovery compares unrelated sequence domains

**Severity — High · Phases 0, 2, 3B**

**Target:** `docs/design/dao.stream.browser.md:124, 138–154, 167, 179–199, 372`

**Governing and live evidence**

- `docs/design/dao.stream.md:502–549, 578–585, 678–699`
- `src/cljc/dao/stream/ringbuffer.cljc:98–119`

Line 124 instructs a control observer to invalidate locally pending requests older than the recovery cursor.

A command's principal-local sequence, the browser event sequence, and a control-stream transport cursor belong to separate domains.

A cursor is transport-owned. Portable interpreters cannot infer which command dispositions were evicted by inspecting cursor internals.

The proposed `:browser/session-snapshot` recovery operation is also absent from the closed command vocabulary at lines 179–199.

The bulk settlement field `:settled/before-seq` similarly lacks an explicitly named sequence domain.

**Concrete failure**

Requests from two principals have identifiers `[alice 42]` and `[bob 3]`. The control observer receives a gap whose recovery cursor points at a later control position. Neither request ID establishes whether its terminal result was evicted, remains pending, or is still retained.

**Required amendment**

For Phase 0, use conservative gap handling:

- Invalidate all unresolved requests known to the affected observer for that session generation.
- Mark them `:disposition-lost`.
- Permit the observer to terminate or establish a fresh projection.
- Never infer external non-execution or automatically retry.

If snapshot recovery remains in scope, add its Class A schema, response, authorization, pending-request semantics, and retention limits.

Define `:settled/before-seq` precisely or remove it where generation-wide invalidation is already authoritative.

**Acceptance gate:** Interleave two principals, unsolicited control events, slow readers, and control eviction. Verify portable recovery without inspecting cursor internals.

---

### B3-5 — G9 translation still conflates distinct identifier and sequence domains

**Severity — High · Phases 1, 2**

**Target:** `docs/design/dao.stream.browser.md:19, 151, 161, 248–263, 283, 432`

**Governing and live evidence**

- `docs/design/dao.postgraphics.v7.md:112–127`
- `docs/design/dao.gui.v2.md:93`
- `src/cljc/dao/gui/event/foreign.cljc:8–12, 38–56`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc:666–699, 907–919`

The attachment ownership correction is accepted. The remaining issues concern translation details.

#### A. G9 causal sequence

Lines 258–259 map `:browser/seq` directly to G9 `:seq`.

The browser sequence is explicitly monotonic **per stream**. G9 receives events derived from both `:control` and `:frames`.

Two source records can therefore carry the same sequence number.

#### B. G9 request identity

Line 252 constructs:

```clojure
:browser/req-id [:gui-shell req-id]
```

The new browser contract requires a positive, strictly monotonic principal-local integer. G9 `:req/id` is not established by the cited G9 contract as satisfying that requirement.

Even when numeric, lifecycle request IDs can collide with other browser commands issued by the same GUI principal.

#### C. Renderer entry point

Line 257 specifies direct forwarding to `wgpu_renderer/external-effect`.

The live implementation declares `external-effect` with `defn-`. The public `handle-effect` entry point dispatches external imports and detach requests, including device-epoch handling.

**Required amendment**

- Assign the Browser-to-G9 interpreter ownership of an ordered outgoing G9 event sequence.
- Preserve source stream and browser sequence as provenance.
- Allocate browser request IDs using the GUI principal's normal sequence allocator.
- Maintain bounded correlation back to the original G9 request identity.
- Route requests through `wgpu-renderer/handle-effect`.
- Specify how attachment capabilities are produced when the browser is already ready before G9 attachment.

**Acceptance gate:** Interleave control and visual events with equal source sequence numbers, use nonnumeric G9 request IDs, and attach to an already-ready session. Verify correct attribution, ordering, and lifecycle results.

---

### B3-6 — GPU adoption and abandonment need an explicit atomic transition

**Severity — Medium · Phase 3A**

**Target:** `docs/design/dao.stream.browser.md:298–313, 450–454`

**Governing and live evidence**

- `docs/design/dao.nao.wgpu.md:702–709`
- `src/cljc/dao/nao/wgpu/boundary.cljc:410–450, 869–881, 1256, 1349–1352`

The original pre-import leak is addressed by the pending-adoption table. The design should additionally specify the race between adoption and retirement.

**Concrete failure**

A compositor reads a valid token. Before the GPU boundary acquires it, a producer supersedes the frame and retires its backing. The importer concurrently attempts acquisition.

“Exactly one importer” prevents competing consumers. It does not automatically serialize the importer against provider retirement.

**Required amendment**

Require one authoritative atomic transition from pending custody into either:

```text
pending → adopting → adopted
pending → retired
```

While adoption is unresolved, retain provider custody. A definite rejection returns the token to retirement. Unknown acceptance pins it until evidence resolves ownership or teardown is proven.

An already retired token must be rejected without accessing the native resource.

The provider must also define its watermark evidence independently of a generic ring writer receiving `:dao.stream/ok`.

**Acceptance gate:** Race importer acquisition against supersession, eviction, detach, and device loss. Verify exactly-once release and absence of stale native access.

This is a Phase 3A requirement and does not block the CPU graphics implementation.

---

### B3-7 — Independent replay fallback lacks a complete ordering definition

**Severity — Medium · Phase 0**

**Target:** `docs/design/dao.stream.browser.md:138–154, 389–395, 427`

**Governing evidence**

- `docs/design/dao.stream.md:678–699`
- `docs/design/dao.gui.event.v2.md:43–57`
- `docs/design/adr/0004-external-effects-are-interpreted-stream-deposits.md:65–68`

The merged recorder's `:replay/pos` resolves the original cross-stream ordering concern.

The optional independently recorded fallback introduces two problems:

- `causal-rank` has no normative calculation.
- The `:in` command envelope contains no `:browser/seq`, despite the fallback sorting on that field.

A deterministic arbitrary ordering cannot recover historical causal order that was never recorded.

**Required amendment**

For Phase 0, make the unified recorder the sole source of exact protocol replay.

Independently captured streams may support diagnostic reconstruction with an explicit incomplete-order classification. Exact replay should require sufficient causal evidence.

If the fallback remains normative, define its ordering algorithm, admission sequence assignment for commands, cycle handling, and missing-reference behavior.

**Acceptance gate:** Remove a required causal edge from an independently recorded fixture. The mock must identify incomplete evidence instead of silently claiming an exact replay.

---

## 4. Per-phase commissioning decision

| Phase | Decision | Required corrections |
|---|---|---|
| **Phase 0 — Protocol & Deterministic Mock** | **Withheld** | B3-1, B3-2, B3-3, B3-4. Restrict or complete the optional replay fallback under B3-7. |
| **Phase 1 — G9 External Texture Realization** | **Withheld** | Phase 0 prerequisites and B3-5. The CPU pixel representation itself is approved. |
| **Phase 2 — First Engine & SDL3** | **Withheld** | Phase 0 settlement and admission guarantees plus Phase 1 G9 integration. |
| **Phase 3A — Native GPU Providers** | **Withheld** | B3-6 and upstream lifecycle contracts. Existing provider-specific proof gates remain appropriate. |
| **Phase 3B — Automation & Alternate Handlers** | **Withheld** | Phase 0 correlation, visibility, and terminal evidence guarantees, followed by the existing automation conformance gates. |

### Architectural decisions accepted

The following decisions should be retained in the next revision:

- Four independent retention domains.
- Composition-owned lifecycle authority.
- Non-closable, trusted principal writer projections.
- Principal-scoped result streams.
- Separate ShiBi, tenure, and GPU custody contracts.
- One GUI lifecycle owner for G9 attachments.
- Canonical RGBA8 straight-alpha backing images.
- Explicit visual incarnation generations.
- Pre-import GPU abandonment retirement.
- Stream-mediated input without the direct SDL3 bypass.
- Authoritative merged replay recording.
- Independent Phase 3A and 3B acceptance programs.

### Minimum Phase 0 amendment

The next revision can remain narrow.

| Amendment | Recommended decision |
|---|---|
| Duplicate append | Admission-time `:dao.stream/refused` with a qualified duplicate reason. |
| Catastrophic failure | Session-owned observer termination independent of borrowed streams. |
| Command retention | Atomic count and byte admission across principal writers. |
| Control gap | Conservative invalidation of unresolved requests for the affected observer. |
| Replay | Require merged `:replay/pos` evidence for exact replay. |

The G9 translation corrections and provider adoption race can be addressed independently of the portable mock's implementation once these Phase 0 contracts are frozen.

---

## 5. Verification

| Item | Verified result |
|---|---|
| Target | `docs/design/dao.stream.browser.md` |
| Revision | r3 |
| Expected line count | 463 |
| Observed line count | **463** |
| Expected SHA-256 | `d50c2728981c3dfed5a586f91965a439ad19b5eff2c55c8bdc60e6122128367d` |
| Observed SHA-256 | `d50c2728981c3dfed5a586f91965a439ad19b5eff2c55c8bdc60e6122128367d` |
| Artifact identity | **Exact match** |
| Prior findings | All eight B2 finding identifiers verified |
| Repository modifications by reviewer | **Zero** |
| Repository status comparison | Identical before and after verification |

The repository contained pre-existing working-tree changes. The initial and final `git --no-optional-locks status --porcelain` digests were identical.

```text
21f6f689b9226c39699fd7be73810a30be1523c8970896fde3b0eed23b291552
```

The target was read in full and its hash rechecked after source inspection. No repository files were created, edited, deleted, or staged. No builds or runtime tests were executed.

The requested reviewer model identifier remains independently unverifiable from the available session metadata.

---

## Final ruling

**Architectural direction accepted. Commissioning withheld pending the two remaining blockers and associated Phase 0 contract corrections.**

The r3 design has reached the point where further review should focus exclusively on the identified protocol contradictions. The broader browser architecture, security separation, graphics integration strategy, and phased delivery structure no longer require reconsideration.
