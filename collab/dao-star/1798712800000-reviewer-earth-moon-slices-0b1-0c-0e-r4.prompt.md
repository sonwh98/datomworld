# Adversarial Re-Review Request (R4): Earth/Moon → Unified `dao.star` v3 — Slices 0B1, 0C, and 0E

All 6 remaining findings from your R3 `REQUEST_CHANGES` review (`collab/dao-star/1798712700000-reviewer-earth-moon-slices-0b1-0c-0e-r3.gpt-6.3-astra.stdout.log`) have been addressed on disk and verified against the full 11-namespace JVM test battery and standalone Gate 16 CLI.

Please re-review the updated files adversarially against the signed-off R7 plan (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`) and issue a verdict (`APPROVE` or `REQUEST_CHANGES`).

## Summary of R4 Fixes

1. **M4 (MAJOR) — Pinned `:cljd` reader features independent of host `:clj`**
   - `src/dev/check_no_cart_dep.clj`: Changed `:cljd` `:features` from `#{:cljd :clj}` to `#{:cljd}` (keeping `:jolt` at `#{:jolt :clj}`).
   - `test/dev/check_no_cart_dep_test.clj`: Updated Jolt target assertions and added the negative `#?(:clj [clojure.string] :cljd [dao.star.cart] :default [clojure.string])` regression fixture verifying `:cljd` catches the forbidden `:cljd` branch while `:clj` and `:jolt` do not.

2. **B2 (BLOCKER) — Global occurrence uniqueness across lineages & atomic state commit before fallible callbacks**
   - `src/cljc/dao/star/driver.cljc`:
     - Moved `:seen-occurrences` to driver-wide state initialized in `make-driver` (updated in `begin!`, `publish!`, and `admit-successor!`, never cleared on `retire!`) so `admit-successor!` enforces global occurrence uniqueness matching `facts/index-step` across both active and retired sibling lineages.
     - In `admit-successor!`, atomically commit `:seen-occurrences`, `:used-custody-grants`, `:latest`, cleared Mode 2 state, and installed continuation in one `update-driver!` call BEFORE calling `select-replayable-pending!`, diagnostics, or peer projection.
     - Wrapped `:on-diagnostic` callback invocation in `record-diagnostic!` in `try`/`catch` so a throwing observer cannot abort state installation or split `:facts` from driver `:latest`.
   - `test/dao/star/driver_mode2_test.cljc`: Added regression tests for two-lineage occurrence collisions (active and retired sibling lineage) and a throwing `:on-diagnostic` callback during `admit-successor!`.

3. **B3 (BLOCKER) — Structural, wait-set, and session-stream binding validation on hand-back continuations**
   - `src/cljc/dao/star/driver.cljc`:
     - Added `valid-wait-set?` (requires non-empty sequential wait-set of maps with keyword `:reason` and either non-nil `:k` for semantic/ASTWalker VMs or keyword `:format` + integer `:pc` for de Bruijn `:stack`/`:register` VMs) and `binds-session-streams?` (`identical?` check for both `:vm-in` and `:vm-out` in `:resources`).
     - Strengthened `parked-ucf-machine?` (checks `:store` map, `valid-wait-set?`, `binds-session-streams?`, and native `::holder-kernel/template` + `:yin.vm.semantic.layout/space`) and `parked-await-result?` (checks `:type :dao.await/result`, `:vm` `:blocked?`, `:store`, `valid-wait-set?`, `binds-session-streams?`).
     - Preserved `:not-parked` vs `:invalid-continuation` distinction in `validate-handoff-continuation`.
   - `test/dao/star/driver_mode2_test.cljc`: Added negative tests for fake `{:blocked? true :wait-set [:bad]}` maps and genuine parked `:semantic`, `:register`, and `dao.await` continuations bound to unrelated streams, while preserving full 3-kernel (`:semantic`, `:stack`, `:register`) and `:result` sequential 10 -> 17 -> 18 hand-back tests.

4. **B4 (BLOCKER) — Fail-closed custody verification, authorized-holder, and anti-replay**
   - `src/cljc/dao/star/driver.cljc`:
     - Hardened `validate-custody-proof` to require matching `:dao.star/lineage`, `:yin.k/occurrence`, non-nil `:dao.lease/lease` and `:dao.lease/holder`, `:yin.k/kind` in `#{:return :recovery}`, optional `:authorized-holder` match, anti-replay against driver-wide `:used-custody-grants` (`:replayed-custody-proof`), fail closed with `:custody-verifier-unavailable` when `:verify-custody-proof` is nil, and wrap verifier invocation in `try`/`catch`.
   - `test/dao/star/driver_mode2_test.cljc`: Replaced permissive fixture helper with ledger-backed `grant-custody!` + default ledger verifier; added tests for missing verifier (`:custody-verifier-unavailable`), unrelated lineage, unauthorized holder, revoked grant, and replayed grant (`:replayed-custody-proof`).

5. **M2a (MAJOR) — Same-pass `:terminal` cancellation, halted HTTP `:http/end` drain, and `flush-begin!` backpressure**
   - `src/cljc/dao/star/driver.cljc`:
     - Added `cancel-terminated-pending-egress!` at the top of `drain-pending-egress!` to peek `:medium` from `(:cursor sess)` for pending `:terminal` events and dissoc their keys from `:pending-egress` before any write.
     - Marked `:halted? true` on halt in `publish!` and allowed `drain-pending-egress!` to drain `:pending-egress` when `(or holding? (true? (:halted? sess)))` (still gated on `exchange-authority-valid?` per exchange).
     - Routed `flush-begin!` through `emit-or-queue-exchange!` so failed writes are queued and retried rather than discarded.
   - `test/dao/star/driver_mode2_test.cljc`: Added regression tests for same-pass `:terminal` + egress unblock (0 writes), halted HTTP response finishing queued `:http/end` after unblock, and `flush-begin!` backpressure retry.

6. **M2b (MAJOR) — Minimum one-shot framing bound, aggregate exchange cap, and post-commit `:superseded` 409**
   - `src/cljc/dao/star/driver.cljc`:
     - Enforced `:max-pending-egress >= 3` in `make-driver` (throwing `:refused :max-pending-egress` otherwise) so one-shot `[head, chunk, end]` framing is never silently truncated.
     - Added `:max-pending-exchanges` (default 16, positive int) and enforced it in `enqueue-exchange-effects!` (recording `:pending-egress-overflow` when full).
     - In `cancel-export-checked!`, staged `:superseded` exchanges on `:staged-superseded` and settled them with HTTP 409 `:stale-head` inside `publish!` only after the winning consumption fact commits (and cleared `:staged-superseded` in `forget!` and `past-bound?`).
   - `test/dao/star/driver_mode2_test.cljc`: Added regression tests for `:max-pending-egress 2` rejection, `:max-pending-exchanges 2` aggregate cap, and `:superseded` 409 waiting for winning `:facts` commit before emitting against the successor.

## Verification Results

1. **Full 11-Namespace JVM Test Battery** (`clojure -M:test`):
   - Namespaces: `dev.check-no-cart-dep-test`, `dao.star.custody-test`, `dao.star.cart.mode2-integration-test`, `dao.star.driver-mode2-test`, `dao.star.driver-test`, `dao.star.driver-peer-test`, `dao.star.dual-peer-test`, `datomworld.demo.earth-moon-contract-test`, `dao.postgraphics.world-test`, `yang.gui.world-test`, `dao.nao.wgpu.dependency-test`.
   - Result: **Ran 150 tests containing 2761 assertions. 0 failures, 0 errors.**
2. **Standalone JVM Gate 16 CLI**:
   - Command: `clojure -Sdeps '{:aliases {:dev-check {:extra-paths ["src/dev"]}}}' -M:dev-check -m check-no-cart-dep`
   - Result: Exit 0 (`No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected`).
3. **Babashka Gate 16 CLI**:
   - Please also verify `bb -f src/dev/check_no_cart_dep.clj` directly in your environment (sandbox restricts GraalVM signal syscalls).

## Files Modified in R4
- `src/dev/check_no_cart_dep.clj`
- `test/dev/check_no_cart_dep_test.clj`
- `src/cljc/dao/star/driver.cljc`
- `test/dao/star/driver_mode2_test.cljc`
