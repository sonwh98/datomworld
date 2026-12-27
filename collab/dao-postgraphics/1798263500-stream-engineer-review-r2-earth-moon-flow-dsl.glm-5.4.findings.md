Completed-GMT: 2026-12-26 15:42:43 GMT
Completed-Local: 2026-12-26 22:42:43 +07

# Round-2 Stream-Engineer verification: `feat/earth-moon-flow-dsl`

**Verdict: REJECT.** Every round-1 finding is fixed as specified, but the fix round introduced one regression and left one reproduced single-writer gap. One new ungated test also looks JVM-only.

## Basis

- **Blobs reviewed:** `earth_moon_host.cljc` `3146659e0`, `earth_moon_vm.cljc` `4f887411d`, `earth_moon_host_test.cljc` `ebb587a3d`, unchanged throughout.
- **Method:** static reading only; I ran nothing. "Reproduced" lines are quoted from the round-2 architect session's `clojure -M -e` probes on these blobs (its commands and outputs, not its findings).
- **JVM suite:** 73 tests, 4,944 assertions, 0 failures, 0 errors, from that session's run four minutes after the last edit.
- **CLJS, CLJD and Jolt lanes:** not run on these blobs in this worktree. `target/node-tests.js` predates the round-2 edits.
- **Native:** `git diff f9a2075de -- native/` is empty, and Part B of the host is byte-identical to base.

## Round-1 findings: verified fixed

| Finding | Status | Evidence |
| --- | --- | --- |
| P1-1 silent stage faults | Fixed for facts and VM | Both stage callables record and rethrow; `step-flow!` throws with `:cause`; no exception in session state. |
| P2-1 close-drain state loss | Fixed | Unread facts are stepped before `flow/close!`; test ends at `:phase :failed`. |
| P2-2 sender close replays facts | Fixed for close only | Retired sender's close touches only private handles; VM halts on `:end` instead of spinning. Residual below. |
| P2-3 eviction | Fixed | `:flow-diagnostics` kept on the host; eviction throws. |
| P3-1 and Codex P1 #3 one-shot close | Fixed | Reproduced by probes #8 and #9: first close `pending`, retry `ok`. `:commands` exposed. |
| Codex P1 #1 flow as sole writer | Fixed | VM writes only `:vm-requests`; the stage emits through `::flow/emit`; the boot request is flushed. |
| P3-4 and Codex P2 #2 admission check | Fixed | `sanitize-and-validate-fact`. |
| P2-4 tests | Five added | One has the trigger problem below. |

## New and residual findings

**P1 — A refused request now kills the `:session` pipeline (regression)**
`earth_moon_host.cljc:178-189, 435-447, 467, 916-918`; test `:1631-1644`
- **Evidence:**
  - The `:commands` arm rethrows `session/request`'s "Request outside active session", so flow marks the stage `:faulted` and `stage-error*` keeps the cause.
  - Every later `step-flow!` throws that cause again, so no later `exchange!` works, including `:earth-moon/close`.
  - At base and in round 1 a refusal threw and the connection stayed usable. The session protocol tests refusal then resume (`earth_moon_session_test.cljc:217-248`).
  - The new test pins `:faulted` as the expected outcome.
  - The JVM headless shell reaches this when capture follows a skipped render (`earth_moon_jvm.clj:365-370`, `:399`).
  - Not executed by me; it follows from the code and the test's own `:faulted` assertion.
- **Fix:** `session/request` is pure, so call it on the current state in `exchange!` before `append-ingress!`. A refusal then throws without touching the flow. Change the test to assert the stage stays `:active` and a following valid request succeeds.

**P2 — Retirement leaves the predecessor's writer and reader live (residual of P2-2)**
`earth_moon_host.cljc:416-424, 457-458, 683-688, 780-786, 812-814`
- **Evidence (reproduced, probe #6):**
  - After attach, `(h/pump! a)` on the retired sender interpreted the receiver's open request: `:retired-interpreted [:earth-moon/open]`.
  - After `(h/close-connection! a)`, `(h/publish! a …)` still advanced the receiver's facts tail: `:closed-sender-wrote true`.
- **Impact:**
  - Every handoff leaves two working writers on a stream declared `::flow/single-writer?`.
  - `close-connection!` no longer stops a retired connection's writes.
  - A stale timer or window-close handler on the old handle can tick or stop the migrated session.
- **Attribution:** my round-1 fix list asked for retirement without draining but not for fencing. That omission was mine.
- **Fix:** in `retire-connection!`, fence the facts boundary writer and release the egress reader at once, and make `publish!`, `pump!` and `exchange!` on a retired connection throw. Add tests for both.
- **Standing rule:** the round-2 claim is "P2-2 fixed", so this residual is a P2 in claimed acceptance and blocking under `known-gaps.md:9`.

**P2 — A failed attach still retires the predecessor**
`earth_moon_host.cljc:509-530, 573`
- **Evidence (reproduced, probe #8):** a throwing `attach-vm-connection` left `:retired-after-failure true`.
- **Impact:** the retired clause in `step-flow!` returns stale state with no error, so the source is silently inert after a failed migration.
- **Fix:** retire and register only after `boot-flow!` succeeds, and drop the registry entry when `open-connection` throws after registering.

**P2 — The new fault test's trigger is JVM-only**
`earth_moon_host_test.cljc:1613-1625`
- **Evidence:** `(host/tick! h "bad")` throws on the JVM. In JavaScript, `-` on a string gives `NaN`, and the VM's `-` is the host's `-` (`yin/vm.cljc:431`).
- **Impact:** on CLJS neither driver faults, and the four `thrown?` and `:faulted` assertions should fail in each leg. By reading; not executed.
- **Fix:** use a host-independent trigger, such as an open reply with an unknown `:drag-action` (`earth_moon_input.cljc:271`). Then run the CLJS and CLJD lanes.

**P2 — Process-global owner registry needs an architect ruling**
`earth_moon_host.cljc:132-137, 393-413`
- **Evidence:** `active-facts-owner*` is a namespace-level atom keyed by facts identity. `attach-vm-connection` retires another connection through it implicitly.
- **Impact:** this sits against "Do not introduce hidden global state" and "implicit control flow" in `datom.world.md`, and "No global registry" in `dao.postgraphics.v11.md:291`.
- **Caveat:** I found no functional bug. The explicit `:predecessor` option already covers the documented handoff.

**P3**
- **Nil payload ends the VM** (`earth_moon_vm.cljc:57-62, 820-828`): reproduced, `(h/publish! b nil)` gave `:halted-after-nil true :phase :opening`. Reject nil in `sanitize-and-validate-fact`.
- **Synthetic boot fact** (`earth_moon_host.cljc:590-593`): `:earth-moon/vm-boot` is an undocumented control fact on the protocol stream. Document it or move it to a control stream.
- **No driver check in `retire-connection!`** (`:416-424`): retiring a `:session` host bricks it, and its close then skips its own rings. A retired predecessor whose rings are not shared leaks them.
- **Registration on the raw `facts` handle** (`:517, 573`): it runs before `boot-flow!`'s fallback, so a session-vm without `facts` fails with a protocol error.
- **Carried over and unclaimed:** `signal-settlement!` is public with no docstring; `earth-moon-flow-surface {:driver :yin-vm}` defaults to the `:session` reducer; attach accepts ringbuffers only; Jolt keeps the legacy driver.

## Process notes

- **New public entry points in a fix round:** `retire-connection!`, the `:predecessor` option and `em-vm/sanitize-and-validate-fact`, plus the new wire fact kind. `known-gaps.md:10` says fix rounds may not add public entry points or catalog ids. This needs the orchestrator's disposition.
- **Scope grew to `earth_moon_vm.cljc`:** the Jolt lane shares it, and the nil guard changes VM termination on every host.

VERDICT: REJECT
