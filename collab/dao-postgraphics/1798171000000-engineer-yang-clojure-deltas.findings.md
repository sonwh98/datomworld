# yang.clojure delta chain

Work started on `feat/yang-clojure-deltas` at `1f74d8f98`, one commit after the supplied `cdb938a42`. That intervening commit changes a collaboration brief only. No branch reset or merge was needed.

## 1. Set intersection · 66909a91

The outcome library now resolves `clojure.set/intersection` and `intersection` through the existing core facade. A pairwise fold filters the smaller set with membership checks, preserving false and nil elements. Unary calls return their argument, zero arguments raise an arity error, and a nil first set yields nil. Tests also distinguish an empty first set followed by nil.

`clojure -M:test -n yang.clojure-test`

    Ran 106 tests containing 1000 assertions.
    0 failures, 0 errors.

## 2. Destructuring · bdd056aa

The checked-out compiler rejected all map patterns. The earlier Gap 2 implementation was still in a sibling worktree. Sequential patterns already handled `&`, including exhausted tails. Added map lowering for `:keys`, qualified keys, explicit nested bindings, `:or` and `:as`. Tests exercise let, function parameters and loop, including rest within a map and a map within a sequential binding. Defaults use three-argument lookup so present nil and false survive. Replaced four obsolete blanket map rejections with malformed-pattern checks. Top-level variadic function signatures remain a separate Gap 3 feature.

`clojure -M:test -n yang.clojure-test`

    Ran 107 tests containing 1007 assertions.
    0 failures, 0 errors.

## 3. Reader conditionals · 8e998d30

Incorporated the earlier uncommitted Gap 1 reader and frontend changes from `dw-bootstrap-gap1`. Added focused tests and updated obsolete refusal expectations. Jolt selects the first active feature in source order with both `:jolt` and `:clj` active. An explicit feature collection replaces host features. The reader supports splicing, omission and nested selection. It reads all branches before selection and only supports `:read-cond :allow`. The shell's forms-only contract is unchanged.

Used worktree-local copies of the Gap 1 Jolt checkout and native crypto and file wrappers. Bootstrap verified the pinned SHA and seven submodules. Generated JVM parser dependencies with `clojure -M:antlr-gen --target java` after the initial missing-class failure.

`clojure -M:test -n yang.clojure.reader-jolt-conditionals-test -n yang.clojure-float-kind-test`

    Ran 31 tests containing 691 assertions.
    0 failures, 0 errors.

```sh
. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yang.clojure.reader-jolt-conditionals-test
```

    SUMMARY {:namespaces 1, :load-failures 0, :tests 2, :assertions 10, :pass 10, :fail 0, :error 0}

## 4. Single-protocol reify

A top-level `defprotocol` generates guest dispatch functions. Each `reify` creates a map of protocol-qualified method closures. Tests use two factory-created instances without defrecord and exercise first-class dispatch, receiver calls and a captured guest function after its factory returns. The bundled test compares the AST walker and semantic evaluator. Invalid implementations fail during compilation.

Scope is one locally declared protocol per instance and one fixed arity per method. Protocols are compile-time declarations. Method tables are ordinary guest data. This subset does not provide nominal instance checks, host interfaces or cross-unit protocol resolution.

`clojure -M:test -v yang.clojure-test/reify-protocol-dispatch`

    Ran 1 tests containing 8 assertions.
    0 failures, 0 errors.

Final combined JVM gate

`clojure -M:test -n yang.clojure-test -n yang.clojure-callsite-test -n yang.clojure.reader-jolt-conditionals-test -n yang.clojure-float-kind-test`

    Ran 185 tests containing 2309 assertions.
    0 failures, 0 errors.

The Jolt command above also passed again with delta 4 in place, 2 tests and 10 assertions. Node and Dart were not run.
