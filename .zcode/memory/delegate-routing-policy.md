# Delegate routing policy (owner, 2026-11-30)

Standing routing order for delegate dispatches in the datomworld repo:

1. **codex** — for implementation work when available (owner's preference when credits exist).
2. **agy** — the default going forward ("going forward use agy"). Use the documented
   no-mode-flag invocation: `agy --model <model> --sandbox --output-format json -p "..."`.
3. **deepseek** — RESERVED: only use when the owner runs out of codex/agy credits.
   Do not dispatch deepseek lanes while agy (or codex) is available.

glm stays reserved for orchestration (the orchestrator's own model), per the earlier
standing rule. Reviews and implementation lanes both follow this order.

Context: 2026-11-30 owner message "going forward use agy. reserve deepseek for when i
run out of codex/agy credits."
