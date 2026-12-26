# Round-2 verification — P4-R3 remote session fencing

All three Round-1 findings are fixed in the code, and I found no new P0–P2. This was a static review: nothing was built or run. The 31/734 and 115/2,901 counts are the Architect's runs, on this same tree (2,449 / 1,888 lines, written 12:54:08; R9's log records the same line counts).

## Round-1 findings

| Finding | Verified mechanism | Pinned by |
|---|---|---|
| P1 — transport loss with nothing in flight | `terminal-stream-loss-reason` (`remote.cljc:1619-1633`) classifies reader `:end`, `:closed` and non-retryable `:transport-error`. `handle-transport-loss!` (`:1636-1655`) marks in-flight entries uncertain, voids the pending handshake, sets `:transport-disconnected?` and voids a session that is not quarantined. It is reached from events (`:1675-1678`, `:1724-1732`), from both readers' cursor and next (`:1902-1908`, `:1950-1953`, `:2297-2302`, `:2318-2320`) and from both append sites (`:1792-1793`, `:2098-2100`). `request-negotiation!` refuses `:transport-disconnected` until `rebind-channel!` (`:1770-1773`, `:2360`). | `remote_test.cljc:1583-1664`, `:1805-1888` |
| P1 — command queued across reconnect | `:not-negotiated` carries `:command-epoch` (`:1018-1022`), acks match by key presence (`:1683-1711`), and a new-epoch handshake prunes `:in-flight` (`:1840-1845`). | `:1667-1703` |
| P2 — non-u32 explicit epoch | Reservations and resource ops register only when the submitted epoch is the session epoch (`:2115-2135`). The entry is recorded under the raw epoch, so the ack still matches. | `:1706-1736` |

The Architect's R7/R8 fixes also hold: `lose-negotiation` keeps residency and watermarks (`:1599-1616`) until a newer-epoch handshake clears them. That also closes my Round-1 note on same-epoch `:lost` renegotiation.

Probe confirmations are excluded from the ack branch (`:1682`), `negotiate!` returns typed refusals (`:2435-2448`), and `malformed-commands` now asserts empty reservations (`remote_test.cljc:1526-1528`).

## P3 — notes, non-blocking

- **One submission can still be accepted into a dead link.** The link can end inside the drain that delivered a handshake reply or an append (`:1916-1926`, `:2088-2101`). When no append is outstanding the transport emits no event, so the reply is applied or the append answers `:ok`. The next reader operation detects the loss and quarantines that entry.
- **`rebind-channel!` clears the flag without probing** (`:2343-2365`). This is sound here because both reflections share one link reader, but the caller must pass a live channel.
- **A `:not-found` answer to an append carries no `:dao.stream/outcome`.** `drain-events!` ignores it until the next `submit!`.
- **The FIFO head fallback** (`:1704-1711`) is now reachable only for the non-map `invalid-value` ack, which `submit!` never sends, so it can only mis-attribute.
- **Typed results differ for one condition.** `request-negotiation!` reports `:transport-disconnected` as the reason. `admit-compile!` and `submit!` report `:not-negotiated` with it in `:detail`. `poll-negotiation!` reports plain `:blocked` for a handshake voided by loss (`remote_test.cljc:1827-1828`).
- **Coverage gaps:**
  - Pump before renegotiating, so the refusal is matched by `:command-epoch` while the client is still at the old epoch. Both current subtests prune through the handshake first.
  - Close the real inbound channel (`stream/close! (:ba chan)`), not only a reflection.
  - Loss with something in flight refusing `request-negotiation!` before the rebind.
- **Docstrings** for `poll-facts!`, `open-client` and `client-state` do not mention the loss transition.
- **Unchanged from Round 1:** facts are still appended after the state CAS (`:1064-1066`). This is harmless while each command's facts include its own completion.
- **Lanes.** Only the JVM lane has ever been executed, and the CLJD aggregator auto-discovers this test file.

VERDICT: APPROVE-WITH-NOTES
