# HTML router ClojureDart portability findings

The typed-target loop covers a keyword, string, vector and integer, not only a keyword. ClojureDart now checks the corresponding value predicate; other hosts retain the original exact `type` comparison. The existing equality assertion remains intact.

Scanned `test/yang/html` for `type`, `class`, `instance?`, `clojure.lang.*` and method interop. The only sibling match is the existing JVM-only `class`/`.getName` assertion, already reader-guarded; no further unknown symbols were found. Simplified that reader conditional without changing its JVM assertion. Removed an unused require and unused private fixture to make scoped kondo clean.

Verification:
- `clojure -M:clojuredart:cljd compile yang.html.router-test`: rc=0 (initial source); the final source also compiled successfully in each fresh aggregate run below.
- `bb src/dev/cljd_agg.clj --only yang.html.router-test`: initial attempt rc=1: generated Dart rejected calling a nullable predicate selected by `cond`. Changed to direct predicate checks.
- Same aggregate command, final source, fresh run 1: rc=0, 10 tests passed, 0 failures.
- Same aggregate command, final source, fresh run 2: rc=0, 10 tests passed, 0 failures.
- `clojure -M:test -n yang.html.router-test`: rc=0, 10 tests, 294 assertions, 0 failures, 0 errors.
- `clojure -M:kondo --lint test/yang/html`: initial rc=2, three existing warnings; final rc=0, 0 errors, 0 warnings.
- `git diff --check`: rc=0.
