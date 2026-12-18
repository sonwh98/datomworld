Created-GMT: 2026-12-17 19:39:16 GMT
Created-Local: 2026-12-18 02:39:16 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: sess_e5c7742f-bcb5-4e5d-af38-a4275844415f (continuation of brief 1797535037000)
# Task: Architect amendment — single-namespace cutover + third-review re-adjudication
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-18 02:39 +07 | Status: active | Rationale: same ruling thread continues; owner directive changes Ruling 5's disposition and a third cross-family review produced substantiated disagreements

## Owner directives (verbatim)
1. "I don't want to have two name space dao.nao.wgpu and dao.stream.wgpu. i prefer to move the math in dao.nao.wgpu into dao.stream.wgpu and any code currently using dao.nao.wgpu should use the equivilent in dao.stream.wgpu"
2. Question posed: "is dao.nao.wgpu implemented and used? if not there is no extra design work" — orchestrator fact-check (verified this turn): IMPLEMENTED (merged, 2,546 LoC: `custodian 1367, schema 804, ledger 193, mock 104, word 78`) and USED by 11 external files: `src/cljc/yang/postgraphics/{catalog,wgpu,wgpu/composer,wgpu/compute,wgpu/media}.cljc`; `test/yang/postgraphics/{generic_test.cljc,dependency_test.clj,wgpu_test.cljc,catalog_test.cljc,wgpu/composer_test.cljc}`; `native/jolt-wgpu/probes/headless_readback.rs`; + its own 3 suites; registry shard `dao.nao` (`src/dev/subsystems.edn:43`).

## Read-first
- Your closed ruling: `collab/dao-postgraphics/1797535037000-architect-dao-stream-wgpu-review.qwen4-max.findings.md`
- Third review (GPT family, phase-2 differential): `collab/dao-postgraphics/1797535881000-reviewer-dao-stream-wgpu-gpt.findings.md`
- Second review (deepseek, closed 02:23): `collab/dao-postgraphics/1797535038000-reviewer-dao-stream-wgpu-engineering.deepseek-v4-pro.findings.md`
- Draft under amendment: `docs/design/dao.stream.wgpu.md`; the 5 merged `src/cljc/dao/nao/wgpu/*.cljc` + tests.

## Round A — SINGLE-NAMESPACE CUTOVER PLAN (supersedes your Ruling 5b deprecate-until-parity track)
Owner forbids coexisting namespaces. Deliver:
1. **Mapping table**: every portable-facing symbol of `dao.nao.wgpu.{word,schema,ledger,custodian,mock}` → its `dao.stream.wgpu` equivalent (public vocabulary vs boundary-internal ns — name the exact internal module placement for retained math, e.g. checked u64 pair arithmetic, eviction/lru policy; your E3.1 invariants say these live inside the boundary).
2. **Caller migration plan**: per each of the 11 external files, the concrete edit (require swap + call-shape change from NWGP batch to command maps), and what changes in `native/jolt-wgpu` probes.
3. **Cutover ordering that never has both namespaces live**: one big-bang unit vs a strictly-ordered set with a named commit that deletes `src/cljc/dao/nao/wgpu/` — reconcile with your own concern that immediate retirement leaves P2 without an admission oracle (resolution shape: dao.stream.wgpu.mock + migrated suites must land IN THE SAME unit as the deletion, coverage-before-deletion, not a deprecation window).
4. **Test/parity migration**: dispositions for the 3 B suites, the 5 C test files, the Jolt-parity 8-suite lane, and the Rust probe; the residency/retirement parity gate (your ruling, deepseek P0-1) re-expressed as a gate INSIDE the cutover unit.
5. **Doc surface**: `docs/design/dao.nao.wgpu.md` fate (owner wants one namespace — rule on merge/retire/rename to a dao.stream.wgpu host-boundary section vs deletion), `dao.nao` registry shard fate, and the v11 A5.x text deltas implied (no "deprecated-until" language; retirement IS the cutover).
6. **Wave-D consequence**: updated acceptance criteria + which of your A5.1–A5.6 edits change wording under the single-namespace plan.

## Round B — RE-ADJUDICATE the GPT differential (substantiated disagreements; one-line final dispositions, apply-ready text where amended)
For each: UPHELD / AMENDED / CONCEDED, with evidence:
- E1.3 safe-integer correlation IDs vs codex's defense of the ratified u64 pairs (v11 :453) incl. their greater-than-vs-dedup-retry contradiction claim
- E2.1 boundary-automatic mipmap generation (codex: use authored render/compute steps in Yang)
- E2.2 indirect draw/dispatch as P2 vocabulary (codex: defer; §9 measures semantic admission not GPU-driven rendering)
- E4.1 RAF-provenance/outdated rule (codex: WebGPU spec — safe texture lifetime, not callback membership; cite w3.org)
- A5.4 minimal 8-symbol headerless native ABI (codex: needs ctx/length/status/ownership; keep G5 pair + G7 framing gates)
- Your P2-4 counts: draft "55-opcode" and deepseek "59 record kinds" — codex recounts 57 (`schema.cljc:104-163`); also "580-line custodian" is 1,367
- OQ-1…OQ-5c: codex counter-positions, esp. OQ-5a (they would KEEP the W2 dual-bound encode benchmark under the new encoding — you recommended retire) and OQ-3 (their eviction stance rejects implicit "rebuild from World")
- Note: owner's directive 1 now overrides OQ-5b's dual-track for ALL three reviewers' variants — your Round-A plan is the answer to OQ-5b.

## Constraints
- READ-ONLY except your findings file. Concrete rulings/tables, not option menus. Cite path:line. Do not re-open the direction (owner ratified adoption).

## Deliverable
`collab/dao-postgraphics/1797536356000-architect-dao-stream-wgpu-amendment.qwen4-max.findings.md` with standard Completed header; sections ROUND-A (1–6) and ROUND-B (disposition table); close with the FINAL owner-packet diff: list every item where your earlier ruling CHANGES because of owner directive or GPT evidence, so the orchestrator's ratification packet reflects a single coherent surface.
