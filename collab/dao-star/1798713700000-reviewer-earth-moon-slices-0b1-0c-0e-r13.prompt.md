# Adversarial Verification Request — Earth/Moon → Unified `dao.star` v3 (Slices 0B1, 0C, 0E) — R13

You are continuing your adversarial review of Slices 0B1, 0C, and 0E against the R7 specification (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`).

In R12 (`collab/dao-star/1798713600000-reviewer-earth-moon-slices-0b1-0c-0e-r12.gpt-6.3-astra.stdout.log`), all 7 verification suites passed (0 blockers), B3 and M2a were closed structurally, and you returned `REQUEST_CHANGES` on 3 remaining Slice 0E MAJOR defects (M2b halted subscription exchange key/ordering/min-capacity + 2 admission-containment projection-exception paths). R13 closes all 3 in `src/cljc/dao/star/driver.cljc` with regression coverage in Section 17 of `test/dao/star/driver_mode2_test.cljc`.

---

## Summary of R13 Fixes

### 1. M2b (MAJOR) — Halted Subscription Exchange Key, FIFO Ordering & Minimum-Capacity Queueing
- **`src/cljc/dao/star/driver.cljc`**:
  - **`flush-subscriptions!` (halted branch)**: Preserves `:peer/id (:peer/id peer)` on the settlement request passed to `settle-exchange!` so `subscription-key` stays `[:web <exchange-id>]` (rather than `[nil <exchange-id>]`). This fixes terminal cancellation across halt and preserves per-exchange FIFO ordering when the initial `:http/head` is still queued in `:pending-egress`.
  - **`settle-exchange!`**: Tags the expired SSE chunk with `:coalesce :snapshot` so queued initial snapshot/heartbeat chunks coalesce cleanly with the expired chunk.
  - **`merge-pending-effects`**: Coalesces `:snapshot` / `:heartbeat` with `< max-q` check, and when appending `:http/end` at `>= max-q`, evicts stale `:snapshot` / `:heartbeat` entries first so `:http/end` is never dropped even at minimum `:max-pending-egress 3`.
- **`test/dao/star/driver_mode2_test.cljc`** (`r13-m2b-halted-subscription-preserves-exchange-key-ordering-and-min-capacity`):
  - Verifies (a) terminal cancellation on a halted subscription clears the matching `[:web :a]` entry without leaking stale expired settlement, and (b) a blocked initial `:http/head` + `:http/chunk` followed by halt at `:max-pending-egress 3` delivers strict FIFO `[:http/head :http/chunk :http/end]` with the expired chunk and retires the lineage cleanly.

### 2. Admission Containment (MAJOR) — Stale Stream-Peer Projection Exceptions & HTTP Projection Exceptions
- **`src/cljc/dao/star/driver.cljc`**:
  - Replaced silent-nil `projection` with explicit `project-checked` returning `{:ok? true :payload p}` or `{:ok? false :message m}`.
  - **`answer!`**: Stream-peer `:project-fn` throws return `{:status :rejected :reason :peer-projection-failed ...}`; HTTP `:project-fn` throws return `{:status :rejected :reason :projection-failed ...}`.
  - **`answer-checked!`**: On `:peer-projection-failed`, marks `:peer-resync` and records `:peer-projection-failed` diagnostic; on `:projection-failed`, retains the HTTP request in bounded `:deferred-replies` via `retain-deferred-reply!` and records `:peer-projection-failed` diagnostic so healthy committed models are never dropped or mistaken for VM failures.
  - **`drain-pending-egress!` (`:sub-resync`), `patch!`, and non-halted `flush-subscriptions!`**: Switched to `project-checked`, recording `:peer-projection-failed` and retaining `:sub-resync` / `:sub-staged` on throw.

### 3. Admission Containment (MAJOR) — `:subscribe-expired-fn` Exception Containment on Halt
- **`src/cljc/dao/star/driver.cljc`**:
  - **`settle-exchange!`**: Wraps `(expired-fn)` in `try / catch`; on throw, calls `retain-deferred-reply!` (retaining the settlement request for retry), records a `:subscribe-expired-failed` diagnostic, and returns `{:status :rejected :reason :subscribe-expired-failed ...}` while keeping `halted-drain-pending?` true until settlement succeeds.
- **`test/dao/star/driver_mode2_test.cljc`** (`r13-admission-containment-stale-stream-peer-and-http-projection-exceptions`):
  - Verifies (a) stale stream-peer (`:gpu`) `:project-fn` throw records `:peer-projection-failed` + `:peer-resync` and recovers on subsequent step, (b) HTTP `:project-fn` throw on commit retains the deferred reply and delivers once recovered without halting the lineage, and (c) `:subscribe-expired-fn` throw on halt records `:subscribe-expired-failed`, defers real-grantor retirement, and completes expired settlement + retirement once recovered.

---

## Local Verification Already Executed
1. **11-namespace JVM test battery**: `Ran 173 tests containing 3251 assertions. 0 failures, 0 errors.`
2. **Standalone JVM Gate 16 CLI (`check-no-cart-dep`)**: `No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected` (exit 0).

---

## Review Instructions
1. Re-run the JVM test battery, Gate 16 (`bb` and JVM), CLJS, CLJD, `dao.nao.wgpu.dependency-test`, and `clj-kondo`.
2. Verify closure of all 3 R12 MAJOR findings.
3. Return a clear verdict (`APPROVE` or `REQUEST_CHANGES`).
