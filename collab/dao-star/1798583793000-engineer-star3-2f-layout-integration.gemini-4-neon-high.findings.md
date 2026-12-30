I've finished wiring `dao.gui.layout` to `dao.gui.layout.index`, adding optional `:physical-placements` consumption in `yang.postgraphics.wgpu.draw2d` and `yang.postgraphics.wgpu`, and writing `test/dao/gui/layout_integration_test.cljc`. Waiting for the full Clojure and WGPU/audit test suites to finish.
Running the final Clojure verification suite and `git diff --check`.
Completed **`star3-2f`** (Gate G7) cleanly within the allowed file ownership.

### Summary of Changes

1. **Layout Index Wiring (`dao.gui.layout` → `dao.gui.layout.index`)** — [layout.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/dao/gui/layout.cljc#L1422-L1618)
   - Exposed `extent-index?`, `build-index`, `update-extent`, `preserve-anchor`, `offset-of`, `index-at-offset`, and `total-extent` delegating purely to `dao.gui.layout.index` with safe degradation (no throws on invalid inputs).
   - Upgraded `dao.gui.layout/window` to support both 4-arity `(window idx offset height overscan)` and 5-arity `(window n extent offset height overscan)` — delegating indexed lookups to `dao.gui.layout.index/window` in `O(log N + V + overscan)` with a single seek and zero `O(N)` rebuild, while preserving 100% backward compatibility for numeric and function extents.

2. **Optional GPU `:physical-placements` Consumption** — [draw2d.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc#L3505-L4548), [wgpu.cljc](file:///Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu.cljc#L285-L315)
   - Added pure, immutable validation (`valid-physical-placements?`) and pre-order geometric-verified placement matching (`consume-rect-placement`, `consume-text-placement`) threaded functionally through `lower-ui-node*` and `slice-draws` (zero `atom`, `volatile!`, `array-map`, or callbacks).
   - `draw2d/lower-ui-fragment` and `wgpu/lower-ui-fragment` accept optional `:physical-placements` in `opts` or directly via a `{:world ... :physical-placements ...}` compile bundle, emitting axis-aligned rectangles and text baselines at pre-snapped physical pixel coordinates while keeping Layer 1 World strictly untouched and logical.
   - `draw2d/lower-ui-node` / `lower-styled-runs` snap axis-aligned rectangles and text baselines when `:physical-placements` is passed, while leaving rotated/path-positioned text and non-axis-aligned transforms unsnapped.
   - `wgpu/project` forwards validated `:physical-placements` to contributors and ignores malformed inputs safely.
   - Callers omitting `:physical-placements` keep 100% identical behavior; malformed or mismatched `:physical-placements` degrade safely without throwing.

3. **Gate G7 Integration, Replay & Parity Test Suite** — [layout_integration_test.cljc](file:///Users/sto/workspace/datomworld-star3-2f/test/dao/gui/layout_integration_test.cljc)
   - Index wiring parity across `N = 1,000` and `N = 10,000` rows + JVM single-seek / zero-rebuild instrumentation.
   - End-to-end `yang.gui/compile` (`:dpi-scale` across `1.0`, `1.25`, `1.5`, `1.75`, `2.0`, `2.25`, `2.5`) → `wgpu/lower-ui-fragment` & `draw2d/lower-ui-node`, decoding Packed12F GPU vertex buffers to verify exact shared physical edges and `1.0` triangle coverage across `[0.1, 4.4]` + `[4.4, 6.4]` (zero 1px seam), snapped text baselines, unsnapped rotated/path-positioned geometry, and strict Layer 1 World purity.
   - Deterministic replay and golden `wgpu/address` BLAKE3 hash parity across repeated runs.
   - Negative-contract coverage for invalid index inputs and malformed/mismatched `:physical-placements`.

### Verification Results
- **Required Clojure suite** (`dao.gui.layout-integration-test`, `dao.gui.layout-tex-test`, `dao.gui.layout-lowering-test`, `dao.gui.layout-index-test`, `dao.star.wgpu-ui-stream-test`, `yang.gui-test`, `yang.gui.world-test`, `dao.gui.interaction-test`):
  - **154 tests, 3756 assertions, 0 failures, 0 errors** (standalone `dao.gui.layout-integration-test`: **8 tests, 350 assertions, 0 failures, 0 errors**).
- **Additional WGPU & audit regression suite** (`yang.postgraphics.wgpu-test`, `yang.postgraphics.wgpu.draw2d-test`, `yang.postgraphics.wgpu.gui-composition-test`, `yang.postgraphics.catalog-test`, `yang.postgraphics.dependency-test`, `yin.vm.store-write-audit-test`):
  - **56 tests, 2281 assertions, 0 failures, 0 errors**.
- **Jolt verification**:
  - `jolt -Srepro -M:jolt:test -n dao.gui.layout-index-test -n dao.gui.layout-tex-test`: **19 tests, 790 assertions, 0 failures, 0 errors**.
  - `jolt -Srepro -M:jolt:test -n dao.gui.layout-integration-test`: skipped due to missing native crypto library in this worktree (`build/native/darwin-arm64/jolt-crypto/lib/libjolt_crypto.dylib` required by `dao.host.hash` via `yang.postgraphics.wgpu`). Removed `.jolt/cpcache/k416368215.edn` so `.jolt/` stays clean.
- **`git diff --check`**: exit code `0`; only the 4 owned files were modified/created.
