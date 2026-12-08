Created-GMT: 2026-12-08 05:41:52 GMT
Created-Local: 2026-12-08 12:41:52 +07

# Task: Independent Cross-Family Adversarial Review of `dao.stream.flow` v1

Role: Reviewer (Cross-family independent review; author was `codex` / `gpt-6.2-sol`)
Mode: Read-only on tracked files (`Edit` and `Write` are disabled; do NOT modify or commit any tracked file, and clean up every temporary shim or test copy under `target/` before finishing).

## Files Under Review (in `/Users/sto/workspace/datomworld-dao-stream-flow`, branch `feat/dao-stream-flow`, base `cb3e42ae`)
1. `src/cljc/dao/stream/flow.cljc`
2. `test/dao/stream/flow_test.cljc`
3. `src/dev/jolt_j2_lane.clj` (diff vs `master` `cb3e42ae`)

## Authoritative Reference Specifications & Contracts
1. `docs/design/dao.stream.flow.md` (every section, line by line)
2. `docs/design/dao.stream.literal.md` and `src/cljc/dao/stream/literal.cljc`
3. `docs/design/dao.stream.md` and `src/cljc/dao/stream.cljc`
4. `src/cljc/dao/stream/{memory_log,ringbuffer,journal}.cljc`, `src/cljc/dao/host/{text,bytes}.cljc`
5. `src/jolt/README.md`

## Review Focus Areas (Adversarial)
Inspect all `1143` lines of `src/cljc/dao/stream/flow.cljc` and `328` lines of `test/dao/stream/flow_test.cljc` against `docs/design/dao.stream.flow.md`. Explicitly scrutinize:

1. **API & Surface Grammar (`normalize`, `normalize-live`, `validate-ir`)**:
   - Exact 6 public vars (`normalize`, `normalize-live`, `validate-ir`, `boot!`, `step!`, `close!`).
   - Surface validation: `(-> ...)` list syntax, port vectors, bare symbols, stage maps, factory `:args` + `(qualified/factory arg ...)`, stream literal unwrapping, reserved `dao.stream.flow` / `dao.stream.flow.local` rejection, anonymous `:anon-<k>` and hop `:pipe-<p>-hop-<h>` IDs, duplicate ID / duplicate port checks, default `:oldest` anchor, policy precedence (`port override -> stage shorthand -> retention default`) + validating overridden values, `:replay-policy :process-local`, positive integer bounds.
   - Recursive collection metadata rejection and inert `:init` validation (`normalize`, `normalize-live`, `validate-ir`), plus live Var/fn `:dao.stream.flow/{reducer, init}` metadata defaults and binding lookup.
   - **Jolt EDN `(-> ...)` list metadata tension**: `gpt-6.2-sol` observed that pinned Jolt's `clojure.edn/read-string` attaches `{:line ... :column ...}` to the `(-> ...)` pipeline list itself, causing `normalize` to return `:dao.stream.flow/metadata` at `[:interpreters 0]` (`flow_test.cljc:118-120`). Assess this honestly as a P1/P2 finding if EDN documents with `(-> ...)` cannot normalize on Jolt!
   - Pre-DAG Alias Canonicalization: UTF-8 unsigned bytewise lexicographic `:id`, `:open` grouping by `[:dao.stream/type :dao.stream.journal/backend-id]`, `:cross-transport-alias`, `:alias-conflict`, `:cycle-detected`, Kahn tie-breaking by pipeline/hop index, `:boundary :ingress`/`:egress` + `:boundary-feedback-cycle` (including feedback edges), created stream writer+reader requirement & unused attach/open rejection.

2. **Execution, Publication, Budgets & Retention (`boot!`, `step!`, `close!`)**:
   - `boot!`: pre-acquisition validation, reverse-order unwind on failure, `:fns`, `:transports`/`:retention-classes`/`:immediately-readable?`, `:backends` + `journal/open!`, `:boundary-writers` (`{:settlement-stream reader}` & strictly producerless `{:finite true}`), `:lifecycle` validation & initial cursor minting BEFORE producers start.
   - Invocation & control envelopes: stateless `(f v)` / reducer `(f s v)`, `:input :value`/`:event`, `:result :value`/`:control`, pre-append full control-map validation, halt values outside `true/false/nil`.
   - Latched cursor + state + emissions, accepted-prefix preservation on retryable vs uncertain/terminal append failures without re-calling callables or duplicating prefixes, reader outcome transitions (`ok`, `blocked`, `gap`, `end`, `transport-error`, `refused`), separate read/append/control budgets, `:single`/`:round-robin`/`:declaration-order` fan-in.
   - Retention classes (`:complete`/`:halt`, `:evicting-snapshot`/`:adopt`, `:evicting-command-with-reconcile`/`:reconcile` diagnostic).
   - Quiescent-cycle settlement (reject cyclic SCC with no external input, require `:immediately-readable? true`, fence outside writers, collective blocked-probe pass invalidated on any change/append/read).
   - Port completion, `:on-partial-upstream`, bounded reattach/drain (`16`/`64`), `:lifecycle` record (`:closable?`, `:tail-cursor`, `:reason`, `:faults`), and 4-phase `close!` (`Fence -> Drain -> Settle -> Release`, `:dao.stream.flow/pending`, backend release only after reader release).
   - **Test coverage gaps**: `gpt-6.2-sol` explicitly noted `flow_test.cljc` lacks tests for reverse-order acquisition unwind and reattachment exhaustion — check what other critical spec rules lack test coverage!

3. **Run All 4 Host Lanes + Gates + Linters (Decisive: Especially CLJD!)**:
   - **CLJD** (offline pub cache shim under `target/`, completely cleaned up afterwards): compile `dao.stream.flow` and `dao.stream.flow-test`, run `bb src/dev/cljd_agg.clj --only dao.stream.flow-test`, and check assertion counts. (Pay special attention to `ifn?`/`var?`/`fn?`/atom/reader-conditional compatibility in `flow.cljc` and `flow_test.cljc` on CLJD!)
   - **JVM**: `clojure -M:test -n dao.stream.flow-test`
   - **CLJS (Node)**: `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^dao\\.stream\\.flow-test$"}'` + `NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js`
   - **Jolt**: `. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.flow-test`
   - **Gates & Lint**: `bb test:jolt-j2-manifest`, `bb check:node-discovery`, `clj-kondo --lint ...`, `cljstyle check ...`
   - **Cleanliness**: Remove all temporary files under `target/` and verify `git status --short` shows only the 3 files (`src/cljc/dao/stream/flow.cljc`, `test/dao/stream/flow_test.cljc`, `src/dev/jolt_j2_lane.clj`).

## Output Format
Report strictly factual findings with exact `file:line` citations:
- **Summary & Verdict**: `READY`, `READY WITH MINOR FIXES`, or `NOT READY`
- **P1 (Blocking correctness, spec violation, or host test/compile failure)**
- **P2 (Important spec gap, edge-case bug, or missing conformance test)**
- **P3 (Polish, docstring, style, or minor test nit)**
- **Lanes Reproduced Table** (CLJ, CLJS, CLJD, Jolt, manifest, `check:node-discovery`, `clj-kondo`, `cljstyle`)
- **Cleanliness Proof** (`git status --short`)
