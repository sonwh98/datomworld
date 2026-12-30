Created-GMT: 2026-12-29 23:25:39 GMT
Created-Local: 2026-12-30 06:25:39 +07
Coding-Agent: agy
Session-ID: 094ff38d-eb12-4a55-8de5-10dad2211d01
# Task: engineer-star3-2f-layout-integration-r5
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798586739000 | Status: active | Rationale: Resume original Gemini author session to prefer claiming exact-text entry before wildcard entry when geometry agrees

# R5 Fix Prompt: `star3-2f` — Claim Exact-Text Entry Before Wildcard When Geometry Agrees

Codex (`gpt-6.2-sol`) verified O(1) indexing and linear scaling (`<= 2 * N`), leaving **1 tiny tie-breaker item** in `collab/dao-star/1798586635000-reviewer-star3-2f-layout-integration-r4.gpt-6.2-sol.findings.md`:

- **[MAJOR] Prefer claiming an exact-text entry before a wildcard (`:text nil`) entry when all matching candidates agree on geometry (`draw2d.cljc:3905, 3927`):**
  - Keep checking BOTH the exact `[exp-px0 exp-py0 node-text]` and wildcard `[exp-px0 exp-py0 nil]` buckets for ambiguity (so conflicting baselines still fall back cleanly).
  - When all matching unclaimed candidates agree on `[px-bounds px-baseline]`, claim the first unclaimed **exact-text** match BEFORE falling back to claiming a **wildcard** match!
  - That guarantees swapping `[wildcard(12), exact-A(12), exact-B(14)]` and `[exact-A(12), wildcard(12), exact-B(14)]` produces identical results for draws `A` then `B` (both orders claim `exact-A(12)` for `A` and leave `wildcard(12)` + `exact-B(14)` conflicting for `B`, so `B` is consistently unsnapped in both orders!).
  - Add that exact two-draw reversed-order regression test in `test/dao/gui/layout_integration_test.cljc`.

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.layout-integration-test -n dao.star.wgpu-ui-stream-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0); keep `.jolt/` clean.
3. Include standard header fields.
