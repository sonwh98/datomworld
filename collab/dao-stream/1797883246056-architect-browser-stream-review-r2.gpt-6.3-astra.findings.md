# `dao.stream.browser` r2 — Re-review & Commissioning Sign-Off

## 1. Verdict

**REVISE BEFORE COMMISSIONING**

The r2 revision substantially improves the architecture. It adopts the existing G9 foreign-surface seam, removes the unmediated SDL3 bypass, separates authorization from resource custody, and establishes meaningful implementation gates.

However, verification against live source reveals several remaining contradictions between the specified guarantees and the mechanisms intended to provide them.

**Disposition of the original 15 findings**

| Disposition | Count |
|---|---:|
| Resolved | 7 |
| Partial | 8 |
| Open | 0 |

**Remaining r2 findings:** 3 Blockers, 4 High, 1 Medium.

The remaining work is concentrated enough for a focused r3 amendment. A wholesale redesign is unnecessary.

---

## 2. Disposition of B1-1 through B1-15

All target line citations below refer to `docs/design/dao.stream.browser.md` at the requested r2 SHA-256.

| Finding | Disposition | r2 lines | Verification |
|---|---|---|---|
| **B1-1** — Foreign-surface integration | **Partial** | `18–20, 62–73, 248–251, 405–413` | Existing G9 draw vocabulary and renderer are correctly adopted. Attachment ownership, event vocabulary, and sequence translation still conflict with G9. |
| **B1-2** — Constructor ownership | **Resolved** | `79–119, 396–398` | Nonblocking construction, initial cursors, ownership tracking, rollback, and asynchronous readiness are specified. A separate authorization problem remains with the exposed closable handle. |
| **B1-3** — Framing and concurrency | **Partial** | `136–199, 329–333, 398–399` | Versioning, principal-scoped correlation, identity domains, and arbitration are substantially improved. Terminal and duplicate semantics remain inconsistent. |
| **B1-4** — SDL3 fast path | **Resolved** | `19–20, 297–301, 317–319` | Direct bypass removed. Future optimization requires causal, routing, authorization, and replay equivalence. |
| **B1-5** — Frame backpressure | **Partial** | `121–130, 265–274, 400` | Correct separation of visual and control retention. Reliable bounded command/control delivery lacks a realizable transport contract. |
| **B1-6** — GPU custody | **Partial** | `276–289, 350, 424–430` | Provider leases, callback validity, locality, fencing, and uncertain acceptance are addressed. Pre-import lease abandonment remains unspecified. |
| **B1-7** — Pixel semantics | **Partial** | `253–274, 409–411` | Canonical color, alpha, orientation, stride, and frame bases are specified. Delta byte layout and resize/output-generation fencing require clarification. |
| **B1-8** — ShiBi and tenure | **Partial** | `89–95, 110, 163–165, 205–218, 401` | The three authority domains are correctly distinguished. Live middleware does not supply all the claimed enforcement guarantees. |
| **B1-9** — Browser-initiated effects | **Resolved** | `220–232, 418` | Comprehensive enforcement matrix, fail-closed backend requirements, opaque resource references, and storage verification. |
| **B1-10** — Bridge and automation | **Resolved** | `189–197, 234–240, 435–439` | Provenance, target checking, document-scoped references, bounded evaluation, and synthetic-input isolation are established. |
| **B1-11** — SDL3 input and IME | **Resolved** | `295–308, 415–420` | Canonical routing and missing SDL decoding are explicitly recognized. Phase 2 includes the required implementation and tests. |
| **B1-12** — Popups and dialogs | **Resolved** | `119, 197–199, 310–315, 421` | Single negotiated realization, child identity, focus, timeout, cancellation, and dismissal are specified. |
| **B1-13** — Signals and recovery | **Partial** | `128–130, 172, 323–356, 402, 422` | Recovery and generation fencing are substantially improved. Overflow and orderly-close terminal guarantees still conflict. |
| **B1-14** — Replay | **Partial** | `149–156, 360–370, 403` | Replay profiles, redaction, and offline execution are established. Cross-stream causal reconstruction is underspecified. |
| **B1-15** — Commissioning gates | **Resolved** | `374–385, 389–439` | Proposed backend status, phase-specific acceptance criteria, host matrix, and independent 3A/3B gates are present. |

“Resolved” here means the original architectural objection has been addressed sufficiently at design level. Runtime conformance remains subject to the relevant phase's acceptance tests.

---

## 3. Remaining blockers and regressions

### B2-1 — Bounded reliable delivery has no executable retention mechanism

**Severity — Blocker · Phases 0, 1, 2**

**Target:** `docs/design/dao.stream.browser.md:101–103, 123–130, 172, 348, 400–402`

**Governing and live evidence**

- `docs/design/dao.stream.md:75–86, 593–615, 701–724`
- `src/cljc/dao/stream/ringbuffer.cljc:50–55, 130–149`
- `src/cljc/dao/stream/memory_log.cljc:9–12`

The four-domain separation is correct. The proposed reliable `:reject-when-full` behavior is still missing its implementation semantics.

The live ring buffer evicts old values and returns `:dao.stream/ok` on successful append. Its writer does not receive a notification that a lagging observer lost a prior fact.

The complete-history memory log does not provide bounded reject-on-full retention.

Furthermore, advancing an interpreter's cursor does not free retained history in DaoStream.

**Concrete failure**

1. `:control` reaches its configured ring capacity.
2. A new disposition is appended successfully.
3. The oldest unobserved result is evicted.
4. The writer receives `:dao.stream/ok`.
5. The promised `:browser.signal/control-overflow` transition never occurs.

The `:in` alternative has a complementary problem. A finite complete-history implementation that rejects when full eventually stops accepting commands unless a separate retirement or rotation mechanism exists.

**Required r3 amendment**

Specify the concrete retention mechanism for both domains.

Acceptable directions include:

- Explicit bounded outstanding-command credits managed by the host interpreter.
- Finite reliable generations with sealing and rotation.
- A declared transport with independently specified admission and retirement semantics.

Define which component observes delivery failure and how a control observer's gap terminates or resynchronizes its session.

Do not derive writer-side reliable delivery from ring eviction.

**Required gate:** Exhaust each domain with stalled readers, continue operating after the command drainer advances, and verify bounded storage plus observable terminal failure.

---

### B2-2 — Gate wrapping does not establish per-principal session authority

**Severity — Blocker · Phases 0, 2, 3B**

**Target:** `docs/design/dao.stream.browser.md:90–95, 110–119, 165, 209–218, 240`

**Governing and live evidence**

- `docs/design/dao.shibi.md:33–60`
- `src/cljc/dao/stream/middleware.cljc:177–196, 211–214, 395–409, 463–490`
- `src/cljc/dao/lease.cljc:1910–1925`

There are three distinct remaining issues.

#### A. `close!` bypasses the middleware gate

The live `wrap` implementation explicitly delegates `descriptor` and `close!` unchanged. Neither operation passes through middleware.

The proposed `:in` handle implements both writer and closable surfaces. Closing that handle tears down the browser session.

**Failure:** An interpreter authorized only for limited input can terminate a shared session without passing the browser authorization gate.

#### B. Trusted principal attribution is not established by the returned handle

The live middleware wrapper's ordinary local protocol operations invoke the chain with `{}` context. Its explicit `operate-through` mechanism accepts a supplied context.

A single shared wrapped writer therefore does not automatically identify which local principal appended a command.

**Failure:** The application trusts the principal embedded in `:browser/req-id`, despite the design requiring independent attribution.

The same issue affects `:input/synthetic?`. A boolean supplied by an automation client cannot establish hardware provenance.

#### C. Read-side authorization needs a defined granularity

A gate before `next` can authorize the operation, but the request does not itself contain the subsequently returned event payload.

Granting a reader access to a mixed `:control` stream can expose another principal's cookie, evaluation, snapshot, or DOM results unless composition explicitly mediates visibility.

**Required r3 amendment**

Define:

- A composition-owned session lifecycle handle.
- Per-principal writer projections without owner-close authority.
- Trusted attribution derived from the bound projection or explicit trusted context.
- Validation or stamping of request identity and synthetic-input provenance.
- Principal-scoped result projections or an explicitly specified authorized transformation.
- Serialized operations on an individual stateful gate wrapper.
- Revalidation of current authorization and tenure at discharge.

**Required gate:** A restricted principal must be unable to close the session, impersonate a human, obtain another principal's sensitive results, or discharge an operation after authorization is withdrawn.

---

### B2-3 — Terminal settlement is impossible under the specified overflow and close paths

**Severity — Blocker · Phases 0, 2, 3B**

**Target:** `docs/design/dao.stream.browser.md:119, 128, 172, 186–188, 329–354, 402`

**Governing and live evidence**

- `docs/design/dao.stream.md:628–648`
- `docs/design/dao.nao.wgpu.md:595–604`
- `src/cljc/dao/postgraphics/terminal.cljc:113–136`
- `src/cljc/dao/stream/ringbuffer.cljc:152–164`

The design requires all of the following:

- Every accepted request obtains a terminal disposition.
- Control admission failure transitions the session to failure.
- Pending requests are settled on `:control`.
- `:browser/closed` is emitted before owned writers close.

Those guarantees cannot simultaneously hold when `:control` is unable to accept further deposits.

Additionally, §7.2 describes crash recovery but does not specify the complete ordinary-close protocol referenced by §3.2 and Phase 0 gate 7.

**Concrete failure**

A session has 100 pending requests. Its control destination rejects the first cancellation. The session must settle the other 99 requests and append `:browser/closed` to the same exhausted destination.

A caller-supplied destination may already have been independently closed.

**Required r3 amendment**

Choose explicit settlement semantics:

- Reserve bounded terminal capacity proportional to admitted outstanding work, or
- Define an authoritative terminal-loss fact or observable end condition that invalidates an outstanding request set.

Specify observer behavior when both control and diagnostic delivery fail.

Separate these operations:

1. Owner `close!` as a local lifecycle transition.
2. Correlated `:browser/close` as a protocol request.
3. Asynchronous host teardown completion.
4. Terminal evidence delivery or explicitly declared evidence loss.

Define ordinary close during opening, queued commands, active evaluation, pending dialogs, and recovery.

**Required gate:** Force control rejection and diagnostic exhaustion simultaneously. Verify bounded teardown, no indefinitely pending observer state, and no fabricated successful completion.

---

### B2-4 — G9 attachment ownership and event shapes still diverge

**Severity — High · Phases 0, 1, 2**

**Target:** `docs/design/dao.stream.browser.md:64–71, 187, 199, 248–251, 305–307, 314`

**Governing and live evidence**

- `docs/design/dao.gui.v2.md:93`
- `docs/design/dao.postgraphics.v7.md:112–127`
- `docs/design/dao.gui.event.v2.md:139–143`
- `src/cljc/dao/gui/event/foreign.cljc:8–12, 38–56, 76–92`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc:666–699`

The revised design correctly adopts G9, but line 249 assigns attachment identity and generation minting to the Browser-to-G9 interpreter.

The governing GUI specification assigns lifecycle and generation minting to one named interpreter over the frame stream. The browser adapter must either be explicitly identified as that same owner or consume the existing owner's attachment information.

Several wire discrepancies also remain.

| Contract | r2 | Governing G9 |
|---|---|---|
| Frame sequence | `:frame/seq` | `:frame-seq` |
| Event causal identity | Browser per-stream sequence | G9 `:seq` |
| Effect correlation | `:browser/req-id` | G9 `:req/id` |
| Gesture yield | Correlation described | Requires axis, residual delta, velocity, and correlation |
| Cursor and caret | Mapping described | Concrete browser event envelopes absent from §3.3 |
| Unsupported | Mentioned through negotiation | G9 requires correlated `:foreign-surface/unsupported` |

The requested reconciliation summary also mentions `:foreign-surface/closed`. That event is absent from the r2 integration section and the governing G9 event table at `dao.postgraphics.v7.md:122–127`.

**Failure mode**

Two components mint different attachment generations. The existing router correctly rejects input or the renderer rejects an otherwise valid frame.

**Required r3 amendment**

Add a normative browser-to-G9 mapping table specifying the owner, input record, transformation, output record, and generation source.

Use `:foreign-surface/detach` and the established lifecycle notifications for normal detachment unless an extension to G9 is formally introduced.

**Required gate:** Run attach, resize, detach, reattach, stale callback, cursor, caret, and gesture-yield fixtures through the actual G9 consumer contracts.

---

### B2-5 — GPU leases can leak before reaching `dao.nao.wgpu`

**Severity — High · Phases 1, 3A**

**Target:** `docs/design/dao.stream.browser.md:129, 250, 282–289, 350, 425–430`

**Governing and live evidence**

- `docs/design/dao.nao.wgpu.md:702–707`
- `src/cljc/dao/nao/wgpu/boundary.cljc:410–450, 869–881, 1256, 1303–1310`
- `native/jolt-wgpu/src/batch/flat.rs:349, 464`

The post-acquisition GPU custody rules substantially address B1-6.

The remaining gap is the period between browser-provider acquisition and successful GPU-boundary adoption.

The proposal permits both pre-deposit coalescing and post-deposit frame eviction. The GPU boundary can emit `:return-lease` only for a lease that reaches its custody machinery.

**Concrete failure**

1. A browser produces frame 41 and acquires an owned GPU texture.
2. The provider mints lease `L41`.
3. Frame 42 supersedes frame 41 before import.
4. Frame 41 is coalesced or evicted.
5. The GPU boundary never acquires `L41`.
6. No GPU-generated `:return-lease` exists for it.

A stalled compositor can consequently exhaust the browser provider despite bounded frame storage.

**Required r3 amendment**

Define an explicit custody transition:

```text
provider-owned
    ├── superseded / rejected / abandoned → provider retirement
    └── accepted by GPU boundary
            → GPU-owned and pinned
            → completion + fence settlement
            → return-lease
```

Address pre-import rejection, eviction, abandoned observers, failed transfer, duplicate observation, and provider teardown.

Specify exactly one acquiring interpreter for a single-acquisition token. Other readers may observe metadata without independently importing the same token.

**Required gate:** Produce and supersede thousands of GPU frames without allowing the compositor to import them. Provider resource consumption must remain bounded and return to baseline after teardown.

---

### B2-6 — Delta encoding and visual incarnation remain ambiguous

**Severity — High · Phases 1, 2, 3A**

**Target:** `docs/design/dao.stream.browser.md:184–185, 188, 255–274, 410–411`

**Governing and live evidence**

- `docs/design/dao.nao.wgpu.md:302–318`
- `src/cljc/dao/nao/wgpu/command.cljc:399–421`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc:666–699`
- `native/jolt-wgpu/src/batch/execute.rs:945–977`

The canonical pixel representation is now sufficiently explicit for full frames.

For deltas, the descriptor permits multiple dirty rectangles and one byte payload without defining whether that payload contains:

- A complete backing image with dirty regions selected during upload.
- Concatenated tightly packed rectangles.
- Independently padded rectangle rows.

Each representation requires different byte-length and offset validation.

There is also no `:output/gen` in the example frame descriptor, despite `:browser/set-output-result` introducing that generation.

Resize does not necessarily mint a new G9 attachment generation. A frame from an earlier viewport or output mode can therefore pass the current generation checks.

**Failure mode**

A delayed old-size frame arrives after a resize. Its attachment generation remains valid, and it overwrites the replacement texture or causes incorrect delta application.

**Required r3 amendment**

For the initial CPU profile, use a single unambiguous backing-image layout with a frozen payload-length rule. Explicitly define dirty-rectangle selection relative to that backing.

Require frame association with:

- Browser generation.
- Foreign identity and attachment generation.
- Viewport or output generation.
- Physical extent and scale.
- Consumer device epoch where applicable.

A changed incarnation must invalidate the delta base and require a full replacement frame.

**Required gate:** Deliver delayed frames across resize, DPI change, `:none → :rgba-bytes`, and GPU fallback transitions. No obsolete frame may become visible.

---

### B2-7 — The closed command protocol still permits contradictory outcomes

**Severity — High · Phases 0, 3B**

**Target:** `docs/design/dao.stream.browser.md:138–156, 165–176, 182–199, 329–333, 396–399`

**Governing and live evidence**

- `docs/design/dao.stream.md:614–625, 678–699`
- `src/cljc/dao/stream.cljc:79–99`
- `src/cljc/dao/stream/middleware.cljc:486–490`

Four principal ambiguities remain.

| Case | Unresolved behavior |
|---|---|
| Duplicate identical request | No re-execution is specified, but cached completion, in-flight attachment, and expired deduplication history are unspecified. |
| Duplicate conflicting request | A second refusal under an already completed request identity contradicts exactly-one terminal disposition for that identity. |
| Input and keyframe | Fire-and-forget, conditional refusal, and forced next-frame behavior do not fit the stated uniform completion model. |
| Human takeover | “Pauses or cancels” leaves two observably different outcomes, and the explicit yield operation is absent. |

The terminal vocabulary is also inconsistent. `:browser/a11y-tree` and `:browser/closed` are valid table-specific terminal responses that do not fit the generic `:<op>-result` vocabulary.

A keyframe request made while output is disabled or the renderer is idle has no defined completion or refusal.

**Required r3 amendment**

Classify every command as one of:

1. Correlated request with one terminal disposition.
2. Unacknowledged input with explicit admission semantics.
3. Lifecycle operation with a defined terminal fact.

Freeze a bounded deduplication ledger or monotonic principal-sequence policy. Distinguish duplicate admission rejection from disposition of the original accepted request.

Specify deterministic takeover and explicit release of control.

**Required gate:** Use the same request ID before completion, after completion, after deduplication eviction, and after generation change. Verify the exact observable outcome in every case.

---

### B2-8 — Per-stream sequences cannot reconstruct cross-stream replay order

**Severity — Medium · Phases 0, 2**

**Target:** `docs/design/dao.stream.browser.md:149–156, 360–370, 403`

**Governing and live evidence**

- `docs/design/dao.stream.md:678–699`
- `docs/design/adr/0004-external-effects-are-interpreted-stream-deposits.md:65–68`
- `docs/design/dao.gui.event.v2.md:43–57`

The revised replay profiles correctly distinguish protocol, visual, and input evidence.

However, `:browser/seq` is expressly monotonic **per stream**. Independent sequences do not establish ordering between streams.

**Failure mode**

A frame, a navigation commit, and a crash diagnostic are recorded on three separate channels. Each channel retains its local order. Two different interleavings can satisfy the recorded sequence numbers and produce different GUI behavior.

The replay specification also does not establish how a hash-only visual recording obtains its bytes while honoring the zero-filesystem-I/O mock requirement.

**Required r3 amendment**

Define replay ordering through either:

- A recording interpreter assigning deterministic merged observation positions.
- Explicit causal references and deterministic tie-breaking for incomparable observations.

Specify:

- Admission and constructor failure evidence.
- Cross-stream lifecycle dependencies.
- Coalescing and gap records.
- Preloaded authorized content for hash-based replay.
- Explicit incomplete or redacted replay outcomes.

**Required gate:** Replay a deliberately interleaved resize, frame, navigation, and crash fixture across the supported hosts and compare the resulting observable trace.

---

## 4. Live source reconciliation

The principal corrections in r2 are supported by the repository. The residual disagreements are relatively specific.

| Area | Live repository evidence | r2 assessment |
|---|---|---|
| Constructor rollback | `src/cljc/dao/nao/wgpu/device.cljc:120–147` | Aligned. |
| Cursor minting before startup | `src/cljc/dao/nao/wgpu/device.cljc:128–133` | Aligned. |
| Gate decision markers | `src/cljc/dao/stream/middleware.cljc:382–409, 463–490` | Correct marker concept. Verification must explicitly deny the marker maps. |
| Gate close authority | `src/cljc/dao/stream/middleware.cljc:182–184` | Remaining conflict. |
| Trusted operation context | `src/cljc/dao/stream/middleware.cljc:177–196` | Per-principal projection required. |
| Ring retention | `src/cljc/dao/stream/ringbuffer.cljc:130–149` | Eviction cannot establish reliable control delivery. |
| Lease tenure | `src/cljc/dao/lease.cljc:1910–1925` | Correct separation and discharge-time motivation. |
| G9 lifecycle | `docs/design/dao.gui.v2.md:93` | Ownership clarification required. |
| Gesture correlation | `src/cljc/dao/gui/event/foreign.cljc:38–56` | Correct reuse. Concrete translation remains necessary. |
| External payload validation | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:650–699` | Correct reuse of local token, bytes, and hash representations. |
| Provider import restrictions | `native/jolt-wgpu/src/batch/flat.rs:349, 464` | Correctly acknowledged as requiring future native provider support. |
| GPU lease retirement | `src/cljc/dao/nao/wgpu/boundary.cljc:869–881` | Correct after acquisition. Pre-acquisition abandonment remains open. |
| SDL input coverage | `src/cljc/dao/sdl3/events.cljc:25–53` | Missing wheel/text/IME decoding correctly identified as Phase 2 work. |

---

## 5. Per-phase commissioning decision

| Phase | Decision | Remaining prerequisites |
|---|---|---|
| **Phase 0 — Protocol & Deterministic Mock** | **Withheld** | B2-1, B2-2, B2-3, B2-7, B2-8. Freeze G9-facing identity and event shapes from B2-4. |
| **Phase 1 — G9 External Texture Realization** | **Withheld** | B2-4 and B2-6, plus Phase 0 retention semantics. CPU implementation can remain independent of native GPU providers. |
| **Phase 2 — First Engine & SDL3** | **Withheld** | Phase 0 and Phase 1 contracts, particularly principal authority, orderly teardown, and visual incarnation. |
| **Phase 3A — Native GPU Providers** | **Withheld** | B2-5 and B2-6. Provider custody must cover frames abandoned before GPU adoption. |
| **Phase 3B — Automation & Alternate Handlers** | **Withheld** | B2-2, B2-3, B2-7, and the Phase 0 replay contract. |

### Minimum r3 amendment for Phase 0 sign-off

The next revision should concentrate on five normative additions.

1. **Retention and admission state machine** — Credits, retirement, bounded generations, and gap behavior.
2. **Authority projections** — Session owner, principal-bound writers and readers, trusted provenance, and revocation.
3. **Terminal settlement** — Normal close, catastrophic output loss, and outstanding-request invalidation.
4. **Complete command classification** — Correlation, bounded deduplication, takeover, and exact completion semantics.
5. **Replay ordering** — Cross-stream causality, redaction, and preloaded content.

The G9 translation table and delta descriptor can be finalized concurrently. Native provider implementation should remain deferred to Phase 3A.

---

## 6. Verification

| Item | Verified result |
|---|---|
| Target | `docs/design/dao.stream.browser.md` |
| Revision | r2 |
| Expected line count | 439 |
| Observed line count | **439** |
| Expected SHA-256 | `ca69facc7f8850eba50a1158e240a358a0fc52543a42ec96414510b50598dcec` |
| Observed SHA-256 | `ca69facc7f8850eba50a1158e240a358a0fc52543a42ec96414510b50598dcec` |
| Artifact identity | **Exact match** |
| Prior findings | All 15 finding identifiers verified |
| Repository writes by reviewer | **Zero** |
| Repository status comparison | Identical porcelain-status digest across verification checks |

The working tree contains pre-existing changes. The repeated `git --no-optional-locks status --porcelain` digest was:

```text
e2824dc5ddd48a4789894528041ffd395964a601f755cf8b0f351eb70336009e
```

No repository files were created, edited, deleted, or staged by this review. No builds or runtime tests were executed. The review covers design conformance and static source reconciliation.

The requested reviewer model identifier remains independently unverifiable from the available session metadata.

---

## Final ruling

**Architecture direction accepted. Commissioning sign-off withheld pending focused r3 corrections.**

The strongest remaining concern is the combination of bounded retention, reliable terminal settlement, and shared-principal authority. These properties must be established in the portable mock before a real browser engine introduces asynchronous callbacks, native resource custody, and externally irreversible effects.

Once those contracts are corrected, Phase 0 should be independently commissionable without waiting for CEF, Servo, SDL3 extensions, or native GPU import.
