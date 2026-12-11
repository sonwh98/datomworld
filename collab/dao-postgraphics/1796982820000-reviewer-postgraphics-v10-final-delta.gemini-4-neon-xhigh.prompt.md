# Engineer confirmation — the last delta of the dao.postgraphics v10 merge-gate fixes

You are the engineer reviewer who approved rounds 4 to 6 on the code and left three NITs. Two of them are closed now, with two more rounds beside them. This brief asks you to confirm that last delta. You are cross-family to the fixer (codex gpt-6.2-sol) and to the Architect (glm-5.4). It is read-only: change nothing and run no mutating commands.

## Records

All under `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`:

- Your rounds 4 to 6 confirmation: `1796981760000-reviewer-postgraphics-v10-rounds-4-6-confirm.gemini-4-neon-xhigh.findings.md`
- The finder's confirmation, which raised the dash-offset gap as a MAJOR: `1796981770000-reviewer-postgraphics-v10-finder-confirm.gpt-6.2-astra.findings.md`
- Round-7 fixer report: `1796981940000-graphics-engineer-postgraphics-v10-round7.gpt-6.2-sol.findings.md`
- Round-7b fixer report: `1796982444000-graphics-engineer-postgraphics-v10-round7b.gpt-6.2-sol.findings.md`
- Round-7c fixer report: `1796982544000-graphics-engineer-postgraphics-v10-round7c.gpt-6.2-sol.findings.md`

## Subject

- Worktree, added to your workspace: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`. Branch `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 to 7c are uncommitted on top.
- The delta since the tree you approved is the patch `1796982799000-orchestrator-postgraphics-v10-final-delta.diff`: five files, +99/-22. It is also `git diff 70d71de8` in the worktree, where `70d71de8` is a tree object the orchestrator wrote for the state after round 5.
- `native/` and `assets/shaders/simple_mesh.shaderbundle` are byte-identical to `4148cad9`.

## What is in the delta

| Piece | What it does | Where it comes from |
|---|---|---|
| Round 6 | `repo-file` in the Dart test resolves against the working directory again. You approved it. Unchanged since. | The orchestrator's Dart lane failed on the package-URI form |
| The v10 §6 sentence | Reworded by the orchestrator. It now says that nothing enables Flutter GPU outside Android, that a macOS app reaches that path only with `--enable-flutter-gpu`, and that without it the default backend paints nothing. | The Architect's request, your third NIT on it |
| Round 7 | `submit-software!` refuses, before `putImageData`: a non-finite dash offset; a draw, a transformed text or a stencil clip whose matrix is not 2D-affine; a direct `:draw/mesh-2d` submission that the capability check misses; and an invalid circle radius. The two refusals inside `paint-2d-draw!` moved out, into the preflight. | Your second NIT, which the finder rated a MAJOR. The orchestrator asked for the whole class. |
| Round 7b | In check mode `bin/compile-shaders.sh` works under `${TMPDIR:-/tmp}`, reports a missing bundle, and writes nothing inside the repository. | Your first NIT |
| Round 7c | The circle-radius preflight applies lowering's rule: a finite number greater than `0.0`, with lowering's message. Lowering has the check inline, so the preflight repeats the condition. | The orchestrator. Round 7 let a non-finite radius through to `arc`, which the browser throws on. |

Your third NIT, the ledger rows, is merge-time work and waits for the owner.

## The Architect's stop rule

A new finding blocks this merge only if it is a regression from rounds 1 to 7, or a P0 or P1 inside v10's scope. Anything older goes to the known-gaps ledger. Classify each new finding you raise against that rule.

## What I need

1. **Three rows, one per NIT of yours:** RESOLVED, NOT RESOLVED or REGRESSED, with file:line and the test that pins it. For the third, say whether the reworded sentence is accurate.
2. **Round 7 as one row**, with the tests that pin each refusal.
3. **New findings in the delta**, as BLOCKER, MAJOR, MINOR or NIT, with file:line, evidence, correction and the stop-rule classification.
4. **Verdict:** APPROVED or CHANGES REQUESTED for merging this branch with Phases 3–5 into `master`, on the code. The Flutter GPU run is a separate gate.

## Verification

By the fixer after round 7c: cljstyle passed; clj-kondo 0 errors and no new warning; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 405 tests, 0 failures; headless Chrome 53 tests, 343 assertions, all passed. `CHECK_BUNDLE=1 bin/compile-shaders.sh` exit 0 with both checksums unchanged, after round 7b.

By the orchestrator on the final tree: cljstyle passed; clj-kondo 0 errors and the 4 known warnings; `bb test:sub:clj dao.postgraphics` 14 namespaces, 330 tests, 0 failures, 55 seconds; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 405 tests, 0 failures, 150 seconds; the Jolt dispatch check passed on Metal; the Jolt runner 9 namespaces, 259 tests, 52,565 assertions, 0 failures, 0 load failures; `bb test:sub:cljd dao.postgraphics` 17 namespaces, 344 tests, 0 failures, 92 seconds; headless Chrome on the WebGPU and Canvas2D test namespaces 53 tests, 343 assertions, all passed, on the real adapter (vendor apple, architecture metal-3); `CHECK_BUNDLE=1 bin/compile-shaders.sh` exit 0 with the bundle and its stamp unchanged and nothing left behind, and a normal build that reproduced the bundle byte for byte.

`git diff --check` is clean. `git diff --quiet -- native/` against `3746f1b0` and the bundle against `4148cad9` both exit 0.

You do not need to rerun suites. Rely on these, or spot-check what you doubt.

## Output

The three NIT rows first, then the round-7 row, then new findings by severity with their classification, then the verdict. State plainly anything you could not check. Keep it under 90 lines.
