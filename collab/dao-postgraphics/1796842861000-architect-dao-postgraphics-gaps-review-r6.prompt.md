Created-GMT: 2026-12-09 19:33:10 GMT
Created-Local: 2026-12-10 02:33:10 +07
Coding-Agent: codex
Session-ID: 01a25c33-36a3-7fe2-90a7-c6b2cb515f62

# Task: dao-postgraphics-gaps-review-r6

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-10 02:33:10 +07 | Status: active | Rationale: Resumed Lead System Architect thread for final sign-off verification of Revision 5 of docs/design/dao.postgraphics-gaps.md.

Re-review `docs/design/dao.postgraphics-gaps.md` (Revision 5) in read-only mode against all 5 remaining findings from your r5 review (4 HIGH, 1 MEDIUM).

Verify specifically:
1. Surface-control vs poll serialization (HIGH): every surface-control call (`attach`, `resize`, `detach`) drains already-queued native poll records (`wait = 0`) under the pre-call registry first, consumes the synchronous `kind = 2` config record immediately after `attach`/`resize` before any `detach` or slot reuse, and forwards external `kind = 2` records with `:req/id nil`.
2. Legacy library ambiguous submit failure (HIGH): irrevocable submit acceptance is gated on the revised library (`:irrevocable-submit-acceptance`, bit `3`); under the legacy profile, any negative submit return treats the submission as potentially accepted, keeping resources pinned in `:in-flight-unfenced` through a blocking drain or teardown and marking written persistent targets `:revision-unknown` until recreation or context re-sync.
3. Atlas writer-first race & unfenced patch drain (HIGH): atomic `:write-pending? true` transition closes admission to `R` (suspending new readers in `:awaiting-atlas-write`), serializes FIFO queued patches against the pending tail revision while rejecting competing `R -> R+1` patches with `:target-revision-mismatch`, commits `R+1` only on write `:wgpu/ok`, and lets a waiting patch initiate the same request-keyed blocking drain used by eviction when blocked by `:in-flight-unfenced` readers with no budget pressure.
4. Full-budget ledger & child-view residency invariant (HIGH): `live-bytes`/`pending-create-bytes`/`quarantined-destroy-bytes` track all physical textures sharing the native budget (marking render targets, attachments, and atlases `:evictable? false`), child views are destroyed first with parent destroy gated on all child view `:wgpu/ok`s, and `quarantined-destroy-bytes` is debited only when both `:parent-destroyed? true` AND `:remaining-child-views` is empty.
5. Per-glyph composed affine halo math & curved-label width delivery (MEDIUM): composes `eff-model-m` with per-glyph placement rotation `glyph-m` (`M_g`), computes per-glyph perpendicular edge scales and quantized `effective_halo_px_g` (`0.01 px`), partitions emitted glyphs into contiguous runs by equal `q_g` with `Parameters.effects.w = q_g`, and includes `per-glyph-halo-expansions` in the label `:geometry-cache` key.

Do NOT edit any files. Produce the complete verification review in your final response without waiting for human input.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide:
1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`).
2. Any remaining or newly introduced findings in exact format: `severity | file:line | invariant/evidence | recommended correction` (or explicitly state `None` if all findings are resolved).
3. Brief confirmation summary.
