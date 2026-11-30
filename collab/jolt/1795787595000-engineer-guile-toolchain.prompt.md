Created-GMT: 2026-11-27 13:53:15 GMT
Created-Local: 2026-11-27 20:53:15 +0700 (+07)
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: guile-toolchain

Role: Build & Toolchain Engineer

Implementers:
- Model: gemini-4-argon-high | Assigned: 2026-11-27 20:53:15 +0700 (+07) | Status: active | Rationale: Phase 1 Guile 3.0.11 mise toolchain setup and darwin-arm64 from-source crash diagnosis

Implement Phase 1 of the Guile port (`guile/toolchain` branch in `/Users/sto/workspace/datomworld-guile-toolchain`):

1. **Goal:** Guile `3.0.11` declared in `mise.toml` at an exact pin through a mechanism that works on `darwin-arm64` and `linux-x86_64`, `jolt-toolchain.edn` updated with `:guile` mirroring `:gambit`, `src/dev/jolt_bootstrap.clj` updated with warning-only `check-guile` exporting `JOLT_GUILE` in `build/tools/jolt-env.sh`.

2. **Decision order (Section 6.1, do not re-open):**
   - **Route 1 (first):** Fix the from-source build using the unmodified plugin `https://github.com/mise-plugins/mise-guile#fc5bbf3e48f5ae76045b99d99c096cf72d8db20a` with needed variables declared in `mise.toml` (`[env]` or documented).
     - Prior probe (`collab/jolt/1794971000000-engineer-guile-probe.glm-5.3-flash.findings.md`) crashed on darwin-arm64; Homebrew's `guile` 3.0.11 works and links `/usr/lib/libffi.dylib` (system libffi), Homebrew `bdw-gc`, `libunistring`, `gmp`.
     - Earlier orchestrator test with `FFI_CFLAGS="-I$(xcrun --show-sdk-path)/usr/include/ffi"`, `FFI_LIBS="-lffi"`, `GUILE_CONFIG_OPTIONS="--disable-nls --with-libgmp-prefix=/opt/homebrew/opt/gmp --with-libunistring-prefix=/opt/homebrew/opt/libunistring --with-libreadline-prefix=/opt/homebrew/opt/readline"`, `BDW_GC_CFLAGS="-I/opt/homebrew/opt/bdw-gc/include"`, `BDW_GC_LIBS="-L/opt/homebrew/opt/bdw-gc/lib -lgc"`, `LDFLAGS="-Wl,-rpath,/opt/homebrew/lib"` compiled `libguile-3.0.la` and `guile`, then exited with code 2 at `BOOTSTRAP(stage0) GUILEC ice-9/eval.go`. Investigate `/tmp/guile-mise-probe/install.log` or reproduce in `/tmp/guile-mise-test` to find why `stage0` failed (e.g. `DYLD_LIBRARY_PATH`, `BDW_GC`, `--disable-jit`, macOS hardened runtime / `libguile` rpath, etc.).
   - **Route 2 (only if Route 1 shows the fix must live in the plugin):** Prepare the plugin patch and report it so the orchestrator/owner can fork `sonwh98/mise-guile` and pin its full SHA in `[plugins]`.
   - **Route 3:** If neither works on `darwin-arm64`, stop `darwin-arm64` at that boundary, ensure `linux-x86_64` works (test on `shiva.stigmergy.systems` or `jupiter.stigmergy.systems` in a `~/ci/` scratch dir, never `~/workspace/datomworld`), and report the darwin blocker with exact evidence.

3. **Deliverables in `/Users/sto/workspace/datomworld-guile-toolchain`:**
   - `mise.toml`: add `guile = "3.0.11"` and `[plugins]` entry (keep `[plugins]` as the LAST table in `mise.toml`!).
   - `jolt-toolchain.edn`: add `:guile` mirroring `:gambit`, and any required Debian `:os-packages :debian :required` entries if Linux `mise install guile@3.0.11` needs them, plus macOS `:macos :packages` notes.
   - `src/dev/jolt_bootstrap.clj`: add `check-guile` (resolve binary via `mise` at exact pin `3.0.11`, verify `guile --version` reports `3.0.11`, smoke interpreter `(display (+ 1 2))`, export `JOLT_GUILE` in `build/tools/jolt-env.sh`). **Warning-only** in Phase 1 (never installs anything; prints a warning if missing/mismatched).
   - `docs/agents/build-n-test.md`: document macOS/Linux Guile build prerequisites next to the Gambit notes.
   - Do NOT advance `jolt-toolchain.edn :sha` (that stays `25c3a8b7` until Phase 6).

4. **Verification:**
   - On `darkstar` (if Route 1/2 succeeds) and on one Linux host (`shiva` or `jupiter`), verify `mise install guile@3.0.11`, `mise exec guile@3.0.11 -- guile --version` prints `3.0.11`, and `bb bootstrap:jolt` passes and its output names the Guile binary.
   - Commit changes on `guile/toolchain` in `/Users/sto/workspace/datomworld-guile-toolchain` (following `docs/agents/format.md`, no AI attribution).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report exact files changed, commit SHA, Linux & darwin-arm64 `mise` and `bb bootstrap:jolt` outputs, and any blocker/decision under Section 6.1.
