# Finder confirmation — your dash-offset finding and the last delta of the dao.postgraphics v10 merge-gate fixes

You are the engineer reviewer (codex gpt-6.2-astra) who confirmed its four round-5 findings closed and raised one more MAJOR: a lowered frame supplied directly to Canvas2D, with a valid dash pattern and an infinite dash offset, is blitted and then throws. Round 7 answers it, and closes the class. This brief asks you to confirm that. It is read-only: change nothing, create no files, run no suite and no git command that writes.

## Records

All under `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`:

- Your confirmation with the finding: `1796981770000-reviewer-postgraphics-v10-finder-confirm.gpt-6.2-astra.findings.md`
- Round-7 fixer report: `1796981940000-graphics-engineer-postgraphics-v10-round7.gpt-6.2-sol.findings.md`
- Round-7b fixer report: `1796982444000-graphics-engineer-postgraphics-v10-round7b.gpt-6.2-sol.findings.md`
- Round-7c fixer report: `1796982544000-graphics-engineer-postgraphics-v10-round7c.gpt-6.2-sol.findings.md`
- The cross-family reviewer's approval of rounds 4 to 6, which rated the same gap a NIT: `1796981760000-reviewer-postgraphics-v10-rounds-4-6-confirm.gemini-4-neon-xhigh.findings.md`

## Subject

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`. Run everything from there.
- Branch `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 to 7c are uncommitted on top.
- The delta since the state you last read is the patch `1796982799000-orchestrator-postgraphics-v10-final-delta.diff`: five files, +99/-22. It is also `git diff 70d71de8` in the worktree, where `70d71de8` is a tree object for the state after round 5.
- `native/` and `assets/shaders/simple_mesh.shaderbundle` are byte-identical to `4148cad9`.

## What is in the delta

| Piece | What it does |
|---|---|
| Round 6 | `repo-file` in the Dart test resolves against the working directory again. The orchestrator's Dart lane showed that `Isolate.resolvePackageUriSync` throws under the Dart test runner. Not part of your closure table. |
| The v10 §6 sentence | Reworded by the orchestrator at the Architect's request: the repository enables Flutter GPU only for Android, and a macOS app reaches that path only with `--enable-flutter-gpu`. |
| Round 7 | The property the orchestrator asked for: `submit-software!` performs every refusal before `putImageData`. |
| Round 7b | In check mode `bin/compile-shaders.sh` works under `${TMPDIR:-/tmp}` and writes nothing inside the repository. The cross-family reviewer's NIT. |
| Round 7c | The circle-radius preflight applies lowering's rule, a finite number greater than `0.0`. Round 7 had let a non-finite radius through to `arc`, where the browser throws. That call is older than these rounds. |

## What round 7 did

The orchestrator asked for the whole class, because round 5 and your finding were each one instance of a rejection after the blit. The fixer enumerated these and the preflight now refuses each before any painting:

| Refusal reachable from the painters | Pinned by |
|---|---|
| A non-finite dash offset. The period was already checked in round 5. | `submit-software-refuses-invalid-dash-offset-before-blitting` |
| A draw, a transformed text, or a stencil clip with a matrix that is not 2D-affine. `math/singular-2d-transform?` and `math/matrix4->affine` throw on it. | `submit-software-refuses-projective-overlay-matrices-before-blitting` |
| A direct `:draw/mesh-2d` submission whose kind sits only on the op, which `renderer/frame-supported?` misses. The capability check already refuses non-empty instances and the usual mesh kind. The two refusals that sat inside `paint-2d-draw!` moved into the preflight. | `submit-software-refuses-direct-mesh-2d-before-blitting`, and the capability test, extended |
| An invalid circle radius. | `submit-software-refuses-invalid-circle-radius-before-blitting`: NaN, infinity, zero and negative, for both circle kinds |

Each test asserts the rejection reason and an unchanged canvas call log.

## The Architect's stop rule

A new finding blocks this merge only if it is a regression from rounds 1 to 7, or a P0 or P1 inside v10's scope. Anything older goes to the known-gaps ledger. Classify each new finding you raise against that rule.

## What I need

1. **Your finding, one row:** CLOSED, NOT CLOSED or REGRESSED. Give file:line and the test that pins it. Say whether a frame can still throw after the blit on Canvas2D, and name the case if so.
2. **The other three refusals of the class,** one line each: correctly refused before the blit, or not.
3. **New findings in the delta**, as BLOCKER, MAJOR, MINOR or NIT, with file:line, evidence, correction and the stop-rule classification.
4. **Verdict:** APPROVED or CHANGES REQUESTED for merging this branch with Phases 3–5 into `master`.

## Verification

By the fixer after round 7c: cljstyle passed; clj-kondo 0 errors and no new warning; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 405 tests, 0 failures; headless Chrome 53 tests, 343 assertions, all passed.

By the orchestrator on the final tree: cljstyle passed; clj-kondo 0 errors and the 4 known warnings; `bb test:sub:clj dao.postgraphics` 14 namespaces, 330 tests, 0 failures, 55 seconds; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 405 tests, 0 failures, 150 seconds; the Jolt dispatch check passed on Metal; the Jolt runner 9 namespaces, 259 tests, 52,565 assertions, 0 failures, 0 load failures; `bb test:sub:cljd dao.postgraphics` 17 namespaces, 344 tests, 0 failures, 92 seconds; headless Chrome on the WebGPU and Canvas2D test namespaces 53 tests, 343 assertions, all passed, on the real adapter (vendor apple, architecture metal-3); `CHECK_BUNDLE=1 bin/compile-shaders.sh` exit 0 with the bundle and its stamp unchanged and nothing left behind, and a normal build that reproduced the bundle byte for byte.

`git diff --check` is clean. `git diff --quiet -- native/` against `3746f1b0` and the bundle against `4148cad9` both exit 0.

You do not need to rerun suites. Rely on these, or spot-check what you doubt.

## Output

Your finding's row first, then the three lines for the rest of the class, then new findings by severity with their classification, then the verdict. State plainly anything you could not check. Keep it under 80 lines.
