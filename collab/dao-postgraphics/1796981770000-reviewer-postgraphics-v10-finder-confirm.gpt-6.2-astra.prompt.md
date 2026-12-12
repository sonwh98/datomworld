# Finder confirmation — your four findings on the dao.postgraphics v10 merge-gate fixes

You are the engineer reviewer (codex gpt-6.2-astra) who reviewed the whole merge-gate fix to confirm its six original MAJORs, marked all six CLOSED, and returned CHANGES REQUESTED with three new MAJORs and one MINOR. Round 5 answers your four. This brief asks you to confirm it. It is read-only: change nothing, create no files, run no suite and no git command that writes.

## Records

All under `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`:

- Your closure pass: `1796980200000-reviewer-postgraphics-v10-finder-closure.gpt-6.2-astra.findings.md`
- Round-5 fixer report: `1796980572000-graphics-engineer-postgraphics-v10-round5.gpt-6.2-sol.findings.md`
- The Architect's ruling: `1796980611000-architect-postgraphics-v10-flutter-gpu-and-round5-rulings.glm-5.4.findings.md`. It confirms that all four belong in this gate and that none goes to the ledger.

## Subject

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`. Run everything from there.
- Branch `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 to 6 are uncommitted on top, plus one doc sentence by the orchestrator.
- The round-5 delta alone is the patch `1796981075000-orchestrator-postgraphics-v10-round5-fix.diff`: six files, +76/-17.
- A later, smaller delta is `1796981610000-orchestrator-postgraphics-v10-round6-fix.diff`: two files, +8/-7. It is not yours to confirm. The orchestrator's Dart lane failed two Flutter shader tests in `repo-file`, a helper round 3 added, because `Isolate.resolvePackageUriSync` throws under the Dart test runner. Round 6 restores resolution against the process working directory. The other file of that delta is one sentence the orchestrator added to v10 §6 at the Architect's request: the repository enables Flutter GPU only for Android. Read both if you want; keep them out of your closure table.
- `native/` and `assets/shaders/simple_mesh.shaderbundle` are byte-identical to `4148cad9`.

## What round 5 did

| Yours | What the fixer did | Tests it names |
|---|---|---|
| A, dash period overflow | `check-dash-pattern!` rejects a non-finite effective period. It sums the doubled pattern for odd lengths, in the same order as the callers. The Canvas2D submit preflight validates a stroke's dash before any painting, which also covers directly supplied lowered frames. It reports that `compile-dash-pattern` already validated before calling `dash-phase`, including through direct stroke expansion. | `dash-period-overflow-is-rejected-at-frame-validation`, `submit-software-refuses-overflowing-dash-period-before-blitting` |
| B, zero instances | `paint-2d-draw!` elides the whole draw when the op carries `:instances` and it is empty. A non-empty `:instances` is still refused. | `screen-space-dashes-under-nonuniform-scale`, extended |
| C, near-singular clip | `apply-clips!` clips to an empty path when the clip's `:model-m` is near-singular by `math/singular-2d-transform?`. | `screen-space-dashes-under-nonuniform-scale`, extended |
| D, missing color view | The XR preflight rejects a missing `:view` before any encoder exists. | `unclipped-xr-eye-defaults-to-depth24plus`, extended to both attachments |

## The Architect's stop rule for this confirmation

A new finding blocks this merge only if it is a regression from rounds 1 to 6, or a P0 or P1 inside v10's scope. Anything older goes to the known-gaps ledger. Classify each new finding you raise against that rule.

## What I need

1. **Four rows, A to D:** CLOSED, NOT CLOSED or REGRESSED. Give file:line for the fix and name the test that pins it. If you cannot find a test that would fail without the fix, say so. For A, say whether every caller of `dash-phase` is now safe, and whether a frame can still throw after the blit on Canvas2D.
2. **New findings in the round-5 delta**, as BLOCKER, MAJOR, MINOR or NIT, with file:line, evidence, correction and the stop-rule classification.
3. **Verdict:** APPROVED or CHANGES REQUESTED for merging this branch with Phases 3–5 into `master`.

## Verification

By the fixer on this tree: cljstyle passed; clj-kondo 0 errors and the 4 known warnings; `bb test:sub:clj dao.postgraphics` 14 namespaces, 330 tests, 0 failures; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 401 tests, 0 failures; the Jolt runner 259 tests, 52,565 assertions, 0 failures; headless Chrome 49 tests, 304 assertions, all passed. The fixer cannot run Dart.

By the orchestrator, on the tree after round 5: cljstyle passed; clj-kondo 0 errors and the 4 known warnings; `bb test:sub:clj dao.postgraphics` 14 namespaces, 330 tests, 0 failures, 54 seconds; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 401 tests, 0 failures, 160 seconds; the Jolt dispatch check passed on Metal; the Jolt runner 9 namespaces, 259 tests, 52,565 assertions, 0 failures, 0 load failures; headless Chrome on the WebGPU and Canvas2D test namespaces 49 tests, 304 assertions, all passed, on the real adapter (vendor apple, architecture metal-3).

By the orchestrator, on the final tree after round 6: `bb test:sub:cljd dao.postgraphics` 17 namespaces, 344 tests, 0 failures, 97 seconds; cljstyle passed again; clj-kondo 0 errors and the same 4 warnings.

`git diff --check` is clean. `git diff --quiet -- native/` against `3746f1b0` and the bundle against `4148cad9` both exit 0.

You do not need to rerun suites. Rely on these, or spot-check what you doubt.

## Output

The four-row table first, then new findings by severity with their classification, then the verdict. State plainly anything you could not check. Keep it under 90 lines.
