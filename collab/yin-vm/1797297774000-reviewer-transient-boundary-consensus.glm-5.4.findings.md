Completed-GMT: 2026-12-15 02:05:50 GMT
Completed-Local: 2026-12-15 09:05:50 +0700 (+07)

## Consensus follow-up: agy fix-1 dispositions

**The fix-1 patch is ready to commit once three mechanical items are done.** I found no new correctness issue in the split loops or the shared `engine.cljc` diff. Two of your statements do not hold as written: the agy2 CSVs are not at the collab path, and the Flutter file is modified again.

What I verified directly, without running anything:
- The `engine.cljc` diff, both restructured loops, the delegations and the harness diff.
- All 630 agy2 sweep rows against the round-2 baseline.
- `step1` text and the `IVM` protocol methods are byte-identical to HEAD in both kernels.

What I take on your word: every suite result, kondo and the Jolt runs. No output for them is retained in the worktree (see P1-b).

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| P1-a W4 never exercised `run-fuel` | **Confirmed fixed** | `test/yin/vm/bench_runner.cljc:340-347` defaults the `run-fuel` slicers for all three VMs; the compiled Node bundle shows the same (`yin.vm.bench_runner.js:516-524`). agy2 W4-W1-5000 is now within 0.4–18% of W1 (was 4.8–5.3×); W4 cells are 3.56–8.07×. | Copy `target/bench-mob/agy2-{jvm,node,dart}.log` into `collab/yin-vm/transient-boundary-mob-sweeps/agy/`. The record (lines 39-40, 67-68) and your prompt cite that collab path, but the files exist only under gitignored `target/`. |
| P1-b gates not evidenced | **Closed on your word** | The engineer's fix-1 stdout is 3 error lines and the findings file has no fix-1 section. No "Ran N tests" output exists under `target/` or `collab/`. | Archive the verbatim gate output (re-run with `tee`, or paste yours) before commit. |
| P2 JVM regression / HugeMethodLimit | **Confirmed fixed** | agy2 JVM: register W1 146.4 ms (4.05×), stack W1 157.7 ms (4.49×), versus 706/868 ms pre-fix. The loops are now 161 and 141 lines. The record's JVM, W5 and W4 errors are corrected. | None. |
| P2 GC predicate | **Confirmed fixed** | `engine.cljc:2704-2733`: the predicate is text-identical to the old inline check, and the non-collect branch is unchanged. `count-allocation` has exactly two callers (`engine.cljc:2839`, `2872`), both in `allocating-effects`. Kernels use the shared 2-arity form (`register.cljc:1070`, `stack.cljc:1106`); stale-field comments at `register.cljc:1316` and `stack.cljc:1358`. | P3 below. |
| P2 Node baseline drift | **Noted, improved** | agy2 Node semantic controls are 0.963–0.980× (was 0.945–0.963×). Register W5 is 6.754 ms, 0.947× raw and about 0.97× corrected. It is still a real loss: fix-1 minimum 6.697 ms is above baseline maximum 6.654 ms. | Follow-up as recorded. |
| P3 record, duplication, tests, Flutter file | **Fixed except the Flutter file** | The test file adds all five requested scenarios (lines 307-539). `hot-payload` now uses `effects/image-row`. One restore implementation per kernel. | `.flutter-plugins-dependencies` is modified again (mtime 08:01:29, re-dirtied by the Dart sweep). Revert before commit. |

### Split and boundaries
- **Boundaries intact:** every helper is the earlier inline code moved verbatim into a function, plus a carrier. `hot-run-effect`, `hot-payload`, park, FFI and the GC fallback are unchanged.
- **Carriers non-escaping:** `RegStep` (`register.cljc:857`) and `StackStep` (`stack.cljc:938`) are created only by boundary helpers and unpacked on the next line. I checked all 15 construction sites against the loop's field order.
- **Hot helpers allocation-free:** compute, closure-call, host-call and return arms `recur` directly. `invoke-*-host-fn` calls directly for up to four args; callee registers are built as a transient.
- **All 23 opcodes per kernel** are still covered.

### New observations
- **P2 | Jolt and Dart coverage is thinner than "closed" suggests.**
  - The four Jolt namespaces are not register/stack-specific; the hot loops are reached there only through `parity-test` and `continuation-invoke-test`.
  - Not run on Jolt: `register-test`, `stack-effects-test`, `stack-parity-test`, `store-write-audit-test` and the new test file.
  - Dart ran only the harness `verify`; the new test file has run on JVM only.
  - Jolt timing is unmeasured because the harness clock throws on `:jolt`.
  - Risk is low: Jolt transient vectors of 32 elements or fewer edit in place, and larger ones cost the same per write as the baseline.
  - Action: run the kernel suites on Jolt and Dart, or record an explicit owner waiver.
- **P3 | JVM W4 pays per-instruction boxing.** Allocation rises by 36–38 MB/run (register) and 65–69 MB/run (stack) at fuel 500 and 5000, independent of slice count. That fits `(when fuel (dec fuel))` boxing one `Long` per instruction. Action: primitive `fuel`/`pc` loop locals in a follow-up.
- **P3 | `allocating-effects` is still a by-convention set.** A third `count-allocation` caller added without updating it would reintroduce the stale-root sweep. Action: add the reciprocal sentence to `count-allocation`'s docstring and a GC test for `:cell/new-provenance`.
- **P3 | Contract note for the commit message.** `step1`'s callees changed: `body-of-pc`, `return-transition` and `write-back` in register; `row-at` and `stack-restore` in stack. They now share the transient helpers with the hot loop, so step-versus-run no longer independently checks restore and return logic. The parity suites and the persistent `ffi-call`/`run-effect` paths remain the reference.
- **P3 | Record wording.**
  - The pre-fix W4 rows were control rows on untouched `step1`, not "an interpreted-loop artifact" (record lines 53-54; line 56 is correct).
  - Control drift is listed in mixed directions. In baseline/fix-1 terms on W1–W3 it is 1.022–1.036× on JVM, 0.963–0.980× on Node and 1.000–1.018× on Dart. JVM ratios are therefore about 2.7% optimistic and Node about 2.6% pessimistic.
  - Two cells differ from my recomputation: Node register W5 is 0.947× (record 0.943×) and JVM register W4-W2-50 is 3.56× (record 3.54×). Immaterial.
- **P3 | `candidate.patch` omits the new test file**, because it is untracked. `git add` it explicitly.

### Commit readiness
Ready to commit after:
1. The agy2 CSVs are archived to the collab path.
2. `.flutter-plugins-dependencies` is reverted.
3. `test/yin/vm/debruijn/transient_boundary_test.cljc` is staged.
4. The verbatim gate output is archived.

I also recommend the Jolt and Dart kernel suites, or a recorded owner waiver for them and for Jolt timing.
