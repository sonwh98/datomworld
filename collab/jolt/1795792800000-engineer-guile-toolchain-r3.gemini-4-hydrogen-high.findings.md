Running the bootstrap negative gates (`--test-negative-guile` and `--test-negative`) in the background (`task-48`); waiting for completion before starting the fresh `mise install guile@3.0.11` build.
Launched `mise install guile@3.0.11` in the background (`task-53`) and verified `cljstyle check src/dev/jolt_bootstrap.clj` passed; waiting for `task-53` to complete.
`mise install guile@3.0.11` succeeded, `guile --version` reports `3.0.11`, smoke `(display (+ 1 2))` prints `3`, and `mise env -s bash | grep -c LDFLAGS` prints `0`. Waiting for `bb bootstrap:jolt` and both negative gates (`task-60`) to finish.
Completed-GMT: 2026-11-27 23:16:14 GMT
Completed-Local: 2026-11-28 06:16:14 +07

### Commits (pushed to `origin/guile/toolchain`, `a8c3f49a..459af61e`)
- `2d7eee5376b408a9269c53a5a9e00d3b27735ce0` — `fix(mise): scope guile configure options to GUILE_CONFIG_OPTIONS only` ([mise.toml](file:///Users/sto/workspace/datomworld-guile-toolchain/mise.toml), [docs/agents/build-n-test.md](file:///Users/sto/workspace/datomworld-guile-toolchain/docs/agents/build-n-test.md))
- `832e3e35e63aecd4015a01178bb609ef35321d3a` — `docs(jolt-toolchain): clarify shiva Linux check ran only dpkg preflight` ([jolt-toolchain.edn](file:///Users/sto/workspace/datomworld-guile-toolchain/jolt-toolchain.edn))
- `459af61e09b695f56a901e0441d613b5f9f78ebc` — `fix(jolt-bootstrap): resolve guile via mise where and add absent-pin gate` ([src/dev/jolt_bootstrap.clj](file:///Users/sto/workspace/datomworld-guile-toolchain/src/dev/jolt_bootstrap.clj))

*(Note: `collab/jolt/1795792000000-reviewer-guile-toolchain.gemini-4-argon-high.findings.md` was not present in the workspace; all fixes were verified against [build/guile-toolchain-r3-brief.md](file:///Users/sto/workspace/datomworld-guile-toolchain/build/guile-toolchain-r3-brief.md).)*

### Summary of Changes
- **P1 ([src/dev/jolt_bootstrap.clj](file:///Users/sto/workspace/datomworld-guile-toolchain/src/dev/jolt_bootstrap.clj))**: `check-guile` resolves the install directory via `mise where guile@<version>` (never `mise exec` or `PATH`), verifies non-blank directory, regular executable `<where>/bin/guile`, pinned `--version`, and `(display (+ 1 2))` smoke, or warns and returns `nil` when `:warning-only` is true. Added `test-guile-absent!` (`--test-negative-guile`).
- **P2 ([mise.toml](file:///Users/sto/workspace/datomworld-guile-toolchain/mise.toml), [docs/agents/build-n-test.md](file:///Users/sto/workspace/datomworld-guile-toolchain/docs/agents/build-n-test.md))**: Removed `LDFLAGS`, `FFI_CFLAGS`, `FFI_LIBS`, `BDW_GC_CFLAGS`, `BDW_GC_LIBS`, and the "keg-only" comment from `[env]`, leaving only `GUILE_CONFIG_OPTIONS` (`--disable-nls --with-libgmp-prefix=... --with-libunistring-prefix=... --with-libreadline-prefix=... ac_cv_func_pipe2=no` on macOS, empty on Linux); Homebrew `pkg-config` resolves `bdw-gc` and SDK `libffi` and all Homebrew dependencies link by absolute install name (no `LDFLAGS` or `LIBFFI_*` needed).
- **P3 ([jolt-toolchain.edn](file:///Users/sto/workspace/datomworld-guile-toolchain/jolt-toolchain.edn#L111-L115))**: Clarified that `shiva` (2026-11-27) ran only the `dpkg-query` fail-closed preflight and `mise install`/bootstrap are still pending `sudo apt-get install -y libgc-dev libgmp-dev libunistring-dev`.

### Verification Commands & Outputs

#### 1. P1 Negative Test (`--test-negative-guile`) and Patch Negative Gate (`--test-negative`)
Command:
```sh
bb src/dev/jolt_bootstrap.clj --test-negative-guile && bb test:jolt-bootstrap-neg
```
Output (exit 0):
```text
guile-absent gate temporary directory (retained on failure): /Users/sto/workspace/datomworld-guile-toolchain/build/bootstrap-neg/guile-absent-18289039940959203012
mise calls during the run: ("exec chezscheme@10.4.1 -- which scheme" "exec gambit@4.9.8 -- which gsi" "where guile@9.9.9" "exec cmake@4.4.4 -- which cmake")
PASS exit 0 with warning-only
PASS JOLT_GUILE unset in jolt-env.sh
PASS mise where called for guile@9.9.9
PASS no mise install or network command attempted
PASS no mise exec against guile
PASS guile@9.9.9 not materialized
guile-absent negative gate passed; deleted temporary directory: /Users/sto/workspace/datomworld-guile-toolchain/build/bootstrap-neg/guile-absent-18289039940959203012
negative gate temporary directory (retained on failure): build/bootstrap-neg/neg-5637357426250986124
synthetic patch digests: {:sha256 "9b9ca26bb5d80dec94560b59dc24cc162c46ced04243ef7ae09f509f154f9cbb", :files {".gitmodules" {:before "0827dfca2ec71329006617c718a9cdc7e163b3a4c632fd70c1c5bee1e348d949", :after "05c65800805012a830ee5c7a5c402b1d027f7b702cc91d0514ffe8a4da4d2ab8"}}}
PASS unpatched exit 1: patch declared, not live
PASS corrupt exit 1: synthetic.patch sha256 mismatch
PASS applied exit 0: => true
negative gates passed; deleted temporary directory: build/bootstrap-neg/neg-5637357426250986124
```

#### 2. `mise env` Check (macOS)
Command:
```sh
mise env -s bash | grep -c LDFLAGS || true
```
Output:
```text
mise WARN  missing: flutter@3.47.8
0
```
`mise env -s bash` sets only `ANDROID_HOME`, `ANDROID_SDK_ROOT`, `GUILE_CONFIG_OPTIONS`, `JAVA_HOME`, and `PATH`.

#### 3. Fresh `mise install guile@3.0.11`, Binary Smoke, Linking, and `bb bootstrap:jolt`
Cleanup + fresh install command (`task-53`, ~13 min, exit 0):
```sh
mise uninstall guile@3.0.11
mise install guile@3.0.11
```
Verification commands:
```sh
mise where guile@3.0.11 && GDIR=$(mise where guile@3.0.11) && "$GDIR/bin/guile" --version && "$GDIR/bin/guile" -c '(display (+ 1 2)) (newline)' && otool -L "$GDIR/bin/guile" "$GDIR/lib/libguile-3.0.dylib"
```
Output (exit 0):
```text
/Users/sto/.local/share/mise/installs/guile/3.0.11
guile (GNU Guile) 3.0.11
Copyright (C) 2024 Free Software Foundation, Inc.

License LGPLv3+: GNU LGPL 3 or later <http://gnu.org/licenses/lgpl.html>.
This is free software: you are free to change and redistribute it.
There is NO WARRANTY, to the extent permitted by law.
3
/Users/sto/.local/share/mise/installs/guile/3.0.11/bin/guile:
	/Users/sto/.local/share/mise/installs/guile/3.0.11/lib/libguile-3.0.1.dylib (compatibility version 9.0.0, current version 9.1.0)
	/opt/homebrew/opt/bdw-gc/lib/libgc.1.dylib (compatibility version 1.0.0, current version 1.5.6)
	/usr/lib/libffi.dylib (compatibility version 1.0.0, current version 40.0.0)
	/opt/homebrew/opt/libunistring/lib/libunistring.5.dylib (compatibility version 8.0.0, current version 8.1.0)
	/usr/lib/libiconv.2.dylib (compatibility version 7.0.0, current version 7.0.0)
	/opt/homebrew/opt/gmp/lib/libgmp.10.dylib (compatibility version 16.0.0, current version 16.0.0)
	/usr/lib/libSystem.B.dylib (compatibility version 1.0.0, current version 1359.40.3)
/Users/sto/.local/share/mise/installs/guile/3.0.11/lib/libguile-3.0.dylib:
	/Users/sto/.local/share/mise/installs/guile/3.0.11/lib/libguile-3.0.1.dylib (compatibility version 9.0.0, current version 9.1.0)
	/opt/homebrew/opt/bdw-gc/lib/libgc.1.dylib (compatibility version 1.0.0, current version 1.5.6)
	/usr/lib/libffi.dylib (compatibility version 1.0.0, current version 40.0.0)
	/opt/homebrew/opt/libunistring/lib/libunistring.5.dylib (compatibility version 8.0.0, current version 8.1.0)
	/usr/lib/libiconv.2.dylib (compatibility version 7.0.0, current version 7.0.0)
	/opt/homebrew/opt/gmp/lib/libgmp.10.dylib (compatibility version 16.0.0, current version 16.0.0)
	/usr/lib/libSystem.B.dylib (compatibility version 1.0.0, current version 1359.40.3)
```

Bootstrap command & output (exit 0):
```sh
bb bootstrap:jolt && cat build/tools/jolt-env.sh
```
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
# written by bb bootstrap:jolt from jolt-toolchain.edn; do not edit
export JOLT_CHEZ='/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme'
export JOLT_GAMBIT='/Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi'
export JOLT_GUILE='/Users/sto/.local/share/mise/installs/guile/3.0.11/bin/guile'
export JOLT_HOME='/Users/sto/workspace/datomworld-guile-toolchain/build/tools/jolt'
export JOLT_PATCHES='/Users/sto/workspace/datomworld-guile-toolchain/build/tools/jolt-patches.edn'
```
