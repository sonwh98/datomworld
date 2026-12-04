# Earth/Moon Dart i32 attribution

- Baseline: Jupiter, fresh worktree at origin/master `8cf33bfb`; branch `fix/earthmoon-dart-i32`.
- Classification: (c), production defect. The first failing i32 field is `:scissor :w`, value `800.0`, `int? false`, `double? true`. Temporary instrumentation at the `encode-commands` i32 call printed these predicates and the value with `str`; it was removed. The preceding `:x` and `:y` were integer zero.
- Producer: `datomworld.demo.earth-moon-mac/commands` passes integer scissor coordinates but double-valued lowered viewport width and height to `binary/clamp-scissor`. The clamp can select the double width, yielding a double scissor width. Convert both viewport bounds to integer pixels at that call, as in the wgpu renderer precedent. The shared i32 contract is unchanged.
- After that fix, the same test exposed a separate order-dependent assertion: resource map iteration on Dart yielded index counts `[14700 576 14700]`, while draw order was `[14700 14700 576]`. The expected counts now follow the draws' texture keys, checking each command against its resource rather than map iteration order. Added a decoded scissor bounds assertion.

## Commands and return codes

- `git fetch origin master`, `git worktree add -b fix/earthmoon-dart-i32 ... origin/master`: rc 0.
- `bb gen:antlr`, `bb deps:npm`, `bb build:yin-repl-peer`: rc 0 each (serial `&&` chain).
- Baseline `bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-mac-test`: rc 1, 7 passed, 1 i32 error.
- Instrumented focused `bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-mac-test/frame-encode-is-deterministic-and-decodable`: rc 1, same i32 error; diagnostic above.
- First post-production-fix namespace run: rc 1, i32 resolved, map-order assertion failed as described above.
- After test correction, namespace run: rc 0, 8 passed.
- A cache archival command returned rc 1 because both generated output directories had the same basename in the destination; the first two directories had already moved. The remaining test output was moved under a distinct name (rc 0). No source files were removed.
- Two further `bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-mac-test` runs: rc 0 each, 8 passed each. Before each, `.clojuredart`, `lib/cljd-out`, and `test/cljd-out` were moved aside so the compiler and test outputs were rebuilt fresh.
- `clojure -M:test -n datomworld.demo.earth-moon-mac-test`: rc 0, 8 tests, 59 assertions, 0 failures/errors.
- `clojure -M:kondo --lint src/cljc/datomworld/demo/earth_moon_mac.cljc test/datomworld/demo/earth_moon_mac_test.cljc`: rc 0, 0 errors/warnings.
