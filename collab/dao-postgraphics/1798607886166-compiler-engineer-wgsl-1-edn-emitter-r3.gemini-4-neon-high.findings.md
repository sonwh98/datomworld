Completed-GMT: 2026-12-30 05:20:59 GMT
Completed-Local: 2026-12-30 12:20:59 +07
Coding-Agent: agy
Session-ID: 1219d245-ad91-4768-b8d7-244548a8954a

Closed all 4 remaining Codex R2 findings (1 P1, 3 P2) in [`src/cljc/yang/wgsl.cljc`](file:///Users/sto/workspace/datomworld-wgsl-1/src/cljc/yang/wgsl.cljc) and [`test/yang/wgsl_test.cljc`](file:///Users/sto/workspace/datomworld-wgsl-1/test/yang/wgsl_test.cljc), keeping `#?(:cljd nil :clj ...)` on `namespace-allowlist-and-portability-test`. Nothing was committed or pushed.

### Resolution of All 4 R2 Findings

1. **R2-P1 — `:f32-lit` exponent saturation:** Replaced the fixed `10000` exponent cap in `parse-bounded-exp` / `valid-f32-lit-str?` with `(+ mantissa-digits 1024)`, trimmed leading/trailing zeros from mantissa digits (`first-nz..last-nz`), and passed `(+ exp-val (- int-digits last-nz 1))` to `dao.host.float/decimal->float` (short-circuiting all-zero mantissas to exact `0.0`). Added portable regression tests verifying `(str "0." (apply str (repeat 10000 "0")) "1e10400f")` is refused with `:yang.wgsl/invalid-literal` and `(str "1" (apply str (repeat 10040 "0")) "e-10040f")` succeeds with `:status :ok`.
2. **R2-P2-1 — Empty return-attribute map bypasses stage validation:** Added `decompose-return` to split every non-void return descriptor once into `[ret-type ret-attrs]` in `validate-module-cross`, always running `struct-interface-memo` and stage-builtin checks on `ret-type` whenever it names a declared struct (whether written `:S` or `[:S {}]`), and rejecting non-empty outer attributes on struct return (and struct parameter) descriptors with `:yang.wgsl/invalid-attribute`. Added regression tests for both `[:S {}]` on a fragment entry point with `@builtin(position)` and `[:S {:location 1}]`.
3. **R2-P2-2 — Duplicate builtins & compute `@location` interfaces:** Extended `struct-interface-memo` to track `:dup-builtins` alongside `:builtins` / `:locs` / `:dup-locs`, threaded `seen-bis` alongside `seen-locs` across direct entry-point parameters and struct summaries (refusing duplicate builtins with `:yang.wgsl/duplicate-builtin`), and rejected any nonempty `@location` input/output interface on `:compute` entry points with `:yang.wgsl/invalid-attribute`. Added regression tests for duplicate direct/struct compute builtins and direct/struct compute `@location` inputs.
4. **R2-P2-3 — Constructors & `@must_use` builtins in `[:expr ...]` statements:** Added `wgsl-must-use-builtins` (W3C WGSL §17) and `must-use-call-target?` in `validate-stmt`, plus declared-struct constructor refusal in `check-stmt-cross`, rejecting type-vector constructors, component-less `:vec2`/`:vec3`/`:vec4`, scalar/vec/mat constructors, declared struct constructors, and known `@must_use` WGSL builtins in `[:expr ...]` (both standalone and in `:for` init/step) with `:yang.wgsl/invalid-statement` while preserving legal void calls such as `textureStore` and user-defined helpers. Added regression tests for `[:expr [:call :vec2 1.0 2.0]]`, `[:expr [:call [:vec2 :f32] 1.0 2.0]]`, `[:expr [:call :abs 1.0]]`, `[:expr [:call :S 1.0]]`, and `[:for nil nil [:expr [:call :abs 1.0]]]`.

### Verification Results
- `clj -M:test -n yang.wgsl-test` → **Ran 11 tests containing 1211 assertions. 0 failures, 0 errors.**
- `clj -M:kondo --lint src/cljc/yang/wgsl.cljc test/yang/wgsl_test.cljc` → **linting took 1523ms, errors: 0, warnings: 0.**

Ready for final Codex sign-off and 4-runtime + Naga/WebGPU verification.

