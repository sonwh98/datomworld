Completed-GMT: 2026-12-26 19:00:37 GMT
Completed-Local: 2026-12-27 02:00:37 +07
Coding-Agent: ZCode (Engineer delegate, Z.AI Start Plan lane)
Model: GLM-5.4 (account:zai-start-plan/GLM-5.4)

# Fix R6 — P4-R4 GUI Layer 1/Layer 2 wiring (`feat/p4-r4-gui-l1-l2-wiring`, baseline `f9a2075de`)

Worktree: `/Users/sto/workspace/datomworld-p4-r4-wiring` (branch `feat/p4-r4-gui-l1-l2-wiring`, HEAD `f9a2075de67581af80f1e8aa4a936cfad44bd833`). Nothing committed, merged, or pushed. `native/jolt-wgpu/` and `src/cljc/dao/postgraphics/world.cljc` untouched (the separate Layer 1 `:normal` alias follow-up in `world.cljc:2003` was intentionally left out of scope as directed).

## Result

Both Round-2 P2 findings (P2-A and P2-B) are fixed and pinned with unit and Layer 1 / Layer 2 parity regressions.

| Verification command / check | Result |
| --- | --- |
| `clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n yang.postgraphics.dependency-test` | **Ran 48 tests containing 2,197 assertions. 0 failures, 0 errors.** (baseline before this round: 47 tests / 2,024 assertions / 0 failures; +1 `deftest`, +173 new assertions) |
| `clojure -M:kondo --lint src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc` | `errors: 0, warnings: 0` (exit 0) |
| `mise exec -- cljstyle check src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc` | exit 0 (clean) |
| `git diff --check` | exit 0 (clean) |
| `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | exit 0 (empty diff) |
| Extra sanity check: `profile-test`, `world-test`, `composer-test`, `media-test`, `raster-test`, `scene-lowering-test` | Ran 182 tests containing 2,454 assertions. 0 failures, 0 errors. |

## Exact changes

### P2-A — Enforce exact `:combinations` membership and clip combinations independently of isolation

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/dao/postgraphics/profile.cljc`**
  - Added `clip-combinations` (`#{:clip-rect :clip-path}`), `combination-backed-effects` (`#{:ui/isolation :ui/shadow :ui/backdrop :ui/blend :ui/masks}`), `sink-combinations` (returns `nil` only when `:combinations` is omitted/nil, returns a set including `#{}` for an explicitly empty set, and fails closed to `#{}` on malformed non-collection values), and `effect-covered?`.
  - Updated `layer1-effect-covered?`:
    - When `(some? combs)` (including explicitly empty `#{}`), every Layer 1 combination (`isolation-combination?` and `clip-combinations`) requires exact `(contains? combs effect)` membership — never falling back to `:features` (removing the previous default `:ui/isolation` fallback).
    - Every combination-backed Layer 2 effect (`:ui/shadow`, `:ui/backdrop`, `:ui/masks`, `:ui/blend`, `:ui/isolation`) checks exact membership against `combs` (and `:vector/rich-styling` in `:capabilities` for `:ui/shadow`/`:ui/backdrop` when `:capabilities` is supplied), and cannot be bypassed by `:features`.
    - Non-combination profile features (`:text/shaping`, `:text/path-placement`, `:ui/blur`, etc.) and semantic descriptors continue to resolve via `:features` / `:capabilities`, and `:ui/rounded-rect` remains proven by `(some? caps)`.
    - When `(nil? combs)` (legacy features-only sinks omitting `:combinations`), the legacy features-only path is preserved: isolation combinations fall back to their `:ui/*` feature (`:ui/shadow`, `:ui/backdrop`, `:ui/masks`, `:ui/isolation`), and clip combinations remain honored as baseline UI clipping.
  - Updated `gui-effect-coverage` to evaluate both `missing` and the fresh post-derivation `still-missing` check through `effect-covered?`, and extended the non-derivable isolation guard so no `isolation-combination?` can be derived or bypass mandatory isolation refusal (`:mandatory-isolation-cannot-be-disabled`).

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/yang/postgraphics/wgpu/ui.cljc`**
  - Replaced `node-isolation-combinations` + `node-layer1-requirements` so `node-layer1-requirements` includes every canonical Layer 1 combination from `world/node-combinations` alongside `world/node-descriptors`, explicitly including clip combinations (`:clip-rect` / `:clip-path`) computed safely even for malformed non-sequential `:clip` values (preserving `:unsupported-clip` validation in `parse-group-clip`).
  - Updated `:view/portal` coverage checking to include `(node-layer1-requirements node)` alongside `:ui/isolation`.

### P2-B — Structural World-wrapper discrimination, mixed-context root preservation, and conflicting-ownership refusal

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/src/cljc/yang/postgraphics/wgpu/ui.cljc`**
  - Moved `scoped-world-map?` ahead of `context-nodes` and used it (`(and (map? x) (nil? (:op/kind x)) (map? (:nodes x)) (vector? (:roots x)))`) instead of `(contains? nodes :nodes)` to discriminate scoped World wrappers from bare node tables. A bare node table containing legal node IDs `:nodes` and/or `:roots` is never misread as a World wrapper (values in a node table are node maps, never a `:roots` vector).
  - Updated `context-nodes`:
    - Guards on `(map? context)`.
    - Collects all declared owning roots across `:world`, a `:nodes` World wrapper, `:root`, and `:dao.postgraphics/world`.
    - Returns `{:conflict roots}` whenever more than one distinct owning root is declared.
    - Preserves the owning root from `:world` when both `:world` and a bare `:nodes` table are present in the same context.
    - Retains `{:nodes table :root nil}` ID-only lookup when only a genuinely unscoped bare table is supplied.
  - Updated `resolve-node-ref`, the `:ui/group` child loop, and `lower-ui-node` to refuse conflicting ownership with `:child-root-mismatch` (`{:roots ...}`) and root mismatches with `:child-root-mismatch` (`{:node ... :root ...}`).
  - Updated whole-World lowering in `lower-ui-node` (when `(and (scoped-world-map? node) (map? context))`) to strip any outer `:world`, `:nodes`, `:root`, and `:dao.postgraphics/world` keys before installing `:nodes (:nodes node)` and `:root root-addr`, so whole-World lowering is cleanly self-scoped even when the bare table contains `:nodes`/`:roots` node IDs or the outer context carries another `:world`.

### Regression tests added (+1 `deftest`, +173 assertions)

- **`/Users/sto/workspace/datomworld-p4-r4-wiring/test/dao/postgraphics/gui_semantics_test.cljc`**
  - Added two `testing` blocks inside `gui-effect-coverage-layer1-projection-bridge` covering:
    - `:features #{:ui/isolation}` + `:combinations #{:shadow}` refusing `:opacity-group` (with and without `:ui/isolation`, and under a rogue `:fallback` derivation), exact `:opacity-group` coverage, legacy features-only coverage, and explicitly empty `:combinations #{}` refusing all combination-backed effects.
    - `:clip-rect` / `:clip-path` requiring exact membership independently of `:ui/isolation`, combined isolation + clip independence, and legacy features-only clip preservation.
- **`/Users/sto/workspace/datomworld-p4-r4-wiring/test/yang/postgraphics/wgpu/gui_composition_test.cljc`**
  - Added `p4-r4-r6-p2-fixes-regressions` covering:
    - Layer 1 `world/admission` vs Layer 2 `ui/lower-ui-node` parity on both Round-2 review table cases (filled rect with `:opacity 0.5` under `#{:ui/isolation}` + `#{:shadow}`, empty `:combinations`, exact `#{:opacity-group}`, and legacy features-only; group with `:clip [:rect [0 0 10 10]]` and one rect child under empty sets, `#{:ui/isolation}` + `#{}`, `#{:clip-path}`, exact `#{:clip-rect}`, legacy `full-sink`, and combined clip + opacity).
    - Direct, nested, and deeply nested lookups in mixed contexts (`{:world w :nodes (:nodes w)}`).
    - Direct, nested, and whole-World lowering of Layer 1-admitted Worlds containing legal node IDs `:x`, `:nodes`, `:roots`, and nested `:g -> [:root/w :c]` (plus whole-World lowering with an outer `:world`, foreign-root refusal, and ID-only lookup on genuinely unscoped bare tables).
    - Refusal of conflicting ownership across `[:world :nodes]`, `[:world :root]`, `[:world :nodes :root]`, `[:nodes :root]`, and `[:world :dao.postgraphics/world]` for both direct and nested lookups, plus agreement when all inputs declare the same root.

## Honest notes

- Verification was JVM-only; CLJS, CLJD, and Jolt hosts were not run in this round (only portable `cljc` primitives were added; no reader conditionals or new requires).
- `world.cljc:2003` (`:normal` blend alias projection) was intentionally left untouched per the brief.
- `git diff --stat f9a2075de` shows only the four authorized tracked files modified (`profile.cljc`, `ui.cljc`, `gui_semantics_test.cljc`, `gui_composition_test.cljc`), plus this untracked findings report.
