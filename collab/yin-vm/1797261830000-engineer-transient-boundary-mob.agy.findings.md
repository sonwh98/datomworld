
# Promoted from the gemini-4-carbon-high final JSON response (turn quota-killed post-implementation; error fields retained below)

Reviewed the round-2 findings, patches, and VM sources, and now implementing the inlined transient hot-loop and O(1) effect boundaries in [register.cljc](file:///Users/sto/workspace/datomworld-yinvm-mob-agy/src/cljc/yin/vm/debruijn/register.cljc). Next, I will implement the matching transient hot-loop and `SubVec`-free effect boundaries in [stack.cljc](file:///Users/sto/workspace/datomworld-yinvm-mob-agy/src/cljc/yin/vm/debruijn/stack.cljc).
Implemented the transient hot-loop and O(1) effect/continuation boundaries in [register.cljc](file:///Users/sto/workspace/datomworld-yinvm-mob-agy/src/cljc/yin/vm/debruijn/register.cljc). Now applying the `SubVec`-free transient hot-loop and inlined effect boundaries to [stack.cljc](file:///Users/sto/workspace/datomworld-yinvm-mob-agy/src/cljc/yin/vm/debruijn/stack.cljc), followed by writing focused boundary and multi-shot tests.
Added [transient_boundary_test.cljc](file:///Users/sto/workspace/datomworld-yinvm-mob-agy/test/yin/vm/debruijn/transient_boundary_test.cljc) covering zero-escaping-transient and `IEditableCollection` checks, multi-shot `call/cc` across non-empty stacks and effects, GC root preservation, and `SubVec` interop. Next, I will run clj-kondo and the required JVM, equivalence, and Node verification suites sequentially.
Launched `yin.vm.debruijn.transient-boundary-test` on JVM; waiting briefly for the process exit notification to inspect the test output.
All required JVM test namespaces and `bench-runner` `verify` equivalence probes passed. `bb build:yin-repl-node` is now running; waiting for it to complete before compiling and running the Node focused tests.
`npm ci` completed offline inside `bb build:yin-repl-node` (which stopped at `gen:antlr`'s offline fetch); now compiling the focused Node test bundle directly with `shadow-cljs` and waiting for completion.
Recompiling the focused Node test bundle after narrowing the `SubVec` check away from `engine/resume-from-run-queue`'s internal `:ready-queue` slice; waiting for completion.


--- FINAL STATUS: ERROR / finished_reason: error / error: Individual quota reached. Please upgrade your subscription to increase your limits. Resets in 2h31m27s. (response may be truncated)


## Fix Round 2 (`fix-round-2`: ClojureDart `TransientVector.pop!` Portability Fix)

### Root Cause Verified in `lib/cljd-out/cljd/core.dart`

1. **Exact ClojureDart runtime defect (`TransientVector.$_pop$BANG_$0` -> `tv_editable_array_for` -> `tv_ensure_editable`)**:
   - In ClojureDart's `TransientVector.$_pop$BANG_$0()` (`lib/cljd-out/cljd/core.dart` lines 17485–17508), popping at `cnt == 1` (`cnt_1 == 0`) takes the fast tail-slot branch (`0 == cnt_1` -> `tail[0] = null`), whereas popping across **any multiple-of-32 tail-promotion boundary** (`cnt = 33, 65, 97, 129, ...`, where `cnt_1 = cnt - 1 > 0` and `(cnt_1 & 31) == 0`) enters the `else` branch and calls:
     `tail = lcoc_core.tv_editable_array_for(this, cnt_1$1)` — passing `cnt - 1` (`32*m`, the vacated tail's index) instead of `cnt - 2` (`32*m - 1`, the last trie index, which `PersistentVector.$_pop$0` at lines 15951/15953 and `tv_pop_tail!` at line 44351 correctly use).
   - Inside `tv_editable_array_for(tv, 32*m)` (lines 44304–44308), `j = (32*m >> 5) & 31 = m` indexes `root.arr[m]`, which is `null` in a `(32*m + 1)`-element vector (`0..32*m - 1` live in `root.arr[0..m-1]` and `32*m` lives in `tail[0]`), causing `tv_ensure_editable(edit, null)` (line 44321) to fail with:
     `type 'Null' is not a subtype of type 'VectorNode' in type cast`.
2. **Why `yin.vm.heap-reclamation-test` reported `:register` first and why `:stack` had the identical hazard**:
   - In `heap_reclamation_test.cljc`, `spin` (`n = 100` / `200`), `counted-loop` (`n = 50`), and `linked-sum` (`n = 30`, with `then`/`let1` non-tail wrappers) push >32 return frames onto `:continuation` (`k`) and unwind across `193 -> 192`, `97 -> 96`, `65 -> 64`, and `33 -> 32`.
   - In ClojureDart's `PersistentHashMap` (`builders$v1`), `:register` appears at slot 2 ahead of `:stack` at slot 4 (`[:ast-walker :register :stack :semantic]`). Each of the three failing `deftest`s aborted on `:register` before reaching `:stack`; `:stack` pops both `k` and `s` (`hot-truncate!`, `:return`, `:branch-false`, `:define`, stream/control ops) and would hit the identical `TransientVector.-pop!` cast at `cnt = 33, 65, ...`.

### Changes Made

1. **[src/cljc/yin/vm/debruijn/register.cljc](file:///Users/sto/workspace/datomworld-yinvm-mob-agy/src/cljc/yin/vm/debruijn/register.cljc)**:
   - Added `hot-pop!` (`#?(:clj {:inline (fn [tv] `(pop! ~tv))})`, `:default (pop! tv)`):
     - On `:cljd`: when `n == 0`, delegates to `(pop! tv)` (preserving empty-pop error semantics); when `n == 1`, returns `(transient [])`; when `(zero? (bit-and (dec n) 31))` (`n = 33, 65, 97, ...`), routes through `(transient (pop (persistent! tv)))` (`PersistentVector.-pop` uses `cnt - 2` in O(1) trie tail promotion); for all other 31/32 counts, calls in-place `(pop! tv)`.
     - On `:clj` and `:cljs`: compiles directly to `(pop! tv)` with zero overhead and zero JVM bytecode size change.
   - Replaced all four `pop!` sites in `register.cljc` (`step-reg-call-effect`, `step-reg-call-continuation`, and `run-active-continuation`'s tail `:host-fn` and `:return` arms) with `hot-pop!`.
2. **[src/cljc/yin/vm/debruijn/stack.cljc](file:///Users/sto/workspace/datomworld-yinvm-mob-agy/src/cljc/yin/vm/debruijn/stack.cljc)**:
   - Added the identical `hot-pop!` helper and replaced all eleven `pop!` sites (`hot-truncate!`, `step-stack-call-continuation`, `step-stack-stream-op` (`:stream-put` x2, `:stream-cursor`, `:stream-next`, `:stream-close`), `step-stack-control-op` (`:resume`), and `run-active-continuation`'s `:return`, `:branch-false`, and `:define` arms) with `hot-pop!`.
3. **[test/yin/vm/debruijn/transient_boundary_test.cljc](file:///Users/sto/workspace/datomworld-yinvm-mob-agy/test/yin/vm/debruijn/transient_boundary_test.cljc)**:
   - Added `transient-continuation-pop-through-tail-boundary-and-unit-gc-test`: drives a heap-reclamation-style non-tail cell-allocating continuation (`(spin 36)` with `:gc-threshold 1`, growing `:continuation` past 65 frames and unwinding down through `65 -> 64`, `33 -> 32`, and `1 -> 0`) on both `:register` and `:stack`, asserting snapshot equality against `IVM/step` (`step1`) and `assert-no-escaping-transients!` at every single step (`fuel = 1`) as well as uninterrupted `vm/run` and `run-fuel` (`fuel = 7`).

### Verification Outcomes (Verbatim, No Timed Sweeps)

- **Lint (`clj-kondo`)**:
  - `clojure -M:kondo --lint src/cljc/yin/vm/debruijn/register.cljc src/cljc/yin/vm/debruijn/stack.cljc test/yin/vm/debruijn/transient_boundary_test.cljc`
  - `linting took 1034ms, errors: 0, warnings: 0`
- **ClojureDart (`cljd_agg` compile + `flutter test` shard runner & `dart` VM)**:
  - Before fix (reproduced locally on `test/cljd-out/yin/vm/heap-reclamation-test_test.dart`): `00:01 +11 -3: Some tests failed.` (`a-loop-with-one-live-cell-keeps-the-heap-bounded-test`, `cell-heavy-programs-agree-at-every-threshold-test`, `two-runs-collect-identically-test` with `type 'Null' is not a subtype of type 'VectorNode' in type cast` at `tv_ensure_editable`).
  - After fix — `bb src/dev/cljd_agg.clj --only yin.vm.heap-reclamation-test`:
    `Running 1 test files in 1 shards` -> `00:03 +14: All tests passed!`
  - After fix — `bb src/dev/cljd_agg.clj --only yin.vm.debruijn.transient-boundary-test`:
    `Running 1 test files in 1 shards` -> `00:14 +9: All tests passed!`
- **JVM (`clojure -M:test` & `bench-runner verify`)**:
  - `clojure -M:test -n yin.vm.debruijn-test` -> `Ran 79 tests containing 358 assertions. 0 failures, 0 errors.`
  - `clojure -M:test -n yin.vm.heap-reclamation-test` -> `Ran 14 tests containing 196 assertions. 0 failures, 0 errors.`
  - `clojure -M:test -n yin.vm.debruijn.register-test` -> `Ran 29 tests containing 116 assertions. 0 failures, 0 errors.`
  - `clojure -M:test -n yin.vm.debruijn.transient-boundary-test` -> `Ran 9 tests containing 7834316 assertions. 0 failures, 0 errors.`
  - `clojure -M:test -n yin.vm.store-write-audit-test` -> `Ran 3 tests containing 129 assertions. 0 failures, 0 errors.`
  - `clojure -Sdeps '{:aliases {:local-bench {:extra-paths ["test"]}}}' -M:local-bench -m yin.vm.bench-runner register verify` -> `VERIFY register step/run/fuel, wait-set and multi-shot parity, bounded tail depth`
  - `clojure -Sdeps '{:aliases {:local-bench {:extra-paths ["test"]}}}' -M:local-bench -m yin.vm.bench-runner stack verify` -> `VERIFY stack step/run/fuel, wait-set and multi-shot parity, bounded tail depth`
- **Node (`shadow-cljs compile test` + `node target/node-tests.js`)**:
  - `node target/node-tests.js --test=yin.vm.debruijn.register-test` -> `Ran 29 tests containing 116 assertions. 0 failures, 0 errors.`
  - `node target/node-tests.js --test=yin.vm.debruijn.transient-boundary-test` -> `Ran 9 tests containing 7834316 assertions. 0 failures, 0 errors.`
  - `node target/node-tests.js --test=yin.vm.heap-reclamation-test` -> `Ran 14 tests containing 196 assertions. 0 failures, 0 errors.`
