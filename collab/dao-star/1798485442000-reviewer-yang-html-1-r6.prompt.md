# R6 Review Prompt: `yang-html-1` — Verify Final 3 R5 Fixes

The engineer has completed R6 fixes for all 3 remaining R5 items.
Read:
1. `collab/dao-star/1798485249000-engineer-yang-html-1-r6.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 425 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify all 3 items from your R5 review:
1. Raw extent index is admitted ONCE per render (even when scroll anchor adjusts offset), passing the admitted index to both initial and anchor-adjusted windows (`compute-virtual-window*`).
2. Private unforgeable sentinel `verified-extent-seal` prevents plain caller-supplied maps from forging `::validated-tree` and bypassing validation; forged map is rejected with `:yang.html/invalid-extent-index` without `NullPointerException`.
3. `::active-surface-contributors` cycle tracking and `surface-hiccup-cyclic?` cover EVERY contributor subtree including `:canvas`, `:dual-attach`, and `:fallback`, terminating cleanly with diagnostics and zero `StackOverflowError`.

## Output Format
If all 3 items are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
