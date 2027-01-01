# Adversarial Verification Request — Earth/Moon → Unified `dao.star` v3 (Slices 0B1, 0C, 0E) — R14

You are continuing your adversarial review of Slices 0B1, 0C, and 0E against the R7 specification (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`).

In R13 (`collab/dao-star/1798713700000-reviewer-earth-moon-slices-0b1-0c-0e-r13.gpt-6.3-astra.stdout.log`), all 7 verification suites passed (0 blockers), halted subscription exchange identity/FIFO/min-capacity and stale stream-peer projection exception containment were closed, and you returned `REQUEST_CHANGES` on 2 remaining Slice 0E MAJOR defects (deferred-reply saturation discarding live settlements + transient `:snapshot-fn` exceptions abandoning HTTP replies). R14 closes both in `src/cljc/dao/star/driver.cljc` with regression coverage in Section 18 of `test/dao/star/driver_mode2_test.cljc`.

---

## Summary of R14 Fixes

### 1. Deferred-Reply Saturation Backpressure & Explicit Retention Outcome (MAJOR)
- **`src/cljc/dao/star/driver.cljc`**:
  - **`retain-deferred-reply!`**: Returns an explicit boolean (`true` when already retained or newly stored within `:max-pending-inputs`, `false` when full). Propagated as `:retained?` on rejection maps from `answer-checked!` and `settle-exchange!`.
  - **`has-deferred-capacity?` & `can-accept-http-reply?`**: Always checks bounded recovery capacity in `:deferred-replies` (accounting for `:deferred-replies`, held `:pending-inputs`, and `:staged-superseded`) before consuming one-shot HTTP requests from ingress — even when `:pending-egress` has capacity — so projection/snapshot callback exceptions never silently drop a second live HTTP input or stale loser under `:max-pending-inputs 1`.
  - **`flush-subscriptions!` (halted branch)**: When `:subscribe-expired-fn` is configured, requires `(has-deferred-capacity? driver s k)` before removing `k` from `:subs` so additional open subscriptions remain registered in `:subs` (keeping `halted-drain-pending?` true and deferring lineage retirement) until a deferred recovery slot frees.
- **`test/dao/star/driver_mode2_test.cljc`** (`r14-deferred-reply-saturation-preserves-all-live-settlements`):
  - Covers all 3 R13 reproductions at `:max-pending-inputs 1`:
    1. Two successive HTTP inputs with throwing `:project-fn` -> both receive complete HTTP 200 and model advances to 10 after recovery.
    2. HTTP winner + stale loser with throwing `:project-fn` -> winner receives HTTP 200 and stale loser receives HTTP 409 after recovery.
    3. Two open subscriptions with throwing `:subscribe-expired-fn` on halt (with real `grantor/make-lineage-lease`) -> second stays in `:subs` while first occupies `:deferred-replies`, both complete expired SSE + `:http/end` after recovery, and lineage retires cleanly.

### 2. Transient `:snapshot-fn` Callback Recovery vs. Permanent Schema Rejection (MAJOR)
- **`src/cljc/dao/star/driver.cljc`**:
  - **`semantic-snapshot!`**: Returns `snapshot-fn-failed-marker` (`::snapshot-fn-failed`) on transient `:snapshot-fn` exceptions while continuing to return `nil` on permanent schema rejection (`ui/snapshot` refusal or non-map return).
  - **`project-checked`, `answer!`, `answer-checked!`, `deliver-stream-peers!`, `patch!`, `drain-pending-egress!`, `flush-subscriptions!`**:
    - Distinguish `:snapshot-fn-failed` from `nil` (`:missing-projection`).
    - On `:snapshot-fn-failed`, `answer-checked!` retains live HTTP replies in bounded `:deferred-replies` (preserving `:committed-reply?` / stale status and re-verifying exchange lease authority on retry without replaying VM input), marks stream peers in `:peer-resync`, and marks open subscriptions in `:sub-resync` (keeping staged subscriptions staged).
    - Permanent schema rejections (`nil`) continue to return `:missing-projection` without retaining infinite retries.
- **`test/dao/star/driver_mode2_test.cljc`** (`r14-snapshot-fn-exception-recovers-live-http-replies-without-replaying-vm`):
  - Reproduces R13's throwing `:snapshot-fn` at model 5 with current + stale HTTP inputs at both `:max-pending-inputs 1` and `:max-pending-inputs 2`, verifying model stays 5 (1 consumption fact, no VM replay) and both HTTP 200 and HTTP 409 settle on recovery.
  - Verifies permanent schema rejection does not retain deferred retries.

---

## Local Verification Already Executed
1. **11-namespace JVM test battery**: `Ran 175 tests containing 3303 assertions. 0 failures, 0 errors.`
2. **Standalone JVM Gate 16 CLI (`check-no-cart-dep`)**: `No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected` (exit 0).

---

## Review Instructions
1. Re-run the JVM test battery, Gate 16 (`bb` and JVM), CLJS, CLJD, `dao.nao.wgpu.dependency-test`, and `clj-kondo`.
2. Verify closure of both R13 MAJOR findings.
3. Return a clear verdict (`APPROVE` or `REQUEST_CHANGES`).
