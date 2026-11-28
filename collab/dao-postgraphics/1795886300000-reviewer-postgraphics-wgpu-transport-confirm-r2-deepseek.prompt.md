Created-GMT: 2026-11-28 17:32:00 GMT
Created-Local: 2026-11-29 00:32:00 +07
Coding-Agent: deepseek
Session-ID: 14146b20-3e53-44c9-9b9d-efe803ce9323
# Task: confirm the transport-swap fix round on docs/design/dao.postgraphics.wgpu.md (r4)

Role: Review (adversarial flavor — fix-confirmation review)

Implementers:
- Model: deepseek-flash | Assigned: 2026-11-29 00:24 +07 | Status: active | Rationale: argon dark until ~12-03, mistral lane removed per owner 2026-11-29, glm involved in r4 restoration — deepseek-flash is the independent family with zero prior track involvement; bounded checklist verification fits its strengths

## Context

`docs/design/dao.postgraphics.wgpu.md` (r4, now 615 lines) is a native cross-platform
Jolt+wgpu terminal design that passed design review (rounds 1-2), a restoration audit, a
native-feasibility fix round (confirmed), and a transport-swap review. The owner requires that
`dao.stream` be an abstraction boundary — swappable between ring-buffer, websocket, and UDP
implementations, with NO component depending on a specific implementation. An adversarial
review found 8 couplings (T1-T8); a fix round applied them, inserting a new
§3.5 "Transport-Swap Contract" (lines 191-223). Your job: verify the fixes.

Read first:
- docs/design/dao.postgraphics.wgpu.md (the 615-line review target — read fully)
- docs/design/dao.stream.md, docs/design/dao.stream.host-boundary.md (the stream contract being
  swapped), docs/design/dao.stream.ws.md and dao.stream.datagram.md as needed
- The findings that specified the fixes: collab/dao-postgraphics/1795885770000-reviewer-postgraphics-wgpu-transport-swap.gemini-4-argon-high.findings.md

Verify each fix (CONFIRMED / NOT CONFIRMED, file:line evidence):
- **T1**: effects-out + GPU-outcomes streams require FIFO-lossless-within-:device-epoch (or
  gap-detecting -> epoch loss -> :dao.terminal/frame-skipped + epoch reset + re-mint from
  retained frozen bytes); exhaustive append! outcome handling (:full/retry? -> retain+retry;
  :closed / non-retryable transport-error -> transport-disconnected state).
- **T2**: :wgpu/poll demoted from per-tick outbound effect to the handler's own driver step
  (renderer drains stream/next only); :wgpu/poll retained only as optional flush/test effect.
- **T3**: resource-readiness contradiction resolved: FIFO ordered effects-out (+ :req/id dedup
  within device-epoch); same-tick pipelining of create->write->submit permitted; failed earlier
  effect -> dependents fail Phase 2 with -2.
- **T4**: payload-size contract (frame ceilings vs single-mip write-texture payloads; chunked
  buffer writes; datagram 1.2 KB limitation stated).
- **T5**: :ack-timeout-ms deadline (measured against :surface/tick :timestamp-ms, not ambient
  clock); transport-disconnect recovery; remote lag = ceil(RTT/tick) with frame-skipped
  coalescing.
- **T6**: terminal/GUI outbound signals share the retain-and-retry queue (never dropped);
  presented-geometry precedes pointer envelopes.
- **T7**: events-in FIFO (or :event/seq / surface-epoch bump per reconfigure); dao.stream.cbor
  binary codec profile mandatory for serialized :wgpu/* effects (transit-json rejects
  bytevectors).
- **T8**: separate reader/writer handle surfaces per directional channel; zero-copy, 1-tick
  turn-around, and the <=2 ms encode budget labeled in-process-ringbuffer-only optimizations.
- **§3.5** (l191-223): fidelity — five-channel obligations, poll demotion, exhaustive
  append!/ack/disconnect rules, codec + size ceilings, in-process-only list.

Also scan for NEW defects the fix round introduced, especially: (a) T2's poll demotion vs §4.2's
:blocking jolt_wgpu_poll entry and the W0a headless gates; (b) T3's pipelining vs the two-phase
validator's -2 dependent-failure path; (c) heading/cross-reference consistency after the §3.5
insertion (the fixer reports §§4-6 byte-identical and record sizes unchanged — verify §5 record
sizes and at least three cross-references).

Do not edit files. Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report the T1-T8 matrix, new-defect scan results, and the final verdict: transport-agnostic
and ready for sign-off, or the remaining corrections.
