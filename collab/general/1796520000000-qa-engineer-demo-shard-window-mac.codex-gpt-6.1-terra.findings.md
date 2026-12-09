# Demo shard window-mac investigation

Base: origin/master `22eb0ab1`, Jupiter; branch `fix/demo-shard-window-mac`.

The red has two distinct causes. `test/datomworld/demo/window_resize_test.clj`'s `compile-driver` reads the Jolt files and evals their definitions in a JVM sandbox. It stubs only top-level `ffi/defcfn` forms. Commit `5598a507` moved `show-window-mac` and `nsview` into a `when-not windows?` form and added the `show-window` wrapper, so those declarations were missed and compiling the wrapper fails. The same commit introduced the `jolt.scheme` dependency and a private `defn-` which are the next failures once the FFI stubs are fixed. The test helper now finds nested FFI declarations, stubs the Scheme alias, and compiles private functions. It still compiles and exercises the drivers; native functions remain stubs.

Separately, `windowed_skip_test.clj`'s `demo-functions` evals selected Earth/Moon definitions in a sandbox. Commit `8da39be2` added references to `em-input` and `scene`, but the sandbox did not bind these aliases. It also lacked the driver's `tmp-dir` binding from `5598a507`. The helper now binds those existing dependencies; assertions and production code are unchanged. The recorded 19F+22E were therefore not all caused by `show-window-mac`: baseline shows 9 errors for that symbol and 13 errors for missing `em-input`, with the latter causing 19 dependent assertion failures.

## Commands and results

- Fresh baseline worktree at base: `clojure -M:test -n datomworld.demo.window-resize-test` rc=1, 9 tests, 9 errors (`show-window-mac`).
- Fresh baseline worktree: `bb test:sub:clj demo` rc=1, 91 tests, 554 assertions, 19 failures, 22 errors; 13 demo JVM namespaces.
- Iteration: targeted scripted resize test after nested FFI stubs rc=1 (`jolt.scheme` absent); after Scheme stub rc=1 (`read-asset-bytes` unresolved); after including `defn-` rc=0, 1 test, 5 assertions.
- Intermediate `bb test:sub:clj demo` rc=1, 91 tests, 572 assertions, 19 failures, 13 errors (`em-input`); targeted `earth-driver-completes-60-occluded-frames-and-retains-quit` after sandbox fix rc=0, 1 test, 3 assertions.
- Final `bb test:sub:clj demo`, two separate fresh JVM invocations: rc=0 each, 91 tests, 620 assertions, 0 failures, 0 errors each. Slow tests excluded by subsystem runner.
- `clojure -M:kondo --lint test/datomworld/demo/window_resize_test.clj test/datomworld/demo/windowed_skip_test.clj`: rc=0, 0 errors, 0 warnings. `git diff --check`: rc=0.
- `bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-input-test,datomworld.demo.earth-moon-mac-test,datomworld.demo.earth-moon-scene-test`: rc=0; compiled all three, but output showed only mac tests (13 passes). To verify actual execution, separately ran `--no-compile --only datomworld.demo.earth-moon-input-test` rc=0 (2 passes) and `--no-compile --only datomworld.demo.earth-moon-scene-test` rc=0 (3 passes). The changed test files are JVM-only; these Dart tests cover their portable Earth/Moon dependencies. Combined command produced dynamic compiler warnings in `dao/gui/event/text.cljc` but succeeded.

No native SDL/GPU behavior is tested by these JVM stubs. No merge performed.
