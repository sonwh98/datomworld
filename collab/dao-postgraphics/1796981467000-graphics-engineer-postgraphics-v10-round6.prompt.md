# Fix round 6 — the Dart lane fails on the two Flutter shader tests

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) who did rounds 1 to 5 on this branch. The orchestrator ran the Dart lane on the rounds 3 to 5 tree for the first time. Two tests fail. Both fail in the `repo-file` helper that round 3 added. This round fixes that and nothing else.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 to 5 are uncommitted on top, plus one doc sentence by the orchestrator. Touch only `test/dao/postgraphics/flutter_test.cljd`.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- Do not change `native/`, the shader sources, `assets/shaders/`, `bin/compile-shaders.sh`, or any file under `src/`.
- Do not run the Dart lane or any Flutter command. The orchestrator runs Dart. You cannot, so reason from the facts below.

## What failed

The orchestrator ran `bb test:sub:cljd dao.postgraphics`. Result: 342 passed, 2 failed, both in `build/cljd-agg/shard_5_test.dart`:

- `dao.postgraphics.flutter-test/flutter-mesh-linearizes-packed-light-color`
- `dao.postgraphics.flutter-test/flutter-mesh-bundle-source-stamp-is-current`

Both with the same error:

```
Unsupported operation: Isolate.resolvePackageUriSync
dart:isolate                                                   Isolate.resolvePackageUriSync
test/cljd-out/dao/postgraphics/flutter-test_test.dart 3855:54  repo_file
```

## Why

- Round 3 added `repo-file` in `test/dao/postgraphics/flutter_test.cljd`. It calls `Isolate.resolvePackageUriSync` on `package:datomworld_cljd/` and resolves `../` from the result.
- The Dart test runner does not support that call in the isolate it runs tests in. It throws before any package mapping matters. That `package:datomworld_cljd/` maps to `lib/` in `.dart_tool/package_config.json` is true and does not help.
- At `4148cad9` the two tests opened the files relative to the process working directory, for example `(dart-io/File. "src/shaders/simple_mesh.frag")`. The Dart lane passed there: 17 namespaces, 340 tests, 0 failures, on this Mac and on the Linux CI host. The runner's working directory is the repository root.
- No Dart run had been made on any delta after `4148cad9` before this one.

## Required

1. Make `repo-file` return a file that works under `bb test:sub:cljd`. Resolve the path against the process working directory, as the tests did at `4148cad9`. Do not call `Isolate.resolvePackageUriSync` or any other package-resolution API.
2. Remove the `dart:isolate` require if nothing uses it any more.
3. Keep the four-input stamp and the CRLF tolerance from rounds 2 and 3 exactly as they are.
4. If a file does not exist, fail with a message that names the path and the working directory, in the style of the test's existing assertion message.
5. Change nothing else in the file.

## Verification

Run these from the worktree and report real output. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `cljstyle check test/dao/postgraphics/flutter_test.cljd`
3. `clj -M:kondo --lint test/dao/postgraphics/flutter_test.cljd`. The baseline is 0 errors and no new warning.
4. `git status --short`. Only the files of rounds 3 to 5 may be modified, and none under `src/`, `native/`, `assets/` or `bin/` beyond what was already there.

## Report

Say what `repo-file` is now, show its final code, and give the verification output. Then list the files you changed in this round.
