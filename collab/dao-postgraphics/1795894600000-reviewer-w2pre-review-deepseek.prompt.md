Created-GMT: 2026-11-28 19:47:00 GMT
Created-Local: 2026-11-29 02:47:00 +07
Coding-Agent: deepseek
Session-ID: 6253e6d2-3116-4842-90c6-142298aacb99
# Task: adversarial review — W2-pre SURF_WINDOW (commit 4619bb5c, worktree /Users/sto/workspace/datomworld-pt-w0a)

Role: Review (adversarial). Author: codex gpt-6.1-sol (independent family).

Review git diff 8a84c489..4619bb5c (single commit on top of your approved part-2 base). Spec:
docs/design/dao.postgraphics.wgpu.md §4.2 attach_surface/resize rows, §4.4 acquisition outcomes
+ epoch semantics, §3.5 epochs, §5.4 surface cfg blob. The author claims: AppKit NSView
retention + surface configuration, acquire/present in submit-frame, resize with depth
recreation, Suboptimal presents-then-reconfigures + surface_reconfigured record, Timeout/Occluded
-12/-13, Lost -9, attach advances :surface-epoch (resize/reconfigure preserves), all headless
gates green (7u+8i tests, corpus 274/274, exports 22), real-window e2e W2-demo-gated.

Checklist (cite file:line):
1. NSView retention correctness (no dangling view pointer across frames; retained per attach,
   released at destroy_context).
2. Surface configuration per §5.4 blob (format/alpha/composite) — resolved format surfaced via
   surface_format, and pipeline cache invalidation on format change per §7.1.
3. Acquire/present mapping: exactly §4.4 (Suboptimal present-then-reconfigure + record;
   Timeout/Occluded no presentation -12/-13; Lost -9 + epoch/reinit path); no silent swallows.
4. Epochs: attach increments :surface-epoch only; resize/reconfigure preserves it (per r4);
   :device-epoch untouched (part-2 decoupling intact).
5. Resize recreates default depth (§4.4) and clamps scissor/targets to new extent.
6. Regression safety: headless paths byte-identical behavior; corpus still 274/274; no ABI
   changes (exports still 22).
7. Run yourself: bb build:jolt-wgpu && bb probe:jolt-wgpu (from the worktree, zsh -ic). Report.
8. Any new defects (esp. retain/release balance, error-path poisoning interactions).

Verdict: APPROVE (merge) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
