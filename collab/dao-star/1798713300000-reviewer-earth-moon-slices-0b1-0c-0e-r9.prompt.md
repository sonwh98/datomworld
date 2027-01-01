# Adversarial Review Request — Earth/Moon → Unified `dao.star` v3 (Slices 0B1, 0C, 0E) — R9

You are continuing your adversarial review of Slices 0B1, 0C, and 0E against the R7 specification (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`).

In R8 (`collab/dao-star/1798713200000-reviewer-earth-moon-slices-0b1-0c-0e-r8.gpt-6.3-astra.stdout.log`), you verified all 6 test/portability suites, confirmed all R7 findings closed, and returned `REQUEST_CHANGES` on 3 remaining Slice 0E findings: **B3** (foreign/rewound input cursors), **M2a** (mid-drain `:terminal` suppression across queued/deferred exchanges), and **M2b** (unbounded `:deferred-replies` growth via `preserve?` + `:pending-inputs-overflow` silently dropping HTTP 409 settlement).

All 3 findings have now been fixed in `src/cljc/dao/star/driver.cljc` with regression coverage in `test/dao/star/driver_mode2_test.cljc`.

---

## Summary of R9 Changes

### 1. B3 (BLOCKER) — Cursor Provenance & Unread Frontier Verification on `vm-in`
- **`src/cljc/dao/star/driver.cljc`**:
  - `begin-export-checked!` captures `:exported-vm-in-cursor` from `(stream/cursor (:vm-in fresh) stream/anchor-newest)` when `:dao.stream/ok`.
  - `forget!`, `session-step!` (past-bound/lapsed cleanup), `cancel-export-checked!`, and `admit-successor!` clear `:exported-vm-in-cursor`.
  - `valid-cursor-binding?` now takes `sess` and verifies:
    1. `(ok? (stream/cursor vm-in stream/anchor-newest))`
    2. `(= cur (:dao.stream/cursor newest-res))` (rejects both foreign ring cursors and rewound same-medium cursors)
    3. `(or (nil? exported-cursor) (= cur exported-cursor))`
    4. `(= :dao.stream/blocked (:dao.stream/outcome (stream/next vm-in cur)))` (proves cursor provenance against `vm-in` and unread frontier position).
- **`test/dao/star/driver_mode2_test.cljc`** (`r9-b3-foreign-and-rewound-cursors-rejected-across-all-four-modes`):
  - Verifies foreign ring cursors are rejected before publication across all 4 modes (`:semantic`, `:stack`, `:register`, `:await`).
  - Consumes `+4` (`model 4`), exports, and verifies rewound `oldest-cursor` on `(:vm-in sess)` is rejected across all 4 modes (`model` stays `4`, 1 consumption, `:remote` retained), then admits a genuine non-rewound continuation at `tail = 1` and verifies `+7` yields `model 11` (not `15`).

### 2. M2a (MAJOR) — Per-Exchange Mid-Drain Terminal Observation
- **`src/cljc/dao/star/driver.cljc`**:
  - Rewrote `drain-pending-egress!` to call `(observe-ingress-terminals! driver s)` immediately before each `:pending-egress` exchange (updating per-key without resurrecting removed keys), before each `:deferred-replies` entry (popping live entries one-by-one with a `visited` set), and before each `:sub-resync` entry.
- **`test/dao/star/driver_mode2_test.cljc`** (`r9-m2a-mid-drain-terminal-suppresses-queued-and-deferred-exchanges`):
  - Covers both configurations from R8: (a) 1 pending + 1 deferred (`:max-pending-exchanges 1`) where `:ex-a`'s `:http/head` callback injects `:terminal` for `:ex-b`; (b) 2 pending (`:max-pending-exchanges 2`) where whichever exchange emits `:http/head` first injects `:terminal` for the other. Both verify complete 409 for the first and 0 HTTP effects for the terminated exchange.

### 3. M2b (MAJOR) — Strictly Bounded `:deferred-replies` & Held-Queue HTTP Backpressure
- **`src/cljc/dao/star/driver.cljc`**:
  - Removed the unbounded `preserve?` bypass from `answer-checked!` (and removed `:preserve-settlement? true` from `publish!` and `admit-successor!`), so `:deferred-replies` is strictly bounded by `max-deferred`.
  - Added `http-reply-request?`, `reserved-deferred-count` (`deferred-replies` + held HTTP `pending-inputs` + HTTP `staged-superseded`), updated `can-accept-http-reply?` to check `(< (reserved-deferred-count sess) max-deferred)` when `:pending-egress` is full, and added `can-hold-http-input?` requiring both `(< (count curr-pending) max-p)` and `(< (reserved-deferred-count sess) max-p)`.
  - In `handle!`, Mode 2 `current-input?` returns `:wait` when `(and (http-reply-request? request) (not (can-hold-http-input? driver s request)))`, while non-HTTP/GPU inputs retain `:pending-inputs-overflow` + `:consumed`.
- **`test/dao/star/driver_mode2_test.cljc`**:
  - Updated `r8-m2b-saturated-current-and-held-http-settlements` subtests 2 & 3 to verify `:held-c` / `:held-d` pause via `:wait` under saturated `:deferred-replies` (keeping `:pending-inputs` at `0` and `:deferred-replies <= 1`) and complete HTTP 200 / 409 cleanly after unblock.
  - Added `r9-m2b-bounded-custody-cycles-and-held-queue-overflow-backpressure`:
    1. Runs 12 repeated export → held HTTP input → cancel cycles under `:max-pending-exchanges 1, :max-pending-inputs 1` with blocked HTTP, asserting `(<= (count :deferred-replies) 1)` on every cycle, then unblocks and verifies 1 HTTP 200 (`model 1`) and 13 HTTP 409s (`:sat-a`, `:sat-b`, and 11 losing held inputs).
    2. Verifies `:max-pending-inputs 1` with GPU winner (`+4`) + HTTP loser (`+9`) pauses the HTTP loser via `:wait` instead of overflowing `:pending-inputs`, then emits complete framed HTTP 409 (`count=4`) after `cancel-export-checked!` + `driver-step!`.

---

## Local Verification Already Executed
1. **11-namespace JVM test battery**: `Ran 160 tests containing 3045 assertions. 0 failures, 0 errors.`
2. **Standalone JVM Gate 16 CLI (`check-no-cart-dep`)**: `No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected` (exit 0).

---

## Review Instructions
1. Re-run the JVM test battery, Gate 16 (`bb` and JVM), CLJS, CLJD, and `dao.nao.wgpu.dependency-test` as appropriate.
2. Adversarially probe B3, M2a, and M2b (and any interactions with Mode 2 hand-back, lease lapse, halt, or backpressure).
3. Return a clear verdict (`APPROVE` or `REQUEST_CHANGES`) with exact file/line references and minimal reproductions if any defect remains.
