# Floatkind one-shot deletion: QA findings

- Host: shiva. Base `origin/master`: `ea13314c46c2bcd60819ea7388cd30637baa69da`.
- Verified code head: `eac00189756da30a75cd95b6efc51dd8e56ed39b` (the subsequent findings-only commit does not change tested code).
- Deleted `test/yang/floatkind_legacy_capture_test.cljc`; its docstring calls for deletion after pre-fix capture.

## Fixture custody

Both files are tracked on the base and unchanged by this branch:

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `test/resources/yang/clojure/float-kind-legacy-jvm-float.cbor` | 1415 | `71dc93298c26773dc8383f5d12e03d732840052692a272c16c4aaf4ec90783ec` |
| `test/resources/yang/clojure/float-kind-legacy-node-integer.cbor` | 1390 | `ffb9db68eb953ccadd681b916a8df6d262206baa055d6f91eda461d179174ef2` |

`yang.clojure-float-kind-test/gate6-legacy-custody-and-cross-host-artifacts` checks file bytes against embedded copies and executes their decoded rows without recompilation. Command before and after deletion: `clojure -M:test -n yang.clojure-float-kind-test -v yang.clojure-float-kind-test/gate6-legacy-custody-and-cross-host-artifacts`.

- Initial baseline attempt before generating prerequisites: rc=1, `ClassNotFoundException: yang.php.antlr.gen.PhpLexer`; no test ran.
- `bb gen:antlr`: rc=0, cache miss and generation completed.
- Baseline after generation: rc=0, `Ran 1 tests containing 20 assertions. 0 failures, 0 errors.`
- After deletion: rc=0, `Ran 1 tests containing 20 assertions. 0 failures, 0 errors.`

## Scoped verification

- Dart compile: rc=0; runner discovery `cljd-agg/test-namespaces` selected 292 namespaces, then `cljd-agg/compile-tests` invoked `clojure -M:clojuredart:cljd compile` for all of them. Output ended `Compilation succeeded - Easy peasy!`; dynamic type warnings occurred. No Dart tests were run. Full local log: `/tmp/fk-delete-cljd-compile.log`.
- `clojure -M:kondo --lint test/yang/clojure_float_kind_test.cljc`: rc=0, `errors: 0, warnings: 0`.
- Planner `affected/scan-index`, counting distinct `:ns` of `:test?` entries: 388 before, 387 after; capture namespace present before and absent after. The current master differs from the prompt's 367-to-366 snapshot.
- `rg -n -l 'floatkind-legacy-capture|floatkind_legacy_capture' src test bb.edn deps.edn shadow-cljs.edn`: rc=1 (no operational references). Historical collaboration logs retain references to the capture work.
- `git diff --check origin/master`: rc=0.
