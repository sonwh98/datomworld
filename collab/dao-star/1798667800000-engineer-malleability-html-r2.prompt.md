Created-GMT: 2026-12-30 21:56:40 GMT
Created-Local: 2026-12-31 04:56:40 +07
Coding-Agent: glm
Session-ID: de5a73da-be38-4479-a902-9207aebfdfeb
# Task: engineer-malleability-html-r2
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798667800000 | Status: active | Rationale: Fix Codex R1 audit-hardening findings (2 MAJOR in html_test.cljc + 1 NIT docstring in router.cljc)

# Follow-Up R2: Address Codex R1 Findings in Slice 3 (`html`)

Read `collab/dao-star/1798667600000-reviewer-malleability-html.gpt-6.2-sol.findings.md` and fix all 3 items cleanly:

1. **MAJOR-1 (`test/yang/html_test.cljc`):**
   - Read source files with `{:read-cond :preserve}` and resolve reader conditionals explicitly with **ONLY** the target feature (`:cljd`, `:jolt`, `:cljs`, or `:clj`, plus `:default`) active — NOT `(read {:read-cond :allow :features #{f}})` where JVM's `clojure.core/read` keeps `:clj` implicitly active!
   - Expand or explicitly reject prefix-list require specs (e.g. `(dao.host bytes)` or `[dao.host [bytes :as b]]`) in addition to vector/bare-symbol specs so no require form can evade the allowlist.
2. **MAJOR-2 (`test/yang/html_test.cljc`):**
   - Compare source-level public export sets for **all 4** reader branches (`:cljd`, `:jolt`, `:cljs`, `:clj`), while keeping the JVM `ns-publics` runtime check.
3. **NIT (`src/cljc/yang/html/router.cljc:1640`):**
   - Update both `yang.wire` docstring references to `yang.html.wire`.

Re-run JVM (`clojure -M:test -n yang.html-test -n yang.html.router-test`), targeted CLJS/Node, and `git diff --check`.
