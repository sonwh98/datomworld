Created-GMT: 2026-12-29 23:30:07 GMT
Created-Local: 2026-12-30 06:30:07 +07
Coding-Agent: codex
Session-ID: 01a2c401-a898-7572-8efe-9670e0f230c1
# Task: reviewer-html-2-datastar-router-r5
Role: Code Reviewer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798587007000 | Status: active | Rationale: Resume original Codex reviewer session to verify R5 monotonic projection revision fix

# R5 Review Prompt: `html-2` — Verify Monotonic `daoProjectionRevision` Guard

The engineer (`agy`, `gemini-4-neon-high`) has completed the R5 fix for the single remaining R4 item.
Read:
1. `collab/dao-star/1798586888000-engineer-html-2-datastar-router-r5.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html/router.cljc` and `test/yang/html/router_test.cljc`

Independent G0 JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html.router-test` → 10 tests, 293 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify:
- Server emits monotonically increasing `"daoProjectionRevision"` in `:signals` across initial HTML shell, SSE subscription patches, and `409` stale POST reprojections.
- Adapter tracks `state.lastAppliedRevision` and drops any response pair whose `daoProjectionRevision < state.lastAppliedRevision` BEFORE morphing the DOM or merging signals, so a delayed older POST response cannot roll back a newer SSE subscription patch (inverse-interleaving test).

## Output Format
Include header fields (`Completed-GMT`, `Completed-Local`, `Coding-Agent`, `Session-ID`).
If resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
