Created-GMT: 2026-12-30 20:28:00 GMT
Created-Local: 2026-12-31 03:28:00 +07
Coding-Agent: glm
Session-ID: f356860e-d549-4612-8ce5-f254475c979f
# Task: engineer-malleability-router-r2
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798662480000 | Status: active | Rationale: Fix Codex R1 findings (1 MAJOR dead demoted helpers + 2 MINORs) in Slice 1 (router)

# Follow-Up R2: Address Codex Review Findings for Slice 1 (`router`)

Read `collab/dao-star/1798662120000-reviewer-malleability-router.gpt-6.2-sol.findings.md` and fix all 3 findings cleanly:

1. **MAJOR — Remove/wire 4 uncalled demoted `defn-` helpers in `src/cljc/yang/html/router.cljc`:**
   - Route the adapter GET response through `(adapter-script)` so it is live.
   - Delete the 3 uncalled dead `defn-` helpers: `lease-past-bound?`, `end-session`, and `apply-ui-snapshot` (zero callers anywhere in `src/` or `test/`).
   - Update any docstrings in `router.cljc` that still direct callers to `apply-ui-snapshot` so they direct callers to `stage-ui-snapshot` / `ack-fact-append`.
2. **MINOR-1 — Drop unused arities on live `defn-` helpers in `router.cljc`:**
   - Keep only the live arities: 3-arity on `render-snapshot`, 2-arity on `lease-holding?`, and 2-arity on `flush-staged-subscriptions`.
3. **MINOR-2 — Tighten the shape test in `test/yang/html/router_test.cljc`:**
   - Assert exact public export sets (including `default-max-body-bytes` in `request` and `empty-facts-index` in `ingress`), not just counts.
   - Inspect requires across reader branches (and handle bare-symbol requires).

Re-run JVM (`clojure -M:test -n yang.html.router-test -n dao.star.dual-peer-test`), rebuild & run targeted CLJS/Node, CLJD/Dart (restore `.flutter-plugins-dependencies` if dirtied), and `git diff --check`.
