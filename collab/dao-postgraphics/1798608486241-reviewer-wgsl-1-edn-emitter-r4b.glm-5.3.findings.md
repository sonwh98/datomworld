Completed-GMT: 2026-12-30 05:32:30 GMT
Completed-Local: 2026-12-30 12:32:30 +07
Coding-Agent: glm
Session-ID: 5bc934e4-ce26-4173-9b15-5a908d180b37

# `wgsl-1` — R4b final sign-off

Read-only review of the uncommitted `feat/wgsl-1-edn-emitter` tree (untracked `src/cljc/yang/wgsl.cljc`, `test/yang/wgsl_test.cljc` plus subsystem/design-doc registration edits) against `master@a68039cf3`. Both files read end-to-end; every `:expr` validation path traced manually.

## Disposition

| R3 finding | Status | Verification evidence |
|---|---|---|
| **R3-P2-1** — Valid user-defined helpers shadowing builtins rejected | **Closed** | Keyword `@must_use` refusal moved out of `validate-stmt` into `check-stmt-cross` (`src/cljc/yang/wgsl.cljc:2128-2145`) gated on `(not (contains? fn-names target))`, where `fn-names` is collected from the **post-splice** decls (`src/cljc/yang/wgsl.cljc:2369-2371`; splicing precedes cross validation at `src/cljc/yang/wgsl.cljc:3168-3181`), so both module- and `:library`-supplied `[:fn :abs [] nil]` shadow. `collect-expr-refs` now collects any non-local keyword `:call` target (`src/cljc/yang/wgsl.cljc:826-836`), which is what makes the `:library`-supplied helper reachable and spliced. Traced both probes to `:ok` with the expected bytes (`fn abs() {\n}\n` + `    abs();\n`), matching the positive regressions at `test/yang/wgsl_test.cljc:729-740`. Meanwhile the three refusal surfaces are intact and all yield `:yang.wgsl/invalid-statement`: non-shadowable type-vector constructors unconditionally (`src/cljc/yang/wgsl.cljc:1631-1634`), declared struct constructors checked **before** the shadowing allowance and not gated on `fn-names` (`src/cljc/yang/wgsl.cljc:2134-2137` — safe, since a name cannot be both struct and fn per the duplicate-name check at 2361-2363), and unshadowed keyword builtins/constructors (`src/cljc/yang/wgsl.cljc:2139-2143` via `must-use-predeclared-target?` at 575-585) — regressions at `test/yang/wgsl_test.cljc:900-911`. |
| **R3-P2-2** — Inferred matrix constructors bypass statement refusal | **Closed** | New `v1-inferred-constructors` (`src/cljc/yang/wgsl.cljc:565-572`) covers `:vec2`-`:vec4`, all nine `:mat2x2`..`:mat4x4` dims, and `:array`, folded into `must-use-predeclared-target?` (line 581). `[:expr [:call :mat2x2 1.0 2.0 3.0 4.0]]` now hits the cross refusal; `:for` init/step recurse through `check-stmt-cross` (`src/cljc/yang/wgsl.cljc:2178-2191`) so both positions are covered. Negative regressions at `test/yang/wgsl_test.cljc:912-921` (mat2x2/mat3x4/array standalone, mat2x2 in `:for` init, array in `:for` step). The shadowing carve-out (a user `[:fn :mat2x2 ...]`, a legal WGSL identifier) matches the finding's own spec ("unless shadowed by a module- or library-defined `:fn`") and WGSL module-scope shadowing. |

## Regression / new-defect audit of the R4 edit

- **Statement-position coverage is total:** every `:expr` site (fn bodies, `:for` init/step, `:if`/`else`, `:while`, `:switch` clause bodies) passes through both `validate-stmt` (shape + type-vector refusal) and `check-stmt-cross` (keyword refusal), and cross validation only runs after local validation is clean, so the `(nth stmt 1)` accesses are shape-guarded. Value positions (`:let`/`:var`/`:set!`/`:return`/`:for` cond) correctly apply no must-use check — the result is consumed.
- **No behavior drift in untouched passes:** the R4 edit is confined to the must-use table, `validate-stmt` `:expr`, `check-stmt-cross` + `fn-names` threading, and `collect-expr-refs`; the hard-coded golden byte/SHA-256 pins in the suite (which cover formatting, floats, splicing order, determinism) are green per the orchestrator's four-runtime run, confirming no output drift. The `collect-expr-refs` loosening can now splice library entries whose names match predeclared builtins — required for the fix, semantically consistent with WGSL shadowing, and inert for the shipped libraries (no builtin-named keys).
- **Deferred-v2 surfaces unchanged:** `:bitcast`, barriers, atomics, `:vec2h` etc. are still refused name-independently at local validation (`src/cljc/yang/wgsl.cljc:1498-1505`) before the cross check, preserving `:yang.wgsl/unknown-form`.
- **Portability hygiene:** the R4 tests use only portable forms; `#?(:cljd nil :clj ...)` preserved on the namespace allowlist test (Jolt 11/11 incl. it, CLJS/CLJD 10/10 excluding it — consistent with R3's counts +40 assertions), and the test's `dao.host.float` allowlist matches the ns declaration and the corrected design-doc invariant.

**No actionable findings.**

Two non-blocking observations, neither introduced by R4: (1) plain keyword call targets that are neither builtins nor declared fns/structs (e.g. `[:call :vec ...]` or any unresolved helper) remain admitted statically and are only caught by the declared external Naga/WebGPU gate; (2) `.flutter-plugins-dependencies` is incidental Flutter 3.47.8→3.52.0 generated-file churn from the Dart lane — recommend excluding it from the round's commit.

## Verdict

**APPROVED** — both remaining R3 P2 items are closed with correct refusal/allowance polarity and both positive and negative regression coverage; all four runtime gates plus kondo are green per the orchestrator's verification (CLJ 11/1,251, CLJS 10/1,237, CLJD 10/10, Jolt 1,251/1,251, lint 0/0). External Naga (native) and Chrome WebGPU validation — the declared wgsl-1 acceptance gate (3) — remains **unverified** (unchanged since R3), and should be exercised before the emitted bytes are trusted against a real GPU backend.
