`clojure -M:test -n dao.engine-test` passed **23/24 tests, 498 assertions, 0 failures**! Only 1 tiny error at `test/dao/engine_test.cljc:81` in `f32-values->readback-b64`:
`dao.host refused: from-vector unsupported-value (not a vector)`
Wrap the sequence passed to `bytes/from-vector` in `vec` (e.g. `(bytes/from-vector (vec ...))`). Do NOT commit/merge/push. Report the 1-line fix.
