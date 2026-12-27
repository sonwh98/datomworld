# Independent Second-Opinion Adversarial Review (R2) — Track 4 `feat/p4-r7-engine-readiness`

**Reviewer:** Gemini Neon High (independent cross-family second opinion)
**Worktree / Branch:** `/Users/sto/workspace/datomworld-p4-r7-readiness` (`feat/p4-r7-engine-readiness` vs `f9a2075de`)
**Scope:** Working diff across [`src/cljc/dao/engine.cljc`](../../src/cljc/dao/engine.cljc), [`src/cljc/yang/postgraphics/wgpu/compute.cljc`](../../src/cljc/yang/postgraphics/wgpu/compute.cljc), and [`test/dao/engine_test.cljc`](../../test/dao/engine_test.cljc) (post-R11 + R12, following Codex R6/R7 sign-off).

---

## Summary of Prior Fixes Verified Clean

Before listing newly discovered gaps, the following areas were independently re-verified against the post-R12 working tree:

1. **R10 P1-A (CPU-only open residency):** Verified closed. `make-custody` initializes `:buf/a` `:gpu-resident?` to `(boolean gpu?)` (`(= :wgpu backend)`), so CPU-only opens refuse GPU reader registration (`:buffer-reused`, `:observed-gpu-resident? false`, custody unchanged) and flag `:buf/a` `:needs-restore` on exact switch to `:wgpu` until `confirm-restore`.
2. **R11 P1-B (strict boolean failure evidence):** Verified closed. [`apply-result-fact`](../../src/cljc/dao/engine.cljc#L974-L1005) checks `(and (boolean? compute-submitted?) (boolean? write-failed?))` and drops masking `(boolean ...)` wrappers; omitted, `nil`, or non-boolean flags quarantine `:buf/b` (`:failed-write`) and halt `:halted-quarantine`, while definite `:cpu` failures stay retryable.
3. **`yang.postgraphics.wgpu.compute`:** Clean. `enqueue` validates lane, map shape, and epoch match; `advance-epoch` enforces strictly increasing `u32` epochs and drops stale queued work; `pop-lane` double-checks epoch before stamping monotone requests; `schedule-turn` enforces `compute-reserve < total-budget` and prevents display starvation. No reader conditionals or OS branches in `compute.cljc`.
4. **Portability / R12 Dart fix:** Clean. All reader conditionals across `dao/engine.cljc` and `dao/engine_test.cljc` place `:cljd` before `:clj` (and R12's 8 `:cljd cljd.core/ExceptionInfo` matchers target `ex-info` directly). Zero OS branches. `native/jolt-wgpu/` diff against `f9a2075de` is empty.

---

## Findings (Severity-Ranked)

### P1-1 — `retire-submitted-reader` unpins and prematurely frees a reused buffer while a newer revision's GPU reader is still in flight

**Locations:** [`register-submitted-reader`](../../src/cljc/dao/engine.cljc#L597-L625) · [`retire-submitted-reader`](../../src/cljc/dao/engine.cljc#L628-L641)

In R7, buffer lease `:pins` were keyed by `[revision lease-id]` (`r7-regression-lease-pins-are-keyed-by-revision`) so releasing a lease on an older revision cannot unpin a newer revision on the same physical buffer. The sibling submitted-GPU-reader tracking was **not** updated:

- `register-submitted-reader` stores bare `reader-id` (not `[revision reader-id]`) in `[:custody :buffers buf-id :submitted-readers]` (line 609).
- `retire-submitted-reader` checks only `(contains? (get-in state [:custody :buffers buf-id :submitted-readers]) reader-id)` (line 633) — it neither scopes by `revision` nor verifies that `reader-id` is even registered on `(:submitted-readers entry)`.

**Reproduced in-memory probe (JVM, post-R12):**
1. Open an `:exact` `:wgpu` stage (`:buffer-budget 2`). Complete tick 1 (`:buf/b`) and tick 2 (`:buf/a`).
2. Call `(register-submitted-reader s2 [:field/dust 2] :gpu/display)` -> pins `:gpu/display` on `:buf/a`.
3. Complete tick 3 (`:buf/b`). `(can-reuse-buffer? s4 :buf/a)` is `false`.
4. Deliver a stale/duplicate `(retire-submitted-reader s4 [:field/dust 0] :gpu/display)` (tick 0 also records `:buffer :buf/a`).
5. Result: `retire-submitted-reader` returns `{:status :ok :revision [:field/dust 0] :buffer :buf/a :reader :gpu/display}`, clears `[:custody :buffers :buf/a :submitted-readers]` to `#{}`, and calls `maybe-free-buffer` -> `(can-reuse-buffer? s5 :buf/a)` flips `false -> true` while `[:published [:field/dust 2] :submitted-readers]` still holds `#{:gpu/display}`!
6. `(submit-tick s5 (ti 4))` immediately emits `:dao.engine/step-dispatched` with `:write-buffer :buf/a`, overwriting `:buf/a` while tick 2's submitted GPU reader is still in flight.

**Required fix:** Key buffer custody `:submitted-readers` by `[revision reader-id]` (mirroring `:pins` `[revision lease-id]`), check `contains?` against that pair in `retire-submitted-reader`, and add a regression test mirroring `r7-regression-lease-pins-are-keyed-by-revision`.

---

### P1-2 — `recover-device` leaves fenced prior-epoch `:submitted-readers` in `:published`, permanently blocking post-recovery reset/switch and checkpoint pruning

**Locations:** [`has-active-readers?`](../../src/cljc/dao/engine.cljc#L514-L520) · [`verify-checkpoint`](../../src/cljc/dao/engine.cljc#L1154-L1161) · [`reset-to-checkpoint`](../../src/cljc/dao/engine.cljc#L1217-L1278)

When `recover-device` invokes `(reset-to-checkpoint state new-epoch)` with `new-epoch > old-epoch`, it replaces `:custody` with fresh buffers (`:submitted-readers #{}`), fencing out all prior-epoch GPU readers. However, `:published` entries (including `existing-cp-rev` at line 1254) retain their old-epoch `:submitted-readers` sets intact.

**Reproduced in-memory probe (JVM, post-R12):**
1. Open a `:visual` `:wgpu` stage at epoch 1. Call `(register-submitted-reader s0 [:field/dust 0] :gpu/old-epoch1)`.
2. Submit tick 1 -> `:acceptance-unknown` -> `:halted-quarantine`.
3. Call `(recover-device s3 2)` then `(confirm-restore s4)`.
4. `[:published [:field/dust 0] :submitted-readers]` still contains `#{:gpu/old-epoch1}` from fenced epoch 1.
5. In epoch 2, both `(reset-to-checkpoint s5)` and `(switch-backend s5 :cpu caps)` fail with `:active-readers-present` because `has-active-readers?` scans `(vals (:published state))` for `(seq (:submitted-readers %))`.
6. After advancing tick 1 and calling `(verify-checkpoint s6 1)`, `[:field/dust 0]` is never pruned from `:published` (permanently consuming `:max-published` budget), and any late retirement of `:gpu/old-epoch1` compounds with P1-1.

**Required fix:** On new-epoch recovery (`(> new-epoch old-epoch)` in `reset-to-checkpoint`), clear `:submitted-readers #{}` across all entries in `:published` (GPU readers are strictly epoch-scoped; retained immutable CPU `:leases` remain intact).

---

### P1-3 — Physical buffer revisions diverge from the WGPU boundary across CPU execution in same-epoch backend switches (`:wgpu -> :cpu -> :wgpu`)

**Locations:** [`commit-write-buffer`](../../src/cljc/dao/engine.cljc#L468-L479) · [`confirm-restore`](../../src/cljc/dao/engine.cljc#L1285-L1314) · [`switch-backend`](../../src/cljc/dao/engine.cljc#L1396-L1406)

`commit-write-buffer` unconditionally increments `[:buffers write-id :revision]` on `:cpu` ticks (used by `buffer-matches-revision?` to invalidate prior CPU leases), even though `:cpu` execution never touches the WGPU boundary. Meanwhile, custody `:revision` is treated as the physical WGPU revision when compiling passes (`expected-revision` / `next-revision`).

Because `:exact` `switch-backend` stays in the same epoch and `confirm-restore` only flips `:state` / `:gpu-resident?` on `:active-read`, running CPU ticks between `:wgpu -> :cpu -> :wgpu` desynchronizes engine custody revisions from the physical WGPU boundary:

**Reproduced in-memory probe against `dao.nao.wgpu.mock` (JVM, post-R12):**
1. Open `:exact` `:wgpu` at epoch 1 and initialize mock buffers at epoch 1 (`:buf/a [1 0]`, `:buf/b [1 0]`).
2. Switch to `:cpu` (exact mode, epoch 1). Run 2 CPU ticks: tick 1 bumps engine `:buf/b` to `[2 0]`; tick 2 bumps engine `:buf/a` to `[2 0]`. Mock buffers stay at `[1 0]` / `[1 0]`.
3. Switch back to `:wgpu`. Host restores `:buf/a` on mock via `:patch` (`expected [1 0] -> next [2 0]`, which succeeds `:dispatched :submitted :completed`, advancing mock `:buf/a` to `[2 0]`) and calls `confirm-restore`.
4. Submit tick 3 on `:wgpu` -> dispatches read `:buf/a` (`[2 0]`), write `:buf/b` (custody rev `[2 0]`).
5. Compile compute pass from custody (`:buf/b expected-revision [2 0] -> next-revision [3 0]`) and execute against mock -> **refused `{:dao.nao.wgpu/event :dao.nao.wgpu/refused, :dao.nao.wgpu/reason :stale}`** because mock `:buf/b` is still at `[1 0]`.
6. With 3 CPU ticks (`:buf/b` active-read at custody `[3 0]` vs mock `[1 0]`), even restoring `:buf/b` via a single `:patch` cannot bridge `[1 0] -> [3 0]` (boundary enforces `next = expected + 1`). The same occurs from a CPU-only open after 1 CPU tick (`:buf/b [2 0]` vs fresh WGPU `:put` requiring `[1 0]`).

Note: `r7-regression-exact-mode-switch-requires-gpu-residency` only checks that `submit-tick` returns `:dao.engine/step-dispatched` without executing the compiled pass against `mock/execute`, which is why the suite did not catch this.

**Required fix:** Either decouple physical GPU revision from logical CPU lease revision (only advancing physical GPU revision on `:wgpu` commits, confirmed GPU submissions, and confirmed GPU restores), or require explicit epoch fencing / physical revision reconciliation on `:cpu -> :wgpu` transitions.

---

### P2-1 — `:lost` / `:dao.nao.wgpu/lost` is rejected as `:invalid-completion-status`, leaving an in-flight step wedged and stage `:running`

**Location:** [`apply-result-fact`](../../src/cljc/dao/engine.cljc#L943-L1018)

`dao.nao.wgpu.boundary` emits `:dao.nao.wgpu/lost` on device loss (e.g., atlas failure or facts gap). However, `apply-result-fact` does not recognize `:lost` or `:dao.nao.wgpu/lost` in either the quarantine branch or the definite-failure branch.

**Reproduced in-memory probe (JVM, post-R12):**
- Feeding `{:tick 1 :field-id :field/dust :generation 1 :request-id [1 0] :status :dao.nao.wgpu/lost}` while tick 1 is in flight returns `{:event :dao.engine/refused :reason :invalid-completion-status :status :dao.nao.wgpu/lost}`.
- The stage remains `:status :running` with `:pending-step` non-nil and `:buf/b` still `:writing` (not `:quarantined` / `:halted-quarantine`). Calling `recover-device` directly with `new-epoch > old-epoch` still clears `:pending-step`, keeping this P2 rather than P1, but the continuation fails to halt or quarantine on device loss.

**Required fix:** Handle `:lost` and `:dao.nao.wgpu/lost` (in `:status` or `:acceptance`) in the quarantine branch alongside `:acceptance-unknown` (quarantine write buffer, clear `:pending-step`, halt `:halted-quarantine` with reason `:device-lost`).

---

### P2-2 — `switch-backend` in `:visual` mode ignores `(:wgpu-available? capabilities)` (and `:exact` mode permits switching while `:halted-quarantine`)

**Location:** [`switch-backend`](../../src/cljc/dao/engine.cljc#L1378-L1431)

1. `switch-backend` checks `(:wgpu-available? capabilities)` only inside `(and (= :exact (:mode state)) (= :wgpu new-backend) ...)` (line 1391). In `:visual` mode, switching to `:wgpu` never checks `(:wgpu-available? capabilities)`.
   - **Reproduced probe:** Open a `:visual` stage with `{:wgpu-available? false}` (correctly selects `:cpu`). Calling `(switch-backend s0 :wgpu {:wgpu-available? false})` succeeds, emits `:checkpoint-restored` + `:generation-started`, and switches `:backend` to `:wgpu` with no GPU available.
2. In `:exact` mode (line 1396), `switch-backend` does not check `(has-quarantined-buffer? state)` (whereas `:visual` mode delegates to `reset-to-checkpoint` and refuses `:quarantine-requires-epoch-recovery`).
   - **Reproduced probe:** Calling `(switch-backend s2 :cpu caps)` on a `:halted-quarantine` `:exact` stage emits `:dao.engine/backend-switched` and flips `:backend` to `:cpu` (while `:status` remains `:halted-quarantine`, so dispatch stays blocked).

**Required fix:** Gate `(= :wgpu new-backend)` on `(not (:wgpu-available? capabilities))` across both modes (refusing `:gpu-unavailable`), and refuse `:exact` `switch-backend` when `(has-quarantined-buffer? state)` (`:quarantine-requires-epoch-recovery`).

---

### P3-1 — Vacuous assertion in `ab-ping-pong-custody-immutable-reads-and-fenced-recovery` & hardcoded failure flags in R4 table

**Locations:** [`test/dao/engine_test.cljc:619`](../../test/dao/engine_test.cljc#L619) · [`test/dao/engine_test.cljc:1858-2108`](../../test/dao/engine_test.cljc#L1858-L2108)

1. **Vacuous assertion (line 619):** `(is (empty? (get-in s3 [:custody :buffers :buf/a :leases])))` still checks the pre-R7 key `:leases`, which was renamed to `:pins` on custody buffers. `(get-in s3 [:custody :buffers :buf/a :leases])` is unconditionally `nil`, making `(empty? nil)` always `true`. Change `:leases` to `:pins`.
2. **R4 four-case & R11 table coverage:** All four failure cases (`compute validation-failed`, `readback validation-failed`, `readback reject`, `compute reject`) plus the omitted/partial/non-boolean cases genuinely execute the mock, forward the actual terminal event, and verify post-failure/post-recovery retries with non-vacuous assertions. Minor hardening: the positive cases pass literal `:compute-submitted?` / `:write-failed?` booleans rather than deriving them from `pass-req`'s facts in `traces` via `mock-fact` (deriving them would catch future mock/engine drift).

---

## Independent Verification Log

- `clojure -M:test -n dao.engine-test` -> **30 tests, 916 assertions, 0 failures, 0 errors**.
- `git diff --check f9a2075de` -> exit 0 (no whitespace errors).
- `git diff --stat f9a2075de -- native/jolt-wgpu/` -> empty (0 native ABI changes).
- Reader conditional audit (`git grep -n "#?"` across all three modified files) -> all `:cljd` branches precede `:clj`; 8/8 `ExceptionInfo` sites in `engine_test.cljc` use `:cljd cljd.core/ExceptionInfo`.
- Independent JVM in-memory probes against `dao.engine`, `yang.postgraphics.wgpu.compute`, and `dao.nao.wgpu.mock` reproduced P1-1, P1-2, P1-3, P2-1, and P2-2 and confirmed R11 closed the `nil`/non-boolean evidence bypass. (Jolt and physical GPU execution not run.)

**Verdict: 0 P0 · 3 P1 · 2 P2 · 1 P3**

SECOND OPINION: ISSUES
