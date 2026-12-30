Created-GMT: 2026-12-29 23:14:45 GMT
Created-Local: 2026-12-30 06:14:45 +07
Coding-Agent: codex
Session-ID: 01a2c407-eb64-71d3-9bfd-449c09941b96
# Task: reviewer-star3-2f-layout-integration-r2
Role: Code Reviewer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798586085000 | Status: active | Rationale: Resume original Codex reviewer session to verify all 8 R2 fixes by Gemini

# R2 Review Prompt: `star3-2f` — Verify All 8 R1 Fixes

The engineer (`agy`, `gemini-4-neon-high`) has completed R2 fixes for all 8 findings from your R1 review.
Read:
1. `collab/dao-star/1798585500000-engineer-star3-2f-layout-integration-r2.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`, and `test/dao/gui/layout_integration_test.cljc`

Independent G0 JVM verification by orchestrator already passed:
`clojure -M:test -n dao.gui.layout-integration-test -n dao.star.wgpu-ui-stream-test` → 26 tests, 888 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify all 8 items from your R1 review:
1. **[BLOCKER]** Malformed index guards (`:capacity 0`, negative totals, corrupted deep branches) validated before delegation; 4-arity & 5-arity `window` degrade cleanly without infinite loops/OOM.
2. **[MAJOR]** Exact canonical `1e-6` occurrence-bound placement matching with non-discarding cursor (`x = 0.500005` at `1×` rejected vs `[0 0 4 4]`, stale `:px-baseline 9000` rejected, ambiguous duplicates fall back cleanly, skipped/reordered/repeated-text fixtures).
3. **[MAJOR]** Physical-space `:clip-bounds`, `:inv-transform`, and `:surface-extent` consistent with emitted vertices (`2×` nested clip fixture).
4. **[MAJOR]** Logical-first path glyph placement before uniform DPI scaling.
5. **[MAJOR]** Integer physical framebuffer extent used for BOTH projection matrix and root clip (`[81 41]` at `1.25×` fractional-product fixture).
6. **[MAJOR]** Strict sidecar & `:dpi-scale` validation before activating physical lowering, and preserved pre-cull shape validation on the legacy no-sidecar fragment path.
7. **[MAJOR]** Canonical `:start` in 5-arity indexed `window` (`[1 1]` at `0.9999998` → `1`, zero-height viewport at `0` → `0`).
8. **[MAJOR]** Pinned golden replay expectation + Gate G7 dual-peer parity check (`yang.gui`/`wgpu` + `yang.html/render` from the same Stage 2 input).

## Output Format
Include header fields (`Completed-GMT`, `Completed-Local`, `Coding-Agent`, `Session-ID`).
If all 8 items are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
