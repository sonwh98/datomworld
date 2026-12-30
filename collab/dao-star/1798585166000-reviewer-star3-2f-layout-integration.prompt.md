Created-GMT: 2026-12-29 22:59:26 GMT
Created-Local: 2026-12-30 05:59:26 +07
Coding-Agent: codex
Session-ID: pending
# Task: reviewer-star3-2f-layout-integration
Role: Code Reviewer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798585166000 | Status: active | Rationale: Cross-family read-only review of star3-2f (Gemini gemini-4-neon-high author, Session-ID 094ff38d-eb12-4a55-8de5-10dad2211d01)

# Review Prompt: `star3-2f` — Layout Index Wiring, GPU `:physical-placements` Consumption & Cross-Runtime Parity (Gate G7)

You are reviewing an engineer's implementation of **`star3-2f`** in this worktree (`/Users/sto/workspace/datomworld-star3-2f`, branch `feat/star3-2f-layout-integration`).

## Review Scope & Specs
Read:
1. `docs/design/dao.star.v3.md` (Gate G7 / `star3-2f`, Layer 1 World purity, `:physical-placements` GPU boundary)
2. `docs/design/dao.gui.v2.md` (§3.2 `layout/build-index`, `layout/update-extent`, `layout/window` backed by persistent chunked prefix-sum index; fractional DPI snapping at physical GPU placement)
3. `collab/dao-star/1798583793000-engineer-star3-2f-layout-integration.prompt.md`
4. `collab/dao-star/1798583793000-engineer-star3-2f-layout-integration.gemini-4-neon-high.findings.md`
5. `src/cljc/dao/gui/layout.cljc` (`git diff src/cljc/dao/gui/layout.cljc`)
6. `src/cljc/yang/postgraphics/wgpu.cljc` (`git diff src/cljc/yang/postgraphics/wgpu.cljc`)
7. `src/cljc/yang/postgraphics/wgpu/draw2d.cljc` (`git diff src/cljc/yang/postgraphics/wgpu/draw2d.cljc`)
8. `test/dao/gui/layout_integration_test.cljc`

## Review Checklist (Check Every Item Carefully)
1. **Purity, Portability & Scope:**
   - Zero `atom`, `volatile!`, `array-map`, callbacks, or hidden mutable state.
   - Four-runtime `.cljc` portability (`:cljd` before `:jolt` / `:cljs` / `:clj`, zero Java `(?i)` regex flags, zero unguarded host interop).
   - Only `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`, and `test/dao/gui/layout_integration_test.cljc` modified/created.
2. **Layout Index Wiring (`dao.gui.layout` → `dao.gui.layout.index`):**
   - `build-index`, `update-extent`, `preserve-anchor`, `offset-of`, `index-at-offset`, `total-extent`, and `window` (4-arity + 5-arity) delegate cleanly to `dao.gui.layout.index` in `O(log N + k)` with zero `O(N)` rebuild, while preserving 100% backward compatibility for numeric and function extents.
   - Check safe degradation on invalid inputs (negative/non-finite/out-of-range/malformed indexes).
3. **GPU `:physical-placements` Consumption (`yang.postgraphics.wgpu` & `draw2d`):**
   - Verify placement matching (`consume-rect-placement`, `consume-text-placement`) is exact and cannot drift out of sync with draw traversal order (e.g., skipped/clipped/invisible nodes, nested transforms, styled runs, or multiple text ops).
   - Verify adjacent spans `[0.1, 4.4]` + `[4.4, ...]` emit exact shared physical edges across all 7 DPI scales (`1.0`–`2.5×`) with zero 1px seam.
   - Verify rotated/path-positioned text and non-axis-aligned transforms remain unsnapped.
   - Verify Layer 1 World remains 100% logical and untouched, and callers omitting `:physical-placements` retain 100% identical behavior.
   - Verify malformed/mismatched `:physical-placements` degrade safely without throwing.
4. **Tests & Replay Parity:**
   - Independent G0 JVM verification by orchestrator already passed: `clojure -M:test -n dao.gui.layout-integration-test -n dao.star.wgpu-ui-stream-test` → 20 tests, 737 assertions, 0 failures, 0 errors; `git diff --check` clean.

## Output Format
Include header fields (`Completed-GMT`, `Completed-Local`, `Coding-Agent`, `Session-ID`).
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with **`CONFIRM: CLEAN`**.
- Otherwise conclude with **`REQUEST_CHANGES`** and a numbered action list for the engineer.
