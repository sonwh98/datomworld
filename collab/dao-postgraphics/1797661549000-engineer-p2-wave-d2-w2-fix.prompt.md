Created-GMT: 2026-12-19 06:25:49 GMT
Created-Local: 2026-12-19 13:25:49 +0700
Coding-Agent: qwen
Session-ID: pending (codex thread; capture JSONL)
# Task: Wave D2 — W2 fix round (close the ≤1.10× dual-bound gap + review fast-follows P2-1/P2-2)
Role: Performance & Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-19 13:25:49 +07 | Status: active | Rationale: W2 was KEPT per OQ-5a; measurement honest at ~4.7x vs ratified bound — encode-path cost engineering; codex fresh, owns the bench context from r1

## Inputs
1. D2 branch feat/postgraphics-v11-p2-wave-d2 @ dd95e020b (worktree /Users/sto/workspace/datomworld-p2-wave-d2) — continue on it
2. Reviewer findings collab/dao-postgraphics/1797649296000-reviewer-p2-wave-d2.qwen4-max.findings.md: P2-1 (gate-check fallback unsound — fix in bench harness) + P2-2 (portable unit/differential coverage for new boundary options) + the W2 methodology ruling (section 6)
3. D2 implementer findings (counts, pins) + W2 row §9 of docs/design/dao.nao.wgpu.md; owner OQ-5a: dual bound p95 <=2ms AND <=1.10x matched baseline (NWGP flat-pack era reference — note D1's Jolt r3 numbers: canonical-bytes emission was 97% of the Sparse hash phase; same byte-discipline precedent applies)

## Work
1. Profile WHERE the 4.7x lives in command-map emission (byte building, keyword hashing, per-command encoding dispatch) — measure-first, direction-only numbers on this host.
2. Optimize the encode path toward the dual bound using repo precedent (byte-identical output, persistent-identity discipline, no wire changes — the format is ratified; pure implementation speed).
3. Fix P2-1 gate-check soundness; add P2-2 coverage items the reviewer prescribed.
4. If after honest optimization the bound cannot be met: STOP and write an architect-escalation findings section with the measured floor, cost breakdown, and options (bound reinterpretation vs structural change) — DO NOT fudge the bound, DO NOT weaken the benchmark, DO NOT delete the row.
5. Focused 4-runtime re-verify (exact counts) for everything touched; commit + push branch; NO master ops.
## Deliver
Findings -> collab/dao-postgraphics/1797661549000-engineer-p2-wave-d2-w2-fix.gpt-6.2-sol.findings.md: Completed header; before/after W2 numbers (all runs, p95 method stated); optimization map (what changed, why byte-identical); P2-1/P2-2 closure; final W2 verdict MET or ESCALATE-with-analysis.
