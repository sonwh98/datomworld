All 3 R11 micro-hardening fixes and regressions are in place. JVM tests passed (`12 tests, 467 assertions, 0 failures, 0 errors`); waiting for the Jolt test run and diff check to finish.
Completed-GMT: 2026-12-29 22:08:42 GMT
Completed-Local: 2026-12-30 05:08:42 +07
Coding-Agent: agy
Session-ID: pending

Completed all 3 R11 micro-hardening fixes in [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc) and [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc):

### Summary of Changes
1. **Bounded node counts before addition ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L889-L962)):**
   - Added `(def ^:private max-extent-count 1000000000)` and `valid-extent-count?` (`(and (integer? c) (pos? c) (<= c max-extent-count))`), applied to `:count`, `(:count l)`, and `(:count r)` *before* computing `(+ (:count l) (:count r))` so `Long/MAX_VALUE + 1` never throws `ArithmeticException` and instead degrades cleanly to `:yang.html/invalid-extent-index` + regular fallback.
2. **O(1) leaf-size and `:chunk-size` enforcement ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L888-L1026)):**
   - Added `max-leaf-size` (`default-chunk-size` = `32`) and `valid-chunk-size?` (`(and (integer? cs) (<= 1 cs max-leaf-size))`).
   - Enforced `(<= 1 (count exts) max-leaf-size)` (plus exact canonical node arity checks `(= 4 (count node))` on leaves and `(= 5 (count node))` on branches) *before* inspecting or summing `:extents`, rejecting a 5,000-element single root leaf in `O(1)` without scanning its elements.
3. **Canonical 5-key pure EDN map construction ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L925-L1125)):**
   - Added `canonical-extent-index` and used it in `build-extent-index`, `admit-extent-index`, and `update-extent-index` (plus explicit canonical node reconstruction in `tree-update-extent`) so extra caller keys (including caller-supplied functions) are never carried into admitted or updated index results.
4. **R11 regression tests ([html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc#L710-L798)):**
   - Added tests for root and deep `Long/MAX_VALUE + 1` overflow counts, oversized 5,000-element single root leaf (with `valid-extent-number?` call count asserting `<= 2`, proving zero 5,000-element scan), and extra-key stripping (`:extra-fn`, `:extra-tag`) across `admit-extent-index` and `update-extent-index`.

### Verification
- JVM (`clojure -M:test -n yang.html-test`): `Ran 12 tests containing 467 assertions. 0 failures, 0 errors.`
- Jolt (`jolt -Srepro -M:jolt:test -n yang.html-test`): `Ran 12 tests. 467 assertions passed, 0 failures, 0 errors.`
- `git diff --check`: exit `0`
- Changes remain strictly within [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc), [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc), and [subsystems.edn](file:///Users/sto/workspace/datomworld-yang-html-1/src/dev/subsystems.edn).
