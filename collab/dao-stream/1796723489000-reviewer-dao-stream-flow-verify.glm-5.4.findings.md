# Verification Pass: Reconciled `dao.stream.flow` (`feat/dao-stream-flow`, base `cb3e42ae`)

Source stdout log: `collab/dao-stream/1796723489000-reviewer-dao-stream-flow-verify.glm-5.4.stdout.log`
Reviewer: `glm` / `glm-5.4` (session-id `6cea43b5-6fef-45cf-9dff-31a507583fb7`, `--permission-mode bypassPermissions --disallowedTools "Edit,Write"`)
Verified at: `2026-12-08 17:29 +07` (`2026-12-08 10:29 UTC`)

## Summary & Verdict: `NOT READY`

Every host lane (CLJ, CLJS/Node, CLJD/Dart, Jolt), manifest gate, discovery gate, whole-tree JVM audit gate, `clj-kondo`, and `cljstyle` is green, and `P1-1`, `P2-2`, `P2-3`, `P2-4`, plus nearly all prior P3 polish items are cleanly resolved.

However, **`P2-1` (`settle-components` in `src/cljc/dao/stream/flow.cljc:1029-1056`) is only partially resolved**: while the original single-stage external-input trigger (19 streams) now faults downstream as required, the same false-`:complete` quiescent-cycle settlement defect still reproduces on three topologies (all verified via JVM probes under default budgets):

1. **Intra-SCC edge whose producers are all already terminal under control-pass lag** (2-stage cycle `A <-> B`, `A` faults; reproduces at `:max-control-events-per-tick 1` on 5 streams and at default budget `16` on 35 streams): `B` is prematurely marked `:ended` and its egress `:app/o2` settles `:complete` with 0 faults instead of `:partial :producer-fault`.
2. **Faulted external producer or ingress settlement fault on a shared internal cycle stream** (2–3 streams, default budgets): `C` is marked `:ended` cleanly and its egress `:app/o` settles `:complete` with 0 faults while `:app/loop` settles `:partial :producer-fault`.
3. **Warning propagation across live cycle members during quiescent settlement** (4 streams, default budgets): in a 2-stage cycle `A <-> B` where `A` carries `:reason :upstream-warning`, quiescent settlement marks `B` `:ended` with no `:reason`, settling `:app/ab` as `:partial :upstream-warning` while `B`'s egress `:app/o2` settles `:complete`.

---

## Reconciled Status Table

| Prior ID | Item | Status | Evidence (`file:line`) |
| --- | --- | --- | --- |
| **P1-1** | Jolt EDN `(-> ...)` pipeline list metadata caveat | **RESOLVED** | `docs/design/dao.stream.flow.md:35-39`, `:367-370` match `docs/design/dao.stream.literal.md:196-199` and `jolt-toolchain.edn:9,28` (`45fe5194`, `v0.8.23`); cited at `test/dao/stream/flow_test.cljc:118-121`; all programmatic `(list '-> ...)` pipelines (`:29-31`) pass on Jolt. |
| **P2-1** | Quiescent-cycle settlement & `control-pass` ordering | **OPEN (partial)** | Original 19-stream external-input case is fixed (`src/cljc/dao/stream/flow.cljc:1050-1051`, `:1073-1084`; verified by 19-stream JVM probe and `test/dao/stream/flow_test.cljc:448-470`). **Still open** for internal SCC edges in `src/cljc/dao/stream/flow.cljc:1037-1054` — see **New / Remaining Items (P2-1a/b/c)** below. |
| **P2-2** | `:attach` stream written & read in-topology (`::drain-exhausted`) | **RESOLVED** | `terminal-record` (`src/cljc/dao/stream/flow.cljc:976-986`) detects `local-attachment?`, sets `::closable? false`, and mints `::tail-cursor` via `stream/cursor :dao.stream/newest`; `probe` (`:810-812`) finishes cleanly on tail coverage; verified by `test/dao/stream/flow_test.cljc:473-503` (owner handle remains open after `close!`). |
| **P2-3** | Permanent `:dao.stream/full` wedging stage & `close!` | **RESOLVED** | `append-class` (`src/cljc/dao/stream/flow.cljc:754-755`) requires `(true? (:dao.stream/retry? r))` for `:full`; permanent `:full` faults with `:accepted-prefix` (`:901-907`); `close!` interrupts retrying stages with `:reason :interrupted` preserving `:accepted-prefix` (`:1150-1166`); verified by `test/dao/stream/flow_test.cljc:384-445`. |
| **P2-4** | Missing conformance tests (unwind, reattach, halt, control grammar, partial policies, budgets/fan-in, reader transitions, `validate-host!`, Var metadata, `close!` teardown) | **RESOLVED** | 12 new `deftest`s added in `test/dao/stream/flow_test.cljc:353-746` covering all listed areas (22 tests / 182 assertions on JVM; 21 / 178 on CLJS & CLJD; 21 / 179 on Jolt). |
| **P3-1** | Reserved namespace keyword refs (`#dao/stream :dao.stream.flow/anon-0`) | **RESOLVED** | `stream-position` (`src/cljc/dao/stream/flow.cljc:91-93`) rejects reserved refs for both keyword and map forms; tested at `test/dao/stream/flow_test.cljc:742-745`. |
| **P3-2** | Reserved namespace arbitrary IDs in direct IR (`validate-ir`) | **OPEN (P3)** | `validate-stage!` (`src/cljc/dao/stream/flow.cljc:327-328`) and `validate-ir` (`:373-375`) still do not restrict arbitrary non-generated names under `dao.stream.flow` / `dao.stream.flow.local`. |
| **P3-3** | Missing `:code` in `:errors` for literal errors | **RESOLVED** | `normalize*` catch (`src/cljc/dao/stream/flow.cljc:433-436`) ensures `:code` (`::invalid-literal` / `::invalid-surface`) and `:path`; tested at `test/dao/stream/flow_test.cljc:746`. |
| **P3-4** | Fault diagnostics (non-map control, malformed `:ok` read, callable `ex-data :code`) | **RESOLVED** | `publication` / `invoke` (`src/cljc/dao/stream/flow.cljc:708-714`, `:726-733`) fault as `::invalid-control` and `::callable-exception`; malformed `:ok` read faults as `::malformed-outcome` (`:857`); tested at `test/dao/stream/flow_test.cljc:354`, `:455,466`, `:576,607`. |
| **P3-5** | Port `:status :faulted` on all fault paths & `::identity-mismatch` `:cursor` | **RESOLVED** | `fault-port` (`src/cljc/dao/stream/flow.cljc:776-780`) sets `[:in i :status] :faulted` and `:cursor` across all `reattach` (`:787,799,802`), `probe` (`:820,835,844,849,855-857`), `finish-port` (`:769-771`), and `run-stage` (`:906`) fault paths; asserted at `test/dao/stream/flow_test.cljc:367-368`, `:609-611`. |
| **P3-6** | Docstrings & `ns-publics` count (6 public vars) | **RESOLVED** | Namespace docstring (`src/cljc/dao/stream/flow.cljc:2`) and docstrings on all 6 entry points (`:363,:440,:446,:645,:1060,:1136`); `boundary-writer` & `boundary-reader` switched to `reify` (`:474-517`); exact 6-var `ns-publics` asserted at `test/dao/stream/flow_test.cljc:658-659`. |
| **P3-7** | Spec sentence on live-symbol metadata binding table (`docs/design/dao.stream.flow.md:141`) | **OPEN (P3)** | `normalize-live` remains 1-arity (`src/cljc/dao/stream/flow.cljc:445-448`), matching the API table (`docs/design/dao.stream.flow.md:355`); sentence at `:141` is unchanged. |
| **P3-8** | Backend factory non-ok outcome passed to `journal/open!` | **OPEN (P3)** | `acquire!` (`src/cljc/dao/stream/flow.cljc:602-609`) still passes a non-ok backend factory result to `operation`, surfacing as generic `::acquisition-failed`. |
| **P3-9** | Test nits (`ticks`/`values` shadowing, `:300` assertion) | **RESOLVED** | Renamed to `run-steps` (`test/dao/stream/flow_test.cljc:56`) and `drain-values` (`:61`); `latched-prefix-and-uncertain-fault` (`:303-308`) now asserts full emitted sequence `[:first :second :third]` vs `[:first]`. |

---

## Lanes Reproduced

| Lane | Command | Result |
| --- | --- | --- |
| **CLJ (JVM)** | `clojure -M:test -n dao.stream.flow-test` | **PASS** — 22 tests, 182 assertions, 0 failures, 0 errors |
| **CLJS (Node)** | `rm -rf .shadow-cljs target/node-tests.js && clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^dao\\.stream\\.flow-test$"}' && NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js` | **PASS** — 74 files, 73 compiled, 0 warnings; 21 tests, 178 assertions, 0 failures, 0 errors |
| **CLJD (Dart/Flutter)** | Offline pub shim under `target/cljd-shim`: `cljd compile dao.stream.flow`, `cljd compile dao.stream.flow-test`, `bb src/dev/cljd_agg.clj --only dao.stream.flow-test`, plus assertion-count probe copy | **PASS** — both namespaces compile cleanly; `+21: All tests passed!`; `PASS_COUNT=178`, `FAIL_COUNT=0`, `THROW_COUNT=0` |
| **Jolt** | `. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.flow-test` | **PASS** — 21 tests, 179 assertions, 179 pass, 0 fail, 0 error |
| **J2 Manifest** | `bb test:jolt-j2-manifest` | **PASS** — 1 test, 16 assertions, 0 failures |
| **Node Discovery** | `bb check:node-discovery` | **PASS** — `Node discovery OK: 335 source files outside test/; ns-regexp "-test$"` |
| **clj-kondo** | `--lint` on `flow.cljc`, `flow_test.cljc`, `jolt_j2_lane.clj` | **PASS** — `errors: 0, warnings: 0` |
| **cljstyle** | `cljstyle check` on the 3 files | **PASS** — exit 0 |
| **Whole-tree JVM gates** | `yin.vm.store-write-audit-test`, `dao.host.gate-test`, `yin.vm.linker.layering-test`, `dao.jing.hash-registry-contract-test`, `dao.jing.cbor-conformance-test` | **PASS** — 50 tests, 7474 assertions, 0 failures, 0 errors |

---

## New / Remaining Items

### Blocking — P2 (`settle-components` quiescent-cycle settlement, `src/cljc/dao/stream/flow.cljc:1029-1056`)

1. **P2-1a — Intra-SCC stream whose producers are all already terminal settles live reader cleanly when `control-pass` lags (`src/cljc/dao/stream/flow.cljc:1046-1049`).**
   - An `internal` stream with no live producers (`(every? terminal? (producers rt sid))`) is not awaiting quiescent-cycle settlement and must satisfy the same `(= :ended (:status port))` + `(some? disposition)` guard as an external input port.
2. **P2-1b — Faulted external producer or ingress settlement fault on a shared internal cycle stream is dropped on quiescent settlement (`src/cljc/dao/stream/flow.cljc:1037-1054`).**
   - When an internal cycle stream `sid` also has an external stage producer that faulted or an ingress writer whose settlement signal carried a `::fault`, quiescent settlement marks live cycle members `:ended` without applying partial-upstream policy (`::partial-upstream` / `:end-with-warning`).
3. **P2-1c — `:upstream-warning` on a live cycle member is not propagated across quiescent cycle settlement (`src/cljc/dao/stream/flow.cljc:1054`).**
   - When an SCC member carries `:reason :upstream-warning`, quiescent settlement must propagate `:upstream-warning` (or apply `:on-partial-upstream`) to downstream live cycle readers rather than closing downstream streams cleanly as `:complete`.

### Non-blocking — P3

- Prior open P3s: `P3-2` (arbitrary reserved IDs in direct IR), `P3-7` (`flow.md:141` live-symbol metadata sentence), `P3-8` (`acquire!` non-ok backend factory result).
- `probe` `::drain-exhausted` activity tag (`src/cljc/dao/stream/flow.cljc:835-839`): returns `:blocked` instead of `:progress`.
- Local Jolt checkout note: materialized `build/tools/jolt` is `25c3a8b7`, behind `jolt-toolchain.edn` `:sha 45fe5194`.

## Cleanliness Proof

```
 M docs/design/dao.stream.flow.md
 M src/dev/jolt_j2_lane.clj
?? src/cljc/dao/stream/flow.cljc
?? test/dao/stream/flow_test.cljc
```
