Created-GMT: 2026-11-28 16:17:00 GMT
Created-Local: 2026-11-28 23:17:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: glm
Session-ID: pending (provider-generated)
# Task: Confirm resolution of the 3a review findings (r3 confirmation)

Role: Reviewer (confirmation of the r4/r5 fix rounds on `guile/adapter-core`)

You are the independent confirmation reviewer for Phase 3a of the Guile
port. Prior rounds: r1 review by codex gpt-6.2-sol (REJECT, 6 P1), r4 fixes
by agy gemini-4-hydrogen-high (3 commits), r2 confirmation by codex
(4 items still open), r5 fixes by codex gpt-6.2-sol (3 commits). You are
GLM-family: neither the implementer nor any prior reviewer in this loop is
GLM, and you implemented nothing on this slice.

## Object under review

Branch `guile/adapter-core`, tip `c02320c5`, read-only clone at
`/Users/sto/workspace/jolt-guile-adapter-core` (base `guile/design@e25811a0`).

## Inputs (read first)

1. r1 review findings (the origin of the loop):
   `/Users/sto/workspace/datomworld/collab/jolt/1795863500000-reviewer-guile-adapter-core.gpt-6.2-sol.findings.md`
2. r2 confirmation (what remained open):
   `/Users/sto/workspace/datomworld/collab/jolt/1795864500000-reviewer-guile-adapter-core-r2.gpt-6.2-sol.findings.md`
3. r5 fix report (the last fixes, with per-item evidence):
   `/Users/sto/workspace/datomworld/collab/jolt/1795865300000-engineer-guile-adapter-core-r5.gpt-6.2-sol.findings.md`
4. The design ruling: `host/guile/DESIGN.md` in the clone (sections
   "Threading, publication and control", "Gates and CI", slice-3a row).
5. The four remaining items were: (a) native JIT fence-ordering evidence
   across `memory-order-acquire`/`release` calls (new witness
   `host/guile/witnesses/w2-fence-jit.scm`); (b) per-registration
   PIC/instance cache validation with complete payload checks and
   memo-independent comparison; (c) Makefile prerequisite fail-fast;
   (d) subprocess cleanup scope through port configuration; (e) broadcast
   probe waiter synchronization + honest timed self-acquire.

## Orchestrator-verified (do not re-run; rely on these)

On tip `c02320c5`: `make guilecheck` 132 passed 0 failed exit 0;
`CHEZ=<mise scheme> make adaptercheck` both legs satisfied;
`JOLT_REQUIRE_GUILE=1 GUILE_GUILE=/usr/bin/true make adaptercheck` exit 2;
`make unit` 2511/2511.

## Required work

Foreground, read-only, generous timeouts. Verify the four open items are
genuinely resolved by reading the new code and, where a live repro exists
in the prior findings (e.g. the injected subprocess-fault shape, the
`/usr/bin/true` case, the escape-reuse shape), re-running it read-only.
Confirm no NEW defect was introduced by the fixes (the diff range is
58b4fe3c..c02320c5 for r5; 4ad79e85..58b4fe3c for r4 — read both).
Verify the claimed JIT witness actually shows the claimed ordering
(`host/guile/witnesses/w2-fence-jit.scm` output).

## Rules

- Modify no file; commit nothing. Findings in your final message only.
- Every finding: severity (P1/P2/P3) with file:line evidence.
- Do not ask the owner questions.

## Deliverable

Final message starting with standard header fields (Created-GMT,
Created-Local, Coding-Agent, Session-ID), per-item
RESOLVED/NOT-RESOLVED with evidence, any new findings, and the verdict:
**ACCEPT** or **REJECT** (exact blockers if REJECT). The orchestrator
promotes it to
`collab/jolt/1795866100000-reviewer-guile-adapter-core-r3.glm-5.3.findings.md`.
