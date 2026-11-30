Created-GMT: 2026-11-29 02:25:00 GMT
Created-Local: 2026-11-29 09:25:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (resume by state; your 3c session's context continues here)
# Task: Fix the two hosted-CI failures on `guile/adapter-ci` (r2)

Role: Engineer (fix round, continuation of your 3c work)

Your 3c CI wiring got its first hosted execution (run 46172518881,
branch `guile/adapter-ci`). The orchestrator's review passed; two hosted
environment failures must be fixed. Branch tip is `04ed5699`; worktree
`/Users/sto/workspace/jolt-guile-adapter-ci` (clean).

## Failure 1 — Linux x86-64 shards: build-guile.sh dies inside libguile

All four Linux shards run `timeout 20m sh ci/build-guile.sh /opt/guile
"$(nproc)"`. Configure completes; the build reaches
`Making all in libguile` and dies right after `GEN srfi-14.i.c` with a
Rust-clap-style error: `error: unexpected argument '-j' found`. The same
script (same commit) runs correctly to completion on shiva
(linux-x86_64, GNU make), so a binary on the GitHub runner's PATH that
libguile's `srfi-14.i.c` GEN rule invokes is shadowed by a Rust CLI that
rejects `-j`. Diagnose: identify exactly what command the rule runs
(`grep srfi-14 libguile Makefile.am` / the generated Makefile), list
candidates, and fix robustly — e.g. invoke the needed tool by absolute
path (`/usr/bin/<tool>`) in the script's environment, or sanitize PATH
inside build-guile.sh for the make invocation. Use `gh run view
46172518881 --repo sonwh98/jolt --log-failed` (read-only) for the exact
surrounding lines. Whatever the shadowed tool is, the fix must not weaken
the checksum verification or the runner-independence of the script.

## Failure 2 — Darwin job: W8 fcntl F_SETLK probe EFAULT

`Guile qualification (Darwin arm64)` runs the 13 witnesses;
`CHECK-FAIL IO3a1 direct variadic fcntl F_SETLK fails EFAULT(14) on
darwin-arm64`, verdict `W8-VERDICT: FAIL (1 failed checks)`. Locally
(darkstar, darwin 25.6 arm64) the same 13 witnesses pass. The hosted
runner is macos-15. EFAULT means the struct address Guile passes is bad
under that runner's libffi/ABI combination — likely a struct-layout or
alignment difference in the F_SETLK flock argument marshaling between
the local and hosted libffi. Diagnose with a minimal probe (read the
witness file, find the IO3a1 check, reproduce the marshaling), then fix
per the audit's rules: if the hosted environment genuinely cannot pass
this probe safely, the honest fix is a documented darwin-specific
degradation or an explicit environment-gated skip with printed evidence
(NOT a silent skip) — decide by the design's degradation matrix and
AUDIT.md, and record the decision.

## Also (mechanical)

- Forward-merge `origin/guile/adapter-gates@e4a17301` (gen-seed python3
  fallback) into `guile/adapter-ci` so Android 2/3 stops failing; re-run
  the seed gates locally after the merge.
- The remaining `clj-kondo` and `test (3/4)` failures are pre-existing on
  the lineage (documented; out of scope).

## Verification

Foreground, timeouts: after fixes, re-run locally `make guilecheck`
(expect 141/0), the W8 witness standalone, `sh ci/build-guile.sh` smoke
on shiva if reachable is NOT required — validate the PATH-sanitization
logic locally instead; the orchestrator will push and read the next CI
run. Do not modify DESIGN.md/AUDIT.md. Conventional commits; push
`guile/adapter-ci`.

## Deliverable

Final message: standard header fields, per-failure diagnosis (what
exactly was shadowed / why EFAULT), the fix and its honest-degradation
rationale if any, commands and outcomes, commit SHAs, unfinished work.
