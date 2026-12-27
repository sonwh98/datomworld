# Tri-Host Verification Findings — Track 4 `feat/p4-r7-engine-readiness`

- **Verifier:** Verification Engineer (`gemini-4-neon-high`)
- **Date:** 2026-12-27 (Asia/Ho_Chi_Minh)
- **Worktree:** `/Users/sto/workspace/datomworld-p4-r7-readiness`
- **Branch / Baseline:** `feat/p4-r7-engine-readiness` @ `f9a2075de`
- **Modified working files verified (SHA-256 unchanged from start to end):**
  - `src/cljc/dao/engine.cljc` (`18ff3b5e4e8bf96f4dc5310af254974210512bfd0fe621b8837d18e7104c51fd`)
  - `src/cljc/yang/postgraphics/wgpu/compute.cljc` (`64d386cec2e58104d445769891e2108dd818ca17c928e70b7aa8d2745701d9f3`)
  - `test/dao/engine_test.cljc` (`232f754a3e6e876226975884b54f6f85c7243d0883c54186c538f3639b7476b1`)

## Overall Verdict: **FAIL (Tri-Host Gate Blocked on Dart/CLJD — 2 Test Failures in `dao.engine-test`)**

- **Node (CLJS) lane:** **PASS** — all 4 affected namespaces compile cleanly with 0 warnings and pass (**60 tests / 1,065 assertions, 0 failures, 0 errors**; full compiled `target/node-tests.js` including transitively required `dao.jing.cbor-test`: **80 tests / 1,614 assertions, 0 failures, 0 errors**). `dao.engine-test` matches JVM parity exactly (**30 tests / 916 assertions, 0 failures, 0 errors**). `bb check:node-discovery` passes.
- **Dart (CLJD) lane:** **FAIL** — all 4 affected test namespaces and both modified production namespaces (`dao.engine`, `yang.postgraphics.wgpu.compute`) compile cleanly to Dart (`Compilation succeeded - All clear!`, 0 warnings/errors in any modified file), and **3 of 4** namespaces pass completely (**+30 tests passed, 0 failures**). However, **`dao.engine-test` fails 2 of 30 tests** (**+28 passed, -2 failed**; overall 4-namespace combined run: **+58 passed, -2 failed**, exit 1).
- **Root cause (test-only bug, production code behaved correctly):** Unlike Track 3, there are **zero** bare `#?(:clj ...)` reader conditionals in any of the 3 modified files. Instead, all 8 exception-matching reader conditionals in `test/dao/engine_test.cljc` specify `:cljd Exception`, whereas ClojureDart's `ex-info` returns `cljd.core/ExceptionInfo`, which extends `dart:core/Object` and does **not** implement Dart's `Exception` interface. In both failing tests, `yang.postgraphics.wgpu.compute` threw the exact expected `ExceptionInfo`, but `thrown? Exception` rejected it on Dart.

---

## Per-Namespace Summary Matrix

| Test Namespace | File | Node (CLJS) | Dart (CLJD) | Notes |
|---|---|---|---|---|
| `dao.engine-test` | `test/dao/engine_test.cljc` | **PASS** (30 tests, 916 assertions, 0 fail/err) | **FAIL** (+28 passed, -2 failed, exit 1) | Compiles cleanly to Dart; 2 `deftest`s fail at runtime due to `#?(:cljd Exception ...)` not matching `cljd.core/ExceptionInfo`. |
| `dao.jing.cbor-conformance-test` | `test/dao/jing/cbor_conformance_test.cljc` | **PASS** (11 tests, 17 assertions, 0 fail/err) | **PASS** (+11 passed, 0 failed, exit 0) | Full parity across Node and Dart (canonical digest `8268b4d3...`, refusal digest `915515bc...`). |
| `dao.jing.hash-registry-contract-test` | `test/dao/jing/hash_registry_contract_test.cljc` | **PASS** (14 tests, 83 assertions, 0 fail/err) | **PASS** (+14 passed, 0 failed, exit 0) | Full parity across Node and Dart. |
| `yang.postgraphics.catalog-test` | `test/yang/postgraphics/catalog_test.cljc` | **PASS** (5 tests, 49 assertions, 0 fail/err) | **PASS** (+5 passed, 0 failed, exit 0) | Full parity across Node and Dart. |
| **Subtotal (4 affected namespaces)** | — | **PASS: 60 tests, 1,065 assertions, 0 fail/err** | **FAIL: +58 passed, -2 failed (3/4 ns pass, 1/4 ns fail)** | — |
| `dao.jing.cbor-test` *(transitive in CLJS bundle)* | `test/dao/jing/cbor_test.cljc` | **PASS** (20 tests, 549 assertions, 0 fail/err) | — | Loaded transitively by `dao.jing.cbor-conformance-test` in `target/node-tests.js`. |
| **Full compiled `target/node-tests.js`** | — | **PASS: 80 tests, 1,614 assertions, 0 fail/err** | — | — |

---

## Reader-Conditional Audit (`#?(:clj ...)` Check)

Scanned all 3 modified `.cljc` files with `rg -n "#\?\("`:
- `src/cljc/dao/engine.cljc`: **0 bare `#?(:clj ...)`** (8 reader conditionals total: lines 13, 32, 44 are `:jolt`-only; line 14 is `:cljd`-only; lines 25, 57, 79, 92 all put `:cljd` before `:clj`).
- `src/cljc/yang/postgraphics/wgpu/compute.cljc`: **0 reader conditionals**.
- `test/dao/engine_test.cljc`: **0 bare `#?(:clj ...)`** (all 8 reader conditionals at lines 867, 869, 1567, 1569, 1571, 1585, 1600, 1602 place `:cljd` first — but use `:cljd Exception`, which does not match `cljd.core/ExceptionInfo`).

---

## Exact Commands Run & Raw Totals

### 0. Toolchain & Affected-List Preflight

Toolchain resolved via `/opt/homebrew/bin/mise`:
- `bb`: `babashka v1.13.225`
- `clojure`: `Clojure CLI version 1.12.4.1602`
- `java`: `openjdk version "21.0.2" 2024-01-16`
- `node`: `v26.12.1`
- `flutter`: `Flutter 3.52.0-0.2.pre • channel beta` (`Dart 3.15.0 (build 3.15.0-235.1.beta)`)
- `diff -q /Users/sto/workspace/datomworld/package-lock.json package-lock.json`: exit 0 (identical lockfiles).

Commands:
```sh
/opt/homebrew/bin/mise exec -- bb test:changed:list
/opt/homebrew/bin/mise exec -- bb check:node-discovery
```
Raw output (exit 0):
```text
clj: 8 namespaces
   dao.engine-test
   dao.jing.cbor-conformance-test
   dao.jing.hash-registry-contract-test
   dao.nao.wgpu.dependency-test
   dao.postgraphics.constructed-audit-test
   yang.postgraphics.catalog-test
   yang.postgraphics.dependency-test
   yin.vm.store-write-audit-test
cljs: 4 namespaces
   dao.engine-test
   dao.jing.cbor-conformance-test
   dao.jing.hash-registry-contract-test
   yang.postgraphics.catalog-test
cljd: 4 namespaces
   dao.engine-test
   dao.jing.cbor-conformance-test
   dao.jing.hash-registry-contract-test
   yang.postgraphics.catalog-test
Selected 8 of 471 test namespaces.
Node discovery OK: 381 source files outside test/; ns-regexp "-test$"
```

---

### 1. Node (CLJS) Lane — **PASS**

#### 1a. Symlink `node_modules` & Scoped `shadow-cljs` Compile
Command:
```sh
ln -sf /Users/sto/workspace/datomworld/node_modules node_modules && /opt/homebrew/bin/mise exec -- clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(dao\\.engine-test|dao\\.jing\\.cbor-conformance-test|dao\\.jing\\.hash-registry-contract-test|yang\\.postgraphics\\.catalog-test)$"}'
```
Raw output (exit 0, 29s):
```text
Loading initial Timbre config from: :default
[:test] Compiling ...
========= Running Tests =======================

Testing dao.engine-test

Testing dao.jing.cbor-conformance-test
CONFORMANCE node cases=372 run=366 skipped=["coll/map-both-slash-keywords" "coll/map-nan-payload-duplicate" "coll/set-nan-payload-duplicate" "coll/set-vector-list-collapse" "host/character" "host/nested-in-vector"]
CONFORMANCE-DIGEST node canonical n=208 8268b4d38ae11743dc6fc9f36191c7e68077c84f4abcbc2a7392aabff6c9c299
CONFORMANCE-DIGEST node refusal n=154 915515bce151be0dd0123834f4f2772ad17a15dcea98964084a938357ff22daa

Testing dao.jing.cbor-test
SKIP node coll/map-both-slash-keywords: ClojureScript keyword equality compares the joined name, so (keyword nil "a/b") and (keyword "a" "b") are one map key: the host cannot hold this value (reported as a J1 finding)
SKIP node coll/set-vector-list-collapse: host constructor merged the members (N/A; cbor-v1.errata.md E1)
SKIP node coll/set-nan-payload-duplicate: host constructor merged the members (N/A; cbor-v1.errata.md E1)
SKIP node coll/map-nan-payload-duplicate: host constructor merged the members (N/A; cbor-v1.errata.md E1)
SKIP node host/character: ClojureScript has no character type: a char literal is a string
SKIP node host/nested-in-vector: its unsupported member is a character; ClojureScript has none

Testing dao.jing.hash-registry-contract-test

Testing yang.postgraphics.catalog-test

Ran 80 tests containing 1614 assertions.
0 failures, 0 errors.
===============================================
[:test] Build completed. (108 files, 107 compiled, 0 warnings, 15.23s)
```

#### 1b. Per-Namespace & Combined `node target/node-tests.js` Runs
Command:
```sh
for ns in dao.engine-test dao.jing.cbor-conformance-test dao.jing.hash-registry-contract-test yang.postgraphics.catalog-test; do echo "=== $ns ==="; /opt/homebrew/bin/mise exec -- node target/node-tests.js --test="$ns"; done; echo "=== 4 affected CLJS namespaces combined ==="; /opt/homebrew/bin/mise exec -- node target/node-tests.js --test=dao.engine-test --test=dao.jing.cbor-conformance-test --test=dao.jing.hash-registry-contract-test --test=yang.postgraphics.catalog-test; echo "=== full compiled target/node-tests.js ==="; /opt/homebrew/bin/mise exec -- node target/node-tests.js
```
Raw totals (exit 0):
- `dao.engine-test`: `Ran 30 tests containing 916 assertions. 0 failures, 0 errors.`
- `dao.jing.cbor-conformance-test`: `Ran 11 tests containing 17 assertions. 0 failures, 0 errors.`
- `dao.jing.hash-registry-contract-test`: `Ran 14 tests containing 83 assertions. 0 failures, 0 errors.`
- `yang.postgraphics.catalog-test`: `Ran 5 tests containing 49 assertions. 0 failures, 0 errors.`
- `4 affected CLJS namespaces combined`: `Ran 60 tests containing 1065 assertions. 0 failures, 0 errors.`
- `full compiled target/node-tests.js`: `Ran 80 tests containing 1614 assertions. 0 failures, 0 errors.`

---

### 2. Dart (CLJD) Lane — **FAIL (2 Test Failures in `dao.engine-test`)**

#### 2a. Generate Missing ANTLR Parser Sources
The fresh worktree had no `lib/antlr/` or `build/antlr/` directories. Running `/opt/homebrew/bin/mise exec -- bb gen:antlr` inside the restricted sandbox failed with `UnresolvedAddressException` while fetching pinned grammar bases; running outside the sandbox succeeded cleanly (exit 0, 22s), generating:
- `lib/antlr/python3` (4 Dart files)
- `build/antlr/php/{java,js}`
- `build/antlr/python3/{cpp,java,js}`
- `build/antlr/typescript/java`

#### 2b. Combined `cljd_agg.clj` Compile + Sharded Run
Command:
```sh
/opt/homebrew/bin/mise exec -- bb src/dev/cljd_agg.clj --only dao.engine-test,dao.jing.cbor-conformance-test,dao.jing.hash-registry-contract-test,yang.postgraphics.catalog-test
```
Compilation result (exit 0 for `cljd compile`; exit 1 overall from `flutter test`, 46s):
```text
Compiling cljd.core to Dart 3

Compiling to Dart... @01:35:46
  dao.engine-test
  dao.jing.cbor-conformance-test
  dao.jing.hash-registry-contract-test
  yang.postgraphics.catalog-test
DYNAMIC WARNING: can't resolve member []= on target type dynamic of library dart:core  at line: 311, column: 12, file: dao/jing/cbor_test.cljc
DYNAMIC WARNING: can't resolve member [] on target type dynamic of library dart:core  at line: 346, column: 46, file: dao/jing/cbor_test.cljc
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  (no source location)
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  at line: 1092, column: 1, file: dao/postgraphics/profile.cljc
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  (no source location)
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  (no source location)
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  (no source location)
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  at line: 55, column: 1, file: yang/postgraphics/wgpu/ui.cljc
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  at line: 56, column: 1, file: yang/postgraphics/wgpu/ui.cljc
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  at line: 57, column: 1, file: yang/postgraphics/wgpu/ui.cljc
Compilation succeeded - All clear! 👌 @01:35:55
Running 4 test files in 4 shards
...
00:01 +58 -2: Some tests failed.

Failing tests:
  /Users/sto/workspace/datomworld-p4-r7-readiness/build/cljd-agg/shard_0_test.dart: null dao.engine-test/independent-compute-compiler-and-fair-single-writer-scheduling
  /Users/sto/workspace/datomworld-p4-r7-readiness/build/cljd-agg/shard_0_test.dart: null dao.engine-test/r7-regression-scheduler-enqueue-validation-and-epoch-fence
```
Both production Dart libraries were emitted with zero warnings/errors:
- `lib/cljd-out/dao/engine.dart` (322,080 bytes)
- `lib/cljd-out/yang/postgraphics/wgpu/compute.dart` (61,741 bytes)

#### 2c. Per-Namespace `flutter test` Verification
Command:
```sh
for f in test/cljd-out/dao/engine-test_test.dart test/cljd-out/dao/jing/cbor-conformance-test_test.dart test/cljd-out/dao/jing/hash-registry-contract-test_test.dart test/cljd-out/yang/postgraphics/catalog-test_test.dart; do echo "=== $f ==="; /opt/homebrew/bin/mise exec -- flutter test --reporter expanded "$f"; echo "EXIT=$?"; done
```
Raw totals (17s total):
- `test/cljd-out/dao/engine-test_test.dart`: `00:01 +28 -2: Some tests failed.` (`EXIT=1`)
- `test/cljd-out/dao/jing/cbor-conformance-test_test.dart`: `00:00 +11: All tests passed!` (`EXIT=0`)
  - `CONFORMANCE dart cases=372 run=367 skipped=["coll/set-signed-zero-collapse" "coll/set-vector-list-collapse" "host/character" "host/nested-in-vector" "num/js-unsafe-integer"]`
  - `CONFORMANCE-DIGEST dart refusal n=154 915515bce151be0dd0123834f4f2772ad17a15dcea98964084a938357ff22daa`
  - `CONFORMANCE-DIGEST dart canonical n=208 8268b4d38ae11743dc6fc9f36191c7e68077c84f4abcbc2a7392aabff6c9c299`
- `test/cljd-out/dao/jing/hash-registry-contract-test_test.dart`: `00:00 +14: All tests passed!` (`EXIT=0`)
- `test/cljd-out/yang/postgraphics/catalog-test_test.dart`: `00:00 +5: All tests passed!` (`EXIT=0`)

#### 2d. Verbatim Failure Output (`dao.engine-test` on Dart)

Failure 1 (`dao.engine-test/r7-regression-scheduler-enqueue-validation-and-epoch-fence`):
```text
00:00 +2 -1: null dao.engine-test/r7-regression-scheduler-enqueue-validation-and-epoch-fence [E]
  Expected: (thrown? Exception (compute/enqueue s0 :compute :not-a-map))
    Actual: Result:<has thrown #error {:message "Invalid scheduler command", :data {:reason :invalid, :command :not-a-map}}>
     Which: #error {:message "Invalid scheduler command", :data {:reason :invalid, :command :not-a-map}}
            #0      enqueue (file:///Users/sto/workspace/datomworld-p4-r7-readiness/lib/cljd-out/yang/postgraphics/wgpu/compute.dart:680:1)
            #1      r7_regression_scheduler_enqueue_validation_and_epoch_fence.thunk$13535_$AUTO_$1.maybe_f$4.maybe_f$1 (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:44162:25)
            #2      _runZoned (dart:async/zone_api.dart:162:18)
            #3      runZoned (dart:async/zone_api.dart:91:10)
            #4      r7_regression_scheduler_enqueue_validation_and_epoch_fence.thunk$13535_$AUTO_$1.maybe_f$4 (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:44590:5)
            #5      _runZoned (dart:async/zone_api.dart:162:18)
            #6      runZoned (dart:async/zone_api.dart:91:10)
            #7      r7_regression_scheduler_enqueue_validation_and_epoch_fence.thunk$13535_$AUTO_$1 (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:45802:11)
            #8      r7_regression_scheduler_enqueue_validation_and_epoch_fence.<anonymous closure>.<anonymous closure>.maybe_f$5 (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:45810:8)
            #9      _runZoned (dart:async/zone_api.dart:162:18)
            #10     runZoned (dart:async/zone_api.dart:91:10)
            #11     r7_regression_scheduler_enqueue_validation_and_epoch_fence.<anonymous closure>.<anonymous closure> (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:45843:11)
            #12     Declarer.test.<anonymous closure>.<anonymous closure> (package:test_api/src/backend/declarer.dart:253:25)
            <asynchronous suspension>
            #13     Declarer.test.<anonymous closure> (package:test_api/src/backend/declarer.dart:250:11)
            <asynchronous suspension>
            #14     Invoker._waitForOutstandingCallbacks.<anonymous closure> (package:test_api/src/backend/invoker.dart:319:9)
            <asynchronous suspension>
            
            occured in: 
            enqueue rejects non-map entries at admission instead of stalling every later turn
            dao.engine-test/r7-regression-scheduler-enqueue-validation-and-epoch-fence
            
  
  package:matcher                                   expect
  test/cljd-out/dao/engine-test_test.dart 44207:9   r7_regression_scheduler_enqueue_validation_and_epoch_fence.thunk$13535_$AUTO_$1.maybe_f$4.maybe_f$1
  dart:async                                        runZoned
  test/cljd-out/dao/engine-test_test.dart 44590:5   r7_regression_scheduler_enqueue_validation_and_epoch_fence.thunk$13535_$AUTO_$1.maybe_f$4
  dart:async                                        runZoned
  test/cljd-out/dao/engine-test_test.dart 45802:11  r7_regression_scheduler_enqueue_validation_and_epoch_fence.thunk$13535_$AUTO_$1
  test/cljd-out/dao/engine-test_test.dart 45810:8   r7_regression_scheduler_enqueue_validation_and_epoch_fence.<fn>.<fn>.maybe_f$5
  dart:async                                        runZoned
  test/cljd-out/dao/engine-test_test.dart 45843:11  r7_regression_scheduler_enqueue_validation_and_epoch_fence.<fn>.<fn>
```

Failure 2 (`dao.engine-test/independent-compute-compiler-and-fair-single-writer-scheduling`):
```text
00:00 +4 -2: null dao.engine-test/independent-compute-compiler-and-fair-single-writer-scheduling [E]
  Expected: (thrown? Exception (compute/open-scheduler {:total-budget 4, :compute-reserve 4, :epoch 1}))
    Actual: Result:<has thrown #error {:message "Invalid compute scheduler configuration", :data {:total-budget 4, :compute-reserve 4, :reason :invalid, :epoch 1}}>
     Which: #error {:message "Invalid compute scheduler configuration", :data {:total-budget 4, :compute-reserve 4, :reason :invalid, :epoch 1}}
            #0      open_scheduler (file:///Users/sto/workspace/datomworld-p4-r7-readiness/lib/cljd-out/yang/postgraphics/wgpu/compute.dart:908:1)
            #1      independent_compute_compiler_and_fair_single_writer_scheduling.thunk$13535_$AUTO_$1.maybe_f$4.maybe_f$2 (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:12867:37)
            #2      _runZoned (dart:async/zone_api.dart:162:18)
            #3      runZoned (dart:async/zone_api.dart:91:10)
            #4      independent_compute_compiler_and_fair_single_writer_scheduling.thunk$13535_$AUTO_$1.maybe_f$4 (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:13379:5)
            #5      _runZoned (dart:async/zone_api.dart:162:18)
            #6      runZoned (dart:async/zone_api.dart:91:10)
            #7      independent_compute_compiler_and_fair_single_writer_scheduling.thunk$13535_$AUTO_$1 (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:14252:11)
            #8      independent_compute_compiler_and_fair_single_writer_scheduling.<anonymous closure>.<anonymous closure>.maybe_f$5 (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:14260:8)
            #9      _runZoned (dart:async/zone_api.dart:162:18)
            #10     runZoned (dart:async/zone_api.dart:91:10)
            #11     independent_compute_compiler_and_fair_single_writer_scheduling.<anonymous closure>.<anonymous closure> (file:///Users/sto/workspace/datomworld-p4-r7-readiness/test/cljd-out/dao/engine-test_test.dart:14293:11)
            #12     Declarer.test.<anonymous closure>.<anonymous closure> (package:test_api/src/backend/declarer.dart:253:25)
            <asynchronous suspension>
            #13     Declarer.test.<anonymous closure> (package:test_api/src/backend/declarer.dart:250:11)
            <asynchronous suspension>
            #14     Invoker._waitForOutstandingCallbacks.<anonymous closure> (package:test_api/src/backend/invoker.dart:319:9)
            <asynchronous suspension>
            
            occured in: 
            P2-2: Fair scheduler rejects compute-reserve >= total-budget and prevents display starvation
            dao.engine-test/independent-compute-compiler-and-fair-single-writer-scheduling
            
  
  package:matcher                                   expect
  test/cljd-out/dao/engine-test_test.dart 12917:9   independent_compute_compiler_and_fair_single_writer_scheduling.thunk$13535_$AUTO_$1.maybe_f$4.maybe_f$2
  dart:async                                        runZoned
  test/cljd-out/dao/engine-test_test.dart 13379:5   independent_compute_compiler_and_fair_single_writer_scheduling.thunk$13535_$AUTO_$1.maybe_f$4
  dart:async                                        runZoned
  test/cljd-out/dao/engine-test_test.dart 14252:11  independent_compute_compiler_and_fair_single_writer_scheduling.thunk$13535_$AUTO_$1
  test/cljd-out/dao/engine-test_test.dart 14260:8   independent_compute_compiler_and_fair_single_writer_scheduling.<fn>.<fn>.maybe_f$5
  dart:async                                        runZoned
  test/cljd-out/dao/engine-test_test.dart 14293:11  independent_compute_compiler_and_fair_single_writer_scheduling.<fn>.<fn>
```

---

## Root Cause Analysis & Exact Fix Scope

In ClojureDart's generated runtime (`lib/cljd-out/cljd/core.dart:5973`), `ex-info` constructs:
```dart
class ExceptionInfo extends dc.Object with lcoc_core.ToStringMixin implements lcoc_core.IExceptionInfo$iface, lcoc_core.IExMessage$iface, lcoc_core.IPrint$iface
```
Because `cljd.core/ExceptionInfo` extends `dart:core/Object` and does **not** implement `dart:core/Exception`, `(thrown? Exception ...)` and `(catch Exception e ...)` do **not** match `ex-info` exceptions on Dart.

All 8 affected sites in `test/dao/engine_test.cljc` (2 in `independent-compute-compiler-and-fair-single-writer-scheduling`, 6 in `r7-regression-scheduler-enqueue-validation-and-epoch-fence`):
1. `test/dao/engine_test.cljc:867`: `(is (thrown? #?(:cljd Exception ...) (compute/open-scheduler {:epoch 1 :total-budget 4 :compute-reserve 4})))`
2. `test/dao/engine_test.cljc:869`: `(is (thrown? #?(:cljd Exception ...) (compute/open-scheduler {:epoch 1 :total-budget 4 :compute-reserve 5})))`
3. `test/dao/engine_test.cljc:1567`: `(is (thrown? #?(:cljd Exception ...) (compute/enqueue s0 :compute :not-a-map)))`
4. `test/dao/engine_test.cljc:1569`: `(is (thrown? #?(:cljd Exception ...) (compute/enqueue s0 :compute nil)))`
5. `test/dao/engine_test.cljc:1571`: `(is (thrown? #?(:cljd Exception ...) (compute/enqueue s0 :display [1 2 3])))`
6. `test/dao/engine_test.cljc:1585`: `(catch #?(:cljd Exception ...) e ...)`
7. `test/dao/engine_test.cljc:1600`: `(is (thrown? #?(:cljd Exception ...) (compute/advance-epoch s1 1)))`
8. `test/dao/engine_test.cljc:1602`: `(is (thrown? #?(:cljd Exception ...) (compute/advance-epoch s1 0)))`

Replacing `:cljd Exception` with `:cljd cljd.core/ExceptionInfo` at all 8 sites matches existing repo convention (e.g., `test/dao/data/btree_test.cljc:145`, `test/dao/data/btree_transients_test.cljc:105`, `test/dao/data/btree_async_test.cljc:28`, `test/yang/python/antlr/float_text_test.cljc:34`) and preserves exact `ExceptionInfo` specificity across JVM and Dart.

---

## Environmental Notes & Blockers

1. **No host toolchain blockers:** `bb`, `clojure`, `java 21`, `node`, `flutter`, and `dart` are all available via `/opt/homebrew/bin/mise` (not on default non-interactive `PATH`, resolved with `/opt/homebrew/bin/mise exec -- ...`).
2. **`node_modules` symlink:** The worktree had no `node_modules`. Created `ln -sf /Users/sto/workspace/datomworld/node_modules node_modules` (identical `package-lock.json`). Appears as `?? node_modules` in `git status`.
3. **Sandbox constraints for `bb gen:antlr` and Dart/Flutter:** Running `bb gen:antlr` inside the restricted sandbox failed with `UnresolvedAddressException` (grammar fetch), and running `flutter` / `cljd_agg.clj` inside the sandbox failed on write access to `/Users/sto/.config/flutter`. Re-running those commands outside the sandbox succeeded cleanly; all Node/CLJS commands ran inside the sandbox.
4. **Auto-generated `.flutter-plugins-dependencies`:** `flutter` touched the tracked `.flutter-plugins-dependencies` file during the Dart run; it was restored via `git checkout -- .flutter-plugins-dependencies` so no tracked files were modified by this verification round.
