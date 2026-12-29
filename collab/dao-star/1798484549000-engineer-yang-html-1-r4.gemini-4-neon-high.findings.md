```text
Completed-GMT: 2026-12-28 19:05:37 GMT
Completed-Local: 2026-12-29 02:05:37 +07
Coding-Agent: agy
Session-ID: pending
```

All 6 final R4 edge cases have been fixed in [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc) with targeted regression tests in [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc).

### Item-by-Item Mapping (R4 Items 1–6)

1. **Row identity:**
   - Updated `extract-row-identity` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1562-L1606)) so `:row/identity :index` requires an explicit container `:node-id` (never falling back to `:gui/id`) before emitting generated row dispatch targets. Missing container `:node-id` emits `:yang.html/missing-node-id`, omits dispatch bindings (`data-dao-action`, `data-on:click`), and assigns a distinct path-qualified wrapper key (`[:row-wrapper container-path index]`) so sibling lists sharing `:gui/id` never collide.
   - Added regression test for two sibling `:row/identity :index` lists without `:node-id` sharing `:shared/list-state`.
2. **Scoped traversal:**
   - Updated `tab-step` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L948-L961)) so when no explicit scope is passed and a current entry exists (and no trap/cycle overrides), candidates are filtered by `(= (:focus/scope current-entry) (:focus/scope %))` — including when `(:focus/scope current-entry)` is `nil`.
   - Added regression test with `A`/`C` in default (`nil`) scope and `B` in `:sidebar`, asserting `(tab-step res :A :forward)` returns `:C`.
3. **Virtual window & extent index (O(log N + V + overscan)):**
   - Added strict recursive `valid-extent-tree-node?` + `normalize-extent-index` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L597-L664)) that validates balanced trees without rebuild and normalizes valid `:extents` and monotonic `:positions` maps into balanced trees.
   - Added seek-once `tree-collect-range` and `extent-index-window` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L748-L785)) used by `compute-virtual-window` to enumerate adjacent leaf extents in a single `O(log N + V + overscan)` pass instead of per-row root descent.
   - Added regression tests for `:extents`-only index (`5×20px`, 40px viewport, offset 100 -> clamps to 60 and renders rows `[3, 4]`) and `extent-index-window` on a 5,000-row tree.
4. **Native pseudo-class stylesheet:**
   - Updated `inject-root-metadata` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L2047-L2085)) to check `style-safe-root-tags`; raw-text/void/replaced roots (`<textarea>`, `<input>`, `<img>`, `<canvas>`, `<svg>`, etc.) are wrapped in `<div data-dao-style-host="true"><style data-dao-styles="true">...</style><root ...></div>` so `<style>` is never injected inside `<textarea>...</textarea>`.
   - Added regression test for a root `:gui/text-area` with `:hover` style verifying `<textarea>` inner text is untouched and `<style>` sits outside.
5. **Required surface fallback:**
   - Added `supported-lowerable-tags` and recursive `valid-lowerable-hiccup?` in `resolve-validated-contributor` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1832-L1895)), supporting both `:hiccup` and `:tree` keys and routing any contributor containing unknown/unsupported tags through the fallback + `:realization :required` diagnostic path.
   - Added regression tests for `{:mode :hiccup}`, `{:mode :hiccup :tree [:gui/nonexistent-widget {}]}`, and nested unknown tags on a required `:gui/surface`.
6. **Total rendering:**
   - Enforced strict structural validation of `:tree`, `:count`, `:total`, `:positions`, and `:extents` inside `normalize-extent-index` so malformed shapes (`:tree {}` with `:count 5`, `:positions` with nonnumeric `:total`, nonnumeric `:count`) emit `:yang.html/invalid-extent-index` and fall back cleanly without throwing.
   - Added regression tests for all malformed index shapes.

### Verification Outputs

- `clojure -M:test -n yang.html-test`:
```text
Running tests in #{"test"}

Testing yang.html-test

Ran 12 tests containing 390 assertions.
0 failures, 0 errors.
```
- `git diff --check`: exited `0` (clean).
- Modified/created code files remain strictly bounded to `src/cljc/yang/html.cljc`, `test/yang/html_test.cljc`, and `src/dev/subsystems.edn`.
