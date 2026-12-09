Created-GMT: 2026-12-05 17:05:09 GMT
Created-Local: 2026-12-06 00:05:09 Asia/Ho_Chi_Minh
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Reconcile the DaoStream topology v1 follow-up review

Role: Lead System Architect

Implementers:
- Assignment pending | Intended coding agent: agy | Rationale: Continue the v1 specification revision.

Revise [dao.stream.topology.md](/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md) as a documentation-only change. The
reviewed draft is untracked in the shared checkout. Its SHA-256 is `fa05a20dec11cc0204b900de2517233e7194065f894900b4a1d8a995aee6786e`.
Check for later edits and preserve them. The [first brief](1796487549151-architect-revise-stream-topology.prompt.md)
records the original requirements. Keep independent reader cursors, explicit
stream edges, composition-owned close, inert executable references, the v1 DAG
boundary, the single atomic transaction record, and LWW tombstone precedence.

Read the architect role, `datom.world.md`, `datom.world.abi.md`, and
`dao.stream.md` alongside the target. For durability, use
`dao.space.transactor.md` and `dao.space.index.as-observer.md` §4.2. For the
WebSocket envelope, use `src/cljc/dao/stream/ws.cljc` (`descriptor?`).

## Findings and acceptance cases

1. **High · Crash recovery and ambiguous writes (lines 482–515, 772–784).**
   Specify separately what resumes in memory, what survives restart over the
   same logical medium, and what happens after a memory-log is recreated.
   State how a checkpoint becomes recoverable and what identifies its source.
   An ambiguous append must stay subject to explicit reconciliation across a
   crash. Where replay is permitted, define deterministic emission IDs in the
   appended payload and how consumers deduplicate. Walk through A accepted,
   B ambiguous, then process death. Show the action on B and when each cursor
   can advance. Include a fresh memory-log identity case.
2. **High · Fan-in and replay (315–333, 426–440, 888–893).**
   Scope replay guarantees to a fixed ordered input sequence or the applicable
   algebraic law. If v1 keeps globally ordered logical-time fan-in, define the
   progress evidence and tie-breaking it needs. Exercise A ready at t=10, B
   blocked and later ready at t=5. Explain which output can be emitted and
   when. Compare replay with different interleavings and tick groupings.
3. **High · Commerce retention (373–398, 624–651).**
   Classify every example edge using a declared retention and recovery contract.
   Requests, commands, and individual receipts cannot recover from an evicted
   value by reading the next one as a snapshot. Specify how each is retained,
   retried, or reconciled. Walk through a slow reader missing a command or
   receipt and state the observable result.
4. **High · Confirmation provenance (468–480, 663–682).**
   Wire the witnesses v1 actually emits. A durable witness must name the
   transaction or verified coverage and be derived after the existing DaoSpace
   durability check. Specify how that witness remains recoverable after gaps
   and restart. Walk through materialization with incomplete durable read-back,
   then successful verification. Explain which receipt can appear at each point.
5. **High · Bounded turns and lifecycle (406–424, 538–546).**
   Bound reads, staged appends, and host-seam work per pass. Define yielding,
   resumption, explicit source completion, and settlement for faulted producers
   and their downstream consumers. Walk through a large staged output alongside
   a ready sibling, a zero-input source that temporarily has no work, and a
   producer fault on a shared output. Show retained state and close authority.
6. **Medium · Deterministic normalization (128–156, 242–276, 84–89).**
   Give a surface example and its exact normalized IR, including named ports,
   retention declarations, stable IDs, and defaulting rules. Define alias
   handling before validating the DAG and close authority. Use a WebSocket
   descriptor that satisfies the transport gate. Explain which checks are pure
   and which require host resolution.
7. **Medium · Conflicting event deltas (573–580).**
   Define a convergent conflict state and projection, or enforce an input
   contract that excludes conflicting event IDs at admission. Exercise the
   same event ID with two different deltas in both arrival orders, as well as
   an identical duplicate.

## Deliverables

- The revised specification and corrected commerce example, with the
  conformance checklist updated to encode the cases above.
- A disposition for each finding with the revised line references and any
  residual owner decision or verification gap. Begin the report with actual
  `Completed-GMT` and `Completed-Local` timestamps.
