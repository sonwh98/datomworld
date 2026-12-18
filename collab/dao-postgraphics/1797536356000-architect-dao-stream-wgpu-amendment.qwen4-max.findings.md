Completed-GMT: 2026-12-17 19:54:36 GMT
Completed-Local: 2026-12-18 02:54:36 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: sess_e5c7742f-bcb5-4e5d-af38-a4275844415f (continuation; amendment brief 1797536356000, same ruling thread as closed review 1797535037000)
# Amendment ruling (Shape B, owner-binding): in-place stream-boundary cutover + third-review re-adjudication — `dao.nao.wgpu`

Role: Lead System Architect. READ-ONLY except this findings file. No code or spec was
edited. Every amendment below is **proposed apply-ready text** for the orchestrator to
commit after owner ratification, per the `1797363858000` / `1797365100000` pattern.

Citation convention: `D:` = `docs/design/dao.stream.wgpu.md` (draft, to be consumed); `V:` =
`docs/design/dao.postgraphics.v11.md`; `NW:` = `docs/design/dao.nao.wgpu.md` (SURVIVING doc,
to be rewritten); `DW:` = `docs/design/datom.world.md`; `DG:` = `docs/design/dao.stream.datagram.md`;
`B:` = merged Slice B `src/cljc/dao/nao/wgpu/*`; `C:` = merged Slice C
`src/cljc/yang/postgraphics/*`; `Q:` = my closed ruling `1797535037000-…-review.qwen4-max.findings.md`;
`G:` = codex third review `1797535881000-…-gpt.findings.md`; `DS:` = deepseek second review
`1797535038000-…-engineering.deepseek-v4-pro.findings.md`; `T:` = gate tracker
`1797364200000-orchestrator-p2-gate-tracker.md`. Line cites verified against tree `3fc58823`.

VERDICT: **RATIFY-WITH-EDITS, SHAPE B (owner-binding).** `dao.nao.wgpu` is the surviving
namespace family AND design document; the draft's contract ideas fold into `dao.nao.wgpu.md`
as a rewrite of its Layer-3 sections; the NWGP-v1 wire + external custodian are replaced
IN PLACE by the stream-boundary implementation. Command/fact data keyword identities are
binding `:dao.nao.wgpu/*` (owner-answered; ruling dropped). Round-B re-adjudication and the
FINAL owner-packet diff stand.

## Owner decisions (verbatim, binding — supersedes my prior Shape-A recommendation)

Naming refinement (delegated choice, now answered):
> "I am also fine with keeping dao.nao.wgpu as long as it is framed as exposing functionality
> of WGPU as dao.stream conforming with axiom 1 and axiom 2"

**NAMING ANSWERED (binding):**
> "i want the ideas in dao.stream.wgpu.md in dao.nao.wgpu.md"

**KEYWORD IDENTITIES (binding, `T:` 02:58):**
> ":dao.stream.wgpu/* not used of we are folding it into dao.nao.wgpu"

Axiom text (`DW:16-20`): (1) **Everything is a Stream** — portable I/O and system data flow
through append-only streams; hosts may also install explicit local functions that perform
direct I/O. (2) **Interpretation Creates Semantics** — data is syntax; semantics only emerge
through interpretation (one truth, many perspectives). Invariant (`DW:28`): **no callbacks;
every callback is an event on a stream** — load-bearing for E4.1/RAF below.

**Supersession note (faithful reporting):** my previous amendment pass recommended Shape A
under the delegated choice. The owner has now ANSWERED the naming question with binding
Shape B. I do not deliberate A-vs-B further; this pass executes B. The `T:` 02:55
" NAMING SETTLED" = Shape B and 02:58 `:dao.nao.wgpu/*` keyword rows are CONFIRMED by this
ruling (no tracker reversal needed). The earlier Shape-A recommendation in this file's prior
revision is withdrawn.

---

## NAMING RULING — SHAPE B CONFIRMED (owner-binding): `dao.nao.wgpu` survives in place

**Decision: B, by owner directive.** `dao.nao.wgpu` is the surviving namespace family and the
surviving design document. The declarative command vocabulary, boundary-owned
residency/admission/retirement, facts-as-stream, host seams and axiom conformance from
`D:` are FOLDED INTO `NW:` as a rewrite of its Layer-3 sections. `D:` is consumed, not
co-canonical. The NWGP-v1 positional wire and the external producer-facing custodian are
replaced IN PLACE; the namespace, its consumers, the registry shard and the doc survive.

### Final namespace layout (in-place replacement plan)

The `dao.nao.wgpu.*` family survives; individual modules are kept, rewritten, or replaced
within it. The command interpreter, residency ledger and admission predicate are hosted as
follows:

| Module | Disposition | Role after cutover |
|---|---|---|
| `dao.nao.wgpu.word` (`B:word.cljc`, 78L) | **KEEP** (internal math) | Checked unsigned `[lo hi]` u64-pair arithmetic. Used by the boundary's byte accounting AND producer cadence timing (composer/compute/media). Retained per ratified `V:453`. |
| `dao.nao.wgpu.ledger` (`B:ledger.cljc`, 193L) | **KEEP** (internal math) | Pure residency math: texture/pipeline sizing, budget defaults/clamp, admission predicate `fits?`, deterministic `reclamation`, 4-phase transitions. Graphics-agnostic, already proven. |
| `dao.nao.wgpu.schema` (`B:schema.cljc`, 804L) | **REWRITE** (re-pointed content) | Becomes the declarative command/fact VOCABULARY schema: the 5 command kinds + fact table + closed enum/usage tables + canonical descriptor digest + canonical command codec (native P3). The NWGP positional `records`/`opcodes`/`encode`/`decode`/40-byte header DIE. `utf8` retained. `valid-semantic-profile?`/`valid-target-manifest?` RELOCATE to Layer-1 (graphics-agnostic). |
| `dao.nao.wgpu.custodian` (`B:custodian.cljc`, 1367L) | **REPLACE → `dao.nao.wgpu.boundary`** | The external pure reducer (`open`/`reply`/`step`) is retired. A new `dao.nao.wgpu.boundary` hosts the command interpreter / boundary reducer: `append!` validation, the admission predicate, interning by canonical digest, the residency state machine, pin-through-completion retirement, same-task present, and fact deposition. (Lower-churn alternative: repurpose the `custodian` ns name as the boundary reducer; I recommend `boundary` for role clarity — the producer-facing custody ceremony is gone. Either keeps the `dao.nao.wgpu` family.) |
| `dao.nao.wgpu.mock` (`B:mock.cljc`, 104L) | **KEEP ns, MIGRATE shape** | Deterministic boundary oracle over COMMAND MAPS (was NWGP batches) + fault injection (`:outdated/:lost/:full/:transport-error/:acceptance-unknown`). `open/accounting/event/execute/replay` survive with command-map call shape. |
| `dao.nao.wgpu.web` | **NEW (P2)** | Browser seam, `src/cljs/dao/nao/wgpu/web.cljs` (name already planned `V:449`). Direct `navigator.gpu`, same-task present, error-scope acceptance evidence. |
| `dao.nao.wgpu.jolt` | **NEW (P3)** | Native seam, `src/jolt/dao/nao/wgpu.jolt` + `native/jolt-wgpu` (name already planned `V:491`). Minimal batch ABI + independent decoder. |

**Where the load-bearing pieces live:** command interpreter + admission predicate +
residency state machine → `dao.nao.wgpu.boundary`; residency math → `dao.nao.wgpu.ledger`;
checked wide arithmetic → `dao.nao.wgpu.word`; command/fact vocabulary + canonical codec →
`dao.nao.wgpu.schema`; deterministic oracle → `dao.nao.wgpu.mock`. The boundary is the
`dao.stream` transport entry (`create!/append!/close!/descriptor`, `#{:writer :closable}`);
the reducer is internal to it.

### Why B is coherent (rationale, not deliberation)

B preserves the `dao.nao` compute-umbrella coherence (`V:52`: `dao.nao.wgpu` beside future
CUDA/ROCm), keeps the 11 consumers' requires, the registry shard and the doc surface intact,
and replaces only the wire/custodian implementations. The owner's decisive condition —
explicit axiom conformance framing the boundary as WGPU-exposed-as-`dao.stream` — is
satisfied by the AXIOM-CONFORMANCE section below, which lives in `dao.nao.wgpu.md`. The
boundary being a `dao.stream` instance is carried by its CONTRACT (dao.stream conformance +
axiom section), not by a `dao.stream.*` name.

---

## Essence and positioning (owner-ratified canonical framing)

**Owner essence statement (verbatim):**
> "dao.nao.wgpu is essentially reframing WGPU API as a dao.stream API. WGPU functionality is
> available as a dao.stream."

This is the canonical positioning sentence. It appears **near-verbatim as the opening essence
line of the rewritten `dao.nao.wgpu.md`** (§1, see A5) and as the **one-sentence "what is this"
answer in the v11 A5.1 amendment** (see A6).

**Framing = API-translation-by-stream.** Every WGPU capability — device/queue lifecycles,
encoders, pipelines, textures/buffers, views/samplers, readback, present — is expressed as
stream commands and facts. This is **NOT** a library API that happens to log to a stream, and
**NOT** a wrapper over the old NWGP interface (that wrapper option was rejected as Option 2
originally). The NWGP positional wire and external custodian are *replaced*, not wrapped; the
declarative command vocabulary IS the API.

**"Available as" ⇒ COMPLETENESS is the acceptance bar.** No WGPU capability reachable today via
the native seams (`src/jolt/dao/postgraphics/wgpu.jolt`, the 22 `native/jolt-wgpu` exports) may
lack a stream-command/fact equivalent in the folded contract. The **COVERAGE AUDIT (A1.1)**
enumerates all 22 exported symbols → command/fact equivalents (or intentionally-excluded-with-
reason) and shows no capability gap.

**Hosts are the only place real WGPU calls happen** (axiom 1's explicit-local-direct-I/O clause,
`DW:45-46`); portable code sees only the stream. Folded into the AXIOM-CONFORMANCE opening below.

---

## Keyword identities (binding given — answered, not a ruling)

Per the owner's binding decision (verbatim above; `T:` 02:58), **every command kind**
(`resource`, `program`, `pass`, `readback`, `surface`) **and every fact kind** (`ready`,
`submitted`, `presented`, `completed`, `readback-ready`, `readback-failed`, `refused`,
`acceptance-unknown`, `execution-failed`, `diagnostic`, `lost`, `closed`) in the merged contract
carries the `:dao.nao.wgpu/` namespace. The keyword-namespace ruling is **dropped** (answered);
no deliberation remains. The restructure plan (A5) **rewrites the draft's command/fact keyword
identities to `:dao.nao.wgpu/*`** wherever the draft text used them — no draft keyword identity
is carried forward into `dao.nao.wgpu.md`.

**Blast-radius simplification (recorded in the FINAL packet diff, item 2):** these keyword
identities exist ONLY in the unratified draft — no landed code, fixture, golden or pinned digest
carries them (verified zero hits across `src/ test/ native/ tools/ bench/ fixtures/ goldens/`;
merged B/C uses only `:dao.nao.wgpu.stream/version`, `B:schema.cljc:11`; NWGP golden packets A–F
are positional byte vectors that die with the wire). The rename is therefore **free now** and
would **NOT** be after Wave D implements against the contract — the rename-free window (`T:`
02:58) closes at first implementation.

---

## AXIOM-CONFORMANCE (new normative section, lives in `dao.nao.wgpu.md`)

Insert as `NW:` §1.1 (after the stream-shape authority). Apply-ready text (keywords
`:dao.nao.wgpu/*`, seams `dao.nao.wgpu.web`/`dao.nao.wgpu.jolt`):

> ### 1.1 Axiom conformance (`datom.world.md`)
>
> **Essence (owner-ratified).** *`dao.nao.wgpu` is essentially reframing the WGPU API as a
> `dao.stream` API: WGPU functionality is available as a `dao.stream`.* Every WGPU capability is
> expressed as stream commands and facts — API-translation-by-stream, **not** a library API that
> happens to log to a stream and **not** a wrapper over the old NWGP interface (rejected Option
> 2). **Real WGPU calls happen ONLY in the host seams; portable code sees only the stream.**
>
> **Axiom 1 — Everything is a Stream (`DW:16`).** `dao.nao.wgpu` exposes WGPU functionality as
> a `dao.stream` boundary. The outbound command stream (`:dao.nao.wgpu/*` commands written via
> `append!`) and the inbound fact stream (`:dao.nao.wgpu/*` facts deposited by the host adapter
> onto the composition-supplied `:facts`) are append-only portable I/O. No portable operation
> waits, parks, or invokes a callback; every asynchronous host result arrives solely as a fact
> deposit. The host seams are **explicitly local, non-migratable direct-I/O modules**
> (`DW:45-46`): **Chrome WebGPU** (`navigator.gpu`, `dao.nao.wgpu.web`,
> `src/cljs/dao/nao/wgpu/web.cljs`) and **Jolt wgpu-native** (`wgpu-rs =29.0.0`,
> `dao.nao.wgpu.jolt`, `src/jolt/dao/nao/wgpu.jolt` + `native/jolt-wgpu`) are the named hosts;
> `:headless` is the browser/native seam with no `:surfaces`; `:mock` is the pure portable
> interpreter. The descriptor names its `:backend` explicitly
> (`:webgpu | :wgpu-rs | :headless | :mock`); nothing about host availability is implicit, and
> portable behavior never assumes a host seam (`DW:46`). Each seam is implementation-private,
> called only by the boundary that owns it, and classifies host errors into data
> (`HB:582-588`; E1.4).
>
> **Axiom 2 — Interpretation Creates Semantics (`DW:17-20`, `DW:50-60`).** The command and fact
> streams are pure syntax; the stream owns no privileged semantics. The boundary is **just one
> interpreter** of the command stream. A **mock interpreter** (`dao.nao.wgpu.mock`) constructs
> deterministic residency/eviction/retirement accounting; a **replay/trace interpreter**
> (`dao.stream.remote` capture) reconstructs the ordered command/fact history; the **real
> device executor** (`dao.nao.wgpu.web`/`.jolt`) constructs GPU effects. All three read the SAME
> append-only commands and facts and each builds its own semantics; none is the stream's own
> meaning, and none consults another to run (`DW:55-60`). Graphics meaning (Visual IR, layout,
> typography, scene, composition) stays in Layer 1/2; the `:attempt →
> :dao.terminal/presented-geometry` join is constructed by the terminal interpreter, not
> privileged by the stream.
>
> **Peer-terminal framing is a DESIGN REQUIREMENT to test, not a metaphor.** Because the
> boundary is one interpreter among many, an independent peer terminal reading the same
> command/fact streams MUST reconstruct the same presented geometry and final accounting. This
> is gated, not asserted: multi-observer facts (zero cursor interference, exact `:attempt`
> correlation), the four-runtime mock differential (same canonical command bytes + same
> injected fact schedule ⇒ same outcomes/accounting, G5), and the DaoStar peer-demo (`V:535`
> peer honesty). A peer that diverges on identical data falsifies the contract.
>
> **No-callbacks invariant (`DW:28`).** Host callbacks (`onSubmittedWorkDone`, `mapAsync`,
> `popErrorScope`, `device.lost`, `requestAnimationFrame`, wgpu-rs completion/loss) only enqueue
> facts onto `:facts`; no callback reaches portable code (E1.4). This is why the boundary must
> NOT invent an ambient "in RAF" membership predicate (E4.1, Round B): cadence is driver policy
> (OD-5), presentation arrives as a `:presented` fact, and the same-task
> acquire/encode/submit/present critical section is a boundary-local fact about texture
> lifetime — never a callback into application code.

---

## ROUND-A — IN-PLACE CUTOVER PLAN (Shape B; supersedes Q Ruling 5b deprecate-until-parity)

### A1. Symbol → equivalent map (targets `dao.nao.wgpu.*`, in-place)

Fates: **KEEP** = module/symbol survives; **REWRITE** = content replaced; **RETIRE** = dies
with the NWGP wire/external custodian; **RELOCATE** = moves to Layer-1; **MIGRATE** = call
shape changes NWGP batch → command map. Public symbols from `B:` (private vars omitted).

**`dao.nao.wgpu.word` — KEEP verbatim (13 public).** `base zero one` (`:6-8`), `u32? pair?
zero?` (`:11-23`), `check! compare <=?` (`:26-41`), `from-number add sub mul` (`:44-78`).
Checked u64-pair math retained (`V:453`); boundary byte accounting + producer cadence timing.

**`dao.nao.wgpu.ledger` — KEEP (23 public), boundary-internal residency math.** `mib
default-budgets surface-cap transient-cap` (`:6-15`), `open` (`:18-27`, budget clamp;
**catalog.cljc:58 caller survives**), `round-backing block ceil-div mip-count texture-bytes
pipeline-bytes` (`:30-75`), `charge summary fits?` (`:83-112`, admission predicate
`V:431-434`), `reclamation reserve issue realize cancel-create quarantine quarantine-create
destroyed touch` (`:121-193`). The pure math survives; the **producer-facing ceremony**
(external reserve/issue/… steps) RETIRES — the boundary enforces these internally (Q Ruling 3,
E3.1 inv 2/3/5/6).

**`dao.nao.wgpu.schema` — REWRITE/SPLIT (21 public).**

| Symbol (`B:schema.cljc`) | Fate | Equivalent |
|---|---|---|
| `utf8` (`:238-240`) | KEEP | `dao.nao.wgpu.schema/utf8` (callers wgpu.cljc:45, wgpu_test:54, generic_test:17 survive) |
| `enums masks` (`:19-61`) | REWRITE | semantic enum/usage tables of the command vocabulary; positional ordinals RETIRE |
| `valid-semantic-profile?` (`:765-787`) | RELOCATE | Layer-1 `dao.postgraphics.profile` (graphics-agnostic `:dao.postgraphics/profile` validator) |
| `valid-target-manifest?` (`:790-804`) | RELOCATE | Layer-1 `yang.frontend` (SPI validator; caller catalog_test:39 re-points) |
| `records opcodes` (`:104-166`) | RETIRE | 57 positional record kinds die; replaced by 5 command kinds + fact table |
| `version version-key header-size packet-max section-max blob-max wgsl-max` (`:10-16`) | RETIRE | 40-byte positional header/framing constants die |
| `bit-present? includes?` (`:64-72`) | RETIRE (public) | usage-bit logic preserved inside boundary validation |
| `descriptor-bytes allocation-bytes` (`:537-559`) | RELOCATE (internal) | canonical-descriptor digest moves inside `dao.nao.wgpu.boundary` interning; producer no longer calls |
| `encode decode fact-events` (`:634-747`) | RETIRE → REPLACE | positional codec dies; replaced by canonical command bytes + independent portable/Rust decoders (G5/G7, P3) |

**`dao.nao.wgpu.custodian` — REPLACE → `dao.nao.wgpu.boundary` (3 public).** `open` (`:26-38`)
→ boundary `create!`/epoch init (internal); `reply` (`:40`) → boundary fact deposition on
`:facts`; `step` (`:1349`) → boundary `append!` validation + evidence transition (internal).
The invariants `step` enforced survive as `NW:` §5.1 boundary invariants (E3.1 inv 1–12).
composer_test `custodian/step` assertions MIGRATE to mock/boundary.

**`dao.nao.wgpu.mock` — KEEP ns, MIGRATE shape (5 public).** `open` (`:9-12`), `accounting`
(`:15-24`), `event` (`:27-31`), `execute` (`:70-94`, now runs ONE **command map**), `replay`
(`:97-104`). Fault injection preserved.

### A1.1 COVERAGE AUDIT — native-seam completeness (the "available as" acceptance bar)

The owner's "WGPU functionality is available as a dao.stream" makes **completeness** the
acceptance bar: every capability reachable today via the native seams must have a stream
command/fact equivalent. Audited against the **22 production exports**
(`native/jolt-wgpu/exports.darwin:1-22`; FFI signatures `src/jolt/dao/postgraphics/wgpu.jolt:18-77`).
Keywords below are `:dao.nao.wgpu/*` (binding given). **Result: no capability gap.**

| # | Native export (`exports.darwin`) | Stream command/fact equivalent | Note |
|---|---|---|---|
| 1 | `attach_surface` | `:surface :configure` (`:slot`/`:generation`) + host seam `:surfaces` binding | host surface object bound in the local seam (axiom 1); slot/generation are portable data |
| 2 | `create_buffer` | `:resource :put :kind :buffer` (`:usage`/`:size`) | logical ID replaces u64 physical ID |
| 3 | `create_context` | `dao.stream/create!` → `:ready` fact (epoch/limits/features/budget) | device/queue acquisition deferred-local; identity minted at once |
| 4 | `create_pipeline` | `:program` (WGSL+bindings/vertex) + `:pass` (boundary interns Render/ComputePipeline on first use) | pipeline is boundary-derived, not a producer command; capability reachable |
| 5 | `create_sampler` | `:pass` `:bind` inline `{n {:sampler {...}}}` (boundary interns) | **intentionally not a standalone command** — inline descriptor + interning (Ruling 3); capability reachable |
| 6 | `create_texture` | `:resource :put :kind :texture` (format/extent/mips/samples/usage) | |
| 7 | `create_texture_view` | `:pass` `:bind` texture subresource `{:resource id :mip :mips :layer :layers}` (boundary interns view) | **intentionally not a standalone command** — view is boundary-derived; capability reachable via subresource selection |
| 8 | `destroy_context` | `dao.stream/close!` → `:closed` fact | idempotent close; teardown |
| 9 | `destroy_resource` | `:resource :release` | boundary retires backing after in-flight readers complete (pin-through-completion) |
| 10 | `detach_surface` | `:surface :detach` | |
| 11 | `device_epoch` | `:ready`/`:lost` fact `:epoch` | epoch is a fact, not a query command; recovery `epoch' > epoch` (u32, `V:453`) |
| 12 | `enable_extensions` | `create!` feature negotiation → `:ready` `:features` | features negotiated at open, not toggled mid-stream; capability reachable via negotiation |
| 13 | `extension_bits` | `:ready` `:features` (bitmask) | available features reported as data |
| 14 | `last_error` | `:refused`/`:diagnostic`/`:readback-failed`/`:lost` `:reason`/`:detail` facts | host errors classified into data (E1.4 seam rule); no portable error-query command |
| 15 | `layout_version` | native seam `abi_version` (P3 minimal batch ABI) | **intentionally excluded from portable vocabulary** — seam ABI versioning detail, not a WGPU capability; boundary-internal/native |
| 16 | `poll` | `:facts` stream deposition + portable cursor `poll!` | host adapter deposits facts; interpreters read via independent non-destructive cursors, never poll the device |
| 17 | `query_capabilities` | `:ready` fact `:limits`/`:features`/`:budget-bytes` | |
| 18 | `resize` | `:surface :configure` with strictly greater `:generation` | configure covers resize (`V:451`); late passes on old generation refused |
| 19 | `submit_frame` | `:pass` (one atomic submission; `:present? true` + `:surface` for present) | one crossing per frame; transient writes staged inline (`:uploads`, D1) |
| 20 | `write_buffer` | `:resource :patch` (buffer slice) / `:pass :uploads` | inline transient staging in the same submission |
| 21 | `write_texture` | `:resource :put`/`:patch :kind :texture` (`:data`/`:layout`) / `:uploads` | |
| 22 | `write_texture_region` | `:resource :patch` texture subresource (mip/aspect/origin/extent/layout, G2) | conditionally exported in old seam (`wgpu.jolt:76-77,278-282` throws unsupported if absent); new contract makes it first-class `:patch` |

**Completeness notes.**
- **Derived-object creators (4,5,7) are intentionally not standalone producer commands** — the
  boundary interns pipelines/samplers/views by canonical descriptor digest (Ruling 3, E3.1).
  Their *capability* is fully reachable via `:program`+`:pass`/`:bind`; this is the ceremony
  simplification, not a capability loss.
- **`layout_version` (15)** is a seam ABI detail (→ native `abi_version`, P3), not a WGPU
  capability; intentionally excluded from the portable command vocabulary.
- **Readback is MORE complete than the old production seam:** the 22 exports contain no
  production readback — only a test-only `jolt_wgpu_test_readback` (`wgpu.jolt:375-379`, outside
  the 22). The folded contract adds first-class `:readback` + `:readback-ready`/`:readback-failed`
  facts (production, ledger-charged staging, 256-byte stride, D3).
- **Blocking drain is intentionally excluded** from the portable vocabulary (`D:336-342`;
  host-local isolated test waits only, OD-5) — and is not among the 22 exports, so no gap.
- **Acceptance gate:** this audit is a release criterion — the folded contract must express every
  row's capability; a native capability with no stream equivalent falsifies "available as a
  dao.stream". Add it to `dao.nao.wgpu.md` §8 review gates.

### A2. Caller migration — the 11 external files (Shape B: requires mostly SURVIVE)

Under B the namespace survives, so require-aliases largely stay; the substantive work is the
CALL-SHAPE migration (composer re-target, mock command maps, wire-codec test death) and the
Layer-1 relocation of the manifest validators.

| # | File:line | Shape B edit |
|---|---|---|
| 1 | `src/cljc/yang/postgraphics/catalog.cljc:3` | require `dao.nao.wgpu.ledger` **UNCHANGED**; `:58` `ledger/open` budget clamp unchanged |
| 2 | `src/cljc/yang/postgraphics/wgpu.cljc:9` | require `dao.nao.wgpu.schema` **UNCHANGED**; `:45` `schema/utf8` survives (utf8 retained) |
| 3 | `src/cljc/yang/postgraphics/wgpu/composer.cljc:6-7` | requires `dao.nao.wgpu.schema`+`word` **UNCHANGED**; **RE-TARGET (A2.1)**: remove `schema/descriptor-bytes`(`:64`)/`allocation-bytes`(`:65`)/`encode`(`:214`), u64 ID alloc(`:61`), 7-tuple `requirements`(`:163-174`); `link` emits `:dao.nao.wgpu/pass` command map; `word` cadence timing(`:228-430`) SURVIVES |
| 4 | `src/cljc/yang/postgraphics/wgpu/compute.cljc:2` | require `dao.nao.wgpu.word` **UNCHANGED**; `:8` `word/<=?` unchanged |
| 5 | `src/cljc/yang/postgraphics/wgpu/media.cljc:2` | require `dao.nao.wgpu.word` **UNCHANGED**; `:9-11` timing unchanged |
| 6 | `test/yang/postgraphics/generic_test.cljc:6-7` | requires `dao.nao.wgpu.mock`+`schema` **UNCHANGED**; `:23` NWGP batch → `:dao.nao.wgpu` command map; `:20/:22` descriptor-bytes → mock interning assertion; `:29` mock/execute command-map shape; `:17` utf8 survives |
| 7 | `test/yang/postgraphics/dependency_test.clj:59` | roots `src/cljc/dao/nao/wgpu` + prefix `dao.nao.wgpu.` **UNCHANGED** (namespace survives); upward-exclusion regex + `sibling-isolation` unchanged. **No edit.** |
| 8 | `test/yang/postgraphics/wgpu_test.cljc:7` | require `dao.nao.wgpu.schema` **UNCHANGED**; `:54` `schema/utf8` digest survives |
| 9 | `test/yang/postgraphics/catalog_test.cljc:3` | `:39` `schema/valid-target-manifest?` → **RE-POINT to Layer-1 `yang.frontend` validator** (manifest validator leaves the GPU boundary even under B) |
| 10 | `test/yang/postgraphics/wgpu/composer_test.cljc:5-7` | `custodian/step`(`:13/53/75/91/111/241`) → `dao.nao.wgpu.boundary`/mock (custodian replaced); mock calls(`:35/37/47/83/101/103/236`) → command-map shape; `:56` positional encode/decode round-trip DIES (→ canonical command codec round-trip, P3 native lane); `:21` utf8 survives; closed-plan/cadence/hazard assertions survive re-targeted |
| 11 | `native/jolt-wgpu/probes/headless_readback.rs:687` | **doc comment only** (`dao.nao.wgpu.md:474`); re-point to the merged `dao.nao.wgpu.md` acceptance section (line numbers shift after rewrite). NO require swap, no Clojure ns dependency. Probe exercises the OLD layout-2 native C ABI (`jolt_wgpu_submit_frame`, 22 exports); re-target to minimal batch ABI is **P3** (G7), NOT the Clojure cutover. Readback parity (2/255 SDR, 256-byte stride, ±1/255 `:684-690`) → D3 native-leg evidence in P3; until then stays old-seam regression |

**A2.1 — composer re-target detail (`C:composer.cljc`).** Two halves:
- **NWGP emission half (RE-TARGET/REMOVE):** `define-object` (`:51-71`) drops u64 ID alloc
  (`word/add last-id` `:61`), `schema/descriptor-bytes` (`:64`), `schema/allocation-bytes`
  (`:65`) — emits logical IDs + `:dao.nao.wgpu/resource`/`program` command maps. `requirements`
  (`:163-174`) 7-tuple proof REMOVED from producer (boundary derives revision discipline, E3.1
  inv 7); `word/add` revision successor (`:172`) removed. `link` (`:177-222`) emits one
  `:dao.nao.wgpu/pass` command map instead of the NWGP batch `{schema/version-key …}` (`:209`);
  `schema/encode` (`:214`) removed; address = blake3 over **canonical command bytes** (G5);
  inline `:copies`/`:uploads` (E2.6/D1); `:present?` + `:surface {:slot :generation}`.
  `blob-offsets` (`:79-92`, `schema/utf8` `:83`) DIES with the positional wire.
- **Cadence half (SURVIVES):** `deadline` (`:225-229`), `timestamp` (`:259-261`), `credit?`
  (`:270-275`), `freeze-selection` (`:278-317`), `seal` (`:320-332`), `admit` (`:382-395`),
  `transition`/`turn` (`:398-467`) keep `word/*` microsecond timing (alias unchanged under B).
  **`admit` stays PURE** (returns `[:closed-plan plan]`, `:394`; driver appends — codex D2,
  verified). `assemble` (`:355-379`) + `append-fragment` (`:335-352`) payload construction
  changes shape (NWGP `:passes/:commands/:definitions/:blobs` → command maps), so `:225-467` is
  NOT literally untouched (codex 5c correction); selection/seal/hazard/credit/deadline LOGIC
  survives.

### A3. Cutover unit — ONE merge unit, in-place replacement, coverage-before-deletion

**Ruling: a single atomic merge unit** (definition unchanged from the brief; no deprecation
window). Under B, "deletion" targets the NWGP wire/custodian IMPLEMENTATIONS, not the
namespace. Internal order, deletion LAST:

1. Implement `dao.nao.wgpu.boundary` (command interpreter + admission predicate + residency
   state machine + interning + retirement + same-task present, `NW:` §5.1 inv 1–12); rewrite
   `dao.nao.wgpu.schema` to the command/fact vocabulary + canonical codec; keep
   `dao.nao.wgpu.word`/`ledger`; migrate `dao.nao.wgpu.mock` to command maps.
2. Migrate coverage: B custody invariants → mock/boundary tests (A4); checked-arithmetic →
   word tests; manifest validators → Layer-1 with tests; wire-codec tests DIE.
3. Re-target composer (A2.1) + migrate consumer call shapes (A2) + re-point manifest-validator
   callers to Layer-1. Dependency audits UNCHANGED (namespace survives).
4. **Gate GREEN (coverage-before-deletion):** mock passes every migrated custody invariant AND
   the re-targeted composer drives the three §9 workloads through the boundary to 2/255 SDR on
   the **browser leg** (native leg P3). Record in tracker.
5. **DELETE the old implementations** in the SAME unit: `schema.cljc` positional
   records/codec, `custodian.cljc` external reducer (replaced by `boundary.cljc`), old mock
   batch shape; rewrite `dao.nao.wgpu.md` Layer-3 sections; consume `dao.stream.wgpu.md` to a
   pointer stub (A5). The `dao.nao.wgpu` namespace, consumers, registry shard and doc survive.

**Reconciliation with my earlier concern** (Q Ruling 5b: immediate retirement leaves P2 without
an admission oracle): the oracle (`dao.nao.wgpu.mock` + migrated coverage) lands IN THE SAME
unit as the old-implementation deletion, gated BEFORE step 5. On master there is never a moment
without an admission oracle and never a moment with both the old NWGP wire and the new boundary
live: the merge is atomic. **No coexisting pair** (owner directive) — under B there is only
`dao.nao.wgpu`, replaced in place; no `dao.stream.wgpu` namespace is ever created. **No
deprecation window.**

### A4. Test / parity migration (Shape B)

- **3 B suites** (`test/dao/nao/wgpu/`, namespace survives): `custodian_test.cljc` (**19**
  deftests, verified) → behavioral custody invariants migrate to `dao.nao.wgpu.mock`/`boundary`
  tests asserting `NW:` §5.1 inv 2–11 (admission zero-effect, pin-through-completion,
  child-before-parent, eviction determinism, revision discipline, lease pinning,
  acceptance-unknown, readback staging); external `step`/`reply` assertions become
  boundary-internal. `schema_test.cljc` (**7** deftests) → wire-codec cases (positional framing,
  u64 carry/borrow, golden packets A–F `:17-104`) DIE with the wire; checked-arithmetic cases
  survive as `dao.nao.wgpu.word` tests; manifest-validator cases (`:196-202`) relocate to
  Layer-1 tests. `dependency_test.clj` (**1** deftest) → **UNCHANGED** (roots stay
  `dao.nao.wgpu`). Map behaviors **by name and failure scenario**, not counts alone (codex 5b).
- **5 C test files:** call-shape migration per A2 (#6,#8,#9,#10); requires mostly survive;
  `dependency_test.clj` (yang) **UNCHANGED**; `catalog_test` re-points the manifest validator to
  Layer-1.
- **Jolt-parity 8-suite lane** (`T:` 08:40: schema 7/75, custodian 19/195, cbor-conformance
  14/33, catalog 5/45, stage 4/41, composer 12/88, ui 24/275, wgpu/material 4/27): namespace
  unchanged; schema/custodian legs migrate to mock/boundary + word/ledger tests;
  catalog/composer/ui/stage/wgpu-material legs migrate call shapes; cbor-conformance unchanged.
  Lane re-runs on pinned Jolt against the new boundary; Jolt leg already closed for B/C re-runs
  against the mock. Chrome leg new (Wave D).
- **Rust probe:** stays old-seam regression until P3; comment re-point; readback parity → D3
  native-leg evidence in P3 (A2 #11).
- **Residency/retirement parity gate (DS P0-1, Q Ruling 3) INSIDE the cutover unit:** the unit
  cannot merge until the mock passes every migrated custody invariant AND the re-targeted
  composer reaches browser-leg 2/255 on the three workloads (A3 step 4). This is the named gate
  `NW:` §8 "passes parity gates" must include (DS P0-1 fix (c)). Mock parity alone does NOT
  prove browser validation or native destruction (codex G7) — those real-seam legs stay open to
  P3, not counted as full parity.

### A5. Doc surface — `dao.nao.wgpu.md` RESTRUCTURE PLAN + draft disposition

**`docs/design/dao.nao.wgpu.md` SURVIVES, REWRITTEN.** Section-by-section fold of draft §§1–9 +
architect E-edits into the existing doc. **Keyword rewrite is global:** wherever the draft text
used a command/fact keyword identity, the mapping below rewrites it to `:dao.nao.wgpu/*` (the
binding given); no draft keyword identity survives into the merged doc.

| `dao.nao.wgpu.md` target | Source | Fate |
|---|---|---|
| §1 Authority and stream shape (`NW:5-24`) | `D:` §1 (purpose/place) + §3 (creation/identity/descriptor/host seam) + `#{:writer :closable}` + owner essence | REWRITE: **opening essence line (owner-ratified, near-verbatim):** *"dao.nao.wgpu is essentially reframing WGPU API as a dao.stream API. WGPU functionality is available as a dao.stream."* Then API-translation-by-stream framing (not library-logging, not NWGP wrapper), stream-shape authority, descriptor purity, deferred acquisition |
| §1.1 AXIOM-CONFORMANCE (NEW) | `DW:16-20,:28` + axiom framing above | NEW: axioms 1+2, no-callbacks, mock/replay/executor peer interpreters |
| §2 Representation/framing (`NW:25-82`) | `D:` §2 Values + §2.1 (5 command kinds) + §2.2 (facts); all command/fact keyword identities rewritten to `:dao.nao.wgpu/*` | REPLACE: NWGP positional framing/40-byte header DIE; declarative command maps + facts; closed enums survive as vocabulary tables |
| §3 Record dictionary (`NW:83-206`) | `D:` §2.1/§2.2 detail | DIE as positional records; replaced by command/fact schema (5 kinds + fact table + whole-message validation) |
| §4 Single writer/progress/evidence (`NW:207-229`) | `D:` §4 (writer handle/outcome table) + §5 (boundary responsibilities) + E3.1 §5.1 inv 1–12 + E1.1/E1.2/E1.4 + G1 | REWRITE: evidence transitions preserved as boundary invariants; **blocking-drain wording → async prefix progress** (codex A5.3); acceptance-unknown/`:execution-failed` (G1); observably-gone; seam rule |
| §5 Device residency (`NW:230-249`) | `D:` §5 boundary-owned residency + E3.1 inv 2/3/5/6 + ledger math + G4 | REWRITE: boundary-internal residency state machine; admission predicate; 4-phase; deterministic eviction; child-before-parent; checked u64 |
| §6 Native boundary (`NW:250-285`) | `D:` §6 host seams + A5.4 minimal batch ABI + G7 | REWRITE: minimal batch ABI (P3); complete versioned codec/ctx/length/status/ownership; independent decoders; old layout-2 22-export noted as predecessor; seams `dao.nao.wgpu.web`/`.jolt`. **Native ABI notes survive until P3.** |
| §7 Semantic profile / Target catalog (`NW:288-328`) | graphics-agnostic manifest/profile contracts | RELOCATE to Layer-1 (`dao.postgraphics.profile` / `yang.frontend`); not GPU-boundary content |
| §7 Static and cadence contracts (`NW:329-359`) | `D:` §7 portable terminal + composer cadence (`C:225-467`) | SURVIVE/REWRITE: cadence reducer, closed-plan, attempt join; driver owns append (D2) |
| §8 Golden packets/review gates (`NW:360-474`) | `D:` §9 verification gates + §8 migration + cutover-unit gate | REPLACE: NWGP golden packets A–F DIE; canonical command golden vectors + mock parity + four-runtime differential + residency/retirement parity gate (in-unit) |
| Acceptance (`NW:475-479`) | `D:` §9.5 + `V:536-537` | SURVIVE: 2/255 SDR, W2 dual-bound (retargeted), cross-host parity (P3 native leg) |

**What DIES:** NWGP positional wire (§2 framing/40-byte header, §3 positional records/opcodes),
external custodian producer-facing ceremony (§4 `step`/`reply` as external reducer),
requirements 7-tuples (producer proof), NWGP golden packets A–F (§8).
**What SURVIVES:** stream-shape authority (§1), host seams + native ABI notes until P3 (§6),
residency/evidence invariants (§4/§5 relocated as boundary invariants), cadence contracts (§7),
acceptance/2-255/W2 (§8), closed enums (as vocabulary tables), manifest/profile contracts
(relocate to Layer-1).

**Disposition of `docs/design/dao.stream.wgpu.md` after merge: POINTER STUB (proposed).**
Replace its body with a non-canonical tombstone: *"Consumed into `dao.nao.wgpu.md` (owner
decision 2026-12-18: 'i want the ideas in dao.stream.wgpu.md in dao.nao.wgpu.md'). This draft is
historical; the contract is `dao.nao.wgpu.md`. The three-family review findings
(`1797535037000`/`1797535038000`/`1797535881000`) cite draft `D:` lines preserved here for
provenance."* **Rationale:** a redirect stub honors "consumed, not co-canonical" while
preserving the audit trail for the three reviews' `D:` line cites; outright deletion would
orphan those cites. (Deletion is the alternative if the owner prefers a single file; I propose
the stub.) The stub is explicitly non-canonical and subordinate to `dao.nao.wgpu.md`.

**Registry shard `dao.nao` (`subsystems.edn:43-45`): UNCHANGED.** The boundary stays
`dao.nao.wgpu` under the `dao.nao` layer-1 umbrella; the shard and its comment (`:40-42`,
"device-side custody, streams and terminals") still apply. No new shard, no comment edit.

**v11 A5.x deltas (Shape B wording):** no "deprecated-until"; retirement IS the in-place
cutover. `V:52` compute-umbrella framing **UNCHANGED** (B preserves it). Stale references
re-point WITHIN `dao.nao.wgpu`: `V:44-45` stack diagram (`dao.nao.wgpu.stream`/`custodian` →
command vocabulary + `dao.nao.wgpu.boundary`), `:309`, `:366-370` §6 head, `:449` browser
(`dao.nao.wgpu.web` name SURVIVES), `:490-491` transplant ledger (`src/jolt/dao/nao/wgpu.jolt`
SURVIVES), `:506`, `:508`, `:521`. A5.1–A5.6 wording per A6.

### A6. Wave-D consequence + A5.1–A5.6 wording (Shape B)

**Updated Wave-D acceptance (browser-first, `D:425-426`):** Wave D's FIRST merge is the cutover
unit (A3) — `dao.nao.wgpu.boundary` + rewritten `schema` + `mock` (command maps) + kept
`word`/`ledger` + re-targeted composer + consumer call-shape migration + deletion of the old
wire/custodian implementations, gated on mock parity + migrated coverage + browser-leg workload
parity. Then `dao.nao.wgpu.web` seam + portable terminal + P2 demo (three workloads, 2/255 SDR
browser leg). Native Rust seam (`native/jolt-wgpu` + `dao.nao.wgpu.jolt`) + minimal batch ABI +
independent decoder + native parity leg = **P3**. Cross-host §9 gate 5 stays OPEN until P3;
browser-only proof is NOT full parity (codex OQ-5c). Do NOT build a throwaway NWGP browser
executor; the `dao.nao.wgpu.web` name is reused for the new boundary seam.

**A5.1–A5.6 wording changes under Shape B (vs my closed ruling):**
- **A5.1** (`V:368`): "superseded" → "**replaced in place in the cutover unit**; `dao.nao.wgpu`
  is the sole Layer-3 boundary exposing WGPU as a `dao.stream`; NWGP wire + external custodian
  retired, math kept" (no deprecation, no namespace deletion). **One-sentence "what is this"
  answer (owner essence, near-verbatim):** *"dao.nao.wgpu is essentially reframing WGPU API as a
  dao.stream API — WGPU functionality is available as a dao.stream."* Every WGPU capability is a
  stream command/fact (API-translation-by-stream, not a library logging to a stream nor an NWGP
  wrapper); completeness audited against the 22 native exports (A1.1).
- **A5.2** (`V:376`): "retired for new work once the boundary passes parity gates … retain as
  historical until Slice B retirement (5b)" → "the positional wire is **deleted in the cutover
  unit**; canonicalization/pipeline-identity/trusted-module/same-task disciplines preserved
  inside `dao.nao.wgpu` §5.1; historical NWGP framing retained only as a `V:` §7 ledger pointer."
- **A5.3** (`V:409,:427`): "external pure reducer `dao.nao.wgpu.custodian/step` is retired" →
  "**replaced in place by `dao.nao.wgpu.boundary`** in the cutover unit; boundary enforces
  transitions internally." **NEW (codex A5.3):** "relocated verbatim" must NOT preserve the
  conflicting **blocking-drain** wording (`V:422`) → async prefix progress; host-local isolated
  waits remain test policy only.
- **A5.4** (`V:451,:453,:455`): keep minimal-batch direction but specify a COMPLETE versioned
  ABI (ctx/length/status/ownership, in-band control discriminators, bounded flat codec,
  independent portable+Rust golden decoders, copy-in, no unwind — codex A5.4/G7); checked u64
  in **BOTH** portable mock and native seam; retain G7 framing/decoder/copy-in + W2; replace
  only NWGP positional framing; note 22 implemented layout-2 exports (D4); P3.
- **A5.5** (`V:532-537`): **W2 KEPT, retargeted** (codex OQ-5a — withdraw my retire-W2);
  native-boundary falsifiers retargeted to the new codec; admission rows 5–8/24 UNCHANGED.
- **A5.6** (`V:490-491`): transplant ledger — NWGP `schema` positional codec + `custodian`
  external reducer DELETED in cutover unit (replaced by `boundary` + command-vocabulary
  `schema`); `word`+`ledger` math KEPT in place; manifest validators to Layer-1; behavioral
  coverage migrated to mock FIRST (coverage-before-deletion).

---

## ROUND-B — RE-ADJUDICATION of the codex gpt-6.1-sol differential

One-line dispositions (UPHELD = my earlier edit stands; AMENDED = changed in part;
CONCEDED = codex position adopted over mine). Evidence cited. Dispositions are
shape-independent; the retirement-interaction column states the Shape-B (in-place) sequence.

| Item | Disposition | Evidence / apply-ready resolution | Retirement interaction (Shape B) |
|---|---|---|---|
| **E1.3** safe-int correlation IDs | **AMENDED (concede to codex)** | Withdraw plain-safe-integer substitution. Retain ratified checked `[lo hi]` u64 pairs for requests/sequences/byte-totals/wide-offsets on all 4 runtimes (`V:453`); epochs/generations exact u32. The greater-than-vs-dedup contradiction is REAL: adopt G5 — `full`/`invalid-value`/`closed` do not consume a request; on `ok` record `(device,epoch,request,canonical-command-digest)` once; identical duplicate replays disposition without GPU execution; conflicting duplicate refuses; bounded dedup + stale eviction floor. Producer-facing u64 ID ceremony still dies (Q Ruling 3). Safe-int schema only as a separately versioned owner amendment. | `dao.nao.wgpu.word` KEPT in place (math survives); producer ID ceremony retires. |
| **E2.1** boundary-auto mipmap gen | **CONCEDED (to codex)** | Withdraw `:generate-mips` boundary action. Mip generation = authored render/compute steps in Yang (G2 ordered `:steps`), declared filters, charged derived objects (temp views/pipelines/staging — my "no new backing" was wrong). Boundary allocates `:mips N` but never generates content; allocated-but-unwritten mips are not structurally invalid. `V:327` leaves render-graph algorithms to Yang. | Independent of shape; Yang authored steps. |
| **E2.2** indirect draw/dispatch as P2 vocab | **CONCEDED (to codex)** | Defer indirect out of the initial P2 profile; refuse before dispatch (`:unsupported`) until a versioned capability with complete argument-buffer schema (draw vs indexed layouts, bounds/size, usage, alignment, feature gates — alignment alone insufficient). `V:374` admits direct/indexed/dispatch only; `V:526` measures semantic assembly/validation/sealing, NOT GPU-driven rendering; workload CPU-encodes. | Independent of shape; five kinds sufficient for P2. |
| **E4.1** RAF-provenance/outdated rule | **AMENDED (concede to codex)** | Preserve same-task acquire/encode/submit/present critical section; REMOVE "outside live frame callback ⇒ `:outdated`" and any ambient RAF-membership predicate. Boundary checks texture lifetime/same-task validity (w3.org/TR/webgpu/#dom-gpucanvascontext-getcurrenttexture), not callback origin; offscreen/worker/manual stepping is legal. `:outdated` = stale surface GENERATION (data). Driver owns RAF/native cadence (OD-5). **`DW:28` no-callbacks supports this**: presentation arrives as a `:presented` fact, RAF is driver policy, not a boundary predicate. | Independent of shape; feeds AXIOM-CONFORMANCE no-callbacks clause in `dao.nao.wgpu.md`. |
| **A5.4** minimal 8-symbol headerless ABI | **AMENDED (concede to codex)** | Keep minimal-batch direction (one submission crossing, interning inside Rust) but an export count is not an ABI: specify ctx/length/status/ownership, in-band control discriminators (configure/readback/resource/program/pass), bounded versioned flat codec, independent portable+Rust golden decoders, copy-in, no unwind (`V:451`, `NW:282-284`). Checked u64 accounting in BOTH mock and native (not native-only). Retain G7 framing/decoder/copy-in + W2. Implemented layout-2 = 22 exports (D4). P3. | Native seam `dao.nao.wgpu.jolt` (P3); ABI spec identical; old layout-2 noted as predecessor. |
| **P2-4 counts** (55/59/580) | **UPHELD (codex correct, verified)** | `schema.cljc:104-163` defines **57** record kinds (11 definitions + 2 pass descriptors + 21 operations + 8 controls + 15 facts) — verified by count. Draft "55" (`D:39`) and deepseek "59" both wrong. Custodian = **1,367** lines (verified), not "~580" (`D:40`). Per D4: remove volatile counts or cite definitions; retirement justification cites the 7-tuple + child-before-parent + u64-pair ceremony, not LoC. P3 editorial. | Correct `D:39-41` before consuming the draft into `dao.nao.wgpu.md`. |
| **OQ-1** browser submitted evidence | **AMENDED** | Agree late evidence (request-scoped validation settlement before `:submitted`/presentation publication; provisional dispatch owns sequence/pins). Replace my E1.1 `refused :post-submit? true` + guaranteed-zero-GPU-effect overclaim with G1: known pre-dispatch rejection = zero-effect `:refused`; post-dispatch failure = correlated `:execution-failed` (realization/writes may have issued); unknown-effect isolates epoch. Queue completion proves retirement, not successful execution. | Independent of shape. |
| **OQ-2** indirect scope | **UPHELD (codex)** | CPU-encoded direct draws/dispatch are the P2 baseline; refuse indirect in initial profile (per E2.2). | Independent of shape. |
| **OQ-3** logical eviction | **AMENDED (concede to codex)** | Derived caches (views/samplers/layouts/pipelines/bind-groups) evict freely under deterministic pins/budgets. Named logical resources remain resident until `:release` UNLESS the producer opts into a reconstructible protocol (version/digest/re-upload). Opted-in eviction emits correlated `:evicted`/needs-upload evidence, refuses use until exact version restored within budget. NO implicit boundary "rebuild from World" — the boundary cannot inspect World and has no retained-source resolver by contract; no silent name rebinding. Withdraw my "evictable-with-rebuild from World". | Independent of shape; rebuild authority is the producer's. |
| **OQ-4** host cadence | **AMENDED** | Agree driver owns RAF/native cadence (OD-5); reject E4.1 RAF-only refusal (per E4.1). Boundary owns same-task critical section; append may run in any legal task; deadline/credit/generation checks are explicit data, not ambient callback membership. | Independent of shape. |
| **OQ-5a** W2 encode gate | **CONCEDED (to codex)** | Withdraw retire-W2. KEEP the dual-bound final-byte encode benchmark retargeted to the new codec's final contiguous native bytes: p95 ≤ 2 ms AND ≤ 1.10× matched baseline (`V:537`), independent Rust reader, matched workload/hardware/build, FFI/GPU wait outside encode reported separately. Maps still become contiguous bytes for `submit_batch(ptr,len)`; emission-only benchmarking hides the expensive part (DS verified `bench/postgraphics/results/w2-packing-jolt.log:4-10`). NWGP positional golden vectors die; the encode gate survives retargeted. Admission rows 5–8/24 unchanged, not re-litigated. | W2 endpoint = `dao.nao.wgpu` canonical command → native bytes; gate identical. |
| **OQ-5b** B/Flutter retirement | **SUPERSEDED by owner directive (single identity, no coexistence)** | No deprecate-until-parity WINDOW. **Shape B (binding):** retirement = IN-PLACE replacement of the NWGP wire + external custodian IMPLEMENTATIONS within `dao.nao.wgpu`; namespace/consumers/registry/doc SURVIVE. The cutover unit lands boundary + command-vocabulary schema + mock (command maps) + migrated coverage + composer re-target, then deletes the old wire/custodian code (coverage-before-deletion gate INSIDE the unit, A3/A4). Parity SUBSTANCE preserved (DS P0-1, codex G7: four-runtime mock parity + affected real-seam parity + owner ratification gate; no early deletion from mock success alone). Flutter/baseline/native retirement remains separately P3-gated (distinct from the in-place cutover; Flutter disposition explicitly unresolved, `V:461,:498,:509`). | This IS the retained-vs-renamed interaction: B replaces implementations in place; the namespace is never deleted. Gate identical to A; only the deletion target differs (old code, not ns). |
| **OQ-5c** browser-first Wave D | **UPHELD with codex qualification** | Browser-first: schema/mock/composer+terminal adapter/web/demo in P2; native encoding/ABI/backend proof in P3. Chrome demo passes its browser leg ONLY; cross-host §9 gate 5 stays OPEN until P3 native seam; do not describe browser-only proof as full parity. | Independent of shape. |

**Supplementary codex AGREE-EXTEND refinements adopted (my edits stand, extended):** E2.3 —
NV12 unorm planes use float sampling, P010 uses R16Uint words (do NOT sample unorm as `:uint`);
separate ordinary plane resources with one provider lease/fence obligation or an explicitly
atomic plane bundle (`V:360`). E2.4 — `:write-only` is not a separate WebGPU storage-buffer
layout; storage-texture access is feature-gated; access must match WGSL/layout/usage/hazards.
E2.5/E2.6 — replace copies-before-passes with G2 ordered `:steps` (interleaved copy/render/
compute, incl. texture-to-buffer) for the backdrop/transmission prefix case (`V:362-364`); full
attachment stencil load/store/read-only + color write suppression + MSAA + complete pipeline
identity. E3.1 — inv 1 needs explicit P2 ingress (`dao.stream.flow` `:single-writer?` does NOT
exist yet, DS P2-1; it is P4); inv 7 command must CARRY expected revision (cannot infer from an
unversioned logical ID, G3); inv 2/4 cannot promise rollback after uncertain dispatch; inv 12
requires same injected fact schedule, not identical hardware schedules. E1.2 — finite-generation
rotation must account for async events still arriving; failed deposit closes/fences the owned
device (G8). G3/G4/G8 revision/lease safety, residency accounting/eviction contract, and
permanent-acquisition-failure state are adopted as `dao.nao.wgpu.md` §5.1/§3/§4 extensions.

---

## FINAL OWNER-PACKET DIFF — every item where my earlier ruling CHANGES

For the orchestrator's ratification packet (single coherent surface). Items 1–4 reflect the
owner's binding Shape-B + keyword decisions (reversing my prior Shape-A recommendation);
5–14 change due to codex evidence; 15–20 are findings/clarifications from source verification.

1. **NAMING CHANGED → SHAPE B (owner-binding).** My prior pass recommended Shape A under the
   delegated choice. The owner ANSWERED: "i want the ideas in dao.stream.wgpu.md in
   dao.nao.wgpu.md". `dao.nao.wgpu` survives as namespace family AND doc; draft consumed into
   `dao.nao.wgpu.md` Layer-3 rewrite; NWGP wire + external custodian replaced IN PLACE. No
   `dao.stream.wgpu` namespace is created. `T:` 02:55/02:58 rows CONFIRMED (no reversal).
2. **KEYWORD IDENTITIES (owner-binding, answered): `:dao.nao.wgpu/*`.** Every command kind
   (resource/program/pass/readback/surface) and fact kind carries `:dao.nao.wgpu/`; the
   keyword-namespace ruling is DROPPED (answered). The restructure plan rewrites the draft's
   keyword identities to `:dao.nao.wgpu/*`. **Blast-radius simplification (record):** these
   keywords exist ONLY in the unratified draft — verified zero landed hits across
   src/test/native/tools/bench/fixtures/goldens; merged code uses only
   `:dao.nao.wgpu.stream/version`; golden packets A–F are positional and die with the wire. The
   rename is FREE now and would NOT be after Wave D implements against the contract — the
   rename-free window closes at first implementation.
3. **Final ns layout (new, in-place).** `word`+`ledger` KEPT as internal math; `schema`
   REWRITTEN to command/fact vocabulary + canonical codec (positional records/encode/decode
   deleted); `custodian` REPLACED by `dao.nao.wgpu.boundary` (command interpreter + admission
   predicate + residency reducer); `mock` KEPT ns, command-map shape; `web` (P2)/`jolt` (P3)
   seams reuse the planned `dao.nao.wgpu.*` names.
4. **AXIOM-CONFORMANCE (new section) lives in `dao.nao.wgpu.md`** (§1.1): axioms 1+2,
   no-callbacks `DW:28`, mock/replay/executor-as-peer-interpreters. **Peer-terminal framing is a
   testable DESIGN REQUIREMENT** (multi-observer facts + four-runtime mock differential +
   DaoStar peer-demo), not a metaphor.
5. **E1.3 CHANGED.** Earlier: plain safe-integer correlation IDs. Now: retain ratified u64
   `[lo hi]` pairs (`V:453`) in `dao.nao.wgpu.word` + G5 dedup/non-consumption/stale-floor
   (fixes greater-than-vs-retry contradiction); epochs u32.
6. **E2.1 CHANGED.** Earlier: boundary-automatic `:generate-mips`. Now: authored Yang
   render/compute steps (G2), declared filters, charged derived objects; boundary never
   generates mip content.
7. **E2.2 CHANGED.** Earlier: add indirect vocabulary now. Now: defer to a versioned capability
   with complete argument-buffer schema; refuse indirect in the initial P2 profile.
8. **E4.1 CHANGED.** Earlier: "outside live frame callback ⇒ `:outdated`". Now: removed
   RAF-provenance refusal; same-task texture-lifetime critical section only; driver owns
   cadence; `:outdated` = stale generation. Grounded in w3.org + `DW:28`.
9. **A5.4 CHANGED.** Earlier: 8-symbol headerless safe-int ABI. Now: complete versioned ABI
   (ctx/length/status/ownership, in-band controls, bounded codec, independent decoders, copy-in,
   no unwind); checked u64 in mock AND native; G7 framing + W2 retained; 22 implemented exports.
10. **Counts CHANGED (verified).** `D:39-41` "55-opcode"/"~580-line" → **57 record kinds** /
    **1,367 custodian lines**; remove volatile counts per D4; justification cites ceremony not
    LoC. Correct before consuming the draft.
11. **OQ-1 / E1.1 CHANGED.** Earlier: `refused :post-submit? true` + guaranteed zero GPU effect.
    Now: G1 dispatched/validated/`:execution-failed` distinction; only pre-dispatch rejection is
    zero-effect; unknown-effect isolates epoch.
12. **OQ-3 CHANGED.** Earlier: named resources "evictable-with-rebuild from World". Now: derived
    caches evict freely; named resources resident until release unless producer opts into an
    explicit reconstructible protocol; NO implicit boundary World-rebuild; correlated
    eviction/needs-upload evidence.
13. **OQ-5a CHANGED.** Earlier: retire W2. Now: KEEP dual-bound final-byte encode benchmark
    retargeted to the new codec (p95 ≤ 2 ms AND ≤ 1.10× baseline), independent reader; NWGP
    positional golden vectors die, encode gate survives.
14. **OQ-5b CHANGED (owner directive).** Earlier: deprecate-until-parity WINDOW. Now: single
    cutover unit, no coexistence; under B IN-PLACE replacement of wire/custodian implementations
    (namespace/consumers/registry/doc survive), coverage-before-deletion gate in-unit. Parity
    substance preserved; Flutter/baseline retirement stays P3-gated.
15. **5c composer `admit` CHANGED (verified).** Earlier: "admit calls `append!`". Now: `admit`
    stays PURE (`C:composer.cljc:382-395` returns `[:closed-plan plan]`); the terminal driver
    appends and feeds dispositions back (codex D2). `assemble`/`append-fragment` payload shape
    changes too — `:225-467` not literally untouched.
16. **A5.3 CHANGED.** "Relocated verbatim" must NOT preserve `V:422` blocking-drain wording →
    async prefix progress; host-local isolated waits are test policy only.
17. **NEW finding — manifest validators relocate to Layer-1.** `schema/valid-semantic-profile?`
    (`B:schema.cljc:765`) + `valid-target-manifest?` (`:790`) are graphics-agnostic SPI/profile
    validators (used by `catalog_test:39`, `schema_test:196-202`); they move to
    `dao.postgraphics.profile` / `yang.frontend`, NOT kept in the GPU boundary and NOT deleted
    with the wire. Callers re-point even under B.
18. **NEW finding — `word` is producer cadence math, not just retired ceremony.**
    composer/compute/media use `word/{add,sub,mul,<=?,compare,from-number,pair?,u32?}` for
    microsecond timing (`C:composer.cljc:228-430`, `compute:8`, `media:9-11`); `word` KEPT in
    place. `ledger/open` budget clamp used by `catalog.cljc:58` (producer-side) survives.
19. **Shape-B churn savings clarified.** Consumers' requires mostly SURVIVE (namespace stays);
    registry shard `dao.nao` UNCHANGED; BOTH dependency audits UNCHANGED (roots stay
    `dao.nao.wgpu`); `V:52` compute-umbrella framing UNCHANGED; `dao.nao.wgpu.web`/`.jolt` names
    reused. The substantive work is the call-shape migration (composer re-target, mock command
    maps, wire-codec test death) + Layer-1 manifest relocation — identical to A; only the
    require-renames/registry/doc-title churn of A is avoided.
20. **Rust probe clarified.** `headless_readback.rs:687` is a doc COMMENT, not a Clojure ns
    dependency; the probe exercises the old layout-2 native C ABI (22 exports). Its re-target to
    the minimal batch ABI is P3 (G7), NOT part of the Clojure cutover; replacing the
    wire/custodian does not break the probe. Comment re-points to the merged `dao.nao.wgpu.md`
    acceptance section.
21. **NEW — owner essence + completeness bar (this pass).** Canonical positioning sentence
    (owner-ratified, near-verbatim) opens `dao.nao.wgpu.md` §1 and answers "what is this" in
    A5.1: *"dao.nao.wgpu is essentially reframing WGPU API as a dao.stream API. WGPU
    functionality is available as a dao.stream."* Framing is **API-translation-by-stream** (NOT a
    library logging to a stream, NOT an NWGP wrapper — rejected Option 2). "Available as" makes
    **COMPLETENESS the acceptance bar**: new **COVERAGE AUDIT (A1.1)** maps all 22 native exports
    → command/fact equivalents (derived view/sampler/pipeline interned but capability reachable;
    `layout_version` → seam `abi_version`; production `:readback` added beyond the old test-only
    path) — **no capability gap**. Hosts-only real WGPU calls folded into the AXIOM-CONFORMANCE
    opening (axiom 1 explicit-local-direct-I/O); portable code sees only the stream.

**Bottom line:** RATIFY-WITH-EDITS, **SHAPE B (owner-binding)**. Apply the owner essence opening
line + API-translation-by-stream framing, the in-place ns layout (A1) + native-seam coverage
audit (A1.1), the `dao.nao.wgpu.md` restructure (A5) consuming the draft to a pointer stub, the
`:dao.nao.wgpu/*` keyword identities (zero landed blast radius), the AXIOM-CONFORMANCE section in
`dao.nao.wgpu.md`, the single coverage-gated cutover unit (A3/A4), and the Round-B amendments;
answer OQ-1…OQ-5c per the disposition table; then lift the Wave D hold per `1797534711960` §4
(findings reconciled → owner ratification → tracker updated with the ratified Layer-3 contract
+ in-place cutover tasks + new Wave-D acceptance criteria). The owner's simplification is
architecturally sound: `dao.nao.wgpu` reframes the WGPU API as a `dao.stream` API — WGPU
functionality available as a `dao.stream`, complete against the native seam (A1.1) — keeping the
`dao.nao.wgpu` identity, consumers, registry and doc, replacing the NWGP ceremony in place with a
`dao.stream`-conforming boundary, preserving every v11 safety guarantee inside the boundary, and
retiring the old wire/custodian in one coverage-gated unit with no coexistence window.
