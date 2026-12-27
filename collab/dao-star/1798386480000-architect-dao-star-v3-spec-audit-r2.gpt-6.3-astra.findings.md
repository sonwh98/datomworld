Completed-GMT: 2026-12-27 15:49:28 GMT
Completed-Local: 2026-12-27 22:49:28 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2b703-936e-78a0-87a0-30d73e7ef1f1

# Phase A Verification — Architect Sign-Off

**Disposition: HOLD — targeted documentation corrections required before commit.**

The Phase A reconciliation substantially implements the original architectural audit. The major topology, custody, publication, accessibility, and software-rendering corrections are present.

However, the applied amendments contain five remaining defects. Three affect normative behavior, and two concern terminology and specification precision.

## 1. Verification summary

| Severity | Remaining defects |
|---|---:|
| Critical | 0 |
| High | 1 |
| Medium | 3 |
| Low | 1 |
| **Total** | **5** |

| Verification area | Result |
|---|---|
| Governance and supersession | PASS |
| C-01–C-08 | 7 pass, 1 partial |
| G-01–G-10 | 7 pass, 3 partial |
| `star3-1`–`star3-5` acceptance tightening | 3 pass, 2 partial |
| Sibling amendment isolation | PASS |
| Historical provenance preservation | PASS |
| Existing inline-viewport ruling preservation | PASS |
| Tracked diff whitespace validation | PASS |
| Architect commit authorization | **WITHHELD pending corrections** |

## 2. Remaining defects

All specification paths below are relative to the reconcile worktree's `docs/design/` directory.

### R-01 — Virtualized row identity contradicts the new acceptance gate

| Field | Finding |
|---|---|
| Severity | **HIGH** |
| File:line | `dao.star.v3.md:193` ↔ `dao.html.md:112–113` |
| Audit reference | G-06, §10.3 |
| Required fix | Amend HTML's virtualized identity contract to distinguish stable logical row identity from positional layout indexing. |

V3 now explicitly requires:

> row identity is stable independent of visible row index

HTML still specifies:

> `[list-node-id row-index]` for virtualized rows

This is an unresolved cross-spec contradiction.

Consider a table containing rows A and B. A user selects A, and a sort operation moves B into A's former index. An index-keyed DOM representation can associate selection, focus, editing state, or delayed interaction with B.

That violates the new cross-peer behavioral model.

**Required amendment:**

- Virtualized row identity must use an application-supplied stable row identity or an equivalent stable semantic node identity.
- Row index remains a positional input for virtualization, measurement and ordering.
- Retained widget state remains keyed by `:gui/id`.
- Event dispatch remains keyed by the stable interaction target.
- Index-derived identity is permissible only when the declared dataset semantics guarantee that the index itself is stable identity.

Add a reorder fixture that verifies selection, focus, editing state and action attribution remain attached to the original logical row.

This correction belongs in `dao.html.md`. Preserve the v3 requirement.

---

### R-02 — Host realization terminals are incorrectly described as pure

| Field | Finding |
|---|---|
| Severity | **MEDIUM** |
| File:line | `dao.star.v3.md:36,116,160–166` ↔ `datom.world.abi.md:94–107`, `dao.postgraphics.v11.md:24,374–384` |
| Audit reference | C-02 |
| Required fix | Restrict purity to compiler transformations and pure terminal-state reducers. Explicitly classify physical host realization as effectful. |

The amended line 36 distinguishes local pure compilers and host realization terminals, then states:

> those are pure and composable over `dao.stream`

The classification is incorrect for physical realization.

The host terminal performs actual device submission, socket I/O, presentation and other external operations. Its portable planning or transition functions can be pure. Physical execution is explicitly effectful.

Section 4's implementation-category table correctly distinguishes the three execution categories, making the inconsistency particularly easy to resolve.

**Recommended replacement wording:**

> Local pure compilers are explicitly installed bindings that compose through `dao.stream`. Host realization terminals perform explicitly local effects and publish outcomes through `dao.stream`. Neither category is automatically executable or migratable on `yin.vm`.

Also retain the distinction between a pure scheduled transform and the driver that owns its handles, cursor advancement and publication.

---

### R-03 — Variable-height index construction has an incorrect complexity qualification

| Field | Finding |
|---|---|
| Severity | **MEDIUM** |
| File:line | `dao.star.v3.md:121,192` ↔ `dao.gui.v2.md:60–64`, `src/cljc/dao/gui/layout.cljc:112–119` |
| Audit reference | G-09, §10.2 |
| Required fix | Separate initial index construction cost from steady-state viewport work. |

Line 121 states:

> initial construction still evaluates the extent function (work proportional to the visible window plus overscan)

For an arbitrary `(estimate-extent i)` function, constructing an exact prefix-sum index for 100,000 items requires evaluating the relevant extents across the dataset unless independently supplied aggregates or another explicit estimation strategy are available.

Visible-window evaluation alone cannot establish an exact total extent for arbitrary unseen rows.

The `star3-2` gate at line 192 correctly qualifies logarithmic lookup and update as occurring after index construction. The explanatory paragraph undermines that qualification.

**Required complexity contract:**

| Operation | Expected complexity |
|---|---|
| Initial exact construction from arbitrary per-item extents | O(N) |
| Lookup after construction | O(log N) |
| Single extent update | O(log N), subject to the declared index structure |
| Visible-row realization | O(V + overscan) |
| Steady-state viewport lookup and realization | O(log N + V + overscan) |

An alternative lazy or estimated implementation is valid if its approximation, correction, anchor stability and invalidation semantics are explicitly specified.

Retain the qualified `<1 ms` benchmark gate.

---

### R-04 — The new event policy order applies pointer-specific validation to every modality

| Field | Finding |
|---|---|
| Severity | **MEDIUM** |
| File:line | `dao.gui.event.v2.md:165–174` ↔ `dao.gui.event.md:705–744,764–769,922–946`, `dao.html.md:123,142–148` |
| Audit reference | G-07, §10.1 |
| Required fix | Qualify validation and target resolution by event modality and capture lifecycle. |

The new §8.2 begins:

> For each input event the reducer applies, in order:

Its first step requires validation of terminal generation, coordinate space, input profile and frame.

That is appropriate for initiating a pointer interaction. Existing keyboard and text schemas do not universally carry all those fields.

The base event contract also permits a captured pointer's later packets to refer to an older frame under the established sequence and capture rules.

A universal implementation of the newly written step could therefore reject valid keyboard, text or captured-pointer events.

**Required amendment:**

Replace the first two steps with wording equivalent to:

1. Validate the event against its modality-specific schema and lifecycle requirements. Apply generation, coordinate-space, profile and frame checks where required. Preserve existing captured-pointer frame rules and keyboard/text focus validation.
2. Resolve the appropriate eligible target, active focus path or existing capture according to the event modality.

Retain the subsequent interception, scope, key-claim, default-navigation, dispatch and foreign-generation rules.

HTML parity should mean equivalent applicable policy semantics. It must not require synthesizing graphical frame evidence for DOM keyboard events.

---

### R-05 — HTML treats every semantic surface as an unsupported GPU node

| Field | Finding |
|---|---|
| Severity | **LOW** |
| File:line | `dao.html.md:104` ↔ `dao.star.v3.md:111,124–128,194` |
| Audit reference | G-04, G-05, §10.4 |
| Required fix | Separate native HTML surface-contributor lowering from unsupported visual-node fallback. |

The amended HTML lowering table groups `:gui/surface` with GPU-specific nodes and begins by requiring a `:dao.html/unsupported-gpu-node` diagnostic.

The same row subsequently permits `<canvas>`, `<svg>`, accessible summary tables and dual-attached slots.

A semantic surface with an approved SVG contributor can be fully supported by HTML. It should not automatically generate an unsupported-GPU diagnostic.

**Required amendment:**

Give `:gui/surface` a separate lowering-table row.

- A supported HTML contributor performs its declared semantic lowering.
- A mounted graphical interpretation uses the stable dual-attach slot.
- An unsupported required graphical realization produces the appropriate diagnostic and approved fallback.

Preserve existing `data-ignore-morph`, escaping, and attachment ownership rules.

---

## 3. Original audit verification ledger

### 3.1 Governance and contradictions

| Audit ID | Result | Verified amendment |
|---|---|---|
| Governance §2 | PASS | `dao.star.v3.md:3,15` establishes definitive topology while preserving foundational and ratified specialist contracts. |
| C-01 | PASS | `dao.star.v3.md:57–74,129,132–133` separates software realization from WGPU commands. |
| C-02 | **PARTIAL** | `dao.star.v3.md:36,158–166` introduces the three implementation classes correctly. R-02 remains. |
| C-03 | PASS | `dao.gui.md:3`, `dao.gui.v2.md:26–31,37,68–69` establish World output and preserve historical flat-frame provenance. |
| C-04 | PASS | `dao.gui.md:3`, `dao.star.v3.md:150` distinguish host-local functions from admissible portable representations. |
| C-05 | PASS | `dao.star.v3.md:118`, `dao.gui.v2.md:82`, `dao.html.md:106–108` establish shared style intent and exclusive HTML CSS lowering. |
| C-06 | PASS | `dao.star.v3.md:57–74,135–136` distinguishes direct semantic accessibility from confirmed geometry. |
| C-07 | PASS | `dao.star.v3.md:100` uses the four established BoxConstraints keys and preserves `:unbounded`. |
| C-08 | PASS | `dao.star.v3.md:106,150` corrects ABI references and closure custody terminology. |

### 3.2 Specification gaps

| Audit ID | Result | Verified amendment |
|---|---|---|
| G-01 | PASS | `dao.star.v3.md:137,193` requires agent intents to pass through the same serialized admission gate. |
| G-02 | PASS | `dao.star.v3.md:86` establishes grant observation, authoritative ingress ordering, occurrence recheck, pending publication retention and the session-fact barrier. |
| G-03 | PASS | `dao.star.v3.md:87,183` defines the fenced migration cut, excluded local resources and distinct `O`/`K` identities. |
| G-04 | PASS | `dao.star.v3.md:124–126` requires separate manifests, restricted UAST admission, typed refusal and sealed-revision custody. R-05 concerns HTML's realization classification. |
| G-05 | **PARTIAL** | `dao.star.v3.md:94,111` correctly resolves portal sugar and semantic versus foreign surfaces. R-05 remains in HTML. |
| G-06 | **PARTIAL** | `dao.star.v3.md:102` correctly separates action declarations and invocations. R-01 remains in virtualized HTML identity. |
| G-07 | **PARTIAL** | `dao.gui.event.v2.md:147–185` and `dao.html.md:123` establish the policy algorithm. R-04 requires modality-specific qualification. |
| G-08 | PASS | `dao.star.v3.md:116` correctly allocates driver-owned stages, finite Flow v2 evaluation and live Flow v1 topology. |
| G-09 | PASS WITH CORRECTION | `dao.star.v3.md:93,105,118–121` supplies visibility, editing and dependency rules. R-03 corrects the associated complexity claim. |
| G-10 | PASS | `dao.star.v3.md:41–43,191` correctly identifies five stages and includes CLJD. |

The publication and mobility amendments are especially important. I confirm that the revised text does not introduce a second application authority, make terminal state migratable, or equate independent observer cursors with an authoritative input order.

### 3.3 Slice acceptance gates

| Slice | Result | Verification |
|---|---|---|
| `star3-1` | PASS subject to R-04 | Behavioral arrow-key acceptance, nested traps, capture handling, foreign generations, HTML parity and all four runtimes are included. |
| `star3-2` | **PARTIAL** | Benchmark environment and post-construction complexity are properly qualified in the gate. Correct the conflicting construction description in R-03. |
| `star3-3` | **PARTIAL** | Syntactic-expansion scope, shared style intent, stable row identity and admitted agent actions are included. The HTML row-key contradiction remains. |
| `star3-4` | PASS subject to R-05 | Separate CPU/GPU interpretation, declared parity fixtures, sealed revisions and texel-mapping parameters are included. |
| `star3-5` | PASS | Genuine dual attachment, non-Clojure application execution, admitted UI pass, same-occurrence race, stale replay, fenced transfer and recovery are included. |

## 4. Sibling amendment isolation

I inspected the actual diff of the four tracked sibling specifications.

| File | Additions | Deletions | Isolation assessment |
|---|---:|---:|---|
| `dao.gui.md` | 2 | 0 | Surgical alignment note. Historical body preserved. |
| `dao.gui.v2.md` | 6 | 4 | Changes confined to output contract, cache description and theme ownership. |
| `dao.gui.event.v2.md` | 41 | 1 | New policy section and existing slice-plan heading renumbering. |
| `dao.html.md` | 8 | 1 | Changes confined to alignment, surface lowering, styling and focus policy. |
| **Total** | **57** | **6** | **PASS** |

### Historical rulings

**`dao.gui.v2.md` §9 — PASS.**

The inline viewport ruling is untouched. Its embedded scene roots, scoped children and identity-bearing geometry contract remain intact.

**`dao.gui.event.v2.md` §9 — PASS.**

For precision, this document previously ended with §8, the slice plan. The editor inserted a new focus/interception §8 and renumbered the existing slice plan to §9. Its acceptance-gate content is unchanged.

The editor's checklist mentions an untouched §9 inline-viewport ruling under the Event v2 entry. That ruling belongs to GUI v2. This is a checklist attribution error and does not require another specification change.

### Cross-reference integrity

The new references to:

- Event v2 §8
- GUI v2 §9
- Postgraphics v11 §§2.1.1, 2.1.2, 3.2.1, 4.1, 5.0 and 9
- HTML §3.1 and §4
- `datom.world.abi.md` §§3, 6–7

resolve to the intended specification sections.

No broken local Markdown document reference was identified in the five reviewed specifications.

## 5. Worktree and landing verification

Verified worktree:

```text
/Users/sto/workspace/datomworld-dao-star-v3-reconcile
```

Verified branch and base:

```text
docs/dao-star-v3-reconcile
411ad5885
```

The documentation editor's provenance explanation is accurate. `dao.star.v3.md` is untracked in the reconciliation worktree and therefore absent from ordinary `git diff` output.

I compared its actual contents directly against the original main-workspace document.

The tracked specification diff passes `git diff --check`. No source or test changes appeared in worktree status.

The untracked `collab/` files are orchestration artifacts. They are outside the five-document specification landing scope.

**Landing caution:** The eventual commit must explicitly include the new `docs/design/dao.star.v3.md`. Committing tracked modifications alone would omit the definitive specification.

## 6. Required correction scope

The outstanding corrections can be completed within three documents.

| Document | Required corrections |
|---|---|
| `dao.star.v3.md` | R-02 host realization purity, R-03 index construction complexity |
| `dao.gui.event.v2.md` | R-04 modality-specific event validation |
| `dao.html.md` | R-01 stable virtualized identity, R-05 semantic surface support classification |

No further change is required to `dao.gui.md` or `dao.gui.v2.md` for this review.

There is no need to reopen the foundational architecture, revise the UCF contracts, amend Flow v1, or change the Postgraphics execution model.

## 7. Final Architect ruling

**HOLD — R-01 through R-05 require correction before Phase A commit sign-off.**

The reconciliation is substantially complete. The five remaining defects are narrow enough for a surgical documentation follow-up.

The highest-priority correction is R-01 because the current HTML identity rule can invalidate the newly established cross-peer selection and action semantics after a reorder.

I am withholding **CONFIRM: CLEAN** until these corrections are applied and verified.

No files were edited. No code or tests were changed or executed. No commit, push, or merge was performed.
