Created-GMT: 2026-12-16 11:15:00 GMT
Created-Local: 2026-12-16 18:15:00 +07 (Indochina Time)
Coding-Agent: codex
Session-ID: 01a27a8a-4169-7831-9fca-8524b666c57c (resume, r4)
# Task: P2-B r4 — resolve store-write-audit red on your branch
Role: Stream & Network Engineer (Layer 3 contract implementation)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-16 18:15:00 +07 | Status: active | Rationale: the shiva gate on feat/postgraphics-v11-p2-custody failed your JVM lane via repo governance test; fix belongs to branch author

## The failure (shiva ~/ci/logs/p2b-gates/clj.log, 06:43Z)

`FAIL in (every-store-mutation-is-on-the-allowlist) (store_write_audit_test.clj:427)` — the audit's `source-sites` now includes a site absent from the allowlist:
`"src/cljc/dao/nao/wgpu/schema.cljc" {["enums" :map] 1}`. All other lanes of the run passed; test count 5751 with this single failure.

## Task

1. Find the audit test source (`store_write_audit_test.clj` — locate via `git grep every-store-mutation`) and read its allowlist structure + how `source-sites` detects `:map` mutations. Determine why your `schema.cljc` `enums` site trips it (static vocabulary construction vs actual store mutation).
2. Fix in the branch, choosing the honest option per the test's own contract: restructure the flagged construction so no raw `:map` site appears, OR add the allowlist entry with a precise reason string (e.g. "static enum vocabulary at definition site; not a state-store mutation"). Prefer the option that does not weaken the audit for future code; do NOT edit the audit's detection logic to exempt dao.nao wholesale.
3. Verify locally, targeted only: the audit namespace (`clojure -M:test -n dao.core.store-write-audit-test` — use the real ns name) + `dao.nao.wgpu.schema-test` + `dependency-test`; `cljstyle check` + `clj -M:kondo --lint` on touched files. Never full `bb test`. Do NOT commit/push.
4. Append findings to a NEW file `collab/dao-postgraphics/1797353841000-engineer-p2-custody-r4.findings.md` with Completed-GMT/Completed-Local/Coding-Agent/Session-ID header: root cause of the trip, option chosen + why it doesn't weaken the audit, exact commands + counts.
