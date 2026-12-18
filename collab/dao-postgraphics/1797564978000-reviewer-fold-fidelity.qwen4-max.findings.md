Completed-GMT: 2026-12-18 03:47:17 GMT
Completed-Local: 2026-12-18 10:47:17 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: sess_f6f1fa06-8a03-4697-919b-78b1d2ccb843 (brief 1797564978000 + owner errata addendum 1797564968315; fidelity verification of my own ratified FINAL PACKET v2, independent of the GPT-family implementer)
# Fidelity review — doc fold branch vs ratified FINAL PACKET v2 + owner errata

Role: Lead System Architect (fidelity verification of my own ratified text). READ-ONLY except
this findings file. No doc, code, registry or test was edited.

**VERDICT: FIX-ROUND** — one P1 (F4, errata Fix-1 cutover-gate circularity) + three P2 (F1 errata
Fix-2 keyword table; F2 stub false history; F3 dropped A5.1 sentence). The packet *transcription*
is largely faithful, but the owner errata is a REQUIRED conformance surface issued after the
brief: **any errata nonconformance = FIX-ROUND even where the transcription was faithful.** F1
and F4 are exactly that case — the doc faithfully transcribes packet text that the errata now
corrects. Fix 3 and Fix 4 are independently verified CLEAN.

## Required conformance surface — owner errata (quoted verbatim)

`collab/dao-postgraphics/1797564968315-orchestrator-shape-b-ratification-errata.prompt.md`
(owner artifact, Created 2026-12-18 03:36:08 GMT, AFTER brief 1797564978000). Authority §1:
"Apply all four fixes below when folding FINAL PACKET v2 into … No re-litigation of naming or
substantive Architect rulings is authorized." The four fixes, quoted:

> **Fix 1 — Resolve circularity in the single-unit cutover gate.** Defect: `1797537305000` §6
> gates deletion … inside the *first* cutover merge unit on *"composer drives the three §9
> workloads to 2/255 SDR on the browser leg"*, while `1797536356000` A6 schedules
> `dao.nao.wgpu.web` + the portable terminal + the 3-workload browser leg *after* that first
> cutover merge. Fix: **Wave D Unit 1 (In-place cutover unit)** … **Coverage-before-deletion gate
> for Unit 1:** 4-runtime `dao.nao.wgpu.mock` custody parity (all migrated behavioral invariants
> in `dao.nao.wgpu.md` §5.1) + migrated B/C test suites + Jolt 8-suite lane + CPU-oracle pixel
> parity. **Wave D Unit 2 (Browser seam + terminal + P2 exit):** Lands `dao.nao.wgpu.web` +
> portable `dao.postgraphics.wgpu` terminal adapter + 3-workload Chrome visual spot-check demo
> (`≤ 2/255` SDR on the browser leg). Cross-host §9 gate 5 remains open until the P3 native leg
> (`dao.nao.wgpu.jolt`). *(Alternative only if the Architect explicitly prefers one combined PR
> … Do not leave Unit 1 gated on code scheduled in Unit 2.)*

> **Fix 2 — Sync the closed `:dao.nao.wgpu/*` keyword table.** Replace `:dao.nao.wgpu/passes`
> with `:dao.nao.wgpu/steps` (`G2`: ordered render/compute/copy steps). Add
> `:dao.nao.wgpu/uploads` (`D1`: bounded inline immutable per-frame staging). Add
> `:dao.nao.wgpu/dispatched` (`G1`: provisional queue-sequence fact prior to validation
> settlement). Add `:dao.nao.wgpu/evicted` (`OQ-3`: correlated eviction/needs-upload fact for
> opt-in reconstructible logical resources). Include `:dao.nao.wgpu/stencil-reference` (`E2.5`)
> and explicit expected/next revision fields (`G3`: generation/revision expectations on
> reads/writes).

> **Fix 3 — Eliminate `dao.nao.wgpu.schema` carry-across drift.** Standardize strictly on
> `dao.nao.wgpu.command` … Reserve `dao.nao.wgpu.schema` solely for references to the retired
> Slice B file being deleted in the cutover unit.

> **Fix 4 — Scrub stale safe-int `:request`/`:sequence` prose.** … checked `[lo hi]` u64 pairs
> (`dao.nao.wgpu.word`) for `:request`, `:sequence`, byte totals, and wide offsets across all
> four runtimes (with exact u32 `:epoch` and `:generation`) … zero leftover safe-int prose from
> `1797535037000` E1.3.

## Object and method

Branch `docs/nao-wgpu-stream-fold` @ `6b83ef6e` (worktree `/Users/sto/workspace/datomworld-stream-fold`),
base `acc603a8`. Diff = 3 design docs, +881/−489 (NW +798/−397, V +76/−92, stub +7/−0). I opened
every cited line rather than trusting the checklist or the seat's localization:

- Read `docs/design/dao.nao.wgpu.md` (880L) in full; `docs/design/dao.postgraphics.v11.md` (531L)
  full diff vs base; `docs/design/dao.stream.wgpu.md` stub (7L) in full; the 447-line untracked
  draft `D:` in the main checkout for fold-source provenance.
- Byte-compared the v11 §9 region base vs tip (`diff` of exact line ranges).
- Verified counts against committed base source (`schema.cljc:104-163`, `custodian.cljc` wc,
  `native/jolt-wgpu/exports.darwin`).
- Grepped each errata Fix-2 keyword (namespaced vs bare vs absent), every `dao.nao.wgpu.schema`
  occurrence (Fix 3), and safe-int residue (Fix 4); opened the §8.2 gate, §2 inventory and §3.1
  fact table.

Cites: `NW:` = `docs/design/dao.nao.wgpu.md`, `V:` = `docs/design/dao.postgraphics.v11.md`,
`D-stub:` = `docs/design/dao.stream.wgpu.md` (all @ `6b83ef6e`). `Packet:` =
`1797537305000-architect-shape-b-revision.qwen4-max.findings.md`; `A:` =
`1797536356000-architect-dao-stream-wgpu-amendment.qwen4-max.findings.md`; `Q:` =
`1797535037000-architect-dao-stream-wgpu-review.qwen4-max.findings.md`; `T:` =
`1797364200000-orchestrator-p2-gate-tracker.md`; `Err:` = the errata above.

## Errata conformance — independent verification (Fix 1–4)

- **Fix 1 — NONCONFORMANT (F4, P1).** `NW:803-804` gates Unit-1 deletion on "2/255 SDR
  browser-leg results for all three §9 workloads through the re-targeted composer", but the
  browser seam (`NW:618` P2 `dao.nao.wgpu.web`), portable terminal and Chrome demo (`NW:809`) are
  Unit-2 deliverables scheduled AFTER the cutover (`A:452-460` A6). The Unit-1 deletion gate is
  circular — it requires code that does not exist in Unit 1. This faithfully transcribes
  `Packet:180-182` / `A:354-356`, which the errata now corrects. The cross-host-open-to-P3 part is
  already right (`NW:871`); the defect is specifically the Unit-1 gate.
- **Fix 2 — NONCONFORMANT (F1, P2).** Verified keyword-by-keyword in the delivered NW:
  `:dao.nao.wgpu/steps` ABSENT namespaced (bare `:steps` at `NW:135,261,296`; inventory still
  lists `passes`); `:dao.nao.wgpu/uploads` ABSENT namespaced (bare prose `:uploads` `NW:289`,
  not in the §2 inventory); `:dao.nao.wgpu/dispatched` ABSENT entirely (no §3.1 fact row);
  `:dao.nao.wgpu/evicted` ABSENT entirely (no §3.1 fact row); `:dao.nao.wgpu/stencil-reference`
  ABSENT namespaced (bare `:stencil-reference` `NW:276`); revision fields are bare read-side
  `:generation`/`:revision` (`NW:271-284`) with no explicit write-side expected-next-revision
  field and no inventory enumeration. The §3.1 fact table (`NW:379-390`) has the packet's 12
  facts but lacks the errata's `dispatched` + `evicted` (→14). §8 carries the 22-export coverage
  audit, not concrete canonical golden vectors (those are deferred, `NW:397`); the §2.1 command
  examples are the de-facto canonical shapes and must carry the keywords now.
- **Fix 3 — CLEAN (verified).** `dao.nao.wgpu.schema` occurs only at `NW:778` ("**RETIRED ns** |
  wire/codec → `command`…") and `V:475` ("NWGP `dao.nao.wgpu.schema` positional codec … then
  delete the positional wire") — both retired-Slice-B-file references, exactly as Fix 3 permits.
  No "rewritten in place" carry-across drift. `dao.nao.wgpu.command` is used throughout (`NW:773`,
  `V:44,492`). `schema.cljc`/`schema tests` mentions (`NW:773,797`) are retired-file/suite refs.
- **Fix 4 — CLEAN (verified).** Zero safe-int prose for `:request`/`:sequence`. `NW:146` "[lo hi]
  pairs on all four runtimes for requests, sequences, byte totals and wide offsets" + `V:429`
  "checked unsigned [lo hi] u32 pairs" + u32 epochs/generations (`NW:147`, `V:431`) = the ratified
  Round-B form. The two "safe integer" hits (`V:73`, `V:504`) are Layer-1 Jing *semantic-value*
  normalization/purity rules (reject literals > 2^53−1), NOT correlation-ID prose — correctly
  preserved, unrelated to E1.3.

## Packet items 1–11 — verification (claim → opened evidence)

1. **Essence/framing — PASS.** `NW:5` and `V:368` carry the owner essence *verbatim* (= `T:77`
   03:02). API-translation-by-stream `NW:7`, hosts-only `NW:84`, completeness audit
   `NW:815-850` + `V:375`. Not library-logging, not NWGP wrapper.
2. **Shape B + pointer — PASS with F1/F2.** Family + stream TYPE retained `NW:37-40`; datagram
   mitigation *byte-identical* to `Packet:123-126`. Five command kinds `NW:171-349`. Fact table
   faithful to the packet's 12 but **incomplete per errata Fix 2** (lacks `dispatched`/`evicted`,
   F1). Stub matches `Packet:94-102` but its provenance clause is false (F2).
3. **Final ns layout — PASS.** `NW:769-779` reproduces `Packet:45-55` verbatim; `word` 13 /
   `ledger` 23 public `NW:781`; transplant rows `V:474-475`. Fix 3 CLEAN.
4. **E-edits — PASS with F1.** E1.1/G1 `NW:380-382,474-480` (no post-submit-zero-effect residue);
   E1.2/G8 `NW:78-80,484-491`; E1.3/G5 `NW:145-153` (Fix 4 CLEAN); E1.4 `NW:100,614-616`; E2.1
   `NW:220-222`; E2.2 `NW:319-321`; E2.3 `NW:216-219`; E2.4 `NW:317-318`; E2.5 `NW:301-305,319`
   (but `stencil-reference` key not namespaced/enumerated, F1); E2.6/G2 `NW:296-300` (bare
   `:steps`, F1); E3.1 inv 1–12 `NW:562-610` (count=12; inv 7 carries expected revision in prose
   but write-side field not explicit, F1); E4.1 amended `NW:495-500`; E4.2 `NW:502-507`.
5. **ROUND-B dispositions — PASS.** u64 pairs `NW:145-147` + `V:429-431`; counts **57 / 1,367**
   `NW:761-762` (verified: 11+2+21+8+15=57 record kinds; custodian 1,367L at base); 18-vs-22
   `NW:623-624`; complete versioned ABI `NW:631-656` + `V:423-437`.
6. **OQ finals — PASS with F1/F4.** OQ-1 `NW:474-480`; OQ-2 `NW:319`; OQ-3 `NW:554-558`
   (eviction evidence in prose but no `:evicted` fact keyword, F1); OQ-4 `NW:124,499-500`; OQ-5a
   W2 dual-bound `NW:872-876` + `V:521`; OQ-5b single atomic unit `NW:795-807` (**circular gate,
   F4**); OQ-5c browser-first / cross-host open to P3 `NW:809-813,871`.
7. **Cutover unit — NONCONFORMANT (F4).** `NW:793-807` coverage-before-deletion is right in
   shape, but the Unit-1 gate `NW:803-804` is circular per errata Fix 1.
8. **Fold map / registry / callers / v11 — PASS.** Registry unchanged `NW:790-791`; callers
   `NW:781-788`; v11 A5.1–A5.6 present (`V:368-437,474-475,505,508,521`); §9 byte-preserved.
9. **Coverage audit — PASS.** `NW:824-845` = 22 rows verbatim from `A:259-282`, order matches
   `exports.darwin:1-22` symbol-by-symbol; release gate `NW:819-820,877-880`; production readback
   `NW:848-849`.
10. **Axiom conformance — PASS.** `NW:82-125` carries `A:152-202` (axioms 1+2, named local
    non-migratable seams, `DW:28` no-callbacks, peer-terminal DESIGN REQUIREMENT gated
    `NW:114-120,865-866`).
11. **Residual dissent — N/A to canonical docs (correct).** Closed in `Packet:30-33`.

## §9 preservation (brief check 3) — PASS, byte-exact

`diff` of base `V:516-547` vs tip `V:500-531` changes ONLY the packet-sanctioned rows:
compiler-boundaries (`V:505`), terminal-portability (`V:508`), cache/custody + atlas +
native-boundary (`V:516-518`), W2 (`V:521`). **Every other §9 line is byte-identical** (explicit
range diff): intro pacing (`V:500`), semantic-purity, static-stages, cadence, **Sparse UI
admission (`V:509`) + Game admission (`V:510`) — CLJS absolute + Jolt quiet-host anchor-relative
intact**, model-binding, physics, streams, geometry, composition, peer-honesty, three-workloads,
flow, retirement-audit, and the footer deadline-policy pin (`V:529`) with the **`:deadline-misses`
schema marker (scalar=1, map=2)** + boundary-successor exclusion (Sparse 19, Game 38). The
blocking-drain row is gone from §6.2 (only an unrelated cursor-"drain" at `V:260`). Placement-fix
`6b83ef6e` is a clean §7 row-swap (restores Greenfield `uast.cljc`, relocates "Replace in place"
after "Extract then delete") — no ledger row lost.

## Pointer stub (brief check 4) — matches packet, false history (F2)

`D-stub:1-7` byte-identical to `Packet:94-102`. **Provenance clause false:** `D-stub:6` "cite
draft `D:` lines preserved in git history." Verified across ALL refs: only `203cc025` (the fold)
ever touches the path; ABSENT at base `acc603a8`; pickaxe for the 447-line body empty. **The
draft was NEVER committed** — it is the untracked main-checkout file `T:70` orders moved to the
collab archive at merge. The clause originates verbatim from `Packet:100` (my own proposed text
erred); correcting a factual provenance sentence is a fidelity fix, not a naming/design change.

## Identity coherence (brief check 6) — PASS except F1

Zero `:dao.stream.wgpu/*` and zero `deprecated-until` across all three docs (grep rc=1). Five
command kinds (`NW:171,228,253,326,349`); fact table = header + 12 (packet-faithful, errata-
incomplete per F1). The **single** `requestAnimationFrame` mention (`NW:123`) is the §1.1
no-callbacks host-callback list — driver-obligation context only, NOT a provenance refusal.
Datagram mitigation present `NW:37-40`. **Exception (F1):** bare top-level `:steps` (`NW:261`) is
the only non-namespaced envelope key in the five command examples; `uploads`/`stencil-reference`
likewise bare; `dispatched`/`evicted` facts missing.

## Source gaps (brief check 5) — judgments

- **Gap 1 (ABI wire version / C signatures / status values / byte layout): ACCEPT.** A5.4 requires
  a COMPLETE versioned ABI *structure* (ctx/length/status/ownership, in-band controls, bounded
  codec, independent decoders, copy-in, no unwind) which `NW:631-656` states; exact values are
  P3/cutover work. The base NW rc table (0..−8) was layout-2-specific and correctly dies with the
  predecessor; the rc *discipline* survives `NW:651-656`.
- **Gap 2 (create/attach error subsets, release/teardown fields, reconstructible-eviction
  payload): ACCEPT.** Obligations stated (`NW:616,80,390,556`); exact field tables deferred to the
  versioned schema published before Wave D (`NW:396-398`). Note: the errata Fix-2 `:evicted` fact
  keyword (F1) is the *identity* for this evidence and must be added now even though its payload
  fields are deferred.
- **Gap 3 (passes vs ordered steps; dispatch-fact naming): SPLIT.** Dispatch-fact naming was
  "accept" under the packet's 12-fact enumeration, but **errata Fix 2 now requires the explicit
  `:dispatched` fact** → folded into F1 (must-fix). The `:steps` identity is F1.

## Drift hunt (brief check 1) — no new design

Every normative NW sentence traces to `D:` §§1–9, packet/A§/B§ E-edits, owner verbatim, or
sanctioned base-NW survival (residency `NW:516-558` ← base NW:232-246; cadence `NW:682-717` ←
base NW:340-354; readback `NW:337-347` ← base NW:228; native notes ← base NW:282-284). Enum tables
`NW:405-440` are faithful semantic survivors (positional `mask` removed, `indirect` dropped per
E2.2, `externalTexture`→`external`). §8.1/§8.3/§1.1 provenance cites are verbatim packet/A§
content. The lone process-leak into normative wire content is `NW:134` "The packet's key
enumeration…" (folded into F1's fix).

---

## Findings

### F1 [P2] Errata Fix 2 — closed `:dao.nao.wgpu/*` keyword table incomplete

**Claim (delivered `NW:129-135,261,276,289,379-390`):** §2 inventory lists `passes` (not `steps`)
and omits `uploads`/`stencil-reference`/`revision`; the pass example uses bare `:steps` (`NW:261`),
bare `:stencil-reference` (`NW:276`), prose-only bare `:uploads` (`NW:289`); the §3.1 fact table
has 12 facts and lacks `dispatched`/`evicted`; write accesses lack an explicit expected-next-
revision field.

**Required source (`Err:` Fix 2, quoted above; owner-binding):** the normative §2–§3 schema (and
the canonical goldens) must carry `:dao.nao.wgpu/steps` (G2), `/uploads` (D1), `/dispatched` (G1),
`/evicted` (OQ-3), `/stencil-reference` (E2.5), and explicit expected/next revision fields (G3).
This supersedes the packet's `passes` + 12-fact enumeration; the delivered set is packet-faithful
but errata-nonconformant. The draft's pass vector was the namespaced `:dao.stream.wgpu/passes`
(`D:170`), so the G2 replacement must stay namespaced under the closed owner rule (`T:78`).

**Corrected text:**
- `NW:132` inventory — replace `passes` with `steps`; add `uploads`, `stencil-reference`,
  `revision` to the `:dao.nao.wgpu/*` key list (so it reads `… attempt`, `surface`, `steps`,
  `uploads`, `present?`, `source`, `slot`, `generation`, `revision`, `stencil-reference`, `alpha` …`).
- `NW:134-135` — replace the two meta-sentences ("The packet's key enumeration includes `passes`…")
  with: "`backend`. The pass command carries one ordered `steps` vector and bounded inline
  `uploads` (§2.1), superseding the earlier separate pass and copy vectors."
- `NW:261` — ` :steps` → ` :dao.nao.wgpu/steps`; `NW:296` "one ordered `:steps` vector" →
  "one ordered `:dao.nao.wgpu/steps` vector".
- `NW:276` — `:stencil-reference 0` → `:dao.nao.wgpu/stencil-reference 0`.
- `NW:289` — "bounded `:uploads`" → "bounded `:dao.nao.wgpu/uploads`"; add an `:dao.nao.wgpu/uploads`
  entry to the pass example (§2.1) showing inline immutable staging slices.
- §2.1 resource `:put`/`:patch` examples (`NW:175-198`) — add the explicit write-side expected-
  next-revision field (G3), e.g. `:dao.nao.wgpu/revision [next-lo next-hi]`, matching the read-side
  `:generation`/`:revision` expectations already shown at `NW:271-284`; state in §2.1 that reads
  carry expected generation+committed revision and writes carry expected+unique-consecutive-next
  revision (the inv-7 semantics at `NW:583-584`).
- `NW:379-390` fact table — add two rows (errata semantics verbatim):
  > | `:dao.nao.wgpu/dispatched` | Provisional queue-sequence fact prior to validation settlement (G1). The command is dispatched and owns a provisional `:sequence` and pins; acceptance is not yet proved. Carries `:request` and `:sequence`. Resolves to `:submitted`, zero-effect `:refused`, or `:acceptance-unknown`/`:lost`. |
  > | `:dao.nao.wgpu/evicted` | Correlated eviction/needs-upload fact for an opt-in reconstructible logical resource (OQ-3). Carries `:id`, the evicted version/digest and `:reason :needs-upload`; use is refused until the producer restores the exact version within budget. |
  Update the §3 fact-kind count to 14 and the `:dao.nao.wgpu/event` enumeration accordingly.
- §8/§9 canonical goldens (`NW:397,857`): when published pre-Wave-D, every golden command/fact
  vector must use these namespaced keys (and the Fix-4 u64 pairs, already clean). The delivered
  §8 holds the coverage audit, not concrete goldens; the §2.1 examples are the canonical shapes
  to correct now.

### F2 [P2] Stub asserts a false git history for the never-committed draft

**Claim (`D-stub:6`):** "…cite draft `D:` lines preserved in git history."
**Evidence (verified):** `git log --all -- docs/design/dao.stream.wgpu.md` → only `203cc025`;
path ABSENT at base; pickaxe for the 447-line body empty. The draft was never committed; it is
the untracked main-checkout file `T:70` orders moved to the collab archive at merge.
**Corrected text (`D-stub:6`, keeps 7 lines):**
> 1797535038000 / 1797535881000 / 1797536356000 cite draft `D:` lines; the 447-line draft was
> never committed and is preserved in the collab archive (moved from the main checkout at merge).

(Point at the actual archive path once `T:70`'s move executes; do not assert git history.)

### F3 [P2] Ratified A5.1 terminal-purity sentence dropped from v11 §6 head

**Claim (`V:370-375`):** the §6 head ends "A terminal needs the command vocabulary, negotiated
capabilities and trusted module bytes." and omits the terminal-purity guarantee.
**Ratified source (`Q:374-375`, carried by `Packet:191-195` / `A:463-469`):** "…trusted module
bytes. **It never loads visual definitions or interprets cameras, UI, scenes or shader origin.**"
Grep confirms the sentence is in NEITHER doc. Still *gated* (axiom-2 `NW:109-112` + the
byte-preserved "terminal requiring semantic dispatch" falsifier `V:505`), so prose restoration,
not a design hole — but A5.1 is incomplete without it.
**Corrected text (`V:374-375`):** after "…trusted module bytes." insert:
> module bytes. It never loads visual definitions or interprets cameras, UI, scenes or the
> semantic origin of a shader. The native capability audit in `dao.nao.wgpu.md` §8 checks all 22
> production exports.

### F4 [P1] Errata Fix 1 — Unit-1 deletion gate is circular (requires Unit-2 browser leg)

**Claim (`NW:803-804`):** "Before deleting old code, require green mock coverage of all migrated
custody invariants **and 2/255 SDR browser-leg results for all three §9 workloads through the
re-targeted composer**."
**Defect (verified, = `Err:` Fix 1):** the browser seam `dao.nao.wgpu.web` (`NW:618`, P2), the
portable terminal and the 3-workload Chrome demo (`NW:809`) are Unit-2 deliverables scheduled
AFTER the cutover (`A:452-460`). Unit 1 cannot produce browser-leg results before that code
exists, so its own deletion gate is unsatisfiable as written. This faithfully transcribes
`Packet:180-182` / `A:354-356`; the errata corrects the packet. I do NOT prefer the combined-PR
alternative — the two-unit split matches A6 scheduling and keeps the in-place cutover atomic.
**Corrected text (`NW:803-804`, and make the Unit-1/Unit-2 split explicit in §8.2):**
> Before deleting old code in the Unit-1 in-place cutover, require 4-runtime `dao.nao.wgpu.mock`
> custody parity on every migrated §5.1 behavioral invariant, the migrated B/C test suites, the
> pinned Jolt eight-suite lane, and CPU-oracle pixel parity. The browser-leg ≤2/255 SDR Chrome
> spot-check is a Unit-2 gate (`dao.nao.wgpu.web` + portable `dao.postgraphics.wgpu` terminal +
> P2 exit demo), not a Unit-1 deletion precondition. The cross-host §9 gate stays open until the
> P3 `dao.nao.wgpu.jolt` leg.

Keep "single atomic merge unit" (`NW:795`) scoped to Unit 1 (the in-place replacement stays
atomic per OQ-5b); Unit 2 follows. **Tracker + Wave D briefs:** the orchestrator must record the
Unit-1/Unit-2 gate split in `T:` and the Wave D briefs at hold-lift (`Err:` Fix 1 + acceptance
checklist); this findings file is READ-ONLY on the tracker, so that update is the orchestrator's
hold-lift obligation, flagged here.

## Errata Fix 3 / Fix 4 — verified CLEAN (no finding)

- **Fix 3:** `dao.nao.wgpu.schema` only at `NW:778` (RETIRED ns) + `V:475` (delete positional
  wire) — retired-file refs only; `dao.nao.wgpu.command` standardized. CLEAN.
- **Fix 4:** zero stale safe-int `:request`/`:sequence` prose; ratified `[lo hi]` u64 pairs + u32
  epochs/generations at `NW:146-147` / `V:429-431`. The `V:73,504` "safe integer" hits are Layer-1
  Jing semantic-value rules, not correlation IDs. CLEAN.

## Bottom line

**FIX-ROUND.** Apply F1–F4 and the fold is FIDELITY-READY to land. F4 (P1) breaks the circular
Unit-1 deletion gate per errata Fix 1; F1 (P2) completes the closed keyword table per errata Fix 2
(`steps`/`uploads`/`dispatched`/`evicted`/`stencil-reference` + explicit G3 revision fields, fact
count 12→14); F2 (P2) corrects the stub's false git-history clause; F3 (P2) restores the ratified
A5.1 terminal-purity sentence. Errata Fix 3 and Fix 4 are independently verified CLEAN. Everything
else verified faithful: essence + datagram mitigation verbatim, five command kinds, twelve
invariants, u64 pairs + G5, E4.1 amended (sole RAF mention is driver-obligation context), E4.2, W2
dual bounds, 57/1,367 counts, 22-export coverage audit = release gate, axiom conformance, zero
stray identities / deprecated-until, and the v11 §9 per-runtime admission region byte-preserved
(Sparse/Game CLJS-absolute + Jolt-anchor-relative, deadline-pin record, `:deadline-misses` marker).
No P0: no ungated safety loss, no unimplementable contract semantics. After F1–F4, land per `T:70`
(move the untracked 447-line draft to the collab archive first so the stub does not collide),
record the Unit-1/Unit-2 gates in the tracker + Wave D briefs, then lift the Wave D hold.