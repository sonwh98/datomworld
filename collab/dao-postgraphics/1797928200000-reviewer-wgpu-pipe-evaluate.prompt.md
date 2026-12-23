Created-GMT: 2026-12-23 03:30:00 GMT
Coding-Agent: agy
Session-ID: pending (agy)

# Task: Cross-family review — wgpu migration onto dao.stream.pipe/evaluate (codex author)

Role: Independent Reviewer (Gemini family; author is codex).

## Read-first
- Brief + review history: collab/dao-postgraphics/1797924000000-engineer-wgpu-pipe-evaluate.prompt.md (A6/A8 re-target) + .spec-review.gpt-6.2-sol.findings.md (the pre-dispatch corrections — terminal bare-full, premature-end preservation, bootable topology, commitment rule)
- The delivery: origin/feat/dao-stream-pipe head 3e6c5f8f7 — git diff origin/master...origin/feat/dao-stream-pipe (two-file scope: src/cljc/yang/postgraphics/wgpu.cljc + test/yang/postgraphics/stage_test.cljc; NOTE the branch also carries the merged pipe layer history — review the DIFF)
- The ratified spec: docs/design/dao.stream.flow.v2.md (A1-A9 + §6.1/6.2)
- Prior review corrections (apply verbatim): collab/dao-postgraphics/1797914376161...spec-review.gpt-6.2-sol.findings.md

## Checklist
1. Reducer escape-hatch fidelity (A9): transform is stateful/sealed, control items visible, tagged single-stream records [[:artifact a] [:diagnostic d]]; ALL validation rules + ORDER preserved (wgpu.cljc:225-270 baseline); reasons :membership/:closure/:generation/:complete/:seal-count/:after-seal all tested against the REDUCER directly.
2. Consumer gate (A6/A8): :premature-end is the CONSUMER verdict on :complete-with-no-artifact; provisional->commit gate commits only on :complete + expected record multiset; :partial commits nothing.
3. Runner: pipe/evaluate (the function form) — no manual :status :end interception, no :outbox injection, no :prepared buffering remnants (the hack being retired must be GONE, verify in the diff); A9 mixed plain+reducer pipe tested.
4. No scope creep: exactly two files; catalog.cljc callers unaffected (project/address untouched); v11 not edited (§5.0 listed as follow-up).
5. Tests: the five brief scenarios present and strengthened (not weakened): lossless-output under backpressure with retry, finite-tail faults + premature-end, gap, closure ordering, A9 mix. Test reasons directly against the reducer.

## Deliver
Verdict READY or CHANGES-REQUIRED with severity-ranked findings (P0/P1/P2/P3) to
collab/dao-postgraphics/1797928200000-reviewer-wgpu-pipe-evaluate.gemini-4-neon-high.findings.md
in /Users/sto/workspace/datomworld. READ-ONLY otherwise.
