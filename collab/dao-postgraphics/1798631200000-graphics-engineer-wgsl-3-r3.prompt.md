# `wgsl-3` R3 Final Remediation — Close Remaining 8 Codex R2 Items

Codex `gpt-6.3-astra` R2 review confirmed **43/43 emitted modules PASS both Naga 31.0.1 and Chrome WebGPU**, and confirmed **P0-01, P0-02, P1-01..P1-05, P2-05, and P3-01 are RESOLVED**.
Read the concise R2 report:
`/Users/sto/workspace/datomworld-wgsl-3/collab/dao-postgraphics/1798630600000-reviewer-wgsl-3-r2.gpt-6.3-astra.findings.md`

**Do NOT commit, merge, or push.** Write your R3 summary to:
`/Users/sto/workspace/datomworld-wgsl-3/collab/dao-postgraphics/1798631200000-graphics-engineer-wgsl-3-r3.gemini-4-neon-high.findings.md`

---

## Surgical Fixes Required (Close All 8 Remaining Items)

1. **R2-P0 + P1-06 (`src/cljc/dao/postgraphics/uast.cljc:816-868`):**
   - `vector-lane-ranges` confused a 2-element parameter `:range [lo hi]` with a 2-component vector literal `[v0 v1]`.
   - Separate literal lane extraction (`[v0 v1 ...]` → `[[v0 v0] [v1 v1] ...]`) from parameter/constant range propagation (for a vector input of length `n` with `:range [lo hi]`, EVERY lane independently ranges over `[lo hi]`, i.e. `(vec (repeat n [lo hi]))`!).
   - Add regression tests in `test/dao/postgraphics/uast_test.cljc` AND `test/yang/postgraphics/wgpu/uast_test.cljc` reproducing BOTH Codex R2 counterexamples:
     - `[:vec :i32 2]` with `:range [0 1]` indexing a length-1 field via component 0 → MUST be refused!
     - `[:vec :i32 2]` divisor with `:range [-2 2]` → MUST be refused!

2. **R2-P1 (`src/cljc/yang/postgraphics/wgpu/uast.cljc:2367-2383`):**
   - Enforce WebGPU baseline 1D workgroup upper bound `1 <= X <= 256` (strictly within Naga's 65535 and `i32` max) and refuse `[65536 1 1]` and `[4294967296 1 1]` with `:invalid-workgroup-size`.
   - Add regression tests for `[65536 1 1]` and `[4294967296 1 1]`.

3. **P1-07 (`src/cljc/yang/postgraphics/wgpu/uast.cljc:1746-1793`):**
   - Restrict non-`:linear` `:input-realizations` (`:encoded-srgb-unorm`, `:hardware-srgb`) to color semantic domains only (e.g., `#{:color :srgb :albedo :emissive :diffuse :specular :paint :tint :rgba :rgb}` — rejecting non-color domains such as `:normal`, `:position`, `:direction`, `:uv`, `:geometry`, `:test`, etc. with `:invalid-input-realization`).
   - Add regression test reproducing Codex's `{:material/normal :encoded-srgb-unorm}` on the velvet fixture → MUST refuse!

4. **P2-01 (`src/cljc/yang/postgraphics/wgpu/uast.cljc:1161-1234`):**
   - Do NOT accept an unverified `:parent` address without a matching verified `:source-derivation` record. If `:parent` is provided without `:source-derivation`, refuse with `:unverified-parent-provenance`.
   - Add regression test reproducing `{:parent (world/address {})}` → MUST refuse!

5. **P2-02 (`src/cljc/yang/postgraphics/wgpu/uast.cljc:2180-2333`):**
   - Enforce the complete 8-field 32-byte `compute.cljc` `Params` schema (`dt: f32, drag: f32, wind: f32, count: u32, boundary_mode: u32, wind_mode: u32, bound_lo: f32, bound_hi: f32`) in `plan-advect-compute-v1` (refusing incomplete or wrong-typed param sets with `:interface`!).
   - Update the pinned `:advect-compute-v1` fixture in `uast_test.cljc` to use the full 8-field 32-byte `Params` ABI (and keep partial compute shaders on `:packed-uniform-v1`), and add a negative test verifying that a partial 3-param shader is refused under `:advect-compute-v1`.

6. **P2-03 (`src/cljc/yang/postgraphics/wgpu.cljc:109-174`):**
   - Pass node/op context into `map-admission-reason` so:
     - Wrong-arity calls to known primitives (e.g. 1-arg `:mix`, 1-arg `:min`) return `:unsupported-primitive` (not `:operand-types`).
     - `:fold` over a missing field returns `:loop-bound` (not `:field-bounds`).
   - Add exact assertions in `test/yang/postgraphics/wgpu_test.cljc` for 1-arg `:mix`, 1-arg `:min`, and `:fold` over missing field.

7. **P2-04 (`src/cljc/yang/postgraphics/wgpu/uast.cljc:2386-2497`):**
   - Run `bounded-node-walk` BEFORE `world/address` on the initial graph (so deeply nested/malformed graphs never trigger unbounded recursion in `world/address`).
   - Validate `:features` (every element must be a keyword — rejecting `##NaN`, `#{1 1.0}`, etc.) and `:manifest` / all basis values via a safe total check (catching/pre-checking nonfinite numbers and duplicate set elements) so malformed basis maps like `{:features #{##NaN}}`, `{:features #{1 1.0}}`, `{:manifest ##Inf}` always return `{:status :refused ...}` instead of throwing uncaught `ExceptionInfo`!
   - Add regression tests for all three basis counterexamples!

8. **P2-06 (`test/yang/postgraphics/wgpu/uast_test.cljc:1445-1475`):**
   - Add a pure portable WGSL SSA expression evaluator in `uast_test.cljc` that parses and executes the emitted WGSL `let vN: T = ...;` statements for the table-driven operator parity fixtures (float `:mod`, `:round`, `:rsqrt`, signed/unsigned `:div` & `:mod`, `:i32`/`:u32` cast clamping, `:normalize` zero-guard) and asserts numerical equality between the evaluated WGSL output and `dao.postgraphics.uast/evaluate`!

---

## Mandatory Verification Before Finishing
1. `clj -M:kondo --lint src/cljc/dao/postgraphics/uast.cljc src/cljc/yang/postgraphics/wgpu/uast.cljc src/cljc/yang/postgraphics/wgpu.cljc test/dao/postgraphics/uast_test.cljc test/yang/postgraphics/wgpu/uast_test.cljc test/yang/postgraphics/wgpu_test.cljc` (0 errors, 0 warnings).
2. `clj -M:test -e :slow -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.wgpu-test -n yang.wgsl-test -n yang.postgraphics.wgpu.mesh-unlit-wgsl-test -n yang.postgraphics.wgpu.srgb-transfer-test -n dao.postgraphics.p1-shaders-test -n yang.postgraphics.dependency-test -n yang.postgraphics.stage-test` (0 failures, 0 errors).
3. `PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile dao.postgraphics.uast-test yang.postgraphics.wgpu.uast-test yang.postgraphics.wgpu-test && dart test test/cljd-out/dao/postgraphics/uast-test_test.dart test/cljd-out/yang/postgraphics/wgpu/uast-test_test.dart test/cljd-out/yang/postgraphics/wgpu-test_test.dart` (0 failures, 0 errors).
4. Restore `.flutter-plugins-dependencies` if touched by `cljd compile`, and verify `git status --short`.
