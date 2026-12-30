Completed-GMT: 2026-12-30 05:26:11 GMT
Completed-Local: 2026-12-30 12:26:11 +07
Coding-Agent: agy
Session-ID: 1219d245-ad91-4768-b8d7-244548a8954a

Closed both final P2 findings from Codex R3 in [`src/cljc/yang/wgsl.cljc`](file:///Users/sto/workspace/datomworld-wgsl-1/src/cljc/yang/wgsl.cljc) and [`test/yang/wgsl_test.cljc`](file:///Users/sto/workspace/datomworld-wgsl-1/test/yang/wgsl_test.cljc) (preserving `#?(:cljd nil :clj ...)` on `namespace-allowlist-and-portability-test`; nothing committed or pushed).

### Fixes
1. **R3-P2-1 — User-defined helpers shadowing builtins:** Kept unconditional refusal of non-shadowable type-vector constructors (e.g. `[:vec2 :f32]`, `[:array :f32 5]`) in `validate-stmt`, and moved keyword `@must_use` builtin / inferred-constructor refusal (`must-use-predeclared-target?`) into `validate-module-cross` / `check-stmt-cross` after `:library` splicing, checking `(not (contains? fn-names target))` while continuing to refuse declared struct constructors (`contains? structs target`). Also allowed `collect-expr-refs` to collect any non-local `:call` target keyword so `:library`-supplied shadowing helpers are discovered and spliced cleanly. Added positive regression tests for both module-defined and `:library`-supplied `[:fn :abs [] nil]` invoked via `[:expr [:call :abs]]`.
2. **R3-P2-2 — Inferred matrix & array constructors in `[:expr ...]`:** Added `v1-inferred-constructors` (`#{:vec2 :vec3 :vec4 :mat2x2 :mat2x3 :mat2x4 :mat3x2 :mat3x3 :mat3x4 :mat4x2 :mat4x3 :mat4x4 :array}`) to `must-use-predeclared-target?`, refusing unshadowed inferred matrix and array constructors in standalone `:expr` and `:for` init/step positions with `:yang.wgsl/invalid-statement`. Added regression tests for `[:expr [:call :mat2x2 1.0 2.0 3.0 4.0]]`, `[:expr [:call :mat3x4]]`, `[:expr [:call :array 1.0 2.0]]`, and inside `:for` init/step.

### Verification Results
- `clj -M:test -n yang.wgsl-test` → **Ran 11 tests containing 1251 assertions. 0 failures, 0 errors.**
- `clj -M:kondo --lint src/cljc/yang/wgsl.cljc test/yang/wgsl_test.cljc` → **linting took 1321ms, errors: 0, warnings: 0.**

Ready for final Codex sign-off.

