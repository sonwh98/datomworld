Completed-GMT: 2026-12-19 04:25:29 GMT
Completed-Local: 2026-12-19 11:25:29 +0700 (Indochina Time)
Coding-Agent: Codex
Session-ID: 01a28c34-74f9-7323-8466-d3dc8ba341ec
# Sharded CLJS and CLJD lane study

Recommend one Shadow compile with a bounded pool of Node processes for the fast CLJS lane. Use four workers as the initial shared-host default and allow eight when Jupiter has headroom. Both worker counts covered the full current-master bundle with matching test outcomes. Keep a single Flutter invocation for CLJD, which already schedules its generated shards concurrently.

## Serial CLJS baseline on Jupiter

| Run | Revision | Chain wall | Shadow test build including Node | Namespaces | Tests | Assertions | Test verdict |
|---|---|---:|---:|---:|---:|---:|---|
| Chain5 Wave A | `3e83f56e` | 12,720 s (3:32:00) | 12,694.49 s | 324 | 5,549 | 314,697 | 0 failures, 0 errors |
| Chain5 perf | `23b31b99` | 10,459 s (2:54:19) | 10,433.86 s | 318 | 5,345 | 311,576 | 1 failure, 0 errors |
| Chain6 Wave D1 | `c2878486` | 16,606 s (4:36:46) | 16,580.71 s | 339 | 5,777 | 316,284 | 1 failure, 0 errors |

Evidence is in `~/ci/logs/{chain5,chain6}-summary.txt` and the corresponding `{wave-a-gates,perf-gates,d1-gates}/cljs.log` files. All three chain steps recorded shell rc 0. Perf and D1 both failed `dao.postgraphics.web.p1-mesh-test/candidate-mesh-browser-readback` with `spawn google-chrome ENOENT`. Treat the test summary and process exit as independent checks. Inspecting Shadow 3.3.5 showed that its direct Node CLI exits according to the ClojureScript test report. The Shadow compile target waits for that Node child and stores the exit status in build state. The chain shell result demonstrates the existing compile-and-autorun path did not propagate this failure.

Each full Shadow build line is emitted **after** Node returns. It includes compilation, bundle flush, and Node execution. The chain-minus-build remainder is 25.1–25.5 s across the three runs and includes the REPL build, discovery, and launcher overhead. Shadow reported 5.11 s (Wave A), 4.83 s (perf), and 4.76 s (D1) for the REPL build itself. The scoped `sub-cljs.log` runs cover 621 tests and report 56.17/62.39/71.29 s for Wave A/perf/D1, including their own Node execution.

Historical logs have no timestamp at the full build-to-Node boundary. The scratch compile-only control is 43.15 s at `dfedabdce` with 5,893,644 KiB peak compiler RSS. The earlier D1 control is 49.60 s with 6,430,388 KiB peak RSS after clearing the test build output. Using 43–50 s as a proxy puts serial Node startup plus execution at approximately 12,645–12,652 s for Wave A, 10,384–10,391 s for perf, and 16,531–16,538 s for D1. These are estimates across revisions and cache states. Roughly 99% of the chain wall is in Node. On current master the discovery gate took 0.16 s, the warm REPL prerequisites took 19.03 s, and the bundle inventory took 13.43 s. The inventory process peaked at 1,567,228 KiB before executing any tests.

## Design comparison

| Design | Mechanism | Cost and decision |
|---|---|---|
| A. One CLJS build, multiple Node processes | Compile `:test` once with `--config-merge '{:autorun false}'`. Enumerate the emitted runner with `node target/node-tests.js --list`. Pass one literal `--test=ns1,ns2` argument per worker. The same flag accepts fully qualified test vars. | One compiler JVM and one artifact set. Each Node worker loads the full bundle, so startup and RSS are replicated. Use one whole namespace per assignment to keep its fixtures together. This is the CLJS candidate. |
| B. Multiple subsystem builds | `test:sub:cljs` uses `:ns-regexp` as a compile-time entry filter. Separate build IDs/cache paths, `:output-to`, and `:output-dir` are required for concurrent builds. Generate ANTLR and REPL artifacts once. Validate actual runtime coverage because test dependencies and cache history can affect the compiled inventory. | More JVM memory and duplicated compile work. The full compiler used about 5.6–6.1 GiB RSS, so eight full-sized compilers would use about 45–49 GiB before any Node worker or native overhead. Scoped compiler RSS was not measured. B could reduce Node bundle size, but adds build and coverage complexity to a lane whose wall is dominated by execution. |
| C. CLJD aggregated Flutter shards | `cljd_agg.clj` emits up to eight size-balanced files and already passes `--concurrency <shard count>` with every shard path to **one** `flutter test`. | Keep one Flutter process per clone. `dart_shard.clj` records an existing race in the project-wide `build/test_cache` when separate Flutter invocations target one project. Improve shard balance using runtime estimates before considering separate project copies. |

Shadow groups selected vars by namespace, sorts namespaces, and applies the namespace's existing once/each fixtures in both the default and the selected paths. `--test` silently ignores unknown symbols, so compare the planned and executed namespace multisets and require a complete summary from each child. The existing `src/dev/node_shard.clj` contains useful selector and scheduler precedent. It is a nightly runner that forces `DATOM_SLOW_TESTS=1`, so the fast lane should preserve the regular `test:cljs` guard setting instead. Keep the 6 MiB V8 stack used by the normal test build. Build the Node REPL once and retain the Dart peer when the chain already built it. The benchmark reused the scratch peer built at D1, so the current-master numbers include a same-host peer from the earlier revision.

Separate Node processes isolate JS globals and in-process redefinitions. The WS cross-node test binds port 0 and learns the assigned port, and the TypeScript corpus code uses read-only fixture data and namespace-local delays. Those checks cover representative hot tests only. External children, fixed ports, paths, and project caches require a focused recheck if the sharded failure signature changes. Record guard SKIPs and prerequisite-dependent SKIPs along with test and assertion totals. A guarded test still contributes to the reported test count.

## CLJD evidence

| Historical lane | Generated files | Flutter shards | Chain CLJD wall | Flutter reporter wall | Passed |
|---|---:|---:|---:|---:|---:|
| Wave A | 318 | 8 | 2,630 s | 1,897 s | 5,393 |
| Perf | 311 | 8 | 2,508 s | 1,783 s | 5,188 |
| D1 | 332 | 8 | 3,294 s | 2,570 s | 5,620 |

Wall remaining outside the Flutter reporter is 733 s, 725 s, and 724 s respectively. It includes the peer build, ClojureDart compilation, package resolution, and launch overhead. In the perf reporter, per-file first and last event times were shard 0 `00:00–08:07`, 1 `00:14–08:12`, 2 `00:53–06:08`, 3 `00:39–07:49`, 4 `05:37–25:52`, 5 `01:01–29:43`, 6 `00:59–06:11`, and 7 `01:13–11:33`. These are visible activity windows, with load and teardown time unobserved. Their overlap proves Flutter was already running shards concurrently. The scratch clone lacked generated Dart test shards. A new compile and repeat would duplicate existing concurrency and add a full CLJD lane, so this study used the chain data for C.

## Chain integration

- Add a fast CLJS entry point in a follow-up change, for example `bb test:cljs-sharded --workers 4` with `CLJS_WORKERS` as the chain override. Keep the serial entry point for matched qualification and focused replays. Use an immutable log directory for each run and record the commit, inventory, plan, child timings/RSS, test/assertion/failure/error totals, and the aggregate exit code.
- Hold the existing one-lane-per-host slot across prerequisite build, inventory, and all Node children. Run discovery and REPL build once, then hand the same immutable bundle to the workers. Stagger separate CLJS and CLJD lanes and keep each chain's peer and ANTLR build sequencing. Keep `DATOM_SLOW_TESTS` unset for fast CI. Treat 8 as a Jupiter ceiling, with a starting admission budget of at least `12 GiB + 4 GiB × workers` available and load1 no higher than 16. This is an admission estimate. Size from observed peak aggregate process RSS and children, and reduce the worker count for other tenants.
- Use the emitted inventory as selection authority and reject an empty plan, duplicate or missing namespaces, absent summaries, parity mismatches against a matched baseline, and any nonzero child exit or reported failure/error. Keep the chain's numeric rc and DONE-recording contract. A DONE marker means completion. The lane result must come from the verdict and aggregate rc.
- Qualify on the same commit, toolchain, peer, and browser prerequisites with one serial run and one full sharded run. Compare per-namespace counts and failure signatures as well as aggregate tests, assertions, and guard SKIPs. Keep this wrapper opt-in until that check is green. For Dart, keep one Flutter invocation and expose its existing concurrency through `CLJD_CONCURRENCY` if a host needs a lower ceiling on simultaneous isolates.

## Scratch measurements

Jupiter's `chain5.DONE` existed. Initial load1/load5/load15 was 0.46/2.01/1.35 and `MemAvailable` was 59 GiB. The existing clone contained a detached D1 checkout, prior logs, a generated Flutter metadata change, and untracked prototype scripts. The study preserved that evidence and moved the scratch checkout to current master, `dfedabdceda44c5992ea7ece2367c7a44ccc334c`. All scripts and test artifacts are in `~/ci/datomworld-shard-proto`. No commits were created.

| Execution on Jupiter | Workers | Node wall | Namespaces | Registered vars | Reported tests | Reported assertions | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| Recovered run on earlier bundle | 4 | 4,761 s | 338 | 5,705 | 5,748 | 316,081 | One browser failure, wrapper rc 1 |
| Current master | 8 | 2,500.129 s | 339 | 5,739 | 5,782 | 316,318 | 1 historical browser failure, wrapper rc 1 |
| Current master | 4 | 2,954.232 s | 339 | 5,739 | 5,782 | 316,318 | 1 historical browser failure, wrapper rc 1 |

All 338 planned namespaces appeared once in the recovered run. Its summary printed the delta with the opposite sign. The actual difference is +43 reported tests relative to the inventory, entirely in shard 3. The historical D1 bundle lists 5,734 registered vars and the chain reports 5,777 tests, also +43. Current master has the same 339 namespaces as D1 with five additional registered vars. A difference from chain5 is expected given its smaller namespace inventory.

The two-namespace failure probe used a separate output tree. The healthy shard exited 0, the deliberate `shard-proto-r3-broken-test/forced-failure` exited 1, and the wrapper returned 1 with both namespaces present and exactly two tests, two assertions, one failure, and zero errors. Node execution wall was 0.157 s. Both scratch test files were removed and the full runner entry-point checksum stayed unchanged.

The current-master eight-worker run uses count-balanced assignments because the recovered logger wrote every timestamp for each old shard at completion. The four-worker run uses namespace event durations measured by the eight-worker run. Its four estimated work totals are each about 3,118 s. Evidence is under `out/r3/` in the scratch clone.

| Workers | Node wall plus measured setup | Peak sampled load1 | Minimum available host RAM | Peak sampled aggregate Node RSS | Peak per-worker GNU time RSS |
|---|---:|---:|---:|---:|---:|
| 4 | 3,030.002 s | 5.77 | 47.09 GiB | 12.36 GiB | 3,624,592 KiB |
| 8 | 2,575.899 s | 10.91 | 38.96 GiB | 20.50 GiB | 3,682,800 KiB |

Setup adds 75.77 s from the separately timed discovery, REPL, compile, and inventory stages. RSS samples include the Node shard workers. Minimum available RAM also reflects the OS, other tenants, and test subprocesses. Both runs covered all 339 namespaces exactly once and matched at 5,782 tests, 316,318 assertions, 204 slow-guard skips, seven other skip lines, one missing-Chrome failure, and zero errors. The four-worker wrapper enforced the eight-worker test total. Its per-namespace counters also sum to 5,782.

N=8 reported +437 tests compared with chain5 perf, +233 compared with Wave A, and +5 compared with D1. The latter difference matches the inventory change from 5,734 to 5,739 registered vars. Both D1 and current master show 43 more reported test executions than registered vars. In N=8 the entire difference was in one shard, which reported 639 tests for 596 registered vars. The other seven matched their own inventory counts. In N=4 the per-namespace counter measured 89 executions for 46 vars in `dao.stream.remote-channel-test`. Its `the-suite-over-cbor` test calls 43 codec-neutral tests again under a second profile and restores the default in `finally`. The test is unchanged from D1. This accounts for the +43 and illustrates why a shard should preserve whole namespaces. A serial current-master execution was not measured.

The eight-worker timing trace was dominated by `yang.clojure-collection-order-test` at 1,489.666 s, `yin.vm.semantic.safepoint-harness-test` at 1,485.982 s, Python descriptor profile at 1,215.372 s, PHP descriptor profile at 1,068.262 s, and TypeScript descriptor profile at 791.647 s. These intervals span consecutive namespace boundaries, so they include boundary and reporter overhead. The fastest shard finished in 831.985 s and the last in 2,500.123 s.

## Comparison limits

The measured eight-worker execution was 1.18× as fast as the four-worker execution. These were one run per setting with different assignment strategies and the four-worker counter observer, so that ratio also reflects scheduling and measurement differences. With measured setup included, the four- and eight-worker runs used 29.0% and 24.6% of the chain5 perf wall. The historical serial runs used different revisions and cache states, so those percentages are comparisons against the recorded lane, without a same-build speedup claim. The full current-master timing excludes the earlier Dart peer build. The missing browser prerequisite kept both runs red. The forced assertion and the real browser error both reached the wrapper verdict.

Run evidence is in `out/r3/{study.log,n4,n8,probe,node-rss.tsv}` within the Jupiter scratch clone. The findings file is the only local deliverable.
