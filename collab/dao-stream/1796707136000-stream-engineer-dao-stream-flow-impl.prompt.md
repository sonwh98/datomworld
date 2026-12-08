Created-GMT: 2026-12-08 05:18:56 GMT
Created-Local: 2026-12-08 12:18:56 +07

# Task: Implement `dao.stream.flow` v1 and Cross-Host Conformance Suite

Role: DaoStream and Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-08 12:18:56 +07 | Status: active | Rationale: Primary implementation model on codex CLI with high spec fidelity for pure CLJC + conformance tests

## Workspace & Governing Documents
- **Working directory (dedicated git worktree)**: `/Users/sto/workspace/datomworld-dao-stream-flow` (branch `feat/dao-stream-flow`, branched from `cb3e42ae`).
- Read carefully first:
  1. `docs/design/dao.stream.flow.md` (authoritative v1 design spec — every section and invariant!)
  2. `docs/design/dao.stream.literal.md` & `src/cljc/dao/stream/literal.cljc`
  3. `docs/design/dao.stream.md` & `src/cljc/dao/stream.cljc`
  4. `src/cljc/dao/stream/memory_log.cljc`, `src/cljc/dao/stream/ringbuffer.cljc`, `src/cljc/dao/stream/journal.cljc`
  5. `src/cljc/dao/host/text.cljc` & `src/cljc/dao/host/bytes.cljc` (for UTF-8 bytewise alias ordering)
  6. `src/jolt/README.md` (strict reader-conditional branch order `:cljd` -> `:jolt` -> `:clj`/`:default`)
  7. `src/dev/jolt_j2_lane.clj`

## Deliverables & Acceptance Criteria
Work ONLY in `/Users/sto/workspace/datomworld-dao-stream-flow`. Do NOT commit, merge, or push.

1. **`src/cljc/dao/stream/flow.cljc`** (and optional internal helper namespaces under `src/cljc/dao/stream/flow/*.cljc` if helpful to keep functions small and clean)
   - Must be 100% pure portable Clojure (`.cljc`) runnable on **CLJ, CLJS, CLJD, and Jolt** (no `src/jolt/` override needed). Strict reader conditional branch order `:cljd` -> `:jolt` -> `:clj`/`:default`. Never use `array-map` (undefined in pinned `cljd.core`).
   - Implement all **6 public entry points** specified in `docs/design/dao.stream.flow.md`:
     1. `normalize [surface-doc]` -> `{:dao.stream.flow/outcome :dao.stream.flow/ok :ir <ir>}` or `{:dao.stream.flow/outcome :dao.stream.flow/invalid-surface :errors [...]}`
     2. `normalize-live [surface-doc]` -> same plus host-only `:fns` table (replacing direct `fn?`/Var/callable objects in stage position with generated symbols in `dao.stream.flow.local/*`, extracting `:dao.stream.flow/{reducer, init}` metadata defaults safely per host without requiring JVM-only reflection)
     3. `validate-ir [ir]` -> `{:dao.stream.flow/outcome :dao.stream.flow/ok}` or `{:dao.stream.flow/outcome :dao.stream.flow/invalid-ir :errors [...]}`
     4. `boot! [ir host-opts]` -> `{:dao.stream.flow/outcome :dao.stream.flow/ok :runtime <rt> :boundary <bindings>}` (+ `:finite` when applicable) or `{:dao.stream.flow/outcome :dao.stream.flow/<error-kw> ...}` (unwinding partial handle acquisition in reverse order on failure; never letting any producer append before initial cursors are minted; validating `:transports`/`:retention-classes`/`:backends`/`:boundary-writers`/`:lifecycle`/`:fns`)
     5. `step! [runtime]` -> `{:runtime <rt'> :busy? <bool> :diagnostics [...]}`
     6. `close! [runtime]` -> `{:dao.stream.flow/outcome :dao.stream.flow/ok :diagnostics [...]}` or `{:dao.stream.flow/outcome :dao.stream.flow/pending :runtime <rt'> :diagnostics [...]}`
   - Implement the complete v1 contract in `docs/design/dao.stream.flow.md`, including:
     - Surface document parsing (`:dao.stream.flow/version 1`, `:streams`, `:interpreters`, `(-> ...)` inert pipeline lists, bare qualified symbol `{:fn sym}`, stage option maps, `:args` / `(qualified/factory arg ...)` inert factory call shorthands, stream refs / inline creation specs / descriptors / parameterized `#dao/stream {:dao.stream.flow/ref ...}`, port vectors).
     - Pure lowering: unwrap `#dao/stream` literals, partition flow keys & `:dao.stream/anchor`, reject unknown flow keys / misplaced options / reserved `dao.stream.flow` and `dao.stream.flow.local` IDs / duplicate IDs / duplicate port names per direction, assign `:anon-<k>` and `:pipe-<p>-hop-<h>`, resolve anchors & policies (`port override -> stage shorthand -> retention default`) while validating overridden values, validate `:replay-policy :process-local`, validate bounds as positive integers.
     - Recursive non-nil metadata rejection on collections (`normalize` and `validate-ir`) reporting offending paths, PLUS inert `:init` validation.
       - **Important Jolt check**: Remember pinned Jolt attaches `{:line ... :column ...}` metadata to non-empty EDN lists read via `clojure.edn/read-string`! Test an EDN-read `(-> ...)` pipeline on Jolt directly. If Jolt EDN `(-> ...)` list metadata conflicts with `flow.md:136` ("Both normalize and direct IR validation reject collections with non-nil metadata recursively"), check how `flow/normalize` behaves on Jolt and explicitly report whether that creates a Jolt spec conflict! Do NOT silently strip arbitrary metadata without reporting if it contradicts the spec.
     - Pre-DAG **Alias Canonicalization**: group `:mode :attach` by `:dao.stream/identity` (and `:mode :open` by `[:dao.stream/type :dao.stream.journal/backend-id]`), select smallest `(str alias)` by unsigned UTF-8 bytewise lexicographical order (`dao.host.text/utf8-encode`), record `:aliases #{...}`, reject `:dao.stream.flow/cross-transport-alias` and `:dao.stream.flow/alias-conflict`, rewrite all `:in`/`:out` stream IDs before cycle/boundary/close-authority checks.
     - Graph & boundary validation: Kahn's sort with pipeline/hop tie-break, forward-graph `:dao.stream.flow/cycle-detected`, `:feedback true` SCCs (rejecting cyclic SCCs with no external input, enforcing `:immediately-readable? true` at boot, implementing **quiescent-cycle settlement** collective probe pass), `:boundary :ingress`/`:egress` (forbid both on one stream, reject `:egress ->+ :ingress` path including feedback edges with `:dao.stream.flow/boundary-feedback-cycle`), require reader+writer on created streams and reject unused attach/open declarations.
     - Execution, invocation & publication: stateless `(f v)` vs reducer `(f s v)`, `:input :value` vs `:event` (`{:port :stream :value}`), `:result :value` (default, including `nil` broadcast on stateless / write-only fold on reducer) vs `:control` (`:dao.stream.flow/{state, emit, halt}` strict validation before any append), factory `:args` single invocation at boot, separate per-interpreter `:max-events-per-tick` / `:max-appends-per-tick` and runtime-wide `:max-control-events-per-tick` budgets, `:single` / `:round-robin` / `:declaration-order` fan-in, latched cursor+state+emissions, accepted prefix preservation on retryable vs uncertain/terminal append failures without ever re-invoking a callable or duplicating an accepted prefix.
     - Retention & gap policies: `:complete` (`:halt`), `:evicting-snapshot` (`:adopt`), `:evicting-command-with-reconcile` (`:reconcile` + `{:dao.stream.flow/pre-gap-cursor ... :dao.stream.flow/recovery-cursor ...}` step diagnostic).
     - Port completion, `:on-partial-upstream` (`:fault-downstream` vs `:end-with-warning`), bounded reattach/drain (`16` / `64`), settlement streams + `:finite true` strictly producerless opened input handling, close authority & `:lifecycle` disposition publication (`:complete` vs `:partial`, closable `stream/close!` vs non-closable `:tail-cursor` + backend release on `flow/close!`), and 4-phase `close!` (`Fence -> Drain -> Settle -> Release`, returning `:dao.stream.flow/pending` when evidence/readers/disposition are outstanding).

2. **`test/dao/stream/flow_test.cljc`**
   - Comprehensive portable conformance suite runnable on **CLJ, CLJS, CLJD, and Jolt** covering every capability above (including a multi-stage Hiccup/index fan-out scenario, reducer `:control` routing, factory `:args`, `:input :event`, cyclic `:feedback true` fixpoint settlement, alias canonicalization + `:cross-transport-alias` + `:alias-conflict`, `:cycle-detected`, `:boundary-feedback-cycle`, metadata & non-inert `:init` rejection, `:live` callables via `normalize-live`, evicting `:adopt` & `:reconcile` gap policies, partial-prefix latched retry & uncertain-append fault, `:dao.stream/journal` open + `:finite true` + non-closable `tail-cursor` lifecycle & `close!` pending->ok).
   - Keep CLJD & CLJS safe: no `array-map`, wrap standalone bare `#dao/stream :kw` strings in vectors on `:cljd` if ever read directly in a test, use fractional seconds on `#inst`, ensure clean `clj-kondo` & `cljstyle` compliance.

3. **`src/dev/jolt_j2_lane.clj`**
   - Register `"dao.stream.flow"` (and any helper namespaces under `dao.stream.flow`) in `probe-order` and `"dao.stream.flow-test"` in `core-included`.

## Required Self-Verification Before Reporting
Run inside `/Users/sto/workspace/datomworld-dao-stream-flow` and report exact counts/outcomes:
1. `clojure -M:test -n dao.stream.flow-test`
2. `bb test:jolt-j2-manifest`
3. `bb check:node-discovery`
4. Scoped CLJS Node run (`clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^dao\\.stream\\.flow-test$"}' && NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js`)
5. Direct Jolt run (`. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.flow-test`)
6. `clj-kondo --lint ...` and `cljstyle check ...` on all new/modified `.cljc` files
7. `git status --short` and `git diff --stat` (ensure no scratch files or commits exist; clean up temporary `.shadow-cljs`/`target` only if needed, or leave ignored caches alone). Do NOT commit.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report changed files, exact test/check outcomes, any spec tension discovered (such as Jolt EDN `(-> ...)` list metadata if observed), unresolved concerns, and any incomplete work.
