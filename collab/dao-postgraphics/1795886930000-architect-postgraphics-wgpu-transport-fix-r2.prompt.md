Created-GMT: 2026-11-28 17:30:00 GMT
Created-Local: 2026-11-29 00:30:00 +07
Coding-Agent: codex
Session-ID: 01a21f2c-2159-7493-9b67-18f5d0986bd7 (resume of your transport fix session)
# Task: apply the deepseek confirmor's N1-N3 corrections to docs/design/dao.postgraphics.wgpu.md

Your transport-swap fix round was independently confirmed (deepseek-flash): T1-T8 all CONFIRMED,
§3.5 faithful, no byte-count or cross-reference regressions. Remaining between here and sign-off:
one Medium (N1) and two Low (N2, N3). Read the full confirmation at
collab/dao-postgraphics/1795886300000-reviewer-postgraphics-wgpu-transport-confirm-r2-deepseek.deepseek-flash.findings.md,
then apply exactly these to docs/design/dao.postgraphics.wgpu.md. You own only that file.

- **N1 (Medium, required)**: the new `:207` clause "a failed resource-affecting write likewise
  makes that resource unavailable to dependent commands" has no implementing rule — §3.1's `-2`
  covers only destroyed/prior-epoch IDs, §4.4 has no upload-failure state, §5.6 Phase 2 checks
  existence/kind/epoch/bounds only, so an existing buffer with a failed upload still validates
  and can submit stale contents (reachable via the newly blessed chunked :wgpu/write-buffer
  path). Fix: specify a poisoning/tombstone transition — a failed write marks the resource
  poisoned and dependent commands resolve `-2` (or the resource is unregistered) — in §3.1 and
  §5.6, and add a W1/W2 fixture: failed chunked write -> dependent submit returns -2, no render.
- **N2 (Low)**: define the deduped-retry case for :wgpu/submit-frame as "drop the duplicate and
  let the in-flight fact arrive" (never a synthetic :wgpu/ok) — there is no prior success
  outcome to replay before :wgpu/frame-presented exists; duplicate acks are already idempotent.
- **N3 (Low)**: add one sentence distinguishing an append retry (same :req/id) from an
  acquisition re-attempt (fresh :req/id per §4.2), and state that the terminal updates its
  pending submission's expected :req/id on a re-attempt (otherwise the :ack-timeout-ms deadline
  can emit a spurious frame-skipped for a presented frame).
- **Wording nit** (from the new-defect scan): §2.2's "Blocking explicit test polls ... never the
  SDL tick thread" — say "polls with :wait? true" to avoid misreading the :blocking ffi
  annotation as a promise to block.

Constraints: edit ONLY docs/design/dao.postgraphics.wgpu.md; keep all other content intact;
re-verify heading numbering, cross-references, and record byte sizes after the edits. Emit a
completion report listing each correction with its new line number.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
