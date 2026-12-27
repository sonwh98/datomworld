Completed-GMT: 2026-12-26 17:15:43 GMT  
Completed-Local: 2026-12-27 00:15:43 Asia/Ho_Chi_Minh

# Round-4 Lead System Architect Review

**Branch:** `feat/earth-moon-flow-dsl`  
**Baseline:** `f9a2075de`

## Independent verification

| Check | Result |
|---|---|
| Seven JVM test namespaces | PASS |
| Tests | 75 |
| Assertions | 4,992 |
| Failures / errors | 0 / 0 |
| clj-kondo | 0 errors, 0 warnings |
| cljstyle check | PASS — exit 0 |
| `git diff --check` | PASS |
| Native `jolt-wgpu` diff | PASS — exit 0 |

All reported verification results are independently confirmed.

## Round-3 findings

| Finding | Round-4 assessment |
|---|---|
| P1 — Mid-batch handoff inside `:on-reply` | **Resolved** |
| P1 — Repeated ownership transfer | **Resolved** |
| P2 — Mismatched request cursor | **Resolved** |

I independently reproduced successful correction of all three original failure scenarios. The sender dispatched request 1, the receiver dispatched requests 2 and 3, duplicate attachment was rejected, and a foreign cursor was rejected without retiring the predecessor.

## Outstanding findings

### P1 — Handoff inside `interpret!` silently discards synchronous replies

[earth_moon_host.cljc:833–849](src/cljc/datomworld/demo/earth_moon_host.cljc#L833)

The request cursor advances before interpretation. If `interpret!` transfers ownership and subsequently returns a synchronous reply, the retirement check at line 840 suppresses that reply.

I independently reproduced this by transferring ownership inside the open interpreter and returning `{:status :ready ...}`.

| Observation | Result |
|---|---|
| Sender dispatched | Open request 1 |
| Receiver phase | `:opening` |
| Receiver pending | `#{1}` |
| Receiver next request | `:dao.stream/blocked` |

The successful physical operation is permanently unsettled. Neither connection processes its reply.

The new regression test covers handoff inside `:on-reply`, where settlement has already occurred. It does not cover handoff inside `interpret!`.

**Correction:** Establish an explicit settlement policy for in-progress interpretation. Either defer ownership transfer until synchronous settlement completes or explicitly transfer the returned reply to the receiver. Add a regression test for this exact scenario.

### P2 — Cursor validation accepts non-resettable cursor holders

[earth_moon_host.cljc:149–158](src/cljc/datomworld/demo/earth_moon_host.cljc#L149), [L562–584](src/cljc/datomworld/demo/earth_moon_host.cljc#L562)

Validation checks the dereferenced cursor value, while the subsequent pump requires a resettable cursor holder.

I supplied a `delay` containing a valid request cursor. Attachment succeeded and retired the predecessor. The receiver's first pump threw `ClassCastException` at `reset!`.

**Correction:** Validate the cursor holder's required mutation capability before accepting ownership, or establish a receiver-owned atom from a validated cursor value while preserving the intended handoff semantics.

## Architectural conclusion

The Flow DSL topology remains sound, and the original Round-3 reproductions now pass. The single-use retirement CAS is a meaningful improvement to ownership transfer.

However, the independently reproduced synchronous-reply loss prevents a zero-regression assessment.

| Severity | Outstanding |
|---|---:|
| P0 | 0 |
| P1 | 1 |
| P2 | 1 |
| P3 | 0 |

Review remained read-only. No files were edited, staged, committed, merged or pushed.

**COMMIT SIGN-OFF: REJECT**