# Pipe test ClojureDart compatibility

`evaluate` accepts per-call `:boot-fn` and `:step-fn` hooks, defaulting to the original functions. The topology and failed-boot tests use the boot hook; the interruption test uses the step hook. The existing JVM-only named-var resolution test uses a dynamic binding. No process-global override is introduced.

Verification:
- Shiva `clojure -M:clojuredart:cljd compile dao.stream.pipe-test`: rc 0 with Flutter 3.41 on PATH. An initial attempt returned rc 1 because Flutter was absent from PATH.
- Shiva `bb src/dev/cljd_agg.clj --only dao.stream.pipe-test`: rc 0 twice, fresh compile each time, 23 tests passed each. The subsequent edit only changes a pre-existing JVM-only reader branch.
- JVM `clojure -M:test -n dao.stream.pipe-test`: rc 0, 26 tests, 198 assertions, 0 failures/errors.
- JVM `clojure -M:test -n dao.stream.flow-test`: rc 0, 27 tests, 211 assertions, 0 failures/errors.
- `clojure -M:kondo --lint src/cljc/dao/stream/flow.cljc test/dao/stream/pipe_test.cljc`: rc 0, no warnings.
