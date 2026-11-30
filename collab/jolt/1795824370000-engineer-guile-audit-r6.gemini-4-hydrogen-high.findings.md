I have applied the 2 final r6 P2 fixes to `w5-blocking-gc.scm` and `host/guile/AUDIT.md`, and launched `sh host/guile/witnesses/run-all.sh` under the watchdog; waiting for completion.
Completed-GMT: 2026-11-28 00:07:43 GMT
Completed-Local: 2026-11-28 07:07:43 +07

## Fixes Completed

1. **`w5-blocking-gc.scm:88` (P2):** Updated `b-round!` in [w5-blocking-gc.scm](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/w5-blocking-gc.scm#L80-L102) so `(gc-stats)` is captured once into `s` strictly **between** the two active-flag reads (`a1 = (= (w5-is-in-c) 1)` before `(gc)` and `a2 = (= (w5-is-in-c) 1)` after `(gc-stats)`), accepting the sample only when `(and a1 a2)` (`rounds-during-block=1020`, `gc-times-during=204` from `72->276`, `NC` `1020->1020`, `total 1370->1718` in [w5-blocking-gc.out](file:///Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/results/w5-blocking-gc.out#L5-L13)).
2. **`AUDIT.md:507` & threads tier (P2):** Marked standalone `memory-order-acquire` / `memory-order-release` fence compliance as **unverified** (not optional) in [AUDIT.md](file:///Users/sto/workspace/jolt-guile-audit/host/guile/AUDIT.md#L58) (Capability matrix row 2), [AUDIT.md](file:///Users/sto/workspace/jolt-guile-audit/host/guile/AUDIT.md#L141-L152) (Area 2 Fences), and [AUDIT.md](file:///Users/sto/workspace/jolt-guile-audit/host/guile/AUDIT.md#L509-L515) (Phase 2b to-do item 2), requiring a Phase 2b implementation (e.g., compiled C `atomic_thread_fence` helper or verified fence lowering) that establishes acquire/release ordering in the host's `seq.ss` publication pattern.

## Commit

- `f5c80d00` on `guile/audit`: `audit(guile): close final r6 P2 items in w5 and AUDIT.md`

## Run-All Result

- Executed `sh host/guile/witnesses/run-all.sh` (with `BypassSandbox: true` required for `w9-net` UDP loopback `sendto`):
  - `RUN-ALL: PASS (every expected verdict marker present in /Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/results/)` — 13/13 witnesses exited `0` (`W0-VERDICT: PASS` through `W12-VERDICT: PASS`).
