`clojure -M:test` failed with 1-word typo at `test/datomworld/demo/earth_moon_host_test.cljc:1520:43`:
`Unable to resolve symbol: interpret! in this context`
Because `interpret! (fn [h {:keys [op metrics]}] ...)` references `interpret!` inside its own `fn` body! Change `(fn [h ...` to `(fn interpret! [h ...` (named `fn` self-reference) at line 1513. Do NOT commit/merge/push. Report the 1-line change.
