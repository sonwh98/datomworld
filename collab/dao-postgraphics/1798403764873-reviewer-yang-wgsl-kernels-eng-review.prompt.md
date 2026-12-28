Created-GMT: 2026-12-27 20:36:04 GMT
Created-Local: 2026-12-28 03:36:04 +07
Coding-Agent: qwen
Session-ID: 037fe63d-9765-4b5f-ac35-e474016b6f08

# Task: Engineering Review of yang.postgraphics.kernels.md and yang.wgsl.md

Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: qwen4-max | Assigned: 2026-12-28 03:36:04 +07 | Status: active | Rationale: Cross-family engineering review (Graphics + Compiler lens) per routing-status.md; independent from GPT Architect and Gemini Orchestrator

Perform a read-only adversarial engineering review (with Graphics/WGSL and Compiler/AST engineering depth) of the two proposed design documents:
- `docs/design/yang.postgraphics.kernels.md`
- `docs/design/yang.wgsl.md`

Read first:
- `docs/design/yang.postgraphics.kernels.md`
- `docs/design/yang.wgsl.md`
- `src/cljc/dao/postgraphics/uast.cljc`
- `src/cljc/yang/postgraphics/wgpu/shaders/source.cljc`
- `src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc`
- `src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc`
- `test/yang/postgraphics/wgpu/srgb_transfer_test.clj`
- `src/dev/subsystems.edn`
- `docs/design/dao.postgraphics.v11.md` (§2.1.2, §3.1, §3.2, §3.2.1, §6.1, §9)

Verify every technical claim in both design docs against the actual codebase and WGSL / Naga / WebGPU specifications. Specifically inspect:
1. **Actual `dao.postgraphics.uast` schema & semantics vs `yang.postgraphics.kernels.md`**:
   - Does `uast.cljc` actually match every claim in `yang.postgraphics.kernels.md` (types, `:fold`, `:read`, `:sample`, `:invoke`, `:constants`, `:fields`, `:textures`, `:round`, `:mod`, `:dpdx`/`:dpdy`/`:fwidth`, `:max-inline-depth`, `:loop-bound`, `:max-work`, `:specialization-key`, `evaluate` signature and return shape)?
   - Are there OTHER numeric or semantic parity mismatches between `uast.cljc`'s `evaluate` and WGSL beyond `:round` and `:mod` (e.g., `atan2`, `pow`, `clamp`, `smoothstep`, `mix`, `fract`, `floor`, `ceil`, division by zero, NaN/Inf, integer overflow/shift, vector/matrix constructor column-major ordering, swizzles, boolean/bit ops)?
   - Check WGSL legality of `compile-wgsl` lowering rules (e.g., `select(else_v, then_v, cond_v)` argument order & supported types in WGSL, `for` loop syntax, `u32(idx)` indexing, uniform vs storage buffer layout / alignment / padding rules, `array<t, n>` in uniform address space 16-byte stride constraint in WGSL!).
2. **Actual `yang.wgsl` grammar & pilot examples vs real `source.cljc`, `mesh_unlit.cljc`, `draw2d.cljc`, and WGSL spec**:
   - Check EVERY example in `yang.wgsl.md` for syntax/semantic bugs (e.g., `[:call :sample_image [[:. :f :uv]]]` extra vector? `[:. :f :color :rgb]` vs `[:. expr :field]` arity? `const UI_PREMULTIPLY = true;` vs `override`? `vec3f` vs `vec3<f32>`? `[:u32 1]` vs `1u`? `var<storage, read>` vs `var<storage, read_write>`? `[:array :Instance]` runtime-sized array only valid as last struct member? pointer/address-of, `break`/`continue`/`switch`/`while`, `bitcast`, `@align`/`@size`, `@interpolate`, `@invariant`, `@builtin(frag_depth)`, `textureDimensions`, `textureLoad`, `workgroupBarrier`, atomic types/ops needed by `draw2d`/`mesh`/`post`/`cascades`/`depth`/`media`?).
   - Check `chebyshev-fn` in `yang.wgsl.md` §4.1 against `chebyshev-wgsl` in `source.cljc` (Clenshaw recurrence indexing, `series` length, `vec3f(...)` constructor, float literal formatting).
   - Check circular dependency risk: `yang.wgsl` calling `yang.postgraphics.wgpu.shaders.source/content-hash` while `source.cljc` depends on `yang.wgsl`!
   - Check cross-runtime portability (CLJ / CLJS / CLJD / Jolt): float formatting (`1.0` in JS prints as `1`!), `pr-str` determinism across runtimes, syntax-quote `` ` `` in `chebyshev-fn` (namespace-qualified symbols in CLJ/CLJS/CLJD/Jolt!), SHA-256 implementation availability.
3. **Slice ordering, testability & hidden engineering risks**:
   - Check dependency ordering between `wgsl-1..4` and `kern-1..5`.
   - Check whether `yang.postgraphics.software` and `yang.postgraphics.wgpu.{draw2d,scene}` actually exist or have the hooks claimed by `kern-2`/`kern-3`/`kern-4`.

Do not edit any files. Treat all claims in the design docs as untrusted and cite exact `file:line` repository evidence for every finding. Produce the complete deliverable without waiting for a human.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: qwen
Session-ID: 037fe63d-9765-4b5f-ac35-e474016b6f08

Report actionable findings as:
`P0-P3 | file:line | evidence | concrete fix`
State "No actionable findings" when appropriate. Include a short summary of verified items and an overall engineering readiness verdict.
