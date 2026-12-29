```text
Completed-GMT: 2026-12-28 19:16:56 GMT
Completed-Local: 2026-12-29 02:16:56 +07
Coding-Agent: agy
Session-ID: pending
```

All 3 final R6 micro-items have been resolved in [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc) with targeted regression tests in [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc).

### Item-by-Item Mapping (R6 Items 1–3)

1. **Admit raw extent index ONCE when anchor adjusts offset:**
   - Split `compute-virtual-window*` (operating on an already-admitted index without re-admitting) from `compute-virtual-window`, and updated `render-list-or-table` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1196-L1308), [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1710-L1735)) to call `admit-extent-index` exactly once before computing the initial window and reuse that admitted index for the anchor-adjusted window.
   - Added regression test counting `admit-extent-index` calls during a render where a scroll anchor shifts offset on a raw `:extents` index, asserting exactly `1` admission.
2. **Unforgeable internal verified extent-index seal:**
   - Added private unforgeable host sentinel `verified-extent-seal` (`#?(:cljd (Object.) :jolt (fn [] ::verified-extent-seal) :cljs (js-obj) :clj (Object.))`) and required BOTH `(identical? (::validated-seal idx) verified-extent-seal)` AND `(identical? tree (::validated-tree idx))` (plus top-level `:count`/`:total` agreement) for the O(1) fast path in `admit-extent-index` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L583-L700)). Plain caller-supplied maps can no longer forge the seal.
   - Added regression test supplying a plain map with `{:kind :yang.html/extent-index :count 5 :total 100.0 :tree bad :yang.html/validated-tree bad}` (missing `:left`/`:right`), verifying rejection with `:yang.html/invalid-extent-index` and clean fallback without `NullPointerException`.
3. **Track surface cycles through EVERY contributor subtree including `:fallback`:**
   - Extended `surface-hiccup-cyclic?` to check contributor `:fallback`, surface `:fallback`, `:hiccup`/`:tree`, and children, and threaded `::active-surface-contributors` (tracking both `kind` and `slot-target`) through `:hiccup`, `:canvas`, `:dual-attach`, AND `:fallback` branches in `render-surface` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1890-L2070)). Cyclic fallbacks terminate cleanly with non-recursive fallback + `:yang.html/recursive-surface-contributor` (and `:yang.html/unsupported-surface-realization` when `:realization :required`).
   - Added regression tests for both a `:canvas` contributor whose `:fallback` references the same surface and a surface whose own `:fallback` references itself, asserting clean termination with diagnostics and zero `StackOverflowError`.

### Verification Outputs

- `clojure -M:test -n yang.html-test`:
```text
Running tests in #{"test"}

Testing yang.html-test

Ran 12 tests containing 425 assertions.
0 failures, 0 errors.
```
- `git diff --check`: exited `0` (clean).
- Modified/created code files remain strictly bounded to `src/cljc/yang/html.cljc`, `test/yang/html_test.cljc`, and `src/dev/subsystems.edn`.
