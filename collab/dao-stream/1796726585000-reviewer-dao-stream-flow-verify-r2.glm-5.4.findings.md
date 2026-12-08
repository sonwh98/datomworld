# Verification Pass r2: `dao.stream.flow` (`feat/dao-stream-flow`, base `cb3e42ae`)

Source stdout log: `collab/dao-stream/1796726585000-reviewer-dao-stream-flow-verify-r2.glm-5.4.stdout.log`
Reviewer: `glm` / `glm-5.4` (session-id `02c8cde9-06b7-4dd5-a550-09f3148673e5`, `--permission-mode bypassPermissions --disallowedTools "Edit,Write"`)
Verified at: `2026-12-08 18:03 +07` (`2026-12-08 11:03 UTC`)

## Summary & Verdict: `NOT READY`

All four targeted items from verify-r1 (**P2-1a**, **P2-1b**, **P2-1c**, and the **P3 `probe` `::drain-exhausted` activity tag**) are cleanly resolved in `src/cljc/dao/stream/flow.cljc` and covered by the three new regression tests in `test/dao/stream/flow_test.cljc`. Every host lane (CLJ, CLJS/Node, CLJD/Dart with assertion-count probe, Jolt), manifest gate, discovery gate, whole-tree JVM audit gate, `clj-kondo`, and `cljstyle` is green.

However, adversarial r2 probing under control-pass budgeting uncovered **one remaining P2 runtime correctness bug** in `step!` (`src/cljc/dao/stream/flow.cljc:1140-1147`) — plus a related P3 diagnostics omission for faults raised inside `settle-component` (`src/cljc/dao/stream/flow.cljc:1130-1148`):

- **New Blocking — P2 (`step!` returns `:busy? false` while ready-to-settle streams wait behind `:max-control-events-per-tick`, stalling `until-idle` drivers and causing `close!` to mis-settle clean/faulted flows as `:partial :interrupted`):**
  - Reproduces at **default budgets** (`:max-control-events-per-tick 16`) on a completely clean, fault-free 47-stream linear pipeline (`:app/z-i -> s1 -> :app/z-m -> s2 -> :app/z-o`) once earlier streams have already settled: when `s1` ends on step 3, `:app/z-m` (index 45) is immediately ready to settle while `control-scan` is at `20`; on step 4 `control-pass` scans indices `20..35` (all already settled, so `(:streams controlled) = (:streams rt)`), and `step!` returns **`:busy? false`** even though the control budget cut the pass short with `:app/z-m` ready to settle (`docs/design/dao.stream.flow.md:210-211`).
  - Driving `step!` until `(not (:busy? res))` permanently stalls at step 4 with `s1 :ended`, `s2 :active`, `:app/z-m nil`, `:app/z-o nil`.
  - Calling `flow/close!` exits its 64-step drain loop on step 4 (`drained? = true`), sees `evidence? = true`, interrupts `s2` with `:reason :interrupted` (`src/cljc/dao/stream/flow.cljc:1196-1212`), settles `:app/z-o` as **`{::flow/disposition :partial ::flow/reason :interrupted}`** instead of `:complete`, and returns **`::flow/ok`** on the first call (`docs/design/dao.stream.flow.md:422`).
  - The same defect also reproduces on the 5-stream faulting cycle under `:max-control-events-per-tick 1` when `:app/z-ab` sorts at index 4 (`[:app/a-i :app/b-ba :app/c-o1 :app/d-o2 :app/z-ab]`): `until-idle` stalls at step 2 with `B :active` and `:app/z-ab nil`, and `close!` interrupts `B`, permanently recording `:app/d-o2` and `:app/b-ba` as `:partial :interrupted` instead of `:partial :producer-fault`.

---

## P2-1a/b/c & P3 Status Table

| ID | Item | Status | Evidence (`file:line`) & Probe Results |
| --- | --- | --- | --- |
| **P2-1a** | Intra-SCC edge whose producers are all terminal under control-pass lag | **RESOLVED** | `settle-components` (`src/cljc/dao/stream/flow.cljc:1089-1097`) now requires live component producer to use quiescent `:blocked` arm. Regression test `terminal-cycle-producer-under-control-budget` (`test/dao/stream/flow_test.cljc:473-494`). |
| **P2-1b** | Faulted external producer & `:boundary :ingress` fault signal on shared cycle stream | **RESOLVED** | `settle-components` (`:1080-1085`), `settle-component` (`:1035-1069`), `shared-cycle-stream-propagates-producer-fault` (`:497-521`). |
| **P2-1c** | `:upstream-warning` propagation across live cycle members | **RESOLVED** | `settle-component` fixpoint (`:1035-1069`), `quiescent-cycle-preserves-upstream-warning` (`:524-550`), JVM probes for fault-downstream override, 3-stage cycle, and evicting ringbuffer gap all pass. |
| **P3 (probe)** | `probe` `::drain-exhausted` activity tag | **RESOLVED** | `src/cljc/dao/stream/flow.cljc:832-834` returns `:progress`. |

---

## Lanes Reproduced

| Lane | Command | Result |
| --- | --- | --- |
| **CLJ (JVM)** | `clojure -M:test -n dao.stream.flow-test` | **PASS** — 25 tests, 197 assertions, 0 failures, 0 errors |
| **CLJS (Node)** | Fresh shadow compile + `NODE_PATH=.../node_modules node target/node-tests.js` | **PASS** — 74 files, 73 compiled, 0 warnings; 24 tests, 193 assertions, 0 failures, 0 errors |
| **CLJD (Dart/Flutter)** | Offline pub shim under `target/r2-cljd-shim`: `cljd compile` + `cljd_agg.clj --only dao.stream.flow-test` + probe | **PASS** — `+24: All tests passed!`; `PASS_COUNT=193`, `FAIL_COUNT=0`, `THROW_COUNT=0` |
| **Jolt** | `jolt_test_runner.clj dao.stream.flow-test` | **PASS** — 24 tests, 194 assertions, 194 pass, 0 fail, 0 error |
| **J2 Manifest** | `bb test:jolt-j2-manifest` | **PASS** — 1 test, 16 assertions, 0 failures, 0 errors |
| **Node Discovery** | `bb check:node-discovery` | **PASS** — `Node discovery OK: 335 source files outside test/` |
| **clj-kondo** | `--lint` on `flow.cljc`, `flow_test.cljc`, `jolt_j2_lane.clj` | **PASS** — `errors: 0, warnings: 0` |
| **cljstyle** | `cljstyle check` on the 3 files | **PASS** — exit 0 |
| **Whole-tree JVM gates** | `yin.vm.store-write-audit-test`, `dao.host.gate-test`, `yin.vm.linker.layering-test`, `dao.jing.hash-registry-contract-test`, `dao.jing.cbor-conformance-test` | **PASS** — 50 tests, 7476 assertions, 0 failures, 0 errors |

---

## Remaining Blocking & Minor / Non-Blocking Items

### Blocking — P2

1. **`step!` returns `:busy? false` while ready-to-settle streams remain queued behind `:max-control-events-per-tick` (`src/cljc/dao/stream/flow.cljc:1140-1147`, impacting `close!` at `:1186-1214`).**
   - **Root cause:** `control-progress?` (`src/cljc/dao/stream/flow.cljc:1140-1145`) checks only `(not= (:streams controlled) (:streams rt))` and pending `:candidate-disposition` retries. When `(< (:max-control-events-per-tick budgets) (count control-order))` cuts `control-pass` short on a slice whose visited streams are all already settled or unready, `(:streams controlled)` equals `(:streams rt)` even if an unvisited stream `sid` in `control-order` already has all producers `terminal?` and all required `:signal` evidence (or an accepted closable `:disposition` still awaiting `:owner-closed?`).
   - **Recommended fix:** When `(< (:max-control-events-per-tick budgets) (count control-order))`, check the remaining unvisited stream IDs in `control-order` (in `settled`) for ready local control work — `(and (nil? (:disposition entry)) (nil? (:settlement-fault entry)) (every? terminal? (producers settled sid)) (or (nil? (:settlement-stream entry)) (:signal entry)))` or `(and (:disposition entry) (= :create (:mode entry)) (::closable? (:disposition entry)) (not (:owner-closed? entry)))` — and include that in `control-progress?` / `:busy?`. Also verify `close!` drain check if needed. Add regression tests covering both `until-idle` (`:busy?`) and `close!` under control-budget lag.

### Minor / Non-Blocking — P3

1. **`settle-component` stage faults are omitted from `step!` `:diagnostics` (`src/cljc/dao/stream/flow.cljc:1130-1148`).** Collect newly populated `(:fault stage)` maps from `settled` relative to `controlled` into `:diagnostics`.
2. Prior open P3s unchanged (`P3-2`, `P3-7`, `P3-8`, Jolt `25c3a8b7`).

## Cleanliness Proof

```
 M docs/design/dao.stream.flow.md
 M src/dev/jolt_j2_lane.clj
?? src/cljc/dao/stream/flow.cljc
?? test/dao/stream/flow_test.cljc
```
