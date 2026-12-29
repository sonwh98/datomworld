Created-GMT: 2026-12-28 18:25:53 GMT
Created-Local: 2026-12-29 01:25:53 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: `star3-2b` — TeX Primitive Lowering, Bounded Allocation, Baseline Propagation & Cap-Height / Fractional DPI Snapping

Role: Compiler & UI Engineer

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-29 01:25:53 +07 | Status: active | Rationale: Implement `star3-2b` (Gate G2 + cap-height optical centering + ties-to-even fractional DPI physical pixel-grid snapping) in `dao.gui.layout` and `yang.gui`.

## Authorities (Read First)

- `docs/design/datom.world.md` & `docs/design/datom.world.abi.md`
- `docs/design/dao.gui.v2.md` (§3.1 — baseline-first propagation, cap-height optical centering, fractional DPI ties-to-even physical pixel-grid snapping, width-dependent directed sizing, primitive lowering table, $O(n \log n)$ bounded flex/grid allocator)
- `docs/design/dao.star.v3.md` (§2.4, §5 `star3-2b`, Gate G2)
- `src/cljc/dao/gui/layout.cljc` (contains `star3-2a`'s `set-glue`, `hpack`, `vpack`, plus existing `box`, `window`)
- `src/cljc/yang/gui.cljc`

## Working Directory & Bounded File Ownership

Work strictly inside `/Users/sto/workspace/datomworld-star3-2b` (branch `feat/star3-2b-tex-lowering` off `master@3ab8f67fe`).
- **Authorized files to create/edit:**
  - `src/cljc/dao/gui/layout.cljc`
  - `src/cljc/yang/gui.cljc`
  - `test/dao/gui/layout_lowering_test.cljc` (new)
- **Do NOT touch:** `src/cljc/dao/gui/layout/index.cljc`, `src/cljc/dao/gui/text.cljc`, `src/cljc/yang/html.cljc`, `src/dev/subsystems.edn`, `native/jolt-wgpu/`.
- **Do NOT** run `git commit`, `git push`, or `git merge`.

## Requirements (`dao.gui.v2.md` §3.1 & Gate G2)

1. **Bounded $O(n \log n)$ Flex / Grid Track Allocator in `dao.gui.layout`:**
   - Pure function(s) resolving `:grow`, `basis * :shrink`, min/max freezing, and `:px`/`:auto`/`:fr`/`[:minmax a b]` grid tracks using sorted saturation thresholds ($O(n \log n)$ worst-case, $O(n)$ unconstrained), delegating final unconstrained packing to `hpack`/`vpack`.
2. **Baseline-First Propagation, Cap-Height Optical Centering & Fractional DPI Snapping:**
   - Implement the 7 baseline propagation rules (`dao.gui.v2.md` §3.1): text ascent/descent, atomic non-text `(total-height, 0)`, padding top/bottom split, multiline paragraph first-line baseline, column/stack first eligible baseline, baseline-aligned grid rows computing max ascent & depth across participating cells.
   - Support pinned font `:cap-height` metrics for optical vertical centering in buttons/badges/single-line controls (`dao.gui.v2.md:122`).
   - Implement canonical **ties-to-even physical pixel-grid snapping** (`round-to-even(coord * dpi-scale) / dpi-scale`) applied after composition into device coordinates for axis-aligned geometry, preserving shared snapped boundaries between adjacent elements across `1.0, 1.25, 1.5, 1.75, 2.0, 2.5` (including half-pixel tie cases).
3. **Primitive Lowering & Directed Width-Dependent Sizing in `yang.gui`:**
   - Lower `:gui/row`, `:gui/column`, `:gui/wrap`, `:gui/grid`, `:gui/stack`, `:gap`, `:main-align`, `:cross-align`, and `BoxConstraints` through `dao.gui.layout` without breaking any existing `yang.gui-test` or `yang.gui.world-test` tests!
   - Width-dependent directed sizing: intrinsic summaries → horizontal allocations → one final constrained paragraph measurement per distinct resolved width (no repeated full-tree layout passes for ordinary row/grid fixtures).
   - Zero TeX tuples (`:box`/`:glue`/`:penalty`) or physical snapped coords leaked into Stage 2 `dao.gui`.
4. **Purity & Four-Runtime Portability:**
   - Pure persistent Clojure (`.cljc`), `:cljd` before `:jolt`/`:cljs`/`:clj`, zero `array-map`, zero callbacks, zero hidden mutable state, clean `defn-` private hygiene.
5. **Gate G2 Tests (`test/dao/gui/layout_lowering_test.cljc`):**
   - Mixed `(12, 3)` and `(16, 0)` boxes → `(16, 3)` with `1e-6` precision; nested padding, buttons, icons, multiline rich text, and baseline-aligned grid rows.
   - Cap-height optical centering fixture verifying button/badge text centers optically on `:cap-height` rather than em-square.
   - Fractional DPI snapping across `1.0, 1.25, 1.5, 1.75, 2.0, 2.5` including exact half-pixel ties resolved ties-to-even and shared adjacent boundaries (zero 1px gaps/overlaps).
   - Bounded flex/grid min/max freezing + redistribution & $O(n \log n)$ scaling.
   - Instrumented width-dependent sizing confirming exactly 1 final paragraph layout per distinct resolved width in row/grid fixtures.

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: pending
```
