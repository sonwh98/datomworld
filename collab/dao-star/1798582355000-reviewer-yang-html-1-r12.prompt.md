# R12 Review Prompt: `yang-html-1` — Verify Full-Tree Raw-Input Admission vs Separate Warm Path

The engineer has completed the R12 fix for the single remaining R11 item.
Read:
1. `collab/dao-star/1798582206000-engineer-yang-html-1-r12.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 476 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify:
- `admit-extent-index` and `update-extent-index` validate and canonicalize the full tree (`validate-and-canonicalize-tree`, depth-bounded at 64), rejecting any extra key (such as `:extra-fn` in an untouched sibling leaf or branch) with `nil` and zero function invocations.
- Warm path traversal (`admit-extent-index-warm` used by `render-list-or-table`, `compute-virtual-window`, `extent-index-get/offset/find/window`) remains completely separate and strictly `O(log N + V + overscan)` on a 5,000-row index (`0 < @node-checks < 80`).

## Output Format
If resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
