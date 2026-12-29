Completed-GMT: 2026-12-29 21:53:49 GMT
Completed-Local: 2026-12-30 04:53:49 +07
Coding-Agent: agy
Session-ID: pending

Completed the R8 fix for `yang.html` extent-index admission:

### Summary of Changes
1. **Non-executable `VerifiedExtentToken` in [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L922-L950):**
   - Removed the executable `::verified-ref` closure (`make-verified-ref`, `verified-extent-response`) completely so admission never invokes caller-supplied data or leaks the private sentinel.
   - Kept `verified-extent-seal` `^:private` (with `:cljd` / `:jolt` / `:cljs` / `:clj` reader-conditional ordering) and defined an immutable, non-associative, non-executable `(deftype VerifiedExtentToken [seal tree cnt total])`.
   - Replaced `verified-extent-match?` with a pure `O(1)` type/identity check: `(instance? VerifiedExtentToken tok)`, `(identical? (.-seal vt) verified-extent-seal)`, `(some? (.-tree vt))`, `(identical? (:tree idx) (.-tree vt))`, `(= (:count idx) (.-cnt vt))`, and `(sums-match? (:total idx) (.-total vt))`.
   - Updated `build-extent-index`, `admit-extent-index`, and `update-extent-index` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L953-L1108)) to stamp `::verified-token`.
2. **Hostile caller-function & forged-token regression tests in [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc#L605-L645):**
   - Added a hostile counting/throwing function under both `:yang.html/verified-token` and `:yang.html/verified-ref`, plus a forged `(html/->VerifiedExtentToken :fake-seal bad-tree 5 100.0)` alongside tampered-copy and plain-map inputs.
   - Verified all four return `nil` from `html/admit-extent-index`, emit `:yang.html/invalid-extent-index`, fall back cleanly during `html/render`, and leave `@fn-invocations` at `0`.

### Verification
- `clojure -M:test -n yang.html-test`: `Ran 12 tests containing 440 assertions. 0 failures, 0 errors.`
- `git diff --check`: exit `0`
- `grep -n "verified-ref" src/cljc/yang/html.cljc`: no matches
- Modified/created code files remain strictly bounded to [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc), [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc), and [subsystems.edn](file:///Users/sto/workspace/datomworld-yang-html-1/src/dev/subsystems.edn).
