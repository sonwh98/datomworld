Created-GMT: 2026-12-30 05:24:11 GMT
Created-Local: 2026-12-30 12:24:11 +07
Coding-Agent: agy
Session-ID: 1219d245-ad91-4768-b8d7-244548a8954a

# Task: wgsl-1 R4 — Close Final 2 P2 Items from Codex R3

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-30 12:24:11 +07 | Status: active | Rationale: Closing final 2 P2 items from Codex R3 in session 1219d245-ad91-4768-b8d7-244548a8954a

Resume session `1219d245-ad91-4768-b8d7-244548a8954a` in `/Users/sto/workspace/datomworld-wgsl-1`.

Codex R3 closed **zero P1s** and left only 2 tiny P2 items inside P2-3 (`collab/dao-postgraphics/1798608100024-reviewer-wgsl-1-edn-emitter-r3.gpt-6.3-astra.findings.md`):

1. **R3-P2-1 — User-defined helpers shadowing builtins (`wgsl.cljc:536–575, 1617–1623, 3151–3157`):**
   - Move name-dependent `@must_use` builtin refusal (and inferred-constructor keyword refusal if shadowed by a user `:fn`) into cross-declaration validation AFTER `:library` splicing, checking `(not (contains? fn-names target))`!
   - So `[:wgsl/module [:fn :run [] nil [:expr [:call :abs]]] [:fn :abs [] nil]]` (and `:abs` supplied via `:library`) succeeds with `:status :ok`, while unshadowed predeclared `:abs` / constructors are still refused with `:yang.wgsl/invalid-statement`!
   - Note: type-vector constructors `[:vec2 :f32]` / `[:array :f32 5]` cannot be shadowed and remain refused unconditionally, and declared struct constructors (`contains? struct-names target`) remain refused in statement position.
   - Add positive regression tests for both module-defined and `:library`-supplied `[:fn :abs [] nil]` called via `[:expr [:call :abs]]`.

2. **R3-P2-2 — Inferred matrix & array constructors in `[:expr ...]` (`wgsl.cljc:449–461, 565–575, 1498–1509`):**
   - Add all WGSL inferred matrix and array constructor names (`:mat2x2`, `:mat2x3`, `:mat2x4`, `:mat3x2`, `:mat3x3`, `:mat3x4`, `:mat4x2`, `:mat4x3`, `:mat4x4`, `:array`) to the must-use constructor set refused in `[:expr ...]` (both standalone and in `:for` init/step, when not shadowed by a user `:fn`).
   - Add regression tests for `[:expr [:call :mat2x2 1.0 2.0 3.0 4.0]]`, `[:expr [:call :array 1.0 2.0]]`, and inside `:for`!

Edit ONLY `src/cljc/yang/wgsl.cljc` and `test/yang/wgsl_test.cljc` (keeping `#?(:cljd nil :clj ...)` on `namespace-allowlist-and-portability-test`). Do NOT commit or push.

Run FOREGROUND ONLY:
1. `clj -M:test -n yang.wgsl-test`
2. `clj -M:kondo --lint src/cljc/yang/wgsl.cljc test/yang/wgsl_test.cljc`

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: 1219d245-ad91-4768-b8d7-244548a8954a

Report both fixes and exact test/lint counts.
