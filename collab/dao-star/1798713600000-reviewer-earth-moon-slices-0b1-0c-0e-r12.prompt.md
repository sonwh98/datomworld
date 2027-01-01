# Adversarial Verification Request — Earth/Moon → Unified `dao.star` v3 (Slices 0B1, 0C, 0E) — R12

You are continuing your adversarial review of Slices 0B1, 0C, and 0E against the R7 specification (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`).

In R11 (`collab/dao-star/1798713500000-reviewer-earth-moon-slices-0b1-0c-0e-r11.gpt-6.3-astra.stdout.log`), all 7 verification suites passed (0 blockers) and you returned `REQUEST_CHANGES` on 4 remaining Slice 0E MAJOR edge cases. R12 closes all 4 in `src/cljc/dao/star/driver.cljc` with regression coverage in Section 16 of `test/dao/star/driver_mode2_test.cljc`.

---

## Summary of R12 Fixes

### 1. B3 (MAJOR) — Collection Type Validation & Exception Containment in Admission
- **`src/cljc/dao/star/driver.cljc`**:
  - Hardened `idle-parked-vm?` to validate `(or (nil? x) (and (coll? x) (empty? x)))` for both `:installs` and `:parked`.
  - Wrapped `validate-handoff-continuation` in `try / catch` returning `{:ok? false :reason :invalid-continuation}` so malformed continuations never throw out of `admit-successor!`.
- **`test/dao/star/driver_mode2_test.cljc`** (`r12-b3-malformed-non-collection-installs-and-parked-rejected-without-throwing`):
  - Verifies `(assoc sem :installs 1)`, `(assoc sem :parked 1)`, and equivalent `:result` variants return `:invalid-continuation` diagnostics without throwing.

### 2. M2a (MAJOR) — Per-Peer Ingress Gap & Authority Revalidation in `deliver-stream-peers!`
- **`src/cljc/dao/star/driver.cljc`**:
  - Updated `deliver-stream-peers!` (and the `:peer-resync` loop in `drain-pending-egress!`) to call `(observe-ingress-terminals! driver s)` and re-verify `(holder/holding? (:agent fresh))` immediately before each stream peer's delivery.
- **`test/dao/star/driver_mode2_test.cljc`** (`r12-m2a-mid-delivery-gap-between-multiple-stream-peers-suppresses-second-peer`):
  - Configures two stream peers (`:gpu-1`, `:gpu-2`) with `session-capacity 2`, overflows ingress during `:gpu-1`'s append on `count=5`, and verifies `:gpu-2` receives zero updates and the lineage agent is `:gapped?`.

### 3. M2b (MAJOR) — Capacity-Checked Subscription Settlement on Saturated Halt Drain
- **`src/cljc/dao/star/driver.cljc`**:
  - In `flush-subscriptions!` when `halted?` is true, checks `(or (can-queue-exchange? driver s k) (< (count (or (:deferred-replies fresh) [])) max-d))` BEFORE removing `k` from `:subs`. When both queues are full, `k` stays in `:subs` so `halted-drain-pending?` remains true (deferring `holder/release!`) and retries on subsequent steps once capacity frees.
- **`test/dao/star/driver_mode2_test.cljc`** (`r12-m2b-saturated-halt-drain-settles-all-three-open-subscriptions`):
  - Opens 3 subscriptions (`:sub-a`, `:sub-b`, `:sub-c`) with `:max-pending-exchanges 1`, `:max-pending-inputs 1`, `:subscribe-expired-fn`, and real `grantor/make-lineage-lease`, blocks HTTP, halts via a non-HTTP input, unblocks, and verifies all 3 receive expired SSE chunks + `:http/end` before retirement.

### 4. Admission Containment (MAJOR) — Isolate Projection Failures from VM Failure Containment
- **`src/cljc/dao/star/driver.cljc`**:
  - Scoped `consume!`'s `try / catch` strictly to VM execution and `last-model` extraction, moving `(publish! driver s)` outside the `try / catch`.
  - Isolated `:snapshot-fn` exceptions in `semantic-snapshot!` (`:snapshot-rejected` with `:reason :snapshot-fn-failed`) and peer `:project-fn` exceptions in `deliver-stream-peers!`, `drain-pending-egress!`, and `projection` (`:peer-projection-failed` + `:peer-resync`), preserving healthy committed lineages.
- **`test/dao/star/driver_mode2_test.cljc`** (`r12-admission-containment-projection-failure-preserves-healthy-vm-lineage`):
  - Verifies throwing `:snapshot-fn` and throwing `:gpu` `:project-fn` on `+5` commit `model=5` without halting or appending `(facts/ended s :vm-failed)`, record observable diagnostics (and `:peer-resync` for `:gpu`), and advance cleanly on subsequent `+2`.

---

## Local Verification Already Executed
1. **11-namespace JVM test battery**: `Ran 171 tests containing 3224 assertions. 0 failures, 0 errors.`
2. **Standalone JVM Gate 16 CLI (`check-no-cart-dep`)**: `No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected` (exit 0).

---

## Review Instructions
1. Re-run the JVM test battery, Gate 16 (`bb` and JVM), CLJS, CLJD, `dao.nao.wgpu.dependency-test`, and `clj-kondo`.
2. Verify closure of all 4 R11 MAJOR findings.
3. Return a clear verdict (`APPROVE` or `REQUEST_CHANGES`).
