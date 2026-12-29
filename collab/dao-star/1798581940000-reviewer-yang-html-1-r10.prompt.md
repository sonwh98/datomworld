# R10 Review Prompt: `yang-html-1` — Verify Pure-EDN O(log N + V) Path-Guarded Extent Index

The engineer has completed the R10 pure-EDN simplification addressing both R9 items by removing provenance tokens/protocols completely.
Read:
1. `collab/dao-star/1798581670000-engineer-yang-html-1-r10.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 452 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify:
- Zero provenance tokens, protocols, `reify`, `deftype`, or caller-supplied dispatch remain — `build-extent-index` and `update-extent-index` return 100% pure EDN maps (`#{:kind :chunk-size :count :total :tree}`).
- `admit-extent-index` validates only the root in O(1) for pre-built `:yang.html/extent-index` maps (strictly `O(log N + V + overscan)` on warm renders, verified on 5,000 rows), while building raw `:extents` / `:positions` once.
- Every tree traversal helper (`tree-update-extent`, `tree-get-extent`, `tree-prefix-offset`, `tree-find-offset`, `tree-collect-range`) validates each visited node in O(1) (`valid-extent-node-shallow?`, depth cap 64) and returns `::malformed` on any corrupted node, causing `compute-virtual-window*` / `render-list-or-table` to emit `:yang.html/invalid-extent-index` and fall back cleanly with zero NPE/CCE and zero caller code execution across all 4 runtimes.

## Output Format
If resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
