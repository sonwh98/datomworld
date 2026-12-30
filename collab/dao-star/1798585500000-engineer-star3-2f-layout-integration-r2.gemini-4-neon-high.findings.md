Running the existing suite to check our R2 implementation before adding the new R2 regression and golden-parity tests.
`dao.gui.layout-integration-test` passed (14 tests, 501 assertions, 0 failures, 0 errors). Waiting for the full required suite and WGPU/world/audit regression suites to complete.
Completed-GMT: 2026-12-29 23:13:58 GMT
Completed-Local: 2026-12-30 06:13:58 +07
Coding-Agent: agy
Session-ID: `094ff38d-eb12-4a55-8de5-10dad2211d01`

All 8 R2 review findings (1 `BLOCKER`, 7 `MAJOR`) are resolved strictly within the 4 owned files.

### 1–8 Fix Mapping

1. **[BLOCKER] Malformed index guards before delegation** — [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/dao/gui/layout.cljc#L1422-L1796), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L790-L855)
   - Enforced `O(1)` root/header/capacity invariants in `extent-index?` (rejecting `:capacity 0`, non-`32 * 16^k` capacities, negative totals where `ticks - spacing < rows`, and ambiguous node shapes) plus `O(log N)` / `O(log N + K/32)` path/range validation (`valid-index-path-for-row?`, `locate-valid-row-at-ticks`, `valid-index-row-range?`) before delegating to `dao.gui.layout.index`.
   - Routed malformed map arguments in both 4-arity and 5-arity `window` cleanly to the documented fallback with `:diagnostics` without throwing or entering `uniform-children` with zero capacity. Added regression tests for `:capacity 0`, negative totals, and corrupted deep branch children.

2. **[MAJOR] Exact occurrence-bound placement matching** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3620-L3785), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L483-L595)
   - Replaced the loose tolerance scan and `subvec`-discarding queue with exact canonical `1e-6` ties-to-even snapped edge/origin/baseline verification (`rect-entry-matches?`, `text-entry-matches?`) and a non-discarding occurrence cursor (`:rect-pos` / `:claimed-rects`, `:text-pos` / `:claimed-texts`).
   - Rejects `x = 0.500005` at `1×` vs `[0 0 4 4]` and stale text `:px-baseline 9000`; preserves unclaimed preceding entries across missing/reordered placements; falls back cleanly on ambiguous duplicates; binds repeated differently styled text in occurrence order.

3. **[MAJOR] Consistent physical-space clip bounds & inverse transforms** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3920-L4185), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L598-L633)
   - Realized `:ui/group` `:clip`, `:clip-bounds`, `:inv-transform`, `:surface-extent`, and `:transform-matrix` (as well as `:vector/shape` `:backdrop`/`:shadow` `effect-ctx`) in the same physical coordinate system as emitted vertices while keeping logical `group-m` in child `:model-m` for placement matching. Added a `2×` nested-clip regression verifying `[0 0 20 20]`, `[4 4 10 10]`, `[6 6 10 10]` vertices, and `:inv-transform` round-trip.

4. **[MAJOR] Logical-first path glyph placement before uniform DPI scale** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3006-L3022), [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3190-L3209), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L636-L664)
   - Placed path glyphs in logical coordinates via `place-shaped-glyphs-on-path` with logical `model-m`, then uniformly scaled the finished `:path-placement` (`scale-path-placement`) and glyph heights by `:dpi-scale`. Added a `1×` vs `2×` path-glyph regression checking anchors `[4 12 20 28]` → `[8 24 40 56]`, advances `8` → `16`, and identical aspect ratio.

5. **[MAJOR] Integer target framebuffer extent for projection & root clip** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3602-L3618), [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L4655-L4735), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L343-L382)
   - Derived integer physical target extent `[phys-w phys-h]` via `physical-target-extent` (`max 1 (round-even-px (* extent dpi-scale))`, or optional `:target-extent`) and used it consistently for BOTH the GPU uniform projection matrix and root clip. Added a `[81 41]` at `1.25×` → `[101 51]` fixture decoding the emitted uniform matrix and checking post-projection pixel alignment and `1.0` seam coverage.

6. **[MAJOR] Strict sidecar validation & pre-cull validation on legacy path** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3515-L3600), [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L4595-L4645), [wgpu.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu.cljc#L296-L314), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L760-L952)
   - Bounded `:dpi-scale` to `[1e-3, 1e3]`, validated target extent bounds (`<= 1e7`), and validated every sidecar entry's geometry/consistency in `valid-physical-placements?` (shared by `draw2d` and `wgpu/project`), falling back cleanly to logical lowering for extreme (`1e300`, `1e-300`) or malformed sidecars.
   - Restored shape/paint validation BEFORE clip culling in `slice-draws` on both legacy and physical paths. Added regression tests for extreme DPIs, malformed entry forwarding in `wgpu/project`, and fully clipped invalid-dimension rects.

7. **[MAJOR] Canonical `:start` in 5-arity indexed `window`** — [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/dao/gui/layout.cljc#L1760-L1785), [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L211-L222)
   - Derived `:start` from canonical `index-query-ticks` + `index-at-offset` rules (returning `1` for `[1 1]` at `0.9999998`, `0` for zero-height viewport at `0.0`, and `row-count` at/past total extent) within `O(log N + k)`. Added regression tests for all three cases.

8. **[MAJOR] Pinned golden replay fixture & Gate G7 dual-peer parity** — [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc#L667-L755)
   - Asserted `(= :ok (:status frag))` and pinned explicit golden `:scroll`, `:first`, `:last`, `:total-extent`, `:row-count`, per-scale `:px-bounds`/`:px-baseline`, and portable BLAKE3 `:segment/blake3-...` digests across all 7 DPI scales.
   - Added `stage2-dual-peer-visual-and-html-parity` verifying the same Stage 2 form lowers independently to both `yang.gui`/`yang.postgraphics.wgpu` and `yang.html/render` with matching semantic structure, labels, focus order, and zero errors.

### Verification
- **Required R2 Clojure suite** (`dao.gui.layout-integration-test`, `dao.gui.layout-tex-test`, `dao.gui.layout-lowering-test`, `dao.gui.layout-index-test`, `dao.star.wgpu-ui-stream-test`, `yang.gui-test`, `dao.gui.interaction-test`): **137 tests, 3632 assertions, 0 failures, 0 errors**.
- **Standalone `dao.gui.layout-integration-test`**: **14 tests, 501 assertions, 0 failures, 0 errors**.
- **WGPU, world & audit regression suite** (`yang.gui.world-test`, `yang.postgraphics.wgpu-test`, `yang.postgraphics.wgpu.draw2d-test`, `yang.postgraphics.wgpu.gui-composition-test`, `yang.postgraphics.catalog-test`, `yang.postgraphics.dependency-test`, `yin.vm.store-write-audit-test`): **79 tests, 2556 assertions, 0 failures, 0 errors**.
- **`git diff --check`**: exit `0`; changes confined strictly to `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`, and `test/dao/gui/layout_integration_test.cljc`; no untracked `.jolt/` files.
