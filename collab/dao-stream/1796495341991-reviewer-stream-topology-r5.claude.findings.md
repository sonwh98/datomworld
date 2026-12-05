Created-GMT: 2026-12-05 18:29:01 GMT
Created-Local: 2026-12-05 18:29:01 +07
Coding-Agent: claude
Session-ID: not-applicable (interactive seat; dao.star Mode 1 track seat, reviewing outside its own track)
# Round 5 Review Findings: DaoStream Topology DSL Design

Role: Independent Reviewer / Lead System Architect

## Target Reviewed

- **File**: `/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md`
  (untracked, in the shared checkout)
- **SHA-256**: `203195e8242b88c8728c5b001ae0a1d1caa1e26956cf10382c8bb9a90d9a03de`
- **Length**: 1,606 lines
- **Prior brief**: `1796494274937-architect-reconcile-stream-topology-readers-r5.prompt.md`
- **Prior approval on record**: `1796493840645-reviewer-stream-topology-r4.gemini.findings.md`
  covers an earlier text (`4edfad5b…`, 1,433 lines). The round 5 reader-contract
  revision has had no independent review.

## Method

Full read of all 1,606 lines. Load-bearing claims checked against
`dao.stream.md` (identity at 276–290 and 314–324; handle-relative close at
644–676; `:dao.stream/retry?` at 114–128; clean failure at 615–617),
`test/dao/stream/ringbuffer_test.cljc` (`close-freezes-attachment`, line 45),
and `src/` for every API and seam the document names. Mechanical checks: both
internal anchors resolve; no `#dao/stream` reader typos; 18 fence markers,
balanced.

## Verdict

**Not ready for sign-off. 2 blocking, 4 medium, 3 low.** No fix has been
applied; the reviewed file is another seat's in-flight work.

## Findings

Format: severity | location | evidence | correction.

### Blocking

**B1 | lines 1011–1017, append-result table | The "Clean transport error" row
lets an unknown effect be retried.** The row reads "Effect absent. Resume at
the same `k` if retry is declared, otherwise settle as terminal." The contract
makes effect absence conditional: `dao.stream.md:604` says of
`transport-error` "Whether the value was appended is unknown unless the
transport declares that its failures are clean", and `dao.stream.md:615–617`
names the only transports that so declare (ringbuffer, memory-log, ws).
`dao.stream.md:622` adds "a `transport-error` whose effect is unknown is never
retried automatically." The topology never says where that declaration is
checked. An implementer can resume at `k` on a non-declaring transport and
append twice. The following row ("Unknown effect: retain the in-flight marker
and reconcile") is correct; the two rows are not disjoint. | Make them
disjoint by a declared property: `validate-ir` or `boot!` resolves whether
the output's transport declares clean failure; only then does the row apply.
Otherwise the outcome takes the unknown-effect row. Cite `dao.stream.md`
615–617. Add a conformance case: a restartable output on a transport without
the declaration, a `transport-error` at item `k`, assert reconciliation and
no second append.

**B2 | lines 465–466; commerce example 1315–1317 | The portability table
states as fact seams that do not exist.** `:stigmergy.ikota/hiccup->html-str`
and `:stigmergy.ikota/hiccup->dom` appear nowhere under `src/`. There is no
`ikota` namespace. `deps.edn` carries only `stigmergy/chp`. The cells "CLJ/CLJS
library" and "Browser DOM seam only" are claims about unwritten code. | Mark
the row as planned and name the slice that delivers each seam, or move both to
a "planned seams" list. Keep the `:component/ref` / `:component/address`
contract (509–527) as normative. An implementer who trusts the table gets
`:dao.stream.topology/unsupported-host-seam` on every host at `boot!`.

### Medium

**M1 | lines 666–681 | Reattachment has no exit.** Bounded tail verification
polls "in bounded turns" while the owner's close is unfinished. Nothing bounds
the number of turns and no diagnostic is emitted. A producer that published
its disposition and then stalled holds every reader in `:reattaching`
indefinitely. Every other suspended state in the document names its exit;
this one does not. Confirmed absent: no attempt bound anywhere in the file. |
Add a stated bound (`:max-reattach-attempts`, or a count reported in the
port diagnostic), and say what the port becomes when it is reached
(`:faulted` with `{:stage :reattach :reason :settlement-unreachable …}`, or a
suspended state that the lifecycle stream's own close terminates — the host
owns that teardown per line 1067). Add it to conformance item 9.

**M2 | lines 773–778 with OD-1 at 1499–1504 | The strict-DAG invariant and
`dao.star` contradict as written.** Cycles are rejected over canonical
logical stream IDs. `dao.star` request/response is exempted as living in the
host-composed driver. But OD-1 declares `:http/in` and `:http/sse` *in* the
topology, so a dao.star interpreter reading `:http/in` and the boundary
writing it close a cycle through the host that `validate-ir` cannot see. The
choice is sound; the text is not honest about it. | State explicitly that
host-composed interpreters may close cycles across the host boundary, that
this is the one sanctioned exception to the invariant at lines 58–59, and
that such streams must not also be consumed inside the topology in a way
that would create a second, invisible path.

**M3 | lines 764–769 | `:logical-t` after restart is unspecified and will
fault.** One late record faults the interpreter. Correct default. But `t`
comes from the transactor allocator, and the commerce composition re-seeds a
process-local memory log from HEAD on restart (lines 1019–1030). A restart
mid-merge plausibly produces exactly this fault. | Say whether a
`:logical-t` consumer may be `:restartable` or resumed at all, and if so how
watermarks and per-port `last_t` survive. If not, say that plainly at 764–769
and in the `:replay-policy` row at line 197.

**M4 | lines 545–548 | `:evicting-snapshot` first read on an empty stream is
unspecified.** The delta class handles the analogous case ("first read after
late cursor minting is a `:delta`"). The snapshot class has no rule for a
consumer with `:gap-policy :adopt` whose first read finds a created-but-empty
stream: block, or treat as gap? Conformance item 7 has no case. | One
sentence: an empty first read is `:dao.stream/blocked`, not a gap; the first
snapshot, whenever it arrives, is adopted. Add the case.

### Low

**L1 | lines 80–82 with 185 | A creation spec carrying
`:dao.stream/identity` is not rejected.** Mode defaults on its presence, and
the envelope is passed straight to `valid-creation-spec?`. | One sentence: the
topology rejects a `:create` envelope that carries `:dao.stream/identity`.

**L2 | lines 1093–1104 | The `:lww-slot` total order's final tie is
implicit.** The fourth level ends in `encoded-compare`; it is not stated that
ties beyond it are impossible (byte-identical components), which is what
makes the law idempotent. `encoded-compare` exists (`cbor.cljc:929`). |
One clause: the order is strict; entries equal on all four levels are the same
entry.

**L3 | conformance item 1, line 1522 | "EDN round-trip" is ambiguous for
sets.** The IR contains `:aliases #{…}`. Set print order is not stable across
hosts. | Say the round-trip is compared with `=` after read, never as printed
text.

## Withdrawn from the reviewer's first pass

A caveat that the Node HTTP listener might not exist was checked and is
wrong: `src/cljs/dao/stream/http/node.cljs` is on master. No finding.

## Verified sound (the reviewer looked for defects here)

- **Round 5 Port-Completion Rule (647–699).** Grounded in the contract and
  the cited test. `close-freezes-attachment` shows an early-closed attachment
  yielding `:before`, then `:end`, while the owner still holds `:after`.
  `dao.stream.md:650–660`: `:end` is handle-relative; attachments freeze;
  "cursors bind to the logical stream, not to a handle, so a kept cursor
  resumes through a newly attached handle." That is the reattach-and-drain
  mechanism. Walkthrough 8 traced: both orderings give `[5 10]` once; every
  failure path keeps `C_B` and withholds `10`.
- **`:logical-t` eligibility (729–763).** The three clauses and the
  `w_p >= t_A` vs `w_p >= t_A − 1` split checked against the full sort key
  `(t, p)`; the asymmetry is right because ties break by ascending port
  index. Schedule-invariance claim at 1395–1399 holds.
- **API names.** `valid-creation-spec?`, `valid-descriptor?`,
  `host-dispatch-create!`, `host-dispatch-attach!` (`stream.cljc` 295, 302,
  369, 383); `descriptor?` and `transport-type :dao.stream/ws` (`ws.cljc`
  62, 21).
- **`:dao.stream/retry?` (114–128).** Contract-real, including the
  forward-compatible unknown-outcome rule the read table's last row mirrors.
- **Read-outcome table (612–622).** Each row agrees with the contract's
  result convention; no successor cursor on failure is stated consistently.
- **Round 4 → 5 scope.** The delta is confined to the reader contract, as the
  r5 brief required.

## Recommended disposition

Fix B1 and B2 (a few sentences each), rule M1–M4, apply L1–L3, then send the
revised draft to an independent reviewer for the round 5/6 confirmation that
has not yet occurred. The document is otherwise in good shape: the reader
contract is the hardest part and it is right.
