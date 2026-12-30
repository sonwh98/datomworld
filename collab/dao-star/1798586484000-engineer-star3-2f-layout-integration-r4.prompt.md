Created-GMT: 2026-12-29 23:21:24 GMT
Created-Local: 2026-12-30 06:21:24 +07
Coding-Agent: agy
Session-ID: 094ff38d-eb12-4a55-8de5-10dad2211d01
# Task: engineer-star3-2f-layout-integration-r4
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798586484000 | Status: active | Rationale: Resume original Gemini author session to replace O(N^2) text placement scan with O(1) pre-indexed lookup

# R4 Fix Prompt: `star3-2f` — Index Text Placements Once for O(1) Ambiguity Checks

Codex (`gpt-6.2-sol`) verified all 3 R2 fixes are resolved and left **1 single remaining item** in `collab/dao-star/1798586392000-reviewer-star3-2f-layout-integration-r3.gpt-6.2-sol.findings.md`:

- **[MAJOR] Index text placements once by snapped origin & text so ambiguity checks stay O(1) amortized instead of O(N^2) (`draw2d.cljc:3853`):**
  - When constructing the placement state (`make-placement-state` / `prepare-placements`), pre-index `:texts` once in O(N) into a persistent map keyed by `[px-x px-y text]` (for entries with `:text`) and `[px-x px-y nil]` (for entries without `:text`), mapping to the vector of entry indices in appearance order.
  - In `consume-text-placement`, look up ONLY the bucket(s) for `[snapped-x snapped-y text]` and `[snapped-x snapped-y nil]` (typically 1 entry!) instead of scanning all `(count texts)` entries on every text draw!
  - Preserve the exact ambiguity semantics: if the unclaimed matching candidates in those buckets contain more than one distinct `[px-bounds px-baseline]`, fall back cleanly to unsnapped (order-independently).
  - Add an instrumented regression test in `test/dao/gui/layout_integration_test.cljc` measuring candidate checks for 100 and 200 distinct in-order text draws (asserting linear O(N), e.g., `<= 2 * N` checks instead of `5,150` / `20,300`), while keeping the reversed-entry ambiguity test passing!

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.layout-integration-test -n dao.star.wgpu-ui-stream-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0); keep `.jolt/` clean.
3. Keep changes strictly within your 4 owned files and include standard header fields.
