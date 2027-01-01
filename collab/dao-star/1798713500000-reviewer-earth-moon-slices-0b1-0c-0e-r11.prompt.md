# Adversarial Verification Request — Earth/Moon → Unified `dao.star` v3 (Slices 0B1, 0C, 0E) — R11

You are continuing your adversarial review of Slices 0B1, 0C, and 0E against the R7 specification (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`).

In R10 (`collab/dao-star/1798713400000-reviewer-earth-moon-slices-0b1-0c-0e-r10.gpt-6.3-astra.stdout.log`), you verified all R10 fixes and returned `REQUEST_CHANGES` on 3 remaining Slice 0E defects (B3 forged `:control`/`:k`/non-vector `:ready-queue`, M2a mid-delivery `:terminal`/gap in `patch!` and `deliver-stream-peers!`, M2b real grantor `retire!` during halt drain & halted subscriptions), and a parallel `glm-5.4` review also flagged admission containment (`consume!` exception containment + mandatory `:step-budget` on `admit-successor!`) plus 5 minor `clj-kondo` lint items.

R11 closes all 4 defects and all 5 lint items with regression coverage in Section 15 of `test/dao/star/driver_mode2_test.cljc`.

---

## Summary of R11 Fixes

### 1. B3 (BLOCKER) — Strict Idle-Parked Check (`idle-parked-vm?`)
- **`src/cljc/dao/star/driver.cljc`**:
  - Hardened `idle-parked-vm?` to explicitly require `(nil? (:control vm-state))`, `(nil? (:k vm-state))`, and `(let [rq (:ready-queue vm-state)] (and (vector? rq) (empty? rq)))`.
- **`test/dao/star/driver_mode2_test.cljc`** (`r11-b3-forged-control-k-and-non-vector-ready-queue-rejected`):
  - Verifies forged `:control`, `:k`, and non-vector `:ready-queue` (`{}` / `'()`) are rejected before publication across all 4 modes (`:semantic`, `:stack`, `:register`, `:await`).

### 2. M2a (MAJOR) — Mid-Delivery Gap/Terminal Fencing in `patch!`, `publish!`, and `admit-successor!`
- **`src/cljc/dao/star/driver.cljc`**:
  - Updated `patch!` to iterate `(vec (keys (:subs sess)))`, call `(observe-ingress-terminals! driver s)` before each subscription emission, re-read fresh session state, and re-verify `holder/holding?` on the lineage agent, `(not (contains? (:sub-staged fresh) k))`, and `exchange-authority-valid?` before writing.
  - Updated `publish!` and `admit-successor!` to check `(observe-ingress-terminals! driver s)` and `(holder/holding? agent)` before `deliver-stream-peers!`, before `patch!`, and before `holder/renew!`.
- **`test/dao/star/driver_mode2_test.cljc`** (`r11-m2a-mid-delivery-terminal-and-gap-suppress-patch-and-renew`):
  - Verifies that `:terminal` for sibling subscription B injected during subscription A's `patch!` suppresses B's chunk, and that an ingress ring-buffer gap injected during `deliver-stream-peers!` fences the lineage agent and suppresses `patch!` and `holder/renew!`.

### 3. M2b (MAJOR) — Real Grantor Halt Drain & Halted Subscriptions
- **`src/cljc/dao/star/driver.cljc`** & **`src/cljc/dao/star/standalone.cljc`**:
  - Added optional `:subscribe-expired-fn` to `driver/make-driver` (forwarded from `standalone.cljc`).
  - Added `halted-drain-pending?` (checks `:pending-egress`, `:deferred-replies`, `:sub-staged`, open `:subs`, and unread ingress at `:cursor`).
  - On `halted?` in `publish!`, calls `flush-subscriptions!` and defers `holder/release!` via `:release-deferred? true` whenever `(halted-drain-pending? fresh)` is true; `session-step!` releases once `(not (halted-drain-pending? post))`.
  - Updated `settle-exchange!`, `drain-pending-egress!`, `flush-subscriptions!`, and `handle!` to settle staged, open, and newly arriving subscriptions on halted sessions with optional `:subscribe-expired-fn` chunk + `:http/end` (without duplicating `:http/head` on already-open subscriptions), and added `(:halted? sess) :consumed` fallback in `handle!` so non-HTTP messages on halted sessions never resume a halted VM or block halt drain.
- **`test/dao/star/driver_mode2_test.cljc`** (`r11-m2b-real-grantor-halt-drain-and-halted-subscriptions`):
  - Exercises a real `grantor/make-lineage-lease` with `:retire! #(driver/retire! drv %)` across `max-pending-inputs` (`1`, `2`) × `block-http?` (`false`, `true`), verifying the session does not retire prematurely while HTTP is blocked, settles winner (200), loser (409), and subscription (SSE framing ending in expired chunk + `:http/end`), and then retires cleanly.

### 4. Admission Containment (`consume!` & `admit-successor!`) + Lint Cleanups
- **`src/cljc/dao/star/driver.cljc`**:
  - Wrapped VM execution in `consume!` with `try / catch` -> records `{:kind :vm-failed :message (ex-message e)}`, stages halting transition with `:end-reason :vm-failed`, and calls `publish!` (appending `(facts/ended s :vm-failed)`).
  - Required non-nil `:step-budget` in `admit-successor!` (`:missing-step-budget`), and added a post-wake bounded step for `:semantic` in `consume!` so `:semantic` completes a single input within one `driver-step!` (matching `:stack`, `:register`, and `dao.await`).
  - Removed unused `authorized-holder`, unused private `emit!`, and redundant `(boolean ...)` wrapper in `http-reply-request?`.
- **`src/dev/check_no_cart_dep.clj`**:
  - Removed unused `PushbackReader` import and unused `target` destructuring.
- **`test/dao/star/driver_mode2_test.cljc`** (`r11-admission-containment-consume-exception-and-mandatory-step-budget`):
  - Verifies `:missing-step-budget` rejection on `admit-successor!`, and verifies an exception in `consume!` fails closed for the throwing lineage (`:halted?`, `(facts/ended s1 :vm-failed)`, `:vm-failed` diagnostic) without starving an innocent sibling lineage in the same `driver-step!`.

---

## Local Verification Already Executed
1. **11-namespace JVM test battery**: `Ran 167 tests containing 3189 assertions. 0 failures, 0 errors.`
2. **Standalone JVM Gate 16 CLI (`check-no-cart-dep`)**: `No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected` (exit 0).

---

## Review Instructions
1. Re-run the JVM test battery, Gate 16 (`bb` and JVM), CLJS, CLJD, and `dao.nao.wgpu.dependency-test` (plus `clj-kondo` on the 4 modified files).
2. Verify closure of B3, M2a, M2b, and admission containment.
3. Return a clear verdict (`APPROVE` or `REQUEST_CHANGES`).
