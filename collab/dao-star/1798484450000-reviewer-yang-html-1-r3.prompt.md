# R3 Review Prompt: `yang-html-1` — Verify All 8 R2 Fixes

The engineer has completed R3 fixes for all 8 remaining R2 items.
Read:
1. `collab/dao-star/1798484132000-engineer-yang-html-1-r3.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 352 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify all 8 items from your R2 review:
1. Container-qualified `:row/identity :index` & `<tr>` wrapper keyed from logical `:row/id` independently of nested `:node-id`.
2. Unscoped `tab-step` deriving active scope/cycle + `scan-structural-traps` traversing sequence children along renderer paths.
3. Explicit clear signals (`daoFocusId`, `daoFocusOrder`, `daoActiveTrap`) + out-of-trap focus ID filtering.
4. Pre-window scroll clamping (100px list / 40px viewport / offset 100 -> 60 renders visible rows), O(log N) balanced chunk tree extent lookup, and recursive `daoScrollCorrections` merging across sibling views.
5. Case-stable `data-bind` value matching `:signals`.
6. Scoped `<style>` base rules for pseudo-controlled properties so native `:hover` etc. override base values while keeping protected layout declarations authoritative.
7. Contributor payload validation routing invalid descriptors (e.g., `{:mode :hiccup}` without valid tree) through fallback + required-realization diagnostic.
8. Total-render validation for scalar `:gui/style :elevation :offset`, nonnumeric extent-index `:count`, and scalar `:interaction-states`.

## Output Format
If all 8 items are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
