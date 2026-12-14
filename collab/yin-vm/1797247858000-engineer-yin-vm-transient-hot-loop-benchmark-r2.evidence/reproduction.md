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

The Dart commands use an already resolved Flutter package graph. This worktree's offline wrapper is `target/bench/flutter-bin/flutter` and its warmed writable Pub cache is `target/bench/pub-cache`. The focused Dart run reached `flutter test`, then the sandbox denied binding 127.0.0.1 on a dynamic port before the test started. The direct Dart benchmark and verification processes ran successfully. The Jolt VM benchmark and all four focused VM namespaces were blocked by the missing native wrapper. The standalone Jolt transient probe ran successfully. The four-runtime subsystem suite remains with the orchestrator.

For the original baseline commands, see `target/bench/before/*.command`. For the Dart compiler recovery, see `target/bench/before/dart-retry/dart-compile.command` and `target/bench/before/dart-retry/dart-compile.log`. The raw JVM baseline, Node baseline, and recovered Dart baseline each contain 210 sampled workload invocations. Each measured candidate runtime contains 70 samples.
