# DaoStream & Protocol Engineer Review — P4-R3 Remote Session Fencing (D2)

Reviewed tree: `feat/p4-r3-remote-fencing` @ `cc1771b37`, both scope files untracked (2345 / 1570 lines, mtimes 12:06:52 / 12:07:15 — the tree R6 approved). Static only: nothing was built or run, so every finding below is derived by reading and comes with a trace to replay. `native/` and all tracked files are untouched.

## P1 — Blocking

**1. Transport loss with nothing in flight is not a session loss** — `remote.cljc:1648-1653`, `:1690-1694`, `:1621-1630`, `:2212-2223`, `:1832-1864`
- Loss is recorded only through its effect on `:in-flight` entries. `channel-expired`, `append-unknown` and an events gap all call `mark-all-in-flight-uncertain!`, which changes nothing when the list is empty.
- The facts and replies readers handle only `:ok` and `:gap`. `:dao.stream/end`, `:closed` and non-retryable `:transport-error` fall through: `poll-facts!` returns `[]` as if blocked.
- Result: status stays `:negotiated`, `admit-compile!` answers `:ok`, and `submit!` depends on the channel writer to refuse. Over the ringbuffer channel it answers `:dao.stream/ok` (`stream/remote.cljc:942-947` has no `channel-gone?` guard) for a command that is never delivered.
- dao.postgraphics.wgpu §3.5(3) requires transport-disconnected on reader `:end` and "treat the epoch as lost" at the ack deadline.
- Trace: `step-link! 0`; `negotiate!`; `poll-facts!` (leaves a `next` outstanding); `step-link! 100` → `channel-gone? true`; then `admit-compile!` → `:ok` and `submit!` → `:ok`. The existing test passes only because a submission is in flight at expiry.

**2. A command queued across a device reconnect leaks its `:in-flight` entry** — `remote.cljc:1018-1020`, `:1510-1520`, `:1662-1668`, `:1770-1779`
- Mirrored before the new epoch is negotiated, the command is refused `:not-negotiated`. That refusal names the device's active epoch and carries no `:command-epoch`; only `:stale-epoch` does.
- The client's entry is recorded under the command's epoch, so the ack never matches. No fact path touches `:in-flight`, and a new-epoch handshake resets everything else but not this list.
- The phantom entry counts in `client-in-flight-count` (`:1918-1932`) until the channel is lost. Under `:max-in-flight 1` the session is wedged; otherwise each such reconnect costs one slot.
- Trace: `setup-pair {:max-in-flight 1}`; `negotiate!`; `submit!` (epoch 1); `reconnect!`; `negotiate!` → epoch 2; `pump!`; `(:in-flight @(:state client))` is non-empty and `submit!` (epoch 2) → `:capability-refused`.
- This is the same shape as the R4/R5 P1s, in the reconnect path P4-R3 exists to cover.

## P2

**3. A non-u32 explicit command epoch leaks reservation and residency** — `remote.cljc:1957`, `:2007-2009`, `:2032-2041` against `:1022-1024`
- `submit!` forwards a command whose `:dao.nao.wgpu/epoch` is nil, `0` or not an integer, and records the reservation under the session epoch.
- The device answers `:stale-epoch` with the raw value as `:command-epoch`, so neither the ack nor the fact path matches.
- `:pending-submissions` keeps the entry, and a put leaves a `:pending-resource-ops` entry whose derived residency outlives a later release. This wedges under `:max-in-flight` and gives phantom residency under `:max-resources`.
- Canonical commands always carry a u32 epoch (`command.cljc:394`), so this is malformed input. The documented contract is to forward it, which makes the client's bookkeeping the remaining gap.

## P3

- **Same-epoch `:lost` then renegotiation** — `:1595-1618`, `:1751-1780`. `lose-negotiation` zeroes watermarks and residency, but a `:negotiated` reply for the epoch recorded lost is applied without restoring them. The device still holds `last-request`, so requests are `:stale` or duplicates; an identical duplicate is acked `:ok` with no facts and its reservation is never retired. Needs an externally written `:lost` fact; this layer's own device pairs `:lost` with a newer `:ready`.
- **`negotiate!` collapses loss into `:blocked`** — `:2335-2345`, `:1864`. Dead channel, closed reflection and a reply lost to ring eviction (`:reply-gaps`) are indistinguishable from "not answered yet"; `poll-negotiation!` drops `:dao.stream.remote/reason`.
- **Probe confirmations look like append acks** — `:1654-1677`. A cmds descriptor probe carries `:dao.stream/ok` and no request, so it enters the ack branch and dequeues the in-flight head. Unreachable today because every `submit!` drains first; still worth a guard.
- **Facts are appended after the state CAS** — `:1062-1064`, `:1105-1107`, `:1302-1304`. With two drivers on one table, fact order can differ from execution order. Harmless now, but "atomic stale-epoch rejection" is only tested sequentially.
- **Tests** — `remote_test.cljc:1458-1533`, `:1536-1570`:
  - Add regressions for 1–3.
  - `malformed-commands` should assert `:in-flight`, `:pending-submissions` and `:pending-resource-ops` are empty afterwards.
  - The golden test covers only the six-command accept path; add a refused and a duplicate leg.
- **Lanes** — only the JVM lane has ever run these files (R6: 25 tests / 564 assertions). The CLJD aggregator auto-discovers `remote_test.cljc`, so CLJS, CLJD and Jolt are unverified compiles.

## Verified sound by reading

- **Handshake:** replies are consumed only by pending-handshake id; foreign and historical replies are drained; a reply naming a superseded epoch is discarded; refusal is typed with exact evidence.
- **Negotiation-before-compile:** enforced on both device and client.
- **Epoch authority:** the device owns the epoch; refusal order is fixed; a CAS loss re-reads state.
- **Cross-epoch handles:** tagged physical IDs and handle records are refused in any epoch; prior-epoch logical IDs need fresh re-binding.
- **Quarantine:** scoped to the device epoch, stated in the handshake reply, and retired only by a strictly newer handshake. A facts gap freezes the epoch.
- **Golden agreement:** both legs run the same `mock/execute`.
- **Layer 3:** requires only `dao.host.*`, `dao.jing`, `dao.stream.*` and wgpu siblings, so the closure is clean.

VERDICT: REJECT
