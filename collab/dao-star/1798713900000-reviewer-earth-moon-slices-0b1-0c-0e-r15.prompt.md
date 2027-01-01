# R15 Verification Brief — Slices 0B.1 / 0C / 0E (`dao.star.driver` Mode 2 Custody Hardening)

Re-review the working tree in `/Users/sto/workspace/datomworld` after applying the R15 fixes for the remaining 1 MAJOR and 1 MINOR from R14 (`1798713800000-reviewer-earth-moon-slices-0b1-0c-0e-r14.gpt-6.3-astra.stdout.log`).

## R15 Changes Applied

### 1. MAJOR Closed — Permanent snapshot rejection stops infinite peer & subscription retries
Modified `src/cljc/dao/star/driver.cljc`:
- **`semantic-snapshot!`**:
  - On valid snapshot (`(map? value)` and `(= :ok (:status res))`), clears `:rejected-snapshot-occ` from the session before returning `(:snapshot res)`.
  - On permanent schema rejection (both `ui/snapshot` non-`:ok` and non-map `:else`), records `:rejected-snapshot-occ occurrence` on the session before returning `nil`.
  - On transient `:snapshot-fn` exception (`(not ok-fn?)`), leaves `:rejected-snapshot-occ` unset and returns `snapshot-fn-failed-marker`.
- **`drain-pending-egress!`**:
  - **`:sub-resync`**: Resolves `fresh`, `agent`, `latest`, and `subscription-route` *before* calling `semantic-snapshot!`. If `(and peer (= (:occurrence latest) (:rejected-snapshot-occ fresh)))`, removes `k` from `:sub-resync` with 0 `semantic-snapshot!` calls. When `semantic-snapshot!` is invoked and returns `nil` for a peer-backed subscription, removes `k` from `:sub-resync` instead of retrying indefinitely.
  - **`:peer-resync`**: If `(= (:occurrence (:latest curr)) (:rejected-snapshot-occ curr))`, clears `:peer-resync` to `#{}` with 0 `semantic-snapshot!` calls. When `semantic-snapshot!` returns `nil`, clears `:peer-resync` to `#{}`.
- **`flush-subscriptions!`** (non-halted branch):
  - Checks `rejected?` (`(and (seq (:peers config)) (= (:occurrence latest) (:rejected-snapshot-occ sess)))`) before calling `semantic-snapshot!`. Skips `semantic-snapshot!` and keeps peer-backed staged subscriptions staged without spinning or flooding diagnostics until a subsequent occurrence is published; legacy `nil`-peer subscriptions remain unaffected.
- **`publish!` & `admit-successor!`**:
  - Clear `:rejected-snapshot-occ` whenever a new `:latest` occurrence is committed, so valid subsequent occurrences immediately project to peers and flush staged subscriptions.

### 2. MINOR Closed — `answer-checked!` returns `:retained?` on snapshot/projection failures
Modified `src/cljc/dao/star/driver.cljc`:
- **`answer-checked!`**: Converted `(when (= :rejected (:status res)) ...) res` to `(if (= :rejected (:status res)) (case (:reason res) ... res) res)` so:
  - `:snapshot-fn-failed` on HTTP exchanges returns `(assoc res :retained? (retain-deferred-reply! driver s config k request))`.
  - `:projection-failed` returns `(assoc res :retained? retained?)` after recording `:peer-projection-failed`.

### 3. Section 19 Regression Tests Added (`test/dao/star/driver_mode2_test.cljc`)
- `r15-permanent-snapshot-rejection-stops-idle-peer-and-subscription-retries`:
  - Subtest A: Transient `:snapshot-fn` exception populates `:peer-resync` (`:gpu`) and `:sub-resync` (`[:web :sub-open]`) on `count=5`; switching to permanent schema rejection (`:dao.star.ui/version 99`) and stepping 100 idle `driver-step!` calls invokes `:snapshot-fn` at most once (`<= 1`), clears `:peer-resync` and `:sub-resync`, and keeps diagnostics well below 64; subsequent valid `+2` (`count=7`) clears `:rejected-snapshot-occ` and delivers to both peers.
  - Subtest B: Staged subscription (`:sub-staged`) on permanently rejected `count=0` makes `0` additional `:snapshot-fn` calls across 100 idle `driver-step!` calls and keeps diagnostics small; subsequent valid `+3` (`count=3`) flushes complete `[:http/head :http/chunk]` with `count=3`.
- `r15-answer-checked-returns-retained-boolean-on-projection-and-snapshot-failures` (guarded with `#?(:clj ...)` for CLJS/CLJD portability):
  - Verifies `answer-checked!` returns `:retained? true` when `:deferred-replies` has capacity and `:retained? false` when full (`:max-pending-inputs 1`) for both `:snapshot-fn-failed` and `:projection-failed`.

## Local Verification (R15)
- **11-namespace JVM battery**: `Ran 177 tests containing 3336 assertions. 0 failures, 0 errors.`
- **Standalone JVM Gate 16 CLI**: `No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected`

## Requested Verification
1. Re-verify the R15 diff across `src/cljc/dao/star/driver.cljc` and `test/dao/star/driver_mode2_test.cljc` (and any edge cases around permanent vs. transient snapshot rejection, staged/open subscriptions, peer resync, and `:retained?`).
2. Run full verification suites:
   - 11-namespace JVM test battery
   - Gate 16 (`bb` + standalone JVM CLI)
   - CLJS `dao.star` test suite
   - CLJD `dao.star` test suite
   - `clj-kondo` on all modified files
3. Return verdict (`APPROVE` or `REQUEST_CHANGES`) with exact finding severity and evidence.
