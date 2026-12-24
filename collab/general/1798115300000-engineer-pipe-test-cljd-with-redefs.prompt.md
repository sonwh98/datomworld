Created-GMT: 2026-12-24 12:1x GMT
Created-Local: 2026-12-24 19:1x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (dart-lane red; compile-blocking)
Task-ID: 1798115300000-engineer-pipe-test-cljd-with-redefs

# Task: dao.stream.pipe-test uses with-redefs — ClojureDart cannot compile it (dart nightly lane red at master 3b2ea432)

Role: Implementation Engineer

## Measured failure (shiva nightly 20261224-0137, dart lane)

`compile-all rc=1 secs=147` — the whole cljd test bundle dies:

> compiling namespace dao.stream.pipe-test
> === Unknown symbol: with-redefs at line: 341, column: 5, file:
> dao/stream/pipe_test.cljc ===

Full log: shiva
`~/ci/datomworld-nightly-dart/target-ci/dart-shards-20261224-0138/compile.log`.
Introduced by the flow merge f49266575 (`dao.stream.flow` A11 routing — the
JVM leg is green: stage-test 126 asserts 0F, wgpu-test 28 asserts 0F; only
the cljd compile is broken).

Four `with-redefs` sites in `test/dao/stream/pipe_test.cljc`:
- line 341: `flow/boot!` spy (capture the IR topology passed to boot)
- line 419: another `flow/boot!` spy variant
- line 438: `captured-stage` (a def used as a function value)
- line 575: `flow/step!` spy (wrap the runtime stepper)

## Mission

Replace every `with-redefs` in `test/dao/stream/pipe_test.cljc` with a
ClojureDart-compatible pattern, keeping the same coverage (do NOT delete or
#_ the assertions, and do NOT gate the tests off on cljd with a reader
conditional that silently drops them):

- Preferred: injectability. If the production code (`dao.stream.flow` /
  related) can accept the hook as a parameter or option with the current
  callsites as defaults (e.g. an opts map already flows — check), refactor
  the test through that seam. Production behavior must be byte-identical;
  any production edit must keep the JVM suites green.
- Acceptable fallback: a small test-local macro in the test file (or a
  shared test helper) that implements redefinition for the values these
  tests need — e.g. the spied functions are called through a level of
  indirection (an atom holding the current fn) ONLY in test code, or the
  production fn reads an injectable override atom that defaults to the real
  implementation. Keep it minimal and local; no new production API surface
  beyond what the seam requires.
- Note ClojureDart facts: no `with-redefs` (the symbol itself is unknown),
  and `alter-var-root`/var indirection support is limited — verify whatever
  you choose by compiling under cljd, not by assumption.

## Verification (scoped only)

- cljd compile of the affected namespaces on shiva:
  `cd ~/ci/datomworld-nightly-dart` (it is already at 3b2ea432), then
  `clojure -M:clojuredart:cljd compile dao.stream.pipe-test` (plus any other
  namespaces you touched) — rc=0, no "Unknown symbol".
- The compiled pipe-test bundle actually runs green:
  `bb src/dev/cljd_agg.clj --only dao.stream.pipe-test` (or the current
  aggregate entry) — 0 failures twice across fresh compiles.
- JVM side: `clojure -M:test -n dao.stream.pipe-test` 0F (the same tests
  keep covering the JVM), and the touched production namespaces' suites 0F.
- kondo clean on edited files.

## Deliverables

Branch `fix/pipe-test-cljd-redefs`, push. Findings
`collab/general/1798115300000-engineer-pipe-test-cljd-with-redefs.codex-gpt-6.1-terra.findings.md`
(the chosen pattern per site, every rc, cljd + JVM evidence). Never merge to
master yourself — the master-green seat countersigns and lands, then reruns
the shiva dart lane to get the green receipt.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
