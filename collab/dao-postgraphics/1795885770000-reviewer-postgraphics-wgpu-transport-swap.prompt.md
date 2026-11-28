Created-GMT: 2026-11-28 17:09:30 GMT
Created-Local: 2026-11-29 00:09:30 +07
Coding-Agent: agy
Session-ID: e923ea09-c1a8-4c0b-a0a6-20453712c47e (resume — you confirmed the r4 design; this is a focused follow-up review on the same document)
# Task: transport-swap readiness review of docs/design/dao.postgraphics.wgpu.md

Role: Review (adversarial flavor — focused architecture review)

Implementers:
- Model: gemini-4-argon-high | Assigned: 2026-11-29 00:09 +07 | Status: active | Rationale: same reviewer conversation that confirmed r4 (deep context on the document); reviewer independence holds (codex/glm authored, Gemini reviews)

## Owner requirement (verbatim intent)

`dao.stream` is an abstraction boundary. It can be implemented as a ring-buffer, a websocket, or
a UDP socket. The design must make it easy to swap out different `dao.stream` implementations —
the KEY requirement: **the implementation (renderer, terminal, handler, adapter) must have NO
dependencies on specific `dao.stream` implementations.**

## Task

Re-read `docs/design/dao.postgraphics.wgpu.md` (574 lines) with exactly one lens: **hidden
coupling to a specific `dao.stream` implementation** (presumed default: the in-process bounded
ring buffer). This is a read-only review; do not edit files.

Hunt specifically for:
1. **Back-pressure semantics coupling**: r4's pacing section (`max-in-flight = 1`,
   retain-on-`:dao.stream/full`, retry-until-`:dao.stream/ok`, skip policy) — which parts are
   written against ring-buffer queue semantics (bounded local append returning a status) and
   would be undefined or wrong over a websocket (TCP backpressure) or UDP (lossy, unordered,
   datagram)? Does the terminal/renderer ever need `append!` to be synchronous or to observe
   queue depth?
2. **Ordering & delivery assumptions**: does anything assume FIFO delivery, exactly-once, or
   same-process ordering guarantees that UDP would violate? Does the `:req/id`/epoch correlation
   contract fully absorb reordering and duplication, or does it silently assume it?
3. **Zero-copy assumptions**: places where frozen bytevector identity or zero-copy transfer is
   assumed rather than stated as an in-process-only optimization (e.g. the ≤2 ms encode budget,
   handler-side copies).
4. **Latency/cadence coupling**: tick composition and `awaiting-ack` timeouts that assume
   round-trips happen within a frame or two; what happens over a 40 ms RTT websocket or a
   lossy UDP link — are the delayed/failed paths (frame-skipped, device-epoch reset) actually
   sufficient, and is anything unspecified (ack timeouts? staleness bounds)?
5. **Lifecycle/transport failures**: device-lost and surface-lost handling vs transport-lost
   (websocket close, UDP peer gone) — does the vocabulary distinguish them? Is there a
   reconnect/resume contract for a remote `dao.stream`, or would a transport outage be
   indistinguishable from device loss (and is that acceptable)?
6. **Serialization completeness**: is every effect/event field CBOR-encodable and
   bytevector-carryable (frozen bytes as CBOR bytes)? Any field that only makes sense with
   shared memory (keyword identity? struct sharing? mutation)?
7. **API surface**: does any component call `dao.stream` API beyond append/drain (e.g.
   `slice`, `aclone`, ring-buffer-specific reads)? List the minimal abstract `dao.stream`
   contract (operations + guarantees) that the design actually requires.

## Deliverable

- Findings: severity | file:line | coupling/evidence | recommended correction (doc change, not
  implementation).
- The minimal **Transport Implementer's Contract**: the abstract operations and delivery
  guarantees `dao.stream` must provide for r4 to work unchanged, split into REQUIRED for any
  transport vs IN-PROCESS-ONLY optimizations.
- A recommended new section (or paragraph placements) for the r4 document stating that contract,
  so a websocket/UDP implementer knows their obligations without reading the ring buffer's code.
- Verdict: is r4 transport-agnostic as specified, or does it need corrections before sign-off?

Do not edit files. Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
