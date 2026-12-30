Created-GMT: 2026-12-30 20:12:00 GMT
Created-Local: 2026-12-31 03:12:00 +07
Coding-Agent: codex
Session-ID: 01a2c894-c08e-75f0-914b-813a00d55ca8
# Task: reviewer-malleability-layout
Role: Code Reviewer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798661520000 | Status: active | Rationale: Cross-family read-only review of glm-5.3-flash Slice 2 (layout) API surface reduction (dao.gui.layout 38 -> 22 public defns)

# Review Prompt: Malleability Slice 2 — `dao.gui.layout` (38 → 22 public `defn`s)

Perform a read-only cross-family review of **Slice 2 (`layout`)** in `/Users/sto/workspace/datomworld-malleability-layout` (branch `feat/malleability-layout`, authored by `glm-5.3-flash`, Session-ID `b7410649-d83c-46f0-bf05-b27ec30f87ef`).

## Files to Inspect
- `collab/dao-star/1798660650000-engineer-malleability-layout.prompt.md`
- `src/cljc/dao/gui/layout/units.cljc` (new)
- `src/cljc/dao/gui/layout/pixel_grid.cljc` (new)
- `src/cljc/dao/gui/layout/viewport.cljc` (new)
- `src/cljc/dao/gui/layout.cljc` (modified)
- `src/cljc/yang/gui.cljc` (modified)
- `test/dao/gui/layout_lowering_test.cljc` (modified)
- `test/dao/gui/layout_integration_test.cljc` (modified)

## Review Checklist
1. **Exact Public API & Dependency Direction:**
   - `dao.gui.layout` has exactly the 22 specified public `defn`s; `alignment`, `flex-sizes`, `tracks`, `atomic-box-metrics`, `cap-height-center-offset` are `defn-`; `build-index`, `update-extent`, `window` delegate cleanly to `viewport` preserving exact arities.
   - `pixel_grid.cljc` exports ONLY `add-coord` and `snap-device-geometry` (`snap-pixels`/`snap-coord`/`snap-edge-span`/`snap-rect` are `defn-`).
   - Dependency DAG is strictly acyclic: `layout → viewport → index`, `layout`/`viewport`/`pixel-grid → units`, `yang.gui → layout` & `pixel-grid`, zero reverse edges.
2. **Purity, Portability & Zero Regressions:**
   - `:cljd` before `:jolt`/`:cljs`/`:clj` in all reader conditionals; zero `array-map`; zero mutable state; exact `1e-6` rounding & `O(log N)` bounds preserved.
   - Zero test coverage lost in `layout_lowering_test.cljc` and `layout_integration_test.cljc` (retargeted assertions genuinely test every original tie/edge/fallback case).
   - No stale references to moved symbols anywhere in `src/` or `test/`.

## Output
Emit structured findings (BLOCKER / MAJOR / MINOR / NIT) and an explicit final verdict (`CONFIRM: CLEAN` or `REQUEST_CHANGES`) directly to stdout. Do NOT edit any files.
