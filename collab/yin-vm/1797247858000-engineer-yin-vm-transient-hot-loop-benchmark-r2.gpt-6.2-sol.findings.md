# Yin VM transient hot loops, round 2

## Go/No-Go

| VM | Variant | Verdict | Decisive observation |
|---|---|---|---|
| semantic | A, transient map | No-Go | JVM W1 was 1.047× and Dart W3 was 0.940×. |
| semantic | B, dense transient vector | No-Go | Node W4-W2 at 50 instructions was 0.983×, and Node W5 was 0.945×. |
| debruijn.register | Transient registers and call stack | No-Go | Node W5 was 0.983× despite core-workload gains in all three measured runtimes. |
| debruijn.stack | Transient operand and call stacks | No-Go | W5 regressed in all three measured runtimes, reaching 0.753× on JVM and 0.582× on Dart. |

All four production diffs were reverted. The result set has 630 baseline samples and 840 candidate samples on JVM, Node, and Dart. The Jolt VM benchmark was blocked at namespace load.

## Baseline and setup

The worktree was on `yin-vm/transient-hot-loop` at `b3662fa742389552a3c13bed01be9737afb39595` (`git rev-parse HEAD`). The JVM, Node, and Dart BEFORE sweeps ran against the baseline VM sources. Candidates were independent worktree diffs on that same HEAD. Each candidate's raw directory contains the exact diff and a SHA-256 fingerprint. No candidate commits were created.

- Apple M1 Pro, 8 logical CPUs, 16 GiB RAM, arm64 macOS 26.7.3 (25G342), Darwin 25.6.0.
- Homebrew OpenJDK 17.0.18+0, Clojure 1.12.4 and Clojure CLI 1.12.4.1602. Benchmark JVM flags were `-Xms512m -Xmx2g`.
- Node 26.1.0, V8 14.6.202.34-node.19, Shadow CLJS 3.3.5. Node used `--stack-size=6144`.
- Flutter 3.47.8 stable (framework `737ba8f885dc774b53b442759999a312c9461e4e`), Dart 3.13.7 stable, and ClojureDart `7d00ee2aa7fa9d990581e78ebc4a66b93cb70a31`.
- Jolt `45fe5194b76c25bb94175b9eb3bff122916c82a8`, verified with `git -C "$JOLT_HOME" rev-parse HEAD`. The launcher in `build/tools/jolt-env.sh` used Chez Scheme 10.4.1. VM loading stopped at the missing `build/native/darwin-arm64/jolt-crypto/lib/libjolt_crypto.dylib`. The worktree has no pinned BLAKE3 1.8.5 build input. See `target/bench/before/jolt.log`.

Each run used one foreground process with a bounded timeout. Each row has eight warmup samples and seven separately timed samples from a warmed process. One sample runs the loaded workload once for W1–W4 or 12 times for W5. Lowering and loading are outside timing. W1 is a tail-recursive arithmetic sum from 1 to 100,000. W2 is naive non-tail `fib(20)`. W3 makes 5,000 tail calls through an HOF loop with a lexically capturing closure. W4 uses W1 and W2 at 50, 500, and 5,000 instructions per slice. The de Bruijn baseline uses immutable `IVM/step` to implement the slices. The de Bruijn candidates use their experimental native fuel entry point. Their W4 ratios include the switch from protocol stepping to batched execution. W5 verifies three stream parks and a final value of `[20 3 30]` after two invocations of the same saved continuation.

Samples are elapsed nanoseconds per workload execution before conversion to milliseconds. JVM allocations are current-thread bytes. Node reports signed `heapUsed` changes, which include garbage collection. Dart uses a monotonic stopwatch and has no byte counter here. Jolt would use its monotonic host clock. The tables report the median, nearest-rank p95, min, max, and the candidate median bytes minus the baseline median bytes. With seven samples, nearest-rank p95 is the maximum. Runs were serial on the laptop. The data has one warmed process per variant and runtime.

Raw sample lines and command traces are under `target/bench/`. The initial JVM W5 smoke exposed an absent guest `vector` primitive. The workload uses nested `conj` in all reported runs. Dart's first launch hit sandbox restrictions on the installed SDK cache and Pub telemetry. The successful Dart baseline used an offline Flutter snapshot wrapper, a writable copy of the warmed Pub cache under `target/bench/`, and the pinned SDK. The generated Flutter metadata was restored before the timed Dart run.

## Variant results

### Semantic A · transient map and transient call stack

Decision is No-Go. JVM W1 was 1.047× despite cutting median thread allocation by 133,599,904 bytes/run. JVM W2 and W3 were 1.060× and 1.062×. Node W2 was 1.046× and W5 was 1.013×.

The candidate uses fresh owner-local windows on call entry, a transient call stack, and a persistent live-register map on each saved return frame. It materializes data before effects, capture, parking, and fuel exit. Its VM source blob is `1141a3997f938d9d8e3d105179b8a07518cc03a0`. Patch SHA-256 `e5e6ee7430ed5827e894c15891cdadd612f2fa1d83555a8043af2963c337d0d9`.

Dart W2 and W3 regressed to 0.983× and 0.940×. Dart W4-W2 at 50 and 5,000 instructions also regressed, to 0.975× and 0.994×. The three timed runtimes passed the separate step/run/fuel, wait-set, multi-shot, and bounded-tail checks. The map diff was reverted.

### Semantic B · dense transient vector and transient call stack

Decision is No-Go. W1 reached 1.098× on the JVM and 1.219× on Node. JVM W1 allocated 194,398,872 fewer bytes/run. W5 regressed to 0.986× on the JVM and 0.945× on Node, and Node W4-W2 at 50 instructions regressed to 0.983×. Node W2 was 1.033×. These results favor examining window conversion at capture, stream, and short-fuel boundaries before testing another dense representation.

B tested dense storage because the map variant reduced JVM allocation with smaller wall-clock gains. The vector is indexed by register ID, distinguishes uninitialized slots from explicit nil, and reconstructs the persistent sparse map at boundaries. The lexical environment and continuation payload format stay persistent. VM source blob `babe970df7e8c7a6872bf805bddd5aa865fbb2d6`. Patch SHA-256 `cd0490a65f6d5cad2877159c58430cbff21c67d0c350e9528c6ffafd85ecdf13`.

Dart benefited across the dense vector sweep. W1, W2, W3, and W5 were 1.619×, 1.482×, 1.436×, and 1.200×. Each measured Dart W4 row reached at least 1.417×.

The dense diff was reverted. JVM, Node, and Dart passed the independent parity and fuel-snapshot checks. Both semantic variants are No-Go.

### De Bruijn register · transient registers and call stack

The initial prototype read callee arity from body metadata. The arity lives on the closure payload, and the initial JVM, Node, and Dart attempts stopped before producing a sample. The corrected candidate uses the same closure field as `step1`. The failed attempt is archived separately under `target/bench/register-initial-invalid/`.

Decision is No-Go. JVM W1, W2, and W3 were 2.397×, 2.330×, and 2.275×. Node reached 2.498× on W1 and 2.324× on W2. Node W5 fell to 0.983× (6.393 ms to 6.505 ms). JVM W1 allocated 813,606,624 fewer bytes/run. The allocation and compute gains warrant separating the local dispatch changes from the capture and effect transitions in a follow-up comparison.

The runner carries pc, frames, a transient register vector, and a transient continuation vector while the activation is active. Effects use the existing persistent transitions, and `IVM/step` keeps the original `step1`. VM source blob `607fb00ca203e6dbde25df699e8d52b021fc826c`. Patch SHA-256 `dc0cdcc2d817a9fd6b43fef70fe8ff4c1c76ca6d0d30aa7866e48e4e4052a4be`.

Dart W1, W2, W3, and W5 reached 2.995×, 2.464×, 2.463×, and 1.078×. The W4 ratios use the new batched fuel entry point against immutable single-step slices.

JVM, Node, and Dart passed the corrected step/run/fuel, wait-set, multi-shot, and bounded-tail checks. The register experiment is No-Go and its production diff was reverted.

### De Bruijn stack · transient operand and call stacks

The active runner carries pc, persistent lexical frames, a transient operand stack, and a transient continuation stack. It produces persistent snapshots at fuel and effect boundaries and uses the existing persistent `step1` transitions there. `IVM/step` still uses the original function. VM source blob `d486b982af8793f370dbc88431894b0ebab680b9`. Patch SHA-256 `767456dcb33af27c3964757d07aa7aee0d693b23fed72eeb045099d9fef1aae9`.

Decision is No-Go. JVM W1 reached 2.883× while allocating 841,606,816 fewer bytes/run. JVM W2 and W3 reached 3.075× and 2.775×. JVM W5 slowed from 0.454 ms to 0.603 ms (0.753×), while allocating 19,768 fewer bytes/run. The next experiment should measure the cost of rebuilding a transient operand vector on effect resumption and of argument collection at calls in W5 while retaining the compute-heavy dispatch path.

Node W1 and W2 reached 3.200× and 3.428×, with W5 at 0.967×. Dart W1 and W2 reached 3.587× and 4.067×, with W5 at 0.582×. All three measured runtimes passed the separate parity and fuel-snapshot checks.

The stack experiment was reverted.

## Reproduction and kept diff

The retained diff adds `test/yin/vm/bench_runner.cljc`, the Dart adapter `test/bench/yin_vm_transient.dart`, and these findings. All three production VM files were restored byte for byte. `target/bench/*/candidate.patch` archives the experimental diffs with their recorded hashes. No legacy VM was used.

With the toolchain active, run the checked-in harness from the worktree root. The selector is `semantic`, `register`, `stack`, or `all`. An optional second selector is a workload name from the table or `verify`. The positional baseline uses protocol stepping for W4. The archived positional candidates provide an experimental `run-fuel` that can be passed in the first argument to `yin.vm.bench-runner/run-workloads`. The command traces show the timing flags for each actual run.

```sh
timeout -k 10s 420s clojure \
  -Sdeps '{:aliases {:local-bench {:extra-paths ["test"]}}}' \
  -J-Xms512m -J-Xmx2g -M:local-bench -m yin.vm.bench-runner all

timeout -k 10s 240s clojure -M:cljs -m shadow.cljs.devtools.cli compile vm-bench \
  --config-merge '{:main yin.vm.bench-runner/-main :output-to "target/bench/node-runner.js"}'
timeout -k 10s 540s node --stack-size=6144 target/bench/node-runner.js all

. build/tools/jolt-env.sh
timeout -k 10s 600s "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test -m yin.vm.bench-runner all

timeout -k 10s 240s clojure -M:clojuredart:cljd compile --offline yin.vm.bench-runner
timeout -k 10s 540s dart --packages=.dart_tool/package_config.json test/bench/yin_vm_transient.dart all
```

The Dart commands use an already resolved Flutter package graph. This worktree's offline wrapper is `target/bench/flutter-bin/flutter` and its warmed writable Pub cache is `target/bench/pub-cache`. The focused Dart run reached `flutter test`, then the sandbox denied binding 127.0.0.1 on a dynamic port before the test started. The direct Dart benchmark and verification processes ran successfully. Additional focused Dart launches were skipped after the common socket dependency was identified. The Jolt VM benchmark and all four focused VM namespaces were blocked by the missing native wrapper. The standalone Jolt transient probe ran successfully. The four-runtime subsystem suite remains with the orchestrator.

For the original baseline commands, see `target/bench/before/*.command`. For the Dart compiler recovery, see `target/bench/before/dart-retry/dart-compile.command` and `target/bench/before/dart-retry/dart-compile.log`. The raw JVM baseline, Node baseline, and recovered Dart baseline each contain 210 timed samples. Each measured candidate runtime contains 70 samples.

## Before and after

Speedup is the baseline median divided by the candidate median. Dashes mark unavailable measurements or metrics. The raw sample counts are shown for each comparison.

| VM | Variant | Runtime | Workload | Before Median (ms) | After Median (ms) | Speedup | Alloc Delta (bytes/run) | p95 (ms, B → A) | Min (ms, B → A) | Max (ms, B → A) | Samples B/A |
|---|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| semantic | A (transient map) | JVM | W1 | 1190.814 | 1137.285 | 1.047× | -133,599,904 | 1214.409 → 1151.796 | 1185.191 → 1129.243 | 1214.409 → 1151.796 | 7/7 |
| semantic | A (transient map) | JVM | W2 | 253.601 | 239.303 | 1.060× | -26,089,024 | 268.872 → 242.101 | 249.006 → 237.492 | 268.872 → 242.101 | 7/7 |
| semantic | A (transient map) | JVM | W3 | 99.271 | 93.485 | 1.062× | -11,920,008 | 103.663 → 96.128 | 98.453 → 93.295 | 103.663 → 96.128 | 7/7 |
| semantic | A (transient map) | JVM | W4-W1-50 | 1331.843 | 1261.878 | 1.055× | -113,087,904 | 1566.843 → 1322.945 | 1322.910 → 1255.807 | 1566.843 → 1322.945 | 7/7 |
| semantic | A (transient map) | JVM | W4-W1-500 | 1289.935 | 1234.497 | 1.045× | -131,519,904 | 1297.541 → 1313.763 | 1279.944 → 1216.657 | 1297.541 → 1313.763 | 7/7 |
| semantic | A (transient map) | JVM | W4-W1-5000 | 1278.520 | 1231.449 | 1.038× | -133,406,624 | 1291.147 → 1234.528 | 1272.760 → 1219.652 | 1291.147 → 1234.528 | 7/7 |
| semantic | A (transient map) | JVM | W4-W2-50 | 273.430 | 264.134 | 1.035× | -21,744,488 | 287.732 → 265.456 | 272.513 → 262.682 | 287.732 → 265.456 | 7/7 |
| semantic | A (transient map) | JVM | W4-W2-500 | 270.260 | 257.260 | 1.051× | -25,654,504 | 284.291 → 270.407 | 267.213 → 255.351 | 284.291 → 270.407 | 7/7 |
| semantic | A (transient map) | JVM | W4-W2-5000 | 280.019 | 256.025 | 1.094× | -26,045,792 | 304.451 → 267.622 | 267.048 → 255.212 | 304.451 → 267.622 | 7/7 |
| semantic | A (transient map) | JVM | W5 | 0.699 | 0.631 | 1.108× | +2,951 | 1.403 → 0.892 | 0.616 → 0.556 | 1.403 → 0.892 | 7/7 |
| semantic | A (transient map) | Node | W1 | 1039.493 | 927.600 | 1.121× | +5,433,072 | 1058.377 → 943.966 | 1022.942 → 922.788 | 1058.377 → 943.966 | 7/7 |
| semantic | A (transient map) | Node | W2 | 192.197 | 183.739 | 1.046× | +5,085,000 | 206.448 → 186.321 | 190.547 → 182.343 | 206.448 → 186.321 | 7/7 |
| semantic | A (transient map) | Node | W3 | 84.818 | 78.347 | 1.083× | -1,400,800 | 85.438 → 79.843 | 84.008 → 78.119 | 85.438 → 79.843 | 7/7 |
| semantic | A (transient map) | Node | W4-W1-50 | 1060.189 | 968.390 | 1.095× | +6,790,424 | 1084.127 → 982.661 | 1054.881 → 964.530 | 1084.127 → 982.661 | 7/7 |
| semantic | A (transient map) | Node | W4-W1-500 | 1013.892 | 918.378 | 1.104× | -2,901,016 | 1025.281 → 930.409 | 1008.482 → 911.534 | 1025.281 → 930.409 | 7/7 |
| semantic | A (transient map) | Node | W4-W1-5000 | 1020.257 | 904.941 | 1.127× | -6,973,512 | 1039.772 → 921.763 | 1005.080 → 900.318 | 1039.772 → 921.763 | 7/7 |
| semantic | A (transient map) | Node | W4-W2-50 | 200.133 | 193.158 | 1.036× | -1,462,296 | 205.958 → 233.941 | 198.933 → 191.436 | 205.958 → 233.941 | 7/7 |
| semantic | A (transient map) | Node | W4-W2-500 | 191.508 | 181.916 | 1.053× | -10,552,240 | 202.313 → 186.960 | 189.937 → 181.390 | 202.313 → 186.960 | 7/7 |
| semantic | A (transient map) | Node | W4-W2-5000 | 190.548 | 178.392 | 1.068× | +22,048,032 | 192.357 → 192.553 | 189.801 → 178.150 | 192.357 → 192.553 | 7/7 |
| semantic | A (transient map) | Node | W5 | 0.791 | 0.781 | 1.013× | +3,799 | 0.838 → 0.836 | 0.754 → 0.738 | 0.838 → 0.836 | 7/7 |
| semantic | A (transient map) | Jolt | W1 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W2 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W3 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W1-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W1-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W1-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W2-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W2-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W2-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W5 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Dart | W1 | 1128.255 | 1115.961 | 1.011× | — | 1144.876 → 1144.009 | 1118.063 → 1111.128 | 1144.876 → 1144.009 | 7/7 |
| semantic | A (transient map) | Dart | W2 | 233.935 | 237.935 | 0.983× | — | 252.922 → 238.523 | 232.063 → 237.273 | 252.922 → 238.523 | 7/7 |
| semantic | A (transient map) | Dart | W3 | 92.489 | 98.377 | 0.940× | — | 97.912 → 108.445 | 91.746 → 95.375 | 97.912 → 108.445 | 7/7 |
| semantic | A (transient map) | Dart | W4-W1-50 | 1224.558 | 1213.829 | 1.009× | — | 1235.711 → 1217.488 | 1214.065 → 1198.478 | 1235.711 → 1217.488 | 7/7 |
| semantic | A (transient map) | Dart | W4-W1-500 | 1158.732 | 1140.381 | 1.016× | — | 1166.219 → 1168.465 | 1149.987 → 1133.108 | 1166.219 → 1168.465 | 7/7 |
| semantic | A (transient map) | Dart | W4-W1-5000 | 1160.737 | 1136.871 | 1.021× | — | 1162.708 → 1153.605 | 1141.190 → 1124.554 | 1162.708 → 1153.605 | 7/7 |
| semantic | A (transient map) | Dart | W4-W2-50 | 250.587 | 256.964 | 0.975× | — | 264.293 → 261.882 | 250.184 → 256.119 | 264.293 → 261.882 | 7/7 |
| semantic | A (transient map) | Dart | W4-W2-500 | 244.096 | 240.844 | 1.014× | — | 255.683 → 243.645 | 237.010 → 240.179 | 255.683 → 243.645 | 7/7 |
| semantic | A (transient map) | Dart | W4-W2-5000 | 237.904 | 239.420 | 0.994× | — | 249.601 → 250.795 | 235.142 → 238.475 | 249.601 → 250.795 | 7/7 |
| semantic | A (transient map) | Dart | W5 | 1.466 | 1.396 | 1.050× | — | 1.940 → 2.392 | 0.977 → 0.972 | 1.940 → 2.392 | 7/7 |
| semantic | B (dense transient vector) | JVM | W1 | 1190.814 | 1084.647 | 1.098× | -194,398,872 | 1214.409 → 1111.378 | 1185.191 → 1080.119 | 1214.409 → 1111.378 | 7/7 |
| semantic | B (dense transient vector) | JVM | W2 | 253.601 | 235.009 | 1.079× | -22,498,032 | 268.872 → 250.032 | 249.006 → 232.814 | 268.872 → 250.032 | 7/7 |
| semantic | B (dense transient vector) | JVM | W3 | 99.271 | 93.582 | 1.061× | -12,078,464 | 103.663 → 94.176 | 98.453 → 92.504 | 103.663 → 94.176 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W1-50 | 1331.843 | 1241.951 | 1.072× | -140,606,872 | 1566.843 → 1264.478 | 1322.910 → 1232.988 | 1566.843 → 1264.478 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W1-500 | 1289.935 | 1189.495 | 1.084× | -189,528,472 | 1297.541 → 1210.516 | 1279.944 → 1178.086 | 1297.541 → 1210.516 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W1-5000 | 1278.520 | 1203.495 | 1.062× | -194,028,952 | 1291.147 → 1299.220 | 1272.760 → 1175.879 | 1291.147 → 1299.220 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W2-50 | 273.430 | 271.992 | 1.005× | -13,544,752 | 287.732 → 290.766 | 272.513 → 264.411 | 287.732 → 290.766 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W2-500 | 270.260 | 260.968 | 1.036× | -21,589,304 | 284.291 → 275.460 | 267.213 → 256.653 | 284.291 → 275.460 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W2-5000 | 280.019 | 254.326 | 1.101× | -22,402,112 | 304.451 → 268.269 | 267.048 → 252.789 | 304.451 → 268.269 | 7/7 |
| semantic | B (dense transient vector) | JVM | W5 | 0.699 | 0.709 | 0.986× | +13,887 | 1.403 → 1.004 | 0.616 → 0.647 | 1.403 → 1.004 | 7/7 |
| semantic | B (dense transient vector) | Node | W1 | 1039.493 | 852.798 | 1.219× | +673,136 | 1058.377 → 866.510 | 1022.942 → 851.007 | 1058.377 → 866.510 | 7/7 |
| semantic | B (dense transient vector) | Node | W2 | 192.197 | 186.061 | 1.033× | +2,567,256 | 206.448 → 200.578 | 190.547 → 185.272 | 206.448 → 200.578 | 7/7 |
| semantic | B (dense transient vector) | Node | W3 | 84.818 | 76.238 | 1.113× | +5,743,960 | 85.438 → 76.983 | 84.008 → 75.965 | 85.438 → 76.983 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W1-50 | 1060.189 | 938.563 | 1.130× | +6,134,960 | 1084.127 → 956.490 | 1054.881 → 924.986 | 1084.127 → 956.490 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W1-500 | 1013.892 | 845.761 | 1.199× | -12,683,952 | 1025.281 → 856.924 | 1008.482 → 834.719 | 1025.281 → 856.924 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W1-5000 | 1020.257 | 842.355 | 1.211× | -28,939,792 | 1039.772 → 862.368 | 1005.080 → 840.184 | 1039.772 → 862.368 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W2-50 | 200.133 | 203.649 | 0.983× | -15,564,656 | 205.958 → 213.605 | 198.933 → 202.608 | 205.958 → 213.605 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W2-500 | 191.508 | 186.903 | 1.025× | -11,000,744 | 202.313 → 198.299 | 189.937 → 185.829 | 202.313 → 198.299 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W2-5000 | 190.548 | 184.059 | 1.035× | +19,572,984 | 192.357 → 195.387 | 189.801 → 182.876 | 192.357 → 195.387 | 7/7 |
| semantic | B (dense transient vector) | Node | W5 | 0.791 | 0.837 | 0.945× | +47,845 | 0.838 → 0.888 | 0.754 → 0.812 | 0.838 → 0.888 | 7/7 |
| semantic | B (dense transient vector) | Jolt | W1 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W2 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W3 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W1-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W1-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W1-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W2-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W2-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W2-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W5 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Dart | W1 | 1128.255 | 696.792 | 1.619× | — | 1144.876 → 708.272 | 1118.063 → 687.535 | 1144.876 → 708.272 | 7/7 |
| semantic | B (dense transient vector) | Dart | W2 | 233.935 | 157.892 | 1.482× | — | 252.922 → 158.400 | 232.063 → 157.278 | 252.922 → 158.400 | 7/7 |
| semantic | B (dense transient vector) | Dart | W3 | 92.489 | 64.397 | 1.436× | — | 97.912 → 65.437 | 91.746 → 64.047 | 97.912 → 65.437 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W1-50 | 1224.558 | 801.989 | 1.527× | — | 1235.711 → 837.209 | 1214.065 → 796.109 | 1235.711 → 837.209 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W1-500 | 1158.732 | 717.970 | 1.614× | — | 1166.219 → 732.918 | 1149.987 → 715.914 | 1166.219 → 732.918 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W1-5000 | 1160.737 | 706.235 | 1.644× | — | 1162.708 → 735.155 | 1141.190 → 703.537 | 1162.708 → 735.155 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W2-50 | 250.587 | 176.797 | 1.417× | — | 264.293 → 177.576 | 250.184 → 175.810 | 264.293 → 177.576 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W2-500 | 244.096 | 160.446 | 1.521× | — | 255.683 → 160.968 | 237.010 → 159.735 | 255.683 → 160.968 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W2-5000 | 237.904 | 159.117 | 1.495× | — | 249.601 → 166.637 | 235.142 → 158.531 | 249.601 → 166.637 | 7/7 |
| semantic | B (dense transient vector) | Dart | W5 | 1.466 | 1.222 | 1.200× | — | 1.940 → 2.184 | 0.977 → 0.893 | 1.940 → 2.184 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W1 | 592.265 | 247.074 | 2.397× | -813,606,624 | 607.263 → 249.088 | 588.377 → 243.750 | 607.263 → 249.088 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W2 | 139.634 | 59.933 | 2.330× | -192,897,136 | 140.288 → 71.688 | 139.439 → 59.013 | 140.288 → 71.688 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W3 | 53.991 | 23.730 | 2.275× | -71,490,600 | 55.478 → 24.986 | 53.207 → 23.599 | 55.478 → 24.986 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W1-50 | 623.793 | 271.507 | 2.298× | -738,342,640 | 631.184 → 282.394 | 617.070 → 269.710 | 631.184 → 282.394 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W1-500 | 621.206 | 260.048 | 2.389× | -806,080,240 | 634.113 → 265.889 | 617.308 → 258.804 | 634.113 → 265.889 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W1-5000 | 620.287 | 256.784 | 2.416× | -812,854,000 | 648.419 → 270.231 | 615.752 → 255.793 | 648.419 → 270.231 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W2-50 | 144.635 | 64.598 | 2.239× | -177,133,552 | 157.408 → 66.325 | 143.169 → 64.330 | 157.408 → 66.325 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W2-500 | 143.817 | 60.945 | 2.360× | -191,322,880 | 145.415 → 62.297 | 143.490 → 60.686 | 145.415 → 62.297 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W2-5000 | 143.943 | 61.585 | 2.337× | -192,741,208 | 145.643 → 71.796 | 143.144 → 60.125 | 145.643 → 71.796 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W5 | 3.464 | 3.228 | 1.073× | -3,133,067 | 3.640 → 3.618 | 3.382 → 3.017 | 3.640 → 3.618 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W1 | 1654.651 | 662.454 | 2.498× | -7,691,560 | 1675.681 → 681.476 | 1616.601 → 659.318 | 1675.681 → 681.476 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W2 | 382.421 | 164.580 | 2.324× | -7,876,656 | 384.190 → 170.539 | 381.456 → 164.253 | 384.190 → 170.539 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W3 | 145.329 | 66.987 | 2.170× | +14,705,472 | 163.605 → 67.801 | 144.396 → 66.172 | 163.605 → 67.801 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W1-50 | 1703.248 | 729.875 | 2.334× | -18,489,984 | 1752.828 → 757.840 | 1695.970 → 723.778 | 1752.828 → 757.840 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W1-500 | 1728.992 | 660.452 | 2.618× | +17,587,472 | 1741.375 → 679.549 | 1702.610 → 656.834 | 1741.375 → 679.549 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W1-5000 | 1723.072 | 656.905 | 2.623× | +17,727,536 | 1953.323 → 676.365 | 1710.350 → 647.258 | 1953.323 → 676.365 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W2-50 | 404.623 | 176.607 | 2.291× | -25,842,032 | 409.727 → 178.088 | 401.806 → 174.619 | 409.727 → 178.088 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W2-500 | 408.230 | 161.182 | 2.533× | +5,664,840 | 443.323 → 163.258 | 405.477 → 159.941 | 443.323 → 163.258 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W2-5000 | 407.033 | 159.232 | 2.556× | -1,415,048 | 440.766 → 162.663 | 403.390 → 158.465 | 440.766 → 162.663 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W5 | 6.393 | 6.505 | 0.983× | +2,465,921 | 6.654 → 7.028 | 6.352 → 6.403 | 6.654 → 7.028 | 7/7 |
| debruijn.register | Transient registers and call stack | Jolt | W1 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W2 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W3 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W1-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W1-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W1-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W2-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W2-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W2-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W5 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Dart | W1 | 1751.531 | 584.849 | 2.995× | — | 1762.389 → 598.343 | 1735.846 → 581.406 | 1762.389 → 598.343 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W2 | 431.737 | 175.202 | 2.464× | — | 446.836 → 189.561 | 428.443 → 174.274 | 446.836 → 189.561 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W3 | 160.227 | 65.049 | 2.463× | — | 172.822 → 65.432 | 159.350 → 64.822 | 172.822 → 65.432 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W1-50 | 1765.483 | 643.526 | 2.743× | — | 1808.334 → 665.427 | 1755.291 → 641.798 | 1808.334 → 665.427 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W1-500 | 1772.188 | 605.039 | 2.929× | — | 1809.039 → 616.747 | 1754.835 → 604.102 | 1809.039 → 616.747 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W1-5000 | 1769.690 | 601.237 | 2.943× | — | 1797.012 → 609.913 | 1755.674 → 598.613 | 1797.012 → 609.913 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W2-50 | 434.376 | 188.589 | 2.303× | — | 450.617 → 189.456 | 432.719 → 186.332 | 450.617 → 189.456 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W2-500 | 436.431 | 177.674 | 2.456× | — | 464.865 → 183.820 | 432.334 → 176.636 | 464.865 → 183.820 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W2-5000 | 432.827 | 175.954 | 2.460× | — | 446.406 → 180.665 | 430.319 → 175.028 | 446.406 → 180.665 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W5 | 6.538 | 6.065 | 1.078× | — | 10.688 → 9.432 | 5.834 → 5.806 | 10.688 → 9.432 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W1 | 708.347 | 245.727 | 2.883× | -841,606,816 | 723.714 → 248.945 | 705.771 → 243.701 | 723.714 → 248.945 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W2 | 150.585 | 48.970 | 3.075× | -222,045,048 | 159.806 → 58.275 | 145.375 → 48.623 | 159.806 → 58.275 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W3 | 55.314 | 19.935 | 2.775× | -71,330,816 | 56.861 → 20.293 | 55.204 → 19.785 | 56.861 → 20.293 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W1-50 | 760.630 | 299.475 | 2.540× | -697,526,832 | 772.867 → 305.530 | 756.811 → 295.799 | 772.867 → 305.530 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W1-500 | 761.276 | 265.740 | 2.865× | -827,198,832 | 814.817 → 276.573 | 758.666 → 264.170 | 814.817 → 276.573 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W1-5000 | 786.816 | 260.481 | 3.021× | -840,166,032 | 834.162 → 274.925 | 774.150 → 259.814 | 834.162 → 274.925 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W2-50 | 156.322 | 60.089 | 2.602× | -192,267,408 | 157.175 → 61.480 | 155.002 → 59.566 | 157.175 → 61.480 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W2-500 | 159.970 | 52.196 | 3.065× | -219,069,168 | 169.365 → 53.243 | 155.443 → 51.597 | 169.365 → 53.243 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W2-5000 | 155.426 | 52.233 | 2.976× | -221,749,032 | 167.648 → 55.627 | 153.948 → 51.221 | 167.648 → 55.627 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W5 | 0.454 | 0.603 | 0.753× | -19,768 | 0.490 → 0.893 | 0.434 → 0.545 | 0.490 → 0.893 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W1 | 2062.948 | 644.691 | 3.200× | -12,620,640 | 2112.130 → 729.672 | 2031.977 → 619.380 | 2112.130 → 729.672 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W2 | 430.003 | 125.441 | 3.428× | -1,334,288 | 435.142 → 142.776 | 427.224 → 124.398 | 435.142 → 142.776 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W3 | 165.037 | 48.852 | 3.378× | -4,486,792 | 168.017 → 49.954 | 162.530 → 48.376 | 168.017 → 49.954 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W1-50 | 2221.769 | 719.784 | 3.087× | +9,655,680 | 2245.985 → 745.133 | 2203.781 → 716.507 | 2245.985 → 745.133 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W1-500 | 2214.844 | 621.274 | 3.565× | +2,418,664 | 2230.130 → 653.848 | 2199.662 → 614.695 | 2230.130 → 653.848 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W1-5000 | 2206.568 | 623.273 | 3.540× | +13,547,016 | 2223.484 → 641.803 | 2196.431 → 612.846 | 2223.484 → 641.803 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W2-50 | 464.194 | 154.749 | 3.000× | +23,049,104 | 468.232 → 169.213 | 461.742 → 153.434 | 468.232 → 169.213 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W2-500 | 464.315 | 123.727 | 3.753× | +1,308,896 | 476.921 → 125.505 | 459.073 → 123.144 | 476.921 → 125.505 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W2-5000 | 465.627 | 120.342 | 3.869× | +22,392,008 | 468.872 → 122.085 | 462.288 → 119.433 | 468.872 → 122.085 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W5 | 0.837 | 0.865 | 0.967× | -403,213 | 0.936 → 1.757 | 0.770 → 0.783 | 0.936 → 1.757 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Jolt | W1 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W2 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W3 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W1-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W1-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W1-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W2-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W2-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W2-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W5 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Dart | W1 | 1877.686 | 523.531 | 3.587× | — | 1883.468 → 560.446 | 1864.939 → 507.441 | 1883.468 → 560.446 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W2 | 397.012 | 97.628 | 4.067× | — | 412.034 → 98.661 | 395.262 → 97.125 | 412.034 → 98.661 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W3 | 145.853 | 41.470 | 3.517× | — | 146.611 → 42.511 | 145.386 → 41.080 | 146.611 → 42.511 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W1-50 | 1964.416 | 590.524 | 3.327× | — | 1974.335 → 603.741 | 1940.723 → 589.137 | 1974.335 → 603.741 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W1-500 | 1933.746 | 518.712 | 3.728× | — | 1976.485 → 575.886 | 1927.708 → 516.473 | 1976.485 → 575.886 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W1-5000 | 1944.576 | 510.608 | 3.808× | — | 1958.794 → 527.471 | 1931.793 → 508.606 | 1958.794 → 527.471 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W2-50 | 409.656 | 113.804 | 3.600× | — | 419.704 → 114.432 | 408.218 → 113.543 | 419.704 → 114.432 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W2-500 | 411.419 | 97.992 | 4.198× | — | 473.598 → 98.915 | 408.185 → 96.923 | 473.598 → 98.915 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W2-5000 | 408.955 | 95.278 | 4.292× | — | 420.234 → 95.351 | 406.796 → 94.933 | 420.234 → 95.351 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W5 | 0.785 | 1.350 | 0.582× | — | 1.050 → 1.933 | 0.749 → 0.949 | 1.050 → 1.933 | 7/7 |

## Focused verification

Each command ran in a fresh foreground process for one namespace. The output below preserves the result lines. Full logs and shell commands are in the corresponding variant directories.

### Semantic A

`timeout -k 10s 150s /Users/sto/workspace/datomworld-yinvm-transient/build/tools/jolt/bin/jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yin.vm.continuation-invoke-test`

```text
LOAD-FAILURE yin.vm.continuation-invoke-test -- Syntax error macroexpanding at (dao/host/hash.jolt:81:1).
SUMMARY {:namespaces 1, :load-failures 1, :tests 0, :assertions 0, :pass 0, :fail 0, :error 0}
exit=1
```

`timeout -k 10s 150s /Users/sto/workspace/datomworld-yinvm-transient/build/tools/jolt/bin/jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yin.vm.debruijn-test`

```text
LOAD-FAILURE yin.vm.debruijn-test -- Syntax error macroexpanding at (dao/host/hash.jolt:81:1).
SUMMARY {:namespaces 1, :load-failures 1, :tests 0, :assertions 0, :pass 0, :fail 0, :error 0}
exit=1
```

`timeout -k 10s 150s /Users/sto/workspace/datomworld-yinvm-transient/build/tools/jolt/bin/jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yin.vm.parity-test`

```text
LOAD-FAILURE yin.vm.parity-test -- Syntax error macroexpanding at (dao/host/hash.jolt:81:1).
SUMMARY {:namespaces 1, :load-failures 1, :tests 0, :assertions 0, :pass 0, :fail 0, :error 0}
exit=1
```

`timeout -k 10s 150s /Users/sto/workspace/datomworld-yinvm-transient/build/tools/jolt/bin/jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yin.vm.semantic-engine-test`

```text
LOAD-FAILURE yin.vm.semantic-engine-test -- Syntax error macroexpanding at (dao/host/hash.jolt:81:1).
SUMMARY {:namespaces 1, :load-failures 1, :tests 0, :assertions 0, :pass 0, :fail 0, :error 0}
exit=1
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.continuation-invoke-test`

```text
Testing yin.vm.continuation-invoke-test
Ran 5 tests containing 24 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.debruijn-test`

```text
Testing yin.vm.debruijn-test
Ran 79 tests containing 358 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.parity-test`

```text
Testing yin.vm.parity-test
Ran 5 tests containing 60 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.semantic-engine-test`

```text
Testing yin.vm.semantic-engine-test
Ran 9 tests containing 26 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.store-write-audit-test`

```text
Testing yin.vm.store-write-audit-test
Ran 3 tests containing 129 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 120s clojure -Sdeps \{:aliases\ \{:local-bench\ \{:extra-paths\ \[\"target/bench/source\"\ \"test\"\]\}\}\} -J-Xms512m -J-Xmx2g -M:local-bench -m yin.vm.bench-runner semantic verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY semantic step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```

`timeout -k 10s 90s node --stack-size=6144 target/bench/node-runner.js semantic verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY semantic step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```

`timeout -k 10s 90s /Users/sto/.local/share/mise/installs/flutter/3.47.8-stable/bin/cache/dart-sdk/bin/dart --packages=.dart_tool/package_config.json target/bench/dart_entry.dart semantic verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY semantic step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```


### Semantic B

`timeout -k 10s 210s bb src/dev/cljd_agg.clj --only yin.vm.semantic-engine-test`

```text
Running 1 test files in 1 shards
00:00 +0: loading /Users/sto/workspace/datomworld-yinvm-transient/build/cljd-agg/shard_0_test.dart
00:00 +0 -1: loading /Users/sto/workspace/datomworld-yinvm-transient/build/cljd-agg/shard_0_test.dart [E]
  Failed to load "/Users/sto/workspace/datomworld-yinvm-transient/build/cljd-agg/shard_0_test.dart": Failed to create server socket (OS Error: Operation not permitted, errno = 1), address = 127.0.0.1, port = 0
  dart:io-patch/socket_patch.dart 1248:7                           _NativeSocket.bind
  ===== asynchronous gap ===========================
  dart:io-patch/socket_patch.dart 2195:12                          _RawServerSocket.bind.<fn>
  ===== asynchronous gap ===========================
  dart:io-patch/socket_patch.dart 2515:12                          _ServerSocket.bind.<fn>
  ===== asynchronous gap ===========================
  dart:_http/http_impl.dart 3479:24                                _HttpServer.bind.<fn>
  ===== asynchronous gap ===========================
  package:flutter_tools/src/test/flutter_tester_device.dart 89:15  FlutterTesterTestDevice.start
  ===== asynchronous gap ===========================
  package:flutter_tools/src/test/flutter_platform.dart 679:51      FlutterPlatform._startTest.<fn>
  ===== asynchronous gap ===========================
  package:flutter_tools/src/base/async_guard.dart 108:24           asyncGuard.<fn>

00:00 +0 -1: Some tests failed.

Failing tests:
  /Users/sto/workspace/datomworld-yinvm-transient/build/cljd-agg/shard_0_test.dart: loading /Users/sto/workspace/datomworld-yinvm-transient/build/cljd-agg/shard_0_test.dart
exit=1
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.continuation-invoke-test`

```text
Testing yin.vm.continuation-invoke-test
Ran 5 tests containing 24 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.semantic.effects-test`

```text
Testing yin.vm.semantic.effects-test
Ran 42 tests containing 237 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.semantic.vm-test`

```text
Testing yin.vm.semantic.vm-test
Ran 30 tests containing 352 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.store-write-audit-test`

```text
Testing yin.vm.store-write-audit-test
Ran 3 tests containing 129 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 180s clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge \{:autorun\ false\ :ns-regexp\ \"\^yin\[.\]vm\[.\]semantic-engine-test\$\"\}`

```text
[:test] Build completed. (121 files, 120 compiled, 0 warnings, 6.00s)
exit=0
```

`timeout -k 10s 240s bb build:yin-repl-node`

```text
[:yin-repl] Build completed. (278 files, 277 compiled, 0 warnings, 9.67s)
exit=0
```

`timeout -k 10s 150s node target/node-tests.js --test=yin.vm.semantic-engine-test`

```text
Testing yin.vm.semantic-engine-test
Ran 9 tests containing 26 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 120s clojure -Sdeps \{:aliases\ \{:local-bench\ \{:extra-paths\ \[\"target/bench/source\"\ \"test\"\]\}\}\} -J-Xms512m -J-Xmx2g -M:local-bench -m yin.vm.bench-runner semantic verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY semantic step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```

`timeout -k 10s 90s node --stack-size=6144 target/bench/node-runner.js semantic verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY semantic step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```

`timeout -k 10s 90s /Users/sto/.local/share/mise/installs/flutter/3.47.8-stable/bin/cache/dart-sdk/bin/dart --packages=.dart_tool/package_config.json target/bench/dart_entry.dart semantic verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY semantic step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```


### De Bruijn register

`timeout -k 10s 150s clojure -M:test -n yin.vm.continuation-invoke-test`

```text
Testing yin.vm.continuation-invoke-test
Ran 5 tests containing 24 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.debruijn-test`

```text
Testing yin.vm.debruijn-test
Ran 79 tests containing 358 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.debruijn.register-test`

```text
Testing yin.vm.debruijn.register-test
Ran 29 tests containing 116 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.store-write-audit-test`

```text
Testing yin.vm.store-write-audit-test
Ran 3 tests containing 129 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 180s clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge \{:autorun\ false\ :ns-regexp\ \"\^yin\[.\]vm\[.\]debruijn\[.\]register-test\$\"\}`

```text
[:test] Build completed. (149 files, 42 compiled, 0 warnings, 3.72s)
exit=0
```

`timeout -k 10s 150s node target/node-tests.js --test=yin.vm.debruijn.register-test`

```text
Testing yin.vm.debruijn.register-test
Ran 29 tests containing 116 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 120s clojure -Sdeps \{:aliases\ \{:local-bench\ \{:extra-paths\ \[\"target/bench/source\"\ \"test\"\]\}\}\} -J-Xms512m -J-Xmx2g -M:local-bench -m yin.vm.bench-candidate register verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY register step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```

`timeout -k 10s 90s node --stack-size=6144 target/bench/node-runner.js register verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY register step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```

`timeout -k 10s 90s /Users/sto/.local/share/mise/installs/flutter/3.47.8-stable/bin/cache/dart-sdk/bin/dart --packages=.dart_tool/package_config.json target/bench/dart_candidate.dart register verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY register step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```


### De Bruijn stack

`timeout -k 10s 150s clojure -M:test -n yin.vm.continuation-invoke-test`

```text
Testing yin.vm.continuation-invoke-test
Ran 5 tests containing 24 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.debruijn.stack-effects-test`

```text
Testing yin.vm.debruijn.stack-effects-test
Ran 30 tests containing 203 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.debruijn.stack-test`

```text
Testing yin.vm.debruijn.stack-test
Ran 14 tests containing 23 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 150s clojure -M:test -n yin.vm.store-write-audit-test`

```text
Testing yin.vm.store-write-audit-test
Ran 3 tests containing 129 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 180s clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge \{:autorun\ false\ :ns-regexp\ \"\^yin\[.\]vm\[.\]debruijn\[.\]stack-effects-test\$\"\}`

```text
[:test] Build completed. (156 files, 4 compiled, 0 warnings, 2.40s)
exit=0
```

`timeout -k 10s 150s node target/node-tests.js --test=yin.vm.debruijn.stack-effects-test`

```text
Testing yin.vm.debruijn.stack-effects-test
Ran 30 tests containing 203 assertions.
0 failures, 0 errors.
exit=0
```

`timeout -k 10s 120s clojure -Sdeps \{:aliases\ \{:local-bench\ \{:extra-paths\ \[\"target/bench/source\"\ \"test\"\]\}\}\} -J-Xms512m -J-Xmx2g -M:local-bench -m yin.vm.bench-candidate stack verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY stack step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```

`timeout -k 10s 90s node --stack-size=6144 target/bench/node-runner.js stack verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY stack step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```

`timeout -k 10s 90s /Users/sto/.local/share/mise/installs/flutter/3.47.8-stable/bin/cache/dart-sdk/bin/dart --packages=.dart_tool/package_config.json target/bench/dart_candidate.dart stack verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY stack step/run/fuel, wait-set and multi-shot parity, bounded tail depth
exit=0
```

### Standalone Jolt collection probe

`timeout -k 5s 60s "$JOLT_HOME/bin/jolt" -Srepro -M:jolt -e "$(cat target/bench/probe-expression.edn)"`

```text
:transient-operations [15 nil :missing :c 2 [:c :b] 17] :select-keys {15 15, :present-nil nil}
exit=0
```

### Retained harness on the restored baseline

`timeout -k 5s 75s clojure -M:kondo --lint test/yin/vm/bench_runner.cljc`

```text
Loading initial Timbre config from: :default
linting took 330ms, errors: 0, warnings: 0

exit=0
```

`timeout -k 10s 150s clojure -Sdeps \{:aliases\ \{:local-bench\ \{:extra-paths\ \[\"test\"\]\}\}\} -J-Xms512m -J-Xmx2g -M:local-bench -m yin.vm.bench-runner all verify`

```text
Loading initial Timbre config from: :default
WARNING: load already refers to: #'clojure.core/load in namespace: yin.vm.encoder, being replaced by: #'yin.vm.encoder/load
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY semantic step/run/fuel, wait-set and multi-shot parity, bounded tail depth
VERIFY register step/run/fuel, wait-set and multi-shot parity, bounded tail depth
VERIFY stack step/run/fuel, wait-set and multi-shot parity, bounded tail depth

exit=0
```

`timeout -k 10s 90s node --stack-size=6144 target/bench/node-runner.js all verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY semantic step/run/fuel, wait-set and multi-shot parity, bounded tail depth
VERIFY register step/run/fuel, wait-set and multi-shot parity, bounded tail depth
VERIFY stack step/run/fuel, wait-set and multi-shot parity, bounded tail depth

exit=0
```

`timeout -k 10s 90s /Users/sto/.local/share/mise/installs/flutter/3.47.8-stable/bin/cache/dart-sdk/bin/dart --packages=.dart_tool/package_config.json test/bench/yin_vm_transient.dart all verify`

```text
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY semantic step/run/fuel, wait-set and multi-shot parity, bounded tail depth
VERIFY register step/run/fuel, wait-set and multi-shot parity, bounded tail depth
VERIFY stack step/run/fuel, wait-set and multi-shot parity, bounded tail depth

exit=0
```

