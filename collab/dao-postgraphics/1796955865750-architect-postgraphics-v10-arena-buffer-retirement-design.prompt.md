Created-GMT: 2026-12-11 02:24:25 GMT
Created-Local: 2026-12-11 09:24:25 +0700
Coding-Agent: glm
Session-ID: ee6b955e-d156-4e7d-9e92-e67ec3106ffd
# Task: Design decision — GPU buffer retirement for the lighting and uniform arenas (`dao.postgraphics` v10)
Role: Lead System Architect
Implementers:
- Model: none yet (a codex gpt-6.2-sol fix round follows this decision) | Assigned: 2026-12-11 09:24:25 +0700 | Status: pending | Rationale: design choice must precede implementation

## Context
This is your Phase 5 review session (findings: `collab/dao-postgraphics/1796921606000-architect-postgraphics-v10-phase5-review.glm-5.4.findings.md` and `collab/dao-postgraphics/1796924140000-architect-postgraphics-v10-phase5-fix-confirm.glm-5.4.findings.md`). The owner has asked to fix your MINOR-7 / carried item (e): in `src/cljc/dao/postgraphics/wgpu_renderer.cljc` the lighting arena (about line 1768) and the uniform arena (about line 1914) mint one GPU buffer per distinct payload. Digest keys (SHA-256) stopped the CPU bytes being retained, but no GPU buffer is ever retired, so memory grows without bound when content changes every frame.

Tree to read: `/Users/sto/workspace/wt-postgraphics-v10-p5` at `3932e691` (`feat/postgraphics-v10-phase5`). Spec: `docs/design/dao.postgraphics.v10.md`.

Picking between approaches is an architectural decision, so it is yours. I will turn your answer into a fix brief.

## Constraints to respect
- Section 1 boundary contract: pure portable core, effects only, host-owned resources, device epochs.
- Existing retirement machinery: `:in-flight-fenced` / `:in-flight-unfenced` pinning by `:res-ids`, the completed watermark, `:wgpu/destroy-resource` ordering, `:wgpu/device-lost` invalidation.
- Section 3.2 byte-budget ledger currently tracks textures.
- `mock_wgpu.cljc` parity and tri-host portability (JVM, CLJS, CLJD, Jolt).

## Questions
1. Recommended approach. Compare at least: (a) a ring of K buffers reused round-robin behind an in-flight guard; (b) explicit retirement once the last submission referencing a payload retires; (c) a bounded cache of digests with eviction. Pick one and say why.
2. Pinning rule: when may a buffer be destroyed or reused, under both the fenced and the unfenced retirement models?
3. Accounting: should arena buffers count toward the byte-budget ledger, and what cap applies?
4. Failure orders: destroy error, device lost, context teardown.
5. Scope: lighting and uniform arenas only, or do the vertex, index and instance storage buffers share the same defect? Check and say.

## Required output (a decision record short enough to drop into a fix brief)
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

1. Decision.
2. Alternatives rejected, with reasons.
3. Invariants the fix must hold.
4. Acceptance criteria as numbered, testable statements, naming the tests to add (include: N frames with distinct payloads give a bounded physical buffer count; no destroy or reuse while a submission referencing the buffer is in flight).
5. Spec amendments needed in `dao.postgraphics.v10.md`.
