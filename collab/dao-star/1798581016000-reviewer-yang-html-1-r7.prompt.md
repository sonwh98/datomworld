# R7 Review Prompt: `yang-html-1` — Verify Final 2 R6 Fixes

The engineer has completed R7 fixes for both remaining R6 items.
Read:
1. `collab/dao-star/1798485518000-engineer-yang-html-1-r7b.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 436 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify both items from your R6 review:
1. Opaque lexical challenge-response verifier (`make-verified-ref` / `::verified-ref`) binds the verification token to the exact validated `(tree, cnt, total)` so neither plain maps, hostile closures, nor tampered copies of `build-extent-index` can transfer verification to another tree.
2. `nil` contributor registry lookup is rejected (`(when (some? kind) ...)`), preventing `StackOverflowError` on anonymous surfaces with a `nil` registry key; `::active-mounted-slots` is tracked separately from `::active-surface-contributors` so nested explicitly mounted slots with distinct `:node-id`s sharing a `:surface/kind` render cleanly with zero cycle diagnostics.

## Output Format
If both items are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
