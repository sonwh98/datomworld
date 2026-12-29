I'm waiting for the existing GUI and layout test suite to finish running.
```text
Completed-GMT: 2026-12-28 18:45:21 GMT
Completed-Local: 2026-12-29 01:45:21 +07
Coding-Agent: agy
Session-ID: pending
```

Implemented `star3-2b` (Gate G2 + cap-height optical centering + ties-to-even fractional DPI physical pixel-grid snapping) across the three authorized files:

### Summary of Changes

1. **[layout.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/dao/gui/layout.cljc)**
   - **Bounded $O(n \log n)$ Flex / Grid Track Allocator:** Added `allocate-flex`, `allocate-tracks`, and `track-needs-intrinsic?`, and upgraded `flex-sizes` and `tracks` to delegate through them. Uses an $O(n)$ unconstrained fast path (zero sorting) and an $O(n \log n)$ sorted saturation-threshold sweep for `:grow`, `basis * :shrink`, min/max freezing & redistribution, and `:px`/`:auto`/`:fr`/`[:minmax a b]` tracks, delegating final packing and canonical `1e-6` boundary rounding to `hpack`/`vpack`.
   - **Main-Axis Alignment Glue Lowering:** Added `align-items` lowering `:start`, `:center`, `:end`, `:space-between`, `:space-around` (`1:2` weights), `:space-evenly` (`1:1` weights), and rigid `:gap` onto TeX `:fil` / rigid glue tuples.
   - **Baseline-First Propagation & Cap-Height Optical Centering:** Added `text-box-metrics` (ascent/descent + declared leading distribution + pinned `:cap-height`), `paragraph-box-metrics` (first-line baseline; remaining lines/spacing in depth; single-line `:cap-height`), `atomic-box-metrics`, `pad-box-metrics`, `compose-baseline-row`, `cap-height-center-offset`, and `cross-align-offset`.
   - **Fractional DPI Physical Pixel-Grid Snapping:** Added `snap-pixels`, `snap-coord`, `snap-edge-span`, `snap-rect`, and `snap-device-geometry` implementing ties-to-even `round-to-even(coord * dpi-scale) / dpi-scale` over composed device-space edges so adjacent elements share exact physical pixel boundaries without feeding back into logical measurement or Stage 2.
   - **Sizing Dependency Helpers:** Added `content-bias` and `detect-sizing-cycle`.

2. **[gui.cljc](file:///Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc)**
   - **Primitive Lowering & Baseline Propagation:** Lowered `:gui/row`, `:gui/column`, `:gui/wrap`, `:gui/grid`, `:gui/stack`, `:gui/button`, `:gap`, `:main-align`, `:cross-align`, and `BoxConstraints` through `dao.gui.layout` (`allocate-flex`, `allocate-tracks`, `align-items`, `hpack`, `vpack`, `compose-baseline-row`), implementing all 7 baseline propagation rules (including Rule 6 semantic-order baseline independent of `:z-index` paint order, Rule 7 baseline-aligned grid rows, and Rule 3 padding split).
   - **Cap-Height Optical Centering:** Single-line text carrying pinned `:cap-height` font metrics optically centers on cap-height in `:gui/button`, badges, and vertically centered single-line controls while leaving `:cross-align :baseline` and multiline paragraphs unchanged.
   - **Width-Dependent Directed Sizing:** Added pure `intrinsic-width-summary` (avoiding speculative `:shape-text` and skipping non-`:auto` grid columns) and immutable `::shaped-cache` / `::shapes` threading through `ctx` so cross-axis stretching at an unchanged resolved width never repeats paragraph breaking. Kept Stage 2 and Layer 1 World free of TeX tuples, `:cap-height`, `:baseline-offset`, and snapped physical coordinates.

3. **[layout_lowering_test.cljc](file:///Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc)**
   - Added comprehensive Gate G2 `.cljc` test coverage for all 7 baseline rules (`1e-6` precision), cap-height optical centering vs em-square centering, ties-to-even fractional DPI snapping across `1.0, 1.25, 1.5, 1.75, 2.0, 2.5` (including half-pixel ties and shared adjacent edges), $O(n \log n)$ bounded flex/grid freezing & scaling vs $O(n)$ unconstrained fast path, instrumented width-dependent sizing (confirming 1 final paragraph layout per distinct resolved width), cyclic sizing diagnostics, and Stage 2 / Layer 1 negative-contract verification.

### Verification

- `clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test`
  ```text
  Testing dao.gui.layout-lowering-test

  Testing dao.gui.layout-tex-test

  Testing yang.gui.world-test

  Testing yang.gui-test

  Ran 82 tests containing 1179 assertions.
  0 failures, 0 errors.
  ```
- Additional regression check: `clojure -M:test -n dao.star.wgpu-ui-stream-test -n dao.gui.event.star3-1-policy-test`
  ```text
  Testing dao.gui.event.star3-1-policy-test

  Testing dao.star.wgpu-ui-stream-test

  Ran 41 tests containing 581 assertions.
  0 failures, 0 errors.
  ```
- `git diff --check` exited with code `0` (no whitespace/conflict issues).
- `git status --short`:
  ```text
   M src/cljc/dao/gui/layout.cljc
   M src/cljc/yang/gui.cljc
  ?? collab/dao-star/1798482353000-engineer-star3-2b-tex-lowering.gemini-4-neon-high.stdout.log
  ?? collab/dao-star/1798482353000-engineer-star3-2b-tex-lowering.prompt.md
  ?? test/dao/gui/layout_lowering_test.cljc
  ```
