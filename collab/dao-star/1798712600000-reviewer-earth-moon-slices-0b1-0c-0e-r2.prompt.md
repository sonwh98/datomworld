# Review Request (R2): Earth/Moon → Unified `dao.star` v3 — Slices 0B1, 0C, and 0E

Please review the R2 remediation for all findings from your R1 `REQUEST_CHANGES` review (`collab/dao-star/1798712500000-reviewer-earth-moon-slices-0b1-0c-0e.gpt-6.3-astra.stdout.log`) against the signed-off R7 plan (`collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`).

## Summary of Fixes by Finding

### Blockers (B1–B4)
- **B1 (No `dao.star.cart*` dependency in non-cart namespaces / tests)**:
  - Decoupled `src/cljs/dao/star/mode2_browser.cljs` from `dao.star.cart*`.
  - Created `src/cljs/dao/star/cart/mode2_browser.cljs` and updated `shadow-cljs.edn` `:mode2-cart` `:init-fn` to `dao.star.cart.mode2-browser/init`.
  - Decoupled `test/dao/star/custody_test.cljc` using a local register VM fixture.
  - Moved cart-specific Mode 2 tests under `test/dao/star/cart/mode2_integration_test.cljc` and `test/dao/star/cart/mode2_browser_e2e_test.clj`.
- **B2 (`admit-successor!` authoritative `:facts` append before `:latest` mutation / peer projection)**:
  - `src/cljc/dao/star/driver.cljc` (`admit-successor!`): appends `(facts/consumption s successor-token expected)` to `(:facts config)` BEFORE mutating `:latest`, clearing Mode 2 state, or projecting to peers; fails closed with `:admit-successor-rejected` / `:facts-append-failed` if append returns non-ok.
  - Verified in `test/dao/star/driver_mode2_test.cljc` (`admit-successor-commits-authoritative-fact-before-mutating-latest` + `folded-head` invariant asserting `facts/index-step` fold == `(:occurrence (driver/latest drv s))`).
- **B3 (Unified continuation after Mode 2 hand-back across all 3 kernels)**:
  - `src/cljc/dao/star/driver.cljc` (`consume!`, `admit-successor!`): removed separate `run-machine-replay!`; unified `consume!` to step `:machine` via `(holder-kernel/run machine (:step-budget config))` (with `machine-yielded?` budget-yield handling) when `:machine` is active, and `:result` otherwise. `admit-successor!` clears stale `:result` when installing `:machine` (and clears `:machine` when installing `:result`).
  - Verified in `test/dao/star/driver_mode2_test.cljc` (`post-hand-back-sequential-inputs-across-all-three-kernels`): sequential ordinary inputs `10 -> 17 -> 18` with fact barrier across `[:semantic :stack :register]`.
- **B4 (`cancel-export!` / `admit-successor!` custody fencing)**:
  - `src/cljc/dao/star/driver.cljc`: added `cancel-export-checked!` `[driver s k]` fenced strictly to `:exporting` (never `:remote`, returning `:already-remote`) with non-nil matching custody identity `k`; updated 2-arity and 3-arity `cancel-export!` to delegate to `cancel-export-checked!`.
  - `admit-successor!` unconditionally requires non-nil matching `:custody-occurrence` (`:missing-custody-occurrence` / `:custody-mismatch`) and non-nil `:successor-token` (`:invalid-successor-token`).
  - Verified in `test/dao/star/driver_mode2_test.cljc` (`mode2-custody-fencing-cancel-and-admit-guards`).

### Majors (M1–M5)
- **M1 (No silent relabeling of pre-export held inputs on `admit-successor!`)**:
  - `src/cljc/dao/star/driver.cljc`: `validate-pending-input` checks routing `:token`, canonical `:input :dao.star/occurrence`, and `:held-occurrence` against `expected-occ`. On `admit-successor!`, pre-export held inputs targeting the already-consumed occurrence are disposed as `:stale-occurrence` and any live reply peer/exchange is answered with `:stale-head` (HTTP 409 / stream resync) projecting `next-latest`. On `cancel-export!`, public occurrence is unchanged so valid held inputs replay cleanly.
  - Verified in `test/dao/star/driver_mode2_test.cljc` (`held-pre-export-input-is-not-silently-relabeled-on-admit-successor`).
- **M2 (HTTP 409 vs 200 status before `:http/head`, partial HTTP backpressure queuing, and stream-peer resync)**:
  - `src/cljc/dao/star/driver.cljc`: `answer!` computes HTTP status (`409` for `:stale-head`, `200` for `:ok`) before emitting `:http/head`; `emit-checked!` returns remaining effects on partial write failure; added `answer-checked!`, `emit-or-queue!`, `deliver-stream-peers!`, and `drain-pending-egress!` (invoked in `session-step!`) for `:pending-egress` queuing and `:peer-resync` / `:peer-egress-full` recovery.
  - Verified in `test/dao/star/driver_mode2_test.cljc` (`answer-http-status-backpressure-and-stream-peer-resync`).
- **M3 (Unconditional lineage lease refresh on custody transitions)**:
  - `src/cljc/dao/star/driver.cljc`: added `refresh-custody-lease!` calling `(holder/step! agent)` unconditionally at entry of `begin-export-checked!`, `mark-remote!`, `cancel-export-checked!`, and `admit-successor!`.
  - Verified in `test/dao/star/driver_mode2_test.cljc` (`custody-transitions-refresh-lineage-lease-without-driver-step`).
- **M4 (Reader-based Gate 16 checker + comprehensive tests)**:
  - Rewrote `src/dev/check_no_cart_dep.clj` using `clojure.tools.reader` (`:read-cond :preserve`, `reader/*alias-map*`, explicit `expand-conds` on `(ns ...)` and top-level `(require ...)`, fail-closed on malformed source or missing roots, hyphenated `dao.star.cart*` matching, `#?@` splicing, prefix lists, cross-runtime isolation across `#{:clj :cljs :cljd :jolt}`).
  - Added `test/dev/check_no_cart_dep_test.clj`.
- **M5 (`dao.postgraphics.world/material?` Blinn-Phong field restriction + tests)**:
  - `src/cljc/dao/postgraphics/world.cljc`: restricted `:base-color-factor`, `:specular`, and `:shininess` strictly to `(= :material/blinn-phong (:model m))`.
  - `test/dao/postgraphics/world_test.cljc`: added cross-model negative tests and Merkle address mutation test.

### Minors (m1–m3)
- **m1**: `src/cljc/dao/star/ui.cljc` rejects legacy render-state op kinds (`"state"` namespace and `excluded-op-kinds #{:frame/clear}`); Gate 1 in `test/datomworld/demo/earth_moon_contract_test.cljc` asserts both `ui/snapshot` (`:target-leakage`) and `yang.gui/compile` (`:dao.gui/unsupported-world-op`).
- **m2**: `test/datomworld/demo/earth_moon_contract_test.cljc` guards `ratio-value?` with `#?(:cljd nil :jolt nil :clj (is (true? (ratio-value? 1/2))))`.
- **m3**: `src/cljc/dao/star/driver.cljc` adds `:max-diagnostics` (default 64), `:max-pending-inputs` (default 16), `:pending-inputs-overflow`, and periodic `expire-pending-inputs!` in `session-step!`. Verified in `test/dao/star/driver_mode2_test.cljc` (`pending-input-lifecycle-and-bounded-retention`).

## Verification Results

1. **Full JVM Test Battery** (`clojure -Sdeps '{:aliases {:dev-test {:extra-paths ["src/dev" "test/dev"]}}}' -M:test:dev-test` across `check-no-cart-dep-test`, `dao.star.custody-test`, `dao.star.cart.mode2-integration-test`, `dao.star.driver-mode2-test`, `dao.star.driver-test`, `dao.star.driver-peer-test`, `dao.star.dual-peer-test`, `datomworld.demo.earth-moon-contract-test`, `dao.postgraphics.world-test`, `yang.gui.world-test`, `dao.nao.wgpu.dependency-test`):
   - **150 tests, 2,664 assertions, 0 failures, 0 errors**.
2. **Gate 16 CLI Check** (`clojure -Sdeps '{:aliases {:dev-check {:extra-paths ["src/dev"]}}}' -M:dev-check -m check-no-cart-dep`):
   - Exit 0: `No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected`.

Please audit all modified and new files and return your verdict (`APPROVE` or `REQUEST_CHANGES` with any remaining findings).
