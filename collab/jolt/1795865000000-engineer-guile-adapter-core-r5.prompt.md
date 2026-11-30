Created-GMT: 2026-11-28 12:55:00 GMT
Created-Local: 2026-11-28 19:55:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: pending (resumes conversation 14711323-499e-4fc4-8fe6-06d3ea0618a5)
# Task: Resolve the remaining 3a review findings (r5, narrow)

Role: Engineer (fix round r5 on `guile/adapter-core`, worktree
/Users/sto/workspace/jolt-guile-adapter-core, branch tip 58b4fe3c)

The r2 confirmation round confirmed most of your r4 work RESOLVED. Four
items remain (full detail in
`/Users/sto/workspace/datomworld/collab/jolt/1795864500000-reviewer-guile-adapter-core-r2.gpt-6.2-sol.findings.md`,
findings 5-nit, 6, 7, 10):

1. **P1-6 publication qualification, two open exit criteria** (DESIGN.md:49
   and :68):
   - Native JIT ordering across fence calls: the design requires evidence
     about native JIT lowering of payload accesses around
     `memory-order-acquire`/`memory-order-release` calls, not only
     bytecode ordering plus empirical races. Add the evidence the design
     asks for (e.g. a Guile JIT/native inspection route per the audit's
     w2 evidence) or, if Guile's runtime genuinely cannot provide it,
     degrade honestly: mark the criterion as qualified-by-witness +
     empirical races with the limitation recorded, and say so in the gate
     output — but first try to produce the evidence.
   - Per-registration cache validation: validate the PIC/instance-site
     cache against uncached answers after EACH registration (not only
     after the batch watermark), verify complete observed payloads (all
     descriptor/method pairs, not just `vector?`), and make the instance
     race comparison independent of the verdict memo (e.g. compare
     against a walk that bypasses the memo).
2. **P1-5 nit**: in the Makefile recipes, a helper-build or cache-directory
   failure currently falls through the `&&` chain into the probe because
   the chain ends in `;` (Makefile:1517). Exit at the failing prerequisite.
3. **P2-7 subprocess leak**: `sa-run-process` clears `opened` before the
   returned ports are configured; an exception at the port-configuration
   step leaks 3 fds and orphans the spawned child (reviewer's live probe:
   fd count 10 → 13, child reaped by `waitpid -1` without returning the
   PID). Keep the fds and child ownership inside the cleanup scope through
   full configuration.
4. **P2-10 broadcast probe**: synchronize on all four waiters actually
   reaching `condition-wait` before signaling, so the test cannot pass
   with late-starting workers; implement the timed self-acquire check
   honestly (rename or restructure — no advertisement of a check the
   probe does not perform).

Then re-run foreground with timeouts: `make guilecheck` (expect ≥127
passes with the new assertions), `CHEZ=<mise scheme> make adaptercheck`,
and the specific repro shapes the reviewer listed. Do not modify
DESIGN.md or AUDIT.md. Commit in coherent conventional commits.

## Deliverable

Final message: standard header fields, per-item disposition with evidence,
commit SHAs, exact commands and outcomes.
