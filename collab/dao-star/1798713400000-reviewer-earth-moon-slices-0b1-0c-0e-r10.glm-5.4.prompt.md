# Adversarial Review Request — Earth/Moon → Unified `dao.star` v3 (Slices 0B1, 0C, 0E) — R10 (Independent Review)

Session-ID: fb349c87-3172-4d52-8484-0aeb0c4bafe7

## Execution Mode
You are running as a headless, read-only adversarial reviewer (`--permission-mode plan`). Do not attempt to edit files, do not wait for human confirmation, and produce your complete review and final verdict directly in this response.

Use `Read`, `git diff`, and `git status` on the authorized paths below to inspect the implementation and tests directly.

---

## Authorized Paths (under `/Users/sto/workspace/datomworld`)
- Specification (R7): `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`
- Design doc: `docs/design/dao.star.md`
- Prior R9 review log (for context on B3, M2a, M2b): `collab/dao-star/1798713300000-reviewer-earth-moon-slices-0b1-0c-0e-r9.gpt-6.3-astra.stdout.log`
- Slice 0E implementation & tests:
  - `src/cljc/dao/star/driver.cljc`
  - `test/dao/star/driver_mode2_test.cljc`
  - `test/dao/star/driver_test.cljc`
  - `test/dao/star/driver_peer_test.cljc`
  - `test/dao/star/dual_peer_test.cljc`
  - `src/cljc/yin/vm/engine.cljc`
  - `src/cljc/yin/vm/ucf/holder/kernel.cljc`
  - `src/cljc/dao/await.cljc`
- Slices 0B1 & 0C implementation & tests:
  - `src/dev/check_no_cart_dep.clj`
  - `test/dev/check_no_cart_dep_test.clj`
  - `test/datomworld/demo/earth_moon_contract_test.cljc`
  - `test/dao/postgraphics/world_test.cljc`
  - `test/yang/gui/world_test.cljc`
  - `test/dao/nao/wgpu/dependency_test.clj`

---

## Context & Hard Architectural Constraints
We are implementing the signed-off **Earth/Moon → Unified `dao.star` v3** specification (R7) slice-by-slice.
- **Slices 0B1 & 0C**: Gate 16 (`check-no-cart-dep` across `clj`, `cljs`, `cljd`, `jolt`), Earth/Moon contract tests, World tests, and `dao.nao.wgpu.dependency-test`.
- **Slice 0E**: Unified `dao.star.driver` Mode 2 custody, continuation admission, ingress/egress framing, backpressure, cancellation, and halt semantics.
- **Hard Architectural Constraints**:
  1. Zero direct or transitive dependency on `dao.star.cart*` from any Earth/Moon, `dao.star` (non-cart), `dao.gui`, `dao.postgraphics`, `yang.postgraphics`, `yang.html`, or `dao.html.router` namespace (Gate 16).
  2. Preserve `dao.nao.wgpu` closure (`dao.nao.wgpu.dependency-test`).
  3. Keep `yang.html` / `dao.html.router` injectable.
  4. `dao.star.driver` is the sole `:facts` publisher; folding `:facts` with `facts/index-step` must always match `driver/latest`.

---

## Summary of R10 Structural Fixes Under Review

In R9, the prior reviewer verified all 6 test/portability suites and returned `REQUEST_CHANGES` on 3 remaining Slice 0E defects (B3, M2a, M2b). R10 closes all 3 structurally in `src/cljc/dao/star/driver.cljc` with regression tests in `test/dao/star/driver_mode2_test.cljc`:

1. **B3 (BLOCKER) — Full Idle-Parked Invariant (`idle-parked-vm?` + Single-Waiter `valid-wait-set?`)**:
   - Added `idle-parked-vm?` (invoked by both `parked-ucf-machine?` and `parked-await-result?`) requiring `satisfies? vm/IVM`, `(:blocked? vm-state)` true, not `:halted?`/`:yielded?`, `(not (engine/active-continuation? vm-state))`, empty `:ready-queue`, empty `:installs`, empty `:parked`, and `(nil? (vm/gate-mode vm-state))`.
   - Tightened `valid-wait-set?` to require `(= 1 (count ws))` and `(= :next (:reason (first ws)))` bound via `valid-cursor-binding?` to `(:vm-in sess)` at the unread frontier (`anchor-newest` / `:exported-vm-in-cursor`, `:dao.stream/blocked`).
   - Regression test: `r10-b3-ready-queue-and-non-idle-continuations-rejected-across-all-four-modes` (all 4 modes, with/without `:step-budget 300`, plus `:parked` and duplicate `:wait-set`).

2. **M2a (MAJOR) — Single Centralized Settlement Gate (`settle-exchange!`)**:
   - Added `settle-exchange!`, which observes ingress gaps and `:terminal` events via `observe-ingress-terminals!` immediately before emitting, re-verifies exchange lease authority via `exchange-authority-valid?`, and dispatches bounded halted-reply framing or `answer-checked!`.
   - Routed every direct, deferred, and hand-back one-shot settlement path through `settle-exchange!`: `publish!` (winner + `staged-superseded`), `admit-successor!` (`:stale-occurrence` disposals), `handle!` (halted peer + stale replies), and `drain-pending-egress!` (`:deferred-replies`).
   - Regression test: `r10-m2a-mid-delivery-terminal-suppresses-direct-settlement-paths` (covering `cancel-export-checked!` replay, post-blocked-`:facts` replay, and `admit-successor!` disposal).

3. **M2b (MAJOR) — Halted-Lineage HTTP Settlement Across `:staged-superseded` & Ingress `:wait`**:
   - Removed `(not halted?)` guard around `staged-superseded` in `publish!` so superseded live HTTP exchanges on a halting transition settle via `settle-exchange!` with `:halted-reply? true :http/status 409`.
   - Added explicit `(:halted? sess)` branch in `handle!` for routed HTTP peer exchanges (`(and (:halted? sess) (some? peer) (not (stream-peer? peer)) (some? exchange))`) before `past-bound?`/`holding?`, preserving `:terminal` cancellation, lease verification, bounded reply backpressure, and legacy `(nil? peer)` `begin!` behavior.
   - Regression test: `r10-m2b-halt-preserves-outstanding-http-settlements` (all 4 combinations of `max-pending-inputs` `[1 2]` × `block-http?` `[false true]`).

---

## Local Verification Already Executed
- 11-namespace JVM test battery (`dev.check-no-cart-dep-test`, `dao.star.custody-test`, `dao.star.cart.mode2-integration-test`, `dao.star.driver-mode2-test`, `dao.star.driver-test`, `dao.star.driver-peer-test`, `dao.star.dual-peer-test`, `datomworld.demo.earth-moon-contract-test`, `dao.postgraphics.world-test`, `yang.gui.world-test`, `dao.nao.wgpu.dependency-test`): **Ran 163 tests containing 3117 assertions. 0 failures, 0 errors.**
- Standalone JVM Gate 16 CLI (`check-no-cart-dep`): **No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected** (exit 0).

---

## Review Checklist & Required Output
1. Inspect `git status`, `git diff`, and the relevant source/test files in full where needed.
2. Adversarially audit **B3**, **M2a**, and **M2b** for any remaining structural bypasses, edge cases, backpressure leaks, portability issues (`clj`/`cljs`/`cljd`), or regressions against legacy `driver_test.cljc` / `driver_peer_test.cljc` / `dual_peer_test.cljc`.
3. Verify the 4 hard architectural constraints remain intact.
4. Report findings grouped by severity (`BLOCKER`, `MAJOR`, `MINOR`) with exact file paths, line numbers, and concrete reproduction/reasoning for any defect found.
5. End with an explicit verdict: **`APPROVE`** or **`REQUEST_CHANGES`**.
