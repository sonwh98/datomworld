Created-GMT: 2026-11-29 03:05:00 GMT
Created-Local: 2026-11-29 10:05:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (resume by state; your 3c session continues here)
# Task: Fix the Linux witness-environment failures on `guile/adapter-ci` (r3)

Role: Engineer (fix round, continuation of your 3c work)

The `date` fix landed: **Guile 3.0.11 now builds and bootstraps on the
Linux runners** and `Guile qualification (Darwin arm64)` is GREEN. The
remaining Linux failure (run 46176603071) is downstream: the witnesses
run against the freshly built tree but the runner's dynamic loader can't
find `libguile-3.0.so.1` for compiled fixtures (libtool's own output
says it: "add LIBDIR to the LD_LIBRARY_PATH environment variable" —
`make install` ran `ldconfig -n` but the CI script doesn't extend
LD_LIBRARY_PATH). Worktree
`/Users/sto/workspace/jolt-guile-adapter-ci`, tip `2ed1f983`, clean.

## Triage (from run 46176603071 logs; use `gh run view ... --log-failed` read-only if you need more)

- W0, W1, W2, W3, W6: PASS on Linux.
- W4 (`w4-errno`): the only failing check is CL2b — "retaining ONLY the
  raw address and dropping the <pointer> SIGSEGVs". On a non-moving
  bdw-gc this check's expectation may not hold the way it does on the
  local darwin build (or the segfault is masked/absent because the
  fixture loaded a stale/mismatched libguile). Re-derive the check's
  expectation from AUDIT.md and the design: if the check asserts a
  darwin/collector-specific behavior, gate it per the degradation rules
  (environment-gated skip with BOTH outcomes printed, documented), never
  silent.
- W5: 3 failing checks (CL2b sibling + "A's C call really blocked" +
  "GC rounds during block") — likely the same libguile-load problem for
  the C handshake fixture, same remedy.
- W7: all 5 checks fail with `w7-fixture: error while loading shared
  libraries: libguile-3.0.so.1` — purely the loader path.
- W8: green on Darwin already.

## Required work

1. Make `ci/guile-witnesses.sh` (or the witness driver) export
   `LD_LIBRARY_PATH=<installed libguile libdir>` (and call `ldconfig`
   if root, or use `libtool --mode=execute`/rpath alternatives) so the
   compiled fixtures resolve the freshly installed libguile. Keep it
   environment-robust (works whether the libdir is /opt/guile/lib or a
   temp prefix).
2. Then re-triage W4/W5 from the SAME run's logs with the loader fix in
   mind: separate "check cannot run because fixture didn't load" from
   "check genuinely fails on this platform". For any genuine
   platform-divergent expectation, apply the degradation rules with
   printed evidence and a README/witness comment.
3. Re-verify locally what applies locally (guilecheck 141/0 expected
   unchanged; witness run on darwin must stay 13/13 with no new skips on
   darwin). Conventional commits; push `guile/adapter-ci`.

## Deliverable

Final message: standard header fields, per-witness disposition (loader
fix vs genuine divergence vs gated skip with printed evidence),
commands and outcomes, commit SHAs.
