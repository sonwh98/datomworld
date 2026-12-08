Created-GMT: 2026-12-08 09:36:58 GMT
Created-Local: 2026-12-08 16:36:58 +07

# Task: Reconcile `glm-5.4` Independent Review Findings for `dao.stream.flow`

Role: DaoStream and Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-08 16:36:58 +07 | Status: active | Rationale: Original author reconciling independent cross-family review findings

Working directory: `/Users/sto/workspace/datomworld-dao-stream-flow` (branch `feat/dao-stream-flow`).
Read the independent review findings at `/Users/sto/workspace/datomworld/collab/dao-stream/1796708512000-reviewer-dao-stream-flow.glm-5.4.findings.md` carefully before editing.

Apply ALL of the following reconciliations across `src/cljc/dao/stream/flow.cljc`, `test/dao/stream/flow_test.cljc`, and `docs/design/dao.stream.flow.md` (keep `src/dev/jolt_j2_lane.clj` clean). Do NOT commit, merge, or push.

## Required Fixes

1. **P1-1 — Jolt EDN `(-> ...)` Pipeline List Metadata Caveat**:
   - Keep strict collection-metadata rejection in `src/cljc/dao/stream/flow.cljc` (matching `dao.stream.literal.md`).
   - Update `docs/design/dao.stream.flow.md` (under *Declaring a pipeline* and *Host API and portability*) to explicitly record the pinned Jolt reader caveat (mirroring `dao.stream.literal.md`):
     > Pinned Jolt (`jolt-toolchain.edn`, commit `45fe5194`, nearest release `v0.8.23`) attaches `{:line ... :column ...}` metadata to non-empty EDN lists read via `clojure.edn/read-string`, so strict metadata validation rejects EDN-read `(-> ...)` pipeline lists on pinned Jolt; construct pipeline lists programmatically (`(list '-> ...)`) on pinned Jolt until upstream Jolt omits source metadata on EDN lists.
   - Update `test/dao/stream/flow_test.cljc:118-120` to cite this documented spec caveat directly (and keep verifying programmatic `(list '-> ...)` pipelines pass on Jolt).

2. **P2-1 — Quiescent-Cycle Settlement vs `control-pass` / Stale Blocked Probes**:
   - In `src/cljc/dao/stream/flow.cljc`:
     - Run `control-pass` BEFORE `settle-components`, OR ensure `settle-components` NEVER ends a live cycle member while any upstream stream feeding an external input port of that cycle has an undelivered terminal/partial lifecycle disposition (nor when an external input has an unprobed append after the last blocked probe in the current pass).
     - Specifically: every external input port of a live cycle member must already have observed its upstream stream's terminal lifecycle disposition (producing `:ended` or `:faulted`), AND `settle-components` must require that all streams feeding those external inputs have no undelivered lifecycle records and every remaining live internal input port is genuinely quiescent (`:blocked`) on the unchanged probe pass.
   - In `test/dao/stream/flow_test.cljc`, add a test with >16 streams (or `:max-control-events-per-tick 1`) where an upstream producer feeding a feedback cycle faults: assert the cycle consumer faults with `::flow/partial-upstream` and its output stream settles `:partial` with `:producer-fault` (never a false `:complete`).

3. **P2-2 — In-Topology Writer on `:mode :attach` Stream (`::drain-exhausted`)**:
   - In `terminal-record` (`src/cljc/dao/stream/flow.cljc:959-963`), when an `:attach` stream has in-topology writers (and therefore no external settlement signal supplying `:tail-cursor`), once all writers on that stream have settled/fenced, mint `:dao.stream.flow/tail-cursor` via `(stream/cursor handle :dao.stream/newest)` and record `:dao.stream.flow/closable? false` so in-topology readers establish tail coverage at `:tail-cursor` instead of polling blocked 64 times and faulting `::drain-exhausted`.
   - In `test/dao/stream/flow_test.cljc`, add a test with an attached ringbuffer written by an in-topology producer (`[:a :b]`) and read by an in-topology consumer: assert both values are delivered and the consumer settles cleanly (`:ended`, `:complete`, 0 faults).

4. **P2-3 — Permanent `:dao.stream/full` Wedging Stage & `close!`**:
   - In `append-class` (`src/cljc/dao/stream/flow.cljc:743`), treat `:dao.stream/full` as `:retryable` ONLY when `(:dao.stream/retry? outcome)` is `true` (matching `dao.stream.md:117-124,600` and the read path). Without `:dao.stream/retry? true`, treat `:dao.stream/full` as `:terminal`: fault the stage cleanly, record the accepted prefix, mark the output stream `:partial`, and let `close!` reach `::flow/ok`.
   - Also check `close!` Settle phase (`flow.cljc:1119`) for any pending retryable stage interrupted during shutdown so `close!` never wedges in `::flow/pending` when stages are interrupted (`:interrupted`).
   - In `test/dao/stream/flow_test.cljc`:
     - Update the transient retry test (`flow_test.cljc:271-273, 295`) so transient full returns `{:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}`.
     - Add a permanent-full test (`{:dao.stream/outcome :dao.stream/full}`) verifying the stage faults immediately on append, preserves any accepted prefix, marks output `:partial`, and `close!` settles to `::flow/ok`.

5. **P2-4 — Critical Conformance Test Coverage in `test/dao/stream/flow_test.cljc`**:
   Add targeted, portable (CLJ/CLJS/CLJD/Jolt safe, NO `array-map`!) tests covering every missing item from `glm-5.4`'s review:
   - Reverse-order boot unwind (`c2` closed before `c1` when a subsequent stream acquisition fails).
   - Reattachment exhaustion (`16` attempts -> port `:status :faulted`, `::reattach-exhausted`) and `::identity-mismatch` (asserting `:cursor` in fault data).
   - `::flow/halt` semantics: `true` settles after candidate publication completes, `false`/`nil` continues, invalid halt value (e.g. `:stop`) faults atomically at pre-call cursor.
   - Control-map validation arms: non-map -> `::invalid-control`, unknown key, non-vector `:emit`, `:state` on stateless stage, missing `:state` on reducer.
   - `:on-partial-upstream` defaults & explicit options (`:fault-downstream` vs `:end-with-warning`), `:upstream-warning` propagation across hops, and `:evicted` reason.
   - Fan-in ordering (`:round-robin` alternating vs `:declaration-order` quantum) and budget enforcement (`:max-events-per-tick`, `:max-appends-per-tick`, `:max-control-events-per-tick`).
   - Reader transitions (`:read-stalled` on `:dao.stream/retry? true` error, terminal read fault, `::tail-mismatch`, `::missing-settlement`).
   - `validate-host!` arms (invalid/unsupported transport, missing backend, `::lifecycle-alias`, `:finite true` rejected when stream has producer, `::feedback-not-immediately-readable`, `::invalid-handle`).
   - Live Var vs function metadata precedence (`#?(:cljd nil :cljs nil :jolt nil :clj ...)` verifying Var `:dao.stream.flow/{reducer, init}` overrides fn metadata and explicit stage options override Var metadata).
   - `close!` Settle (`:interrupted`) and Release for both `:attach` streams (closing only topology attachment handles) and `:open` journals (calling backend release only after readers release).

6. **P3 Polish in `flow.cljc` & `flow_test.cljc`**:
   - Ensure port `:status` is set to `:faulted` on EVERY fault path (`flow.cljc:782, 803, 818, 826-832` including reattach exhaustion!) and include `:cursor` on `::identity-mismatch` (`flow.cljc:782`).
   - Reject `#dao/stream :dao.stream.flow/...` reserved-namespace keyword references in `normalize` (`flow.cljc:91-92`), while keeping `validate-ir` accepting valid `dao.stream.flow.local/*` from `normalize-live`.
   - Ensure every error entry in `:errors` carries `:code` (wrap literal errors with `:code ::invalid-literal` while preserving literal error keys or `:literal-error`).
   - Fault non-map control results with `:code ::invalid-control` (or `::outcome ::invalid-control`) instead of `::expected-map`, and never copy `:dao.stream/ok` into fault `::outcome` on malformed `:ok` reads or throwing callables (use `::malformed-outcome` / `::callable-exception`).
   - Add namespace docstring and concise docstrings on all 6 public entry points (`normalize`, `normalize-live`, `validate-ir`, `boot!`, `step!`, `close!`); replace `deftype BoundaryWriter` / `deftype BoundaryReader` with `reify` (compatible with CLJ/CLJS/CLJD/Jolt!) so `(ns-publics 'dao.stream.flow)` exposes ONLY the exact 6 public vars (`flow.md:344`)!
   - Rename `ticks` -> `run-steps` and `values` -> `drain-values` in `test/dao/stream/flow_test.cljc` to avoid shadowing core symbols.

## Required Verification Before Reporting
Run inside `/Users/sto/workspace/datomworld-dao-stream-flow` and report exact counts/outcomes:
1. `clojure -M:test -n dao.stream.flow-test`
2. `bb test:jolt-j2-manifest`
3. `bb check:node-discovery`
4. Scoped CLJS Node run (`clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^dao\\.stream\\.flow-test$"}' && NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js`)
5. Direct Jolt run (`. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.flow-test`)
6. `clj-kondo --lint src/cljc/dao/stream/flow.cljc test/dao/stream/flow_test.cljc src/dev/jolt_j2_lane.clj` and `cljstyle check src/cljc/dao/stream/flow.cljc test/dao/stream/flow_test.cljc src/dev/jolt_j2_lane.clj`
7. `git status --short` and `git diff --stat`. Do NOT commit.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report changed files, exact test/check outcomes, any unresolved concerns, and any incomplete work.
