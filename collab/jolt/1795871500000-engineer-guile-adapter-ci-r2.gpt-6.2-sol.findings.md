**Task** — Hosted Guile CI fixes, r2  
**Created** — 2026-11-29 02:25 GMT / 09:25 +0700  
**Coding agent** — Codex · **Session** `01a2236b-bdd0-7782-927e-f440ec17bfab`  
**Branch** — Pushed `guile/adapter-ci` to `2ed1f983`. Remote tip verified and worktree clean.

### Linux x86-64

The `srfi-14.i.c` rule runs `gawk -f unidata_to_charset.awk`. The adjacent `libpath.h` rule emitted the error. Guile’s configure check saw Ubuntu’s Rust `date` and selected the BSD recipe, which passes `-j`. The build continued past that error and was killed during Scheme bootstrap at the 20-minute timeout. [Hosted log](https://github.com/sonwh98/jolt/actions/runs/46172518881) · [Ubuntu coreutils documentation](https://ubuntu.com/server/docs/reference/other-tools/sudo-rs/)

The build now tests candidate `date` binaries and pins a compatible GNU or BSD implementation on a private `PATH` for configure, build, and install. It prefers `/usr/bin/gnudate` when available and retains the pinned tarball checksum verification. The Linux build timeout is now 40 minutes.

### Darwin arm64

The hosted raw call returned `0/0`, which failed W8’s assertion that it must return `-1/EFAULT`. Locally, a minimal probe reproduced `-1/EFAULT` through Guile and returned `0/0` when a C wrapper forwarded the **same `struct flock` pointer**. Darwin arm64 passes the unnamed variadic pointer on the stack, while Guile’s fixed-arity call passes it in a register. The hosted return therefore provides no reliable evidence about lock acquisition. [Apple arm64 ABI documentation](https://developer.apple.com/documentation/xcode/writing-arm64-code-for-apple-platforms)

The macos-15 job explicitly opts out of IO3a1 and prints both observed outcomes. The audit’s C shim still has to acquire and release the lock, exclude the child while held, and let the child acquire after release. This follows the design’s refusal of arbitrary variadics. The decision is recorded in the [witness README](/Users/sto/workspace/jolt-guile-adapter-ci/host/guile/witnesses/README.md).

### Verification and commits

| Check | Result |
|---|---|
| `timeout 240 make guilecheck` | 141 passed, 0 failed |
| Standalone W8, with and without the hosted flag | Both passed. The default reproduced `EFAULT`, and hosted mode printed `CHECK-SKIP` for IO3a1. |
| `make gambitseedcheck guileseedcheck` with pinned Chez 10.4.1 | Both passed. Direct seed mints with Python absent from `PATH` also matched all four checked-in artifacts. |
| Date selection with an incompatible `date` first on `PATH` | GNU and BSD branches both produced the expected UTC build stamp. |

- `c8fb9229` — Forward-merged the seed fallback at `e4a17301`.
- `a48fdf98` — Fixed date selection and extended the Linux build timeout.
- `2ed1f983` — Gated and documented the unsupported Darwin probe.

Hosted confirmation remains pending for the orchestrator. The pre-existing `clj-kondo` and `test (3/4)` failures are out of scope.
