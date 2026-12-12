# Fix round 7 — Canvas2D must refuse before it changes the canvas

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) who did rounds 1 to 6 on this branch. The finder confirmed all four round-5 items closed and raised one more MAJOR of the same kind. It is a regression from these rounds, so it blocks the merge. This round closes the whole class, not just the one example. Keep it small.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 to 6 are uncommitted on top, plus one doc sentence by the orchestrator. Touch only `src/cljs/dao/postgraphics/web/canvas.cljs` and `test/dao/postgraphics/web/canvas_test.cljs`.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- Do not change `native/`, the shader sources, `assets/shaders/`, `bin/compile-shaders.sh`, or anything under `src/` except `web/canvas.cljs`.
- Do not change validation itself. `check-dash-pattern!`, `dash-phase` and `matrix4->affine` keep rejecting what they reject today. This round moves the refusal earlier on Canvas2D.
- Do not move the `:stencil-clip-post` check in `frame-supported?`.
- Do not run the Dart lane or any Flutter or Chrome command that opens a window. The orchestrator runs Dart.

## The finding

`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796981770000-reviewer-postgraphics-v10-finder-confirm.gpt-6.2-astra.findings.md`, section "New finding".

The preflight in `submit-software!` (`src/cljs/dao/postgraphics/web/canvas.cljs`, around line 418) validates `:stroke-dash` only. A lowered frame supplied directly, with a dashed stroke carrying `:stroke-dash [1 2]` and `:stroke-dash-offset ##Inf`, passes it. The canvas is blitted at `putImageData`. The stroke then calls `dash-phase` (around line 230), which rejects the non-finite offset. That throws after the canvas changed and before the painter restores its context. Normal lowering rejects this input first, at `lowering.cljc:461`. At `3932e691` the painter assigned the offset and did not throw.

## The class, as the orchestrator reads it

These are the rejections reachable from the painters after the blit. Check each against the source and add any the orchestrator missed.

1. `path/dash-phase`: a non-finite `:stroke-dash-offset`. The period is preflighted since round 5.
2. `math/matrix4->affine` in `apply-clips!` (around line 162): a stencil clip whose `:model-m` is not 2D-affine.
3. `math/singular-2d-transform?` at the top of `paint-2d-draw!`, `paint-text!` and in `apply-clips!`. It calls `matrix4->affine`, which rejects a matrix that is not 2D-affine. So a draw or a clip with a projective model matrix throws mid-paint. Before round 4 nothing in the painter validated that matrix.
4. `unsupported!` inside `paint-2d-draw!` for a non-empty `:instances` and for `:draw/mesh-2d`. Say whether `renderer/frame-supported?` already refuses both for Canvas2D's capabilities before the blit. If it does not, preflight them.

## Required

One property: **`submit-software!` performs every refusal before `putImageData`.** Nothing reachable from `paint-2d-draw!`, `paint-text!`, `stroke-current-path!` or `apply-clips!` may throw a validation rejection or an unsupported error after that point.

How you structure the preflight is your choice. Extend the existing loop in `submit-software!` if that reads best. Reuse the existing validators instead of writing new ones.

## Tests

Add to the existing direct-submission style in `test/dao/postgraphics/web/canvas_test.cljs`. Each case asserts a rejection with its reason and that the canvas call log is unchanged, as `submit-software-refuses-overflowing-dash-period-before-blitting` does:

1. A valid pattern with an infinite dash offset.
2. A 2D draw whose `:model-m` is not 2D-affine.
3. A stencil clip whose matrix is not 2D-affine, on a draw that would be visible.
4. One case for anything you add to the list under "The class".

Name the tests in the report.

## Verification

Run all of these from the worktree and report real output. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `git diff --quiet -- native/; echo $?` — must print `0`.
3. `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` — must print `0`.
4. `git status --short`. Only `web/canvas.cljs` and `web/canvas_test.cljs` may differ from their state before this round, beyond the files of rounds 3 to 6.
5. `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`
6. `clj -M:kondo --lint src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`. The baseline is 0 errors and 4 warnings.
7. `bb test:sub:clj dao.postgraphics`. The baseline is 14 namespaces, 330 tests, 0 failures.
8. `bb test:sub:cljs dao.postgraphics`. The baseline is 17 namespaces, 401 tests, 0 failures.
9. Headless Chrome on the two browser test namespaces, as in round 5. The baseline is 49 tests, 304 assertions, all passed.

## Report

Give the list of rejections you found reachable from the painters and what now refuses each before the blit. Answer item 4 of the list. Name the tests you added. Give the verification table with actual results and the output of steps 2 and 3. End with the files you changed in this round.
