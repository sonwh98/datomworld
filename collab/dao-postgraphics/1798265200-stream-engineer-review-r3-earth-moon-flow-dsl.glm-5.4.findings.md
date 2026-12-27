Completed-GMT: 2026-12-26 17:00:12 GMT
Completed-Local: 2026-12-27 00:00:12 +07

# Round-3 Stream-Engineer verification: `feat/earth-moon-flow-dsl`

**Verdict: APPROVE-WITH-NOTES.** All six round-2 findings are fixed as claimed, with no weakening of existing tests. Two robustness gaps remain in the handoff path, which only tests use today; both have one-line fixes.

## Basis

- **Blobs reviewed:** `earth_moon_host.cljc` `a3e4d0706`, `earth_moon_vm.cljc` `cf77ec686`, `earth_moon_host_test.cljc` `df8054594`, unchanged throughout.
- **Method:** static reading only; I ran nothing. "Reproduced" lines are quoted from the round-3 architect session's `clojure -M -e` probes on these blobs.
- **JVM:** 74 tests, 4,973 assertions, 0 failures, 0 errors, from that session's run nine minutes after the last edit.
- **CLJS:** the bundle and compiled host, test and VM modules were rebuilt at 23:43:23 with round-3 markers present. The 48 / 639 / 0 result is as you reported; no result log exists in the worktree.
- **CLJD:** no evidence in the worktree for these blobs. By reading there is no host-specific hazard, and the three-argument `ex-info` exists (`cljd/core.cljd:2574`).
- **Native:** the diff under `native/` is empty, and Part B is byte-identical to base.

## Round-2 findings: verified fixed

| Finding | Status | Evidence |
| --- | --- | --- |
| P1 refused request killed the `:session` pipeline | Fixed | `session/request` runs on the current state before `append-ingress!` (`:911`). Test asserts the stage stays `:active` and open then close succeed. |
| P2 retired sender could still write and interpret | Fixed for every entry point | `ensure-not-retired!` guards `publish!`, `pump!`, `exchange!` and `step-flow!`. Test asserts `:connection-retired` and an unchanged facts tail before and after close. |
| P2 failed attach retired the predecessor | Fixed | Boot first, retire after; cleanup closes private handles (`:540-571`). Test asserts the predecessor stays operational. |
| P2 process-global registry | Removed | No `active-facts-owner*` or `:facts-identity` anywhere; all four migration tests pass `:predecessor`. |
| P2 JVM-only fault trigger | Fixed | Trigger is now an unknown `:drag-action`; markers are in the rebuilt CLJS test module. |
| P3 nil payload halted the VM | Fixed | `sanitize-and-validate-fact` rejects nil and anything that sanitizes to nil. |

All 17 pre-existing deftests keep exactly their base assertion counts.

## Notes (non-blocking)

**P2 — The retirement fence is per call, not per dispatch**
`earth_moon_host.cljc:794`, `:801-821`, `:767`
- **Evidence (reproduced, architect probes #5 and #7):** with the handoff triggered from inside the sender's `interpret!` or `:on-reply`, the rest of that `pump!` batch was still dispatched by the now-retired sender (`[:earth-moon/read-asset :moon true]`).
- **Impact:** the only in-loop fence is inside `publish-fact-via-flow!`, after `interpret!`. A later synchronous reply in the same batch is refused, so its side effect ran but the migrated session keeps that request pending. This part is derived, not executed.
- **Fix:** stop the `pump!` loop, or check `retired?` before each `interpret!`, so remaining requests stay on `:earth-moon/requests` for the receiver.

**P2 — `:predecessor` is not validated**
`earth_moon_host.cljc:554-555`, `:397-404`
- **Evidence (reproduced, architect probe #5):** passing an already-retired predecessor left the live receiver un-retired. The next receiver's close then closed the shared rings under it (`:both-live false false`, `:survivor-write :dao.stream/closed`).
- **Impact:** omitting `:predecessor` on a shared-rings attach has the same dual-owner result, and the docstring does not say so.
- **Fix:** reject an already-retired `:predecessor` before boot, and state the omitted case in the docstring.

**P3**
- **` :request-cursor` is not validated** (`:541-542`): a foreign cursor fails with `cursor-mismatch` at the first `pump!`, after the predecessor is retired (reproduced, probe #5).
- **Late replies through a retired handle now throw:** in-flight `:pending` requests must be settled through the receiver. This matches base, but `attach-vm-connection`'s docstring should say it.
- **`retire-connection!` has no driver check:** retiring a `:session` host bricks it, and its close then skips its own rings.
- **`open-connection` for `:yin-vm` has no failure cleanup.**
- **Carried over and unclaimed:** the `:earth-moon/vm-boot` control fact on the protocol stream; `signal-settlement!` public with no docstring; attach accepts ringbuffers only; Jolt keeps the legacy driver.

VERDICT: APPROVE-WITH-NOTES
