# R11 Review Prompt: `yang-html-1` — Verify Final 3 Micro-Hardening Fixes

The engineer has completed all 3 R11 micro-hardening fixes.
Read:
1. `collab/dao-star/1798582013000-engineer-yang-html-1-r11.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 467 assertions, 0 failures, 0 errors; `git diff --check` clean. (Engineer also ran Jolt: 12 tests, 467 assertions, 0 failures.)

Verify all 3 items from your R10 review:
1. `max-extent-count` (`1000000000`) / `valid-extent-count?` bounds `:count`, `(:count l)`, and `(:count r)` BEFORE adding, preventing `Long/MAX_VALUE + 1` `ArithmeticException` and degrading cleanly to `:yang.html/invalid-extent-index` + regular fallback.
2. `max-leaf-size` (`32`) and `valid-chunk-size?` reject oversized single-root leaves (5,000 elements) in `O(1)` before inspecting/summing `:extents`.
3. `canonical-extent-index` constructs canonical 5-key maps (`#{:kind :chunk-size :count :total :tree}`) in `build-extent-index`, `admit-extent-index`, and `update-extent-index` (and canonical node maps in `tree-update-extent`), never preserving arbitrary extra caller keys/functions.

## Output Format
If all 3 items are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
