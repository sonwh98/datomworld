Created-GMT: 2026-12-30 05:03:34 GMT
Created-Local: 2026-12-30 12:03:34 +07
Coding-Agent: agy
Session-ID: 1219d245-ad91-4768-b8d7-244548a8954a

# Task: wgsl-1 R2 — Fix All 15 Codex Review Findings (5 P1, 9 P2, 1 P3)

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-30 12:03:34 +07 | Status: active | Rationale: Resuming session 1219d245-ad91-4768-b8d7-244548a8954a to close all 15 Codex review findings cleanly

Resume session `1219d245-ad91-4768-b8d7-244548a8954a` in `/Users/sto/workspace/datomworld-wgsl-1` (branch `feat/wgsl-1-edn-emitter`, fast-forwarded onto `master@a68039cf3`).

Read the full Codex review report:
- `collab/dao-postgraphics/1798605942616-reviewer-wgsl-1-edn-emitter-r1b.gpt-6.3-astra.findings.md`

Authorized files (edit ONLY these files):
- `src/cljc/yang/wgsl.cljc`
- `test/yang/wgsl_test.cljc`
- `docs/design/yang.postgraphics.wgsl.md` (ONLY to add `dao.host.float` to the permitted Layer 0 `dao.host.{bytes,float,hash,text}` allowlist in §1.3, §9, and §10 `wgsl-1`)

Do NOT commit or push. Fix EVERY SINGLE ONE of the 15 findings cleanly:

### All 5 P1s (mandatory):
1. **P1-1 — Cross-runtime shortest-round-trip float formatting (`wgsl.cljc:152-158, 217-244`):**
   - Replace host-delegated `raw-double-str` with Layer 0 `dao.host.float/float-digits` (which ALREADY exists on all 4 runtimes: `src/cljc/dao/host/float.cljc` and `src/jolt/dao/host/float.jolt`!).
   - Use `dao.host.float/float64->bits` and `dao.host.float/bits->float64` (pure IEEE-754 binary64→binary32 rounding on the 64-bit sign/exp/mantissa fields, or `dao.host.float/fields`) to implement `f32-round` purely over `dao.host.float` — removing ALL `jolt.scheme` and `dart:typed_data` imports from `yang.wgsl.cljc`!
   - Verify `[:wgsl/module [:const :C 5e-324]]` emits identical WGSL and identical SHA-256 across CLJ, CLJS, CLJD, and Jolt! Add shared hard-coded expected-source + SHA-256 fixtures for subnormal minima (`5e-324`), adjacent representable values, exponent boundaries (`1e-4`, `9.999999e-5`, `1e7`, `9999999.0`), `-0.0`, and `[:f32 ...]`.
2. **P1-2 — WGSL template-list discovery ambiguity (`wgsl.cljc:2371-2409, 2487-2491`):**
   - Parenthesize comparison (`<`, `<=`, `>`, `>=`) and shift (`<<`, `>>`) expressions whenever they appear directly as arguments of `[:call ...]` (so `[:call :vec2 [:< :a :b] [:> :a :b]]` emits `vec2((a < b), (a > b))`, never `vec2(a < b, a > b)`!). Add regression tests.
3. **P1-3 — Runtime-sized struct construction in `:const` (`wgsl.cljc:1917-1940, 2182-2186`):**
   - Extract `check-expr` into a shared private validator and invoke it for BOTH typed and inferred `:const` initializers (including nested constructors), returning `:yang.wgsl/invalid-runtime-array` for `[:const :C [:call :S]]`. Add regression test.
4. **P1-4 — Deferred `:workgroupUniformLoad` (`wgsl.cljc:283-287, 1393-1411`):**
   - Add `:workgroupUniformLoad` to the deferred-target set (`:yang.wgsl/unknown-form`) and test every deferred synchronization primitive independently.
5. **P1-5 — Legal entry-point interfaces in comprehensive positive fixture (`wgsl_test.cljc:243-246, 275`):**
   - Move `@builtin(vertex_index)` and `@builtin(instance_index)` onto a valid `:vertex` entry point returning `@builtin(position) vec4<f32>`, and keep `@builtin(global_invocation_id)` on the `:compute` entry point. Also add a lightweight stage/builtin compatibility check in `yang.wgsl` (refusing vertex-only builtins `:vertex_index`/`:instance_index` on `:compute`/`:fragment`, and `:global_invocation_id` on `:vertex`/`:fragment` with `:yang.wgsl/invalid-attribute`).

### All 9 P2s + 1 P3 (mandatory):
6. **P2-1 — `:f32-lit` leading zeros (`wgsl.cljc:342-396, 2466-2467`):** Match W3C WGSL decimal floating-point productions exactly: reject `"01f"`, `"00f"`, `"-01f"` while preserving valid `"0f"`, `"0.0f"`, `"0.5"`, `"1e-6"`, etc. Add regressions.
7. **P2-2 — `[:expr ...]` statements (`wgsl.cljc:1504-1507, 2533-2534, 2577-2578`):** Restrict `[:expr expr]` strictly to `[:call ...]` expressions (refusing arbitrary non-call expressions like `[:expr 1.0]` with `:yang.wgsl/invalid-statement`, including inside `:for` init/step). Add regressions.
8. **P2-3 — `[:switch]` default & duplicate case validation (`wgsl.cljc:1570-1605, 2606-2624`):** Count actual `:default` selectors (not clause booleans), require **exactly one** `:default` selector across the entire switch (refusing missing default AND `[:default :default]`), and reject repeated identical literal case values. Add regressions.
9. **P2-4 — Statement flattening promoting body maps into `:fn` options (`wgsl.cljc:570-581, 640-648, 1768, 2671`):** Preserve parsed `:fn` options separately from normalized body statements (never re-parsing flattened body statements as an options map), so `[:fn :f [] nil nil {:stage :compute :workgroup-size [1 1 1]}]` and `[:fn :f [] nil [{}]]` are refused structurally rather than promoted into entry points. Add regressions.
10. **P2-5 — Resolve non-builtin named types against declared structs (`wgsl.cljc:1139-1166, 2077-2252`):** After reachable library splicing, require every non-builtin type keyword (in vars, params, returns, struct fields, `:let`/`:var`/`:var-decl` annotations, `:const` types, `:array` elements) to name a declared `:struct` in the module/spliced library (retaining forward references). Refuse `:Missing` and `:vec2h` with `:yang.wgsl/unknown-type` (or `:yang.wgsl/unknown-form` for deferred half-precision types). Add regressions.
11. **P2-6 — Memoize struct graph traversals (`wgsl.cljc:1874-1892, 2060-2074`):** Memoize host-shareability and location summaries per struct in an immutable per-emission map so diamond struct DAGs (`S0 <- S1 <- S2 ... <- S25`) run in linear O(V+E) time instead of exponential time. Add a 25-level diamond struct DAG test!
12. **P2-7 — Strict exact namespace allowlist (`wgsl.cljc:21-27`; `wgsl_test.cljc:728-749`; `yang.postgraphics.wgsl.md`):** Require ONLY `clojure.string`, `dao.host.bytes`, `dao.host.float`, `dao.host.hash`, `dao.host.text` identically on ALL 4 features (`:clj`, `:cljs`, `:cljd`, `:jolt`) with ZERO `jolt.scheme` and ZERO `dart:typed_data` imports! Update the allowlist test AND the 3 lines in `docs/design/yang.postgraphics.wgsl.md` to match `dao.host.{bytes,float,hash,text}`.
13. **P2-8 — Deferred attribute diagnostic code (`wgsl.cljc:1091-1095, 1110-1115`; `wgsl_test.cljc:578-588`):** Return `:yang.wgsl/unknown-form` (per §2.5) for deferred `@align`, `@size`, `@interpolate`, `@invariant`, and `@builtin(frag_depth)` before ordinary invalid-attribute checks; update tests to assert `:yang.wgsl/unknown-form`.
14. **P2-9 — Complete module golden bytes + hard-coded SHA-256 (`wgsl_test.cljc`):** Add complete, type-correct golden modules (vertex+fragment `mesh-unlit`, compute shader, and edge-float module including `5e-324`) with exact hard-coded WGSL strings and hard-coded 64-hex SHA-256 digests asserted identically across all 4 runtimes!
15. **P3-1 — Malformed library decl name (`wgsl.cljc:1003-1011, 2773-2775`):** Validate `dname` with `valid-ident-kw?` before calling `name`, returning `:yang.wgsl/invalid-identifier` (never `:yang.wgsl/internal-error` / `ClassCastException`) for `{:library {:x [:const 42 1.0]}}`. Add regression.

Run FOREGROUND ONLY:
1. `clj -M:test -n yang.wgsl-test`
2. `clj -M:kondo --lint src/cljc/yang/wgsl.cljc test/yang/wgsl_test.cljc`
3. `clj ./bin/analyze-deps.clj`
4. `git diff --stat && git status -s`

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: 1219d245-ad91-4768-b8d7-244548a8954a

Report the resolution of all 15 findings (#1–#15) and exact test/lint/`analyze-deps` results.
