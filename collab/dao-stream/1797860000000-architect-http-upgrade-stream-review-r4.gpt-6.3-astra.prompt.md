# Task: Re-review HTTP upgrade r4 against R3-1 through R3-9

Role: Lead System Architect & Stream Engineer
Target: `docs/design/dao.stream.http.upgrade.md` (r4)
Prior Findings: `collab/dao-stream/1797842010000-architect-http-upgrade-stream-review-r3b.gpt-6.3-astra.findings.md`

## Instructions

1. Read `docs/design/dao.stream.http.upgrade.md` (r4) in full and verify every one of the nine blocking findings from your r3 review (`R3-1` through `R3-9`), cross-checked against the governing contracts (`dao.lease.md`, `dao.stream.md`, `dao.stream.http.md`, `dao.stream.ws.md`, RFC 9110 §7.8, WHATWG WebSockets) and live source files.
2. Produce a concise r4 review report with:
   - Per-milestone commissioning decision (M1, M2, M3: `Approved` vs. `Withheld`).
   - Disposition table for `R3-1` through `R3-9` (`Resolved` / `Partial` / `Open`) with exact line citations in r4.
   - Any new or remaining blockers (`R4-*`), if any.
   - Verification section noting SHA-256 of `docs/design/dao.stream.http.upgrade.md`.
3. Do not modify any repository files. Return the complete findings document directly in your response.
