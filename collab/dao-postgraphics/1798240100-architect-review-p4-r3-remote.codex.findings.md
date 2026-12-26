Completed-GMT: 2026-12-25 22:58:37 GMT  
Completed-Local: 2026-12-26 05:58:37 Asia/Ho_Chi_Minh

### P1 — Blocking

- `remote.cljc:818–845,1009–1014` — **Handshake replay bypasses negotiation and quarantine.** Rebinding reads historical replies without matching the pending handshake ID. Reproduced compilation and retry succeeding after channel expiry without reconnect or a fresh handshake. Correlate replies and require a strictly newer epoch to clear quarantine.
- `remote.cljc:843–845,961–969` — **Uncertainty is incorrectly scoped.** Same-epoch renegotiation clears client quarantine. Conversely, replayed epoch-1 `:acceptance-unknown` facts quarantine epoch 2. Reproduced both cases. Scope uncertainty and recovery to authoritative device epochs.
- `remote.cljc:387–436,467–470` — **Negotiated capabilities are unenforced.** Reproduced successful submission of a 256-byte buffer under an advertised 64-byte maximum and configuration of an unnegotiated surface. Validate commands against the negotiated contract before execution.
- `remote.cljc:143–169` — **Physical-ID fencing is bypassable.** Reproduced an epoch-1 physical-ID vector accepted as an epoch-2 logical resource ID. Use distinguishable physical identifiers and reject their reuse across epochs.

### P2 — Architectural defects

- `remote.cljc:432–436` — Function-valued `submit-policy` introduces a raw callback inside a retryable CAS loop, violating explicit causality. Use declarative evidence data.
- `remote.cljc:960–975` — Client ignores `:lost` and silently advances past facts gaps. Reproduced compilation admission for epoch 1 after observing reconnect to epoch 2. Invalidate stale negotiation and reconcile missing evidence.
- `remote_test.cljc:302–360` — Recovery tests omit same-epoch renegotiation, historical reply replay, and delayed uncertainty facts. Add regression coverage for the reproduced failures.

### Verified

JVM suite passed **5 tests, 102 assertions**. Additional read-only probes reproduced the blocking defects. Monotone u32 reconnect fencing, atomic stale-write rejection, existing golden replay parity, Layer 3 isolation, and zero host ABI additions passed review. No files edited.

COMMIT SIGN-OFF: REJECT