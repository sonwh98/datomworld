# Findings Report — `wgsl-6`: Semantic Paint Reference, 2D Fill & 3D Material Hooks, and `compute.cljc` `advect-wgsl` Migration

- **Branch / Worktree:** `feat/wgsl-6-hooks-and-compute` (base `master@9a3c47d27`) at `/Users/sto/workspace/datomworld-wgsl-6`
- **Status:** Complete (all changes uncommitted per instructions; zero commits/merges/pushes)
- **Specification Authority:** `docs/design/yang.postgraphics.wgsl.md` (§7.4, §9, §10 `wgsl-6`)

---

## 1. Summary of Changes (Strict Authorized Scope)

| File | Action | Summary |
|---|---|---|
| `src/cljc/dao/postgraphics/world.cljc` | Modified | Added closed `semantic-paint-keys`, `semantic-paint?`, and extended public `paint?` to accept profile-governed `:kind :semantic` paint references; registered semantic paint `:shader` addresses in `node-references` for Layer 1 `:definitions` governance. Zero WGSL, MSDF, atlas, halo, `@group`/`@binding`, or GPU handles introduced into Layer 1. |
| `src/cljc/yang/postgraphics/wgpu/draw2d.cljc` | Modified | Added `lower-semantic-fill` and `evaluate-semantic-fill-pixel`; integrated `:kind :semantic` fills into `paint-kind-error`, `shape-coverage-request` (`:paint/semantic` + `:vector/rich-styling`), `lower-fill-paint`, and `lower-ui-node`. Routes locally re-admitted UAST fills through `yang.postgraphics.wgpu.uast/compile-wgsl`, `wgpu-uast/pack-uniforms`, normalized `:dao.nao.wgpu/program` commands (zero `dao.nao.wgpu` host ABI changes), and `yang.postgraphics.software` parity/fallback. |
| `src/cljc/yang/postgraphics/wgpu/scene.cljc` | Modified | Added additive 3D custom semantic shader hooks `lower-semantic-material`, `lower-semantic-emissive`, and `evaluate-semantic-material-pixel` supporting `:hash/heat-ramp` and `:material/velvet` (standalone or combined) through local `uast/admit`, `wgpu-uast/compile-wgsl`, `wgpu-uast/pack-uniforms`, normalized `:dao.nao.wgpu/program` commands (zero host ABI changes), and `yang.postgraphics.software` parity. Preserves 100% of existing `lower-prototype-draw` and `lower-gltf-scene` behavior. |
| `src/cljc/yang/postgraphics/wgpu/compute.cljc` | Modified | Migrated `advect-wgsl` completely onto closed v1 `yang.wgsl` EDN via new `advect-wgsl-module` + `yang.wgsl/emit` with `1 <= workgroup-size <= 256` exact-integer validation. Eliminated 100% of raw `(str ...)` WGSL templates while preserving exact ABI (`Params` 32-byte 8-field struct, `[0 0]..[0 3]` bindings, bounded 64-iteration `wrap_f32`, fixed operation order matching `dao.engine/advect-step-cpu`). |
| `test/yang/postgraphics/wgpu/wgsl6_hooks_and_compute_test.cljc` | Created | Portable 4-runtime (CLJ, CLJS, CLJD, Jolt) test suite covering Layer 1 `world/paint?` positive/negative contracts, 2D custom procedural fill lowering + software SDR parity + refusals, 3D `:hash/heat-ramp` and `:material/velvet` lowering + uniform layout/packing + software parity + refusals, `compute/advect-wgsl-module` + pinned SHA-256 digests + workgroup validation, and JVM static negative-contract audits on `compute.cljc` and `world.cljc`. |

---

## 2. Detailed Implementation Notes

### 2.1 Layer 1 Semantic Paint Reference (`src/cljc/dao/postgraphics/world.cljc`)
- Defined `semantic-paint-keys` as the strictly closed set `#{:kind :shader :profile :inputs :space}`.
- `semantic-paint?` enforces:
  - Plain non-sorted map with `(= :semantic (:kind p))` and `(every? semantic-paint-keys (keys p))`, rejecting `:wgsl`, `:wgsl-edn`, `:msdf`, `:atlas`, `:halo`, `:group`, `:binding`, `:gpu-handle`, or any unknown key.
  - `:shader` must be a canonical content address (`content-address?`) or qualified keyword (`qualified-keyword?`).
  - `:profile` must be a `qualified-keyword?` (e.g. `:profile/visual`).
  - Optional `:inputs` must be a plain map from `qualified-keyword?` to a finite safe number or non-empty finite numeric vector (`<= 256` elements), blocking NaN/Inf, strings, maps, and nested WGSL smuggling.
  - Optional `:space` must be a `keyword?`.
- Exported `paint?` publicly while preserving 100% of existing solid RGBA (`color?`) and `:linear` / `:radial` / `:conic` gradient validations.
- Updated `node-references` to include `(:shader (:fill node))` when `(semantic-paint? (:fill node))`, so Layer 1 `world/semantic` enforces `:definitions` declaration and `:vector/rich-styling` capability coverage automatically.

### 2.2 Custom 2D Procedural Fill Hook (`src/cljc/yang/postgraphics/wgpu/draw2d.cljc`)
- `lower-semantic-fill` implements full local governance (§1.4):
  1. Validates `fill` via `world/semantic-paint?` (`:unsupported-paint`) and checks working color space (`:color-space-unsupported`).
  2. Enforces profile governance against `:allowed-profiles` (default `#{:profile/visual}`), refusing `:profile/exact-f32` or unknown profiles with `:unsupported-profile`.
  3. Checks sink coverage when `:sink` is provided (requiring `:paint/semantic` in `:features` and `:vector/rich-styling` in `:capabilities`, refusing `:unsupported-coverage`).
  4. Resolves the raw UAST definition locally from `(:semantic-shaders context)` — explicitly refusing missing shaders (`:unsupported-paint`) and untrusted peer inputs such as raw WGSL strings, `[:wgsl/module ...]` EDN, or pre-admitted `{:status :admitted ...}` records (`:untrusted-shader`).
  5. Re-admits locally via `dao.postgraphics.uast/admit` (`:stage :fragment`), verifies color output (`vec3<f32>` or `vec4<f32>`), and statically refuses derivative-bearing (`:dpdx`/`:dpdy`/`:fwidth`) or implicit-LOD `:sample` shaders via `software/derivative-diagnostic` (`:unsupported-coverage`, `:cause :derivative-unevaluable`).
  6. Compiles via `yang.postgraphics.wgpu.uast/compile-wgsl` with local approval pins `[graph-addr manifest]` (refusing `:unapproved-specialization` when missing/mismatched) and packs uniforms via `wgpu-uast/pack-uniforms`.
  7. Emits a normalized `:dao.nao.wgpu/program` command (`command/normalize`, passing `command/valid?` with proper `:texture` / `:sampler` binding options and zero `dao.nao.wgpu` host ABI changes) plus a prepared `yang.postgraphics.software/prepare-visual-program` handle for `evaluate-semantic-fill-pixel`.
- Integrated seamlessly into `paint-kind-error` (rejecting malformed `:kind :semantic` maps as `:unsupported-paint` ahead of coverage), `shape-coverage-request` (requesting `:paint/semantic` alongside `:vector/rich-styling`), `lower-fill-paint` (8-arity backwards-compatible), and `lower-ui-node`.

### 2.3 Custom 3D Material & Emissive Hooks (`src/cljc/yang/postgraphics/wgpu/scene.cljc`)
- `lower-semantic-emissive` lowers `:scene/instance` `:emissive` descriptors (such as `{:definition :hash/heat-ramp :inputs {:sim/heat :field/heat}}`, or a full material map containing `:emissive`).
- `lower-semantic-material` lowers custom `:material` definitions (such as `:material/velvet`), mapping Layer 1 scalar PBR keys (`:roughness`, `:sheen`, `:metallic`, `:clearcoat`, `:transmission`) into `:material/*` uniform parameter defaults (overridable via `:param-values` in context), packing uniforms via `wgpu-uast/pack-uniforms` (e.g. 8-byte layout `:material/roughness @ 0`, `:material/sheen @ 4`), and lowering any attached `:emissive` hook in the same call (`:commands [mat-program emissive-program]`).
- Both hooks enforce local catalog lookup, reject untrusted WGSL / `yang.wgsl` EDN / `{:status :admitted}` / forbidden keys (`:wgsl`, `:msdf`, `:atlas`, `:halo`, `:group`, `:binding`, `:gpu-handle`), re-admit locally via `uast/admit`, enforce `:profile/visual`, check sink coverage (`:material/emissive`, `:material/custom`, Layer 1 material features, `:scene/multilayer-pbr`), reject derivatives/implicit-LOD (`:unsupported-coverage`), verify approval pins via `wgpu-uast/compile-wgsl`, emit normalized `command/valid?` `:dao.nao.wgpu/program` commands, and prepare `software/prepare-visual-program` for `evaluate-semantic-material-pixel`.

### 2.4 `compute.cljc` `advect-wgsl` Migration (`src/cljc/yang/postgraphics/wgpu/compute.cljc`)
- Exported `(advect-wgsl-module)` and `(advect-wgsl-module workgroup-size)` returning a closed v1 `[:wgsl/module ...]` EDN form with exact-integer validation `1 <= workgroup-size <= 256` (`:invalid-workgroup-size`).
- Migrated `(advect-wgsl)` and `(advect-wgsl workgroup-size)` to emit via `(yang.wgsl/emit (advect-wgsl-module workgroup-size))` — zero `(str ...)` calls and zero raw WGSL string literals remain in `compute.cljc`.
- Preserved exact `advect-bindings` (`[0 0]..[0 3]`), 32-byte 8-field `Params` struct, bounded 64-iteration `wrap_f32`, per-particle wind guard (`if (params.wind_mode != 0u)`), fixed arithmetic order matching `dao.engine/advect-step-cpu`, and `compile-program` (`command/valid?`).
- Pinned cross-runtime SHA-256 `yang.wgsl/content-hash` digests (verified identical on CLJ and CLJD):
  - `workgroup-size = 32`:  `375b5905f0145040992ae9746f84db765ece65936b2089c2214e122c14e42173`
  - `workgroup-size = 64`:  `30c8252b1949e4152044c0301244e88aeb523bd473993a71b987254f69e292fe`
  - `workgroup-size = 128`: `32f3fd7c34fccf5f184666b13c1ff8880f48dbe3782668ff57560af83b210785`
  - `workgroup-size = 256`: `2d0f751387efb490dbfb95a9d33da695bdc3ae2f34bd5e0e6cacdb41156e354c`

---

## 3. Verification Results

All mandatory verification checks passed with 0 errors and 0 failures:

1. **`clj-kondo` lint (all 5 modified/new files):**
   ```
   clj -M:kondo --lint src/cljc/dao/postgraphics/world.cljc src/cljc/yang/postgraphics/wgpu/draw2d.cljc src/cljc/yang/postgraphics/wgpu/scene.cljc src/cljc/yang/postgraphics/wgpu/compute.cljc test/yang/postgraphics/wgpu/wgsl6_hooks_and_compute_test.cljc
   ```
   Result: **`errors: 0, warnings: 0`** (exit 0).

2. **CLJ test suites (all 7 required + `dao.postgraphics.world-test` + `yang.postgraphics.wgpu.gui-composition-test`):**
   ```
   clj -M:test -e :slow -n yang.postgraphics.wgpu.wgsl6-hooks-and-compute-test -n dao.engine-test -n yang.postgraphics.catalog-test -n yang.postgraphics.wgpu.draw2d-test -n yang.postgraphics.wgpu.scene-lowering-test -n yang.postgraphics.software-test -n yang.postgraphics.dependency-test -n dao.postgraphics.world-test -n yang.postgraphics.wgpu.gui-composition-test
   ```
   Result: **`Ran 183 tests containing 5343 assertions. 0 failures, 0 errors.`** (exit 0).

3. **ClojureDart compile & Dart test:**
   ```
   PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile yang.postgraphics.wgpu.wgsl6-hooks-and-compute-test && dart test test/cljd-out/yang/postgraphics/wgpu/wgsl6-hooks-and-compute-test_test.dart
   ```
   Result: **`Compilation succeeded` + `+4: All tests passed!`** (exit 0; `.flutter-plugins-dependencies` cleanly restored).

4. **Dependency analysis:**
   ```
   clj ./bin/analyze-deps.clj
   ```
   Result: **Exit 0, `✓ No tightly coupled clusters (SCCs size > 1)`, 0 layer violations, zero upward `dao.* -> yang.*` dependencies.** (`yang.postgraphics.dependency-test` also passed across `:clj`, `:cljs`, `:cljd`, `:jolt`).

5. **Scope check (`git status --short`):**
   Only the 4 authorized source files (`world.cljc`, `draw2d.cljc`, `scene.cljc`, `compute.cljc`), the 1 authorized new test file (`test/yang/postgraphics/wgpu/wgsl6_hooks_and_compute_test.cljc`), and the findings report are modified/created; zero forbidden files touched; zero commits/merges/pushes.
