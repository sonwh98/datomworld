Created-GMT: 2026-11-28 18:56:30 GMT
Created-Local: 2026-11-29 02:56:30 +07
Coding-Agent: deepseek
Session-ID: 0e92712f-17b3-4529-a367-299149db925f
# Task: confirm the B1-B3 fix round — P0 slice 1 (worktree /Users/sto/workspace/datomworld-pt-p0)

You issued REQUEST-CHANGES on this slice (B1 blocking ack-drop with reproduction; B2 double
reset; B3 capability-flag lie). The author applied your recommended fixes. Verify in the
working tree (uncommitted; canvas files also changed since — canvas_test fixture migration is
in scope now, canvas.cljs/Flutter deferred):

1. B1: ack accepted in (:awaiting-ack) OR (:outbound-pending AND :append-accepted?); regression
   test present (accepted-no-tick -> ack -> presented-frame-id advances, no skip, dup no-op).
2. B2: exactly ONE :dao.terminal/reset per device loss (ready-path only per §3.5); test asserts it.
3. B3: :supports-render-targets? false + docstring fixed + throw retained as defence.
4. CLJS gpu gate: author ran web.gpu-test 11/41 fresh — re-run or inspect; stale node-tests
   build was rebuilt per its report.
5. Your B4-B9: state which were addressed vs still open (open = fine, they were non-blocking).
6. Re-run: JVM terminal-async + lowering-ordered-segments + terminal-test; confirm the author's
   counts (terminal-async is now 10/73 with the regression test).

Verdict: APPROVE (ready to commit+merge) or remaining blockers. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
