Completed-GMT: 2026-12-26 19:28:52 GMT
Completed-Local: 2026-12-27 02:28:52 +0700
Coding-Agent: ZCode (Engineer delegate, Z.AI Start Plan lane)
Model: GLM-5.4 (account:zai-start-plan/GLM-5.4)

# Fix R8 — P4-R4 GUI Layer 1/Layer 2 wiring (`feat/p4-r4-gui-l1-l2-wiring`, baseline `f9a2075de`)

Worktree: `/Users/sto/workspace/datomworld-p4-r4-wiring` (branch `feat/p4-r4-gui-l1-l2-wiring`, HEAD `f9a2075de67581af80f1e8aa4a936cfad44bd833`). Nothing committed, merged, or pushed. `native/jolt-wgpu/` and `src/cljc/dao/postgraphics/world.cljc` untouched.

## Result

All three Round-4 review findings (2 P2 + 1 P3) are fixed and pinned with unit and Layer 1 / Layer 2 regressions.

| Verification command / check | Result |
| --- | --- |
| `clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n yang.postgraphics.dependency-test` | **Ran 50 tests containing 2,396 assertions. 0 failures, 0 errors.** (baseline before R8: 49 tests / 2,280 assertions / 0 failures; +1 `deftest`, +116 new assertions) |
| `clojure -M:kondo --lint src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc` | `errors: 0, warnings: 0` (exit 0) |
| `mise exec -- cljstyle check src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc` | exit 0 (clean) |
| `git diff --check` | exit 0 (clean) |
| `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | exit 0 (empty diff) |
| Extra sanity check: `profile-test`, `world-test`, `composer-test`, `media-test`, `raster-test`, `scene-lowering-test` | Ran 182 tests containing 2,454 assertions. 0 failures, 0 errors. |

## Exact changes

### 1. P2 — Keep descriptor and feature evidence distinct in both coverage paths

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/dao/postgraphics/profile.cljc`**
  - Replaced the broad `descriptor-capability?` predicate with explicit vocabulary sets matching `world/node-descriptors`:
    - `semantic-descriptors`: `#{:ui/image :vector/rich-styling :text/outlined :scene/multilayer-pbr :media/live-frames}`
    - `pure-descriptors`: `#{:ui/image :vector/rich-styling :scene/multilayer-pbr :media/live-frames}` (excluding `:text/outlined`, which keeps its documented dual role in both `:capabilities` and `:features`).
  - Updated `effect-covered?` and `layer1-effect-covered?`:
    - Pure semantic descriptors (such as `:vector/rich-styling`) can never be satisfied by `:features` in either the direct feature check or the explicit-`:combinations` fallback.
    - Profile features outside `semantic-descriptors` (such as `:ui/blur`, `:ui/isolation`, `:text/shaping`, `:text/path-placement`) can never be satisfied by `:capabilities` whether `:combinations` is present or omitted.
    - Preserved `:text/outlined` in both `:features` and `:capabilities`, and preserved the narrow legacy shadow/backdrop exception for `:vector/rich-styling`.

### 2. P2 — Normalize full opacity before extracting Layer 1 combinations

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/yang/postgraphics/wgpu/ui.cljc`**
  - Added `normalize-node-opacity` and applied it at the entry of `node-layer1-requirements` before calling `world/node-combinations`: integral full opacity `1.0` normalizes to `1` and `-0.0`/`0.0` normalizes to `0` (matching `world/normalize` in `world/admission`), eliminating the spurious `:opacity-group` combination caused by JVM `(not= 1 1.0)` on raw nodes and scoped Worlds.
  - Partial opacity (`0.5`) still produces `:opacity-group` and mandatory isolation; `1` and `1.0` both admit with `#{}` combinations and lower `:ok` on both empty Layer 1 sinks and empty features-only sinks across standalone nodes, groups with scoped references, and whole-World lowering.

### 3. P3 — Distinguish omitted evidence from malformed supplied evidence

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/dao/postgraphics/profile.cljc`**
  - Added `sink-capabilities` and updated `sink-combinations` to check `(contains? sink k)`: both return `nil` **only** when the key is absent from the sink map, `(set raw)` for sets/sequentials (including `#{}`), and `#{}` (fail-closed, non-nil) for any malformed supplied value (`42`, `false`, `{}`, `nil`, `:all`, etc.).
  - Also guarded `:ui/rounded-rect`'s `valid-caps?` check so malformed non-set/non-sequential `:capabilities` cannot prove `:ui/rounded-rect`.
  - Malformed `:capabilities` (`42`, `false`, `{}`, `nil`, `:all`) on the legacy shadow sink now refuse `:effect-unsupported` instead of activating the legacy shadow exception, and malformed `:combinations` fail closed as well.

### Regression tests added (+1 `deftest`, +116 assertions)

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/test/dao/postgraphics/gui_semantics_test.cljc`**
  - Extended the legacy shadow block with malformed `:capabilities` (`42`, `false`, `{}`, `nil`, `:all`) and malformed `:combinations` (`42`, `false`, `{}`, `nil`, `:all`) refusal assertions.
  - Added a `testing` block asserting descriptor vs feature separation in both coverage paths (`:vector/rich-styling` misplaced in `:features`, absent, and correctly placed in `:capabilities`; `:ui/blur` misplaced in `:capabilities`, absent, and correctly placed in `:features`) while verifying `:text/outlined` retains its documented dual role.
- **`/Users/sto/workspace/datomworld-p4-r4-wiring/test/yang/postgraphics/wgpu/gui_composition_test.cljc`**
  - Added `p4-r4-r8-r4-review-fixes-regressions` covering:
    - Dashed-stroke rect and linear-gradient rect under misplaced (`:features #{:vector/rich-styling}`), absent, and correctly placed (`:capabilities #{:vector/rich-styling}`) evidence through `world/admission`, whole-World lowering, and standalone node lowering; plus `:blur 4` under misplaced (`:capabilities #{:ui/blur}`), absent, and correctly placed (`:features #{:ui/isolation :ui/blur}`) evidence.
    - Opacity `1`, `1.0`, and `0.5` through `world/admission`, whole-World lowering (both rect root and group with scoped ref), direct group lowering, and empty features-only sink lowering.
    - Malformed `:capabilities` (`42`, `false`, `{}`, `nil`, `:all`) on the legacy shadow sink refusing `:effect-unsupported`.

## Honest notes

- Verification was JVM-only; CLJS, CLJD, and Jolt hosts were not executed in this round.
- `git diff --stat f9a2075de` shows only the four authorized tracked files modified (`profile.cljc`, `ui.cljc`, `gui_semantics_test.cljc`, `gui_composition_test.cljc`), plus this untracked findings report.
