# Engineering Task — `wgsl-3`: `yang.postgraphics.wgpu.uast` Lowering & `wgpu.cljc/specialize` Consolidation

You are acting as a **senior graphics & compilers engineer** implementing slice **`wgsl-3`** of `docs/design/yang.postgraphics.wgsl.md` in worktree `/Users/sto/workspace/datomworld-wgsl-3` (branch `feat/wgsl-3-uast-lowering`, base `master@1994da9b1`).

**Do NOT commit, merge, or push.** Leave all changes uncommitted in `/Users/sto/workspace/datomworld-wgsl-3` and write your findings report to:
`/Users/sto/workspace/datomworld-wgsl-3/collab/dao-postgraphics/1798626300000-graphics-engineer-wgsl-3-uast-lowering.gemini-4-neon-high.findings.md`

---

## Authoritative Specification & Required Reading
Read these files before writing code:
1. `/Users/sto/workspace/datomworld-wgsl-3/docs/design/yang.postgraphics.wgsl.md` — especially **§6 (Pure UAST → `yang.wgsl` EDN Lowering)**, **§5.2 (Two-Stage Addressed Derivation Provenance)**, **§9 (Negative Contract)**, and **§10 (`wgsl-3` deliverable & acceptance gate)**.
2. `/Users/sto/workspace/datomworld-wgsl-3/src/cljc/dao/postgraphics/uast.cljc` — inspect `admit`, `specialization-key`, `target-lowering-record`, `primitive-type`, `evaluate`, and all node/type/operator schemas landed in `wgsl-0`.
3. `/Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/wgsl.cljc` — inspect `emit`, `content-hash`, v1 EDN grammar, library pruning, and error codes landed in `wgsl-1`.
4. `/Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu/shaders/source.cljc` — inspect `srgb-library`, `output-transfer-edn`, and `content-hash` landed in `wgsl-2`.
5. `/Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu.cljc` and `/Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu_test.cljc` — inspect `specialize`, `specialization-key`, `compile-member`, and all existing assertions.
6. `/Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu/compute.cljc` — inspect `advect-wgsl` and `advect-bindings` for `:advect-compute-v1` binding layout alignment (do NOT migrate `compute.cljc` itself in `wgsl-3`; `compute.cljc` migration is in `wgsl-6`).
7. `/Users/sto/workspace/datomworld-wgsl-3/src/dev/subsystems.edn` — verify layer boundaries (`yang.postgraphics.wgpu.uast` belongs under `yang.postgraphics`, Layer 3; zero upward deps into Layer 1/0).

---

## Authorized Files (Strict Scope)
You may ONLY create or modify:
1. **NEW:** `src/cljc/yang/postgraphics/wgpu/uast.cljc` — pure portable `.cljc` UAST → `yang.wgsl` EDN lowering + `compile-wgsl` + layout calculator + host packing helper.
2. **MODIFY:** `src/cljc/yang/postgraphics/wgpu.cljc` — refactor `specialize` and `specialization-key` to consolidate onto `yang.postgraphics.wgpu.uast` (using `:legacy-material-v1`) + `dao.postgraphics.uast/specialization-key`, removing the legacy raw-string `emit-expression`, `primitive`, `literal`, and `type-name` codegen while preserving `specialize`'s return contract (`{:key ... :freeze ... :program ...}`), approval pins, interface limits, and `compile-member` / `transform` / `stage` / `lower-ui-fragment` / `project`.
3. **MODIFY:** `test/yang/postgraphics/wgpu_test.cljc` — explicitly migrate ONLY formatting/unrolling string assertions (per `R2-B2` / §10 `wgsl-3`) while preserving 100% of semantic, independent CPU oracle, approval rejection, layout, binding identity, digest round-trip, and bounds assertions.
4. **NEW:** `test/yang/postgraphics/wgpu/uast_test.cljc` — comprehensive portable `.cljc` test suite (running across CLJ, CLJS, CLJD, and Jolt!) covering all `wgsl-3` acceptance gates.

**Do NOT modify:** `dao/postgraphics/uast.cljc`, `yang/wgsl.cljc`, `shaders/*.cljc`, `compute.cljc`, `draw2d.cljc`, `scene.cljc`, `dao/nao/wgpu/*`, or `srgb_transfer_test.clj`.

---

## Core Requirements (Design §6 & §10 `wgsl-3`)

### 1. Zero Raw WGSL Templates
- `yang.postgraphics.wgpu.uast` and `yang.postgraphics.wgpu` MUST contain **zero** raw `(str ...)` WGSL templates and zero temporary string emitters.
- All WGSL emission MUST go through `(yang.wgsl/emit wgsl-edn {:library source/srgb-library})`.

### 2. Split Pure API in `yang.postgraphics.wgpu.uast`
Implement:
- `(lower-wgsl admitted basis)`
  - Validates local admission & approval pins strictly:
    - Refuses any peer-supplied/untrusted `{:status :admitted ...}` whose `graph` fails local re-verification / address-binding check (verify `(= (:status admitted) :admitted)`, verify `(:graph (:key admitted))` matches canonical `uast` / `jing/segment-key` address of `(:graph admitted)`, verify `:approved` equals `[graph-address manifest]`, and verify local re-admission / consistency with `dao.postgraphics.uast/admit` so tampered admission proofs or untrusted `yang.wgsl` EDN are rejected before emission!).
    - Computes canonical lowercase-hex `specialization-key` via `dao.postgraphics.uast/specialization-key` incorporating `:manifest`, `:entry`, `:stage`, `:attribute-signature`, `:precision`, `:uniformity`, `:features`, typed `:constants`, and all code-generating target options (`:output-transfer`, `:alpha-mode`, `:binding-realization`, `:workgroup-size`).
  - Returns:
    - On success: `{:status :ok :wgsl-edn [...] :specialization-key {...} :layout {...} :bindings [...] :derivation {...}}` (where `:derivation` is a valid `uast/target-lowering-record` when `:source-derivation` / `:parent` is supplied or structured derivation metadata ready for `compile-wgsl`).
    - On refusal: `{:status :refused :reason <kw> :diagnostics [...]}` (never silently truncating or falling back).
- `(compile-wgsl admitted basis)`
  - Composes `lower-wgsl` with `(yang.wgsl/emit wgsl-edn {:library source/srgb-library})`.
  - Attaches the `dao.postgraphics.uast/target-lowering-record` (with `:dao.postgraphics.derivation/backend :wgpu`, `:wgsl-hash` = `yang.wgsl/content-hash`, `:lowering`, `:specialization`, `:parent` when provided) and validates it via `uast/derivation-record?`.
  - Returns `{:status :ok :wgsl "..." :content-hash "..." :specialization-key {...} :layout {...} :bindings [...] :derivation {...} :diagnostics []}` (or `{:status :refused :reason ... :diagnostics [...]}`).

### 3. Type, Buffer Layout & Versioned `:binding-realization` Profiles (§6.3)
- **Type mapping:** `:f32`/`:i32`/`:u32`/`:bool` → `:f32`/`:i32`/`:u32`/`:bool`; `[:vec t n]` → `[:vecN t]`; `[:mat :f32 n]` → `[:matNxN :f32]`; `[:array t n]` → `[:array t n]`.
- **Host-shareable bool refusal:** Refuse `:bool` and `[:vec :bool n]` in host-shareable uniform/storage buffer interfaces (uniform `:params`, `:fields`, or compute output storage buffers) with a structured refusal.
- **Fields ALWAYS storage:** Declared `:fields` ALWAYS lower to `var<storage, read> field_F: array<T, N>;` (never `var<uniform>`), except `:advect-compute-v1` which uses runtime-sized `[:array T]` storage bindings matching `compute.cljc:61–64`.
- **Three explicit `:binding-realization` profiles** (included in `specialization-key`):
  1. `:packed-uniform-v1` (default): packs uniform `:params` into one deterministic `UniformParams` struct at `@group(0) @binding(0) var<uniform>` using an explicit WGSL std140/uniform layout calculator (aligning `vec3<f32>` / `mat4x4<f32>` / `vec4<f32>` to 16 bytes, `vec2` to 8 bytes, scalars to 4 bytes, trailing struct size rounded to struct alignment), paired with a pure host-side packing helper (`pack-uniforms` / layout metadata), followed by `:fields` (`var<storage, read>`) and `:textures` (texture + sampler pairs) ordered deterministically by canonical `pr-str` of qualified `:name`.
  2. `:legacy-material-v1` (consolidation profile for `wgpu.cljc/specialize`): preserves individual `@group(0) @binding(i)` uniform bindings followed by `var<storage, read>` field bindings in the approved `:layout` order (`arg0..`, `field0..`), `@location(i)` vertex/fragment input attributes, `@location(0)` output, and `:material` entry point.
  3. `:advect-compute-v1`: preserves runtime-sized `[0 0]` `src_field` (`storage, read`), `[0 1]` `dst_field` (`storage, read_write`), `[0 2]` `params` (`uniform`), `[0 3]` `wind_field` (`storage, read`).

### 4. Compute Scaffolding (`:stage :compute`, §6.3 rule 3)
- Enforce 1D workgroups `[X 1 1]` with positive integer `X`: **refuse** `y ≠ 1` or `z ≠ 1` (or invalid `X`) with a structured diagnostic; NEVER silently truncate.
- Emit `@compute @workgroup_size(X, 1, 1)` entry point with `@builtin(global_invocation_id) gid: vec3<u32>`, `let i = gid.x;`, bounds guard `if (i >= <bound>) { return; }` where `<bound>` is resolved from a manifest-pinned declared `:params` entry (e.g., `:count-param` in basis) or derived from output field length (refusing structurally when absent), and disjoint output store `dst_field[i] = <output expr>;` bound to `var<storage, read_write>` per declared `:outputs` entry.

### 5. Expression, Control-Flow, Operator Parity & Color-Space Lowering (§6.3, §6.4, §6.5)
- **Topological SSA (`[:let :vN ...]`)**: Post-order SSA emission preventing exponential blowup on shared subexpressions.
- **Acyclic `:invoke`**: Inline deterministically up to `uast/admit`'s proved `:max-inline-depth` (8) or emit specialized helper `[:fn ...]` declarations in canonical name-sorted order, preserving per-call-site stage and uniformity specialization.
- **Structured `:if`**:
  - Emit `[:call :select else_v then_v cond_v]` ONLY when result type is scalar or vector (`:f32`, `:i32`, `:u32`, `:bool`, `[:vec ...]`), both branches are pure value expressions with no `:sample`/`:fold`, and eager evaluation is trap-free (no `:div`/`:mod`/`:read` in branches that could trap).
  - Otherwise (matrix/array result types, or branches with `:sample`/`:fold`/`:div`/`:mod`/`:read`), emit structured `[:var-decl :rN T]` + `[:if cond_v [... [:set! :rN then_v]] [... [:set! :rN else_v]]]`.
- **Bounded `:fold` & Proved `:read`**: Emit bounded `[:for ...]` with constant `C` (or in `:legacy-material-v1` if needed, bounded `[:for ...]` is preferred per §6.3 rule 7 — and update `wgpu_test.cljc`'s formatting/unrolling assertion explicitly per §10 `wgsl-3`!) and storage reads `[:nth :field_F [:call :u32 idx]]`.
- **`:sample`**: Without `:lod` (admitted only in `:fragment` + uniform control): `[:call :textureSample :tex_T :samp_T uv]`. With `:lod`: `[:call :textureSampleLevel :tex_T :samp_T uv lod]`.
- **Operator parity (§6.5)**:
  - Float `:mod` → `x - y * floor(x / y)`; integer `:mod` → branchless floor-mod via `%` + sign correction matching `uast/evaluate`.
  - Integer `:div` → WGSL `/` (truncation toward zero, matching `uast/evaluate`).
  - `:round` → WGSL `round(x)` (IEEE 754 ties-to-even).
  - `:normalize` → guard zero-length norm (`select(v, normalize(v), dot(v, v) > 0.0f)`).
  - `:i32` / `:u32` float→int casts → clamp to target range before cast, matching `uast/evaluate`.
  - Vector comparisons (`:less`, `:greater`, `:equal`, `:less-equal`, `:greater-equal`) → preserve `[:vec :bool n]` typing.
  - Numeric literals → exact `:f32-lit` / `i` / `u` via `yang.wgsl`.
- **Color-space & transfer (§6.4)**:
  - Support `:input-realizations` (per-input or default `:linear` | `:hardware-srgb` | `:encoded-srgb-unorm`), `:output-transfer` (`:linear` | `:srgb-target` | `:srgb-unorm`), `:alpha-mode` (`:premultiplied` | `:straight`).
  - Insert `[:call :linear_rgb ...]` ONLY on `:encoded-srgb-unorm` inputs; insert `[:call :output_rgb ...]` at the final output stage (using `source/output-transfer-edn` + `{:library source/srgb-library}`). Zero WGSL `pow()` calls for sRGB.

### 6. Consolidating `yang.postgraphics.wgpu` (`wgpu.cljc`)
- Refactor `wgpu.cljc/specialization-key` and `wgpu.cljc/specialize` onto `dao.postgraphics.uast/specialization-key` and `yang.postgraphics.wgpu.uast/compile-wgsl` (`:binding-realization :legacy-material-v1`).
- Keep `wgpu.cljc/specialize`'s public return shape `{:key ... :freeze ... :program ...}` and `wgpu.cljc/specialization-key`'s `:digest` byte-vector view (converting explicitly from canonical lowercase hex with round-trip test, per §6.1!) so existing callers (`compile-member`, `command/valid?`, etc.) continue to work seamlessly.
- Preserve exact exception `:reason` keywords tested in `wgpu_test.cljc` (e.g., `:interface`, `:specialization-pins`, `:loop-bound`, `:call`, etc.) or map structured refusals cleanly.
- Delete the old hand-rolled string WGSL emitter from `wgpu.cljc` completely.

### 7. Portable 4-Runtime Test Suite (`test/yang/postgraphics/wgpu/uast_test.cljc`) & `wgpu_test.cljc`
- Remember reader-conditional ordering for 4-runtime portability: `#?(:jolt ... :cljd ... :clj ... :cljs ...)` or `#?(:cljd nil :clj ...)` for JVM-only static audits.
- Test fixtures in `uast_test.cljc` MUST include:
  1. `:hash/heat-ramp` (fragment shader with mix/color transfer, verifying identical `specialization-key` lowercase-hex digest and `content-hash` across runtimes — pin hard-coded expected digests!).
  2. `:material/velvet` (fragment shader with `:normalize` zero-guard, `:dot`, `:pow`, `:f32` uniform params, verifying `:packed-uniform-v1` layout offsets & host packing).
  3. Visual `:hash/advect` (compute shader with 1D `@workgroup_size(64, 1, 1)` scaffolding, bounds guard, disjoint `dst_field[i] = ...`, AND refusal on `[64 2 1]` / `[64 1 2]` / missing bound).
  4. 2D gradient fill (fragment shader with `:output-transfer :srgb-unorm` vs `:linear`, verifying Chebyshev `srgb_encode` splicing and zero `pow(`).
  5. Layout & control-flow edge cases: scalar-array `:fields` (`var<storage, read>`), `vec3<f32>` & `mat4x4<f32>` uniform struct 16-byte alignment, matrix-typed `:if` lowering to `[:var-decl]` + `[:if]` (NOT `select`), integer `:mod` / `:div` / `:i32` / `:u32` cast clamping, vector-bool comparisons, and `:bool` refusal in host-shareable buffers.
  6. Governance & provenance refusals: stale specialization, mismatched approval manifest, tampered/peer-supplied `{:status :admitted ...}` (e.g., forged graph address or un-admissible graph), untrusted raw `yang.wgsl` EDN rejection, and valid `target-lowering-record` derivation provenance (`uast/derivation-record?`).
  7. Hex ↔ byte-vector digest round-trip test for `wgpu.cljc/specialization-key`.
  8. Static audit (CLJ) confirming zero raw `(str ...)` WGSL templates in `yang/postgraphics/wgpu/uast.cljc` and `yang/postgraphics/wgpu.cljc`.

---

## Verification Before Finishing
Run and report all of these in your findings report:
1. `clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/uast.cljc src/cljc/yang/postgraphics/wgpu.cljc test/yang/postgraphics/wgpu/uast_test.cljc test/yang/postgraphics/wgpu_test.cljc` (0 errors, 0 warnings).
2. `clj -M:test -e :slow -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.wgpu-test -n dao.postgraphics.uast-test -n yang.wgsl-test -n yang.postgraphics.wgpu.mesh-unlit-wgsl-test -n yang.postgraphics.wgpu.srgb-transfer-test -n dao.postgraphics.p1-shaders-test -n yang.postgraphics.dependency-test` (0 failures, 0 errors).
3. `clj ./bin/analyze-deps.clj` (verify zero layer violations / zero upward dependencies).
4. `git status --short` and `git diff --stat` confirming only authorized files were created/modified.
