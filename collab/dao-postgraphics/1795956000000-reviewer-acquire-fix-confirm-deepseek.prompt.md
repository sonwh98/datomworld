Created-GMT: 2026-11-29 18:30:00 GMT
Created-Local: 2026-11-30 01:30:00 +07
Coding-Agent: deepseek
Session-ID: 433c8fd9-6c97-4899-848c-abbdbe701f17
# Task: adversarial review — acquire-hang fix (commit dca4f272, worktree /Users/sto/workspace/datomworld-pt-acquire)

Role: Review (adversarial). Author: codex gpt-6.1-sol (independent family).

The slice fixes the owner-verified first-present acquisition hang: the demo showed its
SDL window BEFORE attaching the Metal surface, with no SDL event pump between — wgpu's
Metal drawable timeout is disabled, so the first acquire waited indefinitely (owner saw
a black window, frames=0, avg-present 8950ms). The fix prepares the first frame before
showing the window and pumps SDL events in the gap.

Review the commit (git show dca4f272, on top of 33867e91..12c47c27 lineage — includes the
resize slice). Spec: r4 §4.4 (acquisition outcomes), §7.1 (readiness ordering), §2.2
(SDL3 shell: window creation/pump discipline).

Checklist (cite file:line):
1. Creation ordering after the fix: window shown AFTER first-frame preparation + SDL pump —
   the race window is genuinely closed (no path where attach precedes pump+show).
2. The r4 §4.4 outcome mapping preserved (Occluded -> skip, Timeout -> -12, etc.) — the fix
   doesn't bypass or weaken the skip semantics (the merged skip-cap 10000 stays).
3. No new C symbols; no forbidden-path edits; the first-frame preparation doesn't violate
   Test 2 (pure CLJC, no IO).
4. Run yourself: JVM postgraphics suites in the worktree (bash -lc clojure runs) + confirm
   the committed demo compiles (Jolt compile check). The orchestrator's live run (60 frames,
   18.3ms avg, OVERLAY/READBACK PASS, first-present immediate — owner-confirmed visually)
   is recorded evidence.
5. Any new defects: window-shown-before-ready regressions, double-pump issues, teardown
   ordering (destroy window before context?), first-frame content correctness.

Verdict: APPROVE (commit+merge to master) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
