Created-GMT: 2026-12-18 11:52:35 GMT
Created-Local: 2026-12-18 18:52:35 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: resume of codex thread 01a2874c-1309-7d11-baee-158dd55e8077 (-m gpt-6.2-sol)
# Task: Wave D1 review-fix round — close 8 P2 + 1 P3 from the cross-family review pair
Role: Frontend & Graphics Engineer (continuation)
Implementers:
- Status-Event: 2026-12-18 18:35 +07 | Model: gpt-6.2-sol | Status: active | Rationale: cutover tip b6647de6 reviewed NOT READY x2; same-thread fixes
- Model: gpt-6.2-sol | Assigned: 2026-12-18 18:52 +07 | Status: active | Rationale: reviewers' findings are probe-reproduced with proposed fixes; no design judgment needed

## Inputs (Read-first)
1. `collab/dao-postgraphics/1797593393000-reviewer-p2-wave-d1.qwen4-max.findings.md` — P2-1 leak-realized-charge on failed program/surface (no quarantine), P2-2 intra-step read/write hazards accepted, P2-3 duplicate write claims collapsed, P2-4 texture `:dimension` discarded, P2-5 depth/stencil `:clear` w/o value accepted, P2-6 retired readback stubs unbounded, P2-7 close-time epoch fence, P3-1 dedup disposition on refused (contract-text ambiguity — implement the reviewer's reading; note it for the §5.1 doc row)
2. `collab/dao-postgraphics/1797593393000-reviewer-p2-wave-d1.deepseek-v4-pro.findings.md` — P2-1 patch/inline upload into multisampled (4×) textures admitted+dispatched (must refuse at validation like `:put` does); includes the reviewers' probe cases and suggested fixes
3. Contract: `docs/design/dao.nao.wgpu.md` §5.1/§4 (as ratified)
4. Your prior findings (round 1797592661000) — matrix to update

## Work
Worktree `/Users/sto/workspace/datomworld-p2-wave-d1` @ branch tip `b6647de6`. Fix ALL nine findings in the boundary/command validation paths; add a regression test for EACH at the exact probe-level the reviewers demonstrated (their failure scenarios become the test bodies). No wire resurrection, no scope creep, no contract reinterpretation (P3-1: implement reviewer reading + leave doc note in findings).

## Verify + deliver
- Focused lanes re-run all four runtimes (JVM/Node/Dart/pinned-Jolt `45fe5194`), exact counts; plane oracle unchanged (0/255); kondo + transitive audits; attestation greps re-clean.
- Commit (format.md: `fix(nao-wgpu): boundary custody validation per cross-family review`) + push branch. NO master ops.
- Findings → `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797594755000-engineer-p2-wave-d1-fixes.gpt-6.2-sol.findings.md`: standard Completed header; per-finding fix map (finding → test name → lane counts); the §5.1 doc-note item for P3-1; anything genuinely disputable flagged for re-review rather than silently skipped.
- Then resume BOTH reviewers' threads for confirmation (orchestrator does this; you just deliver).

## Fallback
If codex quota-walls again: STOP cleanly (work is committed-in-progress on the branch if you must abort — commit what is green before exiting).
