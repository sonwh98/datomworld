# Reader conditional Dart failure: blocked by conflicting premise

Base: origin/master `a68039cf3655cbb1e7426d6c02dca9cf1b49a681`, fresh clone. No production or test changes made.

The two reported tests call `yang/read-forms`, not `yang/compile`. On Dart, `yang.clojure/read-forms` unconditionally throws `ex-info` with `{:yang.clojure/reader :unavailable-on-cljd}` before any form can be compiled. Its docstring explicitly documents forms-only operation on Dart, and the reader namespace is excluded from Dart's require list. The addendum's proposed change to literal form classification cannot affect these calls or make the unchanged tests pass. The observed error is not an assertion mismatch on a compiled literal. Supporting the existing assertions would require implementing the source reader on Dart and changing the documented capability, a materially different task from the mandated compiler fix; the addendum explicitly forbids the alternative of aligning tests to the current capability contract.

Commands and return codes:

- `git fetch origin master`: 0; master was newer than the report's `8a7214f1`.
- Fresh clone and branch creation: 0.
- `bb src/dev/cljd_agg.clj --only yang.clojure.reader-jolt-conditionals-test`: 1; both tests failed with the unconditional reader refusal. Full captured output at `/tmp/rjolt-before.log` in the execution environment.
- `clojure -M:test -n yang.clojure.reader-jolt-conditionals-test`: 0; 2 tests, 10 assertions, 0 failures, 0 errors.
- Dart green reruns, Node build/run and kondo: not run; no fix exists to verify.

Decision needed: authorize implementing the Dart source-reader capability, or allow the Dart tests to assert the documented refusal. No merge performed.
