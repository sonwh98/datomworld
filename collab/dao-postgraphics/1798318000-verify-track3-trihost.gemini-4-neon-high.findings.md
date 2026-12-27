# Tri-Host Verification Findings — Track 3 `feat/earth-moon-flow-dsl`

- **Verifier:** Verification Engineer (`gemini-4-neon-high`)
- **Date:** 2026-12-27 (Asia/Ho_Chi_Minh)
- **Worktree:** `/Users/sto/workspace/datomworld-earth-moon-flow`
- **Branch / Baseline:** `feat/earth-moon-flow-dsl` @ `f9a2075de`
- **Modified working files verified (SHA-256 at final verification):**
  - `src/cljc/datomworld/demo/earth_moon_host.cljc` (`1d469732f899669b6bce787562335dad66ed058f59311ef99ba6b7f87858783b`)
  - `src/cljc/datomworld/demo/earth_moon_vm.cljc` (`c00b7626532b9103f3424bde2b18edac19594f41b3011539692e100530467880`)
  - `test/datomworld/demo/earth_moon_host_test.cljc` (`d05075041265bdab387f3d25eba4c183b68379793f1148d9b549b96a2ce3a6d6`)

## Overall Verdict: **FAIL (Tri-Host Gate Blocked on Dart/CLJD)**

- **Node (CLJS) lane:** **PASS** — all 6 applicable `.cljc` namespaces from the 7-namespace prompt list compile cleanly with 0 warnings and pass (**63 tests / 770 assertions, 0 failures, 0 errors**). Including the additional CLJS-affected namespace `datomworld.demo.earth-moon-web-vm-test` (`.cljs`) flagged by `bb test:changed:list`: **69 tests / 828 assertions, 0 failures, 0 errors**. `bb check:node-discovery` passes.
- **Dart (CLJD) lane:** **FAIL** — **5 of 6** applicable `.cljc` test namespaces compile and pass (**+43 tests passed, 0 failures**), and both modified production namespaces (`datomworld.demo.earth-moon-host` and `datomworld.demo.earth-moon-vm`) compile cleanly to Dart (exit 0). However, **`datomworld.demo.earth-moon-host-test` fails ClojureDart compilation (exit 1)** because it uses bare `#?(:clj ...)` reader conditionals without a preceding `:cljd` branch (ClojureDart evaluates reader conditionals with feature set `#{:cljd :clj}`, so bare `#?(:clj ...)` is selected on Dart and attempts to compile `clojure.java.io` / `java.io.PushbackReader` and 10 JVM-only test blocks).

---

## Per-Namespace Summary Matrix

| Test Namespace | File | Node (CLJS) | Dart (CLJD) | Notes |
|---|---|---|---|---|
| `datomworld.demo.earth-moon-host-test` | `test/datomworld/demo/earth_moon_host_test.cljc` | **PASS** (20 tests, 319 assertions, 0 fail/err) | **FAIL** (CLJD compile error, exit 1) | Bare `#?(:clj ...)` matches `#{:cljd :clj}` on Dart (`cljd.java.io` / `PushbackReader` + 10 JVM-only test blocks). Production ns `datomworld.demo.earth-moon-host` compiles cleanly to Dart. |
| `datomworld.demo.earth-moon-session-test` | `test/datomworld/demo/earth_moon_session_test.cljc` | **PASS** (11 tests, 104 assertions, 0 fail/err) | **PASS** (+11 tests, 0 failures) | Full parity across Node and Dart. |
| `datomworld.demo.earth-moon-vm-test` | `test/datomworld/demo/earth_moon_vm_test.cljc` | **PASS** (11 tests, 158 assertions, 0 fail/err) | **PASS** (+11 tests, 0 failures) | Full parity across Node and Dart. |
| `datomworld.demo.earth-moon-jvm-test` | `test/datomworld/demo/earth_moon_jvm_test.clj` | **N/A** (JVM-only `.clj`) | **N/A** (JVM-only `.clj`) | Not a `.cljc`/`.cljs`/`.cljd` test file. |
| `datomworld.demo.earth-moon-mac-test` | `test/datomworld/demo/earth_moon_mac_test.cljc` | **PASS** (10 tests, 75 assertions, 0 fail/err) | **PASS** (+10 tests, 0 failures) | Full parity across Node and Dart. |
| `datomworld.demo.earth-moon-input-test` | `test/datomworld/demo/earth_moon_input_test.cljc` | **PASS** (6 tests, 49 assertions, 0 fail/err) | **PASS** (+6 tests, 0 failures) | Full parity across Node and Dart. |
| `datomworld.demo.earth-moon-scene-test` | `test/datomworld/demo/earth_moon_scene_test.cljc` | **PASS** (5 tests, 65 assertions, 0 fail/err) | **PASS** (+5 tests, 0 failures) | Full parity across Node and Dart. |
| **Subtotal (6 prompt `.cljc` namespaces)** | — | **PASS: 63 tests, 770 assertions, 0 fail/err** | **FAIL: 5/6 ns passed (+43 tests); 1/6 ns (`earth-moon-host-test`) failed compile** | — |
| `datomworld.demo.earth-moon-web-vm-test` *(bonus; flagged by `bb test:changed:list`)* | `test/datomworld/demo/earth_moon_web_vm_test.cljs` | **PASS** (6 tests, 58 assertions, 0 fail/err) | **N/A** (CLJS-only `.cljs`) | Verified as part of the CLJS reverse-require closure. |
| **Total (all 7 CLJS namespaces)** | — | **PASS: 69 tests, 828 assertions, 0 fail/err** | — | — |

---

## Exact Commands Run & Raw Totals

### 0. Toolchain & Affected-List Preflight

Toolchain resolved via `/opt/homebrew/bin/mise`:
- `bb`: `babashka v1.13.225`
- `clojure`: `1.12.4.1602`
- `java`: `openjdk 21.0.2`
- `node`: `v26.12.1`
- `flutter`: `3.52.0-0.2.pre` (`channel beta`, `Dart 3.15.0`)
- Generated ANTLR artifacts already present in worktree: `build/antlr/{php,python3,typescript}` and `lib/antlr/python3` (`Python3Lexer.dart`, `Python3LexerBase.dart`, `Python3Parser.dart`, `Python3ParserBase.dart`).

Commands:
```sh
eval "$(mise env -s zsh)" && bb test:changed:list
```
Result (exit 0):
```text
clj: 9 namespaces
   dao.jing.cbor-conformance-test
   dao.jing.hash-registry-contract-test
   dao.nao.wgpu.dependency-test
   dao.postgraphics.constructed-audit-test
   datomworld.demo.earth-moon-host-test
   datomworld.demo.earth-moon-jvm-test
   datomworld.demo.earth-moon-vm-test
   yang.postgraphics.dependency-test
   yin.vm.store-write-audit-test
cljs: 5 namespaces
   dao.jing.cbor-conformance-test
   dao.jing.hash-registry-contract-test
   datomworld.demo.earth-moon-host-test
   datomworld.demo.earth-moon-vm-test
   datomworld.demo.earth-moon-web-vm-test
cljd: 4 namespaces
   dao.jing.cbor-conformance-test
   dao.jing.hash-registry-contract-test
   datomworld.demo.earth-moon-host-test
   datomworld.demo.earth-moon-vm-test
```

```sh
eval "$(mise env -s zsh)" && bb check:node-discovery
```
Result (exit 0):
```text
Node discovery OK: 381 source files outside test/; ns-regexp "-test$"
```

---

### 1. Node (CLJS) Lane

Dependency setup (after verifying `diff -q /Users/sto/workspace/datomworld/package-lock.json package-lock.json` exited 0):
```sh
ln -sf /Users/sto/workspace/datomworld/node_modules node_modules
```

#### Combined scoped compile + autorun (re-run on latest `01:10:39` tree):
```sh
/opt/homebrew/bin/mise exec -- clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(datomworld\\.demo\\.earth-moon-(host|session|vm|mac|input|scene|web-vm)-test)$"}' && /opt/homebrew/bin/mise exec -- node target/node-tests.js --test=datomworld.demo.earth-moon-host-test
```
Raw output (exit 0, 2m11s):
```text
Loading initial Timbre config from: :default
[:test] Compiling ...
========= Running Tests =======================

Testing datomworld.demo.earth-moon-host-test

Testing datomworld.demo.earth-moon-input-test

Testing datomworld.demo.earth-moon-mac-test

Testing datomworld.demo.earth-moon-scene-test

Testing datomworld.demo.earth-moon-session-test

Testing datomworld.demo.earth-moon-vm-test

Testing datomworld.demo.earth-moon-web-vm-test

Ran 69 tests containing 828 assertions.
0 failures, 0 errors.
===============================================
[:test] Build completed. (226 files, 6 compiled, 0 warnings, 114.10s)

Testing datomworld.demo.earth-moon-host-test

Ran 20 tests containing 319 assertions.
0 failures, 0 errors.
```

#### Per-namespace & 6-namespace exact subtotal runs:
```sh
eval "$(mise env -s zsh)" && for ns in datomworld.demo.earth-moon-host-test datomworld.demo.earth-moon-session-test datomworld.demo.earth-moon-vm-test datomworld.demo.earth-moon-mac-test datomworld.demo.earth-moon-input-test datomworld.demo.earth-moon-scene-test datomworld.demo.earth-moon-web-vm-test; do echo "=== $ns ==="; node target/node-tests.js --test="$ns"; done; echo "=== 6 prompt CLJC namespaces combined ==="; node target/node-tests.js --test=datomworld.demo.earth-moon-host-test --test=datomworld.demo.earth-moon-session-test --test=datomworld.demo.earth-moon-vm-test --test=datomworld.demo.earth-moon-mac-test --test=datomworld.demo.earth-moon-input-test --test=datomworld.demo.earth-moon-scene-test
```
Raw totals (exit 0):
- `datomworld.demo.earth-moon-host-test`: `Ran 20 tests containing 319 assertions. 0 failures, 0 errors.`
- `datomworld.demo.earth-moon-session-test`: `Ran 11 tests containing 104 assertions. 0 failures, 0 errors.`
- `datomworld.demo.earth-moon-vm-test`: `Ran 11 tests containing 158 assertions. 0 failures, 0 errors.`
- `datomworld.demo.earth-moon-mac-test`: `Ran 10 tests containing 75 assertions. 0 failures, 0 errors.`
- `datomworld.demo.earth-moon-input-test`: `Ran 6 tests containing 49 assertions. 0 failures, 0 errors.`
- `datomworld.demo.earth-moon-scene-test`: `Ran 5 tests containing 65 assertions. 0 failures, 0 errors.`
- `datomworld.demo.earth-moon-web-vm-test`: `Ran 6 tests containing 58 assertions. 0 failures, 0 errors.`
- `6 prompt CLJC namespaces combined`: `Ran 63 tests containing 770 assertions. 0 failures, 0 errors.`

---

### 2. Dart (CLJD) Lane

#### 2a. All 6 `.cljc` test namespaces via `cljd_agg.clj` — **FAILED**
Command:
```sh
/opt/homebrew/bin/mise exec -- bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-host-test,datomworld.demo.earth-moon-session-test,datomworld.demo.earth-moon-vm-test,datomworld.demo.earth-moon-mac-test,datomworld.demo.earth-moon-input-test,datomworld.demo.earth-moon-scene-test
```
Verbatim failure output (exit 1, 36s):
```text
Compiling cljd.core to Dart 3

Compiling to Dart... @01:03:06
  datomworld.demo.earth-moon-host-test
  datomworld.demo.earth-moon-input-test
  datomworld.demo.earth-moon-mac-test
  datomworld.demo.earth-moon-scene-test
  datomworld.demo.earth-moon-session-test
  datomworld.demo.earth-moon-vm-test
DYNAMIC WARNING: can't resolve member runes on target type dynamic of library dart:core  at line: 38, column: 46, file: dao/gui/event/text.cljc
DYNAMIC WARNING: can't resolve member length on target type dynamic of library dart:core  at line: 38, column: 36, file: dao/gui/event/text.cljc
Compilation error - What doesn’t kill you, makes you stronger. 🤔
compiling namespace datomworld.demo.earth-moon-host-test
compiling namespace cljd.java.io
Faulty form
  (ns datomworld.demo.earth-moon-host-test (:require ["dart:convert" :as convert] [clojure.java.io :as io] [clojure.set :as set] [clojure.test :refer [deftest is testing]] [dao.host.bytes :as bytes] [dao.stream :as stream] [dao.stream.flow :as flow] [datomworld.demo.earth-moon-host :as host] [datomworld.demo.earth-moon-session :as session] [datomworld.demo.earth-moon-vm :as em-vm]) (:import (java.io PushbackReader)))
cljd compile failed, exit 1
```

#### 2b. Production source compile proof (`earth-moon-host` and `earth-moon-vm`) — **PASSED**
Command (re-run on latest `01:09:17` tree):
```sh
/opt/homebrew/bin/mise exec -- clojure -M:clojuredart:cljd compile datomworld.demo.earth-moon-host datomworld.demo.earth-moon-vm
```
Raw result (exit 0, 40s):
```text
Compiling to Dart... @01:13:57
  datomworld.demo.earth-moon-host
  datomworld.demo.earth-moon-vm
...
Compilation succeeded - I like when a plan comes together! 👨‍🦳 @01:14:12
```
Zero warnings or errors in `datomworld/demo/earth_moon_host.cljc` or `datomworld/demo/earth_moon_vm.cljc`.

#### 2c. Remaining 5 `.cljc` test namespaces via `cljd_agg.clj` — **PASSED**
Command:
```sh
/opt/homebrew/bin/mise exec -- bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-session-test,datomworld.demo.earth-moon-vm-test,datomworld.demo.earth-moon-mac-test,datomworld.demo.earth-moon-input-test,datomworld.demo.earth-moon-scene-test
```
Raw result (exit 0, 1m44s):
```text
Compiling to Dart... @01:07:18
  datomworld.demo.earth-moon-input-test
  datomworld.demo.earth-moon-mac-test
  datomworld.demo.earth-moon-scene-test
  datomworld.demo.earth-moon-session-test
  datomworld.demo.earth-moon-vm-test
...
Compilation succeeded - All clear! 👌 @01:07:31
Running 5 test files in 5 shards
...
00:58 +43: All tests passed!
```

#### 2d. Per-namespace Dart `flutter test` verification on compiled artifacts — **PASSED**
Command:
```sh
for f in test/cljd-out/datomworld/demo/earth-moon-session-test_test.dart test/cljd-out/datomworld/demo/earth-moon-vm-test_test.dart test/cljd-out/datomworld/demo/earth-moon-mac-test_test.dart test/cljd-out/datomworld/demo/earth-moon-input-test_test.dart test/cljd-out/datomworld/demo/earth-moon-scene-test_test.dart; do echo "=== $f ==="; /opt/homebrew/bin/mise exec -- flutter test --reporter expanded "$f"; done
```
Raw totals (exit 0, 1m37s):
- `earth-moon-session-test_test.dart`: `00:00 +11: All tests passed!`
- `earth-moon-vm-test_test.dart`: `01:15 +11: All tests passed!`
- `earth-moon-mac-test_test.dart`: `00:00 +10: All tests passed!`
- `earth-moon-input-test_test.dart`: `00:00 +6: All tests passed!`
- `earth-moon-scene-test_test.dart`: `00:00 +5: All tests passed!`

---

## Root Cause Analysis of the Single Failure (`datomworld.demo.earth-moon-host-test` on CLJD)

In ClojureDart, reader conditionals are evaluated with feature set `#{:cljd :clj}`, so any `#?(:clj ...)` without an explicit preceding `:cljd` branch is **selected on ClojureDart**. While `src/cljc/datomworld/demo/earth_moon_host.cljc` was correctly guarded with `:cljd` before `:clj` (and compiles cleanly to Dart), `test/datomworld/demo/earth_moon_host_test.cljc` contains **13 bare `#?(:clj ...)` sites** that leak JVM-only requires/imports/classes into CLJD compilation:

1. **Line 4**: `#?(:clj [clojure.java.io :as io])` — triggers immediate `compiling namespace cljd.java.io` failure.
2. **Line 5**: `#?(:clj [clojure.set :as set])`
3. **Line 13**: `#?(:clj (:import (java.io PushbackReader)))`
4. **Line 457**: `#?(:clj (deftest r2-p1-1-cljd-reader-conditional-precedence ...))` (uses `PushbackReader`, `io/reader`, `set/intersection`)
5. **Line 534**: `#?(:clj (is (not (instance? clojure.lang.APersistentVector$SubVector ...))))`
6. **Line 1202**: `#?(:clj (testing "P1.2: UCF migration through public host/* API ..." ...))` (uses `requiring-resolve`)
7. **Line 1254**: `#?(:clj (deftest r2-p1-1-migrated-attachment-does-not-replay-settled-requests ...))` (uses `requiring-resolve`)
8. **Line 1364**: `#?(:clj (deftest r3-ownership-transfer-linearization-and-cursor-validation ...))` (uses `requiring-resolve`, `clojure.lang.ExceptionInfo`)
9. **Line 1495**: `#?(:clj (deftest r4-handoff-busy-guard-and-cursor-holder-validation ...))` (uses `requiring-resolve`, `clojure.lang.ExceptionInfo`)
10. **Line 1582**: `#?(:clj (deftest r5-nested-dispatch-keeps-ownership-fenced-until-outer-settlement ...))` (uses `requiring-resolve`, `clojure.lang.ExceptionInfo`)
11. **Line 1652**: `#?(:clj (deftest r6-handoff-custody-and-atomic-retirement ...))` (uses `requiring-resolve`, `clojure.lang.ExceptionInfo`)
12. **Line 1880**: `#?(:clj (deftest r2-p3-1-close-connection-preserves-original-exception ...))` (uses `clojure.lang.ExceptionInfo`)
13. **Line 2171**: `#?(:clj (deftest boundary1-flow-vm-admission-validation-and-safe-sender-close ...))` (uses `Object.`, `clojure.lang.ExceptionInfo`, `requiring-resolve`)

To unblock CLJD on `datomworld.demo.earth-moon-host-test`, each of these sites needs `:cljd` excluded explicitly (e.g., `#?@(:cljd [] :clj [[clojure.java.io :as io] [clojure.set :as set]])` and `#?@(:cljd [] :clj [(:import (java.io PushbackReader))])` in the `ns` form, and `#?(:cljd nil :clj ...)` or `#?@(:cljd [] :clj [...])` for the JVM-only test blocks/assertions).

---

## Environmental Notes & Blockers

1. **No host toolchain blockers:** `bb`, `clojure`, `java 21`, `node`, `flutter`, and `dart` are all installed via `/opt/homebrew/bin/mise`, and ANTLR outputs (`build/antlr/*`, `lib/antlr/python3`) were already present. Note that these tools are not on the default non-interactive `PATH` until `mise` is activated (`eval "$(mise env -s zsh)"` or `/opt/homebrew/bin/mise exec -- ...`).
2. **`node_modules` symlink:** The worktree had no `node_modules`. Created `ln -sf /Users/sto/workspace/datomworld/node_modules node_modules` (identical `package-lock.json`). Because `.gitignore` ignores `node_modules/` (directory trailing slash), the symlink appears as untracked (`?? node_modules`) in `git status`.
3. **Sandbox constraints for Dart/Flutter:** Running `cljd` and `flutter test` inside the default restricted sandbox failed due to blocked writes to `/Users/sto/.config/flutter`, blocked `pub.dev` TLS access for ClojureDart's live analyzer (`dart pub get`), and blocked loopback WebSocket IPC (`HTTP 403`) in `flutter test`. Re-running Dart/Flutter commands outside the sandbox succeeded cleanly.
4. **Auto-generated `.flutter-plugins-dependencies`:** `flutter` updated the tracked `.flutter-plugins-dependencies` metadata file during the Dart run; it was restored via `git checkout -- .flutter-plugins-dependencies` so no tracked files were modified by this verification round.
5. **Concurrent worktree edit observed:** During verification, `src/cljc/datomworld/demo/earth_moon_host.cljc` (01:09:17) and `test/datomworld/demo/earth_moon_host_test.cljc` (01:10:39) were modified by a concurrent fix attempt (`1798326000-fix-r6-earth-moon-flow-dsl.qwen4-max.out.md`, which exited with an API quota error). Both the Node/CLJS lane (`earth-moon-host-test` + full 7-ns CLJS set) and Dart production compilation (`earth-moon-host` + `earth-moon-vm`) were re-verified against the post-01:10:39 files (exact SHA-256 digests recorded above).
