# Earth/Moon Flow DSL R7 continuation

Branch `feat/earth-moon-flow-dsl` at `f9a2075de`. The inherited three-file diff includes the earlier Flow integration and VM admission changes. This continuation edits the host and its tests. The VM file needed no further changes.

## Diagnosis and fixes

- The partial R7 preflight exposed a defect in the R6 rollback fixture. Its fake ring refused the newest cursor, so admission threw `:stream-not-live` before Flow could report `::flow/acquisition-failed`. The fixture now supports both anchors and still fails at acquisition. The original rollback assertion and predecessor render check remain.
- **P1 surface handoff.** The VM reads the old pending assets when processing the surface fact. The host now publishes that fact followed by the old-epoch supersessions under one ownership claim. It releases the claim before delivering the per-fact snapshots in order. An observer can see an intermediate snapshot while lifting the fully settled VM. Transfer stops subsequent sender notifications and pumping. The three CBOR handoff cases start with outstanding reads 2 and 3, check replacement IDs 4 and 5 and their assets, and require one receiver presentation with no pending requests.
- **P1 dispatch admission.** After the egress read, the sender retries a compare-and-set on the same state as retirement. A retired sender cannot claim depth, advance the shared cursor or call the interpreter. Successful claims unwind in finally after synchronous settlement. The JVM barrier holds the real open read until the receiver attaches, then verifies that only the receiver handles ID 1.
- **P2 ended owners.** The newest cursor checks for released handles. A read there detects end-of-stream on closed owners without writing a probe. Tests cover closed facts and requests owners, both borrowed and substituted, check unchanged tails and retirement state, and exercise the live sender after substitution.

## Verification

- Seven JVM namespaces (host, session, VM, JVM, Mac, input, scene) passed. Ran 81 tests containing 5150 assertions. 0 failures, 0 errors.
- clj-kondo on the three requested files reported 0 errors, 0 warnings. cljstyle check exited 0.
- `git diff --check` and `git diff --exit-code f9a2075de -- native/jolt-wgpu/` both exited 0.
- ClojureDart compiled `datomworld.demo.earth-moon-host-test` successfully (exit 0), with dynamic warnings in dependencies. Flutter ran the generated host test file with `--no-pub` and reported `+20: All tests passed!`. The three new migration tests are JVM-only. No bare CLJ-first reader conditionals remain in the three files. Restored the initially clean Flutter-generated plugin metadata after compilation.
- No Node or full Dart suite rerun. No commit, merge, push or native changes.
