Created-GMT: 2026-12-05 18:29:01 GMT
Created-Local: 2026-12-06 01:29:01 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: Reconcile the DaoStream topology review findings in round 6

Role: Lead System Architect

Implementers:
- Model: Gemini | Assignment: pending via agy | Rationale: Resolve the round 5
  independent review's nine findings. Two are blocking.

Revise only the [topology specification](/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md)
in the shared checkout.

The reviewed file is untracked. Its SHA-256 is
`203195e8242b88c8728c5b001ae0a1d1caa1e26956cf10382c8bb9a90d9a03de`
(1,606 lines). Check the current version before editing and preserve
concurrent changes. If the hash differs, stop and report it instead of
editing.

Read the [round 5 review](1796495341991-reviewer-stream-topology-r5.claude.findings.md)
first. It carries the evidence for every finding below, each checked against
the contract, the code, and the cited test. Treat each as a claim to verify,
not as settled fact; if you believe one is wrong, say so with the reason
rather than editing around it.

Read the [architect role](../../docs/agents/roles/architect.md),
[foundations](../../docs/design/datom.world.md), and the DaoStream
[result convention](../../docs/design/dao.stream.md#result-convention),
[close](../../docs/design/dao.stream.md#close), and
[retention and gaps](../../docs/design/dao.stream.md#retention-and-gaps)
contracts.

Keep this revision focused on the nine findings. Do not restructure the
document, rename sections, or alter the round 1–5 contracts beyond what the
findings require.

## 1. Blocking — make the transport-error rows disjoint

The append-result table near line 1011 has a row "Clean transport error:
Effect absent. Resume at the same `k` if retry is declared, otherwise settle
as terminal." Effect absence is conditional.
[`dao.stream.md`](../../docs/design/dao.stream.md) line 604 says a
`transport-error`'s effect "is unknown unless the transport declares that its
failures are clean"; lines 615–617 name the transports that so declare
(ringbuffer, memory-log, ws); line 622 says an unknown-effect
`transport-error` "is never retried automatically." The topology never says
where the declaration is checked, so the row can send an implementer to
resume at `k` on a non-declaring transport and append twice.

Make the two rows disjoint by a declared property of the output's transport.
State where the property is resolved (`validate-ir` cannot see the host
table, so likely `boot!`) and that a transport without the declaration takes
the unknown-effect row: retain the in-flight marker and reconcile. Cite the
contract lines.

**Acceptance case.** A restartable output on a transport that does not
declare clean failure. Item `k` returns `transport-error`. The producer
retains the marker, reconciles, and performs no second append. A twin case
on a declaring transport resumes at `k` exactly once.

## 2. Blocking — the portability table names seams that do not exist

Lines 465–466 give `:stigmergy.ikota/hiccup->html-str` as a "CLJ/CLJS
library" and `:stigmergy.ikota/hiccup->dom` as a "Browser DOM seam only".
Neither exists under `src/`, and there is no `ikota` namespace. The cells
read as facts about code. Mark the row as planned and name the slice that
delivers each seam, or move both to a short "planned seams" list. Keep the
`:component/ref` and `:component/address` contract (509–527) normative: it is
sound and does not depend on the table. Make the commerce example's
`:edge/ikota-html` reference consistent with whatever the table now says.

**Acceptance case.** A reader of the table can tell, without running `boot!`,
that these two seams are not yet available, and which slice supplies them.

## 3. Medium — give reattachment an exit

The port-completion rule's bounded tail verification (666–681) polls in
bounded turns while the owner's close is unfinished. No bound on turns, no
diagnostic, no terminal state. A producer that published its disposition and
then stalled holds every reader in `:reattaching` with no exit. Every other
suspended state in the document names how it ends; this one does not.

Choose one and specify it: a `:max-reattach-attempts` bound that faults the
port with a structured diagnostic, or a suspended state that the lifecycle
stream's own close terminates (the host owns that teardown, line 1067).
Preserve `C` and withhold exhaustion either way. Add the case to
conformance item 9.

**Acceptance case.** Disposition observed, owner close never finishes.
The reader's state is named, its diagnostic is named, and it is not
`:awaiting-settlement` forever.

## 4. Medium — state the DAG exception honestly

Lines 773–778 exempt `dao.star` request/response as living in the
host-composed driver across boundary ticks. OD-1 (1499–1504) declares
`:http/in` and `:http/sse` in the topology. A dao.star interpreter reading
`:http/in` and the boundary writing it therefore close a cycle through the
host that `validate-ir` cannot see. The design choice is sound. The
invariant at lines 58–59 says "strict DAG" without exception.

Amend the invariant and the feedback-cycles section to say that
host-composed interpreters may close cycles across the host boundary, that
this is the one sanctioned exception, and that such boundary streams must not
also be consumed inside the topology in a way that hides a second path.

## 5. Medium — rule on `:logical-t` across restart

Lines 764–769 fault the interpreter on any watermark violation. That default
is right; keep it. But `t` comes from the transactor allocator, and the
commerce composition re-seeds a process-local memory log from HEAD on restart
(1019–1030). A restart mid-merge plausibly produces this fault, and the
document does not say whether that is supported.

Rule whether a `:logical-t` consumer may be `:restartable` or resumed at all.
If yes, specify how watermarks and per-port `last_t` survive. If no, say so
at 764–769 and in the `:replay-policy` default row at line 197, and reject
the combination at validation. Either answer is acceptable; silence is not.

## 6. Medium — the empty first read on a snapshot stream

The `:evicting-delta-with-snapshots` class handles a first read that finds a
`:delta` (549–554). The `:evicting-snapshot` class (545–548) has no rule for
a consumer with `:gap-policy :adopt` whose first read finds a created but
empty stream. Add one sentence (the reviewer expects `:dao.stream/blocked`,
not a gap, with the first arriving snapshot adopted) and the conformance case.

## 7–9. Low

- **7 (80–82, 185).** Say that the topology rejects a `:create` envelope
  carrying `:dao.stream/identity`.
- **8 (1093–1104).** Say the `:lww-slot` order is strict and that entries
  equal on all four levels are the same entry. That is what makes the law
  idempotent.
- **9 (1522).** The IR holds `:aliases #{…}`. State that the EDN round-trip
  is compared with `=` after read, never as printed text.

## Completion

Update the normative rules, the affected walkthroughs and the conformance
checklist together, as round 5 did. Each finding gets a disposition with line
references in the report: fixed, fixed differently (with the reason), or
rejected (with the evidence). Add the new acceptance cases to the checklist
and distinguish specification checks from runtime cases awaiting
implementation.

Return the revised SHA-256 and line count, and the checks performed. Begin
the report with actual `Completed-GMT`, `Completed-Local`, `Coding-Agent` and
`Session-ID` fields. The revised draft goes to an independent reviewer for
the round 5/6 confirmation that has not yet occurred.
