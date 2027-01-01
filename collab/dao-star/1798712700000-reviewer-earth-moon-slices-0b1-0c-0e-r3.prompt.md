# Codex Review Request — Earth/Moon → Unified `dao.star` v3 Slices 0B1, 0C, 0E (R3)

Please perform an adversarial R3 review of all 8 fixes addressing your R2 `REQUEST_CHANGES` findings (`collab/dao-star/1798712600000-reviewer-earth-moon-slices-0b1-0c-0e-r2.gpt-6.3-astra.stdout.log`) against the signed-off R7 specification (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`).

## Summary of R3 Fixes

1. **B1 / M4 (BLOCKER) — Babashka compatibility & Jolt reader-conditional features (`src/dev/check_no_cart_dep.clj`, `test/dev/check_no_cart_dep_test.clj`)**:
   - Added `babashka?` detection and `read-forms-from-file`: under Babashka uses `edamame.core` (`requiring-resolve` for `reader`, `normalize-opts`, `parse-next` with `:read-cond :preserve`, `:auto-resolve`, `:readers`, matching `src/dev/affected.clj`); under JVM uses `clojure.tools.reader/read` with `reader/*alias-map* (fn [sym] sym)`.
   - Updated `:jolt` platform `:features` from `#{:jolt}` to `#{:jolt :clj}` and added branch-order precedence tests (`:jolt` before `:clj` vs `:clj` before `:jolt`).
   - Note: please execute `bb -f src/dev/check_no_cart_dep.clj` directly in your environment to verify exit 0 under Babashka.

2. **M6 (MAJOR) — Standard `clojure -M:test` runner alignment (`deps.edn`, `test/dev/check_no_cart_dep_test.clj`)**:
   - Added `"src/dev"` to `:test` `:extra-paths` in `deps.edn`.
   - Aligned `test/dev/check_no_cart_dep_test.clj` namespace to `dev.check-no-cart-dep-test`.

3. **M7 (MAJOR) — Camera node ID alignment (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`, `test/datomworld/demo/earth_moon_contract_test.cljc`)**:
   - Replaced `:camera/main` with `:camera` in R7 and `earth_moon_contract_test.cljc`.
   - Added Gate 2 assertions verifying `(world/node-id? (:camera p))` is `true` and an admitted external World (`:dao.postgraphics/world :datomworld.earth-moon/scene`) resolves `(:camera p)` directly to its `:scene/camera` node.

4. **B2 (BLOCKER) — `admit-successor!` consumption grammar & occurrence freshness (`src/cljc/dao/star/driver.cljc`, `test/dao/star/driver_mode2_test.cljc`)**:
   - Track `:seen-occurrences` per session (initialized to `#{s}` in `begin!`, updated in `publish!` and `admit-successor!`).
   - In `admit-successor!`, construct `(facts/consumption s successor-token expected)` and verify `(= :consumption (facts/fact-kind fact))` (reject `:invalid-successor-token`) and `(not (contains? (:seen-occurrences sess) successor-token))` (reject `:reused-successor-token`) **before** `stream/append!`.

5. **B3 (BLOCKER) — `admit-successor!` verified, parked continuation (`src/cljc/dao/star/driver.cljc`, `test/dao/star/driver_mode2_test.cljc`)**:
   - Added `validate-handoff-continuation` requiring exactly one verified, parked continuation (`:machine` XOR `:result`) via `parked-ucf-machine?` / `parked-await-result?`, rejecting `:missing-continuation`, `:ambiguous-continuation`, `:invalid-continuation`, or `:not-parked` before appending to `:facts`.
   - Added tests covering all rejection cases and post-hand-back sequential advancement (`10 -> 17 -> 18`) for both all 3 UCF kernels (`:semantic`, `:stack`, `:register`) and parked `dao.await` `:result`.

6. **B4 (BLOCKER) — Strict `:remote` fencing, `:custody-proof` verification & fail-closed 2-arity `cancel-export!` (`src/cljc/dao/star/driver.cljc`, `test/dao/star/driver_mode2_test.cljc`)**:
   - Fenced `admit-successor!` strictly to `(= :remote (:mode2-state sess))` (rejects `:exporting` with `:not-remote`).
   - Added `validate-custody-proof` requiring non-nil `:custody-proof` with matching `:yin.k/occurrence`, non-nil `:dao.lease/lease` and `:dao.lease/holder`, `:yin.k/kind` in `#{:return :recovery}`, plus optional `:verify-custody-proof` config predicate.
   - Changed 2-arity `(cancel-export! [driver s])` to call `(cancel-export-checked! driver s nil)` (fail-closed `:invalid-custody-occurrence`) instead of deriving `k` from current session state.

7. **M2a / M2b (MAJOR) — Per-exchange ordered `:pending-egress`, authority re-verification, bounded coalescing & `:superseded` 409 (`src/cljc/dao/star/driver.cljc`, `test/dao/star/driver_mode2_test.cljc`)**:
   - Replaced flat vector `:pending-egress` with per-exchange map `{exchange-key {:egress stream :reply-agent agent :sub-key k :effects [{:effect e :coalesce kw}]}}` with configurable `:max-pending-egress` (default 16).
   - Routed all HTTP writes (`answer-checked!`, `flush-subscriptions!`, `patch!`, `heartbeat-subscriptions!`, halted `publish!`) through `emit-or-queue-exchange!` so queued head/chunks are never bypassed; subscription `:snapshot` chunks coalesce to at most `[:http/head :http/chunk]` (latest snapshot); `:sub-last-write` is updated only after successful write/drain.
   - `drain-pending-egress!` re-verifies exchange/subscription authority (`exchange-authority-valid?` via `holder/step!`) before retrying and drops invalidated queues with 0 writes; `drop-subscription` and `:terminal` immediately dissoc `:pending-egress` for `k`.
   - `cancel-export-checked!` settles `:superseded` live HTTP exchanges from `disposed` via `answer-checked!` with `(assoc item :stale? true)` (HTTP 409 `:stale-head`).

8. **m3 (MINOR) — Fresh vector copy on diagnostic cap (`src/cljc/dao/star/driver.cljc`, `test/dao/star/driver_mode2_test.cljc`)**:
   - Used `(into [] (subvec next-diags (- (count next-diags) max-d)))` in `record-diagnostic!` (note: `(vec (subvec ...))` returns the `SubVector` itself in Clojure; `into []` copies into a fresh `PersistentVector`).
   - Added 100-overflow regression asserting `(not (instance? clojure.lang.APersistentVector$SubVector diags))` on `:clj`.

## Local Verification Run

- `clojure -M:test` across all 11 namespaces (`dev.check-no-cart-dep-test`, `dao.star.custody-test`, `dao.star.cart.mode2-integration-test`, `dao.star.driver-mode2-test`, `dao.star.driver-test`, `dao.star.driver-peer-test`, `dao.star.dual-peer-test`, `datomworld.demo.earth-moon-contract-test`, `dao.postgraphics.world-test`, `yang.gui.world-test`, `dao.nao.wgpu.dependency-test`): **150 tests, 2,719 assertions, 0 failures, 0 errors**.
- Standalone JVM Gate 16 CLI (`clojure -Sdeps '{:aliases {:dev-check {:extra-paths ["src/dev"]}}}' -M:dev-check -m check-no-cart-dep`): `No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected`.

## Review Instructions

1. Inspect the modified files and run `bb -f src/dev/check_no_cart_dep.clj` plus the standard `clojure -M:test` battery above.
2. Verify every R2 finding (B1/M4, B2, B3, B4, M2a, M2b, M6, M7, m3) is fully closed with no regressions or remaining edge cases.
3. Return an explicit `APPROVE` or `REQUEST_CHANGES` verdict with severity-tagged findings if any remain.
