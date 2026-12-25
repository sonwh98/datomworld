# Earth/Moon P3 review fixes

1. Flutter GPU polling backs off for 250 μs between polls when the deadline permits. It checks the original 8,000 μs deadline again before calling the GPU after a sleep.
2. Flutter logs failed render replies and stops the active host. The identity check and existing connection reset guard teardown, and a failed startup tick cannot leave a periodic timer behind.
3. Flutter tracks each image decode with an increasing token and a microsecond start time. A synchronous error clears the matching latch. After two seconds, a render can retire a stuck decode. Late images are disposed when their decode has retired or the image holder has been disposed.
4. The two zero-argument Web Postgraphics definitions use the repository's argument-vector layout.

## Verification

The checks ran on `feat/earth-moon-web-flutter-effect-boundary`. The ClojureDart commands used unset proxy variables, and both aggregate invocations used the repository's dependencies. The first Dart checks hit the sandbox's restriction on Flutter SDK cache writes. After the successful reruns, the generated Flutter plugin metadata was restored to its prior contents. [Initial attempt logs](../../target/p3-nits-verification/sandbox-attempt/)

| Check | Exit | Output |
| --- | ---: | --- |
| `cljstyle check` on both edited files and on all 13 existing changed Clojure files | 0 for each | No output. [Two files](../../target/p3-nits-verification/cljstyle.log), [branch changes](../../target/p3-nits-verification/cljstyle-branch.log) |
| `clj -M:kondo --lint` on both edited files | 2 | `linting took 495ms, errors: 0, warnings: 2`. The existing warnings are unused bindings `canvas` and `persistent-targets`. [Exact output](../../target/p3-nits-verification/kondo.log) |
| Shadow CLJS Node with Earth/Moon preload and JDK 21.0.12.1 | 0 | `Ran 94 tests containing 899 assertions.` / `0 failures, 0 errors.` / `[:test] Build completed. (150 files, 3 compiled, 0 warnings, 11.32s)`. [Exact output](../../target/p3-nits-verification/node.log) |
| ClojureDart offline compile | 0 | `Compilation succeeded - I like when a plan comes together! 👨‍🦳 @01:27:54`. [Exact output](../../target/p3-nits-verification/cljd-compile.log) |
| Dart analysis of generated Earth/Moon | 0 | `1 issue found.` Existing `deprecated_member_use` info at `earth-moon.dart:25:1` for `package:flutter/material.dart`. [Exact output](../../target/p3-nits-verification/dart-analysis.log) |
| CLJD aggregate without a dylib | 0 | `SKIP native WGPU smoke test: library unavailable` / `00:01 +41: All tests passed!` [Exact output](../../target/p3-nits-verification/cljd-without-dylib.log) |
| CLJD native smoke with the supplied dylib | 0 | `00:01 +1: All tests passed!` [Exact output](../../target/p3-nits-verification/cljd-with-dylib.log) |
| `git diff --check` | 0 | No output. [Exact output](../../target/p3-nits-verification/git-diff-check.log) |
| `git status -sb` | 0 | Branch, existing worktree changes, and this report. [Exact output](../../target/p3-nits-verification/git-status.log) |
