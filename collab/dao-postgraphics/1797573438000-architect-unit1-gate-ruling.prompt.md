Created-GMT: 2026-12-18 05:57:18 GMT
Created-Local: 2026-12-18 12:57:18 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (ZCode CreateSession, qwen4-max; continuation of the Layer-3 ruling thread)
# Task: Architect ruling — precise Unit-1 deletion gate (resolve the pixel-parity circularity)
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-18 12:57 +07 | Status: active | Rationale: design/contract-interpretation question reserved to Architect; D1 implementer (GPT) hit a structural gate blocker, not a capability failure

## The blocker (verified, not a delegate summary)
Wave D1 (atomic in-place cutover) migration is substantially complete and focused-verified GREEN on 4 runtimes (JVM 172/1464, Node 132/790, Dart 132, Jolt 98/703), plane CPU-oracle 0/255 (NV12×4/P010×3), P3 fixture validator 2935/0, Cargo probe compiles, kondo + transitive audits pass. But the **deletion gate stays open** and codex (3 rounds, honest partials) correctly identifies WHY:
- The custody `dao.nao.wgpu.mock` has **no draw executor** — it supplies zero-filled/caller-injected readback bytes. The glTF fixture has pose/joint/skin goldens but **no rendered SDR frame**.
- Therefore full three-workload (A nested-stencil UI / B skinned-PBR / C video+3D+UI) **final-pixel parity cannot be produced inside Unit 1** — it requires a draw executor / the browser leg, which the owner's errata Fix-1 explicitly placed in **Unit 2**.
- The ratified Unit-1 gate text (`dao.nao.wgpu.md` §8.2) lists "CPU-oracle pixel parity" ambiguously — it conflates the achievable plane/color-conversion probe with full-workload final pixels.
- Several §5.1 invariant rows remain Deferred (single-writer host-composed handle + competing-producer conformance; full metadata-bound mutation matrix; mixed derived/named eviction tie-break + exact restoration; independent transport-error reconciliation; staging-failure/rollover/atlas-predispatch-cancellation; readback unmap/delivery-ownership failures).

## Read-first
1. `docs/design/dao.nao.wgpu.md` §8.2 (cutover gate) + §9.5 (workload parity) + §5.1 (invariants 1–12) — master @4b8bb4ea
2. Owner errata `collab/dao-postgraphics/1797564968315-orchestrator-shape-b-ratification-errata.prompt.md` Fix-1 (Unit-1 vs Unit-2 split; Unit-1 gate = "4-runtime mock custody parity on §5.1 invariants + migrated B/C suites + Jolt 8-suite + CPU-oracle pixel parity"; browser-leg ≤2/255 = Unit-2)
3. FINAL PACKET v2 `1797537305000-…-shape-b-revision.qwen4-max.findings.md` §9 item 7 (cutover unit)
4. D1 completion findings `1797567945000-engineer-p2-wave-d1-completion.gpt-6.2-sol.findings.md` (gate disposition + invariant matrix + deletion manifest)

## Required rulings (concrete, apply-ready — not option menus)
1. **Pixel-parity locus**: Rule whether full three-workload final-pixel parity is a **Unit-2** obligation (browser/draw executor) per errata Fix-1, and precisely what "CPU-oracle pixel parity" means for **Unit-1** (the achievable plane/color-conversion + material/raster oracle parity that does NOT require a draw executor). Give the corrected §8.2 gate sentence(s), apply-ready.
2. **§5.1 invariant partition**: For each Deferred row, rule whether its remaining proof is (a) an in-worktree Unit-1 obligation codex must close before deletion, or (b) legitimately gated on the orchestrator's remote chain6 runs / Unit-2 browser leg. Produce the definitive Unit-1 invariant checklist (which tests must be green in-worktree) vs the chain6/Unit-2 remainder.
3. **Deletion authorization**: State the exact condition under which D1 may delete `schema.cljc`/`custodian.cljc`/batch-mock + legacy tests in-unit (coverage-before-deletion satisfied by the Unit-1 checklist), and confirm full-workload pixel parity moving to Unit-2 does NOT violate the owner's no-coexistence ruling (legacy deleted in Unit 1; Unit 2 adds the browser proof on the already-cut-over tree).
4. **Corrected D1 completion scope**: A tight, achievable completion brief scope for codex (close the in-worktree Unit-1 invariant proofs + commit + push + delete under the corrected gate), explicitly excluding the Unit-2 pixel proof.

## Constraints
READ-ONLY except findings. Do not re-litigate naming/Shape-B (closed). Do not expand Unit-1 to build a draw executor (that re-introduces the circularity the errata removed) unless you find the errata genuinely requires it — if so, flag as an owner decision, don't assume. Cite path:line.

## Deliverable
`collab/dao-postgraphics/1797573438000-architect-unit1-gate-ruling.qwen4-max.findings.md`: standard Completed header; rulings 1–4 with apply-ready §8.2 text + the definitive Unit-1 invariant checklist + corrected D1 completion scope; any owner-decision flags explicit.
