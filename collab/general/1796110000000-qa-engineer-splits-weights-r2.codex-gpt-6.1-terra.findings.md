# Slow weights refresh and lane clone hygiene

Run source: Jupiter `~/ci/nightly-results/20261202-1509/runs-ndjson.txt`, run-id `20261203-03`, 76 job rows, 2,059.67 serial-equivalent minutes. The receipt contains job times and var lists, not individual var times. Include shards 1/2/3/4 are 21.8/15.1/136.7/6.9 minutes, respectively; these differ from the dispatch's stated 136.7/90.8/130.8 for 1–3. `yin.repl.dht-process-test` returned rc=1 in the source; its 759 s can be shortened by failure. `dao.test-slow` had no row; its old 8 s is retained. Unlisted namespaces fall back to 500 s.

Measured namespace weights below are rounded sums of job seconds, including repeated JVM startup for sharded namespaces. Differences compare the previous table, not a measurement of improvement. Var estimates divide each observed job time equally among its vars: this preserves each old job's total but does not establish any var's duration. PHP e2e uses the existing var-shard path with up to 12 jobs, one per current var; include remains at four because there are only seven vars and the receipt does not resolve which member of its heavy pair dominates. Future individual-var measurements should replace these estimates.

12-worker LPT estimates: old table and old plan 124.5 min; new table and new plan 171.8 min. These are different models: the old table underestimated the actual run's 385.4-minute longest job. Replaying measured old job weights gives 385.4 min; splitting each PHP e2e group equally gives 171.8 min, before extra JVM startup costs. This is a scenario, not a measured speedup or upper bound: one indivisible var could account for nearly the entire prior group, and changed inventory or contention can alter timing.

Disposable lane clones are checked with `git status --porcelain --untracked-files=all`, reported when dirty, reset and cleaned, checked out to the pinned SHA, and checked again. Ignored caches remain. The primary clone is checked for dirt and pinned HEAD and is never reset by this path. Any preparation failure now stops fan-out. A disposable local origin/clone test verified cleanup of a modified tracked file and an untracked file.

## Weight deltas

| Namespace | Old s | New s | Δ s |
|---|---:|---:|---:|
| dao.space.dht-test | 48 | 51 | +3 |
| dao.star.driver-test | 15 | 12 | -3 |
| dao.test-slow | 8 | 8 | +0 |
| yang.call.exception-contract-test | 500 | 990 | +490 |
| yang.call.exception-source-test | 746 | 865 | +119 |
| yang.call.php-exception-test | 2501 | 2839 | +338 |
| yang.call.python-exception-test | 931 | 977 | +46 |
| yang.clojure.stream-eval-test | 33 | 34 | +1 |
| yang.php.antlr.e2e-test | 29887 | 60672 | +30785 |
| yang.php.antlr.generators-test | 358 | 424 | +66 |
| yang.php.antlr.include-test | 9130 | 10829 | +1699 |
| yang.python.antlr.c3-gate-parser-test | 1005 | 1070 | +65 |
| yang.python.antlr.c3-gate-test | 995 | 1072 | +77 |
| yang.python.antlr.dht-import-test | 134 | 551 | +417 |
| yang.python.antlr.e2e-c1-test | 768 | 837 | +69 |
| yang.python.antlr.e2e-c2-test | 1995 | 1941 | -54 |
| yang.python.antlr.e2e-test | 3109 | 3553 | +444 |
| yang.python.antlr.exception-call-test | 500 | 1015 | +515 |
| yang.python.antlr.float-address-test | 40 | 50 | +10 |
| yang.python.antlr.float-text-test | 8 | 9 | +1 |
| yang.python.antlr.import-test | 1187 | 1266 | +79 |
| yang.python.antlr.int-contract-test | 36 | 46 | +10 |
| yang.python.antlr.int-conv-test | 908 | 919 | +11 |
| yang.python.antlr.int-heap-test | 60 | 68 | +8 |
| yang.python.antlr.int-literal-test | 27 | 29 | +2 |
| yang.python.antlr.int-ops-parser-test | 717 | 813 | +96 |
| yang.python.antlr.int-ops-test | 703 | 804 | +101 |
| yang.python.antlr.linked-prelude-test | 316 | 361 | +45 |
| yang.python.antlr.linked-safepoint-test | 412 | 489 | +77 |
| yang.python.antlr.prelude-parity-test | 136 | 153 | +17 |
| yang.python.antlr.publication-test | 176 | 200 | +24 |
| yang.python.antlr.safepoint-test | 904 | 903 | -1 |
| yang.python.antlr.siteset-test | 349 | 384 | +35 |
| yang.typescript.antlr.class-prelude-test | 112 | 129 | +17 |
| yang.typescript.antlr.corpus-test | 8959 | 11114 | +2155 |
| yang.typescript.antlr.e2e-test | 2754 | 2864 | +110 |
| yang.typescript.antlr.linked-prelude-test | 298 | 302 | +4 |
| yang.typescript.antlr.lower-test | 575 | 661 | +86 |
| yang.typescript.antlr.object-e2e-test | 2271 | 2254 | -17 |
| yang.typescript.antlr.prelude-parity-test | 85 | 89 | +4 |
| yang.typescript.antlr.prelude-test | 52 | 57 | +5 |
| yang.typescript.antlr.safepoint-test | 270 | 293 | +23 |
| yang.typescript.antlr.source-call-test | 761 | 804 | +43 |
| yang.typescript.antlr.string-forms-test | 49 | 52 | +3 |
| yin.repl.ast-query-e2e-test | 38 | 42 | +4 |
| yin.repl.dht-head-test | 56 | 64 | +8 |
| yin.repl.dht-process-test | 738 | 759 | +21 |
| yin.repl.dht-test | 101 | 105 | +4 |
| yin.repl.main-test | 104 | 122 | +18 |
| yin.repl.python-antlr-test | 1457 | 1576 | +119 |
| yin.repl.query-test | 84 | 96 | +12 |
| yin.vm.linker-test | 83 | 90 | +7 |
| yin.vm.linker.cross-host-transfer-test | 69 | 79 | +10 |
| yin.vm.linker.dht-end-to-end-test | 30 | 34 | +4 |
| yin.vm.semantic.derive-test | 362 | 404 | +42 |
| yin.vm.semantic.safepoint-harness-test | 5078 | 6193 | +1115 |
| yin.vm.semantic.scan-test | 183 | 194 | +11 |
| yin.vm.ucf.compose-rows-test | 13 | 15 | +2 |
| yin.vm.ucf.holder.driver-test | 20 | 23 | +3 |
| yin.vm.ucf.rows-test | 91 | 105 | +14 |
| yin.vm.ucf.stage-e-process-test | 698 | 774 | +76 |
| yin.vm.ucf.stage-e-rows-test | 51 | 57 | +6 |

## Verification and return codes

- SSH read of source NDJSON: rc=0.
- `bb gen:antlr`: rc=0. Initial slow plan rc=1 (untrusted mise configuration); `mise trust` rc=0; rerun `NIGHTLY_SLOW_VAR_SHARDS=1 bb src/dev/nightly.clj --list-slow .` rc=0, 84 jobs. Old-driver dry plan rc=0, 76 jobs. The plans have the same 61 namespaces and the same var multisets, including all 12 PHP e2e vars exactly once (comparison rc=0).
- Initial quick plan invocation without `-cp src/dev`: rc=1, missing namespace. Next attempt during ANTLR generation: rc=1, discovery failed. `bb -cp src/dev -m quick-sharded --list` after generation: rc=0; selected/covered 387, no missing, unexpected, or duplicated namespaces; PHP quick vars 23/23.
- `bb -cp src/dev -m quick-sharded-test`: initial rc=1 because `target/` did not exist; after creating it, rc=0, 9 tests, 141 assertions, 0 failures/errors.
- Disposable-clone hygiene exercise: initial fixture script rc=1 (expression typo), corrected exercise rc=0; tracked and untracked dirt removed and clean status verified. `git diff --check`: rc=0.
- Initial focused include shard: rc=1, `PhpLexer` absent before ANTLR generation. The post-generation rerun result is recorded below.
- Post-generation focused shard `clojure -M:test -i :slow -n yang.php.antlr.include-test -v yang.php.antlr.include-test/linked-profile-matches-bundled-test`: rc=0, 1 test, 3 assertions, 0 failures/errors. No full slow tier was run.
- First branch commit and push: rc=0; branch `fix/slow-weights-r2` published. Final findings update is a follow-up commit.

## Follow-up: generated dirt and fan-out gate

The previous cleanup paragraph describes the superseded implementation. Both primary and secondary clones now use the same NUL-delimited Git status check. Unstaged changes to the explicitly listed `.flutter-plugins-dependencies` and `test/yang/call/depth_probe.edn` are restored and logged as `regenerated dirt cleaned`. Other tracked changes (including staged changes) and untracked paths outside `build/`, `target*/`, `node_modules/`, `.clojuredart/`, and `lib/cljd-out/` refuse fan-out. Ignored paths are not enumerated by Git status. Known generated dirt is cleaned before primary checkout as well as before fan-out, so it cannot obstruct a pinned checkout; SHA and post-clean status are verified. Secondary clones are no longer blanket-reset or cleaned.

The requested prerequisite audit ran `gen:antlr`, `build:yin-repl-node`, `bootstrap:jolt`, `build:jolt-native`, and `build:yin-repl-peer` in this checkout. `git status --short --untracked-files=all` after the commands showed `.flutter-plugins-dependencies` (plus this intentional `src/dev/nightly.clj` edit); no additional generated paths appeared. The depth probe is retained on the explicit list based on the reported test-pipeline evidence; that pipeline was not run as a tier here. This audit is one local run, not proof that other environments cannot generate additional files.

`--list-slow` previously bypassed fan-out entirely; `--list-slow [clone] --now` now invokes the same primary hygiene check before discovery. A separate driver-level rehearsal used real Git/checkout/status and a mocked JVM lane to exercise the actual fan-out gate without running a tier.

Verification return codes:

- Temporary mixed-dirt test before implementation: rc=1 (missing new gate). After implementation: rc=0; source dirt refused and preserved, both allowed generated files cleaned, allowed build output accepted, external untracked files refused, staged generated changes and HEAD mismatch refused.
- Driver-level rehearsal: mixed tracked source plus Flutter dirt: driver rc=1, generated file restored, source change preserved, lane not called; generated-only: driver rc=0 and mocked lane called. Rehearsal script rc=0.
- Slow plan first attempt rc=1 because the fixture's untracked `build` symlink itself was outside the directory exemption. After excluding that fixture-only symlink, `NIGHTLY_SLOW_VAR_SHARDS=1 bb src/dev/nightly.clj --list-slow /tmp/weights-r2-followup-plan --now` rc=0, generated dirt logged and cleaned, 84 jobs printed, clean fixture status.
- `bb -cp src/dev -m quick-sharded-test`: rc=0, 9 tests, 141 assertions, 0 failures/errors.
- Prerequisites: `gen:antlr` rc=0, `bootstrap:jolt` rc=0, `build:jolt-native` rc=0; `build:yin-repl-node` first rc=1 (npm absent from ambient PATH), retry with mise shims rc=0. `build:yin-repl-peer` first rc=1 (dart absent from ambient PATH); retry result recorded below.
- `build:yin-repl-peer` retry with mise shims: rc=0. Final audit status showed only `.flutter-plugins-dependencies` as generated tracked dirt; it was restored after the audit. The two intentional code/findings edits remained.
- `git diff --check`: rc=0.
