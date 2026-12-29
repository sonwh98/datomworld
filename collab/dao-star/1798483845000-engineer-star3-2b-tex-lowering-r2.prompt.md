# R2 Fix Prompt: `star3-2b` — Address All Review Findings (1 BLOCKER, 8 MAJOR, 1 MINOR)

Your `star3-2b` implementation was reviewed by Codex (`gpt-6.2-sol`) in:
`collab/dao-star/1798483560000-reviewer-star3-2b-tex-lowering.gpt-6.2-sol.findings.md`

Read that review report carefully and fix **all 10 findings** in `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc`:

1. **BLOCKER (Editor `:cap-height` leak into Layer 1 World, `yang/gui.cljc:1634, 2063`):**
   - Project an explicit allowlisted interaction-geometry payload on region metadata before World emission so `:cap-height`, `:baseline-offset`, `:glyph-runs`, and other provider/TeX metrics NEVER leak into Layer 1 World (neither on the shape nor on its lines).
   - Add a `:gui/text-input` with pinned `:cap-height` to the Stage 2 / Layer 1 World boundary test fixture (`layout_lowering_test.cljc:707`).

2. **MAJOR (DPI snapping production caller & shared-edge 1px seam, `layout.cljc:1028, 1052`):**
   - Fix shared-edge snapping: at `1.25×`, adjacent spans `[0.1, 0.1 + 4.3]` and `[4.4, ...]` must compose canonical shared edges (`round-1e-6` or exact canonical boundary first) and snap each shared boundary ONCE so both spans meet at the exact same physical pixel (zero 1px seam or overlap).
   - Wire `snap-device-geometry` (or shared-edge snapping) into a real physical placement caller (gated on `:dpi-scale` / physical device geometry emission without feeding back into logical measurement, Stage 2, or Layer 1 World).
   - Add tests exercising nested translations, text baselines, adjacent spans (`[0.1, 4.4]` + `[4.4, ...]`), and all 7 DPI scales (`1.0`, `1.25`, `1.5`, `1.75`, `2.0`, `2.25`, `2.5`).

3. **MAJOR (Grid columns losing intrinsic widths, `yang/gui.cljc:1327`, `layout.cljc:796`):**
   - Make the intrinsic-summary decision depend on both the track spec AND available width:
     - Skip definite `:px` tracks and bounded `:fr` tracks when available width is finite (since they resolve without content).
     - DO compute intrinsic widths for `:auto`, `[:minmax a b]` (clamping intrinsic width to `[a, b]`), and `:fr` tracks under unbounded available width!
   - Add regression tests for root `[[:fr 1]]` with a 20-unit rect and `[[:minmax 10 25]]` with a 20-unit rect.

4. **MAJOR (Speculative `:shape-text` / crash on nested components in intrinsic passes, `yang/gui.cljc:829, 882, 923, 1335`):**
   - Expand component functions to reusable semantic subtrees before summarizing intrinsic widths, propagate unresolved intrinsic contributions explicitly (no `nil` arithmetic crash inside buttons/rows), and defer `:shape-text` until the final resolved child width is known.
   - Add regression tests for a function component returning rich text inside a row and inside a button in a row.

5. **MAJOR (Cross-axis stretch breaking paragraph twice through transform wrapper, `yang/gui.cljc:1399, 1979`):**
   - Thread immutable `::shapes` / `::shaped-cache` cleanly through transform/layout wrappers so a stretched grid cell containing a translated rich-text node calls `:shape-text` only ONCE at width `40`.
   - Add a transform-wrapper fixture alongside the existing nested-row fixture in `layout_lowering_test.cljc`.

6. **MAJOR (Flex allocator weight cancellation & packing range diagnostic crash, `layout.cljc:532, 633, 705`):**
   - Avoid floating-point cancellation when subtracting saturated weights in the sweep (e.g. recompute remaining weight sum from active items or maintain accurate suffix sum over sorted thresholds, so `[1e8, 1e-9, 1e-9]` with maxima `[10, 20, :unbounded]` and target `15` does NOT lose the `1e-9` weights and does NOT exceed target `15`).
   - Check packing diagnostics before indexing placements (so `[1e9, 1]` with target `1e9` propagates the diagnostic cleanly instead of throwing `IndexOutOfBoundsException`).
   - Add regression tests for both cases.

7. **MAJOR (Plain text discarding pinned descent, `yang/gui.cljc:1868`):**
   - When both pinned `:ascent` and `:descent` are present (e.g., `{:height 30 :ascent 12 :descent 3}`), derive natural text height from `ascent + descent + declared-leading` (then apply `BoxConstraints`), keeping raw `:height` only as the fallback when the metric pair is absent.
   - Add a regression test verifying `{:height 30 :ascent 12 :descent 3}` produces `(12, 3)` (+ declared leading), NOT `(12, 18)`.

8. **MAJOR (Optical centering safety, baseline precedence & single-line editor consistency, `layout.cljc:872, 896`, `yang/gui.cljc:1276, 1581`):**
   - Validate `:cap-height` is finite, positive, and `<= ascent` (reject `NaN`, `+Infinity`, `-Infinity`, `<= 0`) before rounding, falling back cleanly to typographic centering.
   - Ensure `:cross-align :baseline` takes precedence over optical centering even when `:alignment :center` is also present.
   - Share the vertical placement rule consistently so a single-line `:gui/text-input` with `:cross-align :center` centers its text instead of sticking to the top.
   - Add regression tests for `+Infinity` cap-height, button with `:alignment :center` + `:cross-align :baseline`, and single-line editor with `:cross-align :center`.

9. **MAJOR (Remove hidden `volatile!` mutation in cycle reporting, `yang/gui.cljc:740, 2361`):**
   - Remove the dynamically bound `volatile!` completely! Return sizing cycle diagnostics as pure immutable data threaded and aggregated through compilation.
   - Verify zero `volatile!` / `atom` usage anywhere in `src/cljc/dao/gui/layout.cljc` and `src/cljc/yang/gui.cljc`.

10. **MINOR (Main-axis alignment edge-case fixtures, `layout_lowering_test.cljc:582`):**
    - Add fixtures for empty (`0` items), singleton (`1` item), and overflow (negative slack) main-axis alignment cases.

## Verification Requirements
After applying all fixes:
1. Run `clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test` (must pass with 0 failures/errors).
2. Run `git diff --check` (must exit 0).
3. Keep all changes strictly within `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/layout_lowering_test.cljc`.
4. Report exact test counts and a concise item-by-item mapping for findings 1–10.
