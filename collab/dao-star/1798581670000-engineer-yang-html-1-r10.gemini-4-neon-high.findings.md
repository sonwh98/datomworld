I've updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc` for the R10 pure-EDN simplification. JVM tests passed (`12 tests, 452 assertions, 0 failures, 0 errors`); waiting for the Jolt test run and diff checks to finish.
Completed-GMT: 2026-12-29 22:05:12 GMT
Completed-Local: 2026-12-30 05:05:12 +07
Coding-Agent: agy
Session-ID: pending

Completed the R10 pure-EDN simplification for `yang.html` extent-index admission and traversal:

### Summary of Changes
1. **Removed all tokens, protocols, `reify`, `deftype`, and caller dispatch in [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L920-L1285):**
   - Removed `IVerifiedExtent`, `make-verified-token`, `verified-token-class`, `verified-extent-match?`, `valid-extent-tree-node?`, and `::verified-token` completely.
   - `build-extent-index` and `update-extent-index` now return 100% pure EDN maps (`{:kind :yang.html/extent-index :chunk-size ... :count ... :total ... :tree ...}`).
2. **`O(1)` root admission + `O(1)`-per-visited-node guarded traversal (`O(log N + V + overscan)`):**
   - Added `valid-extent-node-shallow?` and `max-extent-tree-depth` (`64`) to validate each visited node in `O(1)` without full-tree recursion or stack overflow on degenerate/cyclic trees.
   - Updated `admit-extent-index` to validate only the root node in `O(1)` for pre-built `:yang.html/extent-index` maps (while still building raw `:extents` / `:positions` inputs once).
   - Guarded every tree helper (`tree-update-extent`, `tree-get-extent`, `tree-prefix-offset`, `tree-find-offset`, `tree-collect-range`, and `extent-index-*`) to return `::malformed` immediately if any visited node fails `valid-extent-node-shallow?` or exceeds `max-extent-tree-depth`.
   - Updated `compute-virtual-window*` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L2330-L2395)) and `render-list-or-table` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L3395-L3455)) so `::malformed` from any window or scroll-anchor lookup emits `:yang.html/invalid-extent-index` and falls back cleanly to the regular extent model with zero NPE/CCE.
3. **Updated regression tests in [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc#L549-L710):**
   - Verified `build-extent-index` / `update-extent-index` output is 100% pure EDN with exact keys `#{:kind :chunk-size :count :total :tree}`.
   - Verified warm render on a 5,000-row index runs strictly `O(log N + V + overscan)` (`0 < @node-checks < 80`, `0` per-row `tree-get-extent` calls).
   - Verified tampered top-level `:total`, malformed root branch, deep tampered branch missing `:left`/`:right`, deep tampered leaf sum, 70-level too-deep branch chain, deep corrupted right subtree reached via scroll-anchor, and hostile functions in any map key are all rejected cleanly with `:yang.html/invalid-extent-index`, zero NPE/CCE, and `@fn-invocations == 0`.

### Verification
- JVM (`clojure -M:test -n yang.html-test`): `Ran 12 tests containing 452 assertions. 0 failures, 0 errors.`
- Jolt (`jolt -Srepro -M:jolt:test -n yang.html-test`): `Ran 12 tests. 452 assertions passed, 0 failures, 0 errors.`
- `git diff --check`: exit `0`
- `grep -n "IVerifiedExtent\|verified-token\|make-verified\|verified-extent\|defprotocol\|reify\|deftype" src/cljc/yang/html.cljc`: no matches
- Modified files remain strictly within [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc), [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc), and [subsystems.edn](file:///Users/sto/workspace/datomworld-yang-html-1/src/dev/subsystems.edn).
