# Review: `dao.stream.flow` v1 (branch `feat/dao-stream-flow`, base `cb3e42ae`)

Source stdout log: `collab/dao-stream/1796708512000-reviewer-dao-stream-flow.glm-5.4.stdout.log`
Reviewer: `glm` / `glm-5.4` (session-id `44ffbf1d-2ecb-45db-8312-585d08dec481`, `--permission-mode bypassPermissions --disallowedTools "Edit,Write"`)
Reviewed at: `2026-12-08 16:31 +07` (`2026-12-08 09:31 UTC`)

## Summary & Verdict: `NOT READY`

All four host lanes and every gate are green, but the Jolt lane is green only because the test pins a contract break, and three runtime bugs sit in paths the 53-assertion suite never touches. The three files under review were not modified (SHA-256 `9d1c2e5d…`, `7ea64edb…`, `7fc3f074…`); every finding marked "probe" was reproduced on the JVM through temporary harnesses under `target/`.

## P1 — Blocking

**P1-1. The mandatory `(-> …)` pipeline can never normalize from EDN on Jolt, and the conformance test asserts that failure as expected.**
- **Code:** `inert!` rejects any collection with metadata (`flow.cljc:22-23`) and runs first in `normalize*` (`flow.cljc:402`); `lower-pipeline` requires a list (`flow.cljc:167-169`), so no vector form exists.
- **Test:** `flow_test.cljc:118-120` asserts `::flow/metadata` at `[:interpreters 0]` under `#?(:jolt …)`, while every other host asserts `::flow/ok`.
- **Spec:** `dao.stream.flow.md:13-14` (pipeline is an inert list), `:136` (reject non-nil metadata), `:361-364` (CLJ, CLJS, CLJD and Jolt share "the same literal reader contract, inert options, port order and outcome data"). `dao.stream.literal.md:196-199` tells Jolt users to "use vectors", which this grammar forbids.
- **Probe (Jolt `25c3a8b7`):** `(meta (first (:interpreters doc)))` is `{:line 1, :column 246}`; maps, vectors and sets carry none. `normalize` returns `:invalid-surface` with `:errors [{:code :dao.stream.flow/metadata, :path [:interpreters 0]}]`. The same document is `::ok` once metadata is stripped or the list is built programmatically.
- **Assessment:** the code follows the spec literally on three hosts; the spec contradicts itself on Jolt and the test pins the result. Landing as-is merges a "green" lane with a broken path and no spec record. This needs an owner ruling before merge:
  - fix the Jolt reader pin (`jolt-toolchain.edn:9`), or
  - exempt reader line/column metadata on the pipeline list, which means amending `flow.md:136`, or
  - record a Jolt caveat in `dao.stream.flow.md` and cite it from the test.

## P2 — Important

**P2-1. Quiescent-cycle settlement can end a live member before it sees an upstream producer's partial disposition, leaving a false `:complete` record.**
- **Code:** `settle-components` (`flow.cljc:1017-1031`) only checks that producers are terminal and that port status is `:blocked` or `:ended`. It never requires the partial disposition to have reached the port. `step!` runs it before the budgeted `control-pass` (`flow.cljc:996`, default 16 at `:446`).
- **Spec:** `flow.md:270-281` ("settling streams, preserving faults and warnings"); `:251` (`:producer-fault` defaults to fault-downstream).
- **Probe (19 streams, default budgets):** after step 2 the reader is `:ended` with no fault, `:app/s` is `:partial :producer-fault`, and the reader's output `:app/loop` is `:complete` with 0 faults. With 3 streams the same topology is correct: the reader faults `::partial-upstream` and its output is `:partial :producer-fault`.
- **Trigger:** any feedback cycle where a producer faults, in a runtime with more than 16 streams or a reduced `:max-control-events-per-tick`.
- **Not reproduced, from reading only:** under a read budget smaller than a stage's port count, a host append to a stream that is both ingress and cycle-internal, made just before its settlement signal, looks stale-`:blocked` too.

**P2-2. An attached stream written and read inside the topology can never prove tail coverage; its reader faults `::drain-exhausted`.**
- **Code:** `terminal-record` takes `:tail-cursor` for `:attach` streams only from the settlement signal (`flow.cljc:959-963`). No signal exists when the writer is in-topology (`validate-host!` at `flow.cljc:569-573` does not require one), and the topology validates this shape (`flow.cljc:299-304`). The port then polls blocked 64 times and faults (`flow.cljc:815-818`).
- **Spec:** `flow.md:251` (disposition and tail coverage both required), `:334-339` (owner publishes a minted newest tail cursor when it cannot close).
- **Probe:** ring buffer attach, producer writes `[:a :b]`, consumer reads both. After 70 steps the consumer is `:faulted :producer-fault {::outcome ::drain-exhausted}`. The lifecycle record is `{:disposition :complete :closable? true :tail-cursor nil :faults []}`, and the consumer's output is `:partial :producer-fault`.

**P2-3. Every `:dao.stream/full` is treated as retryable, so a permanently full transport wedges the stage and `close!` never settles.**
- **Code:** `append-class` (`flow.cljc:743`); the stage stays pending and busy (`flow.cljc:883`); `close!` never marks a pending stage `:interrupted` (`flow.cljc:1119`) so it stays `::pending` (`flow.cljc:1131-1136`). The read path is stricter and requires `:dao.stream/retry? true` (`flow.cljc:835-836`).
- **Spec:** `dao.stream.md:600` (whether `full` is transient is the transport's declared nature), `:117-124` (retry only with `:dao.stream/retry? true`); `flow.md:196-199` (terminal failure records the prefix and marks output partial).
- **Probe:** permanent `:full` leaves the stage `:active` with `:pending {:accepted 0}` after 5 steps, and three `close!` calls each answer `::pending`. `:refused`, `:invalid-value` and `:closed` all fault and `close!` answers `::ok`.
- **Test:** `flow_test.cljc:271-273, 295` encodes `:full` as the transient case.

**P2-4. Critical spec rules with no test.**
- Reverse-order boot unwind (`flow.cljc:599-604`, `:687-690`) and reattachment with exhaustion and identity mismatch (`flow.cljc:766-785`), the two you named. Probes confirm both behave to spec: unwind closes `c2` then `c1`; exhaustion faults at 16 attempts.
- Halt semantics (`flow.cljc:161-162` is spec; `:709`, `:869`): no assertion for `::flow/halt` true, false or invalid.
- Control-map validation beyond the unknown-port arm (`flow.cljc:698-707`): unknown keys, non-vector emit, halt values, state without `:reducer`, reducer without state.
- `:on-partial-upstream` defaults and options, `:upstream-warning` propagation, the `:evicted` reason (`flow.cljc:749-763`, `:953-957`).
- Fan-in orders and the three budgets (`flow.cljc:844-849`, `:857`): probes confirm round-robin alternates and declaration-order honours the quantum.
- Reader transitions (`flow.cljc:824-841`): `:read-stalled`, terminal read fault, `::tail-mismatch`, `::missing-settlement`, invalid settlement.
- `validate-host!` arms (`flow.cljc:528-577`): invalid transport, missing backend, `::lifecycle-alias`, `:finite` restrictions, `::feedback-not-immediately-readable`, `::invalid-handle`.
- Live Var and function metadata precedence (`flow.cljc:142-147`): JVM-only feature, zero assertions; a probe confirms Var metadata wins.
- `close!` Settle (`:interrupted`) and Release for attachments and open journals, beyond the one finite-journal test.

## P3 — Polish

- **Reserved namespace, keyword references.** `#dao/stream :dao.stream.flow/anon-0` binds to a generated stream and normalizes `::ok`; the same reference as a map is rejected (`flow.cljc:91-92`). Stream keys, stage ids and `:fn` symbols are rejected (`:149-153`, `:409`). Spec: `flow.md:63`.
- **Reserved namespace, direct IR.** `validate-ir` accepts `:fn 'dao.stream.flow.local/pipe-0-hop-0'` and reserved stream and interpreter ids (`flow.cljc:319-358`); probe answers `::ok`. Spec: `flow.md:127-130`.
- **Error shape.** For `:streams {:app/x #dao/stream :app/y}`, the error entry is `{:dao.stream.literal/error … :dao.stream.literal/path []}` with no `:code` (`flow.cljc:409`, `:432`). Spec table: `flow.md:348`.
- **Fault diagnostics.**
  - A non-map control result faults as `::expected-map`, not `::invalid-control` (`flow.cljc:700`).
  - A malformed `:ok` read records `::outcome :dao.stream/ok` (`flow.cljc:838-840`).
  - A throwing callable's `ex-data :code` is copied into `::outcome` (`flow.cljc:722`); `(ex-info "x" {:code :dao.stream/ok})` records a fault with outcome `:dao.stream/ok`.
- **Port status.** It is not set to `:faulted` on every fault path (`flow.cljc:803`, `:818`, `:826-832`); after reattach exhaustion the port still reads `:reattaching`. Spec: `flow.md:407-408`, `:251`. The `::identity-mismatch` fault also lacks `:cursor` (`flow.cljc:782`).
- **Docs.** No namespace docstring (`flow.cljc:1`) and none on the six entry points (`:361`, `:435`, `:440`, `:637`, `:1037`, `:1102`). The deftypes leave `->BoundaryWriter` and `->BoundaryReader` public (`:468`, `:485`), so `ns-publics` reports 8 vars against the six in `flow.md:344`.
- **Unimplemented sentence.** "Resolve metadata only through the supplied binding table" (`flow.md:135`) has no counterpart; `normalize-live` is one-arity (`flow.cljc:440`).
- **Backend factory failure.** A non-ok factory outcome (for example `:locked`) is passed to `journal/open!` as a backend (`flow.cljc:595-600`) and surfaces as a generic `::acquisition-failed` (from reading).
- **Test nits.** `ticks` and `values` shadow `clojure.core/ticks` and `values` (`flow_test.cljc:56`, `:61`); the final `is` at `:300` only checks for no pending publication.

## Lanes Reproduced

| Lane | Command | Result |
| --- | --- | --- |
| CLJ | `clojure -M:test -n dao.stream.flow-test` | 10 tests, 53 assertions, 0 failures |
| CLJS | shadow `compile test` with `--config-merge` ns-regexp, then `node target/node-tests.js` | 74 files, 3 compiled, 0 warnings; 10 tests, 53 assertions, 0 failures |
| CLJD | offline pub shim, `clojure -M:clojuredart:cljd compile dao.stream.flow dao.stream.flow-test`, then `bb src/dev/cljd_agg.clj --only dao.stream.flow-test` | both namespaces compile; `+10: All tests passed!`; 53 assertions (probe copy: 53 PASS, 0 FAIL, 0 THROW) |
| Jolt | `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.flow-test` | 10 tests, 54 assertions, 0 fail, 0 error |
| Manifest | `bb test:jolt-j2-manifest` | 1 test, 16 assertions, 0 failures |
| Node discovery | `bb check:node-discovery` | OK, 335 source files |
| clj-kondo | `--lint` on the 3 files, binary 2026.08.04 and pinned `clojure -M:kondo` v2026.01.19 | 0 errors, 0 warnings on both |
| cljstyle | `cljstyle check` 0.17.642 on the 3 files | exit 0 |
| Extra | `yin.vm.store-write-audit-test`, `dao.jing.hash-registry-contract-test`, `dao.jing.cbor-conformance-test` | 32 tests, 7253 assertions, 0 failures |

## Cleanliness Proof

```
 M src/dev/jolt_j2_lane.clj
?? src/cljc/dao/stream/flow.cljc
?? test/dao/stream/flow_test.cljc
```
