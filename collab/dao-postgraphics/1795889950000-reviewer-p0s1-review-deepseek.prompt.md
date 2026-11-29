Created-GMT: 2026-11-28 18:59:00 GMT
Created-Local: 2026-11-29 01:59:00 +07
Coding-Agent: deepseek
Session-ID: 9f8fb56d-3a7a-4ac8-9005-fd07ed8a9909
# Task: adversarial review — P0 slice 1 (ordered pass segments + async terminal accounting)

Role: Review (adversarial flavor)

Implementers:
- Model: deepseek-flash | Assigned: 2026-11-29 01:59 +07 | Status: active | Rationale: independent family (author codex gpt-6.1-sol)

## Working directory
Git worktree /Users/sto/workspace/datomworld-pt-p0 (uncommitted changes on detached f01ca034).
Review the working-tree diff: git diff (staged+unstaged) vs HEAD. Do not edit files.
NOTE: a concurrent canvas-fixture migration round is running in this same worktree on
canvas.cljs/canvas_test.cljs — IGNORE changes to those two files (review them next round).

Spec: docs/design/dao.postgraphics.wgpu.md §2.1-1/2/3 (normative v4 targets, ordered pass
segments with independent color/depth load-store + op-index retention + splits on push/pop/
mid-frame-clear/camera-set, async pending/ack accounting with immediate-ack compat), §3.3
(:event key), §3.5. Changed files: lowering.cljc, terminal.cljc, packing.cljc (clear-color
only), web.cljs, web/gpu.cljs, + new/updated tests.

Checklist:
1. Ordered segments preserve bytecode order and op indices; A->B->resumed-A lowers to exactly
   the §2.1-2 three-segment shape with correct per-attachment load/store.
2. Splits: :target/push, :target/pop, mid-pass :frame/clear (END+BEGIN color-preserving),
   :camera3d/set (depth clear, color load).
3. Normative vocabulary: :target/width/:target/height + keyword :target/id accepted; active-
   target camera/clip resolution; :meta/region clipped against active clip stack (empty
   geometry when fully clipped); resource resolution via realized cache (acquisition external).
4. Async accounting: begin-submission! does NOT advance :presented-frame-id; ack advances
   exactly once matching generation+epoch+req-id; duplicate acks idempotent; drops emit exactly
   one :dao.terminal/frame-skipped; device-lost -> :dao.terminal/reset with new generation;
   immediate-ack path preserves synchronous-terminal behavior.
5. packing.cljc diff is clear-color-only.
6. web.cljs/gpu.cljs reconciliations are mechanical (no logic drift beyond the segment model).
7. Tests are meaningful (not trivially true) and match the gates; no weakened/weakened-assert
   edits in existing tests (git diff on test files: only additive/migrating changes).
8. Run yourself: timeout 120 clojure -M:test -n dao.postgraphics.lowering-ordered-segments-test
   and -n dao.postgraphics.terminal-async-accounting-test (zsh -ic, cd worktree). Report counts.

Report severity | file:line | finding | fix; checklist matrix; verdict APPROVE/REQUEST-CHANGES
(approve may be conditional on the in-flight canvas fixture round passing).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
