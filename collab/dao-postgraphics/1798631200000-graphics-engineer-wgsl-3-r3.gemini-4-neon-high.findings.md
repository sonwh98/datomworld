# `wgsl-3` R3 Final Remediation Findings Report — All 8 Remaining Codex R2 Items Closed

**Task:** Close all 8 remaining items from Codex `gpt-6.3-astra` R2 review ([1798630600000-reviewer-wgsl-3-r2.gpt-6.3-astra.findings.md](file:///Users/sto/workspace/datomworld-wgsl-3/collab/dao-postgraphics/1798630600000-reviewer-wgsl-3-r2.gpt-6.3-astra.findings.md)) per [1798631200000-graphics-engineer-wgsl-3-r3.prompt.md](file:///Users/sto/workspace/datomworld-wgsl-3/collab/dao-postgraphics/1798631200000-graphics-engineer-wgsl-3-r3.prompt.md).
**Worktree:** `/Users/sto/workspace/datomworld-wgsl-3` (branch `feat/wgsl-3-uast-lowering`, base `master@1994da9b1`)
**Status:** Complete (uncommitted as instructed; zero commits, merges, or pushes)

---

## 1. Closure Matrix for All 8 Remaining Items

| ID | Severity | Finding | Fix Summary | Regression Test(s) |
|---|---|---|---|---|
| **R2-P0 + P1-06** | P0 / P1 | `vector-lane-ranges` confused a 2-element parameter `:range [lo hi]` with a 2-component literal `[v0 v1]` | Split `vector-lane-ranges` in [dao/postgraphics/uast.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/src/cljc/dao/postgraphics/uast.cljc) into `vector-value-lane-ranges` (singleton lanes `[[v0 v0] [v1 v1] ...]` strictly for vector `:literal` / `:constant` values) and `vector-param-lane-ranges` (replicated `[[lo hi] ...]` across all `n` lanes strictly for ranged vector `:param` declarations). | [test/dao/postgraphics/uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/dao/postgraphics/uast_test.cljc) (`integer-div-and-mod-component-aware-soundness-p1-06`) & [test/yang/postgraphics/wgpu/uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc) (`ssa-dominance-and-cpu-semantic-parity-p2-06-test`): reproduce both Codex R2 counterexamples (`[:vec :i32 2]` `:range [0 1]` indexing a length-1 field via component 0 → `:unproven-index`; `[:vec :i32 2]` `:range [-2 2]` divisor → `:division-by-zero`) plus positive contrast (`:range [0 0]`). |
| **R2-P1** | P1 | Unbounded 1D compute workgroup X accepted `[65536 1 1]` and `[4294967296 1 1]` | Added `max-workgroup-size-x = 256` (WebGPU baseline 1D limit, strictly within Naga's `65535` and `i32` max) in `validate-workgroup-size` in [yang/postgraphics/wgpu/uast.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu/uast.cljc), enforcing `(<= 1 (nth wg 0) 256)` and refusing larger values with `:invalid-workgroup-size`. | [test/yang/postgraphics/wgpu/uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc) (`advect-compute-scaffolding-and-refusals-test`): `[256 1 1]` accepted; `[257 1 1]`, `[65536 1 1]`, and `[4294967296 1 1]` refused with `:invalid-workgroup-size`. |
| **P1-07** | P1 | Non-`:linear` `:input-realizations` accepted on non-color `vec3<f32>` domains (e.g. `:material/normal` in `:geometry`) | Added explicit `color-semantic-domains` whitelist (`#{:color :srgb :linear-srgb :encoded-srgb :albedo :emissive :diffuse :specular :paint :tint :rgba :rgb}`) in `validate-input-realizations` in [yang/postgraphics/wgpu/uast.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu/uast.cljc), refusing non-`:linear` realizations on non-color domains (`:geometry`, `:direction`, `:normal`, `:uv`, `:test`, etc.) with `:invalid-input-realizations`. | [test/yang/postgraphics/wgpu/uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc) (`input-realizations-validation-p1-07-test`): `{:material/normal :encoded-srgb-unorm}` on `velvet-def` refused with `:invalid-input-realizations`. |
| **P2-01** | P2 | Unverified `:parent` address accepted without a verified `:source-derivation` record | Updated `resolve-derivation-meta` in [yang/postgraphics/wgpu/uast.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu/uast.cljc) so supplying `:parent` without a matching verified `:source-derivation` is refused with `:unverified-parent-provenance`. | [test/yang/postgraphics/wgpu/uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc) (`provenance-integrity-and-stage1-retention-p2-01-test`): `{:parent (world/address {})}` refused with `:unverified-parent-provenance`. |
| **P2-02** | P2 | `:advect-compute-v1` allowed incomplete/partial `Params` structs instead of the full 8-field 32-byte `compute.cljc` ABI | Enforced the complete 8-field 32-byte `compute.cljc` `Params` schema (`dt: f32, drag: f32, wind: f32, count: u32, boundary_mode: u32, wind_mode: u32, bound_lo: f32, bound_hi: f32`) in `plan-advect-compute-v1` in [yang/postgraphics/wgpu/uast.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu/uast.cljc), refusing partial or wrong-typed param sets with `:interface`. Updated pinned `advect-def` fixture to declare all 8 fields. | [test/yang/postgraphics/wgpu/uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc) (`advect-compute-scaffolding-and-refusals-test`, `advect-abi-and-resource-completeness-p2-02-test`): full 8-field 32-byte ABI verified and pinned; partial 3-param shader refused under `:advect-compute-v1` (`:interface`) and accepted under `:packed-uniform-v1`; excess 3-field shader with all 8 params refused (`:interface`). |
| **P2-03** | P2 | Wrong-arity `:mix`/`:min` mapped to `:operand-types` and `:fold` over missing field mapped to `:field-bounds` in legacy `wgpu.cljc` | Updated `map-admission-reason` in [yang/postgraphics/wgpu.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu.cljc) with node/op and `:requirement` context so wrong-arity calls on non-binary primitives (`:mix`, `:min`, etc.) map to `:unsupported-primitive` and `:fold` over missing fields (`:requirement :over`) maps to `:loop-bound`. | [test/yang/postgraphics/wgpu_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu_test.cljc) (`refused-material`): exact assertions for 1-arg `:mix` → `:unsupported-primitive`, 1-arg `:min` → `:unsupported-primitive`, and `:fold` over `:missing` → `:loop-bound`. |
| **P2-04** | P2 | `world/address` ran before `bounded-node-walk`; malformed basis values (`##NaN`, `#{1 1.0}`, `##Inf`) escaped `lower-wgsl` via uncaught `ExceptionInfo` | Moved `bounded-node-walk` into `check-graph-envelope` before any `world/address` or normalization call; validated `(every? keyword? (:features basis))` and `valid-manifest-id?` in `validate-basis-and-pins` (and `wgpu/specialization-key`); wrapped `uast/specialization-key` inside `lower-wgsl` in a total `try/catch` returning `{:status :refused :reason :invalid-basis ...}`. | [test/yang/postgraphics/wgpu/uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc) (`malformed-peer-data-total-refusal-p2-04-test`): verifies `{:features #{##NaN}}`, `{:features #{1 1.0}}`, `{:manifest ##Inf}` (with matching approval), and depth-150 nested graphs all return `{:status :refused ...}` cleanly without throwing. |
| **P2-06** | P2 | Operator parity tests lacked execution of the emitted WGSL against `dao.postgraphics.uast/evaluate` | Added a pure, 4-runtime portable WGSL SSA tokenizer/parser/evaluator (`eval-wgsl-ssa-module` using `dao.host.text`, `dao.host.float`, `dao.host.integer`, zero regexes, zero vector-constant `case`) in [test/yang/postgraphics/wgpu/uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc) that executes the emitted WGSL entry-point SSA `let` statements and `return` expression and asserts numerical equality with `dao.postgraphics.uast/evaluate` across all 16 operator parity fixtures (`:i32`/`:u32` `:div`/`:mod`, signed `vec2<i32>` `:mod`, `:u32` `:neg`, `:f32` `:round` ties-to-even, `:f32` `:mod`, `:f32` `:rsqrt`, `:normalize` zero-guard & unit vector, `:i32`/`:u32` float-to-int cast clamping). | [test/yang/postgraphics/wgpu/uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc) (`ssa-dominance-and-cpu-semantic-parity-p2-06-test`): all 16 table-driven cases pass identically on both CLJ and CLJD/Dart. |

---

## 2. Updated Pinned Digest (`:advect-compute-v1` Full 8-Field ABI)

All other 6 pinned digests are unchanged; `:advect-compute-v1` reflects the enforced full 8-field 32-byte `compute.cljc` `Params` ABI (verified identical on both CLJ and ClojureDart):

| Fixture | Lowercase-Hex `specialization-key` Digest | Lowercase-Hex WGSL `content-hash` (SHA-256) |
|---|---|---|
| `:advect-compute-v1` (full 8-field 32-byte ABI) | `79e998ead05eac6db08f91fdc8db896fd8414a996883b2e74b1a25a2b15f8615` | `0eee83f8b821bba47d362d06487b9d850b7478efed497fab74a4a44832f262ed` |

---

## 3. Mandatory Verification Results

1. **`clj-kondo` Lint (all 6 authorized files):**
   ```bash
   clj -M:kondo --lint src/cljc/dao/postgraphics/uast.cljc src/cljc/yang/postgraphics/wgpu/uast.cljc src/cljc/yang/postgraphics/wgpu.cljc test/dao/postgraphics/uast_test.cljc test/yang/postgraphics/wgpu/uast_test.cljc test/yang/postgraphics/wgpu_test.cljc
   ```
   **Result:** `linting took 2061ms, errors: 0, warnings: 0`.

2. **Full CLJ Test Suite (9 namespaces):**
   ```bash
   clj -M:test -e :slow -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.wgpu-test -n yang.wgsl-test -n yang.postgraphics.wgpu.mesh-unlit-wgsl-test -n yang.postgraphics.wgpu.srgb-transfer-test -n dao.postgraphics.p1-shaders-test -n yang.postgraphics.dependency-test -n yang.postgraphics.stage-test
   ```
   **Result:** `Ran 119 tests containing 3194 assertions. 0 failures, 0 errors.`

3. **ClojureDart (CLJD) Compilation & Dart Test Suite:**
   ```bash
   PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" \
     clojure -M:clojuredart:cljd compile dao.postgraphics.uast-test yang.postgraphics.wgpu.uast-test yang.postgraphics.wgpu-test && \
   PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" \
     dart test test/cljd-out/dao/postgraphics/uast-test_test.dart test/cljd-out/yang/postgraphics/wgpu/uast-test_test.dart test/cljd-out/yang/postgraphics/wgpu-test_test.dart
   ```
   **Result:** `Compilation succeeded` and **`+81: All tests passed!`**

4. **Dependency & Layer Analysis (`clj ./bin/analyze-deps.clj`):**
   - `dao.postgraphics.uast (in:2, out:5)`
   - `yang.postgraphics.wgpu.uast (in:1, out:7)`
   - `yang.postgraphics.wgpu (in:3, out:11)`
   - `yang.wgsl (in:3, out:4)`
   - `✓ No tightly coupled clusters (SCCs size > 1)`

5. **Git Scope (`git status --short` & `git diff --stat`):**
   Restored `.flutter-plugins-dependencies`; only the 6 authorized implementation/test files (plus collab logs/reports) are modified/untracked, and nothing has been committed, merged, or pushed.
   ```text
    M src/cljc/dao/postgraphics/uast.cljc
    M src/cljc/yang/postgraphics/wgpu.cljc
    M test/dao/postgraphics/uast_test.cljc
    M test/yang/postgraphics/wgpu_test.cljc
   ?? src/cljc/yang/postgraphics/wgpu/uast.cljc
   ?? test/yang/postgraphics/wgpu/uast_test.cljc
   ?? collab/dao-postgraphics/1798631200000-graphics-engineer-wgsl-3-r3.gemini-4-neon-high.findings.md

    src/cljc/dao/postgraphics/uast.cljc   | 164 +++++++++++----
    src/cljc/yang/postgraphics/wgpu.cljc  | 364 +++++++++++++++++-----------------
    test/dao/postgraphics/uast_test.cljc  | 141 ++++++++++++-
    test/yang/postgraphics/wgpu_test.cljc | 197 +++++++++++++++---
    4 files changed, 615 insertions(+), 251 deletions(-)
   ```
