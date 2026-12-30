# R2 Remediation Summary — `wgsl-6` (Addressing GLM-5.3 Review Findings)

- **Branch / Worktree:** `feat/wgsl-6-hooks-and-compute` (uncommitted; zero commits/merges/pushes)
- **Review Addressed:** `collab/dao-postgraphics/1798639600000-reviewer-wgsl-6-hooks-and-compute.glm-5.3.findings.md` (0 P0, 0 P1, 2 code P2s + 3 P3 cleanups)

---

## 1. Fixes Implemented

1. **P2-1 (`src/cljc/yang/postgraphics/wgpu/scene.cljc`):**
   - Added `numeric-input-value?` and `check-descriptor-inputs` called inside `lower-semantic-scene-shader` for both `lower-semantic-emissive` and `lower-semantic-material`.
   - Any non-numeric `:inputs` entry (e.g. unresolved field binding `{:sim/heat :field/heat}` or `{:material/normal :field/normals}`) now fails closed with:
     `{:status :refused :reason :unsupported-coverage :detail {:role role :cause :unresolved-field-binding :input k :binding v}}` instead of being silently dropped.
   - Removed the silent filtering in `extract-material-uniform-params` and `lower-semantic-emissive`, updated docstrings (including `material-scalar-param-aliases` noting the Layer 1 `[0, 1]` `:sheen` bound vs `(1, 4]` via `:param-values`/`:inputs`), updated valid test fixtures to pass numeric `:inputs`, and added regression tests for both emissive and material unresolved field bindings.

2. **P2-2 (`src/cljc/yang/postgraphics/wgpu/draw2d.cljc`):**
   - In the `(world/semantic-paint? fill)` branch of `lower-fill-paint`, fail closed when `(< (double opacity) 1.0)` with:
     `{:status :refused :reason :unsupported-coverage :detail {:cause :semantic-fill-opacity-unsupported :opacity opacity}}` instead of baking opacity into unused placeholder vertices.
   - Added a regression test verifying `:opacity 0.5` on a semantic-filled `:vector/shape` refuses cleanly with `:unsupported-coverage` / `:semantic-fill-opacity-unsupported`.

3. **P3-6 (`src/cljc/yang/postgraphics/wgpu/draw2d.cljc`):**
   - Extended `paint-kind-error` and `lower-stroke-paint` to reject `(world/semantic-paint? stroke)` and `(world/semantic-paint? (:color stroke))` with `:unsupported-stroke`.
   - Added regression tests covering both forms.

4. **P3-8 (`src/cljc/yang/postgraphics/wgpu/draw2d.cljc`):**
   - Standardized `evaluate-semantic-fill-pixel`'s missing-software-program refusal detail to `{:cause :software-program-unavailable}` (matching `scene.cljc`) and added a regression assertion.

5. **P3-5 (`src/cljc/yang/postgraphics/wgpu/draw2d.cljc` & `src/cljc/yang/postgraphics/wgpu/scene.cljc`):**
   - Included the first 12 hex characters of `(:content-hash compiled)` in default generated `:dao.nao.wgpu/id` keywords (`:draw2d-semantic/<name>-<12hex>`, `:scene-emissive/<name>-<12hex>`, `:scene-material/<name>-<12hex>`) so distinct specializations of the same shader (e.g. `:linear` vs `:srgb-unorm`) never collide.
   - Added regression tests asserting distinct default `:dao.nao.wgpu/id`s across transfer specializations in both `draw2d` and `scene`.

---

## 2. Verification Results

- **`clj-kondo` lint (all 5 modified/new files):** `errors: 0, warnings: 0` (exit 0).
- **CLJ test suites** (`wgsl6-hooks-and-compute-test`, `dao.engine-test`, `catalog-test`, `draw2d-test`, `scene-lowering-test`, `software-test`, `dependency-test`, `world-test`, `gui-composition-test`): **`Ran 183 tests containing 5371 assertions. 0 failures, 0 errors.`** (exit 0).
- **ClojureDart compile + Dart test** (`yang.postgraphics.wgpu.wgsl6-hooks-and-compute-test`): **`Compilation succeeded` + `+4: All tests passed!`** (exit 0; `.flutter-plugins-dependencies` restored).
- **`git status --short`:** Strictly limited to the 4 authorized source files, 1 new test file, and collab artifacts; zero unauthorized changes.
