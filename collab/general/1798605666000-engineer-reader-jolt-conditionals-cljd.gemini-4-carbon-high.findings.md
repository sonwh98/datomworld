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

## Decision and clean re-derivation (2026-12-30)

The user authorized asserting the documented Dart refusal and asked for a clean compiler re-derivation. Baseline code was master `a68039cf3655cbb1e7426d6c02dca9cf1b49a681`, before edits. A fresh baseline `bb src/dev/cljd_agg.clj --only yang.clojure.reader-jolt-conditionals-test` returned 1 with the same two reader-refusal failures. The prior application-tree observation was not evidence of a quoted-form defect: `(yang/compile '[[a b c] {:k 1}])` passes the evaluated vector to the frontend; its symbols are expressions, so both JVM and Dart produce the same constructor application tree. To supply a quoted *guest form*, `(yang/compile (list 'quote value))` is required. Vector, map, and nested vector/map values all compile to `{:type :literal :value value}` on Dart and JVM. No compiler fix or documented Dart compiler limitation was found.

The test now asserts the exact reader refusal data on Dart, retaining JVM/Node assertions, and checks quoted collections and the direct vector's constructor tree on all three hosts. Dart's thrown ex-info is caught as `Object`; an initial `Exception` catch did not catch it.

Verification (target namespace):

- Dart baseline: rc=1, two reader-refusal failures; `/tmp/rjolt-baseline.log`.
- Initial revised Dart run: rc=1; quoted collections passed, but both refusal tests exposed the incorrect catch type; `/tmp/rjolt-after1.log`.
- Dart corrected run 1: rc=0, 4 tests pass; `/tmp/rjolt-final1.log`.
- JVM `clojure -M:test -n yang.clojure.reader-jolt-conditionals-test`: rc=0, 4 tests, 14 assertions, 0 failures/errors; `/tmp/rjolt-jvm-final.log`.
- Targeted kondo: rc=0, 0 errors/warnings; `/tmp/rjolt-kondo.log`.
- Node targeted bundle compile with `:autorun false` and namespace regex: rc=0. First Node execution rc=1, missing npm dependencies; `bb deps:npm` rc=0; rerun rc=0, 4 tests, 14 assertions, 0 failures/errors. Initial untargeted compile was interrupted (rc=130) before completion to avoid running the full suite.
- Dart corrected fresh compile/run 2: rc=0, 4 tests pass; `/tmp/rjolt-final2.log`. Both Dart runs were before a whitespace-only cljstyle formatting pass.
- `cljstyle check` after formatting: rc=0. No merge performed.
