# Re-Review Request (R8): Slices 0B1, 0C, 0E — Closing Final 3 R7 Findings (B3, M2a, M2b)

Following your R7 `REQUEST_CHANGES` review (`collab/dao-star/1798713100000-reviewer-earth-moon-slices-0b1-0c-0e-r7.gpt-6.3-astra.stdout.log`), all 3 remaining findings in `src/cljc/dao/star/driver.cljc` and `test/dao/star/driver_mode2_test.cljc` have been structurally closed.

## Summary of R8 Fixes

### 1. B3 (BLOCKER) — Canonical Continuation Validation Across Semantic, Native, and ASTWalker Modes
- **Semantic VM (`valid-semantic-wait-entry?`)**:
  - Replaced the hand-rolled semantic validator with canonical conversion (`semantic-env->canonical`, `semantic-return->canonical`, `semantic-wait-entry->canonical`) delegated directly to `yin.vm.semantic.frame/task-defect` and `yin.vm.semantic.frame/defect` (`:wait` context).
  - Enforces exact register window liveness (`analysis/saved` — missing/extra/out-of-scope registers rejected), return-frame validation, free-env consistency, delivery shape/destination, and site/pc bounds.
- **Cursor Binding Across All 4 Modes (`valid-cursor-binding?`)**:
  - For `:next` wait entries across `:semantic`, `:register`, `:stack`, and `:await`, verifies `:cursor-ref` is a valid `:cursor-ref` map, authentic under `:capability-secret` via `yin.vm.engine/authentic-ref?` when present, resolves to a minted cursor cell in `resources` with matching `:stream-id`, non-nil `:cursor`, not `:yin.k/unminted`, and `identical?` to `vm-in` (plus optional `:stream` override check).
- **ASTWalker Continuation Frames (`valid-ast-node?`, `valid-ast-walker-callable?`, `valid-ast-walker-k-node?`, `valid-ast-walker-k?`)**:
  - Recursively validates AST nodes (all 18 ASTWalker node types, Rule R reserved names, depth cap) and callables (host `fn?`, owned `values/closure?` with valid params/env/body, or owned `values/continuation?` with valid `:k`).
  - Validates `:eval-operand` `:fn` / `:operands` / `:evaluated`, `:eval-test` `:consequent` / `:alternate`, `:eval-stream-put-val` authentic `:stream-ref`, `:eval-define` non-reserved `:name`, and `:eval-resume-val` live `:parked` IDs.
- **Regression Test**: `r8-b3-non-executable-continuations-rejected-before-publication` covers all 5 R7 B3 payloads (`:window {}`, semantic `:cursor-ref` removed, await `:cursor-ref` removed, await `:eval-operand` `:fn 42`, await `:eval-test` empty `{}` branches) and asserts zero consumption facts, unchanged `:latest`, retained `:remote` custody, and 5 `:invalid-continuation` diagnostics.

### 2. M2a (MAJOR) — Per-Iteration Terminal Observation & Termination Before Reply-Agent Wait
- **`read-messages!`**: Calls `(observe-ingress-terminals! driver s)` on every loop iteration before reading/dispatching the next ingress message, so stale requests + `:terminal` deposited during an egress append are observed immediately rather than escaping a stale snapshot.
- **`handle!`**: Moved `terminated? :consumed` ahead of `:subscribe`, `reply-agent` `:wait`, Mode 2 holding, and `consume!`, so a terminated stale request whose exchange grant was never observed is discarded cleanly without blocking subsequent ingress or emitting HTTP effects.
- **Regression Test**: `r8-m2a-mid-dispatch-terminal-and-unobserved-grant-discard` verifies both (a) mid-dispatch stale request + `:terminal` injected during `:req-1` egress append emits 0 effects for `:req-2`, and (b) terminated stale request without an exchange grant does not block a following GPU input.

### 3. M2b (MAJOR) — Saturated Current-Input Backpressure & Preserved Held-Input Settlements
- **Current HTTP `:input` backpressure (`handle!`)**: Added `(and current-input? (not (can-accept-http-reply? driver s request))) :wait` before `(consume! driver s request)` so current HTTP inputs reserve settlement capacity before consuming when both `:pending-egress` and `:deferred-replies` are saturated.
- **Preserved bounded settlements (`answer-checked!`, `publish!`, `admit-successor!`)**: Added `preserve?` (`(or (:committed-reply? request) (:preserve-settlement? request))`) in `answer-checked!` so already-committed replies and bounded held-input settlements (`publish!` `live-superseded` and `admit-successor!` `:stale-occurrence` now pass `:preserve-settlement? true`) are never silently dropped when `:deferred-replies` is at `max-deferred`.
- **Regression Tests**:
  - Updated `r7-m2b-saturation-backpressure-and-halt-during-overflow` halt-during-overflow subtest to fill `:pending-egress` (1/1) with `:deferred-replies` (0/1) so `:req-halt` halts immediately during overflow and drains `[:http/head :http/end]` (200) on unblock.
  - Added `r8-m2b-saturated-current-and-held-http-settlements` verifying all 3 R7 M2b saturation scenarios under `:max-pending-exchanges 1, :max-pending-inputs 1`:
    1. Current HTTP `:input` pauses via `:wait` under saturation and completes HTTP 200 after unblock.
    2. Held HTTP input replayed on `cancel-export-checked!` under saturation commits and completes HTTP 200 after unblock.
    3. Held HTTP input disposed on `admit-successor!` under saturation commits hand-back and completes HTTP 409 after unblock.

## Verification Executed
- Full 11-namespace JVM test suite (`dev.check-no-cart-dep-test`, `dao.star.custody-test`, `dao.star.cart.mode2-integration-test`, `dao.star.driver-mode2-test`, `dao.star.driver-test`, `dao.star.driver-peer-test`, `dao.star.dual-peer-test`, `datomworld.demo.earth-moon-contract-test`, `dao.postgraphics.world-test`, `yang.gui.world-test`, `dao.nao.wgpu.dependency-test`): **157 tests, 2,963 assertions, 0 failures, 0 errors**.
- Standalone JVM Gate 16 CLI (`clojure -Sdeps '{:aliases {:dev-check {:extra-paths ["src/dev"]}}}' -M:dev-check -m check-no-cart-dep`): **exit 0** (`clj=1060ns/212protected, cljs=858ns/200protected, cljd=844ns/191protected, jolt=1089ns/223protected`).

## Requested Review Scope (R8)
1. Adversarially verify B3, M2a, and M2b fixes against `src/cljc/dao/star/driver.cljc` and `test/dao/star/driver_mode2_test.cljc`.
2. Re-run the verification suite including `bb` Gate 16, JVM Gate 16, JVM 11-namespace tests, CLJS, CLJD, and `dao.nao.wgpu.dependency-test`.
3. Return `APPROVE` or `REQUEST_CHANGES` with concrete file/line evidence for any remaining defect.
