# Cross-Family CONFIRM Review — Earth/Moon Flow DSL R7 Continuation

- **Branch / Base**: `feat/earth-moon-flow-dsl` vs `f9a2075de`
- **Scope**: `src/cljc/datomworld/demo/earth_moon_host.cljc`, `src/cljc/datomworld/demo/earth_moon_vm.cljc`, `test/datomworld/demo/earth_moon_host_test.cljc`
- **Verdict**: **`CONFIRM: CLEAN`**

All three Round-7 findings from `1798353000-architect-review-r7-earth-moon-flow-dsl.codex.findings.md` are properly resolved with non-vacuous tests, no regressions in prior R1–R6 fixes, and intact ClojureDart reader conditionals. Two minor non-blocking hygiene observations (P3) are noted below.

---

## Verification of R7 Fixes

### 1. P1 Surface Handoff (`publish-vm-surface!`, `earth_moon_host.cljc:1064-1086`) — **PASS**
- `publish-vm-surface!` acquires one dispatch claim via `claim-dispatch!`, publishes `:earth-moon/surface` followed by `:superseded` replies for all pending epoch-0 `:earth-moon/read-asset` requests under that fence (unwinding `:depth` in `finally`), and only then delivers per-fact snapshots to `:on-state` with `:while (not (retired? host))`.
- When `:on-state` retires the sender at any position, remaining sender notifications are skipped and `(peek states)` is returned without calling `pump!`, preventing `:connection-retired` throws after transfer.
- **Test & adversarial probe verification**:
  - `r7-surface-handoff-with-outstanding-reads` (`earth_moon_host_test.cljc:1668-1710`) exercises all 3 notification positions (surface fact, first supersession, last supersession) with outstanding reads `#2` (`:earth`) and `#3` (`:moon`), verifying replacement IDs `#4`/`#5` are dispatched once each on the receiver, 1 frame presents, and `:pending` ends empty.
  - Independent probes additionally verified: (a) closing the retired sender *before* the receiver pumps/ticks leaves shared rings intact and settles `#4`/`#5` + frame `#6`, while rejecting stale epoch-0 `asset-reply!`; (b) combining outstanding reads `#2`/`#3` with an in-flight async render `#4` preserves `#4` across all 3 handoff positions, settles `#5`/`#6` once each without duplicating renders, and emits/presents epoch-1 render `#7` once `#4` settles; (c) nesting `surface!` inside `interpret!` keeps `depth = 1` during `:on-state` and refuses handoff with `:predecessor-busy`.

### 2. P1 Atomic Dispatch Claim (`claim-dispatch!` / `pump!`, `earth_moon_host.cljc:462-470, 908-936`) — **PASS**
- `claim-dispatch!` retries identity-based `compare-and-set!` on the same `dispatch-state*` atom used by `retire-connection!` (`438-459`), incrementing `:depth` only when `(:retired? state)` is false and returning `false` otherwise.
- On preemption after `stream/next` and before dispatch, a retired sender exits the `pump!` loop without advancing `request-cursor`, mutating `dispatch-state*`, invoking `interpret!`, or publishing a reply. Successful claims retain the existing `try`/`finally` fence covering cursor advance, interpretation, and synchronous reply publication.
- **Test & adversarial probe verification**:
  - `r7-retirement-between-read-and-dispatch` (`earth_moon_host_test.cljc:1714-1762`) reproduces the exact barrier preemption over a real `IDaoStreamReader` wrapper and real CBOR migration, verifying cursor invariance, empty sender dispatch log, `{:retired? true :depth 0}`, and sole receiver handling of request `#1` to `:ready` with empty `:pending`.
  - Independent 25-round tight multi-threaded race probes (`pump!` vs `attach-vm-connection` with pre-lifted VM) confirmed request `#1` is always handled exactly once (never duplicated, never lost) with `:depth` returning to `0`.

### 3. P2 Closed Owner Handles (`stream-descriptor`, `earth_moon_host.cljc:331-356`) — **PASS**
- `stream-descriptor` performs two read-only probes before `flow/boot!` acquires attachments or `retire-connection!` retires `:predecessor`:
  1. `stream/cursor` at `stream/anchor-newest` rejects released non-owner attachments (`:dao.stream/closed`, `:probe :cursor`).
  2. `stream/next` at that newest cursor rejects closed/ended rings (`:dao.stream/end`, `:probe :newest`) while live rings return `:dao.stream/blocked` (or `:dao.stream/ok`), with zero probe events appended.
- **Test & adversarial probe verification**:
  - `r7-ended-owner-refused-before-retirement` (`earth_moon_host_test.cljc:1766-1799`) covers closed `:facts` and `:requests` owners (both borrowed from sender and substituted fresh rings), checking `:stream-not-live`, `:dao.stream/end`, unretired predecessor, unchanged stream tails, and continued live-sender rendering after substitution.
  - Independent probes additionally verified: (a) closed `:requests` with `:request-cursor` supplied behind tail (`:stream-not-live` / `:dao.stream/end`) and at tail (`:invalid-request-cursor` / `:dao.stream/end`), both rejecting before retirement with unchanged tails; (b) live non-owner attachment on a closed ring (`:stream-not-live` / `:dao.stream/end`, predecessor unretired and operational); (c) released non-owner attachment on `:requests` refused before retirement with live sender still operational.

### 4. Regression, Reader-Conditional, and Test Quality Checks — **PASS**
- **No regressions**: Nested pump depth counter (`r5-nested-dispatch-keeps-ownership-fenced-until-outer-settlement`), `reply!`/`asset-reply!` guards and `:on-reply`/`:on-state` handoff paths (`r6-handoff-custody-and-atomic-retirement`), `boot-flow!` non-owner attachments + partial acquisition rollback (`not-a-ring` fixture updated cleanly to support both `anchor-oldest` and `anchor-newest` so it still exercises `::flow/acquisition-failed`), `exchange!` guards, cursor advance inside fence, and `nil`-fact admission rejection (`earth_moon_vm.cljc`) all pass intact.
- **CLJD reader conditionals**: Zero bare `#?(:clj ...)` forms across all three files; every `#?` / `#?@` places `:cljd` first. Independently reading all three files with `clojure.core/read` under `#{:cljd :clj}` selected 0 scanned JVM-only symbols (`System/currentTimeMillis`, `System/nanoTime`, `System/getenv`, `Throwable`, `.addSuppressed`, `clojure.lang.IAtom`, `clojure.lang.ExceptionInfo`, `clojure.lang.APersistentVector$SubVector`, `PushbackReader`, `requiring-resolve`) and 20 host `deftest`s in `earth_moon_host_test.cljc`.
- **Non-vacuous tests**: All R7 tests perform real CBOR lift/lower, real Flow stepping over ringbuffers, and assert concrete post-transfer state, dispatch ownership, cursor positions, and stream tails.

---

## Independent Verification Runs

- **JVM test suite (7 namespaces)**: `datomworld.demo.{earth-moon-host,earth-moon-input,earth-moon-jvm,earth-moon-mac,earth-moon-scene,earth-moon-session,earth-moon-vm}-test` — **Ran 81 tests containing 5150 assertions. 0 failures, 0 errors.**
- **clj-kondo** on the 3 changed files: **0 errors, 0 warnings**.
- **cljstyle check** on the 3 changed files: **exit 0**.
- **Git diff checks**: `git diff --check f9a2075de` (**exit 0**); `git diff --exit-code f9a2075de -- native/jolt-wgpu/` (**exit 0**, empty).
- **Dart/CLJD**: Not re-compiled in this read-only review (to avoid modifying generated Flutter files); reader-conditional safety independently verified via Clojure reader with `#{:cljd :clj}`.

---

## Non-Blocking Notes (P3 — Informational Only)

1. **`pump!` trailing `:on-state` after retirement (`earth_moon_host.cljc:939-941`)**: Unlike `:on-reply`/`:on-raw-reply` (`928-935`) and `publish-vm-surface!` (`1081-1083`), the trailing `(when on-state (on-state state))` at the end of `pump!` is not guarded by `(not (retired? host))`. In the barrier preemption probe where the sender also registered `:on-state`, the retired sender still invoked `:on-state` once with stale `:opening` state after the receiver had already taken over and handled request `#1`. Safe to guard with `(when (and on-state (not (retired? host))) ...)` in a future cleanup, though no cursor, stream, or interpreter state is affected.
2. **Error-reason consistency on bad `:requests` handles (`earth_moon_host.cljc:631-635`)**: Because `validate-request-cursor!` and `newest-request-cursor` run immediately before `boot-flow!`, a closed `:requests` owner with a supplied cursor already at tail throws `{:reason :invalid-request-cursor :outcome :dao.stream/end}`, and a released `:requests` attachment without a supplied cursor throws `"Cannot open request stream cursor"` without `:reason :stream-not-live`. Refusal still occurs before `flow/boot!` and before predecessor retirement with no probe appended.
