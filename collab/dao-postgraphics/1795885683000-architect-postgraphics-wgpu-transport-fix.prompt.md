Created-GMT: 2026-11-28 17:14:43 GMT
Created-Local: 2026-11-29 00:14:43 +07
Coding-Agent: codex
Session-ID: 01a21f2c-2159-7493-9b67-18f5d0986bd7 (resume of your r4 fix session)
# Task: apply transport-swap corrections to docs/design/dao.postgraphics.wgpu.md (r4)

Your r4 fix work was independently reviewed for TRANSPORT-SWAP readiness (gemini-4-argon-high,
resumed conversation). Owner requirement: `dao.stream` is an abstraction boundary (ring-buffer /
websocket / UDP are all valid implementations) and NO component may depend on a specific
implementation. Verdict: feasible with corrections — 4 High (T1-T4), 4 Medium (T5-T8). The
reviewer also supplied a DRAFT §3.5 "Transport-Swap Contract" section. Read the full review at
collab/dao-postgraphics/1795885770000-reviewer-postgraphics-wgpu-transport-swap.gemini-4-argon-high.findings.md,
then apply ALL corrections to docs/design/dao.postgraphics.wgpu.md. You own only that file.

Apply (full evidence in the review):
- **T1 (High)**: §2.2/§3.4 — the ring buffer EVICTS OLDEST and never returns :dao.stream/full
  (pressure surfaces as :dao.stream/gap to the reader); :full comes from ws/remote; datagram
  drops. Effects-out and GPU-outcomes streams are stateful deltas: require no unrecovered
  mid-stream loss within a :device-epoch (ringbuffer capacity > max per-tick effect burst; any
  observed :dao.stream/gap = epoch loss -> abort awaiting-ack as :dao.terminal/frame-skipped,
  reset epoch, re-mint from retained frozen bytes). Handle ALL append! outcomes: retry on :full
  (or any outcome with :dao.stream/retry? true); :closed / non-retryable :transport-error ->
  transport-disconnected state (per T5).
- **T2 (High)**: demote :wgpu/poll from a per-tick outbound effect to the handler's OWN driver
  step (like endpoint-step/port-step! in dao.stream.ws/datagram): the handler calls
  jolt_wgpu_poll(ctx,0,...) when its driver steps and deposits ready facts on its event-writer
  handle; the renderer just drains stream/next. :wgpu/poll stays in §3.2 only as an optional
  explicit flush/test effect (headless tests), never required for event delivery over the wire.
- **T3 (High)**: resolve the §7.1 resource-readiness self-contradiction: require the effects-out
  stream to provide FIFO ordered delivery (or handler-side strict consecutive-:req/id sequencing
  + deduplication within the active :device-epoch); on an ordered effect stream the renderer MAY
  pipeline create-* -> write-* -> submit-frame in one tick without awaiting per-resource :wgpu/ok;
  a failed earlier effect makes dependents deterministically fail Phase 2 with -2.
- **T4 (High)**: document the payload-size contract in §3.2: transports must configure frame
  ceilings above the largest single-mip :wgpu/write-texture payload (or chunk buffer writes via
  :offset); raw unfragmented datagram (~1,200 B ceiling) cannot carry write-texture/submit-frame
  without fragmentation/reliability or content-addressed dao.jing blob resolution.
- **T5 (Medium)**: add :ack-timeout-ms deadline (measured against :surface/tick :timestamp-ms,
  never an ambient clock) after which awaiting-ack retires as :dao.terminal/frame-skipped; define
  effects/events stream disconnection recovery (:closed / :end / :transport-error / :gap -> abort
  in-flight, discard :res/id state, on fresh :wgpu/ready with bumped :device-epoch emit
  :dao.terminal/reset and re-mint); clarify 1-frame lag is the in-process minimum, remote lag is
  ceil(RTT/tick_interval) with coalescing.
- **T6 (Medium)**: terminal/GUI outbound signals share the bounded outbound-pending retain-and-
  retry queue on :dao.stream/full (never dropped); gui-adapter must not flush pointer envelopes
  for frame N ahead of frame N's pending :dao.terminal/presented-geometry.
- **T7 (Medium)**: require FIFO ordering on the events-in stream (or attach a monotonic
  :event/seq / increment :surface-epoch on every :wgpu/surface-reconfigured so same-epoch
  reconfigures are orderable); state that serialized transports carrying :wgpu/* effects MUST use
  the dao.stream.cbor binary codec profile (transit-json rejects host byte arrays).
- **T8 (Medium)**: specify separate reader (IDaoStreamReader) and writer (IDaoStreamWriter)
  handles per directional channel — never assume one handle implements both; explicitly label
  zero-copy passage, 1-tick outcome turn-around, and the W2 <=2 ms encode budget as IN-PROCESS
  ringbuffer optimizations (freezing law guarantees identical semantics over CBOR transports).
- **NEW §3.5**: insert the reviewer's drafted "Transport-Swap Contract (ringbuffer, ws, udp,
  remote)" subsection immediately after §3.4 (verbatim-adapt it from the findings file — it
  already contains the per-channel obligations table content, the poll demotion, the exhaustive
  append!/ack/transport-loss rules, and the codec/frame-size bounds), updating cross-references
  in §2.1-3 (:84-87), §2.2 (:103-106), and §7.1 (:453-458) to point at it.

Constraints: edit ONLY docs/design/dao.postgraphics.wgpu.md; preserve §1-§3.1 except where a
correction above touches it; keep heading numbering consistent (renumber if the new §3.5
requires it, updating cross-references); re-verify all record byte sizes remain unchanged. When
done, emit a completion report listing each correction with its new line number.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
