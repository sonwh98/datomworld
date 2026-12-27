# Second-Opinion Adversarial Review — Track 3 `feat/earth-moon-flow-dsl`

**Reviewer:** Independent cross-family reviewer (Gemini Neon High)  
**Worktree:** `/Users/sto/workspace/datomworld-earth-moon-flow`  
**Branch / Baseline:** `feat/earth-moon-flow-dsl` @ `f9a2075de` (uncommitted working diff)  
**Scope:**
- `src/cljc/datomworld/demo/earth_moon_host.cljc`
- `src/cljc/datomworld/demo/earth_moon_vm.cljc`
- `test/datomworld/demo/earth_moon_host_test.cljc`

---

## Independent Verification Summary

| Check | Result |
|---|---|
| `clojure -M:test -n datomworld.demo.earth-moon-host-test` | **PASS** — 27 tests, 432 assertions, 0 failures, 0 errors |
| Adversarial Probe 1 (`reply!`/`asset-reply!` + `:on-reply` handoff) | **FAIL (P1 reproduced)** — throws `{:reason :connection-retired}` after successful handoff |
| Adversarial Probe 2 (`attach-vm-connection` partial `flow/boot!` failure) | **FAIL (P1 reproduced)** — rollback closes unretired predecessor's live `:requests` ringbuffer |
| Adversarial Probe 3 (`dispatch-depth*` unwind on `AssertionError` / `Throwable`) | **PASS** — `dispatch-depth*` returns to `0` cleanly |
| Adversarial Probe 4 (`tick!` + `:on-state` handoff) | **FAIL (same unguarded `pump!` class as P1-1)** — throws `{:reason :connection-retired}` |
| Adversarial Probe 5 (CLJD `#{:cljd :clj}` reader check on `earth_moon_host.cljc`) | **PASS** — `#{}` JVM-only symbols survive (`System/*`, `requiring-resolve`, `clojure.lang.IAtom`, `Throwable`, `.addSuppressed`) |

---

## Findings (Severity-Ranked)

### P1-1 — `reply!` (and `asset-reply!`) throws `:connection-retired` when `:on-reply` performs the documented ownership handoff

**Location:** `src/cljc/datomworld/demo/earth_moon_host.cljc:900-909` (`reply!`), and same unguarded post-`publish!` `(pump! host)` pattern in `tick!` (`:1016-1021`), `input!` (`:1030-1034`), `stop!` (`:1043-1047`), and `surface!` (`:990-998`).

**Root cause:**  
`attach-vm-connection` explicitly specifies `:on-reply` as the sanctioned ownership-transfer hook (`:555`, `:580`: *"hand off from :on-reply after settlement"*). Inside `pump!` (`:851`), the loop guards the next iteration with `(when-not (retired? host) ...)` so handing off from `:on-reply` during a synchronous reply exits cleanly.

However, when an **asynchronous** request (e.g. `:earth-moon/read-asset` settled via `asset-reply!`, or a delayed `:earth-moon/render` settled via `reply!` from `advance-window-pending!`) settles, `reply!` runs:

```clojure
(defn reply!
  [{:keys [driver on-reply on-raw-reply] :as host} {:keys [id epoch] :as req} reply]
  (publish! host (assoc reply :fact :earth-moon/reply :id id :epoch epoch))
  (when on-reply
    (on-reply host req reply))
  (when on-raw-reply
    (on-raw-reply host req reply))
  (when (= :yin-vm driver)
    (pump! host))
  (:reply (session-state host)))
```

When `:on-reply` transfers ownership via `attach-vm-connection` with `{:predecessor h1 ...}`, `h1` is legitimately retired and the receiver `h2` is live. `reply!` then unconditionally executes `(pump! host)`, whose first line (`:844`) calls `(ensure-not-retired! host)` and throws `ExceptionInfo: "Earth/Moon host connection has been retired" {:reason :connection-retired}`.

**Independent JVM reproduction (Probe 1):**
- Opened `:yin-vm` host `h1` with async `:earth-moon/read-asset` for `:earth`.
- Registered `:on-reply` to perform the documented `attach-vm-connection` handoff with `:predecessor h1 :request-cursor (:request-cursor h1)` upon `:earth` settlement.
- Called `(host/asset-reply! h1 earth-req {:status :missing})`.
- **Observed:** `h1` retired (`true`), receiver `h2` created (`true`), and `asset-reply!` threw `{:threw "Earth/Moon host connection has been retired", :data {:reason :connection-retired}}`.
- **Probe 4** confirmed the same failure when `:on-state` retires `h1` during `tick!`.

**Recommended fix:**  
Guard the follow-up pump in `reply!` with `(when (and (= :yin-vm driver) (not (retired? host))) (pump! host))` (and apply the same `(not (retired? host))` guard before the post-`publish!` `pump!` / remaining `publish!` calls in `tick!`, `input!`, `stop!`, and `surface!`). Add a regression test exercising `:on-reply` handoff during async `reply!` / `asset-reply!`.

---

### P1-2 — `boot-flow!` returns raw owner `RingHandle`s from `:dao.stream/attach`, so a partial `flow/boot!` failure in `attach-vm-connection` closes the unretired predecessor's live stream

**Location:** `src/cljc/datomworld/demo/earth_moon_host.cljc:375-391` (`boot-flow!`), `:583-599` (`attach-vm-connection`), interacting with `src/cljc/dao/stream/flow.cljc:566-567, 649` (`acquire!` / `boot!` rollback).

**Root cause:**  
`boot-flow!` supplies a `:dao.stream/attach` callback that hands out the **raw owner** `RingHandle` (`owner? = true`) directly:

```clojure
:dao.stream/attach
(fn [env]
  (if-let [h (get by-identity (:dao.stream/identity env))]
    {:dao.stream/outcome :dao.stream/ok
     :dao.stream/handle h}
    {:dao.stream/outcome :dao.stream/not-found}))
```

In `dao.stream.flow/boot!`, `acquire!` (`flow.cljc:566-567`) assumes `:dao.stream/attach` returns a disposable attachment handle (as `dao.stream.ringbuffer/attach!` produces) and records `#(stream/close! handle)` in `@acquired`. On any error later in `flow/boot!` (such as `bind-stream` or input-port `cursor!` failure at `flow.cljc:639`), `flow/boot!`'s `catch` block (`flow.cljc:649`) closes every handle in `@acquired`.

During `attach-vm-connection`, `:facts` and `:requests` are **borrowed from `:predecessor`** until `retire-connection!` succeeds (`dao.stream.flow.v2.md` §6: *"Never close borrowed handles"*). If `flow/boot!` acquires `:earth-moon/requests` (the predecessor's live owner handle) and then fails on `:earth-moon/facts` (for example, a closed `rb/attach!` attachment whose `stream/descriptor` returns `:dao.stream/ok` while `stream/cursor` returns `:dao.stream/closed`), `flow/boot!`'s rollback calls `(stream/close! (:requests h1))` on the owner handle, permanently setting `:closed? true` on the unretired predecessor's shared ringbuffer.

The existing test (`failed attach-vm-connection leaves :predecessor unretired and fully operational`, `earth_moon_host_test.cljc:2140-2182`) passed `:requests :invalid-handle`, which failed in `stream-descriptor` *before* `flow/boot!` was entered, and therefore did not catch this custody violation.

**Independent JVM reproduction (Probe 2):**
- Opened live `:yin-vm` host `h1` and pumped `:earth-moon/open`.
- Created a closed `rb/attach!` attachment `att` for `(:facts h1)` and called `(host/attach-vm-connection (assoc (migrate h1) :facts att) {:predecessor h1 :interpret! interpret!})`.
- **Observed:**
  - `attach-vm-connection` threw `Failed to boot Earth/Moon Boundary 1 flow` (`::flow/cursor-failed`).
  - `@(:retired?* h1)` remained `false`.
  - `(stream/append! (:requests h1) {:op :probe})` returned **`:dao.stream/closed`**!
  - Subsequent `(host/tick! h1 100)` on the unretired predecessor threw **`Earth/Moon Boundary 1 Flow stage faulted`** (`:dao.stream/closed`).

**Recommended fix:**  
Mint non-owner attachments via `rb/make-attacher` (`rb/attach!`) in `boot-flow!`'s `:dao.stream/attach` so `flow/boot!` rollback and `flow/close!` only close Flow's own attachments and can never close borrowed owner handles. When `close-flow!` reaches `::flow/ok` on an unretired owner connection, explicitly close the owned `facts`/`requests`/`commands` ringbuffer handles after `flow/close!` succeeds (while preserving the retired-sender path that never touches shared owner handles). Add a regression test exercising partial `flow/boot!` failure in `attach-vm-connection` and verifying the predecessor remains operational.

---

### P2-1 — Dispatch-depth fence ends before outer synchronous reply publication and is not atomically coordinated with retirement

**Location:** `src/cljc/datomworld/demo/earth_moon_host.cljc:856-870` (`pump!`), `:575-599` (`attach-vm-connection`), `:421-428` (`retire-connection!`).

**Details:**
1. In `pump!`, `request-cursor` is advanced at `:856` *before* `(swap! dispatch-depth* inc)` at `:858`, and `(swap! dispatch-depth* dec)` runs in `finally` at `:865` *before* `(publish-fact-via-flow! ...)` settles the synchronous reply at `:867-869`.
   - On a single serialized thread, `publish-fact-via-flow!` invokes no user callbacks, so synchronous callers cannot observe the depth-0 pre-settlement window (which is why Codex R6 accepted it under a serialized-caller scope).
   - However, wrapping `publish-fact-via-flow!` inside the `dispatch-depth*` fence (decrementing immediately *after* `publish-fact-via-flow!` and *before* `on-reply`) makes the fence literally hold *"until the outermost synchronous settlement completes"* as documented, while still leaving depth `0` when `:on-reply` runs.
2. `attach-vm-connection` checks `(pos? @(:dispatch-depth* pred))` at `:578` *before* `boot-flow!` and then calls `retire-connection!` (`(compare-and-set! retired?* false true)`) at `:597` without rechecking depth atomically. Direct callers of public `retire-connection!` also bypass `dispatch-depth*` completely. Under multi-threaded JVM use, a concurrent handoff can still retire a predecessor mid-dispatch and drop its synchronous reply. Coordinating `{:retired? false :depth 0}` in a single atom closes both the TOCTOU window and direct-retirement bypass.
3. Minor defensive hygiene (`:857-858`): `(swap! dispatch-depth* inc)` is inside `try` rather than immediately before `try`; moving `inc` before `try` guarantees `finally` only decrements an increment that actually occurred.

---

## Checks That Passed (No Issues Found)

1. **Nested `pump!` dispatch-depth counter (R5 P1 fix):**
   - Both `open-connection` (`:662`) and `attach-vm-connection` (`:604`) initialize fresh independent `:dispatch-depth* (atom 0)` counters that override any caller-supplied `:dispatch-depth*` key in `opts`.
   - Nested `pump!` increments `1 -> 2` and unwinds `2 -> 1` in `finally`; outer depth remains `1` until the outer interpreter returns and unwinds `1 -> 0`.
   - Exception and `java.lang.Error` paths (verified with `AssertionError` in Probe 3) unwind cleanly without leaking depth or decrementing below `0`.
2. **Flow surface & lifecycle wiring (`dao.stream.flow.v2.md` §7):**
   - `earth-moon-flow-surface` -> `flow/normalize-live` -> `flow/boot!` -> `flow/step!` -> `flow/close!` uses v1 public primitives cleanly without modifying `flow.cljc`.
   - `::flow/single-writer? true` is declared on `:earth-moon/facts`, `:earth-moon/commands` (`:session`), and `:earth-moon/requests`; `yin.vm` writes only to its private `:vm-requests` ringbuffer (`rebind-vm-requests` rebinds lowered VMs too), making Flow the sole writer to `:earth-moon/requests`.
   - `close-flow!` drains unread facts before settlement, signals writer settlement with canonical identity and tail cursor (A2), releases the egress reader, retries `flow/close!` on `::flow/pending` up to 16 attempts, and keeps `streams-closed?*`/`flow-closed?*` false while pending (§6).
   - `earth_moon_vm.cljc` handles `nil` on `:dao.stream/end` cleanly and `sanitize-and-validate-fact` rejects `nil` (or dropped non-machine-data values) before admission.
3. **R5 regression test quality (`earth_moon_host_test.cljc:1582-1650`):**
   - `r5-nested-dispatch-keeps-ownership-fenced-until-outer-settlement` faithfully reproduces the nested-pump sequence with a real CBOR UCF lift/lower round-trip, checks `@depth-after-nested* == 1`, asserts `:predecessor-busy`, verifies `:pending` is empty and reply `#2` is the last settled reply, and confirms subsequent rendering continues normally. No weakened assertions or vacuous checks were found in the updated tests.
4. **Portability (`.cljc`):**
   - Every reader conditional in `src/cljc/datomworld/demo/earth_moon_host.cljc` orders `:cljd` before `:clj` (verified statically and via Probe 5 with `#{:cljd :clj}`).
   - Zero OS branches in pure code, zero `array-map` calls, and all `volatile!`/`compare-and-set!`/`ex-message` usage matches existing cross-host idioms.
   - Minor note: `resettable-cursor-holder?` (`:153`) uses `(instance? cljs.core/Atom holder)` on CLJS (fine for standard `atom`; `(satisfies? IReset holder)` would also accept Reagent `RAtom` if ever passed). Also, `r2-p1-1-cljd-reader-conditional-precedence` in the test file could expand `jvm-only-syms` to include `clojure.lang.IAtom`, `System/getenv`, and `requiring-resolve`.

---

## Verdict

**SECOND OPINION: ISSUES** (2 × P1, 1 × P2)
