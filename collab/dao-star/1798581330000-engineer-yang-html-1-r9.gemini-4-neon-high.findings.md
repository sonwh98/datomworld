Completed-GMT: 2026-12-29 21:59:16 GMT
Completed-Local: 2026-12-30 04:59:16 +07
Coding-Agent: agy
Session-ID: pending

Completed the R9 fix replacing `VerifiedExtentToken` / `verified-extent-seal` with a constructorless `reify` on a private protocol:

### Summary of Changes
1. **Constructorless private-protocol `reify` token in [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L921-L958):**
   - Removed `VerifiedExtentToken` `deftype` and `verified-extent-seal` completely (no public constructor, no readable seal field).
   - Defined `(defprotocol ^:private IVerifiedExtent (-verified-extent-snapshot [this]))` and instantiated it exclusively via `reify` inside `make-verified-token`.
   - On JVM (`:clj`), additionally bound `(def ^:private verified-token-class (class (make-verified-token nil 0 0.0)))` so `verified-extent-match?` checks `(identical? (class tok) verified-token-class)` before `(satisfies? IVerifiedExtent tok)` and `(-verified-extent-snapshot tok)` — closing even JVM public-interface `reify` / `extend-type` forgery without invoking any caller code.
   - Kept `O(1)` verification bound to the exact `(tree, count, total)` triple via `(identical? (:tree idx) (:tree snap))`, `(= (:count idx) (:count snap))`, and `(sums-match? (:total idx) (:total snap))`.
2. **Real-token transfer, non-associativity, and zero-invocation regression tests in [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc#L605-L678):**
   - Obtained a real token from `(html/build-extent-index [20 20 20 20 20])` and asserted `(not (associative? real-tok))` and that `(assoc real-tok :tree bad-tree)` throws.
   - Verified copying that real token onto a malformed `:tree`, tampered `:count`, or tampered `:total` returns `nil` from `html/admit-extent-index`, emits `:yang.html/invalid-extent-index`, and falls back cleanly without throwing `NullPointerException`.
   - Verified caller-supplied hostile functions (and on JVM, a caller-forged `reify yang.html.IVerifiedExtent`) are rejected and never executed (`@fn-invocations == 0`).

### Verification
- JVM (`clojure -M:test -n yang.html-test`): `Ran 12 tests containing 452 assertions. 0 failures, 0 errors.`
- Jolt (`jolt -Srepro -M:jolt:test -n yang.html-test`): `Ran 12 tests. 449 assertions passed, 0 failures, 0 errors.`
- `git diff --check`: exit `0`
- `grep -n "VerifiedExtentToken\|verified-extent-seal" src/cljc/yang/html.cljc test/yang/html_test.cljc`: no matches
- Changes remain strictly within [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc), [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc), and [subsystems.edn](file:///Users/sto/workspace/datomworld-yang-html-1/src/dev/subsystems.edn).
