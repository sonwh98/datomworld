Created-GMT: 2026-12-30 19:57:30 GMT
Created-Local: 2026-12-31 02:57:30 +07
Coding-Agent: glm
Session-ID: b7410649-d83c-46f0-bf05-b27ec30f87ef
# Task: engineer-malleability-layout
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798660650000 | Status: active | Rationale: Implement Slice 2 (layout) of Lead System Architect API surface reduction plan (dao.gui.layout 38 -> 22 public defns)

# Implementation Brief: Malleability Slice 2 — `dao.gui.layout` (38 → 22 public `defn`s)

You are implementing **Slice 2 (`layout`)** of the Lead System Architect's API surface reduction plan in `/Users/sto/workspace/datomworld-malleability-layout` (branch `feat/malleability-layout`).

## Authorized File Scope
- **Modify:**
  - `src/cljc/dao/gui/layout.cljc`
  - `src/cljc/yang/gui.cljc`
  - `test/dao/gui/layout_lowering_test.cljc`
  - `test/dao/gui/layout_integration_test.cljc`
- **Create:**
  - `src/cljc/dao/gui/layout/units.cljc`
  - `src/cljc/dao/gui/layout/pixel_grid.cljc`
  - `src/cljc/dao/gui/layout/viewport.cljc`
- Do NOT touch any other files (leave `dao.gui.layout.index` and `dao.gui.layout.paragraph` untouched).

## Exact Plan Requirements
1. **Create `src/cljc/dao/gui/layout/units.cljc`:**
   - Owns the existing micro-unit constants and 6 numeric functions: `round-even`, `layout-units`, `finite-number?`, `dimension?`, `micro-units`, `round-layout`.
2. **Create `src/cljc/dao/gui/layout/pixel_grid.cljc`:**
   - Depends on `dao.gui.layout.units`.
   - Owns device-coordinate pixel snapping. Export ONLY `add-coord` and `snap-device-geometry`.
   - Keep `snap-pixels`, `snap-coord`, `snap-edge-span`, `snap-rect` as `defn-` inside `pixel_grid.cljc`.
   - Update `src/cljc/yang/gui.cljc` to require `dao.gui.layout.pixel-grid` for `add-coord` and `snap-device-geometry`.
3. **Create `src/cljc/dao/gui/layout/viewport.cljc`:**
   - Depends on `dao.gui.layout.units` and `dao.gui.layout.index`.
   - Owns the guarded extent API and both `window` paths; exports `extent-index?`, `build-index`, `update-extent`, `preserve-anchor`, `offset-of`, `index-at-offset`, `total-extent`, `window`.
4. **Update `src/cljc/dao/gui/layout.cljc` (38 → 22 public `defn`s):**
   - **Demote to `defn-`:** `alignment`, `flex-sizes`, `tracks`, `atomic-box-metrics`, `cap-height-center-offset`.
   - **Keep `build-index`, `update-extent`, `window`** as thin delegators forwarding their exact arities/docs to `dao.gui.layout.viewport`.
   - **Keep exactly these 22 public `defn`s:**
     `set-glue`, `hpack`, `vpack`, `clamp-size`, `box`, `size`, `loose`, `align-items`, `allocate-flex`, `track`, `track-needs-intrinsic?`, `allocate-tracks`, `text-box-metrics`, `paragraph-box-metrics`, `pad-box-metrics`, `compose-baseline-row`, `cross-align-offset`, `content-bias`, `detect-sizing-cycle`, `build-index`, `update-extent`, `window`.
   - Preserve `:cljd`-first reader conditionals, pure functional style (zero `array-map`, zero mutable state), and exact `1e-6` rounding & `O(log N)` bounds.
5. **Update tests (zero coverage loss):**
   - `test/dao/gui/layout_lowering_test.cljc`: retarget `add-coord`/`snap-device-geometry` to `dao.gui.layout.pixel-grid`; exercise `snap-pixels`/`snap-coord`/`snap-edge-span`/`snap-rect` cases through `snap-device-geometry`; exercise `cap-height-center-offset` and invalid-cap fallback through `cross-align-offset`.
   - `test/dao/gui/layout_integration_test.cljc`: retarget `extent-index?`, `preserve-anchor`, `offset-of`, `index-at-offset`, `total-extent` to `dao.gui.layout.viewport` (keep `build-index`/`update-extent`/`window` on `dao.gui.layout`).

## Verification (FOREGROUND only, no backgrounding)
1. JVM: `clojure -M:test -n dao.gui.layout-tex-test -n dao.gui.layout-paragraph-test -n dao.gui.layout-index-test -n dao.gui.layout-lowering-test -n dao.gui.layout-integration-test -n yang.gui.stage1-test`
2. Targeted CLJS/Node: `clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(dao\\.gui\\.layout-(tex|paragraph|index|lowering|integration)|yang\\.gui\\.stage1)-test$"}'` (run with `NODE_PATH=/Users/sto/workspace/datomworld/node_modules`; no untracked `node_modules` symlinks).
3. CLJD/Dart: `bb src/dev/cljd_agg.clj --only dao.gui.layout-tex-test,dao.gui.layout-paragraph-test,dao.gui.layout-index-test,dao.gui.layout-lowering-test,dao.gui.layout-integration-test,yang.gui.stage1-test` (restore `.flutter-plugins-dependencies` if dirtied).
4. `git diff --check` and `git status --short`. Report exact public `defn` count in `layout.cljc` and exact test results.
