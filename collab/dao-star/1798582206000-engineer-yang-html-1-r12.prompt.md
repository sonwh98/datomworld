# R12 Fix Prompt: `yang-html-1` — Separate Full-Tree Raw-Input Admission from Warm `O(log N + V)` Render Traversal

Codex (`gpt-6.2-sol`) verified all R11 fixes and found **1 single remaining item** in `collab/dao-star/1798582147000-reviewer-yang-html-1-r11.gpt-6.2-sol.findings.md`:

- **MAJOR — `admit-extent-index` and `update-extent-index` must validate/canonicalize the full tree at the raw-input boundary (separate from warm `render` path traversal, `html.cljc:1023, 1088`):**
  1. Add a pure recursive helper `validate-and-canonicalize-tree [node depth]` (bounded by `max-extent-tree-depth = 64`) that validates every node in the tree via `valid-extent-node-shallow?` (which rejects any extra keys like `:extra-fn`, invalid counts/sums, oversized leaves) and returns a canonical pure-EDN tree (or `nil` if any node anywhere in the tree is invalid/non-canonical).
  2. In **`admit-extent-index`** (public raw-input boundary) and **`update-extent-index`**:
     - Validate/canonicalize the full tree with `validate-and-canonicalize-tree` before returning a canonical 5-key index map!
     - Thus if a caller puts `:extra-fn` in an untouched right leaf of a 64-row index and calls `admit-extent-index` or `update-extent-index` (updating row 0), it is **rejected** (`nil`) and NEVER returns an index containing `:extra-fn`!
  3. Keep **warm path traversal in `render` / `compute-virtual-window*` / `render-list-or-table` completely separate**:
     - Use an internal `admit-extent-index-warm` for `render`: for a pre-built `:yang.html/extent-index` with `:tree`, perform ONLY the `O(1)` root check (`valid-extent-node-shallow?`) and rely on the existing `O(log N + V + overscan)` per-visited-node `valid-extent-node-shallow?` guards during `tree-find-offset` / `tree-prefix-offset` / `tree-collect-range` (for raw `:extents` / `:positions` inputs without `:tree`, build the canonical tree once as before).
     - That way warm `render` on a 5,000-row index remains strictly `O(log N + V + overscan)` (`0 < @node-checks < 80`), while `admit-extent-index` and `update-extent-index` NEVER return non-canonical EDN or caller functions in untouched subtrees!
  4. Add the regression test in `test/yang/html_test.cljc`:
     - Build a 64-row index, inject `:extra-fn (fn [] ...)` into the untouched right leaf, call both `admit-extent-index` and `(update-extent-index tampered 0 25.0)` — assert both reject it (`nil`) and never return the function or invoke it (`@fn-invocations == 0`).
     - Keep the 5,000-row warm-render complexity test (`0 < @node-checks < 80`) passing!

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `jolt -Srepro -M:jolt:test -n yang.html-test` (0 failures, 0 errors).
3. Run `git diff --check` (exit 0).
4. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
