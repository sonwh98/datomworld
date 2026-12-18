Created-GMT: 2026-12-18 03:51:39 GMT
Created-Local: 2026-12-18 10:51:39 +0700 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (resume of thread 01a28730-94c2-76c0-9a43-6cee1d8f5489 with -m gpt-6.2-sol)
# Task: Fold fix round — apply fidelity findings F1–F4 + owner errata on `docs/nao-wgpu-stream-fold`
Role: Documentation & Graphics Engineer (continuation)
Implementers:
- Status-Event: 2026-12-18 10:47 +07 | Model: gpt-6.2-sol | Status: active | Rationale: same thread resumes with reviewer-prescribed exact texts
- Model: gpt-6.2-sol | Assigned: 2026-12-18 10:51:39 +07 | Status: active | Rationale: round 2 fixes only — no scope change

## Inputs (Read-first)
1. `collab/dao-postgraphics/1797564978000-reviewer-fold-fidelity.qwen4-max.findings.md` — VERDICT FIX-ROUND: findings F1–F4 each with EXACT corrected text. Open the findings section for each; use its prescribed wording verbatim unless it contradicts 2.
2. `collab/dao-postgraphics/1797564968315-orchestrator-shape-b-ratification-errata.prompt.md` — owner errata (Fixes 1–4) — the authority.
3. Your round-1 findings (fidelity checklist): `collab/dao-postgraphics/1797564382000-engineer-nao-wgpu-stream-fold.gpt-6.2-sol.findings.md`.

## Worktree/branch
`/Users/sto/workspace/datomworld-stream-fold` @ `docs/nao-wgpu-stream-fold` (currently `6b83ef6e`). One commit (or two if cleaner): `docs(nao-wgpu): apply fidelity fix round f1-f4 per ratified errata`. Push branch. No master operations.

## Fix scope (docs-only, same rules as round 1 — no new design)
- **F4 [P1]**: rewrite the Unit-1 deletion gate (NW §8.2, ~:803-805) to the errata Fix-1 split — Unit 1: 4-runtime `dao.nao.wgpu.mock` custody parity on §5.1 invariants + migrated B/C suites + Jolt 8-suite lane + CPU-oracle pixel parity; browser leg ≤2/255 moves to Unit 2; cross-host §9 open until P3 `dao.nao.wgpu.jolt`.
- **F1 [P2]**: complete the `:dao.nao.wgpu/*` table per errata Fix 2 (`:steps` replacing passes-vector prose, `:uploads`, `:dispatched`, `:evicted`, `:stencil-reference`, G3 expected/next revision fields) in §2–§3 and the §8 canonical golden vectors.
- **F2 [P2]**: stub provenance sentence — state the draft was an untracked owner-session artifact (never committed), not "history in git".
- **F3 [P2]**: restore the ratified A5.1 terminal-purity sentence at the v11 §6 head per reviewer's exact text.
- Re-run your round-1 attestation greps; findings file → `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797565899000-engineer-nao-wgpu-fold-fixes.gpt-6.2-sol.findings.md`: standard Completed header (capture actual thread id), per-fix before/after line refs + attestation greps re-attested.
