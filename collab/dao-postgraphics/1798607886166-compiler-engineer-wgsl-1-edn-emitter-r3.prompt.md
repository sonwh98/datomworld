Created-GMT: 2026-12-30 05:18:06 GMT
Created-Local: 2026-12-30 12:18:06 +07
Coding-Agent: agy
Session-ID: 1219d245-ad91-4768-b8d7-244548a8954a

# Task: wgsl-1 R3 — Close Final 4 Codex R2 Findings (1 P1, 3 P2)

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-30 12:18:06 +07 | Status: active | Rationale: Closing final 4 Codex R2 findings in session 1219d245-ad91-4768-b8d7-244548a8954a

Resume session `1219d245-ad91-4768-b8d7-244548a8954a` in `/Users/sto/workspace/datomworld-wgsl-1`.

Codex R2 closed **15/15** original findings (and independently confirmed 20,000/20,000 binary32 rounding matches!). Only 4 localized findings remain in `collab/dao-postgraphics/1798607680181-reviewer-wgsl-1-edn-emitter-r2.gpt-6.3-astra.findings.md`. Fix all 4 cleanly in `src/cljc/yang/wgsl.cljc` and `test/yang/wgsl_test.cljc` ONLY (do NOT commit or push; keep `namespace-allowlist-and-portability-test` guarded with `#?(:cljd nil :clj ...)` so CLJD passes!):

1. **R2-P1 — `:f32-lit` exponent saturation (`W:316-327, 356-386`):**
   - Preserve the effective decimal exponent relative to the first/last nonzero mantissa digit (e.g. strip leading/trailing zeros from the mantissa digits and compute effective exponent via `(+ parsed-exp (- int-digits first-nonzero-idx))` with a saturation cap derived from `(+ (count digits) 1024)` or exact big-int via `dao.host.float`!).
   - Verify BOTH counterexamples:
     - `(str "0." (apply str (repeat 10000 "0")) "1e10400f")` (= `1e399`, overflows f32/f64) → **refused** `:yang.wgsl/invalid-literal`.
     - `(str "1" (apply str (repeat 10040 "0")) "e-10040f")` (= `1.0`) → **accepted** `:status :ok`.
   - Add portable regression tests for both!

2. **R2-P2-1 — Empty return-attribute map bypasses stage validation (`W:1874-1881, 2430-2449`):**
   - Decompose every return descriptor into `[ret-type ret-attrs]` once and ALWAYS validate named struct interfaces on `ret-type` (whether `ret` is `:S` or `[:S {}]`). Reject non-empty outer attributes on struct return descriptors as invalid.
   - Add regression for `[:fn :f [] [:S {}] {:stage :fragment} [:return [:call :S]]]` where `:S` has `{:builtin :position}` → refused `:yang.wgsl/invalid-attribute`.

3. **R2-P2-2 — Duplicate builtins & compute `@location` interfaces (`W:2181-2219, 2364-2416`):**
   - Track `seen-builtins` alongside `seen-locs` across direct entry-point params and struct interface summaries (preserving duplicate builtin flags inside struct summaries!), rejecting duplicate builtins with `:yang.wgsl/duplicate-builtin` (or `:yang.wgsl/invalid-attribute`).
   - Reject any nonempty `@location` interface on `:compute` entry points (direct params, struct params, or return) with `:yang.wgsl/invalid-attribute`.
   - Add regressions for both!

4. **R2-P2-3 — Constructors & must-use builtins in `[:expr ...]` statements (`W:1552-1560, 2781-2782`):**
   - Reject type-vector constructors (`[:vec2 :f32]`, `[:array :f32 5]`, etc.), component-less `:vec2/:vec3/:vec4`, scalar/vector/matrix type constructors (`:f32`, `:i32`, `:u32`, `:bool`, `:vec2f..4f`, `:mat2x2f..4x4f`, etc.), declared struct constructors (`:Vertex`, `:S`, etc.), and known `@must_use` WGSL builtins (`:abs`, `:select`, `:clamp`, `:mix`, `:dot`, `:min`, `:max`, `:sin`, `:cos`, `:tan`, `:sqrt`, `:pow`, `:exp`, `:log`, `:floor`, `:ceil`, `:round`, `:fract`, `:normalize`, `:length`, `:distance`, `:cross`, `:step`, `:smoothstep`, `:fma`, `:textureSample`, `:textureSampleLevel`, `:textureLoad`, `:textureDimensions`, `:arrayLength`, `:dpdx`, `:dpdy`, `:fwidth`, etc.) in `[:expr ...]` statement position (including `:for` init/step), returning `:yang.wgsl/invalid-statement`.
   - Preserve legal void calls such as `[:expr [:call :textureStore ...]]` and user-defined void helper functions.
   - Add regressions for `[:expr [:call :vec2 1.0 2.0]]`, `[:expr [:call :abs 1.0]]`, and `[:expr [:call :S]]`!

Run FOREGROUND ONLY:
1. `clj -M:test -n yang.wgsl-test`
2. `clj -M:kondo --lint src/cljc/yang/wgsl.cljc test/yang/wgsl_test.cljc`

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: 1219d245-ad91-4768-b8d7-244548a8954a

Report the exact resolution of all 4 findings and test/lint counts.
