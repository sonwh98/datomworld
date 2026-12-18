Completed-GMT: 2026-12-17 20:05:15 GMT
Completed-Local: 2026-12-18 03:05:15 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: sess_2354266a-c0f4-4958-8a03-775515924b76 (brief 1797537305000; continues the architect ruling thread of 1797535037000 / 1797536356000)
# Revision: ROUND-A re-issued under owner-ratified SHAPE B — FINAL PACKET v2

Role: Lead System Architect. READ-ONLY except this findings file. Naming is CLOSED (owner
veto). This is the surgical Shape-B inversion of my own ROUND-A work and the single
owner-ratification surface. No re-deliberation of naming.

**Reference convention.** `A` = my prior amendment
`collab/dao-postgraphics/1797536356000-architect-dao-stream-wgpu-amendment.qwen4-max.findings.md`.
Its substantive rulings (E-edit reversals, ROUND-B codex adjudication, A1–A6 cutover mechanics,
AXIOM-CONFORMANCE content, COVERAGE AUDIT) STAND. Where content is name-independent I write
**"carry across from A§n"** instead of repeating. `D:` = `docs/design/dao.stream.wgpu.md`
(draft, consumed); `NW:` = `docs/design/dao.nao.wgpu.md` (surviving doc, rewritten); `V:` =
`docs/design/dao.postgraphics.v11.md`; `DW:` = `docs/design/datom.world.md`; `B:` = merged
`src/cljc/dao/nao/wgpu/*`; `C:` = `src/cljc/yang/postgraphics/*`. Cites verified at `3fc58823`.

## Owner ruling chain (verbatim — FINAL, naming CLOSED)

1. "I am also fine with keeping dao.nao.wgpu as long as it is framed as exposing functionality
   of WGPU as dao.stream conforming with axiom 1 and axiom 2"
2. "i want the ideas in dao.stream.wgpu.md in dao.nao.wgpu.md"
3. ":dao.stream.wgpu/* not used of we are folding it into dao.nao.wgpu"
4. "dao.nao.wgpu is essentially reframing WGPU API as a dao.stream API. WGPU functionality is
   available as a dao.stream"
5. **"Veto — keep Shape B as instructed."**

**Residual dissent (naming only — owner-reserved, closed; one line, ends here per workflow step
7):** I preferred Shape A for the essence-name `dao.stream.wgpu`, the `dao.stream.datagram`
data-identity precedent, the layer-0 stream shard, and rename-window economics — owner vetoed;
Shape B stands and naming is closed.

All substantive rulings below are RE-TARGETED to `dao.nao.wgpu` / `:dao.nao.wgpu/*` identities,
not rewritten.

---

## 1. SYMBOL MAP (B) — surviving target family `dao.nao.wgpu.*`, decided final ns layout

**Decided final namespace layout** (in-place; refines A§A1's successor names per brief §1:
`schema`→`command`, `custodian`→`boundary`; `word`/`ledger`/`mock` retained):

| Module | Disposition | Role |
|---|---|---|
| `dao.nao.wgpu.word` (`B:word.cljc`, 78L) | **RETAIN** | internal checked u64 `[lo hi]` math (byte accounting + producer cadence timing); ratified `V:453` |
| `dao.nao.wgpu.ledger` (`B:ledger.cljc`, 193L) | **RETAIN** | internal residency math + policy: sizing, budget defaults/clamp, admission predicate `fits?`, deterministic `reclamation`, 4-phase transitions (the `.residency` home; kept name — `catalog.cljc:3` requires it) |
| `dao.nao.wgpu.command` | **NEW** (replaces `schema.cljc` wire/codec) | declarative command/fact VOCABULARY schema: 5 command kinds + fact table + closed enum/usage tables + canonical descriptor digest + canonical command codec (native P3) + `utf8` helper |
| `dao.nao.wgpu.boundary` | **NEW** (replaces `custodian.cljc`) | boundary reducer / command interpreter: `append!` validation, admission predicate, interning by canonical digest, residency state machine, pin-through-completion retirement, same-task present, fact deposition |
| `dao.nao.wgpu.mock` (`B:mock.cljc`, 104L) | **RETAIN ns, MIGRATE shape** | deterministic command-map oracle + fault injection (`open/accounting/event/execute/replay`) |
| `dao.nao.wgpu.web` | **NEW (P2)** | browser seam `src/cljs/dao/nao/wgpu/web.cljs` (`V:449` name reused) |
| `dao.nao.wgpu.jolt` | **NEW (P3)** | native seam `src/jolt/dao/nao/wgpu.jolt` + `native/jolt-wgpu` (`V:491` name reused) |
| `dao.nao.wgpu.schema` | **RETIRED ns** | wire/codec → `command`; `utf8` → `command`; manifest validators → Layer-1 |
| `dao.nao.wgpu.custodian` | **RETIRED ns** | external reducer → `boundary` |

**Symbol fates: carry across from A§A1** (word 13 public KEEP; ledger 23 public KEEP, producer
ceremony retires; schema split — `utf8` KEEP→`command`, `enums/masks` REWRITE→vocabulary tables,
`records/opcodes/version*/header-size/encode/decode/fact-events/bit-present?/includes?` RETIRE,
`descriptor-bytes/allocation-bytes` RELOCATE inside `boundary` interning,
`valid-semantic-profile?`/`valid-target-manifest?` RELOCATE→Layer-1; custodian `open/reply/step`
REPLACE→`boundary`; mock 5 public MIGRATE). **Only successor-name substitutions change:**
A§A1's "`dao.nao.wgpu.schema` REWRITE" → here `dao.nao.wgpu.command` NEW + `schema` ns retired;
A§A1's `boundary` decision stands. `utf8` disposition: `dao.nao.wgpu.command/utf8` (callers
`wgpu.cljc:45`, `wgpu_test:54`, `generic_test:17` re-point schema→command). Profile-validation
disposition: carry across from A§A1 + A§FINAL item 17 (Layer-1 `dao.postgraphics.profile` /
`yang.frontend`; callers `catalog_test:39`, `schema_test:196-202`).

## 2. DOC FOLD PLAN — D §§1–9 + E1.1–E4.2 + AXIOM-CONFORMANCE + ROUND-B → INTO `dao.nao.wgpu.md`

**Existing NW section fates** (survive-as-is in substance / rewritten / die-with-wire):

| NW section | Fate | Fold source |
|---|---|---|
| §1 Authority/stream shape (`NW:5-24`) | **REWRITE**; positional example `NW:17-23` DIES | `D:` §1 + §3 (creation/identity/descriptor) + **owner essence opening line** (A§Essence) |
| §1.1 AXIOM-CONFORMANCE | **NEW** | carry across from A§AXIOM (B identities, hosts-only opening) |
| §2 Representation/framing (`NW:25-82`) | **DIE** (positional framing/40-byte header/ordinal enums); replaced | `D:` §2 Values + §2.1 command kinds + E2.1–E2.6 + G2 ordered `:steps`; semantic enums survive as vocabulary tables |
| §3 Record dictionary (`NW:83-206`) | **DIE** (positional records/opcodes); pointer to `V:` §7 transplant ledger only | `D:` §2.1/§2.2 command/fact schema + whole-message validation |
| §4 Single writer/progress/evidence (`NW:207-229`) | **REWRITE**; transition TABLE `NW:214-225` survives in substance; `custodian/step` framing `NW:209` → `boundary`; **Blocking-drain row `NW:222` → async prefix progress** (codex A5.3); readback para `NW:227-229` survives (256-byte stride/staging, D3) | `D:` §4 + E1.1/E1.2/E1.4 + G1/G8 + E3.1 inv 1–12 |
| §5 Device residency (`NW:230-249`) | **REWRITE** as boundary-internal; rules survive in substance | `D:` §5 + E3.1 inv 2/3/5/6 + ledger math + G4 |
| §6 Native boundary (`NW:250-285`) | **REWRITE**; ownership/rc/copy-in/no-unwind notes **survive until P3**; 18-symbol/`execute_batch` → minimal batch ABI | `D:` §6 + A5.4 complete versioned ABI + G7; old layout-2 22-export noted as predecessor |
| §7 Semantic profile/Target catalog (`NW:288-328`) | **RELOCATE** to Layer-1 (graphics-agnostic) | `dao.postgraphics.profile` / `yang.frontend` docs |
| §7 Static/cadence contracts (`NW:329-359`) | **SURVIVE/REWRITE** | `D:` §7 portable terminal + composer cadence (`C:225-467`) + D2/G6 |
| §8 Golden packets/review gates (`NW:360-474`) | **REWRITE**; NWGP golden packets A–F DIE | `D:` §9 gates + canonical command goldens + mock parity + four-runtime differential + residency/retirement parity gate + COVERAGE-AUDIT gate (§8) |
| Acceptance (`NW:475-479`) | **SURVIVE** in substance (re-keyed) | 2/255 SDR + W2 dual-bound (retargeted) + cross-host parity (P3 native leg) |

E-edit placement: E1.1/E1.2/E1.4→§4; E2.1–E2.6→§2/§3 vocabulary; E3.1→§4/§5 invariants;
E4.1/E4.2→§4 presentation + §6; ROUND-B amendments fold into their respective sections
(dispositions carry across from A§ROUND-B).

**Draft-doc disposition — `docs/design/dao.stream.wgpu.md` → 5-line supersession pointer
(proposed exact text; pointer stub is default, deletion needs owner OK):**

```
# dao.stream.wgpu — SUPERSEDED (non-canonical pointer)

Consumed into [`dao.nao.wgpu.md`](./dao.nao.wgpu.md) per owner ruling 2026-12-18:
"i want the ideas in dao.stream.wgpu.md in dao.nao.wgpu.md". The contract is `dao.nao.wgpu.md`;
command/fact data identities are `:dao.nao.wgpu/*`. Review provenance: findings 1797535037000 /
1797535038000 / 1797535881000 / 1797536356000 cite draft `D:` lines preserved in git history.
Do not implement against this file.
```

## 3. KEYWORD + FACT IDENTITIES (B) — `:dao.nao.wgpu/*` enumeration + datagram mitigation

**Renamed command kinds** (`D:` §2.1): `:dao.nao.wgpu/resource`, `/program`, `/pass`,
`/readback`, `/surface`.
**Renamed fact kinds** (`D:` §2.2 `:251-262` + ROUND-B additions): `:dao.nao.wgpu/ready`,
`/submitted`, `/presented`, `/completed`, `/readback-ready`, `/readback-failed`, `/refused`,
`/diagnostic`, `/lost`, `/closed`, **`/acceptance-unknown`** (E1.1), **`/execution-failed`** (G1).
**Renamed envelope/value keys** (`D:` §2): `/op`, `/event`, `/device`, `/epoch`, `/request`,
`/sequence`, `/id`, `/action`, `/kind`, `/usage`, `/size`, `/offset`, `/data`, `/format`,
`/extent`, `/mips`, `/samples`, `/layout`, `/lease`, `/digest`, `/wgsl`, `/bindings`, `/vertex`,
`/attempt`, `/surface`, `/passes`, `/present?`, `/source`, `/slot`, `/generation`, `/alpha`,
`/transfer`, `/result`, `/milestone`, `/reason`, `/detail`, `/stride`, `/backend` — all
`:dao.nao.wgpu/*`.
**Stream TYPE discriminator stays in the dao.stream family registry:** `:dao.stream/type
:dao.stream/wgpu` (`D:288`) is a `:dao.stream/` type keyword, NOT a `:dao.stream.wgpu/*` command
keyword — unaffected by the owner's data-identity ruling.

**The ONE genuine cost (datagram-precedent tension) + single-sentence mitigation (declare in
`dao.nao.wgpu.md` §1):**
> "The stream TYPE (`:dao.stream/type :dao.stream/wgpu`) conforms to the `dao.stream` family
> conventions — the `dao.stream.datagram` precedent governs the type axis — while the DATA
> identity of commands and facts is `:dao.nao.wgpu/*` per owner ruling; type-family and
> data-identity are distinct axes, so the precedent is honored, not violated."

## 4. CALLER MIGRATION (B) — 11 files; require lines STAY except where a ns is replaced

Call-shape changes are **identical to A§A2 — carry across from A§A2 + A§A2.1** (composer
re-target: drop u64 ID alloc/descriptor-bytes/allocation-bytes/encode/7-tuple; emit
`:dao.nao.wgpu/pass` command maps; `word` cadence timing survives; `admit` stays PURE, driver
appends). Require-line deltas under B:

| # | File | Require under B |
|---|---|---|
| 1 | `catalog.cljc:3` | `dao.nao.wgpu.ledger` **STAYS**; `:58` `ledger/open` unchanged |
| 2 | `wgpu.cljc:9` | `dao.nao.wgpu.schema` → **`dao.nao.wgpu.command`** (`utf8`); `:45` unchanged shape |
| 3 | `composer.cljc:6-7` | `schema`→**`command`**, `word` **STAYS**; re-target carry across A§A2.1 |
| 4 | `compute.cljc:2` | `dao.nao.wgpu.word` **STAYS**; `:8` unchanged |
| 5 | `media.cljc:2` | `dao.nao.wgpu.word` **STAYS**; `:9-11` unchanged |
| 6 | `generic_test.cljc:6-7` | `mock` **STAYS**, `schema`→**`command`**; `:23` batch→command map (carry across) |
| 7 | `dependency_test.clj:59` (yang) | roots `src/cljc/dao/nao/wgpu` + prefix `dao.nao.wgpu.` **STAYS** (file-seq auto-picks `command`/`boundary`; `≥5` holds: word/ledger/command/boundary/mock); **no edit** |
| 8 | `wgpu_test.cljc:7` | `schema`→**`command`** (`utf8`); `:54` digest survives |
| 9 | `catalog_test.cljc:3` | `:39` `valid-target-manifest?` → **Layer-1 `yang.frontend`** (carry across A§FINAL 17) |
| 10 | `composer_test.cljc:5-7` | `custodian`→**`boundary`**, `mock` **STAYS**, `schema`→**`command`**; `:56` positional round-trip DIES (carry across) |
| 11 | `headless_readback.rs:687` | doc COMMENT only; re-point to merged `dao.nao.wgpu.md` acceptance section (line shift). No Clojure ns dependency; old layout-2 ABI re-target is P3 (carry across A§A2 #11) |

**Edits B AVOIDS vs A:** the `subsystems.edn` `dao.nao` comment edit (A dropped wgpu custody; B
keeps it — §5), the dependency-audit root/prefix re-point to `dao.stream.wgpu` (B stays
`dao.nao.wgpu`), the new layer-0 `dao.stream` shard join (B none), and the `dao.nao.wgpu.md`
doc-title retirement (B keeps/rewrites it). The Rust probe doc-comment re-point is needed under
**both** (doc rewrite shifts line numbers); B targets `dao.nao.wgpu.md`, A targeted
`dao.stream.wgpu.md`.

## 5. REGISTRY — `dao.nao` shard UNCHANGED; NO new layer-0 shard

A§A5/§FINAL-17 registry bullet (Shape A: boundary joins layer-0 `dao.stream` shard + edit
`dao.nao` comment) is **INVERTED**: the boundary stays `dao.nao.wgpu` under the existing
`dao.nao` layer-1 shard. **Exact text, UNCHANGED** (`src/dev/subsystems.edn:40-45`):

```edn
  ;; v11 compute umbrella (docs/design/dao.nao.md §2): device-side custody,
  ;; streams and terminals; zero upward deps by contract. Registry layer gates
  ;; it beside its consumer stack (postgraphics v11 plan, R11 seam).
  {:name "dao.nao"
   :prefixes ["dao.nao"]
   :layer 1}
```

No new shard, no comment edit, no layer change. The `dao.stream` layer-0 shard
(`subsystems.edn:7-9`) is untouched (it gates `dao.stream.*`, not the boundary).

## 6. CUTOVER UNIT + TEST MIGRATION (B) — carry across with identity substitutions

**Mechanics: carry across from A§A3 + A§A4**, substituting `dao.stream.wgpu`→`dao.nao.wgpu`,
`schema`→`command`, `custodian`→`boundary`. **Coverage-before-deletion confirmed under in-place
replacement:** ONE atomic merge unit lands `dao.nao.wgpu.boundary` + `command` vocabulary +
`mock` (command maps) + kept `word`/`ledger` + migrated suites + re-targeted composer; the gate
(mock passes every migrated custody invariant AND composer drives the three §9 workloads to
2/255 SDR on the browser leg) is GREEN **before** step 5 deletes the OLD implementations
(`schema.cljc` positional wire/codec, `custodian.cljc` external reducer, old mock batch shape)
IN THE SAME unit. The `dao.nao.wgpu` namespace, consumers, registry and doc survive; no
coexistence of old NWGP wire and new boundary on master; no deprecation window. Test migration
(3 B suites: custodian_test 19→boundary/mock, schema_test 7 wire-codec dies + word arithmetic
survives + manifest validators→Layer-1, dependency_test 1 unchanged; 5 C tests; Jolt 8-suite
lane re-runs; probe old-seam regression until P3): **carry across from A§A4**.

## 7. V11 A5.x (B wording) — `dao.nao.wgpu` identities; umbrella stays coherent

- **A5.1** (`V:368`): "superseded" → "**replaced in place in the cutover unit**; `dao.nao.wgpu`
  is the sole Layer-3 boundary." **One-sentence "what is this" (owner essence):** *"dao.nao.wgpu
  is essentially reframing WGPU API as a dao.stream API — WGPU functionality is available as a
  dao.stream."* API-translation-by-stream (not library-logging, not NWGP wrapper); completeness
  audited against the 22 native exports (§8).
- **A5.2** (`V:376`): positional wire **deleted in the cutover unit**; canonicalization/
  pipeline-identity/trusted-module/same-task preserved inside `dao.nao.wgpu` §5.1; historical
  NWGP framing → `V:` §7 ledger pointer only. (Carry across A§A6 A5.2.)
- **A5.3** (`V:409,:427`): external `dao.nao.wgpu.custodian/step` **replaced in place by
  `dao.nao.wgpu.boundary`**; "relocated verbatim" must NOT preserve `V:422` blocking-drain →
  async prefix progress; host-local isolated waits test policy only. (Carry across A§A6 A5.3.)
- **A5.4** (`V:451,:453,:455`): minimal-batch direction + COMPLETE versioned ABI
  (ctx/length/status/ownership, in-band controls, bounded codec, independent portable+Rust
  decoders, copy-in, no unwind); checked u64 in mock AND native; G7 framing + W2 retained; 22
  implemented layout-2 exports noted; P3. (Carry across A§A6 A5.4.)
- **A5.5** (`V:532-537`): **W2 KEPT retargeted** to new-codec final bytes (p95 ≤2 ms AND ≤1.10×
  baseline); native falsifiers retargeted; admission rows 5–8/24 UNCHANGED. (Carry across A§A6.)
- **A5.6** (`V:490-491`): NWGP `schema` codec + `custodian` reducer DELETED in unit (→`command`
  + `boundary`); `word`+`ledger` KEPT; manifest validators→Layer-1; coverage migrated FIRST.
  (Carry across A§A6.)

**Layering re-smoothed (one sentence, `V:52` stays coherent):** the boundary is `dao.nao.wgpu`
exposing a `dao.stream`, compute producers `dao.nao.compute`/`dao.engine` target it internally
under the same `dao.nao` umbrella, and future device boundaries follow `dao.nao.cuda`/
`dao.nao.rocm` per owner naming — so the compute-umbrella framing of `V:52` is preserved, not
broken.

## 8. COVERAGE-AUDIT — carry across from A§A1.1 (already delivered, 22 symbols)

**Carry across from A§A1.1** in full: the 22 production exports (`native/jolt-wgpu/exports.darwin:1-22`;
FFI `src/jolt/dao/postgraphics/wgpu.jolt:18-77`) each map to a `:dao.nao.wgpu/*` command/fact
equivalent — device/queue lifecycle→`create!`/`close!`+`:ready`/`:closed`; caps/epoch/extensions→
`:ready`; errors→`:refused`/`:diagnostic`/`:lost`; `poll`→`:facts` cursor; buffer/texture/region
writes→`:resource :put/:patch`+`:uploads`; `submit_frame`→`:pass`; surface attach/detach/resize→
`:surface :configure/:detach`; derived view/sampler/pipeline interned (capability reachable via
`:bind`/`:program`/`:pass`); `layout_version`→seam `abi_version` (P3, not a WGPU capability);
production `:readback` added beyond the old test-only path. **Verdict: NO capability gap** —
"available as a dao.stream" satisfied; this audit is a `dao.nao.wgpu.md` §8 release gate.

## 9. FINAL PACKET v2 — single owner-ratification surface

Everything the owner ratifies in one stroke:

1. **Essence/framing (owner-ratified):** opening line of `dao.nao.wgpu.md` §1 + A5.1 answer —
   *"dao.nao.wgpu is essentially reframing WGPU API as a dao.stream API. WGPU functionality is
   available as a dao.stream."* API-translation-by-stream; NOT library-logging-to-stream; NOT
   NWGP wrapper (rejected Option 2). Hosts are the only place real WGPU calls happen; portable
   code sees only the stream.
2. **Naming (CLOSED):** Shape B; `dao.nao.wgpu` surviving ns family + doc; `:dao.nao.wgpu/*`
   data identities; draft folded into `dao.nao.wgpu.md`, draft→5-line pointer stub (§2).
   Residual dissent recorded above (one line, ends here).
3. **Final ns layout (§1):** `word`+`ledger` RETAIN; `command` NEW (replaces `schema` wire);
   `boundary` NEW (replaces `custodian`); `mock` RETAIN/migrate; `web`(P2)/`jolt`(P3);
   `schema`/`custodian` ns retired; manifest validators→Layer-1.
4. **E-edits (B identities) — substance carry across from A§ROUND-B + A§A1–A6:** E1.1
   acceptance-unknown + G1 `:execution-failed` (not zero-effect post-submit refused); E1.2
   observably-gone; E1.3 **retain ratified u64 pairs** (`V:453`) + G5 dedup/non-consumption/
   stale-floor (epochs u32); E1.4 seam rule; E2.1 mips = authored Yang steps (NOT boundary-auto);
   E2.2 indirect DEFERRED (versioned capability); E2.3 planar NV12 float/P010 R16Uint (not uint
   unorm); E2.4 storage access (`:write-only` not a WebGPU storage-buffer layout); E2.5 full
   stencil/attachment state; E2.6/G2 ordered `:steps` (interleaved copies, texture-to-buffer);
   E3.1 §5.1 inv 1–12 (inv 1 explicit P2 ingress — Flow `:single-writer?` is P4; inv 7 command
   carries expected revision; inv 2/4 no rollback after uncertain dispatch; inv 12 same injected
   schedule); E4.1 same-task lifetime ONLY (RAF-provenance refusal REMOVED, w3.org + `DW:28`);
   E4.2 swapchain-credit `full` + outdated-generation recovery.
5. **ROUND-B dispositions (UNCHANGED from my ruling) — carry across from A§ROUND-B:** the 6
   codex disputes as left — E1.3 **AMENDED** (concede u64 pairs), E2.1 **CONCEDED** (authored
   Yang), E2.2 **CONCEDED** (defer), E4.1 **AMENDED** (remove RAF provenance), A5.4 **AMENDED**
   (complete ABI), counts **UPHELD** (**57** record kinds / **1,367** custodian lines verified;
   draft 55/580 + deepseek 59 wrong).
6. **OQ table — FINAL recommendations under B:** OQ-1 late validation settlement + G1
   dispatched/execution-failed (AMENDED); OQ-2 defer indirect, CPU-encode baseline (UPHELD);
   OQ-3 derived caches evict freely, named resources resident-until-release unless explicit
   reconstructible protocol, NO implicit boundary World-rebuild (AMENDED); OQ-4 driver owns
   cadence, no ambient RAF predicate (AMENDED); OQ-5a **KEEP W2** retargeted dual-bound encode
   (CONCEDED); OQ-5b single in-place cutover unit, no deprecation window, parity substance
   preserved, Flutter/baseline retirement P3-gated (SUPERSEDED by owner); OQ-5c browser-first
   Wave D, Chrome demo = browser leg only, cross-host parity open to P3 (UPHELD w/ qualification).
7. **Cutover unit (§6):** one atomic merge unit, coverage-before-deletion, old wire/custodian
   code deleted in the same unit that lands boundary+command+mock+migrated suites+re-targeted
   composer; namespace/consumers/registry/doc survive; no coexistence.
8. **Doc-fold plan (§2)** + draft→pointer stub; **registry (§5)** `dao.nao` shard unchanged, no
   new layer-0 shard; **caller migration (§4)** requires stay except `schema`→`command`/
   `custodian`→`boundary`/manifest→Layer-1.
9. **COVERAGE AUDIT (§8):** 22 native exports → `:dao.nao.wgpu/*` equivalents, no capability
   gap; §8 release gate.
10. **AXIOM-CONFORMANCE (B identities) — carry across from A§AXIOM:** lives in
    `dao.nao.wgpu.md` §1.1; axiom 1 (append-only command/fact streams; Chrome WebGPU + Jolt
    wgpu-native named explicitly-local non-migratable seams; hosts-only real WGPU calls),
    axiom 2 (boundary is one interpreter; mock/replay/executor read the same append-only data;
    stream owns no privileged semantics), `DW:28` no-callbacks; **peer-terminal framing is a
    testable DESIGN REQUIREMENT** (multi-observer facts + four-runtime mock differential +
    DaoStar peer-demo).
11. **Residual dissent (naming only):** one line above; closed.

**Bottom line:** RATIFY-WITH-EDITS, **SHAPE B (owner-binding, naming CLOSED)**. Ratify items
1–11 in one stroke: `dao.nao.wgpu` reframes the WGPU API as a `dao.stream` API — WGPU
functionality available as a `dao.stream`, complete against the 22-symbol native seam — with the
NWGP ceremony replaced in place by a `dao.stream`-conforming boundary, every v11 safety
guarantee preserved inside it, and the old wire/custodian retired in one coverage-gated unit
with no coexistence window. Then lift the Wave D hold per `1797534711960` §4 (findings
reconciled → owner ratification → tracker updated with the ratified Layer-3 contract + in-place
cutover tasks + new Wave-D acceptance criteria).
