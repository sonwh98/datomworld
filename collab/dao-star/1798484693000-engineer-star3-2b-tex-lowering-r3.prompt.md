# R3 Fix Prompt: `star3-2b` — Resolve Final 3 Surgical R2 Items

Codex (`gpt-6.2-sol`) verified that 7 of 10 items are cleanly resolved (items 1, 3, 5, 7, 8, 9, 10). Only **3 surgical items** remain in `collab/dao-star/1798484590000-reviewer-star3-2b-tex-lowering-r2.gpt-6.2-sol.findings.md`. Fix all 3 cleanly strictly within `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc`:

1. **MAJOR · Item 2 (Rotated/path-positioned text exclusion & placement contract, `yang/gui.cljc:2703, 3511`):**
   - In `physical-placements` (`yang/gui.cljc:2703`), exclude text nodes that carry their own `:rotation` (non-zero), `:transform`, `:skew`, or `:path` / path-positioned attributes from axis-aligned baseline snapping (not just ancestor transforms!).
   - Keep Layer 1 World (`compile-world` and `(:world (compile ...))`) 100% logical and unsnapped, while ensuring `yang.gui/compile` attaches `:physical-placements` whenever `:dpi-scale` is provided in `opts`/`capabilities` (so downstream renderers like `yang.postgraphics.wgpu` consume it without polluting Layer 1 World).
   - Add regression tests verifying that rotated text (`{:rotation 15}` / `{:rotation 0.25}`) and path-positioned text are NOT snapped in `:physical-placements`, while axis-aligned text baselines ARE snapped cleanly.

2. **MAJOR · Item 4 (Memoized components & contribution maps in intrinsic width summary, `yang/gui.cljc:824, 1004, 1041, 1074`):**
   - Resolve memoized component summaries without compiling paint (so a memoized `:gui/rich-text` component inside a 50-unit row NEVER calls `:shape-text` at `:unbounded` — only once at `50.0`!).
   - Reorder the dispatch in `intrinsic-width-summary` so contribution maps (`{:world ... :width ...}` / contribution map shape) are handled BEFORE the generic non-vector fallback (so a component returning a 25-unit contribution produces a `25.0` `:auto` grid column instead of `0.0`).
   - Add regression tests for both: (a) memoized rich-text component in a 50-unit row asserting `:shape-text` is called once at `50.0` (never `:unbounded`); (b) component returning a 25-unit contribution map inside an `:auto` grid column producing column width `25.0`.

3. **MAJOR · Item 6 (`weight-bin` non-finite termination & GUI allocator diagnostic propagation, `layout.cljc:433, 446`, `yang/gui.cljc:1126, 1558`):**
   - Validate weights in `allocate-flex` / `weight-bin` BEFORE binning: reject/clamp non-finite (`+Infinity`, `-Infinity`, `NaN`) and `<= 0` weights (including overflowing `basis * shrink` products) so `weight-bin` ALWAYS terminates deterministically and emits a diagnostic if invalid.
   - At the GUI entry points (`row-layout` and `grid-layout` in `yang/gui.cljc:1126, 1558`), check allocator `:diagnostics` / empty placements before indexing so a grid with `[[:px 1e9] [:px 1]]` or equivalent row NEVER throws and NEVER silently drops children without propagating the allocator diagnostic into the compiled `:diagnostics`!
   - Add regression tests for: (a) `+Infinity` grow weight and overflowing `basis * shrink` (`1e308 * 10`) terminating cleanly without hanging; (b) GUI grid with `[[:px 1e9] [:px 1]]` and equivalent row propagating a layout diagnostic without throwing.

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly in `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc`.
4. Report exact test counts and a concise 1–3 mapping.
