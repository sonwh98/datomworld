Created-GMT: 2026-12-08 11:04:02 GMT
Created-Local: 2026-12-08 18:04:02 +07

# Task: Reconcile Control-Budget `:busy?` Bug & `settle-component` Diagnostics (`dao.stream.flow`)

Role: DaoStream and Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-08 18:04:02 +07 | Status: active | Rationale: Fix final P2 control-budget :busy? signaling bug cleanly

Working directory: `/Users/sto/workspace/datomworld-dao-stream-flow` (branch `feat/dao-stream-flow`).
Read `/Users/sto/workspace/datomworld/collab/dao-stream/1796726585000-reviewer-dao-stream-flow-verify-r2.glm-5.4.findings.md` (lines 1-65) and inspect `control-pass`, `settle-components`, `step!`, and `close!` in `src/cljc/dao/stream/flow.cljc` (~lines 1000-1220).

Apply ONLY these two surgical fixes to `src/cljc/dao/stream/flow.cljc` and add regression tests in `test/dao/stream/flow_test.cljc` (leave `docs/design/dao.stream.flow.md` and `src/dev/jolt_j2_lane.clj` untouched). Do NOT commit, merge, or push.

## Required Fixes

1. **Blocking P2 — `step!` Control-Budget `:busy?` (`src/cljc/dao/stream/flow.cljc:1140-1147`)**:
   - Currently `control-pass` scans at most `:max-control-events-per-tick` streams starting at `:control-scan`, and `step!` checks `(not= (:streams controlled) (:streams rt))`. If the scanned slice changed nothing, `step!` returns `:busy? false` even when unvisited streams later in `:control-order` already have ready control work — stalling `until-idle` loops and causing `close!` drain to stop early and interrupt healthy/ready pipelines with `:partial :interrupted`!
   - Fix cleanly:
     - Have `control-pass` also return the set/vector of stream IDs visited during this tick (when budget cut short).
     - After `settle-components` produces `settled`, check whether any **unvisited** stream ID `sid` in `:control-order` has ready local control work:
       - `(and (nil? (:disposition entry)) (nil? (:settlement-fault entry)) (every? terminal? (producers settled sid)) (or (nil? (:settlement-stream entry)) (:signal entry)))`
       - OR `(and (:disposition entry) (= :create (:mode entry)) (::closable? (:disposition entry)) (not (:owner-closed? entry)))`
       - OR `(some? (:candidate-disposition entry))` (already handled if included cleanly).
     - Include that `pending-control-work?` boolean in `step!`'s `:busy?` (checking only unvisited stream IDs ensures no infinite `:busy? true` spin if a visited stream fails `settle-stream` without mutating state).

2. **Minor P3 — `settle-component` Stage Faults in `step!` `:diagnostics` (`src/cljc/dao/stream/flow.cljc:1130-1148`)**:
   - Collect any stage in `settled` that gained a `(:fault stage)` map during `settle-components` (relative to `controlled`) and append those fault maps into `:diagnostics` returned by `step!`.

3. **Regression Tests in `test/dao/stream/flow_test.cljc`** (CLJ/CLJS/CLJD/Jolt portable, NO `array-map`, clean `clj-kondo` + `cljstyle`):
   - **Clean linear pipeline under control-budget lag (`:max-control-events-per-tick 1`)**:
     - Include earlier settled streams sorting before `:app/z-m` so `control-pass` scans settled streams first, drive `step!` in an `until-idle` loop (`(loop [rt ... steps 0] (if (:busy? res) (recur ...) ...))`), and assert every stage ends cleanly and `:app/z-o` settles `{::flow/disposition :complete}` (and a separate call to `flow/close!` on the budget-lagged pipeline also settles `:app/z-o` as `:complete`, NOT `:partial :interrupted`!).
   - **Faulting 5-stream cycle under control-budget lag (`:max-control-events-per-tick 1`) where `:app/z-ab` sorts last (`:app/a-i`, `:app/b-ba`, `:app/c-o1`, `:app/d-o2`, `:app/z-ab`)**:
     - Verify `until-idle` does NOT stall before `B` faults (`B` is `:faulted`, `::flow/partial-upstream`) and `close!` settles `:app/d-o2` as `:partial :producer-fault` (never `:partial :interrupted`).
   - **Diagnostics check**:
     - Verify that a stage fault raised inside `settle-component` appears in `step!` `:diagnostics`.

## Required Verification Before Reporting
Run inside `/Users/sto/workspace/datomworld-dao-stream-flow` and report exact counts:
1. `clojure -M:test -n dao.stream.flow-test`
2. Scoped CLJS Node run (`clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^dao\\.stream\\.flow-test$"}' && NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js`)
3. Direct Jolt run (`. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.flow-test`)
4. `bb test:jolt-j2-manifest` and `bb check:node-discovery`
5. `clj-kondo --lint src/cljc/dao/stream/flow.cljc test/dao/stream/flow_test.cljc` and `cljstyle check src/cljc/dao/stream/flow.cljc test/dao/stream/flow_test.cljc`
6. `git status --short` and `git diff --stat`. Do NOT commit.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report changed files, exact test/check outcomes, and any unresolved concerns.
