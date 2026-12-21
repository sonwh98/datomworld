# `dao.stream.browser` r4 — Commissioning Sign-Off

## 1. Verdict

**APPROVED FOR COMMISSIONING**

The r4 amendment resolves all seven outstanding r3 findings at the design-contract level. I found no remaining architectural blocker within the focused review scope.

The revised protocol is consistent with the governing DaoStream semantics, existing G9 foreign-surface architecture, GUI lifecycle ownership, and GPU provider custody requirements.

| Review outcome | Count |
|---|---:|
| Resolved | **7** |
| Partial | 0 |
| Open | 0 |
| Remaining blockers | **0** |
| Non-blocking observations | 2 |

**Phase 0 may be commissioned immediately.** Subsequent phases are approved for commissioning in the dependency order established by §10, subject to their predecessor acceptance gates.

This is design and commissioning approval. Runtime conformance remains to be demonstrated by implementation.

---

## 2. Disposition of B3-1 through B3-7

All r4 line citations refer to `docs/design/dao.stream.browser.md` at the verified SHA-256.

| Finding | Disposition | r4 lines | Verification |
|---|---|---|---|
| **B3-1** — Duplicate admission | **Resolved** | `125, 171–176, 438` | Identical duplicates return `:dao.stream/refused` without appending or consuming credits. Explicit precedence distinguishes duplicate, conflicting, stale, and new requests. |
| **B3-2** — Catastrophic settlement on borrowed streams | **Resolved** | `99–101, 109–110, 126, 216, 385–390, 439` | Session-owned owner and principal projections establish independently closable termination surfaces. Borrowed destinations remain open. Readers use valid `next` outcomes. |
| **B3-3** — Byte eviction and atomic admission | **Resolved** | `83–87, 97–99, 125, 215, 436` | Session-wide atomic admission reserves entry and encoded-byte credits, rolls back unsuccessful appends, and retires Class B credits even for rejected input. |
| **B3-4** — Gap recovery and sequence domains | **Resolved** | `126, 202, 385, 390, 392, 436` | Conservative invalidation replaces cursor comparisons. Generation-wide settlement removes the ambiguous sequence cutoff and undefined snapshot recovery operation. |
| **B3-5** — G9 domain separation and public API | **Resolved** | `253–274, 445` | Independent outgoing G9 sequence allocation, source provenance, bounded request correlation, public renderer dispatch, and already-ready attachment behavior are specified. |
| **B3-6** — Atomic GPU adoption and abandonment | **Resolved** | `309–326, 466–467` | Adoption and retirement serialize through an authoritative state transition. Unknown acceptance remains pinned, retired tokens are rejected, and eviction evidence is independently established. |
| **B3-7** — Independent replay ordering | **Resolved** | `398–408, 440` | Unified `:replay/pos` recording is authoritative. Independently captured streams are diagnostic-only and missing causal order produces `:replay/incomplete-order`. |

### 2.1 Stream semantics verification

#### B3-1 — Successful append correspondence

The revised duplicate rule now preserves the central DaoStream invariant:

> Every successful append occupies one definite position in the writer's sequence.

The admission rules at r4 lines 171–176 distinguish:

| Condition | Outcome | Appended |
|---|---|---|
| Stale generation | `:dao.stream/refused` | No |
| Identical in-window duplicate | `:dao.stream/refused` | No |
| Conflicting duplicate | `:dao.stream/invalid-value` | No |
| Evicted or stale request ID | `:dao.stream/refused` | No |
| New authorized request with sufficient credits | `:dao.stream/ok` | Yes |

This reconciles with:

- `docs/design/dao.stream.md:595–609, 680–686`
- `src/cljc/dao/stream/ringbuffer.cljc:130–149`
- `src/cljc/dao/stream/middleware.cljc:54–63`

The browser interpreter retains responsibility for execution deduplication. DaoStream retains its ordinary append semantics.

**Accepted.**

#### B3-2 and B3-4 — Terminal evidence and gap handling

The session-owned projection is the decisive correction.

The live ring buffer distinguishes:

- `:dao.stream/gap` when the requested history has been evicted.
- `:dao.stream/blocked` when the visible tail is open.
- `:dao.stream/end` when the visible tail is closed.

These behaviors are established by `src/cljc/dao/stream/ringbuffer.cljc:113–125` and `docs/design/dao.stream.md:572–585`.

The revised ownership arrangement supports deterministic failure observation:

```text
Borrowed control destination fails
              │
              ▼
       Admission fenced
              │
              ▼
 Session-owned projections close
              │
              ▼
 Retained projection facts drain
              │
              ▼
       :dao.stream/end
              │
              ▼
 Unresolved requests invalidated
```

No caller-supplied destination must be closed to establish termination.

The conservative gap rule also avoids interpreting opaque cursor positions or inferring whether an external operation executed.

**Accepted.**

#### B3-3 — Bounded command admission

The example configuration is internally coherent.

| Parameter | Value |
|---|---:|
| Maximum outstanding correlated requests | 64 |
| Maximum undrained input records | 256 |
| Required minimum entry capacity | 320 |
| Maximum encoded command size | 65,536 bytes |
| Configured retained-command budget | 20,971,520 bytes |
| Worst-case 320-record payload | 20,971,520 bytes |

The example satisfies:

\[
(64+256)\times65{,}536=20{,}971{,}520
\]

The stronger architectural guarantee comes from the session-wide atomic reservation specified at line 125. This covers configurations with smaller byte budgets through explicit admission pressure.

The live retention implementation checks both entry capacity and retained-byte limits at `src/cljc/dao/stream/ringbuffer.cljc:49–60`.

The principal projection mechanism also correctly uses the trusted-context dispatch seam at `src/cljc/dao/stream/middleware.cljc:54–63`, while respecting the wrapper serialization requirement at lines 395–409.

**Accepted.**

### 2.2 G9 and graphics verification

#### B3-5 — Identifier separation

The revised adapter establishes distinct identity and sequence domains.

| Domain | Authority |
|---|---|
| `:foreign/id`, `:attachment/gen` | GUI lifecycle interpreter |
| G9 `:req/id` | Originating G9 effect |
| `:browser/req-id` | Browser principal allocator |
| `:browser/seq` | Individual browser output stream |
| G9 outgoing `:seq` | Browser-to-G9 interpreter |
| `:origin/seq` | GUI input router |
| `:frame/seq` | Browser visual producer |

This satisfies the relevant contracts:

- `docs/design/dao.postgraphics.v7.md:112–127`
- `docs/design/dao.gui.v2.md:85–93`
- `docs/design/dao.gui.event.v2.md:139–143`
- `src/cljc/dao/gui/event/foreign.cljc:8–12, 38–56`

The renderer entry point is also correct. The live implementation declares private `external-effect` at `src/cljc/dao/postgraphics/wgpu_renderer.cljc:666`, with public `handle-effect` dispatching imports and detach at lines 908–919.

The already-ready attachment rule closes the prior initialization race.

**Accepted.**

#### B3-6 — GPU custody

The revised custody state machine provides mutually exclusive adoption and abandonment transitions.

```text
pending
  ├── retired
  └── adopting
        ├── retired          definite rejection
        ├── pinned           uncertain acceptance
        └── adopted
              └── retired    completion and fence evidence
```

The essential properties are now explicit:

- Single importer.
- Atomic exclusion between adoption and retirement.
- Provider custody during acquisition.
- No native access after retirement.
- Bounded unadopted resources.
- Independent eviction evidence.
- Exactly-once return after established completion and synchronization.

This is consistent with:

- `docs/design/dao.nao.wgpu.md:702–708`
- `src/cljc/dao/nao/wgpu/boundary.cljc:436–450`
- `src/cljc/dao/nao/wgpu/boundary.cljc:869–881`
- `src/cljc/dao/nao/wgpu/boundary.cljc:1349–1353, 1432–1437`

The provider-owned bounded frame-slot ring is a valid implementation option for watermark evidence without requiring changes to generic DaoStream retention semantics.

**Accepted for Phase 3A commissioning.** Each platform still requires the native proofs specified at r4 lines 460–467.

### 2.3 Replay verification

#### B3-7 — Exact replay authority

The unified recorder resolves the previous cross-stream ambiguity.

The r4 specification correctly acknowledges that:

- `:in` has no `:browser/seq`.
- Output stream sequences are independent.
- Exact replay requires a recorded merged order.
- Independent recordings cannot reconstruct missing historical ordering with certainty.

This respects `docs/design/dao.stream.md:678–699`.

The explicit `:replay/incomplete-order` result and preloaded authorized content map provide falsifiable failure behavior.

**Accepted.**

---

## 3. Remaining findings

**No blocking or high-severity findings remain within the requested scope.**

Two non-blocking observations should accompany implementation commissioning.

### B4-1 — Explicitly preserve terminal projection delivery during orderly close

**Severity — Low · Phase 0 · Non-blocking**

**Evidence**

- `docs/design/dao.stream.browser.md:126, 216, 381–390`
- `docs/design/dao.stream.md:572–585, 628–648`
- `src/cljc/dao/stream/ringbuffer.cljc:113–125`

The orderly-close protocol deposits `:browser/closed` and then closes owned writers and projections.

An implementation using independently scheduled projection interpreters must ensure that it processes the terminal fact before closing healthy projection writers.

**Failure mode**

An implementation deposits the underlying terminal fact and immediately closes a projection writer before its interpreter has forwarded that fact. The observer correctly detects evidence loss, although orderly settlement was available.

The current design already distinguishes orderly settlement from catastrophic evidence loss. This observation concerns implementation sequencing.

**Minimal clarification**

Add the following to the Phase 0 orderly-close fixture:

> Healthy session-owned projections receive the authorized terminal settlement before their writers close. Failed projections terminate through the evidence-loss contract.

This requires no architectural amendment.

### B4-2 — Correct the GUI lifecycle section reference

**Severity — Low · Documentation only · Non-blocking**

**Evidence**

- `docs/design/dao.stream.browser.md:18–19`
- `docs/design/dao.gui.v2.md:85–97`
- `docs/design/dao.gui.event.v2.md:139–143`

The browser document cites `dao.gui.v2.md` §7 for foreign-surface lifecycle ownership.

The governing lifecycle definition is actually located in `dao.gui.v2.md` **§6**, specifically line 93. Section 7 begins at line 97 and concerns derived accessibility and unified focus.

`dao.gui.event.v2.md` §7 is correctly referenced.

**Failure mode**

An implementer following the section reference may overlook the authoritative attachment-generation ownership rule.

**Minimal clarification**

Change the two `dao.gui.v2.md` §7 references to §6 during the next editorial update.

---

## 4. Per-phase commissioning sign-off

| Phase | Decision | Commissioning basis |
|---|---|---|
| **Phase 0 — Protocol & Deterministic Mock** | **Approved** | Executable atomic admission, owned projections, authority separation, conservative gap handling, generation settlement, and authoritative replay. |
| **Phase 1 — G9 External Texture Realization** | **Approved** | Existing foreign-surface architecture, corrected sequence and request mapping, public renderer entry point, canonical CPU pixels, and incarnation fencing. |
| **Phase 2 — First Engine & SDL3** | **Approved** | Explicit backend selection, fail-closed policy requirements, canonical input routing, SDL3 prerequisites, and recovery gates. |
| **Phase 3A — Native GPU Providers** | **Approved** | Atomic resource adoption, pre-import abandonment, uncertain-acceptance pinning, fence-based retirement, and per-provider proof requirements. |
| **Phase 3B — Automation, Page Bridge & Alternate Handlers** | **Approved** | Principal-scoped authority, document-scoped references, bridge provenance, execution interruption, and deterministic takeover. |

### Commissioning order

```text
Phase 0 — Protocol & Mock
           │
           ▼
Phase 1 — G9 CPU Realization
           │
           ▼
Phase 2 — First Engine & SDL3
           │
           ├───────────────┐
           ▼               ▼
       Phase 3A         Phase 3B
       GPU Providers    Automation & Backends
```

The two Phase 3 workstreams have independently defined acceptance obligations. Automation over the CPU transport can proceed without requiring native zero-copy provider success.

### Phase 0 acceptance authority

The seven acceptance gates at `docs/design/dao.stream.browser.md:434–440` are sufficient to commission the portable implementation.

| Gate | Required evidence | Design status |
|---|---|---|
| 1 | Closed schemas and synchronous validation | Approved |
| 2 | Constructor rollback and startup cursor correctness | Approved |
| 3 | Atomic credits, byte retention, and conservative gaps | Approved |
| 4 | Principal authority and discharge-time revocation | Approved |
| 5 | Deduplication, precedence, and append correspondence | Approved |
| 6 | Orderly close and catastrophic termination over borrowed streams | Approved |
| 7 | Unified replay and explicit incomplete-order detection | Approved |

These gates should remain binding implementation acceptance criteria.

---

## 5. Verification block

| Item | Verified result |
|---|---|
| Artifact | `docs/design/dao.stream.browser.md` |
| Revision | r4 |
| Expected line count | 476 |
| Observed line count | **476** |
| Expected SHA-256 | `8eedcdc95c2449fb7efaf30b42df5a9c9f8f81f9c0f237e7f1ecc8ebcd16925f` |
| Observed SHA-256 | `8eedcdc95c2449fb7efaf30b42df5a9c9f8f81f9c0f237e7f1ecc8ebcd16925f` |
| Artifact identity | **Exact match** |
| Full artifact inspected | Yes, lines 1–476 |
| Governing specifications cross-checked | All five requested |
| Live source files cross-checked | All five requested |
| Repository files modified | **0** |
| Repository files created or deleted | **0** |
| Files staged | **0** |
| Builds or tests executed | **0** |

The working tree contained pre-existing changes. Initial and final `git --no-optional-locks status --porcelain` digests were identical:

```text
78c2919cb699420681564564f08c601e17d63027157a47af58c3f36589641d30
```

The artifact's line count and SHA-256 were independently rechecked at the end of the review.

The requested reviewer model identifier remains independently unverifiable from the available session metadata.

---

## Final ruling

**APPROVED FOR COMMISSIONING — all five phases.**

All seven r3 findings are resolved. The two remaining low-severity observations can be handled during implementation and routine editorial maintenance.

**No further architecture revision is required before commissioning Phase 0.**