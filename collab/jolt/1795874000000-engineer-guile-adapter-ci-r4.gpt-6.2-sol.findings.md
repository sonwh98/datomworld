**Task** — W11 Darwin libcrypto resolution, r4  
**Created** — 2026-11-29 04:05 GMT / 11:05 +0700  
**Coding agent** — Codex · **Session** `01a2236b-bdd0-7782-927e-f440ec17bfab`  
**Branch** — Pushed `guile/adapter-ci` at `996b7ded732901df383d441f894012fcbaf3e148`. Remote tip verified and worktree clean.

[W11](/Users/sto/workspace/jolt-guile-adapter-ci/host/guile/witnesses/w11-crypto.scm) now tries `$(brew --prefix openssl@3)/lib/libcrypto.3.dylib` on Darwin, using `/opt/homebrew/opt/openssl@3/lib/libcrypto.3.dylib` when Homebrew cannot supply a prefix. If the absolute load fails, W11 probes bare `libcrypto` in a child process. A clean probe supplies the resolved absolute path. Apple’s unsafe-load warning produces an explicit OpenSSL capability refusal and exit 1. Linux tries `libcrypto.so.3` before the bare names.

- `timeout 240 sh ci/guile-witnesses.sh "$out"` with mise Guile 3.0.11 — **13/13 passed** with `DYLD_LIBRARY_PATH` and `GUILE_EXTENSIONS_PATH` unset. W11 printed the loaded Homebrew dylib path.
- `timeout 240 make guilecheck` — **141 passed, 0 failed**.
- Targeted W11 runs verified the no-Homebrew default, a successful bare-name fallback, and a controlled refusal when the Apple stub aborted during `dlopen`.
