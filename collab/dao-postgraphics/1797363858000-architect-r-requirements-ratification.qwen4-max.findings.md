Completed-GMT: 2026-12-15 19:54:19 GMT
Completed-Local: 2026-12-16 02:54:19 +07
Coding-Agent: qwen
Session-ID: pending (provider-generated id not exposed to this delegate; ZCode qwen4-max architect session, brief 1797363858000)
# Ruling: P2-B interim `:requirements` contract — symbolic lowering deferral

Role: Lead System Architect (author of blueprint R6, `collab/dao-postgraphics/1797353841000-architect-p2-blueprint-r2.qwen4-max.findings.md:39`).
Scope: ratification only. Read-only on all sources and docs; no edits, no commits. The amendment below is **proposed text** for the orchestrator to apply in a separate authorized commit.

Citation convention: `W:` = worktree `/Users/sto/workspace/datomworld-pg-v11-p2-custody` (@ `81c9a588`, uncommitted r3); `M:` = main repo `/Users/sto/workspace/datomworld`. `docs/design/dao.nao.wgpu.md` and `docs/design/dao.postgraphics.v11.md` are byte-identical in M and W (verified by `diff -q` this session), so doc citations apply to both. Code citations are W unless noted.

## RULING: RATIFY-deferral

"Controller resolves; custodian validates + proves" **is** the ratified P2 interim contract for `dao.nao.wgpu.custodian`. Generic symbolic lowering and alias attribution are explicitly deferred to the Wave C composer slice. The custodian-side proof obligation (all seven requirement operands, transitive coverage, descriptor identity, revision and lease rules, zero-effect refusal) is **not** deferred and is already delivered. Conditions (i) amendment and (ii) gate-tracker record below are mandatory for merge; no code change to the delivered validation gate is required.

This closes the reviewer's sole remaining P2-B blocker via condition 3(b) of the prior review (`W:collab/dao-postgraphics/1797353841000-reviewer-p2-custody-r2-consensus.deepseek-v4-pro.findings.md:113-122`, hereafter `consensus`). P1 duplicate-lease and the namespace rename are already verified closed (`consensus:28-67`); the native-boundary §9 rows stay open as correctly recorded (`consensus:124-130`).

## Citation correction (for the record)

The brief and `consensus:106-109` cite "§6 (Layer 3) … interning, reservation and ID assignment" as `dao.nao.wgpu.md` §6. That is inaccurate: `dao.nao.wgpu.md` §6 is **Native boundary** (`M:docs/design/dao.nao.wgpu.md:247-281`). The custody-placement sentence lives in **v11 §6**: "`dao.nao.wgpu.custodian` is the sole writer of executable batches after interning, reservation and ID assignment" (`M:docs/design/dao.postgraphics.v11.md:368`, section head `:366`). The §1 requirements sentence is correctly cited at `dao.nao.wgpu.md:9`; the §4 transition table at `:204-225` (Plan-admitted row `:211`). The ruling below addresses the actual normative lines.

## §-level reasoning

### 1. What §1 mandates is delivered; only the resolver's identity was unrecorded

`dao.nao.wgpu.md:9` defines the ordered 7-tuple `[symbol descriptor-key expected-revision next-revision-or-nil first-command last-command lease-or-nil]` and says: "Symbols are immutable local keys. Resolve them and check declared accesses against actual uses including transitive references before issue." The sentence has two obligations: **resolve** and **check … before issue**. The checking obligation is unambiguously custodian-side and is fully implemented:

- Seven operands enforced per tuple, `W:src/cljc/dao/nao/wgpu/custodian.cljc:621-622`.
- Bindings are a bijection with the actually-used physical objects — one binding per used object, no unused bindings, `custodian.cljc:613-616`.
- Symbol resolution is a lookup against the epoch-local `:bindings` map; unresolved → typed refusal, `custodian.cljc:623,:626`.
- Descriptor operand must equal the object's canonical 32-byte `:descriptor-key`, `custodian.cljc:586-589,:627`; canonical bytes omit the assigned ID and keep import provider/lease as local tokens, `W:src/cljc/dao/nao/wgpu/schema.cljc:535-548`.
- Intervals are ordered, in-range, start at the object's next actual use and end at an actual use (`interval-uses`, `custodian.cljc:597-606,:630-632,:638`), and **every** actual use must be covered, `custodian.cljc:655-656`.
- Declared-vs-actual access including transitive references: `command-accesses` expands the dependency closure of pipeline/groups/vertex/index/attachments and marks writes, `custodian.cljc:488-519`; `command-refs` accumulates per-object use positions under the 262144 expanded-reference cap, `custodian.cljc:522-535` (cap `:530`); inline definitions absent from the reference closure are rejected, `custodian.cljc:718-720`.
- Revision rules: expected-commit consistency and fresh-allocation nil-expected, `custodian.cljc:640-646`; write⇔successor presence, `:647`; consecutive successor and no pending/accepted readers, `:648-651`.
- Lease rules: import lease must match the record's lease field and the active/fresh lease id, not the provider; non-import lease nil, `custodian.cljc:633-637`.
- Refusal is zero-effect: `step` catches every admission exception and returns the **original** state with a typed rejection, `custodian.cljc:1359-1367`; `admit` likewise returns `[s (rejection …)]` on budget failure, `custodian.cljc:881-893`.

The `:plan` entry requires `:requirements` (`custodian.cljc:1274-1275`); the legacy `:claims` path survives only for the raw `:batch` wire/control entry (`custodian.cljc:759-762`, and `requirement-writes` forbids mixing claims with requirements, `:611-612`), exactly as r3 recorded (`W:collab/dao-postgraphics/1797353841000-engineer-p2-custody-r3.findings.md:87`, hereafter `r3`). Tests cover each field class, missing transitive references, unreferenced inline definitions, ordered successors, fresh dependencies and provider/lease confusion: `ordered-requirements-validate-each-field-before-issue` (`W:test/dao/nao/wgpu/custodian_test.cljc:449`), `plan-requirements-check-indirect-references-and-fresh-objects` (`:499`), `import-requirement-matches-the-lease-not-the-provider` (`:546`); independently re-run green by the reviewer (`consensus:19-21,:94-98`).

What r3 does **not** do is lower a symbolic plan to physical IDs itself: the controller supplies the resolved flat batch plus `{:bindings {symbol id}}` (`r3:87`; `custodian.cljc:1352-1356` docstring). That is the "resolve" conjunct, and it is the only gap (`consensus:100-111`). It is a contract-boundary question, not a code defect (`consensus:115-116`).

### 2. The composer is the natural resolver; the custodian must stay graphics-agnostic

v11 §5.2 assigns the composer the display barrier, logical attachment lifetimes and hazard/alias validation in authored order: "Validate read-before-write, version, alias and simultaneous-use hazards in authored order … Different eyes and surface generations cannot accidentally alias … Reuse storage only after safe last use" (`M:docs/design/dao.postgraphics.v11.md:362`), and "Emit a closed `dao.nao.wgpu.stream` command plan with symbolic resources, generic descriptors, ordered operations and lifetime requirements" (`v11:364`). Alias attribution — deciding which symbolic resources may share one physical backing — is exactly this composition-level lifetime knowledge. The custodian, by contrast, "never inspects scene nodes, eye order, glyphs or video policy" (`v11:411`) and Layer 3 has zero dependency on `dao.postgraphics.*`/`yang.*` (`dao.nao.wgpu.md:7`; `v11:52`). Pushing generic lowering + alias attribution into the custodian would either duplicate composer knowledge inside the graphics-agnostic reducer or leak composition semantics across the layer boundary. Deferring lowering to the Wave C composer is therefore the architecturally correct placement, not a convenience.

### 3. "Only the custodian allocates physical IDs" — ratified interim reading: allocation = making live

`v11:346` says "Only the graphics-agnostic custodian allocates physical IDs and serializes device submissions"; `v11:368` says sole writer "after interning, reservation and ID assignment". The delivered contract preserves the substance of both under this reading, which I ratify for P2:

- The controller **proposes** epoch-local physical IDs; the custodian is the **sole authority under which a proposed ID becomes live**. `request-plan` enforces strictly monotone IDs against the device's `:last-id` cursor — "Physical ID is reused or goes backwards" → refusal (`custodian.cljc:669`); the cursor advances only on activation (`custodian.cljc:786`). A refused proposal allocates nothing (`custodian.cljc:1359-1367`). No other component can make an ID live, so single-writer identity authority is intact.
- Interning and reservation remain custodian-side: descriptor interning/canonical identity (`dao.nao.wgpu.md:123`; `schema.cljc:535-548`) and ledger reservation before issue (`dao.nao.wgpu.md:211,:240`; `custodian.cljc:881-893`).
- The wire vocabulary is **physical by design**: every definition/queue operand is `id:I` (`dao.nao.wgpu.md:101-157`) and golden packets A–F carry physical IDs (`dao.nao.wgpu.md:359-470`). A resolved batch is the native wire shape; custodian-internal lowering would add a second symbolic layer the codec does not carry. Bindings stay epoch-local and **outside the wire envelope** (`custodian.cljc:1356`), preserving "Never transmit foreign physical IDs or pointers" (`dao.nao.wgpu.md:9`).
- ID discipline is unchanged: "Rebuild before exhaustion, never wrap or recycle IDs within epoch" (`dao.nao.wgpu.md:24`).

### 4. The trust boundary does not move

The composer/controller is pure, in-process, and inside the same local terminal that performs device I/O (`dao.nao.wgpu.md:7,:9`). Admission defends against malformed or internally inconsistent plans, not against a malicious local compiler — a hostile composer could emit wrong commands regardless of who lowers symbols. Every misattribution class that admission can catch is still caught custodian-side: descriptor-key equality (`custodian.cljc:627`) plus canonical allocation identity for mutable objects (`dao.nao.wgpu.md:123`), full transitive coverage (`:655-656`), revision staleness/successor rules (`:640-651`), and lease-vs-provider identity (`:633-637`). The reviewer's verified P1 lease fix (`consensus:28-55`; `custodian.cljc:750-753`) is unaffected.

### 5. Consistency with R6 and the Wave B handoff gate

R6 as written made `:requirements` normative at plan admission and said "**C emits them**" (`M:collab/dao-postgraphics/1797353841000-architect-p2-blueprint-r2.qwen4-max.findings.md:39`); the Wave B handoff gate item 2 required presence + validation (`:70`), and the Wave C plan-emission gate already requires composer-emitted `:requirements` tuples against B's mock (`:136`). The delivered split is R6 as authored — emission/resolution on the composer side, proof at custodian admission. What was missing is the explicit deferral boundary on record; this ruling supplies it. Requiring custodian-internal resolution now would contradict R6's own emission placement and stall B/C/D integration for a contract question with no correctness defect (`consensus:134-151`).

## Proposed `dao.nao.wgpu.md` amendment (for the orchestrator; do not apply in this session)

In `docs/design/dao.nao.wgpu.md` §1, line 9, **replace** the two sentences

> Symbols are immutable local keys. Resolve them and check declared accesses against actual uses including transitive references before issue.

with the following four lines (one paragraph in the doc's existing style):

```
Symbols are immutable local keys. P2 interim contract (architect-ratified 2026-12-16, collab/dao-postgraphics/1797363858000): the controller/composer resolves symbols to epoch-local physical IDs and supplies {:bindings {symbol id}} with the resolved batch; bindings never enter the wire envelope.
The custodian validates every requirement tuple and checks declared accesses against actual uses including transitive references before issue; no proposed ID becomes live except through custodian admission under its monotone epoch allocator.
Generic symbolic lowering and alias attribution are deferred to the Wave C composer (dao.postgraphics.v11.md §5.2); the custodian-side proof obligation is not deferred.
This interim split is recorded in the P2 gate tracker and closes when the Wave C composer slice lands with lowering and bindings proof.
```

No other doc line changes. `v11:346/:368` are left untouched; the ratified reading in §3 above is the authoritative interpretation for P2 and is recorded here and in the gate tracker.

## Gate-tracker entry (blueprint §5, `M:collab/dao-postgraphics/1797353841000-architect-p2-blueprint-r2.qwen4-max.findings.md:290-318`)

1. **Row 25** (`:316`, Wave B handoff gate): annotate evidence column — "R6 satisfied via ratified interim contract (ratification 1797363858000): controller-resolved batch + epoch-local `:bindings`, custodian proves all 7 operands + transitive coverage; symbolic lowering deferred to row 28." Status moves ☐ → ◐ pending the orchestrator's amendment commit + reviewer re-confirmation, then ☑.
2. **New row 28** (legend `:288`: ⏸ = deferred-with-open-gate):

```
| 28 | Symbolic lowering + alias attribution (R6 deferral closure): Wave C composer resolves symbols, emits epoch-local :bindings + :requirements with the closed plan; negative admission fixtures through real custodian/step :plan entry with zero-effect refusals | dao.nao.wgpu.md:9 (amended); v11:346,:362-364,:368 | C | ⏸ deferred-with-open-gate | composer slice tests + ratification 1797363858000 |
```

The §9 native-boundary rows remain open as the reviewer recorded (`consensus:124-130`); this ruling does not touch them.

## Wave C conditions (binding on the composer slice)

1. **Ownership.** The composer slice owns generic symbolic lowering and alias attribution (`v11:362-364`). The custodian stays graphics-agnostic (`v11:411`; `dao.nao.wgpu.md:7`); no composition semantics may enter Layer 3 to implement lowering.
2. **Emission shape.** Per plan the composer emits the resolved flat batch + ordered 7-tuple `:requirements` (R6) + epoch-local `{:bindings {symbol id}}` satisfying the custodian's bijection rule — one binding per used physical object, no unused bindings (`custodian.cljc:613-616`). Bindings are never serialized into the wire envelope (`custodian.cljc:1356`; `dao.nao.wgpu.md:9`).
3. **ID discipline.** Proposed IDs respect the custodian's monotone epoch cursor (`custodian.cljc:669,:786`); the composer tracks or obtains the cursor and never reuses/wraps IDs within an epoch (`dao.nao.wgpu.md:24`).
4. **Negative proof through the real reducer.** Wave C acceptance must drive unresolved-symbol, descriptor-mismatch, missing-transitive-coverage, stale-revision and lease/provider-confusion fixtures through the real `custodian/step` `:plan` entry (not mock-only), each refused with unchanged device state (`custodian.cljc:1359-1367`). The existing r3 suites (`custodian_test.cljc:449,:499,:546`) are the fixture template.
5. **Entry-point discipline.** Display/compute plans use `:plan` with `:requirements` (`custodian.cljc:1274-1275`); the `:batch`/`:claims` legacy entry remains raw-wire/control only (`custodian.cljc:759-762,:611-612`). No new producer may bypass requirements.
6. **Closure.** The deferral closes when the composer slice lands with lowering + bindings proof and row 28 flips ☑. Relocating lowering into the custodian later is a contract change requiring fresh architect ratification — never silent drift.

## Merge instruction

P2-B is **READY** once the orchestrator (a) applies the §1 amendment above in a separate authorized commit and (b) records the gate-tracker entries. Reviewer condition 3(b) is satisfied by this ruling; condition 3(a)'s validation conjuncts were already verified (`consensus:69-98`). No further code change to the delivered validation gate is required (`consensus:121-122`). P1, rename, and the open native-boundary rows stand as the reviewer recorded them.
