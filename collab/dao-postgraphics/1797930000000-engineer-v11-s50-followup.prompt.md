Created-GMT: 2026-12-23 04:20:00 GMT
Created-Local: 2026-12-23 11:20:00 +07
Coding-Agent: codex
Session-ID: pending

# Task: v11 §5.0 doc follow-up — document the pipe/evaluate-based wgpu stage architecture

Role: Documentation Engineer

## Context (the code landed first; this is its doc follow-up)
yang.postgraphics.wgpu migrated onto dao.stream.pipe/flow-evaluate — merged 149f0bf21 on
master (reviews: 1797928200000 wgpu CHANGES-REQUIRED→fixes 418015fa1; 1797928300000 macro
CHANGES-REQUIRED→redesign fix; design session minutes 1797925000000). The original brief
(1797914376161) explicitly deferred the v11 §5.0 doc update to this round.

## Work (docs/design/dao.postgraphics.v11.md Section 5.0, lines ~315-331 — MINIMAL, additive)
1. Update §5.0's description of the wgpu stage architecture: the stage compiles under the
   standard settlement layer (dao.stream.flow per docs/design/dao.stream.flow.v2.md) —
   generation compile at :seal/:complete emits tagged [[:artifact a] [:diagnostic d]]
   provisional records; downstream consumers commit only on :complete disposition with the
   expected record multiset (:partial commits nothing); :premature-end is the consumer verdict
   on a clean :complete with no artifact record. Reference the exact interpreter definition
   (dao.stream.flow.v2.md A9: "an interpreter is a curried function…").
2. Note the runner contract one-liner: yang.postgraphics.wgpu/evaluate (input, pipe with
   optional upstream plain-function/reducer stages, collect-or-sink).
3. Do NOT renumber, do NOT touch other sections, do NOT edit §9, keep every existing gate
   and tier verbatim. Aim for <20 changed lines.
4. Also update the §5.0 sentence that still describes the yang.stage :prepared/EOF gate (if
   present in §5.0's lines) to reflect retirement — v10 frozen-baseline text elsewhere stays
   untouched.

## Verify
- git diff shows ONLY §5.0-area changes in dao.postgraphics.v11.md
- No code files touched
- grep "prepared" in v11 shows no stale §5.0 references

## Deliver
Commit on branch feat/v11-s50-followup (worktree /Users/sto/workspace/datomworld-v11-s50,
create it off origin/master); push; findings -> collab/dao-postgraphics/1797930000000-engineer-v11-s50-followup.gpt-6.2-sol.findings.md
(with the diff quoted). NO master ops.
