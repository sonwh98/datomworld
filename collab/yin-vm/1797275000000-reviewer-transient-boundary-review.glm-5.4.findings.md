Completed-GMT: 2026-12-14 21:32:12 GMT
Completed-Local: 2026-12-15 04:32:12 +0700 (+07)

## Review: agy transient-boundary patch (`transient-boundary-agy`, base `0c0c96e4`)

**Not ready to commit.** I found no §3 violation in the hot loops and M1–M3 are implemented as specified, but two verification gaps block landing:
- Every W4 row in the sweeps ran the untouched `step1` path, so the new `run-fuel` has never been benchmarked.
- Most of the contract's required test suites were not run on this patch.

Static only, as instructed: no suites or benchmarks were run. The archived patch is byte-identical to the worktree diff for both source files, and `step1` is untouched (one insertion hunk per file plus the `run-scheduler` body). I recomputed all 630 agy sweep rows against the round-2 baseline and cross-checked the deepseek and qwen sweep logs.

### Review questions

**1. §3 invariants: hold on every return path I traced.**
- **Escapes:** every exit does a full `hot-snapshot` or explicit `assoc` before the state leaves the loop. Non-parking effects freeze nothing; a parking effect freezes once, through a lazily built payload (`register.cljc:1006-1043`, `stack.cljc:974-1019`). No `ex-data` carries a transient, and `frames` is never made transient.
- **Multi-shot:** capture puts the frozen `pk`/`ps` in the payload and continues on a fresh `(transient pk)`. That is safe on all four hosts:
  - JVM 1.12.4: `transient` copies root and tail up front (checked with `javap`).
  - CLJS: `tv-editable-root` / `tv-editable-tail`.
  - ClojureDart: `core.cljd:3971-3973`, copy-on-write at `4411-4416`.
  - Jolt: the source vector is an untouched base (`host/chez/transients.ss:5-12`).
- **Step vs run:** `step1` is unchanged, and the `hot-*-restore` functions match `register-restore` / `stack-restore` field for field. Only the JVM paths the orchestrator ran have test evidence (finding P1-b).

**2. Mechanism fidelity: yes, statically.**
- No `step1` call, `into []`, `subvec` or `vec` exists in the added regions.
- Fuel exit, capture, park and FFI are one or two `persistent!` calls; stack FFI truncates and freezes instead of taking a `subvec` (`stack.cljc:1028`).
- The only persistent-path fallbacks are a GC-triggering `cell/new` and `:resume`.
- The fuel boundary is unmeasured, because of finding P1-a.

**3. The four named holes are not present.**
- **Sparse or non-integer register ids:** the register file stays the dense vector base already uses (`register.cljc:159`, `313`). There is no map-to-vector conversion to get wrong.
- **Fuel-exit mid-effect:** the fuel check is at the loop head. A frozen-but-not-parked `k` is re-wrapped (`register.cljc:1041`, `stack.cljc:1011-1015`).
- **`:park` after `:current-continuation`:** capture continues on fresh transients (`register.cljc:1428-1437`, `stack.cljc:1406-1418`).
- **Window-size mismatch on resume:** restore rebuilds from the capture site's body and never reuses the caller's file.

**4. Node register W5 (0.90×) is real in-process, but about 0.94–0.95× after drift.**
- **Separation is complete:** agy samples span 6.737–8.253 ms (median 7.100), baseline 6.352–6.654 ms (median 6.393). All 49 pairwise comparisons are slower. On JVM (33/49) and Dart (24/49, both sides 5.8–10.7 ms) it is parity within noise.
- **The miss predates M1–M3:** round 2's own register candidate was 0.983× at 6.505 ms; this patch is 7.100 ms.
- **Most likely mechanism:** register W5 is not loop-bound. It costs 7.6–8.3× the stack kernel's W5 for the same guest program on all three runtimes. The register restore runs `effects/continuation-defect` on each of the three resumes per execution (`register.cljc:502`, `1128`), which re-hashes and re-validates the code space (`debruijn_register_effects.cljc:294-301`). `stack-restore` runs no such check. The patch leaves that cost untouched, so there is little for the hot loop to win in W5. This is inference, not a profile.
- **Test:** time `hot-register-restore` separately, and run once with `--trace-deopt` to rule out deopt churn in the 2.4×-larger loop function.

**5. Landing readiness: blocked by coverage, W4 data and a JVM decision** (findings below).

### Findings

**P1 | `test/yin/vm/bench_runner.cljc:340,350`; `.shadow-cljs/builds/vm-bench/dev/out/cljs-runtime/yin.vm.bench_runner.js:753`; mob record `:42-43` | W4 rows are control rows; `run-fuel` is unbenchmarked.**
- **Evidence:** `-main` calls `run-workloads {}`, so register/stack W4 fall back to `step-slice` through the untouched `step1`. The compiled Node bundle confirms it. 240 slices of 5000 instructions cannot cost several times the unsliced run:

| Runtime | Kernel | agy W1 (ms) | agy W4-W1-5000 (ms) | Baseline W4-W1-5000 (ms) |
|---|---|---:|---:|---:|
| Node | register | 376.7 | 1799.4 | 1723.1 |
| Node | stack | 445.3 | 2340.7 | 2206.6 |
| Dart | register | 325.7 | 1694.9 | 1769.7 |
| Dart | stack | 350.4 | 1868.1 | 1944.6 |
| JVM | register | 706.3 | 622.2 | 620.3 |
| JVM | stack | 868.4 | 807.9 | 786.8 |

- Round 2's `run-fuel` candidate measured 656.9 ms on the Node register row. All 18 register/stack W4 cells across the lanes track that runtime's semantic-control drift. The same applies to all three lanes and both runtimes with logs.
- **Consequences:** the record's "W4 residual… per-slice park/resume round-trips" is unsupported. The `verify` probe's `:pure-step-vs-fuel` and `:fuel-snapshot` checks were also vacuous, so fuel-exit state equality is untested. The upside is that `IVM/step` performance is confirmed unchanged.
- **Fix:** re-sweep with `(run-workloads {:register register/run-fuel :stack stack/run-fuel} "all" nil)` on each runtime, and with the same map for `verify`. Then correct the record.

**P1 | `collab/yin-vm/1797261830000-engineer-transient-boundary-mob.agy.findings.md:8` | Contract gates not run on this patch.**
- **Evidence:** only `register-test` 29/116 and `stack-effects-test` 30/203 on JVM, plus the verify probes and sweeps, are evidenced. "All required JVM test namespaces … passed" is a truncated, quota-killed narrative with no retained output.
- **Not evidenced:**
  - JVM: `debruijn-test`, `stack-test`, `stack-parity-test`, `parity-test`, `continuation-invoke-test`, and `store-write-audit-test` (a §3 non-negotiable).
  - The new `transient_boundary_test` on any runtime other than the lane's claim.
  - Node `register-test` and `stack-effects-test`, the Dart suites, kondo/cljstyle.
  - Jolt entirely.
- **Fix:** run the full list before any merge decision. Statically, Jolt should load: it reads `:clj` branches (`jolt/host/chez/reader.ss:1231-1251`) and its `into` uses the same `IEditableCollection` check. For vectors over 32 elements, Jolt `assoc!`/`pop!` are persistent path copies (`transients.ss:342-355`), so Jolt performance is unknown.

**P2 | `register.cljc:1147-1469`, `stack.cljc:1119-1453`; mob record `:19`, `:38-41`, `:69` | JVM compute is an 8–18% regression, not parity.**
- **Evidence:**
  - Register W1/W2/W3 are 0.839/0.892/0.914× and stack 0.816/0.858/0.829×. The semantic control on the same run is 0.971/0.992/0.975×.
  - The record's "NO mob lane's compute loop beat the JVM persistent baseline" is contradicted by its own row 19 and CSVs: qwen's stack kernel is 2.65/2.91/2.63× on JVM with W5 1.042×.
  - "Resolved-by-leader: agy's register JVM is 0.84×" describes a 16% regression as a resolution.
- **Why it matters:** the leader choice trades JVM for Node/Dart, and that trade needs an owner or Architect decision. It also fails the mob's own criterion (W1–W4 keep their gains) on JVM.
- **Hypothesis (unverified):** the single-method loops (326 and 338 lines, versus round 2's ~135) exceed HotSpot's 8000-bytecode `HugeMethodLimit` and run interpreted. Loop size and JVM outcome move together across lanes, with one exception.
- **Fix:** run JVM W1 once with `-XX:-DontCompileHugeMethods`. If W1 drops to roughly 300 ms, split the opcode arms into helper fns and re-sweep. Otherwise get explicit acceptance of the regression and correct the record.

**P2 | `register.cljc:998-1003`, `1248-1260`, `1616-1618`; `stack.cljc:966-971`, `1221-1235`; versus `engine.cljc:2704-2714` | GC guard is a hand-copied predicate over stale state.**
- **Evidence:** inside the loop, `state`'s `:pc`, `:frames`, `:registers`, `:continuation` and `:value` are stale, yet `state` is passed to `engine/handle-effect`. `gc-roots` reads those exact fields. Safety rests on `gc-will-collect?` matching `count-allocation` and the two allocating arms (`engine.cljc:2819-2824`, `2849-2862`) exactly. It does today. Any new allocating effect or handler that reads those fields would silently sweep live cells. The same staleness would make `:effect` telemetry snapshots wrong if these kernels ever carry telemetry.
- **Fix:** add one `engine/allocation-collects?` used by `count-allocation` and both kernels, plus a comment stating the stale-field contract at the loop entry.

**P2 | `collab/yin-vm/transient-boundary-mob-sweeps/agy/agy-node.log` | The round-2 Node baseline is stale by about 5%.**
- **Evidence:** all three lanes' Node semantic controls are 0.945–0.963×. Drift-corrected, agy register W5 is about 0.94× and compute is 4.1–4.9×.
- **Fix:** re-run the Node baseline interleaved with any further sweep.

**P3 | mob record `:13-14`, `:20`, `:37`, `:65` | Record inaccuracies.**
- **Evidence:**
  - agy Dart controls are 0.989–1.028×, not "3–5% pessimistic"; Node is 3.8–6.6%.
  - "Node compute 4.4–4.8×" is 3.87–4.79× raw.
  - "W5 ≥1×" is false for register (Node 0.90×; JVM and Dart are parity within noise).
- **Fix:** correct these with the W4 re-sweep.

**P3 | `register.cljc:490` vs `:1125`; `stack.cljc:528` vs `:1066` | Two live implementations of each restore protocol.**
- **Evidence:** `IVM/step` uses one and `vm/run` the other, with no test asserting they agree.
- **Fix:** make the originals delegate to the hot versions, or add an equivalence test. `hot-image-id` and `hot-body-of-pc` likewise duplicate existing helpers.

**P3 | `test/yin/vm/debruijn/transient_boundary_test.cljc:167-177` | Test gaps.**
- **Evidence:** `run-with-fuel` asserts only transient-freeness per slice, not state equality against stepping. There are no tests for `:park`→`:resume`, tail host-fn `:return-result` park/resume, the FFI two-step, or a `require` that parks through the lazy builder. Nothing covers fuel-exit state equality.
- **Fix:** add per-fuel snapshot checks (1, 2, 3, 50) and those scenarios, and run the file on Node and Dart.

**P3 | `.flutter-plugins-dependencies` | Generated file left modified in the worktree.**
- **Evidence:** it points at the worktree-local pub cache. It is not in `candidate.patch`.
- **Fix:** revert before committing.

### Closing

The patch is **not ready to commit**. The mechanism design is sound and I found no correctness defect by inspection, but it should not land as "an optimization with known JVM parity" until:
1. The full gate list runs green: JVM, Node, Dart, kondo/cljstyle, and Jolt at least load and its focused suites.
2. W4 is re-measured through `run-fuel` and the record is corrected.
3. The JVM regression is either fixed or explicitly accepted by the owner or Architect, with qwen's JVM stack result in view.
4. The GC predicate is unified and the generated file is reverted.

Node (4.1–4.9×) and Dart (5.1–5.7×) gains with stack W5 at 1.11–1.34× make this worth landing once those conditions hold.
