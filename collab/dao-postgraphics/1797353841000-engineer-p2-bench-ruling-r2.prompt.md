Created-GMT: 2026-12-15 16:57:21 GMT
Created-Local: 2026-12-15 23:57:21 +07 (Indochina Time)
Coding-Agent: glm
Session-ID: 1136223C-A295-4BE0-B803-597B534E73DB (resume of r1)
# Task: P2 benchmark pacing-ruling implementation — r2 state recovery
Role: Frontend & Graphics Engineer (bench subsystem)
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-15 23:57:21 +07 | Status: active | Rationale: r1 (prompt 1797352138-engineer-p2-bench-ruling.prompt.md) was killed mid-turn at 16:37:34Z by parent-harness teardown with 47 tool calls of verified context intact; resume by state per delegate-recovery procedure

## Recovery context (verified by the orchestrator seat)

Your r1 run died mid-turn when the dispatching harness terminated (API request in flight, session JSONL 964KB intact). Your analysis context survives in this session; the worktree (`/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling`, branch `feat/postgraphics-v11-p2-bench-ruling` @ `81c9a588`) currently shows no committed or uncommitted source edits from your run — assume any in-memory progress must be re-applied from your transcript state. Do not redo reads you already completed; re-derive from your own conversation.

## Instructions

Complete your original brief (`collab/dao-postgraphics/1797352138-engineer-p2-bench-ruling.prompt.md`), implementing the binding `1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md` Rulings 1–3 in this worktree's `bench/postgraphics/`:
1. **Ruling 3 re-anchor**: successor deadline computed after untimed audit/forced-GC work (`p0_sparse.cljc:96`, `p0_game.cljc:196` shapes per the ruling's corrected citations), boundary-successor tagging in raw rows, raw+adjusted dual reporting; predicate at `p0_common.cljc:73-75` unchanged.
2. **Ruling 2 prerequisite**: fresh Jolt Sparse UI capture under `P0_PACING=spin` with full `:command`/`:measured-at`/`:pacing` metadata and the direct Jolt launcher identity gate (as `game-jolt-spin` did); it becomes the Jolt Sparse P0 anchor.
3. **Ruling 1 reporting**: CLJS `:sleep` rows reclassified informational in the baselines report; spin remains the normative gate record.
4. Run the captures you need locally as targeted bench drivers (they are individual drivers, not `bb test`); NEVER run full `bb test`; do NOT commit, push, or merge. Honor the CLJD proxy-unset quirk if a Dart path is in scope.
5. Write findings to `collab/dao-postgraphics/1797353841000-engineer-p2-bench-ruling-r2.findings.md`. Begin exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS +07>
Coding-Agent: glm
Session-ID: 1136223C-A295-4BE0-B803-597B534E73DB
Then: files changed (+/-), exact capture commands and resulting p50/p95/p99 + boundary-successor splits, raw vs adjusted deadline-miss counts, which §9 gate rows the new anchors bind for P2, and open gaps.
