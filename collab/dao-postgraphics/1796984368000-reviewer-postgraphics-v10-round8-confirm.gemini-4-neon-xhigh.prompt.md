# Engineer confirmation — round 8 of the dao.postgraphics v10 merge-gate fixes

You are the engineer reviewer who approved rounds 4 to 6 and then the last delta, both on the code. After that the finder left two MINORs. Round 8 closes both. This brief asks you to confirm it. The author of round 8 is a new engineer on this branch, glm-5.3-flash, because codex is out of budget. You are cross-family to that author and to the Architect (glm-5.4). It is read-only: change nothing and run no mutating commands.

## Records

All under `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`:

- Your approval of the last delta: `1796982820000-reviewer-postgraphics-v10-final-delta.gemini-4-neon-xhigh.findings.md`
- The finder's confirmation with the two MINORs: `1796982830000-reviewer-postgraphics-v10-final-delta.gpt-6.2-astra.findings.md`
- Round-8 fixer report: `1796983450000-graphics-engineer-postgraphics-v10-round8-b.glm-5.3-flash.findings.md`

## Subject

- Worktree, added to your workspace: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`. Branch `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 to 8 are uncommitted on top.
- The round-8 delta alone is the patch ``1796984008000-orchestrator-postgraphics-v10-round8-fix.diff``: three files, +58/-4. It is also `git diff 35f25cad` in the worktree, where `35f25cad` is a tree object for the state you approved.
- `native/` and `assets/shaders/simple_mesh.shaderbundle` are byte-identical to `4148cad9`.

## The finder's two MINORs and what round 8 did

| The finder's MINOR | What round 8 did | Test |
|---|---|---|
| A regression from round 7b. `bin/compile-shaders.sh` kept a relative working-directory path when `TMPDIR` was relative and the script was started from outside the repository. The check then failed and left the directory behind. | An `abs_dir` helper anchors a relative directory to the caller's working directory. Both modes pass their `mktemp` parent through it, before any `cd`. | No automated test covers the script. The orchestrator ran it: see Verification. |
| Older than these rounds. A `:draw/path` with a segment such as `[:line-to 4]`, supplied directly, threw after the blit. | The preflight in `submit-software!` runs `v/check-path-segments!`, the validator lowering uses, on the segments of every `:draw/path` draw that will be painted. | `submit-software-refuses-malformed-path-segments-before-blitting` |

The fixer also found the same indexed access on a path stencil clip in `apply-clips!` and validated the clip's segments in the preflight. That is pinned by `submit-software-refuses-malformed-path-clip-before-blitting`.

## Two cases the fixer reported and did not fix

The orchestrator checked both against the source. They are older than these rounds, and lowering rejects each, so only a frame supplied directly can reach them:

1. `:stroke-join` or `:stroke-cap` with a value that is not a keyword. `stroke-current-path!` calls `name` on it, and `name` throws in ClojureScript for anything but a string or a named value. Lowering validates both at `lowering.cljc`, around lines 450 to 455.
2. A text draw whose `:path` is not a list of points. `polyline-segments` in `font.cljc` reads it without a check. Lowering validates it at `lowering.cljc`, around lines 582 to 585. The orchestrator has not run this case and does not know whether it throws or paints nothing.

The Architect's stop rule puts both in the ledger. Say if you disagree, and classify them.

## The Architect's stop rule

A new finding blocks this merge only if it is a regression from rounds 1 to 8, or a P0 or P1 inside v10's scope. Anything older goes to the known-gaps ledger. Classify each new finding you raise against that rule.

## What I need

1. **Two rows, one per MINOR of the finder's:** RESOLVED, NOT RESOLVED or REGRESSED, with file:line and the test or check that pins it.
2. **The path-clip addition as one row.**
3. **Whether the new preflight can refuse a frame that lowering produced.** Lowering validates segments with the same function, so the orchestrator expects not. Check that nothing lowering writes into `:segments` breaks the canonical grammar.
4. **New findings in the delta**, as BLOCKER, MAJOR, MINOR or NIT, with file:line, evidence, correction and the stop-rule classification.
5. **Verdict:** APPROVED or CHANGES REQUESTED for merging this branch with Phases 3–5 into `master`, on the code. The Flutter GPU run and the ledger rows are separate gates.

## Verification

By the orchestrator on the tree after round 8: cljstyle passed; clj-kondo 0 errors and the 4 known warnings; `bb test:sub:clj dao.postgraphics` 14 namespaces, 330 tests, 0 failures, 52 seconds; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 407 tests, 0 failures, 143 seconds; the Jolt dispatch check passed on Metal; the Jolt runner 9 namespaces, 259 tests, 52,565 assertions, 0 failures; `bb test:sub:cljd dao.postgraphics` 17 namespaces, 344 tests, 0 failures, 83 seconds; headless Chrome on the WebGPU and Canvas2D test namespaces 55 tests, 349 assertions, all passed, on the real adapter (vendor apple, architecture metal-3). `bin/compile-shaders.sh` in check mode, started from outside the repository: exit 0 with `TMPDIR=.`, with `TMPDIR` unset, and with an absolute `TMPDIR` that ends in a slash, with the bundle and its stamp unchanged each time and no temporary directory left behind. A normal build reproduced the bundle byte for byte.

`git diff --check` is clean. `git diff --quiet -- native/` against `3746f1b0` and the bundle against `4148cad9` both exit 0.

The fixer ran only static checks: `bash -n` and `git diff --check` passed. A headless glm session gates shell writes, so the orchestrator ran everything else.

You do not need to rerun suites. Rely on these, or spot-check what you doubt.

## Output

The two MINOR rows first, then the path-clip row, then your answer on lowered frames, then new findings by severity with their classification, then the verdict. State plainly anything you could not check. Keep it under 80 lines.
