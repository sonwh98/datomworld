Created-GMT: 2026-12-22 00:00:00 GMT
Coding-Agent: agy
Session-ID: pending (agy)

# Task: Cross-family review — feat/p3-closeout-prep (codex delivery, U7 retirement prep + wgpu precondition verification)

Role: Independent Reviewer (Gemini family — the author is codex/GPT-family; independence required).

## Read-first
- Brief: collab/dao-postgraphics/1797730000000-engineer-closeout-prep.prompt.md
- Findings: collab/dao-postgraphics/1797730000000-engineer-closeout-prep.gpt-6.2-sol.findings.md (on branch origin/feat/p3-closeout-prep; visible in /tmp/closeout-findings.md in the master checkout)
- Diff: `git diff origin/master...origin/feat/p3-closeout-prep` — 3 files: findings, tools/u7-retirement-audit.py, tools/u7-retirement-manifest.json

## Review checklist
1. **Gating integrity (CRITICAL)**: confirm NOTHING in the round deletes, moves, or disables any baseline file. The manifest + script must be PREP-only; dry-run must be non-destructive by default.
2. **Manifest correctness**: are the enumerated files/tests consistent with v11 §9/V:528 (v10 CLJS GPU path, native wire, duplicate shaders, 21 tests)? Does each entry cite gated evidence (§9.5 cell / accepted round)? Flag any file whose evidence pointer is missing, wrong, or overclaims.
3. **LOC-audit script**: read tools/u7-retirement-audit.py — correctness of counting, dry-run default, error handling; would it actually produce a defensible before/after LOC delta at execution time?
4. **wgpu checkout-verification table**: are the #9551 (v30.0.0, no 29.x backport) and #9624 (v31.0.0) containment claims internally consistent and materially different from the prior web-snippet claims? Any §6.5 migration-list row contradicted?
5. **pow-site ledger**: the two flagged pow sites cross-checked against the manifest as claimed?

## Deliver
Severity-ranked findings (P0 blocker / P1 / P2 / P3 nits), verdict READY or CHANGES-REQUIRED, written to
collab/dao-postgraphics/1797731200000-reviewer-p3-closeout-prep.gemini-4-neon-high.findings.md
in the master checkout /Users/sto/workspace/datomworld (review is read-only apart from this findings file). READ-ONLY otherwise: no commits, no branch ops.
