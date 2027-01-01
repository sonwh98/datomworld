# Adversarial Review Request — Earth/Moon → Unified `dao.star` v3 (Slices 0B1, 0C, 0E) — R10

You are continuing your adversarial review of Slices 0B1, 0C, and 0E against the R7 specification (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`).

In R9 (`collab/dao-star/1798713300000-reviewer-earth-moon-slices-0b1-0c-0e-r9.gpt-6.3-astra.stdout.log`), you verified all 6 test/portability suites, confirmed all R8 reproductions closed, and returned `REQUEST_CHANGES` on 3 remaining Slice 0E defects: **B3** (`:ready-queue` replay bypassing cursor validation), **M2a** (direct settlement loops in `publish!` and `admit-successor!` ignoring mid-delivery `:terminal`), and **M2b** (halt discarding outstanding HTTP settlements in `:staged-superseded` and ingress `:wait`).

Rather than point-patching each symptom, R10 closes all 3 structurally in `src/cljc/dao/star/driver.cljc` with full regression coverage in `test/dao/star/driver_mode2_test.cljc`.

---

## Summary of R10 Structural Fixes

### 1. B3 (BLOCKER) — Full Idle-Parked Invariant (`idle-parked-vm?` + Single-Waiter `valid-wait-set?`)
- **`src/cljc/dao/star/driver.cljc`**:
  - Added `idle-parked-vm?`, invoked by both `parked-ucf-machine?` and `parked-await-result?`, enforcing the complete idle-parked invariant under this driver's single-input published-park contract:
    - `satisfies? vm/IVM`, `(:blocked? vm-state)` true, not `:halted?`/`:yielded?`, `(not (engine/active-continuation? vm-state))`
    - `(empty? (:ready-queue vm-state))`
    - `(empty? (:installs vm-state))`
    - `(empty? (:parked vm-state))`
    - `(nil? (vm/gate-mode vm-state))`
  - Tightened `valid-wait-set?` to require `(= 1 (count ws))` and `(= :next (:reason (first ws)))` bound via `valid-cursor-binding?` to `(:vm-in sess)` at the unread frontier (`anchor-newest` / `:exported-vm-in-cursor`, `:dao.stream/blocked`).
- **`test/dao/star/driver_mode2_test.cljc`** (`r10-b3-ready-queue-and-non-idle-continuations-rejected-across-all-four-modes`):
  - Reproduces R9's exact `engine/check-wait-set` stale `:ready-queue` wake attack across all 4 modes (`:semantic`, `:stack`, `:register`, `:await`), both without a step budget and with `:step-budget 300`, plus non-empty `:parked` and duplicate `:wait-set` entries.
  - Verifies all 6 malformed continuations are rejected before publication (`model` stays `4`, 1 consumption, `:remote` retained), and that admitting a genuine idle-parked continuation advances `4 -> 11` with exactly 1 `vm-out` emission.

### 2. M2a (MAJOR) — Single Centralized Settlement Gate (`settle-exchange!`)
- **`src/cljc/dao/star/driver.cljc`**:
  - Added `settle-exchange!`, which observes ingress gaps and `:terminal` events via `observe-ingress-terminals!` immediately before emitting, re-verifies exchange lease authority via `exchange-authority-valid?`, and dispatches either bounded halted-reply framing or `answer-checked!`.
  - Routed **every** direct, deferred, and hand-back one-shot settlement path through `settle-exchange!`:
    - `publish!` (winning `request` and each `staged-superseded` item)
    - `admit-successor!` (each `:stale-occurrence` disposed item)
    - `handle!` (halted peer replies and stale/non-current replies)
    - `drain-pending-egress!` (each `:deferred-replies` entry; `:pending-egress` and `:sub-resync` already observe ingress terminals per exchange).
- **`test/dao/star/driver_mode2_test.cljc`** (`r10-m2a-mid-delivery-terminal-suppresses-direct-settlement-paths`):
  - Covers all 3 failing R9 direct settlement paths with `:terminal` for `:ex-b` injected during `:ex-a`'s `:http/head`: (a) `cancel-export-checked!` replay, (b) replay after blocked `:facts` publication, and (c) `admit-successor!` held-input disposal. All 3 assert complete framing for `:ex-a` and 0 HTTP effects for `:ex-b`.

### 3. M2b (MAJOR) — Halted-Lineage HTTP Settlement Across `:staged-superseded` & Ingress `:wait`
- **`src/cljc/dao/star/driver.cljc`**:
  - In `publish!`, removed the `(not halted?)` guard around `staged-superseded` so superseded live HTTP exchanges on a halting transition are settled via `settle-exchange!` with `:halted-reply? true :http/status 409` (respecting `:pending-egress` backpressure and bounded `:deferred-replies`).
  - In `handle!`, added an explicit `(:halted? sess)` branch for routed HTTP peer exchanges (`(and (:halted? sess) (some? peer) (not (stream-peer? peer)) (some? exchange))`) before the `past-bound?`/`holding?` checks, preserving `:terminal` cancellation, exchange lease verification, bounded reply backpressure (`can-accept-http-reply?`), and settling via `settle-exchange!` with `:halted-reply? true :http/status 409` (while keeping legacy `(nil? peer)` `begin!` behavior intact).
- **`test/dao/star/driver_mode2_test.cljc`** (`r10-m2b-halt-preserves-outstanding-http-settlements`):
  - Covers all 4 combinations of `max-pending-inputs` (`1`, `2`) × `block-http?` (`false`, `true`) on a one-shot halting program, asserting complete HTTP 200 (`[:http/head :http/end]`) for `:req-1` and complete HTTP 409 (`[:http/head :http/end]`) for `:req-2`.

---

## Local Verification Already Executed
1. **11-namespace JVM test battery**: `Ran 163 tests containing 3117 assertions. 0 failures, 0 errors.`
2. **Standalone JVM Gate 16 CLI (`check-no-cart-dep`)**: `No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected` (exit 0).

---

## Review Instructions
1. Re-run the JVM test battery, Gate 16 (`bb` and JVM), CLJS, CLJD, and `dao.nao.wgpu.dependency-test`.
2. Verify closure of B3, M2a, and M2b against the R9 reproductions and structural invariants.
3. Return a clear verdict (`APPROVE` or `REQUEST_CHANGES`).
