```text
Completed-GMT: 2026-12-28 19:11:15 GMT
Completed-Local: 2026-12-29 02:11:15 +07
Coding-Agent: agy
Session-ID: pending
```

All 3 final R5 items have been fixed in [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc) with targeted regression tests in [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc).

### Item-by-Item Mapping (R5 Items 1–3)

1. **Strict `O(log N + V + overscan)` warm extent lookups (zero O(N) re-validation):**
   - `build-extent-index`, `update-extent-index`, and `admit-extent-index` stamp an immutable internal tree-identity seal (`::validated-tree tree`) ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L583-L686)).
   - `admit-extent-index` checks `(identical? (:tree idx) (::validated-tree idx))` alongside top-level `:count` and `:total` consistency in **O(1)** (zero leaf scan) for sealed indexes, and validates/normalizes raw unsealed inputs **once** at admission.
   - `compute-virtual-window` dispatches exclusively to internal `extent-index-find*`, `extent-index-offset*`, `extent-index-get*`, and `extent-index-window*` helpers on the admitted index without ever re-validating or rescanning ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1196-L1260)).
   - Added a 5,000-row warm-render regression test verifying `0` calls to `valid-extent-tree-node?` and `0` calls to `tree-get-extent` during warm rendering.
2. **Reject inconsistent extent totals at admission:**
   - Added `sums-match?` (within `1e-6` tolerance) and enforced full sum consistency in `valid-extent-tree-node?` (leaf `:sum` vs `(reduce + 0.0 (:extents leaf))`, branch `:sum` vs `(+ (:sum l) (:sum r))`) and in `admit-extent-index` (top-level `:total` vs `(:sum (:tree idx))`, `:extents` `:total`, and `:positions` `:total`) ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L571-L686)).
   - Added regression test for `(assoc (build-extent-index [20 20 20 20 20]) :total 200)` at offset `100` with a `40px` viewport, verifying `:yang.html/invalid-extent-index` is emitted and fallback clamps offset to `60.0` while rendering visible rows `[3, 4]`, plus direct rejection checks on tampered `:tree :sum` and `:extents :total`.
3. **Prevent `StackOverflowError` on recursive surface contributors:**
   - Added static cycle detection `surface-hiccup-cyclic?` plus render-path tracking via `::active-surface-contributors` in `render-surface` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1868-L1970)). Direct self-cycles and mutual `A → B → A` cycles emit `:yang.html/recursive-surface-contributor` (and `:yang.html/unsupported-surface-realization` when `:realization :required`) and route cleanly through the declared fallback branch.
   - Added regression tests for both direct self-recursive and mutual `A → B → A` required `:gui/surface` contributors.

### Verification Outputs

- `clojure -M:test -n yang.html-test`:
```text
Running tests in #{"test"}

Testing yang.html-test

Ran 12 tests containing 411 assertions.
0 failures, 0 errors.
```
- `git diff --check`: exited `0` (clean).
- Modified/created code files remain strictly bounded to `src/cljc/yang/html.cljc`, `test/yang/html_test.cljc`, and `src/dev/subsystems.edn`.
