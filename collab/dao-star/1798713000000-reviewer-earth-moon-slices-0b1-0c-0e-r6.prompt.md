# R6 Adversarial Review — Slices 0B1, 0C, and 0E (Final 4 R5 Findings Closed)

Please review the R6 updates in `src/cljc/dao/star/driver.cljc` and `test/dao/star/driver_mode2_test.cljc` addressing all 4 remaining findings from R5 (`B2`, `B3`, `M2a`, `M2b`).

## Changes Applied for R6

1. **B2 (Write-only `:facts` restart & `:gap?` check on readable `:facts`)**:
   - `make-driver` now tracks `:history-reconciled?`:
     - When `(:facts config)` satisfies `stream/IDaoStreamReader`, `lease/drain` is checked for `(:gap? r)`; if gapped, `:history-reconciled?` is `false`; otherwise it folds with `facts/index-step` to seed `:seen-occurrences` and sets `:history-reconciled? true`.
     - When `(:facts config)` is write-only, `:history-reconciled?` is `true` only when the caller explicitly provides both `(:seen-occurrences config)` and `(:used-custody-grants config)` as collections; otherwise `false`.
   - `admit-successor!` rejects with `:unreconciled-history` before appending to `:facts` whenever `(not (:history-reconciled? d))`.
   - Added regression tests in `admit-successor-commits-authoritative-fact-before-mutating-latest` covering both unreconciled write-only restart (`:unreconciled-history`) and explicitly reconciled write-only restart (rejects retired `s1` as `:reused-successor-token`, admits fresh successor).

2. **B3 (Exact VM continuation validators & foreign stream prohibition)**:
   - `dao.star.driver` now uses `yin.vm.debruijn-register-effects/continuation-defect` for `:yin.debruijn.register` wait entries, `yin.vm.debruijn.stack/continuation-defect` (with `stack/boundary-ops` and `:images` fallback from VM state) for `:yin.debruijn.code` wait entries, `valid-semantic-wait-entry?` (segment in `:code`, valid `:deliver`/`:pc`/`:site`/`:window`/`:env`/`:k`) for semantic UCF wait entries, and `valid-ast-walker-k?` (walking `:next` and verifying every node `:type` against ASTWalker's `continuation-types`) for `dao.await` wait entries.
   - `binds-session-streams?` now forbids any non-internal (`fixed-resource-keys`) stream handle (`IDaoStreamReader` / `IDaoStreamWriter`) in `:resources` or any env map (`:env`, `:free-env`, `[:proc :env]`) that is not `identical?` to `(:vm-in sess)` or `(:vm-out sess)`.
   - Added regression tests in `post-hand-back-sequential-inputs-across-all-three-kernels` covering `:register` `:pc -1`, `:stack` `:pc -1`, `dao.await` `:k {}`, and `dao.await` retaining a foreign output stream with `:vm-out` added as an unused resource and `'out` removed from `:env`.

3. **M2a (`observe-ingress-terminals!` subscription drop & `admit-successor!` ingress fence)**:
   - `observe-ingress-terminals!` now runs `drop-subscription` for every terminated key (clearing `:subs`, `:sub-routes`, `:sub-staged`, `:sub-last-write`, `:sub-resync`, and `:pending-egress`) and strips terminated keys from `:pending-inputs`, `:staged-superseded`, and `:deferred-replies`.
   - `admit-successor!` now invokes `(observe-ingress-terminals! driver s)` right after `refresh-custody-lease!`, rejects with `:gapped` before appending to `:facts` on an ingress gap, and re-reads fresh session state before `select-replayable-pending!` and settlement.
   - Added regression tests covering blocked subscription terminated while `:facts` is blocked (zero orphan `[:http/chunk]`), `:terminal` immediately before `admit-successor!` (suppresses HTTP 409), and ingress ring-buffer gap immediately before `admit-successor!` (fences with `:gapped`, zero `:facts` append).

4. **M2b (Bounded overflow recovery without permanently dropping live HTTP replies or open subscription updates)**:
   - Added session fields `:sub-resync #{}` and `:deferred-replies []` (initialized in `begin!`, cleared in `forget!` and on `:terminal`).
   - `patch!` records `k` in `:sub-resync` when aggregate `:max-pending-exchanges` capacity is full (instead of permanently dropping the update) and clears `k` from `:sub-resync` on successful write.
   - `answer-checked!` enqueues overflowed one-shot HTTP replies into bounded `:deferred-replies` (capped at `:max-pending-inputs`, deduplicated by `subscription-key`) without emitting an orphan `:http/head`.
   - `drain-pending-egress!` drains `:deferred-replies` (re-verifying exchange authority and capacity) and re-projects `:sub-resync` open subscriptions against `:latest` once capacity frees.
   - Updated the one-shot overflow test and added regression tests for `:max-pending-exchanges 1` with GPU winner + 2 superseded HTTP 409 losers (both receive framed 409 after recovery) and 2 already-open subscriptions across a blocked update (both converge to `count=6` after recovery).

## Local Verification Already Run (JVM)

- Full 11-namespace JVM test battery (`dev.check-no-cart-dep-test`, `dao.star.custody-test`, `dao.star.cart.mode2-integration-test`, `dao.star.driver-mode2-test`, `dao.star.driver-test`, `dao.star.driver-peer-test`, `dao.star.dual-peer-test`, `datomworld.demo.earth-moon-contract-test`, `dao.postgraphics.world-test`, `yang.gui.world-test`, `dao.nao.wgpu.dependency-test`): **150 tests, 2,861 assertions, 0 failures, 0 errors**.
- Standalone JVM Gate 16 CLI (`check-no-cart-dep`): **exit 0** (`clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected`).

Please verify all 4 R5 findings (`B2`, `B3`, `M2a`, `M2b`) against `src/cljc/dao/star/driver.cljc` and `test/dao/star/driver_mode2_test.cljc`, run any cross-platform/Babashka checks you deem necessary, and emit your R6 verdict (`APPROVE` or `REQUEST_CHANGES`).
