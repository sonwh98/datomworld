Created-GMT: 2026-12-08 11:06:57 GMT
Created-Local: 2026-12-08 18:06:57 +07

# Task: Verification Pass r3 — Final Confirm & 4-Host Execution for `dao.stream.flow`

Role: Reviewer (Cross-family verification pass after surgical control-budget fix by `gpt-6.2-sol`)
Mode: Read-only on tracked files (`Edit` and `Write` are disabled; do NOT modify or commit any tracked file, and clean up every temporary shim or test copy under `target/` before finishing).

## Prior Context
Read `/Users/sto/workspace/datomworld/collab/dao-stream/1796726585000-reviewer-dao-stream-flow-verify-r2.glm-5.4.findings.md`.
`gpt-6.2-sol` (`01a25553-5a82-73a2-9267-f32dc7abfebc`) has reconciled the remaining P2 (`step!` control-budget `:busy?` / `close!` drain behavior when `:max-control-events-per-tick` cuts `control-pass` short before ready unvisited streams) and the minor P3 (`settle-component` stage faults added to `step!` `:diagnostics`) in `src/cljc/dao/stream/flow.cljc`, plus added regression tests in `test/dao/stream/flow_test.cljc` (leaving `docs/design/dao.stream.flow.md` and `src/dev/jolt_j2_lane.clj` untouched).

## Verification Scope (in `/Users/sto/workspace/datomworld-dao-stream-flow`, branch `feat/dao-stream-flow`)
1. Inspect `control-pass`, `step!`, and any new helper in `src/cljc/dao/stream/flow.cljc`, plus the new regression tests (`linear-pipeline-drains-under-control-budget`, `faulting-cycle-drains-under-control-budget`, and `:diagnostics` assertions in `shared-cycle-stream-propagates-producer-fault`) in `test/dao/stream/flow_test.cljc`.
2. Re-run both adversarial JVM probes from verify-r2 (`clean 47-stream linear pipeline at default budget 16` driven via `until-idle` AND `close!`; `5-stream faulting cycle at :max-control-events-per-tick 1` with `:app/z-ab` sorting last; plus verify no infinite `:busy? true` spin if a visited stream has a retryable settlement stall).
3. Execute ALL 4 host lanes + gates + linters:
   - **CLJ**: `clojure -M:test -n dao.stream.flow-test`
   - **CLJS (Node)**: fresh `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^dao\\.stream\\.flow-test$"}'` + `NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js`
   - **CLJD** (offline pub shim under `target/`, cleaned up afterwards): `cljd compile dao.stream.flow`, `cljd compile dao.stream.flow-test`, `bb src/dev/cljd_agg.clj --only dao.stream.flow-test`, and assertion count probe
   - **Jolt**: `. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.flow-test`
   - **Gates & Lint**: `bb test:jolt-j2-manifest`, `bb check:node-discovery`, `clj-kondo --lint ...`, `cljstyle check ...`
4. Remove all temporary shims/probes/build outputs and verify `git status --short` shows only the 4 expected files (`docs/design/dao.stream.flow.md`, `src/dev/jolt_j2_lane.clj`, `src/cljc/dao/stream/flow.cljc`, `test/dao/stream/flow_test.cljc`).

## Output Format
- **Summary & Verdict**: `READY`, `READY WITH MINOR FIXES`, or `NOT READY`
- **Verify-r2 Items Status Table** (Blocking control-budget `:busy?` P2 + `settle-component` `:diagnostics` P3 with exact `file:line` citations and probe results)
- **Lanes Reproduced Table** (CLJ, CLJS, CLJD, Jolt, manifest, `check:node-discovery`, `clj-kondo`, `cljstyle`)
- **Remaining Minor / Non-Blocking Items** (if any)
- **Cleanliness Proof** (`git status --short`)
