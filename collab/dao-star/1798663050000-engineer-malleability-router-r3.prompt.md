Created-GMT: 2026-12-30 20:37:30 GMT
Created-Local: 2026-12-31 03:37:30 +07
Coding-Agent: glm
Session-ID: f356860e-d549-4612-8ce5-f254475c979f
# Task: engineer-malleability-router-r3
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798663050000 | Status: active | Rationale: Fix the 2 final Codex R2 MINORs in Slice 1 (router)

# Follow-Up R3: Fix Final 2 Codex R2 MINORs in Slice 1 (`router`)

Read `collab/dao-star/1798662920000-reviewer-malleability-router-r2.gpt-6.2-sol.findings.md` and fix both MINORs:

1. **MINOR-1 (`src/cljc/yang/html/router.cljc`):**
   - `sse-comment-keepalive`: drop the unused 1-arg arity (keep only 0-arg arity).
   - `flush-staged-subscriptions`: remove the unreachable non-map fallback (its sole caller passes a map literal).
2. **MINOR-2 (`test/yang/html/router_test.cljc`):**
   - Collect specs from EVERY `:require` clause in each reader branch (not just the first `:require` clause).

Re-run JVM (`clojure -M:test -n yang.html.router-test -n dao.star.dual-peer-test`), rebuild & run targeted CLJS/Node, and `git diff --check`.
