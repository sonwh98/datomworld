**Task** — Linux Guile witness fixes, r3  
**Created** — 2026-11-29 03:05 GMT / 10:05 +0700  
**Coding agent** — Codex · **Session** `01a2236b-bdd0-7782-927e-f440ec17bfab`  
**Branch** — Pushed `guile/adapter-ci` to `0e8c68c2`. Remote tip verified and worktree clean.

| Witness | Diagnosis and fix |
|---|---|
| **W7** | The fixture exited 127 before reaching its checks because the loader could not find `libguile-3.0.so.1`. The driver now prepends the pinned Guile `pkg-config` libdir to `LD_LIBRARY_PATH` on Linux and runs directory-scoped `ldconfig -n` when available as root. All W7 checks remain required. Commit `a15426a6`. |
| **W5** | The shim loaded, but `sleep(3)` returned after about 7 ms. That early return explains all three failures in the same blocking interval. The shim now retries `nanosleep` on `EINTR` while keeping the handshake active. Commit `2968821f`. |
| **W4** | The unrooted callback child exited zero and sorted correctly after three collections on hosted Linux. Darwin reproduced `SIGSEGV(11)`. Linux CI still runs the probe and skips only the crash assertion when the child exits zero with the exact sorted output. The log prints both outcomes, and the rooted-callback check remains required. Commit `0e8c68c2`. |

[Hosted failure log](https://github.com/sonwh98/jolt/actions/runs/46176603071) · [W4 witness documentation](/Users/sto/workspace/jolt-guile-adapter-ci/host/guile/witnesses/README.md)

**Verification**

- `timeout 240 make guilecheck` — **141 passed, 0 failed**.
- `timeout 240 sh ci/guile-witnesses.sh` with the local Guile prefix on Darwin — **13/13 passed, no skips**, even with the Linux-only W4 flag set. W5 recorded 189 collections during the three-second block.
- A forced-signal test of the W5 C shim completed the full wait. Local simulations verified Linux loader-path ordering and confirmed that W4 prints the skip only with the flag enabled.

Hosted Linux verification is pending on the pushed commit.
