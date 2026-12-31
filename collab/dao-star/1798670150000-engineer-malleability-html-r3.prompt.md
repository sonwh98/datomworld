Created-GMT: 2026-12-30 22:35:50 GMT
Created-Local: 2026-12-31 05:35:50 +07
Coding-Agent: glm
Session-ID: de5a73da-be38-4479-a902-9207aebfdfeb
# Task: engineer-malleability-html-r3
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798670150000 | Status: active | Rationale: Fix the 3 test-audit edge cases from Codex R2 in html_test.cljc and router_test.cljc

# Follow-Up R3: Fix 3 Test-Audit Edge Cases in `test/yang/html_test.cljc` and `test/yang/html/router_test.cljc`

Read `collab/dao-star/1798670000000-reviewer-malleability-html-r2.gpt-6.2-sol.findings.md` and fix all 3 tiny edge cases identically in both `test/yang/html_test.cljc` and `test/yang/html/router_test.cljc`:

1. **One-element require vector (`[clojure.set]`):** When `(empty? tail)` on a vector/list libspec `[head]`, return `[head]` (do not drop it as an empty prefix list!).
2. **Source-order reader conditional resolution:** Iterate `(partition 2 (.-form rc))` **in source order** and select the FIRST `[k v]` where `(or (= k feature) (= k :default))`, matching Clojure's reader semantics (so an earlier `:default` is never shadowed by a later target feature).
3. **Top-level `(do ...)` flattening in export audit:** Recursively flatten top-level `(do ...)` forms when collecting `def`/`defn` declarations so a declaration wrapped in `(do ...)` inside a reader branch is caught.

Re-run JVM (`clojure -M:test -n yang.html-test -n yang.html.router-test`), targeted CLJS/Node, and `git diff --check`.
