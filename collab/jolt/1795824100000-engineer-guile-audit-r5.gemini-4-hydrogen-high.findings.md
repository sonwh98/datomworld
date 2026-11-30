I have applied the 4 r5 fixes to `w5-blocking-gc.scm`, `w2-threads.scm`, `w12-perf.scm`, and `w8-files.scm`, verified `GUILE=/bin/false` suppresses `PERF-SUMMARY` and fails `w12-perf.scm`, and launched `sh host/guile/witnesses/run-all.sh`; waiting for the suite to complete.
Completed-GMT: 2026-11-28 00:03:54 GMT
Completed-Local: 2026-11-28 07:03:54 +07

## Fixes Completed

1. **P2 (`w5-blocking-gc.scm`):** Bracketed every accepted GC sample in `b-round!` with two `w5_is_in_c()` reads — `in-c-before?` before `(gc)` and `in-c-after?` after `(gc)` — accepting the round only when both equal `1`, and drained the worker (`rounds-total` advancing past `post-c-total + 2`) before reading the final `in-c-rounds` / `gc-times` snapshot (`rounds-during-block=1034`, `gc-times-during=207` from `71->278`, `NC` `1034->1034` / `total 1381->1728`) in [w5-blocking-gc.scm](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/w5-blocking-gc.scm#L80-L150) and [w5-blocking-gc.out](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/results/w5-blocking-gc.out#L5-L13).
2. **P2 (`w2-threads.scm` & `AUDIT.md`):** Qualified `T6a` in [w2-threads.scm](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/w2-threads.scm#L288-L350) and [AUDIT.md](file:///Users/sto/workspace/jolt-guile-audit/host/guile/AUDIT.md#L141-L152) as a **smoke test** of the standalone fence/publication pattern using a shared atomic box (`%fence-word`, `pub=1000 ack=1000 mismatches=0`) rather than a formal proof of standalone C11 acquire/release ordering ([w2-threads.out](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/results/w2-threads.out#L29-L30)).
3. **P3 (`w12-perf.scm`):** Guarded `boot-median` calculation and `PERF-SUMMARY` output behind `all-boots-ok` (all three child boots exited `0` without signal) in [w12-perf.scm](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/w12-perf.scm#L40-L106); verified `GUILE=/bin/false` prints `median=invalid`, omits `PERF-SUMMARY`, and exits `1` (`W12-VERDICT: FAIL`), while normal `run-all.sh` emits `statuses=(0 0 0) median=155.15499999999997` ([w12-perf.out](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/results/w12-perf.out#L3-L14)).
4. **P3 (`AUDIT.md` & `w8-files.scm`):** Updated `IO5c` in [w8-files.scm](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/w8-files.scm#L296-L306) to assert both `ffi-mtime-ms = -9750` and Guile core `stat:mtime`'s unsigned wrap (`(>= core-pre-mtime 0)`, recorded `18446744073709551606` in [w8-files.out](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/results/w8-files.out#L26-L27)), and updated [AUDIT.md](file:///Users/sto/workspace/jolt-guile-audit/host/guile/AUDIT.md#L327-L340) (Areas 6, 10, Surprises #6, and Phase 2b item 6) to recommend the signed FFI `stat` path (`bytevector-s64-native-ref`) on Linux as well as Darwin.

## Commit

- `f3bace2b` on `guile/audit`: `audit(guile): close r5 consensus findings in w2, w5, w8, w12, and AUDIT.md`

## Run-All Result

- Executed `sh host/guile/witnesses/run-all.sh` (with `BypassSandbox: true` required for `w9-net` UDP loopback `sendto`):
  - `RUN-ALL: PASS (every expected verdict marker present in /Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/results/)` — 13/13 witnesses exited `0` (`W0-VERDICT: PASS` through `W12-VERDICT: PASS`).
