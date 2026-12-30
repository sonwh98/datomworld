# Engineer Prompt: `star3-2f` — Layout Index Wiring, GPU `:physical-placements` Consumption & Cross-Runtime Parity (Gate G7)

You are implementing **`star3-2f`** in this worktree (`/Users/sto/workspace/datomworld-star3-2f`, branch `feat/star3-2f-layout-integration`).

## Authoritative Specs (Read First)
1. `docs/design/dao.star.v3.md` (specifically Gate `G7` / `star3-2f`, Layer 1 World purity, `:physical-placements` GPU boundary)
2. `docs/design/dao.gui.v2.md` (§3.2 `layout/build-index`, `layout/update-extent`, `layout/window` backed by persistent chunked prefix-sum index; fractional DPI snapping at physical GPU placement)
3. `src/cljc/dao/gui/layout.cljc` and `src/cljc/dao/gui/layout/index.cljc`
4. `src/cljc/yang/gui.cljc` (specifically `compile` returning `:physical-placements` when `:dpi-scale` is provided)
5. `src/cljc/yang/postgraphics/wgpu.cljc` and `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`

## Strict File Ownership (DO NOT Touch Other Files)
You may ONLY modify/create:
- `src/cljc/dao/gui/layout.cljc`
- `src/cljc/yang/postgraphics/wgpu.cljc`
- `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`
- `test/dao/gui/layout_integration_test.cljc` (new)

Do NOT modify `dao/gui/layout/index.cljc`, `dao/gui/layout/paragraph.cljc`, `yang/gui.cljc`, `yang/html.cljc`, `dao/gui/text.cljc`, or `native/`.

## Requirements (Gate G7)
1. **Wire `dao.gui.layout.index` into `dao.gui.layout` (`docs/design/dao.gui.v2.md` §3.2):**
   - Expose canonical `build-index`, `update-extent`, `preserve-anchor`, `offset-of`, `index-at-offset`, and `total-extent` in `dao.gui.layout` delegating cleanly to `dao.gui.layout.index`.
   - Upgrade `dao.gui.layout/window` so it accepts BOTH existing callers (preserving 100% backward compatibility with all existing tests in `dao.gui.layout-tex-test`, `dao.gui.layout-lowering-test`, `yang.gui-test`, `dao.gui.interaction-test`) AND persistent chunked prefix-sum indexes built by `build-index` (delegating to `index/window` in `O(log N + k)` with zero O(N) rebuild!).
2. **Consume `:physical-placements` in `yang.postgraphics.wgpu` / `yang.postgraphics.wgpu.draw2d`:**
   - Read how `yang.gui/compile` produces `{:world ... :physical-placements ...}` when `:dpi-scale` is supplied (and how `yang.postgraphics.wgpu` / `draw2d` currently lowers Layer 1 World to GPU draw commands / command fragments).
   - Add clean optional consumption of `:physical-placements` (when passed alongside a World or in lowering opts/context) in `yang.postgraphics.wgpu` / `draw2d` so axis-aligned rectangles and text baselines use the pre-snapped physical coordinates at rasterization/vertex emission, while:
     - Layer 1 World itself remains 100% untouched and logical!
     - Rotated/path-positioned text and non-axis-aligned transforms remain unsnapped.
     - Existing callers that do NOT pass `:physical-placements` keep 100% identical behavior and pass all existing `dao.star.wgpu-ui-stream-test` and `yang.postgraphics.wgpu*` tests!
3. **Pure Functional Portable `.cljc`:**
   - Zero `atom`, `volatile!`, `array-map`, callbacks, or hidden mutable state.
   - Any reader conditionals must place `:cljd` before `:jolt` / `:cljs` / `:clj`.
4. **Gate G7 Cross-Runtime Replay, Parity & Benchmark Suite (`test/dao/gui/layout_integration_test.cljc`):**
   - End-to-end integration tests:
     - `dao.gui.layout/build-index` → `update-extent` → `preserve-anchor` → `dao.gui.layout/window` parity with `dao.gui.layout.index` across `N = 1,000 / 10,000` rows.
     - `yang.gui/compile` with `:dpi-scale` (`1.0`, `1.25`, `1.5`, `1.75`, `2.0`, `2.25`, `2.5`) → `yang.postgraphics.wgpu` / `draw2d` consuming `:physical-placements`, verifying adjacent spans `[0.1, 4.4]` + `[4.4, ...]` emit exact shared physical vertex/command edges with zero 1px seam while Layer 1 World stays strictly logical.
     - Deterministic replay / golden-hash parity test across repeated runs (confirming byte-for-byte / exact EDN equality of emitted GPU draw fragments and layout windows).
     - Negative contract: mismatched/malformed `:physical-placements` or invalid index inputs degrade safely without throwing.

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.layout-integration-test -n dao.gui.layout-tex-test -n dao.gui.layout-lowering-test -n dao.gui.layout-index-test -n dao.star.wgpu-ui-stream-test -n yang.gui-test -n yang.gui.world-test -n dao.gui.interaction-test` — ALL must pass with **0 failures, 0 errors**.
2. Also verify `jolt -Srepro -M:jolt:test -n dao.gui.layout-integration-test` if available (do NOT commit `.jolt/`).
3. Run `git diff --check` (exit 0).
4. Report exact test/assertion counts.
