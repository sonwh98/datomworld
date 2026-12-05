Created-GMT: 2026-12-05 18:49:37 GMT
Created-Local: 2026-12-06 01:49:37 +07
Coding-Agent: claude
Session-ID: not-applicable (interactive seat; reviewing outside its own track)
# Round 7 Review Findings: DaoStream Topology DSL Design

Role: Independent Reviewer / Lead System Architect

## Target Reviewed

- **File**: `/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md`
  (working copy in the shared checkout; the staged copy is still the round 6 text)
- **SHA-256**: `6c61c01f546b1fe3…` (working copy)
- **Length**: 1,681 lines
- **Baseline**: staged copy `17a5cdc64f6023df…`, 1,659 lines — the exact text
  this reviewer reviewed in round 6
- **Prior review**: `1796496067765-reviewer-stream-topology-r6.claude.findings.md`
  (0 blocking, 4 medium, 2 low: N1–N6)
- **Delta**: `git diff` against the index, 56 insertions and 34 deletions.
  Unlike rounds 5 and 6, a line-level diff of exactly what the round changed
  exists this time, and the whole delta falls inside N1–N6.

## Verdict

**All six round 6 findings are resolved and the fixes are correct.
SIGNED OFF.** Two residual wording items remain, both low, neither
blocking, both introduced by the round 7 fixes themselves.

## Disposition of the round 6 findings

| # | r6 finding | r7 disposition | Where | Assessment |
| --- | --- | --- | --- | --- |
| N1 | `:clean-failure?` had no rule for a transport absent from the host table | **Resolved** | 1065–1070, 1612–1616 | Absent, or present without the key (`:dao.stream/journal` named), resolves to `false` — "never an error and never `true`". Conformance twin case extended to cover `journal`. Exactly as asked. |
| N2 | `:max-reattach-attempts` counted two events with no unit or off-by-one rule | **Resolved** | 684–696, 714–718 | Counter starts at `0` on entering `:reattaching`; +1 per `attach!` call; +1 per `:blocked` poll; a successful `attach!` followed by `:blocked` does not reset it; fault when the counter *reaches* the bound; the attach-failure branch tests `<` the bound; `:attempts n` is the counter. Arithmetic traced: with bound 16, at most 16 events occur and the 16th faults. No off-by-one. |
| N3 | lifecycle-close exit underspecified; `:active` reader had no stated response | **Resolved** | 703–712 | Now stated as a guard against the host closing `:lifecycle` early, and it covers **any** port lacking a disposition for `sid` — `:active`, `:blocked`, `:awaiting-settlement`, `:reattaching` — all faulting `:settlement-unreachable`. One wording residue below (R1). |
| N4 | "durable inputs with stable identities" undefined for a stream | **Resolved** | 203, 799–810, 1644–1646 | Stable identity defined by the contract's own test (reattach after restart yields the same `:dao.stream/identity`); `journal` named as providing it, `memory-log` as not; `boot!` rejection stated; a restart case added to conformance item 6, which had none. Verified in code: `journal.cljc:7–11` keeps identity in header frame 0; `memory_log.cljc:73` mints `random-uuid` per creation. |
| N5 | `:single` missing from the validation enum and OD-2 | **Resolved** | 197, 426–431, 1562–1566 | Enumerated in both places; forced to `:single` at `<= 1` inputs; multi-input policies rejected on `<= 1` and `:single` rejected on `> 1`. One stale sentence left behind (R2). |
| N6 | `:max-reattach-attempts` missing from the `validate-ir` bounds list | **Resolved** | 430 | Present in the positive-integer bounds list. |

No round 6 finding was rejected or deferred.

## Residual items (both low, neither blocking)

**R1 | line 707–708 | The N3 fix points at a heading that does not exist by
that name.** The text says the early close "violat[es] the teardown invariant
in *Close Authority*". The section is titled "Close Authority and Faulted
Producer Settlement" (line 1085), and there is no labelled "teardown
invariant" in it — only the sentence at line 1120 ("The host owns
control-stream teardown after the last data reader releases it"). The claim
is right; the pointer is not findable as written. | Either name the section
in full, or cite the sentence: "violating the teardown rule under *Close
Authority and Faulted Producer Settlement* (the lifecycle stream outlives the
data streams it describes)".

**R2 | line 748 | One sentence predates the N5 fix and now contradicts it.**
"Every interpreter with `(> (count :in) 1)` declares `:fan-in-order`" was
true when single-input interpreters had nothing to declare. Since `:single`
is a forced enum value (426–431), every interpreter *has* a
`:fan-in-order`; single-input ones are forced to `:single`. | "Every
interpreter declares `:fan-in-order`; it is forced to `:single` when
`(count :in) <= 1`. The multi-input policies are:" — the list that follows
the sentence is already correct.

## Checks performed

- **Full delta read** with context; every hunk mapped to one of N1–N6.
  Nothing outside the six findings changed.
- **Examples vs the tightened rule.** The golden IR's two-input interpreter
  (`:view/catalog`) carries `:round-robin`; its one-input interpreter
  (`pipe-0-hop-1`) carries `:single`. No example in the document violates
  the new `> 1` / `<= 1` rule.
- **New claims verified against code.** `src/cljc/dao/stream/journal.cljc`
  7–11 (identity in header frame 0) and `memory_log.cljc` 67–74 (`random-uuid`
  per creation; `restore` at 191 is the journal's path to a kept identity).
- **New claims verified against the contract.** The `:clean-failure?` list
  still matches `dao.stream.md:615–617`.
- **Mechanical on the working copy.** Both internal anchors resolve; 18
  fence markers, balanced; no `#dao/stream` reader typos; every r7
  conformance addition present (1612–1616, 1644–1646).
- **Staging state noted, not a finding.** The index still holds the round 6
  text. Whoever lands this must `git add` the working copy; a commit made
  against the current index would land round 6, not round 7.

## Recommended disposition

Apply R1 and R2 (one sentence each) in the same pass that stages the file.
No further independent review is needed for them from this reviewer's side:
both are wording corrections to text this review has already read. After
that, the document is ready to leave "draft for independent review".
