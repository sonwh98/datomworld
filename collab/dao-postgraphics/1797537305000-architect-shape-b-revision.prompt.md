Created-GMT: 2026-12-17 19:55:05 GMT
Created-Local: 2026-12-18 02:55:05 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: sess_2354266a-c0f4-4958-8a03-775515924b76 (preferred continuation) | fallback fresh by-state
# Task: Architect revision — re-issue amendment ROUND-A under owner-ratified SHAPE B
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-18 02:55 +07 | Status: active | Rationale: owner veto of Shape A is a scope ruling (reserved to owner); only the mechanical inversion of the cutover plan is needed — one targeted revision, no re-deliberation

## Owner ruling (verbatim chain — FINAL, naming is CLOSED)
1. "I am also fine with keeping dao.nao.wgpu as long as it is framed as exposing functionality of WGPU as dao.stream conforming with axiom 1 and axiom 2"
2. "i want the ideas in dao.stream.wgpu.md in dao.nao.wgpu.md"
3. ":dao.stream.wgpu/* not used of we are folding it into dao.nao.wgpu"
4. "dao.nao.wgpu is essentially reframing WGPU API as a dao.stream API. WGPU functionality is available as a dao.stream"
5. Ratification-packet decision this seat relayed: **"Veto — keep Shape B as instructed."**

The NAMING RULING in `1797536356000-architect-dao-stream-wgpu-amendment.qwen4-max.findings.md` (Shape A) is **overruled on the naming question only** (owner-reserved scope). Do NOT re-litigate it; record your Shape-A preference (essence-name, datagram precedent, layer-0 shard, rename-window economics) as a ONE-LINE residual dissent in the packet — per workflow step 7 it ends there. Your substantive design rulings in the same file (E-edit reversals, Round-B codex adjudication, A1–A6 cutover mechanics, AXIOM-CONFORMANCE content) all STAND and are RE-TARGETED, not rewritten.

## Read-first
- Your amendment: `collab/dao-postgraphics/1797536356000-architect-dao-stream-wgpu-amendment.qwen4-max.findings.md` (esp. NAMING RULING, ROUND-A A1–A6, AXIOM-CONFORMANCE, ROUND-B, FINAL PACKET DIFF)
- Draft: `docs/design/dao.stream.wgpu.md`; existing doc: `docs/design/dao.nao.wgpu.md`
- Merged: `src/cljc/dao/nao/wgpu/*.cljc`; consumers per A2 inventory; `src/dev/subsystems.edn`

## Deliverables — the Shape-B inversion of your own work (be surgical; where A's content is name-independent, carry it across unchanged)
1. **SYMBOL MAP (B)**: re-issue A1 with `dao.nao.wgpu.*` as the surviving target family. In-place module plan: `word.cljc` + `ledger.cljc` RETAINED (internal math + residency policy, per your ruling they survive inside the boundary); `schema.cljc` NWGP wire/codec → REPLACED by command-vocabulary schema under `dao.nao.wgpu.command` (propose exact final ns layout: e.g. `dao.nao.wgpu.command` / `.residency` / `.mock` — name them); `custodian.cljc` → boundary reducer, same ns home or named successor — decide; `mock.cljc` → new-stream mock; `schema/utf8` + profile-validation dispositions carried across.
2. **DOC FOLD PLAN**: section-by-section mapping: draft D §§1–9 + your E1.1–E4.2 edits + AXIOM-CONFORMANCE + ROUND-B amendments → INTO `docs/design/dao.nao.wgpu.md` (rewritten §§) — specify which existing NW sections survive-as-is, which are rewritten (NW:17-23 framing, NW:214-229 transitions, NW:230-249 residency, NW:250-285 native boundary), which die with the wire (NW §2/§3 positional framing + record dictionary — pointer to transplant ledger only). Then draft-doc disposition: rewrite `docs/design/dao.stream.wgpu.md` as a 5-line supersession pointer (propose exact text) — deletion needs owner OK, propose pointer stub as default.
3. **KEYWORD + FACT IDENTITIES (B)**: all command/fact keyword namespaces become `:dao.nao.wgpu/*` — enumerate the renamed set from D §2/§2.2 (resource/program/pass/readback/surface + every fact kind), and state the ONE genuine cost the A-argument flagged: the `dao.stream.datagram` precedent tension — mitigate by declaring in the doc: "the stream TYPE conforms to the dao.stream family conventions; the DATA identity is `:dao.nao.wgpu/*` per owner ruling" (or your better single-sentence mitigation).
4. **CALLER MIGRATION (B)**: re-issue A2 for the 11 files: require lines STAY (`dao.nao.wgpu.schema`→ successor ns only where replaced); call-shape changes identical to A's (carry across); note the Rust probe doc-comment and subsystems.edn comment edits that B avoids vs A.
5. **REGISTRY**: `dao.nao` shard unchanged (still hosts the boundary); NO new layer-0 shard; your A §registry bullet inverted with the exact comment texts.
6. **CUTOVER UNIT + TEST MIGRATION (B)**: A3/A4 mechanics carry across with the identity substitutions; confirm coverage-before-deletion semantics under in-place replacement (old wire/custodian code deleted IN the same unit that lands mock + migrated suites + re-targeted composer).
7. **V11 A5.x (B wording)**: re-issue A5.1–A5.6 amendments with `dao.nao.wgpu` identities (v11:52 compute-umbrella framing STAYS coherent — GPU boundary remains under `dao.nao`; your layering argument re-smoothed: boundary is `dao.nao.wgpu` exposing a dao.stream, producers `dao.nao.compute`/`dao.engine` target it internally, and future device boundaries follow `dao.nao.cuda` etc. per owner naming — one sentence).
8. **COVERAGE-AUDIT**: your A-plan section on the 22-symbol native export audit — if you delivered it, carry across; if not yet enumerated, enumerate it now (this was owner essence requirement 2).
9. **FINAL PACKET v2**: consolidated owner-ratification surface: E-edits (B-identities), ROUND-B dispositions (unchanged from your ruling), the 6 codex disputes as you left them, OQ table with FINAL recommendations under B, cutover unit definition, doc-fold plan, coverage audit, residual-dissent line. Everything the owner ratifies in one stroke.

## Constraints
READ-ONLY except the findings file. Cite path:line. Where A content survives verbatim, say "carry across from A§n" instead of repeating — keep the file tight.

## Deliverable
`collab/dao-postgraphics/1797537305000-architect-shape-b-revision.qwen4-max.findings.md` — standard Completed header; sections 1–9 above.
