# R4 Review Prompt: `yang-html-1` — Verify Final 6 R3 Fixes

The engineer has completed R4 fixes for all 6 remaining R3 items.
Read:
1. `collab/dao-star/1798484549000-engineer-yang-html-1-r4.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 390 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify all 6 items from your R3 review:
1. Container `:node-id` required for `:row/identity :index` dispatch targets (no `:gui/id` fallback, diagnostic emitted, path-qualified wrapper keys).
2. Unscoped `tab-step` matches `(:focus/scope current-entry)` by equality including `nil`.
3. Strict recursive extent-index admission validation (`valid-extent-tree-node?` / `normalize-extent-index` for `:extents` and `:positions`, rejecting `:tree {}` with positive `:count` or nonnumeric `:total`) + seek-once `tree-collect-range` / `extent-index-window` leaf enumeration (`O(log N + V + overscan)`).
4. Root raw-text/void/replaced elements (`<textarea>`, `<input>`, `<img>`, `<canvas>`, `<svg>`) never receive injected `<style>` inside them (wrapped in `<div data-dao-style-host="true"><style ...>...</style><root ...></div>`).
5. `:hiccup` surface contributor root tags validated against `supported-lowerable-tags` before treating as realized; invalid/unknown tags route to fallback + `:realization :required` diagnostic.
6. Total-render admission validation prevents malformed extent index structures from throwing.

## Output Format
If all 6 items are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
