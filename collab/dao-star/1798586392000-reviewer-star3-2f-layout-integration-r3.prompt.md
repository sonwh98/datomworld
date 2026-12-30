Created-GMT: 2026-12-29 23:19:52 GMT
Created-Local: 2026-12-30 06:19:52 +07
Coding-Agent: codex
Session-ID: 01a2c407-eb64-71d3-9bfd-449c09941b96
# Task: reviewer-star3-2f-layout-integration-r3
Role: Code Reviewer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798586392000 | Status: active | Rationale: Resume original Codex reviewer session to verify final 3 R3 fixes by Gemini

# R3 Review Prompt: `star3-2f` — Verify Final 3 R2 Fixes

The engineer (`agy`, `gemini-4-neon-high`) has completed R3 fixes for all 3 remaining R2 items.
Read:
1. `collab/dao-star/1798586209000-engineer-star3-2f-layout-integration-r3.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`, and `test/dao/gui/layout_integration_test.cljc`

Independent G0 JVM verification by orchestrator already passed:
`clojure -M:test -n dao.gui.layout-integration-test -n dao.star.wgpu-ui-stream-test` → 26 tests, 914 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify all 3 items from your R2 review:
1. **[MAJOR · Item 1]** `:rows :bad` root is rejected cleanly without `ClassCastException` across `extent-index?`, `update-extent`, `total-extent`, `offset-of`, `index-at-offset`, and both 4-arity and 5-arity `window`.
2. **[MAJOR · Item 2]** `consume-text-placement` scans ALL unclaimed matching entries before taking the in-order branch and falls back cleanly (order-independently) when multiple distinct `[px-bounds px-baseline]` entries match the same `(text, origin)`.
3. **[MAJOR · Item 3]** Caller-supplied `:clip-bounds` and `:clip` descriptors are converted to physical coordinates ONCE at the public `lower-ui-node` boundary (`[0 0 5 5]` at `2×` → `[0 0 10 10]`, matching `[6 6 10 10]` vertices).

## Output Format
Include header fields (`Completed-GMT`, `Completed-Local`, `Coding-Agent`, `Session-ID`).
If all 3 items are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
