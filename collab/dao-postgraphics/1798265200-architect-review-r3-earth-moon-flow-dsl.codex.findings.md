Completed-GMT: 2026-12-26 16:51:33 GMT  
Completed-Local: 2026-12-26 23:51:33 Asia/Ho_Chi_Minh

# Round-3 Lead System Architect Review

**Branch:** `feat/earth-moon-flow-dsl`  
**Baseline:** `f9a2075de`

## Independent verification

| Check | Result |
|---|---|
| Seven JVM test namespaces | PASS |
| Tests | 74 |
| Assertions | 4,973 |
| Failures / errors | 0 / 0 |
| Native `jolt-wgpu` diff | PASS — exit 0 |
| `git diff --check` | PASS |
| CLJD reader precedence | PASS |

The reported JVM results are independently confirmed. CLJS, CLJD compilation, clj-kondo and cljstyle were not independently rerun.

## Round-2 findings

| Finding | Round-3 assessment |
|---|---|
| P1 — Hidden global ownership registry | **Resolved** |
| P1 — Retired sender ingress and dispatch | **Partially resolved** |
| P1 — Failed attachment retires sender | **Partially resolved** |
| P2 — Nil fact conflated with termination | **Resolved** |
| GLM P1 — Refused requests fault interpreter | **Resolved** |
| GLM P2 — Cross-host fault regression trigger | **Resolved by inspection and JVM execution** |

All five original Round-1 architectural corrections remain intact.

## Outstanding findings

### P1 — In-progress pump continues dispatching after retirement

[earth_moon_host.cljc:794–821](src/cljc/datomworld/demo/earth_moon_host.cljc#L794)

`ensure-not-retired!` runs at entry to `pump!`, but retirement can occur during interpretation or reply handling. Subsequent loop iterations continue draining and dispatching requests.

I reproduced this using a UCF handoff inside the open request's `:on-reply` handler.

| Dispatched operation | Sender retired at dispatch |
|---|---|
| `:earth-moon/open` | false |
| `:earth-moon/read-asset :earth` | **true** |
| `:earth-moon/read-asset :moon` | **true** |

The receiver retained pending requests 2 and 3, while its transferred request cursor returned `:dao.stream/blocked`. The retired sender had consumed both requests.

**Correction:** Recheck retirement before each drain and dispatch. Preserve undispatched requests across mid-batch handoff, or explicitly prevent ownership transfer while a dispatch batch is active.

### P1 — Repeated ownership transfer creates multiple live receivers

[earth_moon_host.cljc:397–404](src/cljc/datomworld/demo/earth_moon_host.cljc#L397), [L553–562](src/cljc/datomworld/demo/earth_moon_host.cljc#L553)

`retire-connection!` unconditionally resets the retirement flag. Attachment does not establish exclusive ownership when the supplied predecessor is already retired.

I independently attached two receivers using the same predecessor.

- Both receivers reported `:retired?* false`.
- Both held the shared Boundary 1 streams.
- Closing the second receiver closed the first receiver's facts stream.

This violates the intended single-writer ownership contract.

**Correction:** Commit handoff through an atomic, single-use ownership transition. Reject a previously transferred predecessor and release only the unsuccessful receiver's private resources.

### P2 — Supplied request cursor is accepted without validation

[earth_moon_host.cljc:541–555](src/cljc/datomworld/demo/earth_moon_host.cljc#L541)

A supplied `:request-cursor` bypasses cursor acquisition and validation. Flow boot can succeed even when the cursor belongs to another stream.

I reproduced this by supplying a facts-stream cursor as the request cursor.

| Observation | Result |
|---|---|
| Receiver attachment | Succeeded |
| Predecessor retired | `true` |
| First receiver pump | `:dao.stream/cursor-mismatch` |

**Correction:** Validate the supplied cursor against the receiver's request stream before committing retirement. Reject invalid, mismatched and unrecoverable cursors without advancing them or retiring the sender.

## Architectural assessment

The declarative Flow pipeline is genuine. VM request emission, boot flushing, fault propagation, retryable shutdown, final state draining, admission validation and ordinary post-retirement fencing are all present.

The remaining defects concern ownership transfer and dispatch linearization. They are independently reproducible despite the passing regression suite.

| Severity | Outstanding |
|---|---:|
| P0 | 0 |
| P1 | 2 |
| P2 | 1 |
| P3 | 0 |

The review remained read-only. No files were edited, staged, committed, merged or pushed.

**COMMIT SIGN-OFF: REJECT**