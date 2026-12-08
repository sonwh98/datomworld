Created-GMT: 2026-12-08 10:36:29 GMT
Created-Local: 2026-12-08 17:36:29 +07

# Task: Reconcile Remaining `settle-components` Findings (`P2-1a/b/c`) for `dao.stream.flow`

Role: DaoStream and Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-08 17:36:29 +07 | Status: active | Rationale: Fix remaining quiescent-cycle settlement edge cases in a clean fresh session

Working directory: `/Users/sto/workspace/datomworld-dao-stream-flow` (branch `feat/dao-stream-flow`).
Read `/Users/sto/workspace/datomworld/collab/dao-stream/1796723489000-reviewer-dao-stream-flow-verify.glm-5.4.findings.md` (especially the **New / Remaining Items** section) and inspect `src/cljc/dao/stream/flow.cljc` (`finish-port`, `probe`, `terminal-record`, `settle-components`, `step!`).

Apply ONLY these surgical fixes across `src/cljc/dao/stream/flow.cljc` and `test/dao/stream/flow_test.cljc` (leave `docs/design/dao.stream.flow.md` and `src/dev/jolt_j2_lane.clj` untouched). Do NOT commit, merge, or push.

## Required Fixes

1. **P2-1a — Intra-SCC Stream Whose Producers Are All Already Terminal (`flow.cljc:1046-1051`)**:
   - In `settle-components`, an internal stream `sid` is only awaiting quiescent-cycle settlement if it still has at least one live producer in `component`:
     `(some #(and (contains? component (:id %)) (not (terminal? %))) (producers rt sid))`.
   - If ALL producers on `sid` are already `terminal?` (for instance, sole producer `A` faulted and `control-pass` has not yet visited `sid` under a small `:max-control-events-per-tick` or >16 streams), `sid` must satisfy the same `(= :ended (:status port))` AND `(some? (get-in rt [:streams sid :disposition]))` guard as external input ports so `control-pass` delivers its `:partial` disposition before `settle-components` can end downstream live cycle members.

2. **P2-1b & P2-1c — Faulted External/Ingress Producers & `:upstream-warning` Propagation Across Live Cycle Members (`flow.cljc:1054`)**:
   - Before marking remaining `live` members `:status :ended` in `settle-components`, compute and propagate partial-upstream reasons across the component's internal streams to a **fixpoint**:
     - For each internal stream `sid`, determine its partial reason (if any):
       - `:producer-fault` if any producer on `sid` has `:status :faulted`, OR `(:signal entry)` has non-nil `::fault`, OR `(:disposition entry)` is `:partial` with `:reason :producer-fault`.
       - else `:evicted` if `(:evicted? entry)` is true (or disposition `:reason :evicted`).
       - else `:interrupted` / `:upstream-warning` (prefer stronger: `:producer-fault` > `:evicted` > `:interrupted` > `:upstream-warning`) if any producer stage on `sid` carries a non-nil `:reason` (or disposition `:reason`).
     - Propagate to fixpoint over `live` component stages:
       - Check each internal input port `port` of `stage` where `(not= :faulted (:status port))` (or not yet resolved by quiescent settlement) and its internal stream `sid` has a non-nil partial reason `r` (while noting if `port` was already ended/settled cleanly vs quiescent-blocked). Specifically: for any internal input port whose stream `sid` carries partial reason `r`, apply the exact same `:on-partial-upstream` rule as `finish-port` (`flow.cljc:760-772`, defaulting `:on-partial-upstream` to `:fault-downstream` on `:complete` streams and `:end-with-warning` on evicting streams):
         - `:fault-downstream` -> fault the stage (`:status :faulted`, `:reason :producer-fault`, port `:status :faulted`, fault entry `::flow/partial-upstream` with `:upstream-reason r`, preserving prior stage `:reason`/`:faults` cleanly without duplicate entries).
         - `:end-with-warning` -> mark port `:status :ended` and attach `:reason :upstream-warning` to that stage (preserving existing fault/`::reason` if stronger), so any internal stream written by that stage now carries `:upstream-warning` on the next fixpoint iteration!
     - Once the fixpoint stabilizes, mark every remaining non-faulted stage in `live` as `:status :ended` (keeping any `:reason :upstream-warning` attached during propagation) and mark their internal `:blocked` ports `:ended`.
     - Verify edge cases:
       - If an internal stream has a clean non-faulted producer and no warning (`reason` is `nil`), everything settles `:ended` cleanly with `nil` reason and `:complete` disposition as before!
       - If an external producer or ingress settlement signal on a shared internal cycle stream faulted (P2-1b), `:app/loop` carries `:producer-fault` -> stage `C` sees `r = :producer-fault` on `:app/loop` -> defaults `:fault-downstream` (`C` faults `::partial-upstream`) -> `C`'s egress settles `:partial :producer-fault`!
       - If member `A` acquired `:reason :upstream-warning` from an `:evicting-snapshot` gap (P2-1c), `:app/ab` carries `:upstream-warning` -> if `B`'s `:app/ab` port uses default `:complete` policy (`:fault-downstream`) wait: check what `flow.md:251` says! Look closely at `docs/design/dao.stream.flow.md:251`:
         `"Preserve :upstream-warning across hops with end-with-warning by default. For :producer-fault, :evicted, or :interrupted, default to fault-downstream on complete streams and end-with-warning on evicting streams. An interpreter continuing with a warning emits partial with reason upstream-warning."`
         Verify `finish-port` (`flow.cljc:760-772`) AND your fixpoint propagation BOTH honor that exact rule: when `r` is `:upstream-warning`, default `:on-partial-upstream` is `:end-with-warning` (even on complete streams!), so `B` ends with `:reason :upstream-warning` and `B`'s egress settles `:partial :upstream-warning`!

3. **P3 — `probe` `::drain-exhausted` Activity Tag (`flow.cljc:835-839`)**:
   - Return `:progress` instead of `:blocked` when `drain-polls >= 64` faults a port/stage with `::drain-exhausted`, so `changed` records the transition on the faulting tick.

4. **Regression Tests in `test/dao/stream/flow_test.cljc`** (CLJ/CLJS/CLJD/Jolt portable, NO `array-map`, clean `clj-kondo` + `cljstyle`):
   - **P2-1a test**: 2-stage cycle `A <-> B` (`[:app/i :app/ba(:feedback)] -> [:app/ab :app/o1]`, `:app/ab -> [:app/ba :app/o2]`) with `:max-control-events-per-tick 1` where `A` throws: assert `B` faults `::flow/partial-upstream` and `:app/o2` settles `{::flow/disposition :partial ::flow/reason :producer-fault}`.
   - **P2-1b tests**:
     - Shared internal cycle stream `:app/loop` with an external throwing stage `P`: assert cycle stage `C` faults `::flow/partial-upstream` and `:app/o` settles `{::flow/disposition :partial ::flow/reason :producer-fault}`.
     - Shared internal cycle stream `:app/loop` with `:boundary :ingress` whose host settlement signals `{::flow/fault {:code :host-boom}}`: assert cycle stage `C` faults `::flow/partial-upstream` and `:app/o` settles `{::flow/disposition :partial ::flow/reason :producer-fault}`.
   - **P2-1c test**: 2-stage cycle `A <-> B` where `A` reads `:app/i` (`:evicting-snapshot`, `:gap-policy :adopt`) and triggers a gap (acquiring `:reason :upstream-warning`) -> wait for quiescent settlement -> assert `B` ends with `:upstream-warning` and `:app/o2` settles `{::flow/disposition :partial ::flow/reason :upstream-warning}` (not `:complete`).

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
