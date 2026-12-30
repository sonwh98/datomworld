# Engineering Task — `wgsl-6`: Semantic Paint Reference, 2D Fill & 3D Material Hooks, and `compute.cljc` `advect-wgsl` Migration

You are acting as a **senior graphics & compilers engineer** implementing slice **`wgsl-6`** of `docs/design/yang.postgraphics.wgsl.md` in worktree `/Users/sto/workspace/datomworld-wgsl-6` (branch `feat/wgsl-6-hooks-and-compute`, base `master@9a3c47d27`).

**Do NOT commit, merge, or push.** Leave all changes uncommitted in `/Users/sto/workspace/datomworld-wgsl-6` and write your findings report to:
`/Users/sto/workspace/datomworld-wgsl-6/collab/dao-postgraphics/1798638200000-graphics-engineer-wgsl-6-hooks-and-compute.gemini-4-neon-high.findings.md`

---

## Authoritative Specification & Required Reading
Read these files before writing code:
1. `/Users/sto/workspace/datomworld-wgsl-6/docs/design/yang.postgraphics.wgsl.md` — specifically **§7.4 (Four Shader Domains, World Schema & Polyglot Frontends)**, **§9 (Negative Contract)**, and **§10 (`wgsl-6` deliverable & falsifiable acceptance gate)**.
2. `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/dao/postgraphics/world.cljc` — inspect `paint?` (lines 1684–1696) and the surrounding Layer 1 semantic validators (strictly zero WGSL, MSDF, atlas, halo, `@group`/`@binding`, or GPU handles in Layer 1!).
3. `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/yang/postgraphics/wgpu/draw2d.cljc` — inspect `paint-kind-error`, `lower-fill-paint`, `lower-ui-fragment`, and existing `:vector/shape` `:fill` lowering.
4. `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/yang/postgraphics/wgpu/scene.cljc` — inspect `:scene/instance` / `:material` / `:emissive` lowering hooks.
5. `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/yang/postgraphics/wgpu/compute.cljc` — inspect `advect-wgsl` (lines 42–104), `advect-bindings`, and `compile-program` to migrate `advect-wgsl` completely onto `yang.wgsl` EDN (zero raw `(str ...)` WGSL templates!).
6. `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/yang/postgraphics/wgpu/uast.cljc` and `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/yang/postgraphics/software.cljc` — use the `wgsl-3` (`compile-wgsl` / `lower-wgsl`) and `wgsl-4` (`evaluate-visual-pixel` / `render-visual-surface`) pipelines for custom 2D procedural fills and 3D materials (`:hash/heat-ramp` / `:material/velvet`).
7. `/Users/sto/workspace/datomworld-wgsl-6/test/dao/engine_test.cljc`, `/Users/sto/workspace/datomworld-wgsl-6/test/yang/postgraphics/wgpu/draw2d_test.cljc`, `/Users/sto/workspace/datomworld-wgsl-6/test/yang/postgraphics/wgpu/scene_lowering_test.cljc`, and `/Users/sto/workspace/datomworld-wgsl-6/test/dao/postgraphics/world_test.cljc` (if present).

---

## Authorized Files (Strict Scope)
You may ONLY create or modify:
1. **MODIFY:** `src/cljc/dao/postgraphics/world.cljc` — extend `paint?` (lines 1684–1696) with a profile-governed semantic paint reference (`:kind :semantic`, closed key set, zero WGSL/MSDF/atlas/halo/GPU fields!).
2. **MODIFY:** `src/cljc/yang/postgraphics/wgpu/draw2d.cljc` — wire custom `:vector/shape` `:fill` (when `:kind :semantic`) through `yang.postgraphics.wgpu.uast/compile-wgsl` + `yang.postgraphics.software` fallback/parity, refusing cleanly for unsupported coverage/profiles/unapproved shaders without changing `dao.nao.wgpu` host ABI.
3. **MODIFY:** `src/cljc/yang/postgraphics/wgpu/scene.cljc` — wire additive custom `:material` / `:emissive` semantic shader hooks (supporting `:hash/heat-ramp` and `:material/velvet`) through `yang.postgraphics.wgpu.uast/compile-wgsl` (zero `dao.nao.wgpu` host ABI changes, clean refusal for unsupported coverage/unapproved shaders).
4. **MODIFY:** `src/cljc/yang/postgraphics/wgpu/compute.cljc` — migrate `advect-wgsl` completely onto `yang.wgsl` EDN (`advect-wgsl-module` + `yang.wgsl/emit`), eliminating 100% of raw `(str ...)` WGSL templates while preserving exact ABI, bindings, `wrap_f32`, `workgroup-size`, and `dao.engine-test` / `catalog-test` compatibility!
5. **NEW:** `test/yang/postgraphics/wgpu/wgsl6_hooks_and_compute_test.cljc` — comprehensive 4-runtime portable `.cljc` test suite (CLJ, CLJS, CLJD, Jolt) covering every `wgsl-6` acceptance gate.

**Do NOT modify:** `dao/nao/wgpu/*`, `dao/postgraphics/uast.cljc`, `dao/engine.cljc`, `yang/wgsl.cljc`, `yang/postgraphics/wgpu/uast.cljc`, `yang/postgraphics/software.cljc`, or `srgb_transfer_test.clj`.

---

## Core Requirements (Design §7.4, §9 & §10 `wgsl-6`)

### 1. Layer 1 Semantic Paint Reference (`dao.postgraphics.world/paint?`)
- Extend `paint?` in `src/cljc/dao/postgraphics/world.cljc` to accept a strictly closed, profile-governed semantic paint reference:
  ```clojure
  {:kind :semantic
   :shader <canonical-address-or-qualified-keyword>  ; e.g. :hash/heat-ramp or :segment/...
   :profile <qualified-keyword>                      ; e.g. :profile/visual
   :inputs {<qualified-kw> <finite-value-or-vec>}    ; optional closed map of semantic parameter values
   :space <keyword>}                                 ; optional color space keyword (e.g. :linear-srgb)
  ```
- **Closed key set:** Reject ANY extra/unknown key inside a `:kind :semantic` paint map (explicitly rejecting `:wgsl`, `:wgsl-edn`, `:msdf`, `:atlas`, `:halo`, `:group`, `:binding`, `:gpu-handle`, etc.)!
- **Negative Contract (§9):** Zero MSDF, atlas, halo, WGSL strings, `yang.wgsl` EDN, or `@group`/`@binding` concepts may enter `dao.postgraphics.world`.
- Keep all existing solid color and `:linear`/`:radial`/`:conic` gradient `paint?` validations 100% intact.

### 2. Custom 2D Procedural Fill Hook (`yang.postgraphics.wgpu.draw2d`)
- Wire additive `:kind :semantic` fill support in `yang.postgraphics.wgpu.draw2d` (exporting a clean helper e.g. `lower-semantic-fill` and integrating cleanly with `paint-kind-error` / shape lowering when a semantic paint registry/catalog + approval policy is provided):
  - Looks up the semantic shader definition locally (never trusting peer-supplied WGSL or `{:status :admitted}`), verifies approval pins & profile governance, compiles through `yang.postgraphics.wgpu.uast/compile-wgsl` (producing a valid `dao.nao.wgpu/program` command with zero host ABI changes + uniform buffer packing via `wgpu-uast/pack-uniforms`), and refuses cleanly (`{:status :refused :reason :unsupported-paint ...}` / `:unapproved-specialization` / `:unsupported-coverage`) when the shader is unknown, unapproved, unsupported by the active profile, or carries derivatives/unsupported coverage.
  - Existing `draw2d` tests (`draw2d-test`, `gui-composition-test`) MUST pass 100% unchanged!

### 3. Custom 3D Material & Emissive Hook (`yang.postgraphics.wgpu.scene`)
- Wire additive custom `:material` and `:emissive` semantic shader lowering in `yang.postgraphics.wgpu.scene` (e.g. `lower-semantic-material` / `lower-semantic-emissive`, supporting `:hash/heat-ramp` and `:material/velvet`):
  - Compiles the admitted UAST material/emissive definition via `yang.postgraphics.wgpu.uast/compile-wgsl`, packs uniform parameters via `wgpu-uast/pack-uniforms`, emits normalized `:dao.nao.wgpu/program` commands (zero `dao.nao.wgpu` host ABI changes), and returns structured refusals for unapproved shaders, unsupported coverage, or invalid inputs.
  - Preserves 100% of existing `scene.cljc` behavior and `scene_lowering_test.cljc`!

### 4. Migrate `compute.cljc` `advect-wgsl` onto `yang.wgsl`
- In `src/cljc/yang/postgraphics/wgpu/compute.cljc`:
  - Export `(advect-wgsl-module workgroup-size)` returning a pure closed v1 `yang.wgsl` EDN module (`[:wgsl/module ...]`) for the canonical 1D particle advection kernel (`Params` 32-byte 8-field struct, `[0 0]` `src_field`, `[0 1]` `dst_field`, `[0 2]` `params`, `[0 3]` `wind_field`, `wrap_f32` bounded 64-iteration loop, `@compute @workgroup_size(X, 1, 1)` `fn main` with exact fixed operation order matching `dao.engine/advect-step-cpu`!).
  - Validate `workgroup-size` (`1 <= workgroup-size <= 256`, integer).
  - Migrate `(advect-wgsl)` and `(advect-wgsl workgroup-size)` to emit via `(yang.wgsl/emit (advect-wgsl-module workgroup-size))` — **zero raw `(str ...)` WGSL templates** remaining in `compute.cljc`!
  - Verify `dao.engine-test` and `yang.postgraphics.catalog-test` pass 100% unchanged!

### 5. Comprehensive 4-Runtime Portable Test Suite (`test/yang/postgraphics/wgpu/wgsl6_hooks_and_compute_test.cljc`)
Remember 4-runtime portability rules (no vector-constant `case`, no `re-matches` in portable sections, `#?(:cljd nil :clj ...)` for JVM-only static audits):
1. **Layer 1 `world/paint?` positive & negative-contract tests:** valid `:kind :semantic` paints accepted; extra keys (`:wgsl`, `:wgsl-edn`, `:msdf`, `:atlas`, `:halo`, `:group`, `:binding`, `:gpu-handle`) refused; existing solid/gradient paints unchanged.
2. **2D custom procedural fill (`draw2d`):** lowers a custom 2D procedural gradient/heat fill to a valid `dao.nao.wgpu/program` (`command/valid?`), matches `yang.postgraphics.software` within `v11.md` §9 SDR parity bounds, and refuses cleanly for unapproved / unknown / derivative-bearing / unsupported-coverage shaders.
3. **3D `:hash/heat-ramp` and `:material/velvet` hooks (`scene`):** lowers both `:material` and `:emissive` hooks through `wgpu.uast/compile-wgsl` to valid `dao.nao.wgpu/program` commands (`command/valid?`), verifies uniform packing offsets/bytes and parity with `yang.postgraphics.software`, and refuses cleanly on governance/coverage failures.
4. **`compute.cljc` `advect-wgsl` migration:** verifies `advect-wgsl-module` + `advect-wgsl` for default `64` and custom workgroup sizes (e.g., `32`, `128`, `256`), pins cross-runtime SHA-256 `content-hash` digests, verifies exact `advect-bindings` (`[0 0]..[0 3]`) and `compile-program` (`command/valid?`), rejects invalid workgroup sizes (`0`, `-1`, `257`), and includes a CLJ static audit confirming zero raw `(str ...)` WGSL templates in `compute.cljc`.

---

## Mandatory Verification Before Finishing
1. `clj -M:kondo --lint src/cljc/dao/postgraphics/world.cljc src/cljc/yang/postgraphics/wgpu/draw2d.cljc src/cljc/yang/postgraphics/wgpu/scene.cljc src/cljc/yang/postgraphics/wgpu/compute.cljc test/yang/postgraphics/wgpu/wgsl6_hooks_and_compute_test.cljc` (0 errors, 0 warnings).
2. `clj -M:test -e :slow -n yang.postgraphics.wgpu.wgsl6-hooks-and-compute-test -n dao.engine-test -n yang.postgraphics.catalog-test -n yang.postgraphics.wgpu.draw2d-test -n yang.postgraphics.wgpu.scene-lowering-test -n yang.postgraphics.software-test -n yang.postgraphics.dependency-test` (0 failures, 0 errors).
3. `PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile yang.postgraphics.wgpu.wgsl6-hooks-and-compute-test && dart test test/cljd-out/yang/postgraphics/wgpu/wgsl6-hooks-and-compute-test_test.dart` (0 failures, 0 errors; restore `.flutter-plugins-dependencies` afterward).
4. `clj ./bin/analyze-deps.clj` (0 SCCs, 0 layer violations, zero upward `dao.* → yang.*` deps).
5. `git status --short` confirming only authorized files were modified/created.
