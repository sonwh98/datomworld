Created-GMT: 2026-12-18 03:26:22 GMT
Created-Local: 2026-12-18 10:26:22 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread, capture from stdout JSONL)
# Task: Apply the ratified Layer-3 doc fold — rewrite `dao.nao.wgpu.md` per FINAL PACKET v2
Role: Documentation & Graphics Engineer (apply-ratified-text only, NO new design)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-18 10:26 +07 | Status: active | Rationale: mechanical-but-voluminous transcription of the ratified packet; codex proven on this repo's docs rounds; cross-family review follows before landing

## Context (binding)
Owner ratified FINAL PACKET v2 ("as recommended", 2026-12-18 10:30 +07, tracker row). You are applying the DOC portion of the cutover's plan (§§1–8 of the Shape-B revision): docs only — no src/test/bb.edn/edn changes of any kind. The code cutover happens later in the atomic Wave-D cutover unit; do not touch code or delete namespaces.

## Read-first (in this order)
1. `collab/dao-postgraphics/1797537305000-architect-shape-b-revision.qwen4-max.findings.md` — THE spec: sections 1 (final ns layout), 2 (DOC FOLD PLAN), 3 (keyword enumeration + mitigation sentence), 5 (registry texts), 7 (v11 A5.x B-wording), 9 (FINAL PACKET v2)
2. `collab/dao-postgraphics/1797536356000-architect-dao-stream-wgpu-amendment.qwen4-max.findings.md` — the "carry across from A§n" sources: ROUND-A A1–A6, AXIOM-CONFORMANCE, ROUND-B dispositions + amendments (you MUST open the referenced A§ sections; the B revision references rather than repeats)
3. `collab/dao-postgraphics/1797535037000-architect-dao-stream-wgpu-review.qwen4-max.findings.md` — E1.1–E4.2 exact edit texts where A§/B reference them
4. `docs/design/dao.stream.wgpu.md` (draft, 447L) + `docs/design/dao.nao.wgpu.md` (current, 479L) + `docs/design/dao.postgraphics.v11.md` (§§ at the V: line refs)
5. Tracker: `collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md` (ratification row 10:30)

## Worktree & branch
`/Users/sto/workspace/datomworld-stream-fold` @ `docs/nao-wgpu-stream-fold` (off `acc603a8`). Commit to THIS branch (format.md style, e.g. `docs(nao-wgpu): fold stream contract per ratified packet v2`); push branch; NEVER merge/push master.

## Deliverables (docs only)
1. **Rewrite `docs/design/dao.nao.wgpu.md`** per the §2 fold map: owner essence line opens §1; §1.1 AXIOM-CONFORMANCE (B identities; hosts-only direct-I/O; peer-interpreters; DW:28 no-callbacks); command/fact vocabulary with `:dao.nao.wgpu/*` identities per §3 (resource/program/pass/readback/surface + full fact set), including E1.1 acceptance-unknown + `:execution-failed`, E2.1–E2.6 additions in their ratified forms (authored Yang mips, deferred indirect, planar NV12/P010, storage access, full stencil/attachment state, ordered :steps), residency section carrying §5.1 invariants 1–12, same-task present WITHOUT the RAF-provenance refusal (E4.1 as amended), swapchain-credit + outdated-generation recovery (E4.2), host seams per A§ (minimal batch ABI for P3; correct symbol counts), retirement language = single atomic cutover unit, coverage-before-deletion, NO "deprecated-until" anywhere; §8/§9 verification gates folded (W2 RETAINED retargeted; counts corrected: 57 record kinds, 1,367-line custodian).
2. **Pointer stub**: replace body of `docs/design/dao.stream.wgpu.md` with the 5-line supersession stub proposed in §2 (keep creation header block intact; the file remains historical, git history is the archive).
3. **v11 amendments**: apply §7's A5.x B-wording edits to `docs/design/dao.postgraphics.v11.md` (V:44-45, :52, :309, :366-370, :449, :490-491, :506, :508, :521 + A5.1–A5.6 as worded there). Preserve the per-runtime §9 admission rows 5–8/24 semantics UNCHANGED (owner-ratified; packet says preserved).
4. **Findings** → `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797564382000-engineer-nao-wgpu-stream-fold.gpt-6.2-sol.findings.md`: standard Completed header; FIDELITY CHECKLIST mapping every packet item 1–11 → section/lines where applied (or explicitly N/A with reason); diff summary; grep attestations: zero `:dao.stream.wgpu/` keyword identifiers outside the stub + historical notes; zero "deprecated-until"; RAF-provenance clause absent; u64 pair representation present; 57/1,367 counts corrected.

## Rules
NO new design content: every normative sentence must trace to packet/A§/B§ text — where the sources are silent, flag the gap in findings rather than inventing. Docs only; one JVM sanity check allowed (`clojure -M -e` none needed — skip tests). Two failed attempts on any sub-step: stop, report partial honestly.
