Fixed — **`test/dao/engine_test.cljc:81`** in `f32-values->readback-b64`:

```clojure
;; before
      (mapcat (fn [v] ...) values)
;; after
      (vec (mapcat (fn [v] ...) values))
```

**Cause:** `mapcat` returns a lazy seq; `bytes/from-vector` checks `(vector? xs)` and refuses anything else with `:unsupported-value`. Wrapping in `vec` materializes a real vector (inner form re-indented to match; one opening `(vec` and one closing `)` added, balance preserved).

No commits/merges/pushes made. This gate was not executed here — please re-run:
```
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
```
With the prior 23/24 passing and this being the only error, the suite should now be 24/24 — but that's your gate's call, not mine. Send any remaining failures and I'll fix from the output.
