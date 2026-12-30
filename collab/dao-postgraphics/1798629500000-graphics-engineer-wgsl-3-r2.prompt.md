# `wgsl-3` R2 Remediation Task — Close All Codex R1 Findings (2 P0, 7 P1, 6 P2, 1 P3)

Codex `gpt-6.3-astra` (Session-ID `01a2c69d-7b59-7781-9745-dc19d03a8344`) completed an independent adversarial review of `wgsl-3`, including offline **Naga 31.0.1** and **Chrome WebGPU** validation, and returned **`VERDICT: CHANGES REQUESTED`** with 2 P0, 7 P1, 6 P2, and 1 P3 findings.

Read the full review report carefully before making any edits:
`/Users/sto/workspace/datomworld-wgsl-3/collab/dao-postgraphics/1798628400000-reviewer-wgsl-3-uast-lowering.gpt-6.3-astra.findings.md`

**Do NOT commit, merge, or push.** Write your R2 remediation summary to:
`/Users/sto/workspace/datomworld-wgsl-3/collab/dao-postgraphics/1798629500000-graphics-engineer-wgsl-3-r2.gemini-4-neon-high.findings.md`

---

## Authorized Files (Amended for P0-02 & P1-06)
In addition to the original 4 files:
- `src/cljc/yang/postgraphics/wgpu/uast.cljc`
- `src/cljc/yang/postgraphics/wgpu.cljc`
- `test/yang/postgraphics/wgpu/uast_test.cljc`
- `test/yang/postgraphics/wgpu_test.cljc`

You are **explicitly authorized** to make tightly scoped fixes in:
- `src/cljc/dao/postgraphics/uast.cljc` — ONLY for **P0-02** (extending the single canonical `specialization-key` to include `:input-realizations`, `:count-param`, `:output-length`, `:index-param` with normalized defaults) and **P1-06** (component-aware integer `:div`/`:mod` zero-divisor & signed `INT_MIN / -1` admission proofs across scalar AND vector integer types, refusing unproved runtime divisors).
- `test/dao/postgraphics/uast_test.cljc` — adding regression tests for P0-02 and P1-06 (while keeping all existing `wgsl-0` tests passing!).

Do NOT modify any other files.

---

## Mandatory Fixes (Close Every Single Finding)

### P0 Findings
1. **P0-01 (Legacy qualification aliasing & admission bypass):**
   - Enforce a closed legacy graph envelope before any transformation (reject unknown top-level keys, reject non-map/non-seq shapes, enforce bounded AST depth/node count BEFORE recursive qualification — also closes P2-04).
   - Require exact equality of original output names and original `:bodies` keys.
   - Replace `qualify-legacy-kw` with an **explicit, injective, reversible name mapping** (rejecting any collision among inputs, constants, fields, textures, outputs, or functions; e.g., never silently overwriting `:out` and `:legacy/out`).
   - Lower the **locally re-admitted canonical graph** `(:graph re)` using the reversible mapping for external names — NEVER lower the unverified peer graph and NEVER skip the semantic equivalence / address check!
   - Add regression tests for both insertion orders of `:out` / `:legacy/out`, colliding `:functions`, unknown top-level keys, and mismatched references.

2. **P0-02 (Specialization key collisions on code-generating options):**
   - In `dao.postgraphics.uast/specialization-key`, include ALL effective code-generating options in the canonical basis:
     `[:output-transfer :alpha-mode :binding-realization :workgroup-size :input-realizations :count-param :output-length :index-param]`
     (normalizing defaults consistently so absent vs default-valued options match, and rejecting unknown/incompatible keys).
   - Use the exact same resolved basis in both `yang.postgraphics.wgpu.uast/lower-wgsl` and `yang.postgraphics.wgpu/specialization-key`.
   - Add pairwise specialization-key inequality tests isolating `:input-realizations`, `:count-param`, `:output-length`, and `:index-param`.

### P1 Findings
3. **P1-01 (Noncanonical peer graph content & unknown `:key` fields):**
   - Always lower the locally re-admitted normalized graph `(:graph re)` and locally reconstructed canonical key — NEVER emit literals from the raw peer graph (e.g., `-0.0` vs `0` must emit identical canonical `0.0f`).
   - Enforce a closed set of allowed keys in `(:key admitted)` and reject any unknown extra keys (e.g., `[:key :extra]`).
   - Add regression tests for `-0.0` vs `0` byte-identical output and unknown `:key` field refusal.

4. **P1-02 (`:index-param` invalidating admitted storage-read bounds):**
   - When `:index-param` maps `gid.x` to a declared input, prove that the entire executed index interval `[0, bound - 1]` is contained in the input's admitted `:range`!
   - For `:output-length N`, require `lo <= 0` and `hi >= (dec N)` (and for `:i32` index-param, require `(dec N) <= 2147483647`).
   - For dynamic `:count-param`, require the count parameter to have a proved `:range [c-lo c-hi]` and prove `lo <= 0` and `hi >= (dec c-hi)` (and `c-hi <= 2147483647` if `:i32`); otherwise refuse structurally!
   - Add regression tests reproducing Codex's `[0 0]` range + `:output-length 2` counterexample (must refuse!).

5. **P1-03 (`wgpu/specialize` & `wgpu/specialization-key` bypassing `:legacy-material-v1`):**
   - Lock both `wgpu/specialization-key` and `wgpu/specialize` exclusively to `:legacy-material-v1`. If a caller explicitly passes any other `:binding-realization`, reject immediately with `:interface`.
   - Add regression test reproducing Codex's `:binding-realization :packed-uniform-v1` bypass attempt (must refuse with `:interface`!).

6. **P1-04 (WGSL-invalid inter-stage interfaces):**
   - Add a stage-specific entry-interface validator before EDN construction:
     - Location inputs/outputs MUST be numeric scalars or numeric vectors (`:f32`, `:i32`, `:u32`, `[:vec :f32/:i32/:u32 n]`). Refuse matrices and fixed arrays at `@location`.
     - Integer (`:i32`, `:u32`, `[:vec :i32/:u32 n]`) fragment inputs and vertex outputs require `@interpolate(flat)` in WGSL; since `yang.wgsl` v1 defers `:interpolate`, refuse integer fragment inputs and integer vertex outputs structurally (e.g., `:unsupported-integer-interpolation` / `:invalid-stage-interface`).
     - Vertex stage outputs MUST designate a valid `vec4<f32>` `@builtin(position)` output (refuse scalar/non-vec4 vertex outputs that supply no position builtin).
   - Add regression tests for all 3 Naga/Chrome counterexamples (integer fragment input, matrix fragment interface, vertex output without position).

7. **P1-05 (Uniform array alignment mismatch with Naga):**
   - Ensure every host-calculated uniform struct offset matches WGSL's natural member offset (zero disagreement with Naga!):
     - Either emit explicit scalar padding members (e.g., `_pad_N: u32`) in `UniformParams` when a uniform array member requires 16-byte alignment after a <16-byte-aligned offset, OR refuse uniform arrays whose natural member offset disagrees with 16-byte alignment. (Refusing uniform arrays whose natural offset is not 16-byte aligned OR emitting explicit padding fields that `pack-uniforms` zeros is super clean — emitting explicit `_pad_k: u32` padding members OR refusing unaligned uniform arrays cleanly closes Naga's `Alignment(Uniform, MemberOffset)` check! Make sure `uniform-layout` and emitted `UniformParams` agree 100% on every byte offset!)
     - Apply `uniform-array-stride-ok?` (16-byte element stride) to `:legacy-material-v1` individual uniform bindings too.
   - Add tests for `[:f32, [:array [:mat :f32 2] 2]]`, nested uniform arrays, and legacy uniform scalar arrays.

8. **P1-06 (Integer `:div` and `:mod` soundness for vector lanes and unproved divisors):**
   - In `dao.postgraphics.uast`, extend integer `:div` and `:mod` admission checks to ALL integer scalar AND integer vector types (`:i32`, `:u32`, `[:vec :i32 n]`, `[:vec :u32 n]`):
     - Refuse statically invalid lanes (any lane with divisor `0`, or signed `INT_MIN / -1` / `INT_MIN % -1`).
     - Refuse unproved runtime integer divisors (require a proved nonzero divisor interval — i.e., either strictly positive `[lo, hi]` with `lo > 0` or strictly negative with `hi < 0`, and for signed `:div`/`:mod` when divisor interval includes `-1`, prove dividend interval excludes `INT_MIN`; for integer vectors without per-lane range proofs, allow only constant/literal divisors with all lanes nonzero and no `INT_MIN / -1`, refusing unproven runtime vector integer divisors).
   - Add cross-runtime tests in `dao.postgraphics.uast-test` and `yang.postgraphics.wgpu.uast-test` for vector zero lane `[7 8] / [0 2]`, `INT_MIN / -1`, negative divisors, and runtime divisors with missing ranges.

9. **P1-07 (Invalid `:input-realizations` generating ill-typed `linear_rgb(f32)` & advect ignoring it):**
   - Validate every key in `:input-realizations` against declared `:inputs` and `:textures` (refuse unknown names).
   - Accept `:encoded-srgb-unorm` ONLY on `[:vec :f32 3]` / `[:vec :f32 4]` inputs (and compatible textures); refuse `:f32`, `[:vec :f32 2]`, integer, matrix, or array inputs with `:encoded-srgb-unorm`!
   - On `:advect-compute-v1`, refuse any `:encoded-srgb-unorm` / unsupported `:input-realizations` instead of silently ignoring them.

### P2 Findings
10. **P2-01 (Provenance validation & stage-1 retention):**
    - Validate EVERY supplied provenance field (never let `:parent` suppress validation of `:source-derivation`).
    - When both `:parent` and `:source-derivation` are supplied, require `(= (:parent basis) (world/address (:source-derivation basis)))`.
    - Bind `:lowering` to the locally approved `:manifest` (reject mismatched `:lowering` when both are supplied, or default `:lowering` to `:manifest`).
    - Return `:source-derivation` alongside `:derivation` in `lower-wgsl` / `compile-wgsl` results when a direct-EDN stage-1 provenance record is synthesized, and derive its `:policy` digest from the actual effective admission policy map (`uast/default-limits` / policy).
    - Add negative tests for conflicting `:parent` + invalid `:source-derivation` and mismatched `:lowering`.

11. **P2-02 (Advect realization ABI & resource completeness):**
    - Make `:advect-compute-v1` validate ALL declared fields, nonuniform inputs, and outputs — refuse any unconsumed/excess field or nonuniform input (no silent dropping!).
    - For `:advect-compute-v1`, either enforce the explicit `compute.cljc` 8-field 32-byte `Params` layout order (`dt`, `drag`, `wind`, `count`, `boundary_mode`, `wind_mode`, `bound_lo`, `bound_hi`) when matching those params, OR explicitly document/pin the exact `:advect-compute-v1` parameter layout order and test concrete offsets + packed bytes alongside binding coordinates (and never claim it preserves the 32-byte `compute.cljc` `Params` struct if it uses alphabetical sorting — even better, preserve `compute.cljc`'s exact canonical parameter order for known advect params or pin an explicit `:param-order` / manifest-defined layout!).

12. **P2-03 (Legacy `wgpu.cljc` refusal codes):**
    - Restore exact historical refusal `:reason` codes in `wgpu.cljc` (`:unsupported-node` for `{:type :effect}`, `:field-bounds` for missing/OOB field read, `:operand-types` for `f32 + bool`, `:call` for missing/recursive invoke, `:interface`, `:specialization-pins`, `:loop-bound`, etc.) while keeping detailed UAST diagnostics in `ex-data`.
    - Replace the permissive `(is (some? (refused ...)))` in `test/yang/postgraphics/wgpu_test.cljc` with exact expected refusal reason assertions!

13. **P2-04 (Total malformed-input handling):**
    - Perform bounded container/shape validation (checking maps/vectors/depth/node budget) BEFORE any `uast/constants-of`, `world/normalize`, or recursive qualification traversal so `{:status :admitted :key {} :graph {:constants 1}}` and deeply nested/malformed graphs always return `{:status :refused ...}` instead of throwing uncaught exceptions on any runtime!

14. **P2-05 (`pack-uniforms` rejecting binary32 overflow):**
    - Reject any finite binary64 value (like `1e40`) that overflows to binary32 `±Infinity` (exponent `0xFF`), recursively across scalars, vectors, matrices, and arrays.
    - Also validate the represented binary32 value against any declared `:range`.
    - Add tests for `1e40` overflow refusal, max finite binary32 (`3.4028234663852886e38`), subnormal, and rounding boundaries.

15. **P2-06 (Missing acceptance & regression tests):**
    - Add regression tests for EVERY single counterexample above (P0-01..P2-05).
    - Pin cross-runtime digests for the matrix-if and layout edge fixtures too.
    - Add dedicated branch-local and loop-local SSA dominance regression fixtures (identical nested expressions in both branches, after a structured branch, and repeated invocations inside/outside folds).
    - Add table-driven semantic comparisons against `dao.postgraphics.uast/evaluate` for valid integer and floating-point operand combinations.

### P3 Finding
16. **P3-01 (Deduplicate structured branch lowering):**
    - Extract one pure helper for isolated branch lowering + dominating-cache restoration in `src/cljc/yang/postgraphics/wgpu/uast.cljc`.

---

## Mandatory Verification Before Finishing
1. `clj -M:kondo --lint src/cljc/dao/postgraphics/uast.cljc src/cljc/yang/postgraphics/wgpu/uast.cljc src/cljc/yang/postgraphics/wgpu.cljc test/dao/postgraphics/uast_test.cljc test/yang/postgraphics/wgpu/uast_test.cljc test/yang/postgraphics/wgpu_test.cljc` (0 errors, 0 warnings).
2. `clj -M:test -e :slow -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.wgpu-test -n yang.wgsl-test -n yang.postgraphics.wgpu.mesh-unlit-wgsl-test -n yang.postgraphics.wgpu.srgb-transfer-test -n dao.postgraphics.p1-shaders-test -n yang.postgraphics.dependency-test -n yang.postgraphics.stage-test` (0 failures, 0 errors).
3. `PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile dao.postgraphics.uast-test yang.postgraphics.wgpu.uast-test yang.postgraphics.wgpu-test && dart test test/cljd-out/dao/postgraphics/uast-test_test.dart test/cljd-out/yang/postgraphics/wgpu/uast-test_test.dart test/cljd-out/yang/postgraphics/wgpu-test_test.dart` (0 failures, 0 errors).
4. `clj ./bin/analyze-deps.clj` (0 SCCs, 0 layer violations).
5. `git status --short` confirming only authorized files were modified/created.
