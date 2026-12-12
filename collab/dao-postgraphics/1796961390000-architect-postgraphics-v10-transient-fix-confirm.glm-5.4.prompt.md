# Confirmation — transient buffers fix round

You are the Architect for the `dao.postgraphics` v10 track (`docs/agents/roles/architect.md`), resuming the session that reviewed the transient-buffers implementation. Your verdict then was APPROVED WITH CONDITIONS, with no blocker and no major. The implementer has answered your review. This round asks you to confirm that answer. It is read-only: change nothing and run no mutating commands.

## Where

This worktree, `/Users/sto/workspace/wt-postgraphics-v10-p5`. Branch `feat/postgraphics-v10-transient-buffers`, HEAD `3932e691`. The whole change is uncommitted: six files, +487/−66. Your review round saw +454/−66, so the fix round is the difference.

## Records

- Your review: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796959281000-architect-postgraphics-v10-transient-buffers-review.glm-5.4.findings.md`. Its full text is in your notes file `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-polymorphic-sundae.md`.
- The implementer's report: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796960992000-graphics-engineer-postgraphics-v10-transient-review-fixes.gpt-6.2-sol.findings.md`.

## What was done, against your conditions and findings

- **Before commit, the doc corrections from findings 1 and 3.** Both done. The geometry follow-up now names all four transform-baked cases in v10 §3.1 and in `dao.postgraphics.wgpu.md`. v10 §3.2.4 now states the two host-model restrictions and recommends extension bit 1.
- **Finding 2, the pending entry that outlived its dropped submission.** `detach-surface` in `wgpu_renderer.cljc` now removes that surface's `:transient-pending` entries. The new test is `v10-transient-secondary-timeout-releases-pending-slot`: on a host with neither capability and a cap of 1, a secondary surface times out, its entry is released with no destroy effects, and the next frame presents.
- **Finding 4, `handle-event` queues effects on routine events.** Its docstring now says the caller must flush `:outbound-pending` after the call. The orchestrator chose to record in the spec that the `demo:postgraphics-mac` driver folds `handle-event` without flushing and so does not retire, and not to change the demo script. The reason: `master`'s `2de17977` edits that script's context handling and reaches this branch by merge.
- **NITs.** The separate tombstone map was skipped because it changes the ledger structure. Done: the argument order of `transient-buffer`, the locals that shadowed `transient-ids`, named constants for the defaults 16 and 4, the `presented-frame-id` assertion in test 8, the §3.2.4 clarifications, and the XR detach clause.

## Verification

The implementer ran: `git diff --check` passed; cljstyle passed; kondo 0 errors and the 4 known warnings; `bb test:sub:clj dao.postgraphics` 14 namespaces, 336 tests, 0 failures; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 400 tests, 0 failures; Jolt 9 namespaces 265 tests, 53,520 assertions, 0 failures. Its Jolt dispatch check stopped at GPU initialization because its sandbox has no Metal adapter.

The orchestrator is rerunning lint, JVM, CLJS, the Jolt dispatch check on Metal and the Jolt suite on the final diff while you review. Those numbers are not in this brief. Nothing is committed unless they are green.

## What I need

1. **Per item**, CONFIRMED or NOT CONFIRMED with file:line: findings 1 to 4 and each NIT, including the skipped one.
2. **Commit scope.** You signed "all six files, and nothing else". The fix round changed four of them. Does that scope still hold?
3. **New defects** in the fix round, if any, as BLOCKER, MAJOR, MINOR or NIT.
4. **Pre-merge conditions as you see them now.** The orchestrator plans, in order: commit; merge `master` into the branch so the demo scripts carry `2de17977`; run `bb demo:postgraphics-mac`; push; run the Dart lane on jupiter. Say if you want something else before the branch merges into `master`.
5. **Verdict** first, in bold: CONFIRMED, so the commit may proceed, or CHANGES REQUESTED.

Keep it under 70 lines.
