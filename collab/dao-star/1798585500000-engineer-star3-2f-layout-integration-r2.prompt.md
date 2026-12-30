Created-GMT: 2026-12-29 23:05:00 GMT
Created-Local: 2026-12-30 06:05:00 +07
Coding-Agent: agy
Session-ID: 094ff38d-eb12-4a55-8de5-10dad2211d01
# Task: engineer-star3-2f-layout-integration-r2
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798585500000 | Status: active | Rationale: Resume original Gemini author session to fix all 8 review findings (1 BLOCKER, 7 MAJOR) from Codex R1 review

# R2 Fix Prompt: `star3-2f` — Address All 8 Review Findings

Your `star3-2f` implementation was reviewed by Codex (`gpt-6.2-sol`) in:
`collab/dao-star/1798585166000-reviewer-star3-2f-layout-integration.gpt-6.2-sol.findings.md`

Read that full review report carefully and fix **all 8 findings** (1 `BLOCKER` + 7 `MAJOR`s) strictly within your owned files (`src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`, and `test/dao/gui/layout_integration_test.cljc`):

1. **[BLOCKER] Guard malformed indexes before delegating (`layout.cljc:1422, 1473, 1582`):**
   - Validate root and uniform/branch/leaf invariants (including positive `:capacity`, non-negative `:count`/`:total`, matching child counts/sums, bounded depth) BEFORE delegating to `dao.gui.layout.index` so a malformed uniform index with `:capacity 0` NEVER enters an infinite loop/OOM in `uniform-children` and never reports negative totals.
   - Route malformed index maps in both 4-arity and 5-arity `window` cleanly to the documented safe fallback. Add regression tests for `:capacity 0` and negative totals.
2. **[MAJOR] Exact occurrence-bound placement matching (`draw2d.cljc:3578, 3617`):**
   - Bind placements to stable draw occurrences (index/path + canonical logical geometry match, exact snapped rect/baseline verification — never accepting `[0 0 4 4]` for `x = 0.500005` at `1×` or stale baseline `9000`, and never discarding preceding entries on an ambiguous forward scan).
   - Fall back cleanly when a match is missing or ambiguous. Add tests for skipped draws, repeated text with different styles, and reordered/missing placements.
3. **[MAJOR] Consistent physical-space clip bounds & inverse transforms (`draw2d.cljc:3775, 3835, 3945`):**
   - In `lower-ui-node`, realize `:clip-bounds`, clip descriptors, inverse transforms, and surface extents in the exact same physical coordinate system as emitted vertices (at `2×`, a `[0 0 5 5]` logical clip must be `[0 0 10 10]` physical, matching `[6 6 10 10]` physical vertices). Add a nested clip fixture verifying visible output.
4. **[MAJOR] Logical-first path glyph placement before uniform DPI scale (`draw2d.cljc:2895, 3175, 4288, 4364`):**
   - Place glyphs along text paths in logical coordinates (so arc-length offsets and advances match the path's scale), then scale the finished glyph geometry uniformly by `:dpi-scale` so glyph proportions and spacing stay identical at `2×`. Add a path-glyph DPI scaling regression test.
5. **[MAJOR] Integer target framebuffer extent for projection & root clip (`draw2d.cljc:4442, 4504`, `layout_integration_test.cljc:248`):**
   - Use the actual integer physical framebuffer extent (e.g., `round-even(logical * dpi-scale)`) consistently for BOTH the projection matrix and the root clip (so an `81`-unit surface at `1.25×` projects onto exact integer pixels rather than `101.25`).
   - Add a fractional-product fixture (`[81 41]` at `1.25×`) checking post-projection pixel alignment and coverage.
6. **[MAJOR] Strict sidecar validation & preserve pre-cull validation on legacy path (`draw2d.cljc:3509, 4400`, `wgpu.cljc:299`):**
   - Validate `:dpi-scale` within a safe positive finite range (rejecting extreme values like `1e300` or `1e-300` that cause singular projective transforms) AND validate placement entry geometry in `valid-physical-placements?` and `wgpu/project` BEFORE activating physical lowering; fall back to logical lowering for unusable sidecars.
   - Preserve shape validation BEFORE clip-culling on the legacy (no-sidecar) fragment path so a fully clipped invalid-dimension rectangle still returns its error instead of `:ok`. Add regression tests for both.
7. **[MAJOR] Canonical `:start` in 5-arity indexed `window` (`layout.cljc:1582`):**
   - Derive `:start` using the index's canonical offset rules (including `[1 1]` with offset `0.9999998` & overscan `1` → `:start 1`, and zero-height viewport at offset `0` → `:start 0`, never `count`). Add regression tests for both cases.
8. **[MAJOR] Pinned golden replay fixture & Gate G7 dual-peer parity (`layout_integration_test.cljc:428`):**
   - Assert successful lowering (`:ok`), pin an explicit golden expected digest / geometry snapshot in `layout_integration_test.cljc` (portable across CLJ, CLJS, CLJD, Jolt), and add a Gate G7 dual-peer check verifying that the SAME Stage 2 input lowers independently to both `yang.gui`/`yang.postgraphics.wgpu` AND `yang.html/render` with matching semantic structure and zero errors.

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.layout-integration-test -n dao.gui.layout-tex-test -n dao.gui.layout-lowering-test -n dao.gui.layout-index-test -n dao.star.wgpu-ui-stream-test -n yang.gui-test -n dao.gui.interaction-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly within your 4 owned files (do not leave untracked `.jolt/` files).
4. Include Completed-GMT, Completed-Local, Coding-Agent, Session-ID, exact test/assertion counts, and a concise 1–8 mapping.
