Created-GMT: 2026-12-18 03:36:08 GMT
Created-Local: 2026-12-18 10:36:08 +07 (Indochina Time)
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)
# Task: Apply Shape-B ratification errata during `dao.nao.wgpu.md` fold and Wave D dispatch
Role: Lead Engineering Orchestrator
Implementers:
- Model: pending (active v11 orchestrator seat) | Assigned: 2026-12-18 10:36:08 +07 | Status: active | Rationale: Owner ratified FINAL PACKET v2 (`1797537305000`) and requested a follow-up errata brief to fix four mechanical/ordering inconsistencies before applying the doc fold and lifting the Wave D hold

## 1. Context & Authority

The owner has ratified **FINAL PACKET v2** (`collab/dao-postgraphics/1797537305000-architect-shape-b-revision.qwen4-max.findings.md`, items 1–11, Shape B). During post-ratification review, four concrete inconsistencies were identified across `1797537305000` and its carried-across references to `1797536356000` / `1797535037000`.

Apply all four fixes below when folding FINAL PACKET v2 into `docs/design/dao.nao.wgpu.md`, `docs/design/dao.postgraphics.v11.md`, `docs/design/dao.stream.wgpu.md` (5-line supersession stub), `collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md`, and the Wave D implementation briefs. No re-litigation of naming or substantive Architect rulings is authorized.

---

## 2. Required Errata Fixes

### Fix 1 — Resolve circularity in the single-unit cutover gate (`1797537305000` §6 vs. `1797536356000` A6)
- **Defect:** `1797537305000` §6 gates deletion of the old `schema.cljc`/`custodian.cljc` implementations inside the *first* cutover merge unit on *"composer drives the three §9 workloads to 2/255 SDR on the browser leg"*, while `1797536356000` A6 schedules `dao.nao.wgpu.web` + the portable terminal + the 3-workload browser leg *after* that first cutover merge.
- **Fix:** Break the cycle explicitly in the gate tracker and Wave D brief by separating the two gates cleanly:
  1. **Wave D Unit 1 (In-place cutover unit):** Lands `dao.nao.wgpu.command` + `dao.nao.wgpu.boundary` + migrated `dao.nao.wgpu.mock` + kept `word`/`ledger` + migrated B/C behavioral suites + re-targeted composer + Layer-1 manifest validator relocation, and deletes the old `schema.cljc`/`custodian.cljc` implementations in the same unit. **Coverage-before-deletion gate for Unit 1:** 4-runtime `dao.nao.wgpu.mock` custody parity (all migrated behavioral invariants in `dao.nao.wgpu.md` §5.1) + migrated B/C test suites + Jolt 8-suite lane + CPU-oracle pixel parity.
  2. **Wave D Unit 2 (Browser seam + terminal + P2 exit):** Lands `dao.nao.wgpu.web` + portable `dao.postgraphics.wgpu` terminal adapter + 3-workload Chrome visual spot-check demo (`≤ 2/255` SDR on the browser leg). Cross-host §9 gate 5 remains open until the P3 native leg (`dao.nao.wgpu.jolt`).
- *(Alternative only if the Architect explicitly prefers one combined PR: include `dao.nao.wgpu.web` + terminal inside Unit 1. Do not leave Unit 1 gated on code scheduled in Unit 2.)*

### Fix 2 — Sync the closed `:dao.nao.wgpu/*` keyword table (`1797537305000` §3)
- **Defect:** `1797537305000` §3 enumerates `:dao.nao.wgpu/*` keys for `dao.nao.wgpu.command`, but still lists `:dao.nao.wgpu/passes` and omits keywords adopted from Round B / Codex (`G1`, `G2`, `G3`, `D1`, `E2.5`, `OQ-3`).
- **Fix:** When writing the normative command/fact schema in `docs/design/dao.nao.wgpu.md` §2–§3 (and briefing `dao.nao.wgpu.command`):
  - Replace `:dao.nao.wgpu/passes` with `:dao.nao.wgpu/steps` (`G2`: ordered render/compute/copy steps).
  - Add `:dao.nao.wgpu/uploads` (`D1`: bounded inline immutable per-frame staging).
  - Add `:dao.nao.wgpu/dispatched` (`G1`: provisional queue-sequence fact prior to validation settlement).
  - Add `:dao.nao.wgpu/evicted` (`OQ-3`: correlated eviction/needs-upload fact for opt-in reconstructible logical resources).
  - Include `:dao.nao.wgpu/stencil-reference` (`E2.5`) and explicit expected/next revision fields (`G3`: generation/revision expectations on reads/writes).

### Fix 3 — Eliminate `dao.nao.wgpu.schema` carry-across drift
- **Defect:** `1797537305000` §1 and §4 cleanly retire `dao.nao.wgpu.schema` in favor of `dao.nao.wgpu.command`, but carried-across paragraphs in `1797536356000` (A1, A2, A3, A6) still say `dao.nao.wgpu.schema` is rewritten in place.
- **Fix:** Standardize strictly on `dao.nao.wgpu.command` across `docs/design/dao.nao.wgpu.md`, `docs/design/dao.postgraphics.v11.md`, `collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md`, and all Wave D briefs. Reserve `dao.nao.wgpu.schema` solely for references to the retired Slice B file being deleted in the cutover unit.

### Fix 4 — Scrub stale safe-int `:request`/`:sequence` prose (`1797535037000` E1.3 vs. Round-B E1.3)
- **Defect:** Round-1 `1797535037000` E1.3 proposed plain safe integers for `:request`/`:sequence`, whereas ratified FINAL PACKET v2 (`1797537305000` §9 item 4–5) adopts Codex's Round-B E1.3 / G5 ruling retaining checked `[lo hi]` u64 pairs (`dao.nao.wgpu.word`) for `:request`, `:sequence`, byte totals, and wide offsets across all four runtimes (with exact u32 `:epoch` and `:generation`).
- **Fix:** Ensure the rewritten `docs/design/dao.nao.wgpu.md` §2–§3, §4, and §8 canonical command golden vectors consistently specify checked `[lo hi]` u64 pairs for `:request`/`:sequence`/byte-totals/wide-offsets and u32 for `:epoch`/`:generation`, with zero leftover safe-int prose from `1797535037000` E1.3.

---

## 3. Acceptance Checklist for the Doc-Fold & Hold-Lift Commit(s)

Before lifting the Wave D hold (`1797534711960` §4):
- [ ] `docs/design/dao.nao.wgpu.md` rewritten per `1797537305000` §2 + Fixes 1–4 above (including §1 owner essence opening line, §1.1 AXIOM-CONFORMANCE, complete `:dao.nao.wgpu/*` keyword table, §5.1 invariants 1–12, and §8 22-export COVERAGE AUDIT gate).
- [ ] `docs/design/dao.postgraphics.v11.md` amended per `1797537305000` §7 (A5.1–A5.6, Shape B wording, `dao.nao.wgpu.command` + `dao.nao.wgpu.boundary`).
- [ ] `docs/design/dao.stream.wgpu.md` replaced with the 5-line non-canonical supersession pointer stub (`1797537305000` §2).
- [ ] `collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md` updated with ratified Layer-3 contract, Unit 1 / Unit 2 Wave D gates (Fix 1), and hold lifted.
