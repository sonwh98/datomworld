# Adversarial Code Review — Earth/Moon Slices 0B1, 0C, and 0E (R7)

This is round **R7** of the Slices **0B1, 0C, and 0E** review, addressing the 4 remaining edge cases raised in R6 (`collab/dao-star/1798713000000-reviewer-earth-moon-slices-0b1-0c-0e-r6.gpt-6.3-astra.stdout.log`).

## Scope of R7 Changes

Only two files were modified since R6:
- `src/cljc/dao/star/driver.cljc`
- `test/dao/star/driver_mode2_test.cljc`

### 1. B2 (BLOCKER) — Readable `:facts` history read errors fail closed
- Replaced `lease/drain`-based history startup reconciliation in `make-driver` with `reconcile-facts-history`, which opens a cursor at `stream/anchor-oldest` and loops `stream/next`.
- Returns `[true (set (keys (:occurrence idx)))]` **only** when `stream/cursor` succeeds and `stream/next` terminates cleanly on `:dao.stream/blocked` or `:dao.stream/end`.
- Any cursor error or non-terminal `next` outcome (`:dao.stream/transport-error`, `:dao.stream/refused`, `:dao.stream/gap`, `:dao.stream/invalid-cursor`, `:dao.stream/cursor-mismatch`, etc.) returns `[false #{}]`, leaving `:history-reconciled? false` so `admit-successor!` fails closed with `:unreconciled-history` without appending any consumption fact.
- **Regression test**: `r7-b2-facts-history-read-failure-fails-closed` (covers `next` returning `:transport-error`, `:refused`, `:gap`, and `cursor` returning `:transport-error`).

### 2. B3 (BLOCKER) — Semantic `:deliver`/`:k` validation & ASTWalker per-type continuation frame payload validation
- Added `valid-semantic-return-frame?` and upgraded `valid-semantic-wait-entry?` to validate:
  - `[:deliver :rd]` against the actual suspended instruction's destination register `(nth site-inst 1)` for suspending instructions (`#{:stream-next :stream-put :call :ffi-call}`),
  - `:return` delivery against tail `:call`,
  - all `:k` return frames.
- Added `valid-ast-walker-k-node?` validating required payload fields for all 13 `yin.vm.ast_walker` continuation node types (`:eval-operator`, `:eval-operand`, `:eval-test`, `:dao.stream.apply/eval-operand`, `:dao.stream.apply/request-sent`, `:dao.stream.apply/eval-call`, `:eval-stream-put-target`, `:eval-stream-put-val`, `:eval-stream-close-source`, `:eval-stream-cursor-source`, `:eval-stream-next-cursor`, `:eval-define`, `:eval-resume-val`), rejecting malformed frames such as `{:type :eval-operator}` missing `:frame` before any consumption fact is appended.
- **Regression test**: `r7-b3-semantic-deliver-and-ast-walker-k-payload-validation`.

### 3. M2a (MAJOR) — Same-pass `:terminal` behind stale HTTP `:input`
- `read-messages!` now invokes `(observe-ingress-terminals! driver s)` up front (stopping immediately on `:gapped`) and passes `term-keys` into `handle!`.
- `handle!` suppresses `:subscribe`, Mode 2 held inputs, and immediate stale HTTP 409 replies whenever the exchange is already in `term-keys`.
- **Regression test**: `r7-m2a-same-pass-terminal-suppresses-stale-http-reply`.

### 4. M2b (MAJOR) — Saturation backpressure (`:wait`) & halt-during-overflow drain/preserve
- Added `can-accept-http-reply?` and admission backpressure (`:wait`) in `handle!` when an immediate stale HTTP reply cannot fit in either `:pending-egress` or `:deferred-replies` (leaving the 3rd loser unconsumed in `:ingress` until capacity frees rather than consuming and dropping it).
- Moved `:deferred-replies` draining in `drain-pending-egress!` outside `(when holding? ...)` so halted sessions still drain authorized deferred replies (including `:halted-reply?` entries).
- In `publish!`, when `(and peer halted?)` and `(not (can-queue-exchange? driver s k))`, unconditionally enqueues `(assoc request :halted-reply? true)` into `:deferred-replies` so the single final halted HTTP response is preserved and delivered on recovery.
- **Regression test**: `r7-m2b-saturation-backpressure-and-halt-during-overflow`.

## Local Verification (JVM + Gate 16)
- **11-namespace JVM test battery** (`dev.check-no-cart-dep-test`, `dao.star.custody-test`, `dao.star.cart.mode2-integration-test`, `dao.star.driver-mode2-test`, `dao.star.driver-test`, `dao.star.driver-peer-test`, `dao.star.dual-peer-test`, `datomworld.demo.earth-moon-contract-test`, `dao.postgraphics.world-test`, `yang.gui.world-test`, `dao.nao.wgpu.dependency-test`):
  - **154 tests, 2,913 assertions, 0 failures, 0 errors**.
- **Standalone JVM Gate 16 CLI** (`clojure -Sdeps '{:aliases {:dev-check {:extra-paths ["src/dev"]}}}' -M:dev-check -m check-no-cart-dep`):
  - Exit 0 (`No-cart dependency check OK: clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected`).

## Requested Review
Please adversarially verify all 4 R6 findings (B2, B3, M2a, M2b), run your preferred verification battery (including `bb` Gate 16, CLJS, and CLJD portability checks), confirm no regressions were introduced, and issue your verdict (`APPROVE` or `REQUEST_CHANGES`).
