Created-GMT: 2026-11-28 00:01:40 GMT
Created-Local: 2026-11-28 07:01:40 +0700 (+07)
Coding-Agent: agy
Session-ID: 289c59b6-b26f-4014-a8e2-cb58bce46901

# Task: guile-audit-r5

Role: VM & Host Adapter Engineer

Implementers:
- Model: gemini-4-hydrogen-high | Assigned: 2026-11-28 07:01:40 +0700 (+07) | Status: active | Rationale: Close remaining 4 findings from codex r4 consensus

`codex` (`gpt-6.2-sol`) marked 7/11 findings Resolved and left 4 open/partially resolved in `e4eb8c3b`:
1. **P2 (`w5-blocking-gc.scm:86`):** Bracket each accepted GC sample with two active-flag reads (before and after `(gc)`) and drain the worker before taking the final snapshot.
2. **P2 (`w2-threads.scm:298` & `AUDIT.md`):** Qualify `T6a` in `w2-threads.scm` and `AUDIT.md` as a smoke test of the fence/publication pattern (rather than claiming it proves standalone C11 acquire/release ordering).
3. **P3 (`w12-perf.scm:45`):** Compute and publish the `PERF-SUMMARY` boot median only after validating all three child exits (`exit=0`).
4. **P3 (`AUDIT.md:339` & `w8-files.scm`):** Recommend the signed FFI `stat` path (`bytevector-s64-native-ref`) on Linux too (since Guile 3.0.11 `filesys.c` uses `scm_from_ulong` for `st_mtime`), and assert it in `IO5c`.

Fix these 4 items in a new commit on `guile/audit`, re-run `sh host/guile/witnesses/run-all.sh` (`RUN-ALL: PASS`, 13/13), and commit (imperative message, no AI attribution).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report the 4 fixes, commit SHA, and `run-all.sh` result.
