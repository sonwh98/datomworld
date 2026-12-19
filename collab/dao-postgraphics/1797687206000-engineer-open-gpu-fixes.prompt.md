Created-GMT: 2026-12-19 13:33:00 GMT
Created-Local: 2026-12-19 21:33:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: resume of codex thread 01a28e65-a0b0-7701-9168-47b4e3343094 (-m gpt-6.2-sol)
# Task: open-gpu! review-fix round — close items 1–5 from 1797686341000
Role: Frontend & Graphics Engineer (continuation)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-19 21:33 +07 | Status: active | Rationale: same-thread fixes per reviewer's apply-ready dispositions
Worktree /Users/sto/workspace/datomworld-open-gpu @ 4e331fb7e. Read the review findings (collab/dao-postgraphics/1797686341000-reviewer-open-gpu-impl.qwen4-max.findings.md) and apply its numbered items 1–5 with the reviewer's proposed fixes: P2 facade-reaches-into-ledger-internals (expose a boundary-owned accessor or pass-through instead), diagnostic-bounding fallback untested + §3.1 field note, lock custody-after-gap + cursor-mismatch tests, gate-1 SECOND-READER as genuinely independent reader handles (not one-handle double-read), target-specialized dispatch note. Re-run focused lanes (JVM/Node/Dart/Jolt exact counts) + kondo; commit (fix(nao-wgpu): open-gpu composition hygiene and gate-strength per review) + push branch. NO master ops. Findings -> collab/dao-postgraphics/${N}-engineer-open-gpu-fixes.gpt-6.2-sol.findings.md: per-item closure table + counts.
