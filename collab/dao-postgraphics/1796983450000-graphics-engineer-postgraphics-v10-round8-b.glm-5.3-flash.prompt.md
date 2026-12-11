# Fix round 8 — two small items from the finder's last pass

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) for the dao.postgraphics v10 merge-gate fixes. A different engineer did rounds 1 to 7c and is out of budget. You take two small items that are left. Keep it small.

## Where to work

- Worktree, your working directory: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 to 7c are uncommitted on top, plus one doc sentence by the orchestrator. Touch only `bin/compile-shaders.sh`, `src/cljs/dao/postgraphics/web/canvas.cljs` and `test/dao/postgraphics/web/canvas_test.cljs`.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- Do not change `native/`, the shader sources, or anything under `assets/`. The bundle and its `.sha256` must stay byte-identical.
- Do not change `lowering.cljc` or `validation.cljc`.
- The script must stay bash 3.2 compatible: macOS runs `/bin/bash` 3.2.
- Make the edits and run only the static checks listed under Verification. The orchestrator runs every test lane and the script checks. Do not run `bb`, `clj`, `flutter`, Chrome or Dart.

## Review being addressed

`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796982830000-reviewer-postgraphics-v10-final-delta.gpt-6.2-astra.findings.md`, section "Findings by severity".

## Item 1 — MINOR, a regression from round 7b: the script can keep a relative working-directory path

`bin/compile-shaders.sh`, around line 36: `work="$(mktemp -d "${TMPDIR:-/tmp}/.simple-mesh.XXXXXX")"`. When `TMPDIR` is relative and the script is started from outside the repository, `mktemp` creates the directory under the caller's working directory. The script then runs `cd "$ROOT"`, after which that relative path points somewhere else. The orchestrator reproduced it:

```
cd <some other directory> && CHECK_BUNDLE=1 TMPDIR=. <repo>/bin/compile-shaders.sh
Could not write file to "./.simple-mesh.H8Musp/simple_mesh.shaderbundle"
exit 1
```

The directory was left behind in the caller's directory, because the exit trap removed a different path.

Required: resolve the temporary parent to an absolute path before `mktemp`, and before any `cd`. Do it in both modes so that neither can hold a relative path. On macOS `TMPDIR` ends with a slash; tolerate that.

## Item 2 — MINOR, older than these rounds: a malformed path segment throws after the blit

A directly supplied `:draw/path` with a segment such as `[:line-to 4]` passes the preflight in `submit-software!`. `trace-path!` then evaluates `(nth seg 2)` after `putImageData` and throws. Lowering validates segments with `check-path-segments!` (`src/cljc/dao/postgraphics/validation.cljc`, around line 113), so a lowered frame cannot carry it.

Required: in the `submit-software!` preflight, run `v/check-path-segments!` on the segments of every `:draw/path` draw that will be painted. Reuse that validator. Do not write a new one.

Then do one scan of `paint-2d-draw!`, `paint-text!`, `stroke-current-path!`, `trace-path!` and `apply-clips!` for any other indexed access or arithmetic that throws on malformed input: `nth`, `aget`, division by a field, a call on a nil. Report what you find. Preflight it if it is one more line of the same kind. If it is larger, do not fix it: describe it in the report and the orchestrator will ledger it.

## Tests

In `test/dao/postgraphics/web/canvas_test.cljs`, in the same style as the round-7 tests, which sit near `submit-software-refuses-invalid-dash-offset-before-blitting`:

1. A `:draw/path` with `[:line-to 4]`, supplied directly: rejected with reason `:validation-failure`, and the canvas call log unchanged.
2. One case for anything else you preflight.

Name the tests in the report.

## Verification — static checks only

Run these from the worktree and report real output:

1. `bash -n bin/compile-shaders.sh`
2. `git diff --check`
3. `git status --short`. Only the three files above may differ from their state before this round, beyond the files of rounds 3 to 7c.

The orchestrator then runs the rest: the script in check mode from outside the repository with a relative `TMPDIR`, the CLJS lane, the headless Chrome tests and lint.

## Report

Show the final lines of the script that build the working directory. Give the result of the scan under Item 2. Name the tests. Give the static check output. End with the files you changed in this round.
