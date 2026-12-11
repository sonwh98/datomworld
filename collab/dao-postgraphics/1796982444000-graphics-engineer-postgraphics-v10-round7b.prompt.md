# Fix round 7b — check mode of the shader script writes nothing inside the repository

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) who did rounds 1 to 7 on this branch. The cross-family reviewer approved rounds 4 to 6 on the code and left one NIT on `bin/compile-shaders.sh`. This round closes it. It is one small change to one file.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 to 7 are uncommitted on top, plus one doc sentence by the orchestrator. Touch only `bin/compile-shaders.sh`.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- Do not change `native/`, the shader sources, or anything under `assets/`. The bundle and its `.sha256` must stay byte-identical.
- Do not change behaviour outside check mode.
- The script must stay bash 3.2 compatible: macOS runs `/bin/bash` 3.2.
- Do not run the Dart lane or any Flutter or Chrome command that opens a window.

## The NIT

`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796981760000-reviewer-postgraphics-v10-rounds-4-6-confirm.gemini-4-neon-xhigh.findings.md`, first NIT.

In check mode (`CHECK_BUNDLE=1`) the script creates its working directory inside the repository: `mktemp -d "$(dirname "$OUTPUT")/.simple-mesh.XXXXXX"`. Round 4 also stopped creating the output directory in check mode. So in a tree without `assets/shaders/`, a check fails at `mktemp` with a message about the directory, not about the bundle. In a normal tree a check briefly puts a dot directory inside `assets/shaders/`.

## Required

1. In check mode, create the working directory under `${TMPDIR:-/tmp}`, so a check writes nothing inside the repository, not even briefly.
2. Outside check mode, change nothing.
3. Keep the exit trap that removes the working directory on every exit.
4. When the committed bundle is missing in check mode, the message should say that it is missing, in the same style as the existing mismatch message.

## Verification

Run these from the worktree and report real output. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `bash -n bin/compile-shaders.sh`
2. `git diff --check`
3. Record the checksums of the bundle and its `.sha256`, then run `CHECK_BUNDLE=1 bin/compile-shaders.sh`. Show its exit code, show that both checksums are unchanged, and show that `assets/shaders/` holds no new entry: `ls -A assets/shaders` before and after.
4. Show the missing-bundle case on a copy in a temporary directory, not on the repository's files, and show the exit code.
5. `git status --short assets/ native/` — both empty.
6. `shasum -a 256 -c assets/shaders/simple_mesh.shaderbundle.sha256` — all four entries OK.

## Report

Show the final check-mode lines of the script, the verification output, and say that nothing under `assets/` or `native/` changed.
