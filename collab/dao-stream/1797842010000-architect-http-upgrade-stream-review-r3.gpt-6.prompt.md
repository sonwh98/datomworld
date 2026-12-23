# Task: Re-review HTTP upgrade r3 against the r2 architecture and stream review

Role: Lead System Architect & Stream Engineer
Target: `docs/design/dao.stream.http.upgrade.md` (r3, including the Prepare `:grant/lease` expiry check patch)
Prior Findings: `collab/dao-stream/1797782356761-architect-http-upgrade-stream-review-r2.gpt-6.findings.md`

## Instructions

1. Read `docs/design/dao.stream.http.upgrade.md` in full and compare it against all seven open findings in `collab/dao-stream/1797782356761-architect-http-upgrade-stream-review-r2.gpt-6.findings.md` (`R2-1` through `R2-7`), as well as the underlying source files (`src/cljc/dao/stream/http.cljc`, `src/cljc/dao/stream/http/wire.cljc`, `src/clj/dao/stream/http/nio.clj`, `src/cljc/dao/stream/ws.cljc`, `src/cljc/dao/stream/ws/upgrade.cljc`, `src/cljc/dao/stream/transit.cljc`, `src/cljc/dao/stream/remote_meet.cljc`, `src/cljc/dao/stream/remote_route.cljc`) and RFC 9110 §7.8.
2. Produce a complete r3 design review with:
   - Overall decision (`approve for commissioning` vs. `revise before commissioning`, with per-milestone sign-off status for M1, M2, M3).
   - Disposition table for `R2-1` through `R2-7` (`Resolved` / `Partial` / `Open`) with exact line citations in r3.
   - Any new or remaining findings (`R3-*`) with severity (`High` / `Medium` / `Low`), role, exact line citations, concrete fix, and gate test.
   - Verification section noting SHA-256 of `docs/design/dao.stream.http.upgrade.md` and what was checked.
3. Do not modify any repository files. Return the complete findings document directly in your response so it can be filed at `collab/dao-stream/1797842010000-architect-http-upgrade-stream-review-r3.gpt-6.findings.md`.
