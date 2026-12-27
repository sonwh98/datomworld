# R14 continuation — Round 8 engine readiness

Branch `feat/p4-r7-engine-readiness` remains at `f9a2075de`. No commit, merge or push. I edited `src/cljc/dao/engine.cljc` and `test/dao/engine_test.cljc`. The third tracked diff against baseline, `src/cljc/yang/postgraphics/wgpu/compute.cljc`, is the inherited scheduler change. Its SHA-256 still matches the R13 prefix and suffix (`64d386ce…0d9f3`).

## Diagnosis and fixes

R13 reported 34 tests and 1,153 assertions passing. I reproduced the partial R14 result of 37 tests containing 1,200 assertions, 34 failures and 4 errors. All four exceptions came from associating a registration into a set. Some tests stopped before reaching their remaining assertions.

- **P1, reader retirement.** Completed the token migration across publication, checkpoint reconstruction and epoch fencing. Published entries map tokens to reader IDs. Custody holds a set of tokens. The checked stage counter survives recovery. Callers must pass the returned `:registration` to `(retire-submitted-reader state registration)`. Unknown, duplicate and fenced tokens return `:unknown-registration` without changing state. Tests exercise same-epoch duplicates, late completion after recovery, two-buffer backpressure and reuse after genuine retirement.
- **P2, leases.** Identical replay preserves the immutable lease set without repinning a new physical buffer. A different canonical digest (including generation and f32 bits) on a leased key rejects the step with `:revision-in-use`. Tests exercise checkpoint pruning before and after release, changed values, and a visual generation change with identical inputs.
- **P2, stale restore.** A correlated WGPU refusal with `:stale` in either reason key quarantines the write target with `:stale-revision`, clears pending work and halts until epoch recovery. Both negative compute flags still leave the read revision unresolved. Tests forward the mock refusal for reported [7 0] versus physical [2 0], check a foreign request and a retryable validation refusal, and resume after recovery and replay.
- **P3, explicit nil.** Only an omitted `:restored-revision` selects the default. Explicit nil, zero and malformed revisions return `:invalid-restored-revision` with restore pending and state unchanged.

Corrected three partial test assumptions. The active read buffer must rotate before becoming reusable. Verifying tick 2 promotes the checkpoint to 2, so the leased tick 1 replay case keeps checkpoint 0. Recovery from checkpoint 0 must replay tick 1 before retrying tick 2.

## Final verification

| Command | Result |
| --- | --- |
| `clojure -M:test -n dao.engine-test` | `Ran 37 tests containing 1280 assertions.` `0 failures, 0 errors.` Exit 0 |
| `clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc` | `linting took 2301ms, errors: 0, warnings: 0` Exit 0 |
| `mise exec -- cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc` | Exit 0, no formatting differences |
| `git diff --check` | Exit 0 |
| `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | Exit 0, empty diff |

Mise warned that the sandbox prevented cache writes for android-sdk and chezscheme. Cljstyle completed successfully. Verification covered the JVM suite and mock WGPU boundary. I did not run Node, Dart, Jolt or physical GPU tests in this continuation.
