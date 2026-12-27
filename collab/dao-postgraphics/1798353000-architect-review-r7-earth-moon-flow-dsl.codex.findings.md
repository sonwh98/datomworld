# Round 7 architecture review of Earth/Moon Flow DSL

Reviewed the three working-tree changes on `feat/earth-moon-flow-dsl` against `f9a2075de`. The original asynchronous reply and partial acquisition reproductions are fixed. Two handoff failures and one admission defect remain.

## P1 — Surface handoff can strand old reads or throw after successful transfer

`src/cljc/datomworld/demo/earth_moon_host.cljc:1053–1066` checks retirement once around the entire supersession loop and pump. Every publication invokes `:on-state`, including each supersession. The case at `test/datomworld/demo/earth_moon_host_test.cljc:1733–1734` disables asset loading.

I opened a window at 800×600, returned nil for both reads, then resized to 640×600. On the selected callback I transferred via CBOR lift/lower with the predecessor and shared request cursor. The receiver synchronously answered new reads with `:missing` and presented one frame on its next tick.

| Handoff during | Sender result | Pending IDs after receiver tick |
|---|---|---|
| Surface fact | Returned normally | 2, 3 |
| First supersession | Threw `:connection-retired` on next publication | 3 |
| Last supersession | Threw `:connection-retired` on pump | None |

Old-epoch replies cannot clear those IDs via `asset-reply!` because it requires the current epoch. Complete the supersessions before exposing a handoff point or explicitly transfer the unfinished work. Guarding the final pump alone leaves stale requests. Test all three positions with outstanding reads and verify each replacement is dispatched once.

## P1 — Retirement can win before an unconditional dispatch increment

`earth_moon_host.cljc:883–907` checks retirement before reading. Line 892 then increments depth even if the state has since become retired. The identity-based retirement CAS is correct. Dispatch admission needs the reciprocal live-state check.

I wrapped only the egress reader with a delegating JVM reader. After the real read returned open request 1, the wrapper waited for a future to finish a real CBOR handoff before returning that same result. This models preemption after the read without changing the cursor or retirement atom. The sender entered its interpreter with `{:retired? true :depth 1}`, advanced the shared cursor and skipped reply publication. Pumping the receiver left it in `:opening` with ID 1 pending. This is the concurrent case raised in P2-1. The observed loss of the opening reply warrants P1.

Atomically claim dispatch only while live, retrying on CAS conflict and exiting without touching the cursor or interpreter if retired. Keep the existing finally block around successful claims through synchronous publication. Add the barrier test and assert that only the receiver handles request 1.

## P2 — Closed owner handles pass the preflight check

`earth_moon_host.cljc:327–342` accepts an oldest cursor. A closed owner still supports draining, so `dao/stream/ringbuffer.cljc:82–95,124,142–144` permits cursor creation while rejecting writes. I closed the facts owner of a ready sender, lifted and lowered the VM, then attached with the shared cursor. Attachment retired the sender and the receiver's first tick failed with `:dao.stream/closed`. A separate closed facts owner substituted for a live sender's facts also passed admission and retired that live sender.

Check for an ended ring at its newest cursor before transfer, without appending a probe event. Cover closed owners separately from released attachments. Reject before retiring the predecessor.

## Verification

- Nested pump passed. Open, Earth and Moon entered at depths 1, 1 and 2. Moon's reply hook got `:predecessor-busy`. Direct retirement after nested return failed at depth 1. Outer settlement left depth 0, ready and empty.
- Async Earth `asset-reply!` transferred from `:on-reply`. Closing the sender first left the receiver able to present a frame with no pending requests.
- Forced the second `rb/attach!` to return not-found. Flow reported `::flow/acquisition-failed`. The unretired predecessor rendered successfully with no pending requests. Non-owner rollback is effective.
- The VM rejects nil before admission and treats end-of-stream as termination. The VM drains its private requests through the Flow output port.
- CLJD reader check passed independently. Reading all three files with `#{:cljd :clj}` selected 20 host tests and no scanned JVM-only symbols. No bare CLJ conditionals remained. The worker reported a successful compile and 63 Dart tests. I did not rebuild Dart or CLJS because those commands write generated files.
- Existing Node bundle passed 69 tests and 828 assertions with zero failures or errors.
- Independent JVM run against the working sources passed all seven namespaces with 78 tests, 5,103 assertions, zero failures and zero errors. The adversarial probes above ran separately in memory.

COMMIT SIGN-OFF: REJECT
