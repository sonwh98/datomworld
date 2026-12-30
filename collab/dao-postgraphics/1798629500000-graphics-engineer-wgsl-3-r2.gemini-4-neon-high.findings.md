# `wgsl-3` R2 Remediation Findings Report — All 16 Codex R1 Findings Closed

**Task:** Close all Codex `gpt-6.3-astra` R1 findings (2 P0, 7 P1, 6 P2, 1 P3) from [1798628400000-reviewer-wgsl-3-uast-lowering.gpt-6.3-astra.findings.md](file:///Users/sto/workspace/datomworld-wgsl-3/collab/dao-postgraphics/1798628400000-reviewer-wgsl-3-uast-lowering.gpt-6.3-astra.findings.md).
**Worktree:** `/Users/sto/workspace/datomworld-wgsl-3` (branch `feat/wgsl-3-uast-lowering`, base `master@1994da9b1`)
**Status:** Complete (uncommitted as instructed; zero commits, merges, or pushes)

---

## 1. Finding-by-Finding Closure Matrix

| ID | Severity | Finding | Fix Summary | Regression Test(s) |
|---|---|---|---|---|
| **P0-01** | P0 | Legacy qualification aliasing & admission bypass | Enforced closed graph envelope (`check-graph-envelope`) before any normalization/qualification; required exact original output/body key equality (`(= (set out-names) (set (keys bodies)))`); replaced non-injective `qualify-legacy-kw` with `adapt-legacy-graph-injective` picking a provably fresh namespace absent from the entire graph (`pick-fresh-legacy-ns`) and inverting `(:graph re)` via `unadapt-canonical-graph` with mandatory canonical address verification against `graph-addr`. | `wgpu_test.cljc`: `legacy-qualification-aliasing-and-closed-envelope-p0-01` (both insertion orders of `:out`/`:legacy/out`, colliding `:functions`, unknown top-level keys). |
| **P0-02** | P0 | Specialization key collisions on code-generating options | Extended canonical `dao.postgraphics.uast/specialization-key` to fold all 8 code-generating target options `[:output-transfer :alpha-mode :binding-realization :workgroup-size :input-realizations :count-param :output-length :index-param]`, normalizing default `:linear`/`:input-realizations {}` and nil options identically, and stripping any extra keys from `(:key admitted)`. Used identical resolved basis in `wgpu.uast/lower-wgsl` and `wgpu/specialization-key`, refusing incompatible option combinations (`:count-param` + `:output-length`, compute options on fragment/vertex). | `dao/postgraphics/uast_test.cljc`: `specialization-key-folds-all-code-generating-options-p0-02`; `yang/postgraphics/wgpu/uast_test.cljc`: `specialization-key-isolation-p0-02-test`. |
| **P1-01** | P1 | Noncanonical peer graph content & unknown `:key` fields | `verify-local-admission` now enforces exact closed `:key` set `#{:graph :stage :uniformity :constants}` and returns ONLY the locally re-admitted canonical graph `canonical-graph` (`(:graph re)`) and locally reconstructed `canonical-admitted` for both `specialization-key` and expression lowering. | `uast_test.cljc`: `canonical-lowering-and-closed-key-p1-01-test` (`-0.0` vs `0` emits byte-identical `0.0f` and hashes; `[:key :extra]` refused). |
| **P1-02** | P1 | `:index-param` invalidating admitted storage-read bounds | Added `check-compute-index-range` proving `[0, max-idx] ⊆ (:range idx-inp)` (and `max-idx <= 2147483647` for `:i32` index params) for both static `:output-length` and dynamic `:count-param` (requiring a declared `:range` on `:count-param` when `:index-param` carries a range or is `:i32`). | `uast_test.cljc`: `compute-index-param-bounds-p1-02-test` (Codex `[0 0]` + `:output-length 2` -> `:index-range-exceeded`, unbounded dynamic count -> `:unproven-index-range`, valid bounds accepted). |
| **P1-03** | P1 | `wgpu/specialize` & `wgpu/specialization-key` bypassing `:legacy-material-v1` | Locked both `wgpu/specialization-key` and `wgpu/specialize` exclusively to `:legacy-material-v1`; any explicit non-`:legacy-material-v1` `:binding-realization` throws `{:reason :interface}` immediately. | `wgpu_test.cljc`: `refused-material` (tests both `gpu/specialize` and `gpu/specialization-key` with `:binding-realization :packed-uniform-v1` -> `:interface`). |
| **P1-04** | P1 | WGSL-invalid inter-stage interfaces | Added `check-stage-interfaces`: enforces numeric scalar/vector types at `@location` (refusing matrices/arrays with `:invalid-stage-interface`), refuses integer fragment inputs and integer vertex outputs (`:unsupported-integer-interpolation`), and requires `vec4<f32>` `@builtin(position)` as primary vertex output (`:missing-vertex-position`). | `uast_test.cljc`: `stage-interface-validation-p1-04-test` (all 3 Codex Naga/Chrome counterexamples + valid vertex shader). |
| **P1-05** | P1 | Uniform array alignment mismatch with Naga | Updated `uniform-layout` to track `:struct-fields` and emit explicit 4-byte `pad_k: u32` padding members whenever an array's natural member offset falls below its required 16-byte uniform offset (so emitted WGSL natural offset == host offset == 16). Applied `uniform-array-stride-ok?` to individual `:legacy-material-v1` uniform bindings as well. | `uast_test.cljc`: `uniform-array-mat2x2-padding-and-packing-p1-05-test` (pinned digests, `pad_0..pad_2`, 48-byte packed layout, nested arrays); `wgpu_test.cljc`: legacy uniform scalar array -> `:interface`. |
| **P1-06** | P1 | Integer `:div` and `:mod` unsound for vector lanes & unproved divisors | In `dao.postgraphics.uast`, added internal `:lane-ranges` propagation across integer-vector `:literal`, `:constant`, `:param` (ranged), `:combine`, `:component`, and `:invoke`, plus `check-integer-div-mod!` verifying EVERY scalar and vector lane proves a strictly nonzero divisor interval and excludes signed `INT_MIN / -1` and `INT_MIN % -1`. | `dao/postgraphics/uast_test.cljc`: `integer-div-and-mod-component-aware-soundness-p1-06` + updated unranged divisor check in `integer-div-truncates-toward-zero-and-refuses-traps`; `yang/postgraphics/wgpu/uast_test.cljc`: `ssa-dominance-and-cpu-semantic-parity-p2-06-test`. |
| **P1-07** | P1 | Invalid `:input-realizations` generating ill-typed `linear_rgb(f32)` & advect ignoring it | Added `validate-input-realizations`: checks every key exists in declared `:inputs`/`:textures`, restricts non-`:linear` realizations to `vec3<f32>`/`vec4<f32>` inputs and `:rgba8unorm` textures, and refuses non-`:linear` realizations on `:advect-compute-v1`. | `uast_test.cljc`: `input-realizations-validation-p1-07-test` (scalar `:f32`, unknown key, `:r8unorm` texture, `:advect-compute-v1`). |
| **P2-01** | P2 | Provenance validation accepting unrelated parent/lowering & discarding stage-1 | Updated `resolve-derivation-meta` to validate EVERY supplied provenance field independently (`:source-derivation`, `:parent`, `:policy`, `:lowering`), enforce `(= :parent (world/address :source-derivation))` when both exist, bind `:lowering` to the approved `:manifest` (`:mismatched-lowering-digest`), derive default `:policy` from effective admission limits, and return `:source-derivation` in `lower-wgsl` / `compile-wgsl` results. | `uast_test.cljc`: `provenance-integrity-and-stage1-retention-p2-01-test`. |
| **P2-02** | P2 | Advect realization ABI & silent resource dropping | Updated `plan-advect-compute-v1` to enforce exact resource accounting (1–2 total read sources; >2 refused with `:interface`) and canonical `compute.cljc` 8-field `Params` order (`dt`, `drag`, `wind`, `count`, `boundary_mode`, `wind_mode`, `bound_lo`, `bound_hi`). | `uast_test.cljc`: `advect-abi-and-resource-completeness-p2-02-test` (exact 32-byte offsets `[0 4 8 12 16 20 24 28]` + packed bytes + excess 3-field refusal). |
| **P2-03** | P2 | Legacy `wgpu.cljc` refusal codes changed | Added `map-admission-reason` in `wgpu.cljc` restoring exact historical `:reason` codes (`:unsupported-node`, `:field-bounds`, `:operand-types`, `:call`, `:unsupported-primitive`, `:loop-bound`, `:branch-type`, `:component`, `:output`, `:interface`, `:specialization-pins`) while preserving full UAST `:diagnostics` in `ex-data`; wrapped `wgpu/address` to preserve `:number` / `:duplicate-key`. | `wgpu_test.cljc`: `refused-material` updated from permissive `some?` to exact expected reason equality for every historical fixture. |
| **P2-04** | P2 | Malformed peer data escaping structured refusal path | Added bounded total `check-graph-envelope` and `bounded-node-walk` BEFORE `uast/constants-of`, `world/normalize`, `world/address`, or recursive qualification so malformed containers and excessive nesting always return `{:status :refused ...}` cleanly. | `uast_test.cljc`: `malformed-peer-data-total-refusal-p2-04-test` (Codex `{:constants 1}` counterexample, malformed containers, depth-55 and depth-150 nested ASTs). |
| **P2-05** | P2 | `pack-uniforms` accepting finite f64 values overflowing f32 | Added `f32-finite-bits?` and `f32-bits->double`; `pack-uniforms` now recursively rejects any binary32 overflow (`±Inf`, `:f32-overflow`) across scalars, vectors, matrices, and arrays, and checks declared `:range` against the actual represented binary32 value. | `uast_test.cljc`: `pack-uniforms-binary32-overflow-and-boundaries-p2-05-test` (`1e40`, `-1e40`, `3.4028235677973366e38`, max finite f32 `0x7f7fffff`, min subnormal `0x00000001`, range boundary). |
| **P2-06** | P2 | Missing acceptance & regression tests | Added regression tests for every counterexample above, pinned cross-runtime digests for `:matrix-if` and `:uniform-array-mat2x2` edge fixtures, added SSA branch/loop dominance regression fixtures, and added table-driven `uast/evaluate` ↔ `compile-wgsl` parity tests. | `uast_test.cljc`: `ssa-dominance-and-cpu-semantic-parity-p2-06-test` + pinned digests in `pinned-digests`. |
| **P3-01** | P3 | Duplicated structured branch lowering | Extracted pure helpers `lower-isolated-branches` and `emit-structured-if` in `yang.postgraphics.wgpu.uast`, unifying select-fallback and unsafe-branch lowering with single dominating-cache restoration logic. | Exercised across `heat-ramp`, `matrix-if`, and `ssa-dominance` tests. |

---

## 2. Updated Pinned Cross-Runtime Digests (Verified Identical Across CLJ & CLJD)

| Fixture | Lowercase-Hex `specialization-key` Digest | Lowercase-Hex WGSL `content-hash` (SHA-256) |
|---|---|---|
| `:heat-ramp-linear` | `89c14593df40893d48f43a14c47eb47792456e073b8ef6081960a02a9f9af2a9` | `33537d36b9d90804a9053d75ce7fbccb727be6a542223a6cbb257d4f256e4830` |
| `:heat-ramp-srgb-unorm` | `db2eaf2ee445a6dc9b47327f23aea1ddc84c154cee207c3849a1f44bd8d3a2b2` | `893ce56959bc5bb186ba649228e4500b09b62e88450fc0ca41900915e4f255ce` |
| `:velvet` | `e3e7f40cb2a2c08d94662c672fcaadf3f16efc75061d33101591e94cedd56870` | `1e9fb628c4e72e65b9e77e6b55ac61c9f62cfc56234e7913a2ff89f1a8b18b17` |
| `:advect-compute-v1` (canonical ABI + `:count-param` folded) | `da2d5f978f944fa5f72910b21f100b940df369588f13ed566712c47ba8b87615` | `0876ab29fa87f502d0da5aef2e491cbe16f4f181615f0f520a8563e9cf8f4075` |
| `:gradient-srgb-unorm` | `94a207d1ba6b2083941722acb06e98b7cc303891389fbf8809416ee053da5639` | `a061870673b54b59ddc0953cbf86a628afa2c87493cb1c53eaaea67774e9786d` |
| `:matrix-if` (new pinned edge fixture) | `ba19c5639313caa01ca2a2605888e223310f17d2c521fce33385ac29f9e67c5b` | `bb400e16fa5aaee291c01a8802dab357df4e35593b784049b29398fdc1dbf453` |
| `:uniform-array-mat2x2` (new pinned padding edge fixture) | `d2696b6cd742fe38e2d1e38aea93c62cdd431a027c1d4cd0076df4cd1aa0939a` | `d07bb424c232655c47bc515b258404f3f5d2dbdc82043f42d950af5ddc5cd76e` |

---

## 3. Mandatory Verification Results

1. **`clj-kondo` Lint (all 6 authorized files):**
   ```bash
   clj -M:kondo --lint src/cljc/dao/postgraphics/uast.cljc src/cljc/yang/postgraphics/wgpu/uast.cljc src/cljc/yang/postgraphics/wgpu.cljc test/dao/postgraphics/uast_test.cljc test/yang/postgraphics/wgpu/uast_test.cljc test/yang/postgraphics/wgpu_test.cljc
   ```
   **Result:** `linting took 2092ms, errors: 0, warnings: 0`.

2. **Full CLJ Test Suite (9 namespaces):**
   ```bash
   clj -M:test -e :slow -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.wgpu-test -n yang.wgsl-test -n yang.postgraphics.wgpu.mesh-unlit-wgsl-test -n yang.postgraphics.wgpu.srgb-transfer-test -n dao.postgraphics.p1-shaders-test -n yang.postgraphics.dependency-test -n yang.postgraphics.stage-test
   ```
   **Result:** `Ran 119 tests containing 3135 assertions. 0 failures, 0 errors.`

3. **ClojureDart (CLJD) Compilation & Dart Test Suite:**
   ```bash
   PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" \
     clojure -M:clojuredart:cljd compile dao.postgraphics.uast-test yang.postgraphics.wgpu.uast-test yang.postgraphics.wgpu-test && \
   PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" \
     dart test test/cljd-out/dao/postgraphics/uast-test_test.dart test/cljd-out/yang/postgraphics/wgpu/uast-test_test.dart test/cljd-out/yang/postgraphics/wgpu-test_test.dart
   ```
   **Result:** `Compilation succeeded` and **`+81: All tests passed!`**

4. **Dependency & Layer Analysis (`clj ./bin/analyze-deps.clj`):**
   - `dao.postgraphics.uast (in:2, out:5)` — Layer 1, zero upward dependencies
   - `yang.postgraphics.wgpu.uast (in:1, out:7)` — Layer 3, zero upward dependencies
   - `yang.postgraphics.wgpu (in:3, out:11)` — Layer 3, zero upward dependencies
   - `yang.wgsl (in:3, out:4)` — unchanged leaf Layer 3
   - `✓ No tightly coupled clusters (SCCs size > 1)`

5. **Git Scope (`git status --short` & `git diff --stat`):**
   Only the 6 authorized implementation/test files (plus collaboration report) were modified/created; `.flutter-plugins-dependencies` touched by `cljd compile` was restored.
   ```text
    M src/cljc/dao/postgraphics/uast.cljc
    M src/cljc/yang/postgraphics/wgpu.cljc
    M test/dao/postgraphics/uast_test.cljc
    M test/yang/postgraphics/wgpu_test.cljc
   ?? src/cljc/yang/postgraphics/wgpu/uast.cljc
   ?? test/yang/postgraphics/wgpu/uast_test.cljc
   ?? collab/dao-postgraphics/1798629500000-graphics-engineer-wgsl-3-r2.gemini-4-neon-high.findings.md

    src/cljc/dao/postgraphics/uast.cljc   | 163 ++++++++++++----
    src/cljc/yang/postgraphics/wgpu.cljc  | 353 ++++++++++++++++------------------
    test/dao/postgraphics/uast_test.cljc  | 105 +++++++++-
    test/yang/postgraphics/wgpu_test.cljc | 193 ++++++++++++++++---
    4 files changed, 563 insertions(+), 251 deletions(-)
   ```
