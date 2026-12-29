I've implemented the R12 separation between full-tree raw-input admission (`admit-extent-index` / `update-extent-index`) and warm `O(log N + V + overscan)` render traversal (`admit-extent-index-warm`), along with the untouched-sibling regression tests. JVM tests passed (`12 tests, 476 assertions, 0 failures, 0 errors`); waiting for Jolt and `git diff --check` to finish.
Completed-GMT: 2026-12-29 22:12:10 GMT
Completed-Local: 2026-12-30 05:12:10 +07
Coding-Agent: agy
Session-ID: pending

Completed the R12 fix separating full-tree raw-input canonical admission from warm `O(log N + V + overscan)` render/query traversal:

### Summary of Changes
1. **Full-tree canonical validation at the raw-input boundary ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1010-L1168)):**
   - Added `validate-and-canonicalize-tree` (bounded by `max-extent-tree-depth = 64`), recursively checking every node via `valid-extent-node-shallow?` (rejecting extra keys such as `:extra-fn`, overflow counts, mismatched sums, and oversized leaves) and reconstructing canonical pure-EDN leaf/branch maps.
   - Updated public `admit-extent-index` to run `O(1)` root admission (`admit-extent-index-root`) followed by `validate-and-canonicalize-tree` on `:yang.html/extent-index` inputs, returning `nil` if any node anywhere in the tree is invalid or non-canonical.
   - Updated `update-extent-index` to admit via `admit-extent-index` and return `nil` on invalid/non-canonical inputs rather than returning the unvalidated caller map.
2. **Separate warm `O(log N + V + overscan)` path ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1098-L1107)):**
   - Added internal `admit-extent-index-warm` performing `O(1)` root validation for pre-built `:yang.html/extent-index` maps (relying on `O(1)`-per-visited-node traversal guards) and delegating raw `:extents` / `:positions` maps once to `admit-extent-index`.
   - Wired `render-list-or-table`, `compute-virtual-window`, `extent-index-get`, `extent-index-offset`, `extent-index-find`, and `extent-index-window` to `admit-extent-index-warm` so warm renders on a 5,000-row index remain strictly `O(log N + V + overscan)`.
3. **Regression tests ([html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc#L668-L678), [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc#L801-L816)):**
   - Added untouched right-leaf (64-row index) and untouched right-branch (128-row index) `:extra-fn` injection tests asserting both `admit-extent-index` and `(update-extent-index tampered 0 25.0)` return `nil` with `@sibling-calls == 0`.
   - Kept the 5,000-row warm-render complexity bound (`0 < @node-checks < 80`, `0` per-row root descents) and single-admission raw `:extents` test passing.

### Verification
- JVM (`clojure -M:test -n yang.html-test`): `Ran 12 tests containing 476 assertions. 0 failures, 0 errors.`
- Jolt (`jolt -Srepro -M:jolt:test -n yang.html-test`): `Ran 12 tests. 476 assertions passed, 0 failures, 0 errors.`
- `git diff --check`: exit `0`
- Changes remain strictly within [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc), [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc), and [subsystems.edn](file:///Users/sto/workspace/datomworld-yang-html-1/src/dev/subsystems.edn).
