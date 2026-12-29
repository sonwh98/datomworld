# Review Prompt: `star3-2b` — TeX Lowering, Baseline Propagation, Cap-Height Centering & Fractional DPI Snapping (Gate G2)

You are reviewing an engineer's implementation of **`star3-2b`** (Gate G2) in this worktree (`/Users/sto/workspace/datomworld-star3-2b`, branch `feat/star3-2b-tex-lowering`).

## Review Scope & Specs
Read:
1. `docs/design/dao.star.v3.md` (specifically TeX layout lowering, Gate G2, cap-height optical centering, ties-to-even fractional DPI snapping, Stage 2 / Layer 1 World boundary)
2. `docs/design/dao.gui.v2.md` (bounded $O(n \log n)$ flex/grid track allocation, 7 baseline propagation rules, directed width-dependent sizing, no speculative `:shape-text`, fractional DPI snapping)
3. `collab/dao-star/1798482353000-engineer-star3-2b-tex-lowering.prompt.md` (the engineer's original prompt)
4. `collab/dao-star/1798482353000-engineer-star3-2b-tex-lowering.gemini-4-neon-high.findings.md` (the engineer's self-report)
5. `src/cljc/dao/gui/layout.cljc` (`git diff src/cljc/dao/gui/layout.cljc`)
6. `src/cljc/yang/gui.cljc` (`git diff src/cljc/yang/gui.cljc`)
7. `test/dao/gui/layout_lowering_test.cljc`

## Review Checklist (Check Every Item Carefully)
1. **Bounded $O(n \log n)$ Flex / Grid Track Allocator:**
   - Verify `allocate-flex` and `allocate-tracks` genuinely achieve $O(n)$ unconstrained fast path and $O(n \log n)$ sorted saturation-threshold sweep (no accidental $O(n^2)$ freeze-and-recompute loops!).
   - Check `:grow`, `basis * :shrink`, min/max clamping, zero/negative weights, `:px`/`:auto`/`:fr`/`[:minmax a b]`, and final `hpack`/`vpack` delegation + `1e-6` rounding.
2. **Main-Axis Alignment Glue Lowering:**
   - `:start`, `:center`, `:end`, `:space-between`, `:space-around` (`1:2` outer:inner weights), `:space-evenly` (`1:1`), rigid `:gap` — check 0-item, 1-item, and overflow (negative slack) cases.
3. **7 Baseline Propagation Rules:**
   - Text & paragraph metrics (ascent/descent + leading split; first-line baseline, remaining lines in depth).
   - Atomic boxes, padding split (Rule 3), baseline-aligned rows (`compose-baseline-row`), `:gui/stack` semantic-order baseline independent of `:z-index` paint order (Rule 6), baseline-aligned grid rows (Rule 7).
4. **Cap-Height Optical Centering:**
   - Single-line text with pinned `:cap-height` optically centers in `:gui/button`, badges, and vertically centered single-line controls, while leaving `:cross-align :baseline` and multiline paragraphs untouched.
   - Check fallback when `:cap-height` is absent or invalid.
5. **Fractional DPI Physical Pixel-Grid Snapping:**
   - Ties-to-even `round-to-even(coord * dpi-scale) / dpi-scale` across `1.0`, `1.25`, `1.5`, `1.75`, `2.0`, `2.25`, `2.5`.
   - Composed device-space edges so adjacent elements share exact physical pixel boundaries without 1px seams/overlaps, and snapping NEVER feeds back into logical measurement, Stage 2, or Layer 1 World.
6. **Directed Width-Dependent Sizing & Layer Purity:**
   - No speculative `:shape-text` during intrinsic width summary; non-`:auto` grid columns skipped; cross-axis stretching at unchanged width reuses immutable `::shaped-cache` / `::shapes` without repeating paragraph breaking.
   - Stage 2 and Layer 1 World remain completely free of TeX tuples, `:cap-height`, `:baseline-offset`, and snapped physical coordinates.
   - Zero `atom`, `volatile!`, `array-map`, callbacks, or hidden mutable state.
7. **Four-Runtime `.cljc` Portability & Scope Discipline:**
   - Reader conditionals place `:cljd` before `:jolt`/`:cljs`/`:clj`; no JVM-only regex flags (`(?i)`) or unguarded Java interop.
   - Only `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc` modified.
   - Independent JVM test run already executed by orchestrator: `clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test` → 82 tests, 1,179 assertions, 0 failures, 0 errors.

## Output Format
Produce a concise, concrete review report:
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with `CONFIRM: CLEAN`.
- Otherwise conclude with `REQUEST_CHANGES` and a numbered action list for the engineer.
