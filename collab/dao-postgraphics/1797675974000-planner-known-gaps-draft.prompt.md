Created-GMT: 2026-12-19 10:30:00 GMT
Created-Local: $(date '+%F %T %z')
Coding-Agent: qwen
Session-ID: pending (qwen CLI)
# Task: Draft known-gaps ledger rows for current P2-exit open items (READ-ONLY; stdout is deliverable)
Budget: max 20 tool calls, output <=60 lines.
Sources: docs/agents/known-gaps.md (learn its row schema EXACTLY), collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md (legend + rows 6/8/24/29 + landing events), docs/design/dao.nao.wgpu.md §9 open gates, W2 fix findings (worktree /Users/sto/workspace/datomworld-p2-wave-d2/collab/dao-postgraphics/1797661549000-*.findings.md — verdict ESCALATE section).
Deliver: candidate rows (schema-conformant) for: (1) W2 dual-bound escalation pending owner ratification; (2) §9 rows 6/8 Jolt admission awaiting quiet-host anchors; (3) cross-host native parity deferred to P3 jolt leg; (4) Chrome-missing prerequisite observed in master lane runs (verify current status first); (5) anything ELSE the tracker marks open that known-gaps.md does NOT already contain — check for duplicates before proposing (append-only ledger; no rewrites). Output format: for each — proposed row verbatim + one-line justification + "DUPLICATE-CHECK: clean/exists:<row>".
