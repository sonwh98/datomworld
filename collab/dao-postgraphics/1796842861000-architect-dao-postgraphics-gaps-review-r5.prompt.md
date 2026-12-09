Created-GMT: 2026-12-09 19:27:28 GMT
Created-Local: 2026-12-10 02:27:28 +07
Coding-Agent: codex
Session-ID: 01a25c33-36a3-7fe2-90a7-c6b2cb515f62

# Task: dao-postgraphics-gaps-review-r5

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-10 02:27:28 +07 | Status: active | Rationale: Resumed Lead System Architect thread for final sign-off verification of Revision 4 of docs/design/dao.postgraphics-gaps.md.

Re-review `docs/design/dao.postgraphics-gaps.md` (Revision 4) in read-only mode against all 9 findings from your r4 review (1 BLOCKER, 6 HIGH, 2 MEDIUM).

Verify specifically:
1. The r4 BLOCKER is cleanly resolved:
   - Per-context extension opt-in via `jolt_wgpu_enable_extensions(int64_t ctx, uint64_t mask)` defaulting to `0`, callable before first submit; preserves legacy submit return `0` and poll grammar until opted in; supports old-client/new-library, new-client/old-library, and two contexts with different masks on one library.
2. All 6 HIGH and 2 MEDIUM findings are cleanly resolved:
   - Unfenced/legacy submissions & blocking drain: separated `:in-flight-fenced {submission-seq -> ...}` and `:in-flight-unfenced {req-id -> ...}` (never `nil`-keyed), `:awaiting-drain` barrier via `poll(wait=1)`, and adapters with neither fence nor blocking drain decline retirement-dependent features (`:lru-eviction`, `:write-texture-region`) with `:wgpu/unsupported`.
   - Irrevocable queue acceptance vs present failure: once `queue.submit`, `target_revisions.extend`, and `submissions += 1` succeed, `jolt_wgpu_submit_frame` returns accepted `seq` (or `0` legacy) and host emits `:wgpu/frame-submitted` once; post-submit presentation errors are delivered separately without rolling back accepted revisions.
   - Detach ack vs attach/resize config correlation: detach emits correlated `:wgpu/surface-detached` (never `:wgpu/surface-reconfigured`); attach/resize pairs and consumes the native `kind = 2` (`req_id = 0`) record once without synthesizing duplicates, preserving unsolicited reconfigurations.
   - Disjoint eviction byte buckets & serialized admissions: three disjoint buckets (`live-bytes`, `pending-create-bytes`, `quarantined-destroy-bytes`), one prospective formula `live + pending-create + quarantined-destroy + reserved + needed <= budget`, serialized cross-surface admissions while suspended, and parent-destroy-only byte debiting.
   - Atlas revision reservation at admission: sampled `[atlas-id gen rev]` registered in `:atlas-readers` at admission (covering suspended frames in `:awaiting-eviction`/`:awaiting-drain`), in-place patches held until 0 readers `<= R`, and `R+1` committed only on correlated write `:wgpu/ok`.
   - Kind `3` unlit shader: dedicated `mesh_unlit.wgsl` with zero static `@group(2)` / `lighting` reference, scoped to builtin `kind == 3`.
   - Transformed text cache key: unconditionally includes `[baseline-x baseline-y]` and clamped `[clamped-halo-tx clamped-halo-ty]` in `:geometry-cache` key for both screen-anchor and `:glyphs-transform? true`.
   - Affine halo math & empty glyphs: skips empty glyphs (`qw <= 0`/`qh <= 0`/`du <= 0`/`dv <= 0`), uses perpendicular edge scales `sx = |det(A)| / hypot(a01, a11)` and `sy = |det(A)| / hypot(a00, a10)` for skew, and passes consistently clamped `effective_halo_px` in `Parameters.effects.w`.

Do NOT edit any files. Produce the complete verification review in your final response without waiting for human input.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide:
1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`).
2. Any remaining or newly introduced findings in exact format: `severity | file:line | invariant/evidence | recommended correction` (or explicitly state `None` if all findings are resolved).
3. Brief confirmation summary.
