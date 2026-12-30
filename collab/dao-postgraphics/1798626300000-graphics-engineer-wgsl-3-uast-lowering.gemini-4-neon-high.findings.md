# Engineering Findings Report — `wgsl-3`: `yang.postgraphics.wgpu.uast` Lowering & `wgpu.cljc/specialize` Consolidation

**Slice:** `wgsl-3` (`docs/design/yang.postgraphics.wgsl.md` §5.2, §6, §9, §10)
**Worktree:** `/Users/sto/workspace/datomworld-wgsl-3` (branch `feat/wgsl-3-uast-lowering`, base `master@1994da9b1`)
**Status:** Complete (uncommitted as instructed; zero commits, merges, or pushes)

---

## 1. Executive Summary

Implemented slice `wgsl-3` in strict adherence to `docs/design/yang.postgraphics.wgsl.md`:

1. **Created [`src/cljc/yang/postgraphics/wgpu/uast.cljc`](file:///Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu/uast.cljc)** — pure, 4-runtime portable (CLJ, CLJS, CLJD, Jolt) UAST → closed v1 `yang.wgsl` EDN lowering compiler (`lower-wgsl`), `yang.wgsl/emit` composer (`compile-wgsl`), WGSL uniform struct layout calculator (`uniform-layout`), validated host-side little-endian packing helper (`pack-uniforms`), and lossless lowercase-hex ↔ byte-vector digest converters (`hex->bytes`, `bytes->hex`). Contains **zero** raw `(str ...)` WGSL templates.
2. **Refactored [`src/cljc/yang/postgraphics/wgpu.cljc`](file:///Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu.cljc)** — consolidated `specialization-key` onto `dao.postgraphics.uast/specialization-key` (preserving the 32-byte vector `:digest` view via `wgpu-uast/hex->bytes`) and `specialize` onto `yang.postgraphics.wgpu.uast/compile-wgsl` (`:binding-realization :legacy-material-v1`), completely deleting the legacy raw-string WGSL code generator (`type-name`, `literal`, `binary`, `primitive`, `emit-expression`). Preserved `specialize`'s `{:key :freeze :program}` return contract, approval pins, interface limits, exact exception `:reason` codes, and all pipeline functions (`address`, `compile-member`, `transform`, `stage`, `lower-ui-fragment`, `project`).
3. **Updated [`test/yang/postgraphics/wgpu_test.cljc`](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu_test.cljc)** — explicitly migrated ONLY the formatting/unrolling string assertions (4-space indentation, canonical `0.5f` literal, SSA deduplication, and bounded `for` loop syntax per `R2-B2` / §10 `wgsl-3`) while extending the independent CPU oracle `run-scalar` to interpret canonical `yang.wgsl` assignments and bounded `for` loops, adding an explicit lowercase-hex ↔ 32-byte digest round-trip assertion, and preserving 100% of semantic, approval rejection, layout, binding identity, and bounds checks.
4. **Created [`test/yang/postgraphics/wgpu/uast_test.cljc`](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc)** — comprehensive 4-runtime portable test suite covering all `wgsl-3` fixtures, pinned cross-runtime digests, layout/alignment/packing, compute scaffolding & refusals, operator parity, color-space transfers, governance & provenance refusals, digest round-trip, and a JVM static audit verifying zero raw WGSL templates in `uast.cljc` and `wgpu.cljc`.

No unauthorized files were created or modified.

---

## 2. Detailed Implementation Architecture

### 2.1 Local Governance, Re-Admission & Provenance (`yang.postgraphics.wgpu.uast`)
- **Untrusted Input Refusal:** Raw `yang.wgsl` EDN vectors (`[:wgsl/module ...]`), raw WGSL strings, non-map inputs, and maps carrying `:wgsl-edn` are rejected immediately with `{:status :refused :reason :untrusted-input ...}`.
- **Local Re-Admission (`verify-local-admission`):** Never trusts peer-supplied `{:status :admitted ...}` records. Recomputes `(world/address (:graph admitted))`, checks exact agreement with `(:graph (:key admitted))`, `:stage`, `:uniformity`, and normalized `:constants`, and **locally re-admits** `(:graph admitted)` through `dao.postgraphics.uast/admit` (with a minimal legacy-name qualifier strictly scoped to `:legacy-material-v1` graphs using pre-`wgsl-3` unqualified keys). Tampered graph addresses, tampered `:uniformity`/`:constants`, or un-admissible graphs (e.g., `:effect`, recursion, out-of-bounds folds) are refused with `:unverified-admission` before lowering.
- **Approval Pins & Canonical `specialization-key`:** Verifies `(= (:approved basis) [graph-address (:manifest basis)])` (refusing stale/mismatched pins with `:unapproved-specialization`), validates `:attribute-signature`, `:precision :f32`, `:features`, `:entry`, `:stage`, `:output-transfer`, `:alpha-mode`, and `:input-realizations`, and delegates canonical lowercase-hex `specialization-key` computation to `dao.postgraphics.uast/specialization-key`.
- **Two-Stage Derivation Provenance (§5.2):** `lower-wgsl` validates optional `:parent`, `:source-derivation` (checking `uast/derivation-record?`, `:source-admission` kind, and exact `:restricted` graph match), and `:lowering` digest (or constructs a direct-EDN stage-1 provenance parent), and `compile-wgsl` constructs and validates a `dao.postgraphics.uast/target-lowering-record` with `:dao.postgraphics.derivation/backend :wgpu` and `:dao.postgraphics.derivation/wgsl-hash` = `yang.wgsl/content-hash`, verified via `uast/derivation-record?`.

### 2.2 Versioned `:binding-realization` Profiles, Layout Calculator & Host Packing (§6.3)
- **Host-Shareable Bool Refusal:** Rejects `:bool`, `[:vec :bool n]`, and bool-element arrays across uniform inputs, storage fields, compute outputs, and inter-stage `@location` interfaces with `:non-host-shareable-type`.
- **Fields Always Storage:** Declared `:fields` ALWAYS lower to `var<storage, read> ...: array<T, N>;` (never `var<uniform>`), except `:advect-compute-v1` which preserves runtime-sized `array<T>` storage buffers matching `compute.cljc:61–64`.
- **Three Explicit Profiles (folded into `specialization-key`):**
  1. `:packed-uniform-v1` (default): packs uniform `:params` (sorted by canonical `pr-str` of `:name`) into `struct UniformParams` at `@group(0) @binding(0) var<uniform>`, using an explicit WGSL std140/uniform layout calculator (`vec3`/`vec4`/`mat3x3`/`mat4x4` → 16-byte align, `vec2`/`mat2x2` → 8-byte align, scalars → 4-byte align, trailing struct size rounded to struct alignment, refusing uniform arrays whose element stride is not a multiple of 16 bytes), followed sequentially by `:fields` (`var<storage, read>`) and `:textures` (texture + sampler pairs).
  2. `:legacy-material-v1`: preserves `wgpu.cljc/specialize`'s exact individual `@group(0) @binding(i)` uniform bindings followed by `var<storage, read>` field bindings in approved `:layout` order (`arg0..`, `field0..`), `@location(i)` inputs, `@location(0)` output, `:material` entry point, interface limits (`≤ 32` bindings, `≤ 16` attributes, field lengths `1..65536`), and derivative-free refusal unless `:derivatives` feature is present.
  3. `:advect-compute-v1`: preserves `[0 0]` `src_field` (`storage, read`, runtime-sized), `[0 1]` `dst_field` (`storage, read_write`, runtime-sized), `[0 2]` `params` (`uniform` `Params` struct), and optional `[0 3]` `wind_field` (`storage, read`, runtime-sized).
- **Pure Host Packing (`pack-uniforms`):** Encodes IEEE-754 binary32 floats purely via `dao.host.float/float64->bits` (identical across CLJ, CLJS, CLJD, and Jolt with zero host typed-array FFI), handles column-major `mat3x3<f32>` 16-byte column padding, and enforces declared parameter `:type` and `:range` contracts before packing (matching `dao.postgraphics.uast/evaluate`).

### 2.3 Compute Scaffolding, Control Flow, Operator Parity & Color Space (§6.3–§6.5)
- **Compute Scaffolding (`:stage :compute`):** Strictly enforces 1D `:workgroup-size [X 1 1]` with positive integer `X` (refusing `y ≠ 1`, `z ≠ 1`, `X ≤ 0`, or missing `:workgroup-size` with `:invalid-workgroup-size`, never silently truncating). Emits `@compute @workgroup_size(X, 1, 1)`, `@builtin(global_invocation_id) gid: vec3<u32>`, `let i: u32 = gid.x;`, bounds guard `if (i >= <bound>) { return; }` resolved from `:count-param` or `:output-length` (refusing with `:missing-compute-bound` when absent), and disjoint store `dst_field[i] = ...;`.
- **Topological SSA & DAG Deduplication:** Emits post-order `[:let :vN T expr]` bindings with dominating-scope deduplication for pure expressions, lowering a 10-deep diamond DAG to 11 SSA bindings instead of 2,047.
- **Structured `:if` Lowering:** Emits `[:call :select else_v then_v cond_v]` ONLY when result type is scalar/vector AND both branches (transitively through `:invoke`) contain no `:sample`, `:fold`, `:read`, `:div`, `:mod`, or derivative primitives. Matrix/array results and side-condition/trap-capable branches lower to `[:var-decl :rN T]` + `[:if cond_v [... [:set! :rN then_v]] [... [:set! :rN else_v]]]`.
- **Bounded `:fold` & Acyclic `:invoke`:** `:fold` lowers to a bounded `for (var fiN: i32 = 0i; fiN < Ci; fiN += 1i)` loop with proved storage reads `field[u32(fiN)]` (or returns `init` directly when `C = 0`). Acyclic `:invoke` evaluates arguments once into SSA locals and inlines deterministically inside the caller's stage and uniformity context.
- **Operator Parity (§6.5):**
  - Float `:mod` → `x - y * floor(x / y)`; unsigned `:mod` → `x % y`; signed `:i32` / `vecN<i32>` `:mod` → branchless `select(r, r + b, (r != 0) & ((r < 0) != (b < 0)))`.
  - Integer `:div` → WGSL `/` (truncation toward zero).
  - Unsigned `:neg` → `0u - x` / `vecN<u32>(0u) - x` (valid WGSL; unary `-` is illegal on `u32` in W3C WGSL).
  - `:rsqrt` → WGSL `inverseSqrt(x)`; `:round` → WGSL `round(x)` (IEEE 754 ties-to-even).
  - `:normalize` → zero-length guard `select(v, normalize(v), dot(v, v) > 0.0f)`.
  - Float → `:i32` / `:u32` casts → exact binary32 range clamping before conversion (`select(i32(clamp(a, -2.147483648e9f, 2.14748352e9f)), 2147483647i, (a >= 2.147483648e9f))` and `select(u32(clamp(a, 0.0f, 4.29496704e9f)), 4294967295u, (a >= 4.294967296e9f))`).
  - Mixed scalar/vector `:clamp`, `:mix`, `:step` splat scalar operands to matching vector types as required by WGSL.
  - Vector comparisons preserve `[:vec :bool n]`.
- **Color-Space Ownership (§6.4):** Inserts `[:call :linear_rgb ...]` ONLY on `:encoded-srgb-unorm` inputs/textures (never `:hardware-srgb` or `:linear`), emits `(source/output-transfer-edn output-transfer)` and calls `[:call :output_rgb ...]` (applying linear-light premultiplication iff `:alpha-mode :premultiplied`) at fragment RGB/RGBA outputs, and compiles via `(yang.wgsl/emit wgsl-edn {:library source/srgb-library})` so Chebyshev helpers splice on demand with zero WGSL `pow()` calls for sRGB.

---

## 3. Pinned Cross-Runtime Expected Digests

Pinned in `test/yang/postgraphics/wgpu/uast_test.cljc`:

| Fixture | Lowercase-Hex `specialization-key` Digest | Lowercase-Hex WGSL `content-hash` (SHA-256) |
|---|---|---|
| `:hash/heat-ramp` (`:linear`) | `89c14593df40893d48f43a14c47eb47792456e073b8ef6081960a02a9f9af2a9` | `33537d36b9d90804a9053d75ce7fbccb727be6a542223a6cbb257d4f256e4830` |
| `:hash/heat-ramp` (`:srgb-unorm`) | `db2eaf2ee445a6dc9b47327f23aea1ddc84c154cee207c3849a1f44bd8d3a2b2` | `893ce56959bc5bb186ba649228e4500b09b62e88450fc0ca41900915e4f255ce` |
| `:material/velvet` (`:packed-uniform-v1`) | `e3e7f40cb2a2c08d94662c672fcaadf3f16efc75061d33101591e94cedd56870` | `1e9fb628c4e72e65b9e77e6b55ac61c9f62cfc56234e7913a2ff89f1a8b18b17` |
| Visual `:hash/advect` (`:advect-compute-v1`) | `039dc41bf00bdbf1762fb327d880679cb1947cfeec6e439fafdbfe9182be0a9c` | `f3269959aa41ec95b6db619a88d7bffdd3f69dbcac64ac901f27ce408eb36e44` |
| 2D Gradient Fill (`:srgb-unorm`) | `94a207d1ba6b2083941722acb06e98b7cc303891389fbf8809416ee053da5639` | `a061870673b54b59ddc0953cbf86a628afa2c87493cb1c53eaaea67774e9786d` |

---

## 4. Notable Engineering Catches During Implementation & Audit

1. **JVM vs JS constant normalization equality:** `dao.postgraphics.uast/admit` stores normalized integral floats (`0`, `1`) in `:graph` while retaining raw `definition` floats (`0.0`, `1.0`) in `:key :constants`. Comparing `(:constants (:key admitted))` against `uast/constants-of (:constants graph)` via `world/normalize` guarantees exact equality across CLJ (where `(= 0 0.0)` is `false`), CLJS, CLJD, and Jolt.
2. **4-Runtime Portability Audit:**
   - Replaced `(int ch)` character-code checks in identifier sanitization with `dao.host.text/{unit-count,code-unit}` (preventing CLJS/CLJD string-character coercion bugs).
   - Replaced the vector-constant `(case out-t [:vec :f32 3] ... [:vec :f32 4] ...)` in `apply-output-transfer` with `(cond (= [:vec :f32 3] out-t) ... (= [:vec :f32 4] out-t) ...)` so ClojureDart compiles cleanly without hitting `cljd-hash not implemented for class clojure.lang.PersistentVector`.
   - Eliminated `transient` vectors in `uast.cljc` and `re-matches` in `uast_test.cljc` so both implementation and tests stay compatible with Jolt as well as CLJ/CLJS/CLJD.
   - Ordered all reader conditionals `:jolt -> :cljd -> :clj -> :cljs` (and `#?(:cljd nil :clj ...)` for JVM-only static audits).
3. **WGSL Spec Compliance Catches:**
   - Unsigned `:neg` lowers to `0u - a` (since W3C WGSL forbids unary `-` on `u32`/`vecN<u32>`).
   - `:rsqrt` lowers to WGSL `inverseSqrt`.
   - Float→int cast clamp upper bounds use exact binary32 predecessors (`2147483520.0f` for `i32`, `4294967040.0f` for `u32`) paired with `select(..., INT_MAX/UINT_MAX, a >= 2^31/2^32)` because `2147483647.0` and `4294967295.0` round up to `2^31` / `2^32` in binary32.
   - Scalar operands to vector `:clamp`, `:mix`, and `:step` are explicitly splatted to matching WGSL vector types.

---

## 5. Verification Results

### 5.1 `clj-kondo` Lint
Command:
```bash
clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/uast.cljc src/cljc/yang/postgraphics/wgpu.cljc test/yang/postgraphics/wgpu/uast_test.cljc test/yang/postgraphics/wgpu_test.cljc
```
Result: **0 errors, 0 warnings** (`linting took 959ms, errors: 0, warnings: 0`).

### 5.2 Clojure & ClojureDart Test Suites
CLJ command:
```bash
clj -M:test -e :slow \
  -n yang.postgraphics.wgpu.uast-test \
  -n yang.postgraphics.wgpu-test \
  -n dao.postgraphics.uast-test \
  -n yang.wgsl-test \
  -n yang.postgraphics.wgpu.mesh-unlit-wgsl-test \
  -n yang.postgraphics.wgpu.srgb-transfer-test \
  -n dao.postgraphics.p1-shaders-test \
  -n yang.postgraphics.dependency-test \
  -n yang.postgraphics.stage-test
```
Result: **Ran 105 tests containing 2964 assertions. 0 failures, 0 errors.** (Targeted `uast-test` + `wgpu-test` post-CLJD fix: **15 tests, 262 assertions, 0 failures, 0 errors**.)

CLJD command:
```bash
PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" \
  clojure -M:clojuredart:cljd compile yang.postgraphics.wgpu.uast-test yang.postgraphics.wgpu-test && \
PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" \
  dart test test/cljd-out/yang/postgraphics/wgpu/uast-test_test.dart test/cljd-out/yang/postgraphics/wgpu-test_test.dart
```
Result: **Compilation succeeded; `+14: All tests passed!`** (all 14 portable tests across `uast-test` and `wgpu-test`, confirming identical pinned specialization-key digests and WGSL SHA-256 content hashes on CLJD alongside CLJ, CLJS/Node, and Jolt).

Additional regression check (`dao.engine-test`, `yang.postgraphics.catalog-test`):
Result: **Ran 42 tests containing 1329 assertions. 0 failures, 0 errors.**

### 5.3 Dependency & Layer Analysis
Command:
```bash
clj ./bin/analyze-deps.clj
```
Result: **Exit code 0.**
- `yang.postgraphics.wgpu.uast (in:1, out:7)` — Layer 3 (`yang.postgraphics`), zero upward dependencies into Layer 1/0, zero circular dependencies, `✓ No tightly coupled clusters (SCCs size > 1)`.
- `yang.postgraphics.wgpu (in:3, out:11)` — zero circular dependencies, zero layer violations.
- `yang.wgsl (in:3, out:4)` — unchanged leaf Layer 3 boundary.
- `yang.postgraphics.dependency-test` (`device-source-import-closure` and `sibling-isolation` across `:clj`, `:cljs`, `:cljd`, `:jolt`): **0 failures, 0 errors.**

### 5.4 Working Tree Scope Check (`git status --short` & `git diff --stat`)
```text
 M src/cljc/yang/postgraphics/wgpu.cljc
 M test/yang/postgraphics/wgpu_test.cljc
?? collab/dao-postgraphics/1798626300000-graphics-engineer-wgsl-3-uast-lowering.gemini-4-neon-high.findings.md
?? collab/dao-postgraphics/1798626300000-graphics-engineer-wgsl-3-uast-lowering.gemini-4-neon-high.stdout.log
?? collab/dao-postgraphics/1798626300000-graphics-engineer-wgsl-3-uast-lowering.prompt.md
?? src/cljc/yang/postgraphics/wgpu/uast.cljc
?? test/yang/postgraphics/wgpu/uast_test.cljc

 src/cljc/yang/postgraphics/wgpu.cljc  | 263 ++++++++++------------------------
 test/yang/postgraphics/wgpu_test.cljc | 102 ++++++++++---
 2 files changed, 158 insertions(+), 207 deletions(-)
```

---

## 6. Residual Notes & Follow-Ups
- **External GPU / Naga Validation:** Local `naga` CLI binary was not installed in this environment (`which naga` returned empty); all emitted WGSL modules were validated through `yang.wgsl/emit`'s full structural validator and manually audited line-by-line against W3C WGSL grammar/typing rules (including `u32` negation, binary32 cast bounds, `inverseSqrt`, branchless signed floor-mod, 16-byte uniform alignment/stride, and `@workgroup_size(X, 1, 1)` compute scaffolding). Full native Naga and Chrome WebGPU runtime execution can be run directly against the emitted outputs of `yang.postgraphics.wgpu.uast/compile-wgsl` in CI/GPU-equipped hosts.
- **Downstream Slices (Unmodified per Strict Scope):** `yang.postgraphics.software` per-pixel evaluation (`wgsl-4`), `draw2d.cljc` migration (`wgsl-5`), and `compute.cljc` migration onto `yang.wgsl` (`wgsl-6`) remain untouched and ready to consume `yang.postgraphics.wgpu.uast`.
