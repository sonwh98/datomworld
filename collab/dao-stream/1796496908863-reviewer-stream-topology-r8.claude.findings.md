Created-GMT: 2026-12-05 18:55:08 GMT
Created-Local: 2026-12-06 01:55:08 +07
Coding-Agent: claude
Session-ID: not-applicable (interactive seat; reviewing outside its own track)
# Round 8 Review Findings: DaoStream Topology DSL Design

Role: Independent Reviewer / Lead System Architect

## Target Reviewed

- **File**: `/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md`
  (working copy in the shared checkout, uncommitted)
- **SHA-256**: `fda41b027c3d154a…` (working copy)
- **Length**: 1,684 lines
- **Baseline**: staged copy `6c61c01f546b1fe3…`, 1,681 lines — the exact text
  this reviewer signed off in round 7
- **Delta**: `git diff` against the index: three hunks, the status line and
  the two residual wording items R1 and R2. Nothing else in the document moved.
- **Stability**: hash identical across two reads 20 seconds apart.

## Verdict

**SIGNED OFF. Both residual items from round 7 are fixed correctly, the
design text is unchanged, and the new status line is accurate under the
repo's own convention.** No findings remain. This document is ready to
leave review.

## Disposition of the round 7 residuals

| # | r7 residual | Disposition | Where | Assessment |
| --- | --- | --- | --- | --- |
| R1 | The lifecycle-guard cited "the teardown invariant in *Close Authority*", a heading that does not exist | **Resolved** | 707–710 | Now cites "the teardown rule under *Close Authority and Faulted Producer Settlement*, where the lifecycle stream outlives the data streams it describes". Verified: that heading exists (line 1088) and the paraphrased rule is the real sentence at 1119–1120. |
| R2 | "Every interpreter with `(> (count :in) 1)` declares `:fan-in-order`" contradicted the forced `:single` rule | **Resolved** | 750–751 | Now "Every interpreter declares `:fan-in-order`; it is forced to `:single` when `(count :in) <= 1`. The multi-input policies are:". Agrees with the validation rule at 426–431 and with OD-2. |

No new finding was introduced by either fix.

## The status line

The status changed from "draft for independent review (v1, round 7)" to
"**agreed design target (v1)**". This is a claim about process rather than
about the text, so it was checked rather than assumed:

- **It is the repo's existing convention, not a new phrase.**
  `dao.stream.md` — the controlling contract this document derives from —
  carries the identical wording at its line 3. Using the same status puts
  the topology in the same class as the contract it builds on.
- **The text supports the claim.** No "round N", "draft", or "revised draft"
  self-reference survives anywhere in the document, so nothing contradicts
  the new status.
- **What this reviewer can and cannot attest.** I can attest that the
  design has passed independent review: rounds 5–8 closed 9, then 6, then 2,
  then 0 findings, with no finding rejected or deferred. I cannot attest to
  the owner's agreement itself: no owner ruling or acceptance note for this
  document is on disk in `collab/dao-stream/` or `orchestrator-logs/`. If
  the owner's agreement was given in conversation, the status line is
  correct and nothing further is needed. If it was not, the status line is
  ahead of the record and should say so until it is.

## Checks performed

- **Full delta read** against the index: three hunks, all accounted for.
- **Both fixes verified in place**, and the things they point at verified
  to exist (heading at 1088; rule at 1119–1120; validation rule at 426–431).
- **Mechanical on the full text.** Both internal anchors resolve; 18 fence
  markers, balanced; no `#dao/stream` reader typos; no stale round or draft
  self-references.
- **Staging state (not a finding).** The index holds the round 7 text, not
  this one. Whoever lands this must `git add` the working copy; a commit
  against the current index would land round 7 with the draft status line.

## Recommended disposition

Stage the working copy and land it. No further review round is needed from
this reviewer. One item for the owner, not a blocker: if the "agreed"
status was meant as a formal acceptance like the Mode 1 and UCF rulings,
a one-line note naming the date would put the record in line with the
status line.
