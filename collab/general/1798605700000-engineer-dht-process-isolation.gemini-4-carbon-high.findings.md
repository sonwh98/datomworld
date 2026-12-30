# DHT process test isolation findings

Base: `a68039cf3655cbb1e7426d6c02dca9cf1b49a681` (origin/master). The fresh baseline clone at `/tmp/dht-isolation-baseline` uses that commit, with generated ANTLR build artifacts and the Node REPL build linked from the working checkout.

The failed 20261229-1831 nightly job overlapped, among others, `yang.python.antlr.safepoint-test`, `yang.python.antlr.int-conv-test`, `yang.python.antlr.e2e-test`, `yang.php.antlr.generators-test`, `yin.vm.ucf.stage-e-process-test`, and `yin.vm.semantic.safepoint-harness-test`. Its failing comprehension child reached `yin>` but did not print the evaluation result before the deadline. The earlier nightly also reported the control timing out. This is consistent with CPU/startup contention, but does not prove that contention alone caused the failures.

The DHT processes bind port 0 and use UUID-scoped directories. The prompt regression instead used fixed directory arguments and a 90-second deadline for a whole cold JVM startup, Python frontend evaluation, and exit. `spawn!` passes `--no-state`, and `yin.repl.main/startup` does not load or save node state in that mode, so the fixed directory arguments are not demonstrated to be the shared resource. The bounded wall-clock budget under shared CPU is the identified contention-sensitive resource, not a proven port or state collision.

The regression now gives each child a unique directory and allows the existing startup plus exchange budgets (300 seconds) for process completion. It still checks process exit and the evaluated output, and forcibly reaps a timed-out child. Failure messages include the captured transcript.

## Reproduction and verification

| Arrangement | DHT process | PHP generators | dao.space.dht |
| --- | --- | --- | --- |
| Fresh origin/master clone, concurrent (also overlapped an exploratory run in the authoring checkout) | rc 0, 143 assertions, 0 failures | rc 0, 86 assertions, 0 failures | rc 0, 36,764 assertions, 0 failures |

The requested red did not reproduce under this arrangement. The exploratory authoring-checkout run also returned rc 0 for all three jobs, but the source was edited immediately after launch, so it is not a reliable pre-change baseline. Both jobs in each arrangement used the same generated artifacts; test data directories were separate between clones.

`clojure -M:kondo --lint test/yin/repl/dht_process_test.clj`: rc 0, 0 errors, 0 warnings.
