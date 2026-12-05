Created-GMT: 2026-12-05 18:41:07 GMT
Created-Local: 2026-12-06 01:41:07 +07
Coding-Agent: claude
Session-ID: not-applicable (interactive seat; dao.star Mode 1 track seat, reviewing outside its own track)
# Round 6 Review Findings: DaoStream Topology DSL Design

Role: Independent Reviewer / Lead System Architect

## Target Reviewed

- **File**: `/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md`
  (staged in the shared checkout, not yet committed)
- **SHA-256**: `17a5cdc64f6023df8fb252870b09b05b4fe684d2cf1fae68294e16fc32e44d30`
- **Length**: 1,659 lines
- **Prior brief**: `1796495341991-architect-reconcile-stream-topology-r6.prompt.md`
- **Prior review**: `1796495341991-reviewer-stream-topology-r5.claude.findings.md`
  (2 blocking, 4 medium, 3 low)

## Provenance note

No r6 architect report or disposition table exists in `collab/dao-stream/`:
only the r6 brief, then this review. The dispositions below were therefore
derived by this reviewer from the text itself, not read from the fixer's
report. The r5 text the brief was pinned to (`203195e8…`, 1,606 lines) was
untracked and no copy survives, so there is no line-level diff to lean on.

## Method

Full read of all 1,659 lines. Each of the nine r5 findings located by subject
matter and checked for whether the fix is complete and whether it introduced
a new defect. New claims in the fixes checked against `dao.stream.md`
(604, 615–617, 622), `src/cljc/dao/stream/memory_log.cljc` (identity at 73;
`restore` at 5–6), `src/cljc/dao/stream/journal.cljc` (header identity),
`src/cljc/dao/stream/ws.cljc` (`transport-error` sites), and every
`transport-type` definition under `src/`. Mechanical checks: both internal
anchors resolve; no `#dao/stream` reader typos; 18 fence markers, balanced.

## Verdict

**Both blocking findings are resolved and the fixes are correct. Not yet
sign-off: 0 blocking, 4 medium, 2 low remain, three of which are defects the
r6 fixes themselves introduced.** All are small.

## Disposition of the round 5 findings

| # | r5 finding | r6 disposition | Where | Assessment |
| --- | --- | --- | --- | --- |
| B1 | transport-error rows overlap | **Resolved** | 1045–1053, 1595–1598 | Correct. Rows made disjoint by `:clean-failure?` resolved at `boot!`; contract lines cited; twin conformance cases added. The `ws` claim is contract-backed (`dao.stream.md:615–617` names `ws`), not an over-reach. One new medium below (N1). |
| B2 | portability table names nonexistent seams | **Resolved** | 471–472, 1353 | Correct. Rows marked Planned, slice `ikota-view-seams` named, `boot!` behavior stated, commerce example annotated. |
| M1 | reattachment has no exit | **Resolved** | 202, 683–687, 695–701, 1649–1652 | Correct in substance: a bound and a second exit. Two new items below (N2, N3). |
| M2 | DAG invariant vs `dao.star` | **Resolved** | 58–63, 801–808 | Correct. Invariant retitled, exception stated in both places, second-path prohibition kept. |
| M3 | `:logical-t` across restart | **Resolved by ruling** | 203, 788–797 | A ruling was given (restartable only over durable, stable-identity inputs; process-local re-initializes from origin). Consistent with `memory_log.cljc:73` and with walkthrough 1's "boot rejects this restartable binding" for a memory log. The rule's term is undefined; see N4. |
| M4 | empty first read on a snapshot stream | **Resolved** | 554–556, 1632–1634 | Correct. `:blocked`, not `:gap`; first snapshot adopted; case added. |
| L1 | `:create` envelope with identity | **Resolved** | 86–87, 190, 1564 | Correct, with a validation case. |
| L2 | `:lww-slot` strictness implicit | **Resolved** | 1139–1140 | Correct. |
| L3 | EDN round-trip ambiguous for sets | **Resolved** | 1561–1564 | Correct. Structural `=` after read. |

No r5 finding was rejected or deferred.

## New findings

Format: severity | location | evidence | correction.

### Medium

**N1 | lines 1049–1053 | `:clean-failure?` is new vocabulary with no owner and
no default rule for unknown transports.** The term appears nowhere outside
this document (checked `docs/design/` and `src/`). That is acceptable, since
the host transport table is the topology's to define, and the contract lines
are cited. But the text says "default `false`" without saying what happens
when a transport is **absent** from the table, and `src/` already holds more
transport types than the three named (`journal`, `udp`, `datagram`, `http`).
A transport table that simply omits `:dao.stream/journal` must yield
`false`, not an error and not `true`. | One sentence: a transport absent
from the host table, or present without the key, resolves `:clean-failure?`
to `false`. Add `journal` to the conformance twin case so the rule is
exercised on a durable transport.

**N2 | lines 683–707 | One counter, two different units, and an off-by-one
ambiguity.** `:max-reattach-attempts` (default 16) counts "retryable
`attach!` failures and `:dao.stream/blocked` polls awaiting owner close".
These are different events with different costs, and the text gives no rule
for which starts the count, whether the first `attach!` counts, or whether
`attempts` in the diagnostic is the number of failures or of tries. Line 685
increments on a `:blocked` poll; lines 704–705 test "attempts remain below"
the bound on an `attach!` failure. An implementer will choose, and two hosts
will disagree. | Define the unit: one increment per `attach!` call or per
`:blocked` poll, whichever occurs, starting at zero on entering
`:reattaching`; fault when the counter reaches the bound; `:attempts n` in
the diagnostic is that counter. State whether a successful `attach!`
followed by a drain that is still `:blocked` resets anything (it should
not).

**N3 | lines 695–701 with 1099–1103 | The lifecycle-close exit is sound but
its trigger is underspecified, and a healthy reader has no stated response
to it.** The fix says a port faults `:settlement-unreachable` "if the
`:lifecycle` stream itself closes while the port is still
`:awaiting-settlement` or `:reattaching`". That is the right exit. But the
lifecycle stream "outlives the data streams it describes" and the host
tears it down only "after the last data reader releases it" (1099–1103).
So under the stated lifecycle it should never close while a reader is
waiting; the exit exists for the case where the host violates that. The
document should say so, and say what a port in `:active` or `:blocked` does
when the lifecycle stream closes: it can never again obtain a disposition,
so it should fault on the same terms rather than block forever. | One
sentence on each: the exit is a guard against the host closing the
lifecycle stream early; any port reading a stream without a disposition
faults `:settlement-unreachable` when the lifecycle stream closes, whatever
its state.

**N4 | lines 203 and 788–797 | The M3 ruling rests on "durable inputs with
stable identities", and neither term is defined for a stream.** The
document defines durability requirements for a *publication* (948–956) but
never says which transports give a stream a stable identity. The code gives
the answer: `memory_log.cljc:73` mints `random-uuid` per creation, so a
recreated memory log has a new identity; `journal.cljc` keeps its identity
in header frame 0 and replays it, so a journal has a stable one. Today a
reader cannot tell from the spec that `:dao.stream/journal` qualifies and
`:dao.stream/memory-log` does not. | Define it by the contract's own test:
a stream has a stable identity when reattaching after restart yields the
same `:dao.stream/identity`, which `journal` provides and `memory-log` does
not. Name both. Add the validation rejection (a `:logical-t`
`:restartable` interpreter over a `memory-log` input fails at `boot!`) to
conformance item 6, which currently has no restart case at all.

### Low

**N5 | line 197, 385 vs 426–427 and 1545 | `:single` is a legal
`:fan-in-order` value that the validation enum omits.** The default table
and the golden IR both use `:single`. The `validate-ir` bounds list says
only "Required `:fan-in-order`", and OD-2 enumerates three values without
it. Pre-existing (not introduced by r6), but the golden IR now makes it
visible. | Add `:single` to the enumerated values and say it is the forced
value when `(count :in) <= 1` (an explicit `:round-robin` on one input is
rejected or normalized; pick one).

**N6 | lines 202 and 426–427 | `:max-reattach-attempts` is a new bound that
the validation list does not name.** The default table defines it and
conformance item 9 exercises it, but `validate-ir`'s positive-integer
bounds list is unchanged. | Add it to the list at 426–427.

## Verified sound

- **`:clean-failure?` values match the contract.** `dao.stream.md:615–617`
  names ringbuffer, memory-log and ws. The topology's list is identical and
  cites the lines. The `ws` entry is right despite being a remote transport:
  the contract calls it in-memory and declares its failure clean.
- **The two transport-error rows are disjoint.** Traced: row 1045 requires
  `:clean-failure? true`; row 1047 covers its negation "or any other
  unknown effect". No outcome has two applicable rows.
- **M3 ruling is consistent with the code and with walkthrough 1.** A
  recreated memory log has a fresh identity (`memory_log.cljc:73`), so
  discarding old cursors and watermarks and re-initializing from origin is
  the only correct behavior; and walkthrough 1 already rejects a
  restartable binding whose destination is a memory log (1383).
- **Mechanical.** Both anchors resolve; 18 fences; no reader typos; every
  r6 conformance addition is present (1595–1598, 1632–1634, 1649–1652,
  1561–1564).

## Recommended disposition

N1–N4 are one to three sentences each and N5–N6 one clause each; all six
fit in a short round 7 with no restructuring. After they land, the document
is ready for sign-off from this reviewer's side: the reader contract and the
publication protocol, which are the hard parts, are now both correct.
