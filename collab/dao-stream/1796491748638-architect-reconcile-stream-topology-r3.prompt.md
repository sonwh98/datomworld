Created-GMT: 2026-12-05 17:29:08 GMT
Created-Local: 2026-12-06 00:29:08 Asia/Ho_Chi_Minh
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Resolve round 3 DaoStream topology findings

Role: Lead System Architect

Implementers:
- Assignment pending | Intended coding agent: agy | Rationale: Continue the topology v1 specification revision.

Revise [dao.stream.topology.md](/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md). Scope is documentation.
The reviewed draft is untracked in the shared checkout. Its SHA-256 is
`7d633a54de61eb3526b3c8627d59ae60b52779dadeb373ae79639afd7d9af372`. Check for later edits and preserve them. See the
[round 2 brief](1796490309184-architect-reconcile-stream-topology-r2.prompt.md)
for the earlier acceptance cases.

Keep the resolved contracts for independent observers, explicit DAG edges,
composition-owned logical close, inert executable references, bounded append
work, explicit source completion, and conflict-preserving counter merge.
Read the architect role and the DaoStream contract. For commerce and
replication, check the DaoSpace transactor, index checkpoint and coverage,
store recovery, and DHT reporting contracts before describing their guarantees.

## Findings and acceptance cases

1. **High · Ambiguous append and crash recovery (lines 630–660, 943–967).**
   A fence persisted after an ambiguous outcome leaves a crash window.
   Persist intent before attempting an ambiguous-capable write, or restrict
   automatic replay for that edge. Specify what survives restart, including
   the staged payloads, accepted prefix, candidate fold state, and cursor
   commit boundary needed for reconciliation. Distinguish acceptance on an
   outbound surface from delivery at the destination. Walk through A accepted,
   B possibly accepted, and death before B's outcome is persisted. The
   restart must leave B unresolved until evidence or an explicit disposition
   settles it. Show the resulting state and cursors for confirmed presence
   and confirmed absence.
2. **High · Commerce deduplication and confirmation evidence (469–482,
   567–605, 861–880).** Define commit-time deduplication and the authoritative
   durable association from correlation ID to transaction outcome. Current
   transactor envelopes carry t and datoms, and DaoSpace max-t summarizes the
   greatest admitted time. A higher max-t cannot prove that a rejected
   transaction was included. Tie durable receipts to verified evidence for
   the named transaction and specify recovery from the durable state.
   Exercise successful commit with a lost receipt and same-ID retry, plus a
   rejected transaction at t=5 followed by verified coverage at t=6.
3. **High · Watermarks and equal-time ordering (541–554, 977–997).**
   Define whether a watermark excludes future records at its own time and
   what happens if a producer violates that promise. A head is eligible
   only when other ports exclude a future record with an earlier full
   sort key. Test port 0 blocked with watermark 10 and port 1 ready at
   t=10. Compare with both t=10 heads readable. The admitted histories
   must produce the same tie order across arrival schedules.
4. **High · Emission identity and actual payload (611–625).** Define the
   value passed to append and where the receiving consumer reads its ID.
   Define identity separately for an event fold, a tick-grouped projection,
   and a zero-input source. Promise deduplicating replay only where the
   identity is stable across the permitted replays. Test two successive
   source events and replay of the same fold-project input across different
   tick groupings. Distinct effects must never be suppressed by an ID
   collision.
5. **Medium · Normalization and aliases (174–204, 290–300).** The current
   golden IR assigns a single halt policy to a complete port and an evicting
   reconciliation port. Define policy per port or reject mixed-policy fan-in,
   and make the exact surface-to-IR example pass validation. Canonicalize
   attachments by transport-independent logical identity or explicitly
   reject cross-transport aliases before DAG and ownership checks. Exercise
   two descriptors for the same logical stream that would otherwise hide
   a cycle.
6. **Medium · Faulted output settlement (696–709).** Runtime diagnostics
   alone do not convey partiality to a consumer reading ordinary end.
   Declare how affected consumers observe faulted termination, including
   readers arriving after the stream closes. Define the consumer disposition
   and retain the existing guarantee that healthy sibling writers can
   finish.
7. **Medium · DHT replication witness (606–609, 821–823, 882–891).**
   If retained in v1, handle acknowledged results from both published and
   republished, and retain or reconcile outcomes per manifest. A later
   report for a different manifest does not replace a lost receipt. Exercise
   initial publication failure, acknowledged repair, and reader lag.
   Deferring the optional witness is also a valid v1 disposition if the
   example and conformance claims are updated consistently.

## Deliverables

Return the revised design, exact normalized example, consistent commerce
topology, and updated conformance checklist. Give each finding a disposition
with revised line references and identify any unresolved owner decision or
unverified assumption. Begin the report with actual `Completed-GMT` and
`Completed-Local` timestamps.
