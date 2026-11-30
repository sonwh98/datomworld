Running `cljstyle check`, `bb bootstrap:jolt`, `--test-negative-guile`, and `bb test:jolt-bootstrap-neg` in the background (`task-110`); waiting for results.
Completed-GMT: 2026-11-28 00:17:50 GMT
Completed-Local: 2026-11-28 07:17:50 +07

### Commit
- `fecd18287e8403e300caffde9ba6abbdb76cebc5` — `fix(jolt-bootstrap): gate guile debian packages on required mode and catch launch errors` (pushed to `origin/guile/toolchain`, `459af61e..fecd1828`)

### Per-Finding Disposition
1. **P2 ([jolt-toolchain.edn](file:///Users/sto/workspace/datomworld-guile-toolchain/jolt-toolchain.edn#L107-L125), [src/dev/jolt_bootstrap.clj](file:///Users/sto/workspace/datomworld-guile-toolchain/src/dev/jolt_bootstrap.clj#L403-L435), [docs/agents/build-n-test.md](file:///Users/sto/workspace/datomworld-guile-toolchain/docs/agents/build-n-test.md#L684-L689)) — Fixed:**
   Moved the 5 Guile Debian packages (`libgmp-dev`, `libunistring-dev`, `libgc-dev`, `libffi-dev`, `pkg-config`) from `:os-packages :debian :required` to `:os-packages :debian :guile-required` in [jolt-toolchain.edn](file:///Users/sto/workspace/datomworld-guile-toolchain/jolt-toolchain.edn#L118-L125), leaving the original 6 packages in `:required`. Updated `check-os-packages` in [src/dev/jolt_bootstrap.clj](file:///Users/sto/workspace/datomworld-guile-toolchain/src/dev/jolt_bootstrap.clj#L403-L426) to accept `guile` and merge `:guile-required` only when `(:warning-only guile)` is false. Updated [docs/agents/build-n-test.md](file:///Users/sto/workspace/datomworld-guile-toolchain/docs/agents/build-n-test.md#L684-L689) to reference `:os-packages :debian :guile-required`. Added positive (`:warning-only true`, 6 base packages only -> passes) and negative (`:warning-only false`, 6 base packages only -> fails preflight naming all 5 missing `:guile-required` packages) regression checks in `test-guile-absent!`.
2. **P2 ([src/dev/jolt_bootstrap.clj](file:///Users/sto/workspace/datomworld-guile-toolchain/src/dev/jolt_bootstrap.clj#L117-L157)) — Fixed:**
   Added a local `run-safe` wrapper catching `Exception` around `p/shell` in `check-guile` (`mise where`, `guile --version`, and `guile -c "(display (+ 1 2))"`) so launch errors (such as `IOException`) route through `bail!` (`WARNING:` + `nil` under `:warning-only true`, `fail!` under `:warning-only false`) rather than escaping as uncaught exceptions. Added a regression leg in `test-guile-absent!` using an unlaunchable script (`#!/nonexistent/guile-test-interp`) and verified exit 0 with `WARNING: ... failed to launch` and `unset JOLT_GUILE`.
3. **P3 ([src/dev/jolt_bootstrap.clj](file:///Users/sto/workspace/datomworld-guile-toolchain/src/dev/jolt_bootstrap.clj#L444-L448)) — Fixed:**
   Updated `build/tools/jolt-env.sh` generation to emit `unset JOLT_GUILE` when `guile-bin` is nil/absent, and verified in `test-guile-absent!` by sourcing the generated file in `sh` with `JOLT_GUILE=/stale/guile` pre-set.
4. **P3 ([jolt-toolchain.edn](file:///Users/sto/workspace/datomworld-guile-toolchain/jolt-toolchain.edn#L114-L117)) — Fixed:**
   Updated the comment to record that on `shiva` (`linux-x86_64`, Ubuntu 24.04.5), after the 2026-11-27 `dpkg-query` preflight and installing the missing dev packages, both `mise install guile@3.0.11` and `bb bootstrap:jolt` passed on 2026-11-28.

### Test Outputs
Command (`task-110`, exit 0):
```sh
cljstyle check src/dev/jolt_bootstrap.clj && bb bootstrap:jolt && bb src/dev/jolt_bootstrap.clj --test-negative-guile && bb test:jolt-bootstrap-neg
```
Output:
```text
os-packages: not a Debian-family host; package check skipped
chez 10.4.1 threaded #t /Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme
gambit v4.9.8 /Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi
guile 3.0.11 /Users/sto/.local/share/mise/installs/guile/3.0.11/bin/guile
cmake version 4.4.4 /Users/sto/.local/share/mise/installs/cmake/4.4.4/cmake-4.4.4-macos-universal/CMake.app/Contents/bin/cmake
jolt 25c3a8b7fd4b833412bd708a664e57b6ad67153f with 7 submodules verified
jolt-target: chez (child identity verified)
jolt smoke (+ 1 2) => 3
wrote /Users/sto/workspace/datomworld-guile-toolchain/build/tools/jolt-env.sh
guile-absent gate temporary directory (retained on failure): /Users/sto/workspace/datomworld-guile-toolchain/build/bootstrap-neg/guile-absent-3523993510049705520
mise calls (absent case): ("exec chezscheme@10.4.1 -- which scheme" "exec gambit@4.9.8 -- which gsi" "where guile@9.9.9" "exec cmake@4.4.4 -- which cmake")
mise calls (warning-only=false Debian preflight): ()
mise calls (launch-error case): ("exec chezscheme@10.4.1 -- which scheme" "exec gambit@4.9.8 -- which gsi" "where guile@9.9.8" "exec cmake@4.4.4 -- which cmake")
PASS absent: exit 0 with warning-only and 6 base Debian pkgs
PASS absent: jolt-env.sh emits unset JOLT_GUILE
PASS absent: sourcing jolt-env.sh clears pre-set JOLT_GUILE
PASS absent: mise where called for guile@9.9.9
PASS absent: no mise install or network command attempted
PASS absent: no mise exec against guile
PASS absent: guile@9.9.9 not materialized
PASS required: warning-only false fails preflight on missing guile-required pkgs
PASS launch-error: IOException caught and routed via warning-only bail!
guile-absent negative gate passed; deleted temporary directory: /Users/sto/workspace/datomworld-guile-toolchain/build/bootstrap-neg/guile-absent-3523993510049705520
negative gate temporary directory (retained on failure): build/bootstrap-neg/neg-11754905300237440847
synthetic patch digests: {:sha256 "9b9ca26bb5d80dec94560b59dc24cc162c46ced04243ef7ae09f509f154f9cbb", :files {".gitmodules" {:before "0827dfca2ec71329006617c718a9cdc7e163b3a4c632fd70c1c5bee1e348d949", :after "05c65800805012a830ee5c7a5c402b1d027f7b702cc91d0514ffe8a4da4d2ab8"}}}
PASS unpatched exit 1: patch declared, not live
PASS corrupt exit 1: synthetic.patch sha256 mismatch
PASS applied exit 0: => true
negative gates passed; deleted temporary directory: build/bootstrap-neg/neg-11754905300237440847
```
