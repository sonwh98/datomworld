Completed-GMT: 2026-12-26 19:15:40 GMT
Completed-Local: 2026-12-27 02:15:40 +0700
Coding-Agent: ZCode (Engineer delegate, Z.AI Start Plan lane)
Model: GLM-5.4 (account:zai-start-plan/GLM-5.4)

# Fix R7 — P4-R4 GUI Layer 1/Layer 2 wiring (`feat/p4-r4-gui-l1-l2-wiring`, baseline `f9a2075de`)

Worktree: `/Users/sto/workspace/datomworld-p4-r4-wiring` (branch `feat/p4-r4-gui-l1-l2-wiring`, HEAD `f9a2075de67581af80f1e8aa4a936cfad44bd833`). Nothing committed, merged, or pushed. `native/jolt-wgpu/` and `src/cljc/dao/postgraphics/world.cljc` untouched. P2-B remains closed (untouched).

## Result

All four Round-3 review findings (1 P2-A capabilities bypass, 2 P2 blur-alone isolation, 3 P2 legacy shadow support, 4 P3 malformed clip diagnostic) are fixed and pinned with unit and Layer 1 / Layer 2 regressions.

| Verification command / check | Result |
| --- | --- |
| `clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n yang.postgraphics.dependency-test` | **Ran 49 tests containing 2,280 assertions. 0 failures, 0 errors.** (baseline before R7: 48 tests / 2,197 assertions / 0 failures; +1 `deftest`, +83 new assertions) |
| `clojure -M:kondo --lint src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc` | `errors: 0, warnings: 0` (exit 0) |
| `mise exec -- cljstyle check src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc` | exit 0 (clean) |
| `git diff --check` | exit 0 (clean) |
| `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | exit 0 (empty diff) |
| Extra sanity check: `profile-test`, `world-test`, `composer-test`, `media-test`, `raster-test`, `scene-lowering-test` | Ran 182 tests containing 2,454 assertions. 0 failures, 0 errors. |

## Exact changes

### 1. P2-A — Explicit combinations checked before generic `:capabilities`; descriptors and combinations kept in their own fields

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/dao/postgraphics/profile.cljc`**
  - Added `descriptor-capability?` requiring a qualified keyword that is not in `combination-backed-effects`.
  - Reordered `layer1-effect-covered?` so explicit Layer 1 combinations (`isolation-combination?` and `clip-combinations`) and `combination-backed-effects` (`:ui/shadow`, `:ui/backdrop`, `:ui/masks`, `:ui/blend`, `:ui/isolation`) are evaluated **before** generic `:capabilities` membership.
  - Misplaced keys in `:capabilities` (e.g. `#{:clip-rect}` or `#{:opacity-group :ui/isolation}` with `:combinations #{}` or `#{:shadow}`) can no longer satisfy combinations or combination-backed effects.
  - Reverse misplaced keys (a qualified semantic descriptor like `:vector/rich-styling` placed in `:combinations` with empty `:capabilities`) are also rejected, and `rich-styling?` requires `:vector/rich-styling` in `:capabilities`.

### 2. P2 — Blur alone retains mandatory isolation support without weakening combination enforcement

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/dao/postgraphics/profile.cljc`**
  - Updated the `:ui/isolation` clause under `(some? combs)` in `layer1-effect-covered?`:
    - When `(seq isolation-req)` is non-empty (any actual Layer 1 combination cause in `effects`, such as `:opacity-group`, `:shadow`, `:backdrop`, `:mask`, `:isolation-root`, or a non-normal blend mode), every required combination must be in `:combinations`.
    - When `isolation-req` is empty (no Layer 1 combination cause, e.g. Layer 2 `:blur` alone), explicit `(contains? features :ui/isolation)` is honored.
  - Blur alone with `:features #{:ui/blur :ui/isolation}` and empty `:capabilities`/`:combinations` returns `:ok`; blur without `:ui/isolation` refuses `:mandatory-isolation-cannot-be-disabled`; blur with `:opacity 0.5` missing `:opacity-group` still refuses `:mandatory-isolation-cannot-be-disabled` and succeeds when `:combinations` includes `:opacity-group`.

### 3. P2 — Legacy features-only shadow coverage preserved while explicit `:capabilities` and independent rich styling remain enforced

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/dao/postgraphics/profile.cljc`**
  - Extended `effect-covered?` to accept `carried` and threaded `carried` from `gui-effect-coverage`.
  - When a legacy features-only sink omits both `:capabilities` and `:combinations` (`(and (nil? caps) (nil? combs))`), `:vector/rich-styling` carried solely by a supported legacy `:ui/shadow` or `:ui/backdrop` feature present in both `:features` and `effects` (checked via `(set effects)`, since `effects` is a vector in `gui-effect-coverage`) is covered.
  - Explicit `:capabilities #{}` (or any supplied `:combinations` without `:vector/rich-styling` in `:capabilities`) still refuses `:effect-unsupported`, and independent gradient or dashed-stroke requirements (which keep `:vector/rich-styling` outside `carried`) still refuse `:effect-unsupported`.

### 4. P3 — Malformed `:clip` validated before effect coverage

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/yang/postgraphics/wgpu/ui.cljc`**
  - In `lower-ui-node*` `:ui/group`, added `pre-clip-err` running `parse-group-clip` against `(m/identity-mat4)` and `nil` surface extent before `check-effects-coverage` whenever `(some? (:clip node))`.
  - Malformed clips such as `:clip 42`, `:clip [:circle [10 10] 5]`, `:clip [:path ...]`, or `:clip [:rect 5]` now refuse `:unsupported-clip` ahead of coverage even under empty sink evidence (`:features #{}`, `:capabilities #{}`, `:combinations #{}`), while valid clips still proceed through coverage and full transform/extent validation in `parse-group-clip`.

### Regression tests added (+1 `deftest`, +83 assertions)

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/test/dao/postgraphics/gui_semantics_test.cljc`**
  - Added three `testing` blocks inside `gui-effect-coverage-layer1-projection-bridge`:
    - Misplaced `:capabilities` (`#{:clip-rect}`, `#{:opacity-group :ui/isolation}`) with `:combinations` `#{}` and `#{:shadow}`, plus reverse misplaced `:vector/rich-styling` in `:combinations`.
    - Blur-alone isolation with `:features #{:ui/blur :ui/isolation}`, blur without `:ui/isolation`, and blur + `:opacity-group` with and without `:opacity-group` in `:combinations`.
    - Legacy features-only shadow support with shadow-only `carried`, refusal under explicit `:capabilities #{}`, and refusal without shadow-only `carried`.
- **`/Users/sto/workspace/datomworld-p4-r4-wiring/test/yang/postgraphics/wgpu/gui_composition_test.cljc`**
  - Added `p4-r4-r7-r3-review-fixes-regressions` covering all four findings through `world/admission` and `ui/lower-ui-node`:
    - Both Round-3 misplaced-capabilities rows (clipped group with `:capabilities #{:clip-rect}`, opacity 0.5 rect with `:capabilities #{:opacity-group :ui/isolation}`) under `:combinations #{}` and `#{:shadow}`, reverse misplaced descriptor, and exact evidence succeeding at both layers.
    - Blur alone (`:ok`), blur without isolation (`:mandatory-isolation-cannot-be-disabled`), blur + opacity missing `:opacity-group` (`:mandatory-isolation-cannot-be-disabled`), and blur + opacity with `:opacity-group` (`:ok`).
    - Legacy shadow on `{:features #{:ui/shadow :ui/isolation} :output-spaces #{:linear-srgb}}` (`:ok`), refusal under explicit `:capabilities #{}` and under supplied `:combinations` without `:capabilities`, and refusal of independent gradient fill and dashed stroke (with and without shadow).
    - Malformed `:clip` (`42`, `[:circle [10 10] 5]`, `[:path ...]`, `[:rect 5]`) with empty sink evidence refusing `:unsupported-clip`.

## Honest notes

- While testing legacy shadow coverage, caught and fixed a bug in our initial `effect-covered?` draft where `(contains? effects %)` was called on the vector `effects` instead of `(set effects)`; fixed before verification.
- Verification was JVM-only; CLJS, CLJD, and Jolt hosts were not run in this round.
- `git diff --stat f9a2075de` shows only the four authorized tracked files modified (`profile.cljc`, `ui.cljc`, `gui_semantics_test.cljc`, `gui_composition_test.cljc`), plus this untracked findings report.
