# QA findings: PHP catalog revisions golden

- Base: fetched origin/master `7374436d8f1acd2efafea779076ea94cd99236fd`; fresh worktree `/tmp/yangbase-catalog-golden-fix`; `bb gen:antlr` rc 0.
- Before: master evidence supplied in dispatch: namespace run, 29 tests, 681 assertions, 1 failure, 0 errors (rc not recorded). Fresh worktree focused reproduction: `clojure -M:test -n yang.clojure-float-kind-test -v yang.clojure-float-kind-test/gate7-repaired-manifest-revisions-and-capabilities`, rc 1, 1 test, 11 assertions, 1 failure, 0 errors; PHP expected `["antlr-p8"]`, actual `["clojure-core-v1" "php-v1"]`.
- Changed only the PHP revision row in `test/yang/clojure_float_kind_test.cljc` to `["clojure-core-v1" "php-v1"]`, with P4-b / `464ee737` provenance. P4-b replaces the old PHP registration with two descriptor registrations.
- Audited gate7: Python revision row already matches; Clojure c1-3 selection and host capability assertions pass. No TypeScript revision row is present in this gate. P4-b's catalog diff does not change these Clojure/Python rows; no further golden changes justified.
- After: two independent fresh JVM invocations of `clojure -M:test -n yang.clojure-float-kind-test`, each rc 0, 29 tests, 681 assertions, 0 failures, 0 errors. `clj -M:kondo --lint test/yang/clojure_float_kind_test.cljc` rc 0, 0 errors, 0 warnings. `git diff --check` rc 0.
- Branch `fix/yangbase-catalog-golden` pushed; head `af9ac4f1439041f68fbe7f5b4e41a9452d35cd83`. No merge performed. This findings artifact is outside the code commit to preserve the requested single-file change.
