# Adversarial Re-Review Request (R5): Earth/Moon → Unified `dao.star` v3 — Slices 0B1, 0C, and 0E

All 5 remaining findings and the test portability fix from your R4 `REQUEST_CHANGES` review (`collab/dao-star/1798712800000-reviewer-earth-moon-slices-0b1-0c-0e-r4.gpt-6.3-astra.stdout.log`) have been addressed on disk and verified against the full 11-namespace JVM test battery and standalone Gate 16 CLI.

Please re-review the updated files adversarially against the signed-off R7 plan (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`) and issue a verdict (`APPROVE` or `REQUEST_CHANGES`).

## Summary of R5 Fixes

1. **B2 (BLOCKER) — Driver restart restores authoritative occurrence history**
   - `src/cljc/dao/star/driver.cljc` (`make-driver`): When `:facts` satisfies `stream/IDaoStreamReader`, `make-driver` drains `:facts` from `oldest-cursor` and folds via `facts/index-step` to seed `:seen-occurrences` before any admission occurs. Also accepts optional `:seen-occurrences` and `:used-custody-grants` in driver config for write-only `:facts` media and grant-ledger restart reconciliation.
   - `test/dao/star/driver_mode2_test.cljc`: Extended `gated-writer` with `stream/IDaoStreamReader` and added the restart regression test (retire lineage `s1`, build replacement driver on the same `:facts` medium, establish `s2`, attempt to admit `s1` as `s2`'s hand-back successor -> rejected with `:reused-successor-token`, `folded-head` stays at `s2`).

2. **B3 (BLOCKER) — Concrete VM type, native layout, wait-set stream-id, and input/output role validation**
   - `src/cljc/dao/star/driver.cljc`:
     - `parked-ucf-machine?`: Requires `(satisfies? vm/IVM m)` (rejecting bare fabricated maps). Detects native de Bruijn kernels via `module/IModuleKernel` + `(:format (module/link-format m))` in `#{:yin.debruijn.code :yin.debruijn.register}` and requires BOTH `(map? (::holder-kernel/template m))` AND `(some? (:yin.vm.semantic.layout/space m))` (rejecting register/stack machines with native template/layout stripped); for semantic VMs requires `(nil? (::holder-kernel/template m))` and `(map? (:code m))`.
     - `valid-wait-set?`: Restricts `:reason` to `#{:next :put}`, validates continuation payload structure (`:format` in `#{:yin.debruijn.code :yin.debruijn.register}` + integer `:pc` for native; map/vector `:k` for semantic/ASTWalker), requires at least one `:next` wait entry, and verifies every `:next` `:stream-id` resolves in `:resources` to `identical? (:vm-in sess)` and every `:put` `:stream-id` resolves to `identical? (:vm-out sess)`.
     - `binds-session-streams?`: Verifies `vm-in` and `vm-out` are distinct, present in `:resources`, and that any `'in`/`'out` bindings in `:env`/`:free-env`/`:proc :env` resolve to `identical? vm-in` / `identical? vm-out` (rejecting reversed handles and unused-resource spoofing).
   - `test/dao/star/driver_mode2_test.cljc`: Added all 4 R4 adversarial probes (reversed `in`/`out` `await` continuation, foreign `:register` machine with unused session handles added, fabricated `{:store {} :wait-set [{:reason :nonsense :k false}]}` map, and `:register` machine with `::holder-kernel/template` / `::layout/space` stripped).

3. **B4 (BLOCKER) — Strict `true?` custody verifier contract**
   - `src/cljc/dao/star/driver.cljc` (`validate-custody-proof`): Replaced `(boolean ((:verify-custody-proof config) proof))` with `(true? ((:verify-custody-proof config) proof))` inside `try`/`catch`.
   - `test/dao/star/driver_mode2_test.cljc`: Added rejection tests for `(constantly {:ok? false})`, `(constantly {:ok? true})`, `(constantly :yes)`, `(constantly nil)`, and throwing verifiers.

4. **M2a (MAJOR) — Unified terminal/gap observation and begin exchange authority**
   - `src/cljc/dao/star/driver.cljc`:
     - Replaced `cancel-terminated-pending-egress!` with `observe-ingress-terminals!`, which immediately calls `(forget! driver s)` and returns `:gapped` on `(:gap? r)` from `lease/drain`, and otherwise strips matching `:terminal` keys from `:pending-egress`, `:pending-inputs`, and `:staged-superseded`.
     - Wired `observe-ingress-terminals!` into `drain-pending-egress!`, `cancel-export-checked!` (before `select-replayable-pending!`), and `publish!` (before replying to `request` and settling `:staged-superseded`).
     - Updated `flush-begin!` to create and retain a `:begin-agent` when `:exchange-lease` is configured, and updated `exchange-authority-valid?` to re-verify `:begin-agent` on retry (dropping queued chunk/end on lapse, gap, or past-bound).
   - `test/dao/star/driver_mode2_test.cljc`: Added regression tests for terminal arriving immediately before `cancel-export-checked!`, superseded exchange terminating while winning `:facts` commit is blocked, leased `flush-begin!` lapsing before unblock, and ingress ring-buffer gap fencing a blocked subscription before queued egress drains.

5. **M2b (MAJOR) — Aggregate overflow preserves complete HTTP framing**
   - `src/cljc/dao/star/driver.cljc`:
     - Added `can-queue-exchange?` and checked it BEFORE starting a new HTTP response in `answer-checked!`, `flush-begin!`, `publish!` (halted), and `flush-subscriptions!`.
     - In `answer-checked!` and `emit-or-queue-exchange!`, any response that has already emitted `:http/head` sets `:partial-head-sent? true` so its remaining `:http/chunk`/`:http/end` are never discarded by aggregate overflow.
     - In `flush-subscriptions!`, an overflowed subscription remains in `:sub-staged` (recording `:pending-egress-overflow`) so once capacity frees up it emits a complete `[:http/head :http/chunk]` rather than an orphan `:http/chunk`.
   - `test/dao/star/driver_mode2_test.cljc`: Extended `:max-pending-exchanges 1` tests through recovery for both one-shot HTTP replies (no orphan `:http/head`) and subscriptions (stays staged, then emits complete `[:http/head :http/chunk]` after recovery).

6. **Portability (`test/dao/star/driver_mode2_test.cljc`)**
   - Replaced bare `clojure.lang.ExceptionInfo` in `thrown-with-msg?` with `#?(:cljd Object :cljs js/Error :jolt Exception :clj clojure.lang.ExceptionInfo)`.

## Verification Results

1. **Full 11-Namespace JVM Test Battery** (`clojure -M:test`):
   - Result: **Ran 150 tests containing 2821 assertions. 0 failures, 0 errors.**
2. **Standalone JVM Gate 16 CLI**:
   - Result: Exit 0 (`No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected`).
3. **Babashka Gate 16 CLI & Cross-Target Checks**:
   - Please verify `bb -f src/dev/check_no_cart_dep.clj` (and CLJS/CLJD test lanes if available in your environment).

## Files Modified in R5
- `src/cljc/dao/star/driver.cljc`
- `test/dao/star/driver_mode2_test.cljc`
