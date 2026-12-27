Completed-GMT: 2026-12-27 10:22:17 GMT
Completed-Local: 2026-12-27 17:22:17 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: pending

# Architecture Review — `dao.star.v3.md`

**Role:** Lead System Architect  
**Disposition:** RATIFY WITH AMENDMENTS  
**Scope:** Read-only cross-specification audit and Peer View A proposal reconciliation.

## 1. Executive Summary

`dao.star.v3.md` is architecturally coherent in its central thesis. A shared semantic UI representation, independently attached interpreters, pure compilation stages, and separate execution terminals follow naturally from the foundational architecture of `datom.world`.

**Retain v3 as the definitive application architecture.** Preserve the existing ratified custody, lineage, presentation, and stream contracts beneath it.

I identified the following findings across v3 and its sibling specifications.

| Severity | Contradictions | Specification gaps |
|---|---:|---:|
| Critical | 0 | 0 |
| High | 3 | 4 |
| Medium | 3 | 5 |
| Low | 2 | 1 |
| **Total** | **8** | **10** |

These counts exclude implementation backlog and the separate Peer View A proposal corrections.

The most consequential findings are:

1. **The software terminal topology contradicts Postgraphics v11.** CPU and Canvas peers must remain independent of the WGPU command stream.
2. **The polyglot execution claim exceeds the existing Yang contract.** A pure stream transformer is not automatically a portable `yin.vm` program.
3. **Direct agent writes create an authority ambiguity.** They must participate in the same application admission and occurrence-serialization rules as human actions.
4. **The existing GUI specifications retain incompatible historical output contracts.** Their flat-frame and target-specific rendering obligations need explicit retirement.
5. **The proposed Peer View A action bridge can misattribute captured gestures to successor occurrences.** This is a concrete correctness defect in the proposal.
6. **The proposed geometry adapter contains an incorrect affine coefficient mapping.** It also overlooks an existing inverse-homography fallback.

No fundamental redesign is necessary. The corrections are concentrated at representation, admission, ownership, and acceptance boundaries.

---

## 2. Authority and review methodology

The Owner's declaration makes v3 definitive for application architecture. It does not implicitly repeal foundational axioms or previously ratified custody protocols.

I applied the following precedence.

| Authority | Governs |
|---|---|
| `datom.world.md`, `datom.world.abi.md` | Foundational invariants, interpretation, state, portability, host custody |
| `dao.star.v3.md` | Unified application architecture, semantic UI topology, new application capabilities |
| Ratified specialist contracts | Stream operations, UCF admission, leases, presentation evidence, compiler admission |
| Earlier GUI, HTML and Star specifications | Existing semantics preserved unless superseded by v3 |
| Peer View A proposal | Candidate implementation design subordinate to all preceding contracts |
| Existing source | Evidence of implementation status, naming, and migration cost |

There is a small governance inconsistency already present in `dao.star.v3.md:3–13`. The document identifies itself as proposed and lists sibling specifications in precedence order without explaining which contracts v3 supersedes.

**Recommendation:** Mark v3 definitive for application topology and explicitly distinguish inherited specialist contracts from superseded implementation descriptions.

All following specification references are relative to `docs/design/`. Source references are relative to `src/cljc/`.

---

# 3. Contradictions and detailed findings

## 3.1 High-severity contradictions

| ID | Severity | File:line | Invariant / evidence | Recommended correction |
|---|---|---|---|---|
| C-01 | HIGH | `dao.star.v3.md:61–64,119` ↔ `dao.postgraphics.v11.md:244,268` | V3 describes GPU and software terminals executing logical WGPU commands. V11 explicitly requires software, CPU oracle, and Canvas peers to consume Layer 1 independently. | **Correct v3.** Separate WGPU compilation/execution from independent software lowering and paint execution. |
| C-02 | HIGH | `dao.star.v3.md:34,104,142–159` ↔ `yang.preludes.md:92–95,299`, `yang.scheme.md:45–55,72`, `dao.postgraphics.v11.md:108–110,297–315` | V3 universally equates pure Yang stream transformers with executable `yin.vm` programs. Yang permits locally installed compiler bindings and distinct compilation, admission, publication, and execution layers. | **Correct v3.** Define VM-executable passes as an admitted portable implementation class. Preserve local pure compiler bindings and explicitly identify migration eligibility. |
| C-03 | HIGH | `dao.star.v3.md:35,48–58,131–136` ↔ `dao.gui.md:97–101,396`, `dao.gui.v2.md:23–28,67,80,89–93`, `dao.postgraphics.v11.md:112–123,486` | Historical GUI contracts still prescribe flat frame output, target operations, persistent GPU target metadata, and direct drawing operations. V3 requires a target-independent semantic UI boundary followed by separate realization. | **Amend GUI siblings.** Make semantic UI the shared boundary, measured World the visual compiler output, and physical resource management a downstream responsibility. Preserve historical flat-frame descriptions as migration provenance. |

### C-01 — Correct terminal topology

The intended topology should be:

```text
Stage 2 — Semantic dao.gui
             │
             ├── Visual interpretation
             │       │
             │       └── Layer 1 World
             │              │
             │              ├── yang.postgraphics.wgpu
             │              │       └── dao.nao.wgpu → GPU
             │              │
             │              ├── yang.postgraphics.software
             │              │       └── CPU oracle / Canvas
             │              │
             │              ├── interaction candidate
             │              └── accessibility interpretation
             │
             ├── dao.html → HTTP/SSE → DOM
             │
             └── Independent semantic observers
```

WGPU and software have separate compilation and execution contracts. They may share definitions, source identities, clocks, and parity fixtures.

The source confirms this distinction at `yang/postgraphics/software.cljc:1–24`. Its projection consumes semantic World occurrences and assesses coverage before publishing paint operations.

### C-02 — Polyglot execution requires an explicit portability envelope

The following statements are individually valid:

- Yang frontends can compile supported languages to Yin UAST.
- Pure compiler stages can communicate through streams.
- Portable pipeline stages can be implemented as admitted Yin programs.
- An application can compose passes implemented in different languages.

Their combination does not establish universal VM executability.

For example:

- `yang.scheme.md:49` describes independent reader, expander, lowerer and publication interpreters.
- `yang.preludes.md:93–94` keeps compilation, artifact admission, linking and VM execution separate.
- `dao.postgraphics.v11.md:108–110` permits pinned portable `.cljc` generators under a restricted UAST admission model.
- `yang/stage.cljc:7–21` already supports an explicitly local pure transform with driver-owned stream handles and cursors.

V3 should distinguish three implementation categories.

| Category | Execution | Portable representation |
|---|---|---|
| Admitted Yin pass | `yin.vm` | Verified UAST/module address, manifest and admitted continuation state |
| Local pure compiler | Installed local binding | Manifest, revision, input/output data and derivation |
| Host realization | Explicitly local terminal | Effect requests, outcomes, capabilities and lifecycle facts |

This preserves the polyglot objective without creating a new FFI or assuming that installed host implementations can migrate.

### C-03 — GUI migration direction

The implementation has already moved beyond parts of the written GUI specifications.

`dao/gui/compiler.cljc:1577–1597` exposes:

```clojure
(compile form props db capabilities)
(compile form props db capabilities cache-in)
(compile form props db capabilities cache-in opts)
```

Its result contains `:world`, `:cache-out` and `:diagnostics`, with the cache omitted in the four-argument form.

`dao/gui/compiler.cljc:2383–2403` explicitly describes measured World production.

Consequently, changing v3 to restore the old `:frame` contract would reverse an existing architectural migration. Update `dao.gui.md` and `dao.gui.v2.md` instead.

---

## 3.2 Medium-severity contradictions

| ID | Severity | File:line | Invariant / evidence | Recommended correction |
|---|---|---|---|---|
| C-04 | MEDIUM | `dao.star.v3.md:34,109,134,158` ↔ `dao.gui.md:384`, `dao.gui.v2.md:60–62`, `dao.html.md:107–108`, `datom.world.abi.md:46–52` | GUI v1 calls function components portable. GUI v2 and HTML correctly restrict host functions to local compilation. V3's identical cross-language data claim cannot include those functions. | **Amend GUI v1 and clarify v3.** Portable forms carry data, component addresses, or admissible VM representations. Locally installed functions remain supported within a compiler invocation. |
| C-05 | MEDIUM | `dao.star.v3.md:106,169` ↔ `dao.gui.v2.md:80`, `dao.html.md:88–101,124` | The older GUI styling model lowers tokens directly to graphics operations. V3 introduces shared pseudo-class semantics while HTML owns validated CSS realization. | **Amend GUI v2.** Introduce shared style resolution semantics with separate graphics-token and HTML/CSS lowerers. Keep CSS construction exclusively in HTML. |
| C-06 | MEDIUM | `dao.star.v3.md:53–58,121` ↔ `dao.gui.v2.md:99–118`, `dao.postgraphics.v11.md:244,269–273` | The diagram places platform accessibility bridges among direct Stage 2 observers. Existing accessibility contracts require confirmed geometry for screen bounds and spatial interaction. | **Correct v3.** Permit direct semantic accessibility observation, while platform geometry-dependent accessibility joins confirmed presentation evidence. |

C-06 does not prohibit AI agents from understanding controls before graphical presentation. It prevents a platform accessibility bridge from reporting speculative screen locations.

---

## 3.3 Low-severity contradictions and terminology defects

| ID | Severity | File:line | Invariant / evidence | Recommended correction |
|---|---|---|---|---|
| C-07 | LOW | `dao.star.v3.md:88` ↔ `dao.gui.v2.md:45–50`, `dao.html.md:93` | `:min/max-width` and `:min/max-height` denote different Clojure keywords from the four established BoxConstraints keys. | **Correct v3.** Spell out `:min-width`, `:max-width`, `:min-height`, `:max-height`. Preserve `:unbounded`. |
| C-08 | LOW | `dao.star.v3.md:94,134` ↔ `datom.world.abi.md:46–52,94–148`, `dao.gui.v2.md:62` | The negative contract's generic reference to closures crossing streams is broader than the ABI's actual restriction. The abbreviated `abi.md` reference is also inconsistent with the governing filename. | **Correct v3.** Explicitly exclude host closures and inadmissible executable values. Permit admissible portable plain-data closures and continuations under custody rules. Use `datom.world.abi.md`. |

---

# 4. High-priority specification gaps

These findings are separated from contradictions because v3 has not explicitly repealed the existing governing rules. The risk comes from underspecified composition.

## 4.1 High-severity gaps

| ID | Severity | File:line | Invariant / evidence | Recommended correction |
|---|---|---|---|---|
| G-01 | HIGH | `dao.star.v3.md:68,90,121,169,171` ↔ `dao.star.md:50–64,88–98`, `dao.html.md:44,161–169`, `dao.star.mode2.md:71` | Direct agent datom writes could bypass action admission, occurrence arbitration and consequential-write fencing. | Require an authoritative application-input interpreter for protected transitions. Agents submit data intents through the same admission contract. |
| G-02 | HIGH | `dao.star.v3.md:42–52,74–75,159,171` ↔ `dao.star.md:52–64,106–110`, `dao.html.md:161–169,184–207` | Stage 0 publication is not explicitly ordered against session facts, grants and successor publication. | State the publication barrier and serialize consumption per lineage across every peer. |
| G-03 | HIGH | `dao.star.v3.md:75,159,171` ↔ `dao.star.mode2.md:56–71`, `dao.star.md:124–153`, `yang.scheme.md:72` | Stage 0 migration is described without identifying the portable cut, continuation eligibility, input ownership transfer or pending-output treatment. | Define migration as a fenced transfer at an admitted park. Preserve local Stage 3/4 state and explicitly rebind authorized descriptors. |
| G-04 | HIGH | `dao.star.v3.md:112–115,145–155,170` ↔ `dao.postgraphics.v11.md:71–110,206–208,297–321` | The example contributor binding does not encode semantic validation, role-checked lowering, target support, execution authority or sealed-revision custody. | Require separate verified semantic and lowering manifests, explicit coverage checks, typed refusal, and revision ownership. |

### G-01 — Direct agent writes

The phrase **“direct agent datom writes”** at `dao.star.v3.md:169` is the most dangerous ambiguity in the document.

A permissible interpretation is that an agent appends an application intent expressed as datoms, which an authorized interpreter admits and applies.

An impermissible interpretation is that the agent mutates canonical application state or writes a successor without passing the same gate as GUI input.

The recommended topology is:

```text
Peer A gesture ─────┐
Peer B HTTP action ─┼──→ admitted intent stream
Peer C agent intent ┘             │
                                  ▼
                      serialized application owner
                                  │
                       occurrence / custody check
                                  │
                          domain transition
                                  │
                        published successor
```

Independent domain streams may retain their own explicit transaction authorities. Any transition claiming Star occurrence or lineage guarantees must pass Star admission.

### G-02 — Publication linearization

Carry the existing Mode 1 guarantees into the v3 composition.

1. Obtain a live lineage grant before consumption or projection.
2. Serialize input by an explicit authoritative ingress order.
3. Recheck the public occurrence at consumption time.
4. Run the admitted continuation once.
5. Retain a pending successor across budget yields and publication backpressure.
6. Append its lineage fact and observe `:dao.stream/ok`.
7. Only then publish UI bearing the successor token.
8. Reproject stale requests without continuation advancement.

For a dual-attached application, independent peer cursors do not themselves establish a common input order. Separate ingress streams require an explicit merger and ordering rule.

The session-facts and lineage-lease media must retain complete history. Evicting UI snapshots cannot replace those media.

### G-03 — Mode 2 migration

V3's central conclusion is correct. Migrating Stage 0 does not require migrating Stage 3 or Stage 4.

The missing qualification is that the migration boundary must exclude:

- Live host stream handles.
- Device writers and native resources.
- Local compiler bindings.
- Unadmitted closures and task-local continuation values.
- Terminal-local input arenas and presentation attempts.
- Host-local leases and writable buffers.

The carried state must preserve or reconstruct the necessary application cursor positions, continuation data, verified code dependencies and pending publication evidence.

`dao.star.mode2.md:56–59` also requires ordinary source dispatch to stop before lift. Input during the unheld interval remains subject to holder and expiry rules.

Public occurrence `O` and custody occurrence `K` remain distinct. Ordinary Mode 1 sessions must never manufacture `K`.

The v3 acceptance gate should exercise a migration while both graphical and HTML peers remain attached, including a delayed old-holder proposal and an input arriving during transfer.

### G-04 — Contributors, shaders and sealed pixels

V3's symbolic surface proposal is compatible with v11 if implemented through the existing admission model.

| Concern | Correct owner |
|---|---|
| Semantic surface identity, intent and domain references | `dao.gui` |
| Observable visual meaning and validation | Layer 1 semantic profile |
| Typed pixel computation definition | Addressed, admitted Yin UAST |
| CPU evaluator and WGSL generator | Verified Layer 2 bindings |
| Sealed pixel revision production | Explicit producer with single-owner assembly |
| Physical texture, sampling and upload plan | Target lowerer and device custodian |
| GPU completion and resource retirement | `dao.nao.wgpu` custody |
| Web fallback | `dao.html` |

The word “closure” in v3 must not weaken v11 §2.1.2. That section rejects captured functions, indirect calls, effects, recursion and unproven indexing.

`[field-id tick]` identifies a revision within its declared scope. It does not independently establish a portable content address or authority to access a local buffer.

Retain the following v11 rules:

- Seal by ownership transfer with writable aliases revoked, or immutable copy.
- Materialize canonical content identity before authoritative use or replication.
- Publish GPU-produced revisions after successful completion.
- Reuse backing storage only after all readers and leases retire.
- Quarantine uncertain submissions.
- Backpressure when no safe buffer is available.

V11 §3.2.1 currently describes physics. Generalizing its revision protocol to arbitrary pixel producers is a legitimate extension. V11 should document this explicitly without making `dao.engine` the mandatory producer of all pixel data.

---

## 4.2 Medium- and low-severity gaps

| ID | Severity | File:line | Invariant / evidence | Recommended correction |
|---|---|---|---|---|
| G-05 | MEDIUM | `dao.star.v3.md:80–83,88–99,112` ↔ `dao.gui.v2.md:89–93,144–152,312–333`, `dao.postgraphics.v11.md:155–156` | `:gui/portal` appears in Stage 1 but has no Stage 2 definition. Custom semantic surfaces and foreign surfaces have different lifecycle obligations. | Define the canonical result of each expansion. Specify whether `:gui/portal` is syntax sugar for a viewport or a distinct primitive. |
| G-06 | MEDIUM | `dao.star.v3.md:90,121,169` ↔ `dao.gui.md:205–216,228–236`, `dao.html.md:96–106,131–143` | Action declaration, binding, event dispatch and invocation are not distinguished. | Define `:dao.ui/action` as a declarative command definition and provide a separate qualified invocation contract. Preserve node, widget, action and occurrence identities. |
| G-07 | MEDIUM | `dao.star.v3.md:94–98,167` ↔ `dao.gui.event.v2.md:73–75,131–143`, `dao.html.md:110–116,135–141` | New focus and interception policies do not specify priority, nested scopes, capture behavior or fallback on invalid restoration. | Amend Event v2 and HTML with one deterministic policy algorithm. |
| G-08 | MEDIUM | `dao.star.v3.md:104,145–159` ↔ `dao.stream.flow.v2.md:46–50,152–156,178–180,199–203`, `dao.postgraphics.v11.md:317–321,356–358` | `yang.stage` and `dao.stream.flow` are named without distinguishing finite unary evaluation, generic stage drivers and live multiplexer graphs. | Explicitly select Flow v2 for finite compilation and Flow v1 for live multi-port composition. Preserve driver-owned scheduling. |
| G-09 | MEDIUM | `dao.star.v3.md:81,93,106–109,168–169` ↔ `dao.gui.v2.md:60–67,73–81`, `dao.gui.event.v2.md:78,100` | Visibility, measurement dependencies, pseudo-state, editing boundaries and extent-index invalidation are incomplete. | Specify cache dependencies, editing lifecycle, visibility semantics and state precedence across peers. |
| G-10 | LOW | `dao.star.v3.md:39–68,167–171` ↔ `dao.stream.flow.v2.md:170–176`, `dao.postgraphics.v11.md:527–529`, `dao.star.mode2.md:79` | The document calls Stage 0–4 a four-stage pipeline, and `star3-1` omits CLJD from its portability gate. | Rename the section to five stages, or explicitly classify Stage 0 separately. Add CLJD to shared conformance gates. |

---

# 5. Schema and ownership reconciliation

## 5.1 Semantic surface and World surface are different concepts

**Finding:** No literal key collision exists between `:gui/surface` and `:view/surface`.

The implementation establishes the current meaning of the latter:

- `dao/postgraphics/world.cljc:1881` admits `:identity`, `:extent`, and `:scale`.
- `dao/postgraphics/world.cljc:1906` requires identity and extent.
- `dao/postgraphics/world.cljc:1980` associates the kind with foreign-surface support.
- `dao/gui/compiler.cljc:2297,2335` emits existing World surface nodes.

The separate `gui.v2.semantic-coverage.ruling.md:205–208` further documents foreign-surface representation.

Recommended mapping:

| Semantic form | Visual interpretation |
|---|---|
| `:gui/foreign-surface` | `:view/surface` with foreign lifecycle and interaction metadata |
| `:gui/viewport-3d` | `:view/portal` with explicit or embedded scene |
| `:gui/diegetic-3d` | `:scene/panel` |
| `:gui/surface` with vector contributor | Existing vector definitions |
| `:gui/surface` with pixel contributor | Admitted image/field interpretation |
| `:gui/surface` with procedural geometry | Admitted scene or vector definitions |
| `:gui/portal` | Requires explicit v3 definition |

A generic custom widget must not acquire foreign-application attachment generations merely because its presentation is a rectangular surface.

The inline viewport ruling in `dao.gui.v2.md:312–333` remains binding. Inline geometry is structurally reachable through the portal's children, with scoped references preserving identity.

## 5.2 Action registry versus invocation

No governing sibling specification establishes `:dao.star/action` as the canonical registry key. That key is introduced in the Peer View A proposal.

V3 establishes `:dao.ui/action` as a registry concept.

The existing Mode 2 local controller already specifies this input envelope at `dao.star.mode2.md:13`:

```clojure
{:dao.star/occurrence O
 :dao.star/input v}
```

A compatible application-level design would be:

```clojure
;; Definition
{:dao.ui/action
 {:action/id :inventory/increment
  :label "Increment"
  :enabled? true}}
```

```clojure
;; Invocation
{:dao.star/occurrence O
 :dao.star/input
 {:action/id :inventory/increment
  :node-id :btn/inc
  :arguments {}}}
```

These examples illustrate the recommended separation. They are not existing ratified schemas.

Preserve four different identities:

| Identity | Meaning |
|---|---|
| `:gui/id` | Retained widget state |
| `:node-id` | Interaction target |
| `:action/id` | Semantic command |
| `:dao.star/occurrence` | One-shot application advancement |

An application resolves enabled state and applicable authority at admission. Client-supplied action definitions and enabled flags cannot grant execution permission.

## 5.3 Focus, interception and interaction policies

The following additions are legitimate extensions of Event v2.

| V3 key | Existing relationship | Required amendment |
|---|---|---|
| `:focus/consumes-keys` | Extends focused keyboard dispatch | Specify key normalization and claim priority |
| `:focus/cycle-root` | Extends `:focus/scope` | Define nested focus-cycle membership |
| `:focus/trap?` | Restricts traversal | Apply before allocating Tab and spatial candidates |
| `:focus/default?` | Adds initial focus policy | Define deterministic resolution for multiple defaults |
| `:focus/restore-id` | Extends focus restoration | Define identity type and fallback when absent |
| `:event/intercept` | Extends path routing | Define capture-phase behavior and precedence |
| `:scroll/can-scroll` | Already specified | Preserve existing wheel selection |

Recommended deterministic evaluation order:

1. Validate terminal generation, coordinate space, input profile and frame.
2. Resolve eligible interaction path or existing capture.
3. Apply applicable interception policies.
4. Restrict candidates to the active modal and focus scope.
5. Evaluate focused key claims and scoped action bindings.
6. Perform default traversal or spatial navigation if unclaimed.
7. Emit semantic dispatches and explicit effects.
8. Forward to foreign targets only under a current attachment generation.

Retain the existing portable focus ordering from `dao.gui.event.v2.md:133` and `dao.html.md:112–116`.

HTML must continue to avoid direct mapping of negative focus orders to negative `tabindex`.

A nested modal needs explicit push, dismissal and restoration behavior. A disappearing restore target should select a deterministic fallback within the newly active scope.

Interception must also define behavior for a pointer already captured before a modal appeared. Existing capture cannot silently be reassigned to a different interaction path. Cancellation, where required, needs an explicit transition.

## 5.4 Stage 1 expansion and `dao.gui.compiler`

The separation in v3 is sound.

`datom.world.md:76` requires expansion upstream of evaluation. `yang.scheme.md:21–49` provides a suitable architecture for separate expansion interpreters.

The appropriate ownership is:

```text
Application Hiccup / DSL
          ↓
Versioned expansion passes
          ↓
Canonical semantic GUI
          ↓
Target-specific interpretation
```

The `star3-3` requirement of zero compiler-core changes is valid for ergonomic containers reducible to already admitted primitives.

It is too broad if applied to genuinely new semantic primitives, canonical interaction metadata or functionality for which no downstream interpretation exists.

For example, `:gui/split-pane` can expand structurally while still depending on a new action binding and divider-state model. Its syntax need not enter the compiler kernel.

Distinguish:

- New syntax over existing semantics.
- New semantic capability.
- New target realization.

Versioned expansion passes should address the first category. New semantic capabilities require explicitly admitted contracts in the latter two layers.

## 5.5 Theme and pseudo-class lowering

V3's shared styling pass can coexist with HTML's exclusive CSS ownership.

Recommended split:

```text
Theme definitions + semantic state
               ↓
Shared cascade and precedence rules
               ↓
        Resolved style intent
          ┌────┴────┐
          ↓         ↓
 Visual tokens    HTML CSS lowering
```

A browser-native `:hover` can be derived from browser interaction without sending every hover through Stage 0.

The acceptance gate should compare equivalent semantic state and resolved tokens under identical input fixtures. Pixel-identical CSS and GPU layout across different font engines is not an established guarantee.

HTML retains the escaping and CSS validation obligations of `dao.html.md:120–125`.

## 5.6 Flow v1, Flow v2 and `yang.stage`

There is no inherent contradiction among the three mechanisms.

| Workload | Appropriate mechanism |
|---|---|
| Reader, expander or lowering interpreter with explicit outbox | `yang.stage` |
| Finite static compilation | Flow v2 `pipe` and `evaluate` |
| Finite artifact validation | Flow v2 settlement plus consumer validation |
| Live surface, observation, cadence and device facts | Flow v1 graph lifecycle |
| Application feedback through events | Explicit live stream topology |
| Remote execution and resource custody | Dedicated stream adapters and custody interpreters |

`dao.stream.flow.v2.md:180` expressly excludes incremental evaluation, feedback, multiple inputs and multiple outputs from its linear batch surface.

The implementation corroborates this division at `yang/postgraphics/wgpu/composer_flow.cljc:5–10`.

The prior proposal's Flow split should therefore be retained.

---

# 6. Foundational invariant audit

## 6.1 Axioms

| Axiom | Verdict | Evidence and qualification |
|---|---|---|
| 1. Everything is a Stream | PASS | `dao.star.v3.md:42–68,104,142–158` establishes stream composition. Preserve explicit local host bindings under `datom.world.md:44–48`. |
| 2. Interpretation Creates Semantics | PASS | Independent semantic, graphical, HTML and agent interpretations match `datom.world.md:50–60,75–78`. |
| 3. Code and State are Datoms | PASS WITH QUALIFICATION | V3's canonical UI and program representations are compatible with `datom.world.md:21,36–38`. Domain-specific datoms remain distinct from executable UAST datoms. |
| 4. Everything is a Continuation | PASS WITH QUALIFICATION | Stage state is explicit at `dao.star.v3.md:159`. Actual migration remains subject to continuation admission, local resource ownership and the UCF portability envelope. |

## 6.2 Non-negotiable invariants

| Invariant | Verdict | Required safeguard |
|---|---|---|
| No hidden global state | PASS | Inject immutable catalogs, themes, keymaps, budgets, clocks and capabilities. |
| No implicit control flow | PASS WITH QUALIFICATION | Specify action ordering, contributor selection, failure handling and migration cutover explicitly. |
| No callbacks | PASS WITH QUALIFICATION | `DocumentFilter`, `NavigationFilter` and expansion hooks must be pure transforms or addressed definitions. Host callbacks deposit facts and return. |
| No shared mutable state | PASS | Immutable application state, immutable caches and single-owner buffer assembly are compatible. |
| No layer collapsing | AMEND | Resolve C-01 through C-06. Preserve distinct semantic, compiler, custody and execution contracts. |
| No assumed graphs | PASS WITH QUALIFICATION | Declare ordered children, references, dependencies, stream ports and contributor requirements explicitly. |
| Unitarity | PASS WITH QUALIFICATION | Preserve source forms, UAST and derivation identities across lowering. Retention of derived snapshots must never become deletion of authoritative history. |

The foundations also contain the seventh non-negotiable requirement of unitarity at `datom.world.md:32`. It is relevant to this audit even though the requested checklist named the first six invariants.

### Derive, don't persist

V3 remains compatible with `datom.world.md:99–107` under the following interpretation.

| Fact | Appropriate treatment |
|---|---|
| Authored divider ratio | Persist when it represents user choice |
| Authored action declaration | Persist when it defines application behavior |
| Selection anchor and lead | Retain when they cannot be reconstructed from selected membership |
| Column reorder and width preferences | Retain as authored interaction state |
| Hover path | Derive from the event reducer |
| Current focus membership | Derive from scope declarations and active state |
| Presented bounds | Derive from confirmed geometry |
| Resolved style cascade | Cache as an evictable derivation |
| Variable-height prefix index | Cache as an evictable derivation |
| GPU resources and pipeline revisions | Keep under target custody |
| Semantic UI snapshot | Publish as a replaceable projection of retained authoritative inputs |

Persisted divider ratios are not inherently violations. They represent information when the user selected the ratio.

Conversely, persisting both authored widths and independently authoritative derived layout widths would duplicate authority.

### ABI custody

The negative contract at `dao.star.v3.md:125–136` is directionally correct.

The following distinctions must remain explicit:

- Host functions may be installed locally.
- A host function reference cannot cross a trust boundary.
- An admissible plain-data VM closure may cross under the appropriate custody procedure.
- A manifest address is a reference and does not grant execution authority.
- A stream descriptor identifies reachability and does not independently authorize access.
- A host event deposits data and invokes no application code.
- Physical operations produce explicit outcomes.

These follow `datom.world.abi.md:21–23,46–52,94–148`.

---

# 7. Peer View A proposal reconciliation

For this section, **P** denotes:

`collab/dao-postgraphics/1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md`

## 7.1 Overall disposition

**Retain the proposal as an implementation plan after amendment.**

Its central stream boundary, independent cursors, static settlement gate, presentation gate, explicit local capabilities and bounded live composition are sound.

It should no longer be treated as the source of application architecture. V3 now owns that responsibility.

## 7.2 Reconciliation matrix

| ID | Proposal | V3 / governing evidence | Disposition |
|---|---|---|---|
| P-01 | `P:25,38–65` — complete semantic snapshots | `dao.star.v3.md:48–52,158`, `datom.world.md:36–38,48` | Retain complete replacement snapshots as a representation of canonical semantic facts. Specify a lossless mapping to datoms. |
| P-02 | `P:62–65` — snapshots preferred over EAVT | `dao.star.v3.md:72,158`, `dao.postgraphics.v11.md:56,284` | Correct terminology to `[e a v t m]`. Raw datom batches can also express complete replacements. Deltas and datom shape are independent decisions. |
| P-03 | `P:70–73` — VM or arbitrary projector emits final snapshot | `dao.star.v3.md:42–50,78–83` | Place domain projection upstream of Stage 1. Publish Stage 2 only after canonical expansion and validation. |
| P-04 | `P:72` — session-fact publication gate | `dao.star.v3.md:74–75`, `dao.star.md:52–64,110` | Retain and strengthen with grant observation, direct-handle freshness, serialized consumption and lease-bound checks. |
| P-05 | `P:79–84` — fixed ring capacity and mandatory oldest anchor | `dao.star.v3.md:52,159`, `dao.postgraphics.v11.md:242,284–289` | Retain oldest-plus-bounded-drain as a sensible initial attachment policy. Treat capacities as composition parameters, with byte budgets. |
| P-06 | `P:84,171–181` — Flow split | `dao.star.v3.md:104`, `dao.stream.flow.v2.md:154,180` | Retain. Explicitly distinguish finite and live workloads. |
| P-07 | `P:144–168` — local layout compilation | `dao.star.v3.md:53–58,106–109` | Retain as part of v3 Stage 3. Insert shared styling semantics and provide portable resolution for addressed components. |
| P-08 | `P:148–152,320` — local text functions | `dao.star.v3.md:34,134`, `datom.world.abi.md:46–52` | Retain local pure bindings. Acquire external font and platform facts through explicit host interpretation where needed. |
| P-09 | `P:168` — occurrence in attempt provenance | `dao.star.v3.md:131–136`, `dao.postgraphics.v11.md:269` | Retain. Bind occurrence to the exact frozen attempt and preserve historical capture provenance. |
| P-10 | `P:172–173` — static program assembly | `dao.star.v3.md:112–115`, `dao.postgraphics.v11.md:297–321` | Retain settlement. Replace unrestricted custom material closure language with approved member kinds, manifests and admission rules. |
| P-11 | `P:179,268–269` — Packed12F and fixed uniform layout | `dao.star.v3.md:131,136`, `dao.postgraphics.v11.md:497` | Physical packing may remain an internal lowering specialization. Do not establish a universal packed command ABI or restore retired wire formats. |
| P-12 | `P:180,276–277,318` — geometry conversion | `dao.star.v3.md:170`, `dao.gui.event.v2.md:25–37` | Correct the affine mapping and avoid unnecessary or incorrect homography translation. See §7.3. |
| P-13 | `P:189–196` — presentation commit | `dao.star.v3.md:67–68`, `dao.postgraphics.v11.md:269–273` | Retain the gate. Explicitly normalize device outcomes into the presentation driver's event vocabulary. |
| P-14 | `P:199–204` — subscription synchronization | `dao.star.v3.md:94–98,167`, `dao.gui.event.md:1685–1700` | Generate explicit subscription commands from admitted policies. Preserve existing captures, subscription identity and command ordering. |
| P-15 | `P:204–214` — current presented occurrence stamping | `dao.star.v3.md:68,171`, `dao.gui.event.md:922–946` | **Correct before implementation.** Use the occurrence associated with the originating interaction, including captured gesture paths. |
| P-16 | `P:206–212,222,299` — `:dao.star/action` | `dao.star.v3.md:90,121`, `dao.star.mode2.md:13` | Separate command declaration from invocation. Reuse `:dao.star/input` at the established controller boundary. |
| P-17 | `P:226–232` — symmetric peer action envelopes | `dao.star.v3.md:68,169–171`, `dao.html.md:131–143` | Require parity of normalized accepted actions. Keep device-specific observations and HTTP correlation in their respective adapters. |
| P-18 | `P:264–275` — `dao.postgraphics.peer` owns the entire loop | `dao.star.v3.md:42–68,136`, `dao.postgraphics.v11.md:123,244` | Move orchestration that imports GUI, Star and Postgraphics together to a composition namespace above them. Preserve graphics-layer dependency direction. |
| P-19 | `P:289–293` — ringbuffers for every channel | `dao.star.v3.md:159,171`, `dao.gui.event.md:1915–1938`, `dao.postgraphics.v11.md:284–289` | Choose retention and recovery per channel. Recognized actions cannot silently become latest-wins snapshots. |
| P-20 | `P:294–311` — mock counter and passive second cursor | `dao.star.v3.md:167–171`, `dao.html.md:233` | Retain as an integration proof. It establishes neither live HTML parity, polyglot execution, nor Mode 2 migration. |
| P-21 | `P:319` — leave existing Star driver untouched initially | `dao.star.v3.md:74–75,171`, `dao.star.md:52–64` | Retain for the mock proof. Require a subsequent integration gate against the actual driver before claiming session or migration conformance. |

## 7.3 Concrete proposal defects verified against source

### A. Occurrence stamping can advance the wrong application state

**Severity: HIGH**

`P:204` stamps every semantic action with the currently presented occurrence.

Consider this valid sequence:

```text
Frame 10 presents occurrence O.
Pointer-down begins on button A.
Another peer consumes O and publishes O'.
Frame 11 presents O'.
Pointer-up completes the original captured gesture.
```

`dao.gui.event.md:937–946` preserves the original interaction path despite newer frames.

If the bridge stamps the completed tap with `O'`, an action originating from `O` can consume its successor.

**Correction:** Retain an immutable association between the originating capture or recognized interaction and its presented occurrence.

The original tap must remain associated with `O`. When consumed after advancement, it is stale.

For keyboard, focus and IME interactions, establish equivalent origin and active-focus validation. Never derive historical attribution by reading whichever frame is current when an asynchronous dispatch is drained.

### B. The proposed affine mapping is incorrect

**Severity: HIGH**

`P:277` proposes:

```clojure
[m0 m1 m4 m5 m12 m13]
```

The event interpreter applies the six coefficients as:

```text
x' = a*x + b*y + tx
y' = c*x + d*y + ty
```

Evidence:

- `dao/gui/event/hit.cljc:114–116`
- `dao/postgraphics/geometry.cljc:163–171`
- `dao.gui.event.v2.md:32`

For the existing column-major graphics matrix convention, the corresponding extraction is:

```clojure
[m0 m4 m1 m5 m12 m13]
```

The proposal exchanges the off-diagonal coefficients. Translation-only fixtures will conceal this defect.

Add rotation, shear and nonuniform-scale fixtures.

### C. The geometry mismatch is overstated

**Severity: MEDIUM**

`P:22,277` suggests `valid-region?` requires explicit inverse fields.

Actual source at `dao/gui/event.cljc:376–405` permits absent inverse fields.

`dao/gui/event/hit.cljc:195–217` can derive an inverse homography from a quad and local size.

Additionally, `dao/postgraphics/geometry.cljc:412–424` reflects the screen quad and composes the affine inverse during event-space conversion. Blindly renaming the original homography would fail to account for that reflection.

**Correction:** Verify the existing quad fallback first. Where explicit inverse conversion is necessary, compose the coordinate reflection exactly once and account for local rectangle origin.

### D. Event stream and effect names are inaccurate

**Severity: MEDIUM**

`P:200–203` refers to `:dispatches`, `:targeted`, `:gestures`, and `:diagnostics`.

The actual output keys at `dao/gui/event.cljc:933` are:

```clojure
[:effects :trace :pointer :keyboard
 :gesture :dispatch :diagnostic]
```

The IME effect is `:dao.gui.event/ime-rect-request` at `dao/gui/event/text.cljc:124`, rather than the proposal's `:dao.gui.event/ime-set-rect`.

Use the existing vocabulary.

### E. Device presentation requires explicit normalization

**Severity: MEDIUM**

The mock exposes qualified device facts at `dao/nao/wgpu/mock.cljc:58–61`.

The presentation driver at `dao/postgraphics/geometry.cljc:551–570` expects an outcome shaped around:

```clojure
{:event :outcome
 :attempt-id a
 :epoch e
 :generation g
 :coordinate-space-id s
 :result :presented
 :milestone k}
```

The two representations require a dedicated pure normalization step.

A successful device result alone cannot publish geometry. The exact attempt, epoch, generation, space, and required presentation evidence must match.

### F. Structural diagnostics alone cannot establish success

`dao/gui/compiler.cljc:1590–1597` catches compilation failures and can return an empty fallback World alongside error diagnostics.

The proposal's structural check can therefore pass for an unintended blank result.

Require all of:

- No unresolved compiler error diagnostics.
- Valid World structure.
- Negative-contract compliance.
- Complete sink coverage.
- Required semantic nodes present.
- Valid physical lowering.

Host exception objects contained in compiler diagnostics must also be classified into plain data before crossing a stream or trust boundary.

### G. Additional source discrepancies

| Proposal assumption | Verified boundary |
|---|---|
| `ui/lower-ui-node` at line 3578 | Current public definition at `yang/postgraphics/wgpu/ui.cljc:3871` |
| `dao.gui.a11y/accessibility-tree` at line 57 | Current definition at `dao/gui/a11y.cljc:61` |
| `event/valid-region?` at lines 345–373 | Current private definition at `dao/gui/event.cljc:376` |
| `:gui/box` as a supported mock widget | Not in the primitive dispatch at `dao/gui/compiler.cljc:1251–1255` |
| `:hover-path` as direct reducer state | Current state uses `:hovers` keyed by pointer at `dao/gui/event.cljc:137–139` |
| Unrestricted static shader members | `yang/postgraphics/wgpu.cljc:225–236` accepts a defined set of member kinds |
| `:dao.star/action` as existing application input | `dao/star/driver.cljc:350` currently forwards decoded `:signals` |

These are implementation-planning corrections. They do not invalidate the proposed stream topology.

---

# 8. Owner decisions OD-1 through OD-5

## 8.1 Decision ledger

| Decision | Status after v3 | Recommended disposition |
|---|---|---|
| OD-1 — Canonical wire representation | **Partially decided** | Canonical semantic datoms are mandatory. Complete replacement snapshot encoding remains a representation choice. |
| OD-2 — Domain-to-UI projection | **Architecturally decided** | Application-owned projection followed by explicit Stage 1 expansion and Stage 2 publication. Permit a pure projector for existing domain-only applications. |
| OD-3 — Ephemeral widget state | **Partially decided** | Explicit reducer-owned transient state is permitted. Canonical application state and semantic commits remain authoritative. Define committed versus ephemeral behavior. |
| OD-4 — Cadence policy | **Substantially decided by existing GUI contract** | Use on-demand idle rendering and explicit cadence when animation, tracking, media or simulation requires it. |
| OD-5 — First live GPU host | **Genuinely open as adapter sequencing** | Recommend WebGPU first, consistent with v11's browser-first plan and dual-attachment acceptance. |

### OD-1 — Semantic datoms versus snapshots

V3 decides the semantic representation and interoperability requirement.

It does not completely determine the physical stream payload encoding.

`datom.world.md:48` permits arbitrary stream values. `dao.postgraphics.v11.md:56` explicitly recognizes maps as projections of datoms.

Accordingly, Option A remains acceptable if:

- Each snapshot is a complete semantic replacement.
- Its data has an unambiguous, lossless datom interpretation.
- Its ordering and child relationships are explicit.
- Stable identifiers and occurrence identity are preserved.
- The snapshot carries no host functions or physical resources.
- Derived snapshots do not become a second authoritative application database.

A complete batch of `[e a v t m]` datoms is also acceptable.

**Recommendation:** Adopt the versioned complete semantic snapshot for the first proof, document its canonical datom mapping, and avoid creating a separate permanently stored snapshot authority.

### OD-2 — Domain projection

V3 resolves the architectural ownership.

The application is responsible for producing high-level semantic forms. Stage 1 expands them. Stage 2 exposes the canonical result.

The existing cart program may use an explicitly installed pure domain projector upstream of Stage 1.

That projector must not directly construct terminal-specific World content or HTML.

### OD-3 — Ephemeral state

V3 and existing event contracts already require some state to remain local to an interpreter.

Recommended allocation:

| State | Owner |
|---|---|
| Active pointer capture and gesture arena | Event reducer |
| Hover and pressed state | Local event reducer |
| IME preedit | Focused editing interpreter |
| Uncommitted scroll or drag | Explicit local interaction state |
| Accepted text commit | Application transition |
| Persisted selection, sorting and divider preferences | Application/domain state |
| Presentation and device epochs | Terminal custodian |

The remaining Owner-level choice concerns how much transient interaction is replicated across peers and when a provisional gesture becomes a committed application transition.

A local overlay must remain explicit, bounded, replayable, and disposable. It cannot independently become the canonical state of the application.

### OD-4 — Cadence

`dao.gui.v2.md:81` already prescribes frame-driven ticks during active animations and transaction-driven recompilation when settled.

That substantially rejects the proposal's unconditional fixed-rate alternative.

V3 should preserve separately selected clocks for:

- UI invalidation.
- Display presentation.
- Media.
- Simulation.
- Tracking.

A display deadline must not silently advance or skip simulation ticks.

### OD-5 — First live GPU host

V3 requires multiple terminals but does not prescribe the adapter's delivery order.

V11's P2 plan at `dao.postgraphics.v11.md:505` favors browser-first implementation.

WebGPU is therefore the recommended first host because it advances simultaneous HTML and graphics validation. A native-first adapter remains architecturally permissible if delivery priorities change.

---

# 9. Revised `peer-a-1` boundary

## 9.1 What to retain

Keep the JVM mock-boundary vertical proof proposed at `P:283–311`.

Its purpose should be narrowly defined as proving the Stage 2 semantic UI boundary through the Stage 3 visual branch, Stage 4 mock execution, confirmed interaction geometry, and the return intent stream.

```text
Canonical semantic snapshot fixture
               ↓
Independent semantic cursor
               ↓
Pure measured GUI compilation
               ↓
Layer 1 World admission
               ↓
Finite static compilation settlement
               ↓
Live composition and device arbitration
               ↓
Mock presentation evidence
               ↓
Confirmed interaction geometry
               ↓
Event reduction and action attribution
               ↓
Serialized fixture application transition
               ↓
Successor semantic snapshot
```

The original limited feature subset is appropriate:

- Groups and translation.
- Rectangular clipping.
- Solid rectangle and rounded rectangle.
- Deterministic text measurement.
- Interactive regions.
- Focus and accessibility metadata.
- Explicit unsupported-content refusal.

Use `:gui/button` and supported text primitives in the fixture.

## 9.2 What to change

1. **Place the composition above the dependency layers.** A namespace such as `dao.star.peer-a` is preferable to an all-owning `dao.postgraphics.peer` that imports Star and GUI event semantics.

2. **Retain `dao.postgraphics` as an application-independent interpretation layer.**

3. **Define the Stage 2 admission contract before connecting the cursor.** Include schema version, ordered semantic content, occurrence provenance and portable action bindings.

4. **Separate command declarations from input invocations.**

5. **Use the actual event output vocabulary.**

6. **Associate actions with their originating interaction occurrence.**

7. **Select channel-specific retention and recovery.**

8. **Preserve the existing Star driver during the isolated mock proof.** Add a later mandatory integration gate exercising its real session semantics.

9. **Avoid claiming the mock provides GPU pixel correctness.** Logical command admission, device accounting and presentation simulation establish a narrower property.

10. **Add CLJS and CLJD replay targets for all portable portions.** Keep the JVM mock as the initial execution environment.

## 9.3 Revised acceptance gates

| Gate | Required evidence |
|---|---|
| A1 — Semantic admission | Portable, unmeasured, closure-safe UI input. Invalid target leakage refused. |
| A2 — World admission | No compiler errors, no structural violations, no negative-contract leaks and all expected nodes present. |
| A3 — Static settlement | Partial, duplicate, missing, extra or malformed artifact records commit nothing. |
| A4 — Device custody | Single writer, bounded accounting and balanced resource release. |
| A5 — Presentation | No geometry before matched successful presentation. Outcomes may arrive before candidates. |
| A6 — Interaction | Exactly one recognized activation and one accepted successor. |
| A7 — Stale capture | Pointer-down on `O`, presentation of `O'`, pointer-up from the original capture cannot consume `O'`. |
| A8 — Geometry parity | Translation, rotation, shear, nonuniform scale, perspective and clipping produce correct local coordinates. |
| A9 — Independent observation | A passive second cursor and accessibility observer cannot perturb visual consumption. |
| A10 — Gap handling | Complete UI replacement adoption, explicit raw-input loss, protected semantic dispatch, and device reconciliation. |
| A11 — Resize and recovery | Local relayout without application advancement. Device reset cancels stale input and rebuilds from retained semantic state. |
| A12 — Refusal honesty | Unsupported text, effects or contributors preserve the last confirmed presentation and emit actionable diagnostics. |

`peer-a-1` should remain a supporting proof. It must not replace any of the five v3 acceptance slices.

---

# 10. Reconciliation with `star3-1` through `star3-5`

| V3 slice | Relationship to Peer View A | Required acceptance amendment |
|---|---|---|
| `star3-1` | Supplies event policies needed by the return path. Can proceed independently of GPU command emission. | Include CLJD, nested traps, keyboard claims, active captures, disabled ancestors, foreign generations and HTML parity. |
| `star3-2` | Improves visual layout and editing behavior consumed by Peer A. | Pin benchmark environments and cache invalidation rules. Exercise IME, undo boundaries, variable-height replacement and cold/warm behavior. |
| `star3-3` | Establishes expansion, shared styling and command models upstream of Peer A. | Prove expansion independence, define action admission and ensure agent operations use equivalent authorization. |
| `star3-4` | Extends the visual proof to custom pixels, shaders and HTML fallbacks. | Preserve separate software execution, contributor manifests, authoritative revisions, exact hit mapping and cross-backend parity. |
| `star3-5` | Integrates the completed visual path with genuine HTML and polyglot application execution. | Require live dual attachment, shared serialization, Mode 1 stale-input proof and Mode 2 fenced migration. |

## 10.1 `star3-1`

The existing `dao/gui/event/navigation.cljc:96–116` calls keyboard reduction and then recognizes Tab and arrow navigation.

V3's requirement that a focused editor handle arrows without triggering `navigation/step-keyboard` is unnecessarily coupled to the current function name.

A better behavioral requirement is:

> A claimed arrow key produces the intended editing transition and no navigation transition or focus movement.

This permits the existing wrapper to remain while its policy changes.

Current Tab traversal at `dao/gui/event/navigation.cljc:73–78` sorts the available nodes without applying the same scope filter visible in directional navigation. This is an implementation gap already relevant to the existing HTML contract.

## 10.2 `star3-2`

`dao/gui/layout.cljc:112–119` confirms the linear variable-extent prefix scan.

The target of logarithmic lookup is justified. The `<1 ms` acceptance gate needs additional conditions:

- Runtime and build mode.
- Reference hardware.
- Cold versus warmed index.
- Dataset characteristics.
- Visible row count and overscan.
- Measurement and rendering costs included.
- Percentile and number of iterations.
- Update and invalidation complexity.

An index cannot avoid evaluating an arbitrary 100,000-element estimate function during initial construction unless an additional representation supplies aggregate information.

A defensible target is logarithmic lookup and update after explicit index construction, plus work proportional to the visible window.

`dao/gui/text.cljc:31` currently pushes undo history directly. Coalescing and filtering are new work. Specify how composition commits, selection changes, paste, cut, deletion direction and focus loss break a coalescing group.

## 10.3 `star3-3`

The zero compiler-kernel change requirement should apply to implementing desktop container syntax.

It should permit targeted semantic admission changes for genuinely new metadata and shared behavioral models.

The acceptance gate must also:

- Compare resolved style intent under equal state.
- Preserve application-level selection and column state across reorder.
- Specify stable row identity independently of visible row index.
- Verify that a hidden or unmanaged node has defined layout, hit, focus and accessibility behavior.
- Route protected agent mutations through application admission.

## 10.4 `star3-4`

`dao.postgraphics.v11.md:538` defines workload-specific SDR parity thresholds. It does not automatically classify every newly introduced procedural shader.

Identify which existing parity tier each fixture exercises. Add new declared fixtures where a novel computation cannot be covered honestly by the existing workloads.

The local-position-to-texel test must specify:

- Logical dimensions.
- Pixel dimensions.
- Origin convention.
- DPI and scaling.
- Crop and fit.
- Boundary inclusion.
- Nearest and linear sampling semantics.
- Degenerate transforms.
- Revision associated with the presented geometry.

Without those facts, exact texel mapping is not falsifiable.

## 10.5 `star3-5`

This gate should absorb the substantive `html-3` requirements already specified at `dao.html.md:233`.

Its final proof should contain:

1. A supported non-Clojure application frontend.
2. At least one independently authored, admitted UI pipeline pass.
3. One shared semantic UI stream.
4. A genuine graphical terminal.
5. A genuine HTML/Datastar terminal.
6. Input from both peers racing on the same occurrence.
7. Exactly one accepted successor for that occurrence.
8. Stale replay from either peer without repeated advancement.
9. Live HTML patching preserving an attached GPU slot.
10. Mode 2 handoff under exclusive custody, with both observers remaining attached.
11. Recovery from refusal, unavailable dependencies and control-channel loss.

Equivalent accepted semantic histories are the target. Different presentation rates and peer-local transient states remain permissible.

---

# 11. Confirmed properties that passed review

The following contracts are aligned and should be preserved.

| Property | Verified references |
|---|---|
| One semantic UI stream with independent observers | `dao.star.v3.md:48–58`, `datom.world.md:50–60`, `dao.html.md:14–23`, `dao.gui.v2.md:35` |
| No requirement that every observer be installed | `dao.star.v3.md:52–56`, `datom.world.md:77–78` |
| Macro expansion upstream of canonical interpretation | `dao.star.v3.md:77–83`, `datom.world.md:76`, `yang.scheme.md:21–49` |
| Host-neutral application state | `dao.star.v3.md:71–75`, `dao.gui.md:184–203` |
| Explicit immutable compiler caches | `dao.star.v3.md:109,133`, `dao.gui.v2.md:64–67` |
| Metadata-based accessibility and focus | `dao.star.v3.md:94–98`, `dao.gui.v2.md:97–118` |
| Callback-free wheel routing | `dao.star.v3.md:95`, `dao.gui.event.v2.md:73–75` |
| Foreign-surface routing owned by the event reducer | `dao.star.v3.md:98–99`, `dao.gui.event.v2.md:137–143` |
| Inline viewport geometry remains structural World content | `dao.star.v3.md:99`, `dao.gui.v2.md:144–152,312–333` |
| Raw pixel and shader exclusion from GUI | `dao.star.v3.md:35,110–115,131`, `dao.postgraphics.v11.md:108–123` |
| Web and visual peer independence | `dao.star.v3.md:53–64,116`, `dao.html.md:41–45` |
| HTTP wire ownership | `dao.star.v3.md:120,136`, `dao.stream.http.server.md:11,55–56`, `dao.star-standalone.md:55–60` |
| Mode 2 placement independent of rendering | `dao.star.v3.md:75,159`, `dao.star.mode2.md:5`, `dao.html.md:201–207` |
| Pure compilation separated from stream scheduling | `dao.star.v3.md:104`, `dao.postgraphics.v11.md:11`, `dao.stream.flow.v2.md:46–50` |
| Finite static compilation with explicit settlement | `dao.star.v3.md:104,112`, `dao.postgraphics.v11.md:317–321`, `dao.stream.flow.v2.md:58–73` |
| Device-specific realization outside Layer 1 | `dao.star.v3.md:136`, `dao.postgraphics.v11.md:112–123` |

The historical title of `dao.star.md` is also not a contradiction. Its opening at lines 1–9 explicitly deprecates its original web-only framing while retaining the ratified session and custody proofs.

---

# 12. Implementation gaps and intentionally deferred work

## 12.1 Verified implementation gaps

These are engineering tasks, rather than reasons to reject the architecture.

| Area | Existing boundary | Missing work |
|---|---|---|
| Shared semantic publication | `dao/star/driver.cljc:13–17,146,350` | Decouple application session progression from HTTP-specific projection and raw signal delivery. |
| GUI canonical producer | `dao/gui/compiler.cljc:1577–1597,2383–2403` | Establish the preceding shared semantic admission and expansion stages. |
| Focus policy | `dao/gui/compiler.cljc:439–470`, `dao/gui/event/navigation.cljc:56–116` | New policy keys, scope filtering, key claims, nested modal behavior. |
| Ancestor event policies | `dao/postgraphics/geometry.cljc:278–282` | Preserve new path-entry policies when synthesizing interaction paths. |
| Editing | `dao/gui/text.cljc:8–31` | Edit coalescing and precommit filters. |
| Virtualization | `dao/gui/layout.cljc:112–119` | Incremental extent index and dependency-aware invalidation. |
| Semantic widget vocabulary | `dao/gui/compiler.cljc:1251–1255` | Reconcile new and already documented tags with compiled primitives or expansion passes. |
| Custom semantic surfaces | `dao/postgraphics/world.cljc:1881,1980` | New semantic bindings, contributor profiles and appropriate visual projections. |
| Visual command emission | `yang/postgraphics/wgpu/ui.cljc:3871–3888` | Demonstrate complete compositor-compatible UI fragments for the chosen subset. |
| Geometry integration | `dao/postgraphics/geometry.cljc:392–440,551–570` | Prove exact mapping, evidence normalization and event-schema compatibility. |
| Software realization | `yang/postgraphics/software.cljc:1–24` | Extend coverage for admitted custom pixel computations and associated CPU parity. |
| HTML | `dao.html.md:225–235` | No `src/cljc/dao/html*` implementation was present in the inspected tree. Full rendering and event normalization remain to be established. |
| Scheme frontend | `yang.scheme.md:371–384` | No `src/cljc/yang/scheme` frontend was present in the inspected Yang source tree. Verify frontend availability before selecting it for `star3-5`. |
| Polyglot pass execution | `yang/stage.cljc:7–21`, `yang/postgraphics/wgpu.cljc:254–282` | Establish an actual admitted VM-pass execution profile and mixed-language conformance fixtures. |

The implementation already contains `flow/evaluate` at `dao/stream/flow.cljc:1629` despite the pending implementation language in `dao.stream.flow.v2.md:3`. This is documentation status drift.

The audit did not execute the source or test suites. Source findings establish the inspected implementation boundaries and do not constitute runtime conformance certification.

## 12.2 Intentionally deferred capabilities

The following are valid future work:

- Optional namespace aliases such as `dao.ui` or `dao.xiang`.
- Arbitrary unapproved UAST shader compilation.
- Universal serialization of task-local Scheme continuation constructs.
- Additional native GPU devices and XR presentation profiles.
- Full editor-grade typography, ligature and complex-script shaping.
- Rich procedural contributor libraries.
- Optional reverse HTML projection.
- Additional HTTP upgrade transports for Mode 2.
- Standalone multi-worker HTTP scaling.
- Durable exactly-once external effects without downstream fencing.

None of these should be introduced as a hidden prerequisite for the isolated Peer View A mock proof.

---

# 13. Recommended amendment and implementation order

## Phase A — Specification reconciliation

Before production code changes:

1. Correct the v3 software terminal topology.
2. Qualify universal polyglot execution and portable closure claims.
3. Incorporate the existing occurrence publication, custody and lease gates explicitly.
4. Define the Stage 2 semantic representation and action invocation contract.
5. Clarify focus, visibility, interception and accessibility ownership.
6. Amend GUI v1/v2 historical output descriptions.
7. Amend HTML and Event v2 for the new semantic policies and surface fallbacks.
8. Reconcile the Peer View A proposal with the corrected action, geometry and retention contracts.

## Phase B — Independent implementation foundations

Proceed with:

- `star3-1` input and focus semantics.
- `star3-2` editing and layout improvements.
- Revised `peer-a-1` mock integration proof.

These can share canonical fixtures without requiring the full HTML implementation.

## Phase C — Shared semantic pipeline

Deliver:

- `star3-3` expansion, styles and behavioral models.
- Actual session-driver integration.
- HTML semantic rendering and normalized application input.
- Live graphical adapter proof.

## Phase D — Advanced realization and mobility

Deliver:

- `star3-4` admitted custom surfaces and software/GPU parity.
- `star3-5` polyglot dual attachment, occurrence serialization and Mode 2 handoff.

---

# 14. Final architectural ruling

**`dao.star.v3.md` should remain the definitive direction for unified application development.**

The architectural foundation is sound. Semantic UI data belongs upstream of independent graphical, HTML and agent interpretations. Application execution placement remains orthogonal to terminal realization.

The most important correction is to preserve distinctions between four different things:

- Semantic application authority.
- Portable program admission.
- Target-specific compilation.
- Physical execution and evidence.

The Gemini Peer View A proposal is a useful implementation starting point. Its static settlement gate, presentation gate and live Flow topology should survive reconciliation. Its action attribution, geometry conversion, dependency ownership, and channel recovery rules require correction before use.

**Final disposition: RATIFY WITH AMENDMENTS.**

No files were created, edited, or deleted. No code changes or test executions were performed.
