I've registered `yang.wgsl` in `src/dev/subsystems.edn`, implemented the pure `.cljc` compiler in `src/cljc/yang/wgsl.cljc`, and written the test suite in `test/yang/wgsl_test.cljc`. Waiting for `clj -M:test` and `clj -M:kondo` to finish.
Tests (`11 tests, 871 assertions, 0 failures, 0 errors`) and `clj-kondo` (`0 errors, 0 warnings`) passed after the final refinement; waiting for `clj ./bin/analyze-deps.clj` to finish.
Completed-GMT: 2026-12-29 22:41:26 GMT
Completed-Local: 2026-12-30 05:41:26 +07
Coding-Agent: agy
Session-ID: 1219d245-ad91-4768-b8d7-244548a8954a

Implemented slice **`wgsl-1`** — the pure `.cljc` EDN-to-WGSL compiler (`yang.wgsl`) per [`docs/design/yang.postgraphics.wgsl.md`](file:///Users/sto/workspace/datomworld-wgsl-1/docs/design/yang.postgraphics.wgsl.md).

### Changed Files (Authorized Set Only)
- [`src/dev/subsystems.edn`](file:///Users/sto/workspace/datomworld-wgsl-1/src/dev/subsystems.edn): Registered `{:name "yang.wgsl" :prefixes ["yang.wgsl"] :layer 3}`.
- [`src/cljc/yang/wgsl.cljc`](file:///Users/sto/workspace/datomworld-wgsl-1/src/cljc/yang/wgsl.cljc): Implemented `content-hash` and total `emit` (`[module-edn]` / `[module-edn opts]`) across all four passes:
  1. Context-sensitive Hiccup flattening strictly in module declaration lists and statement blocks (rejecting nested seqs / `nil` in expression, argument, parameter, and struct field positions).
  2. Reachable helper splicing from `:library` in deterministic topological order (Kahn's algorithm with lexicographic `name` tie-breaking, local variable shadowing awareness, module precedence, and `:yang.wgsl/cyclic-library` refusal).
  3. Closed v1 structural validation: W3C WGSL ASCII `ident_pattern_token` & keyword/reserved-word checks, finite/bounded `:i32`/`:u32`/`:f32`/`:f32-lit` validation, explicit refusal of `[:wgsl/raw ...]` and deferred v2+ constructs/attributes/builtins, duplicate name/binding/`@location` (including combined entry-point struct+param interfaces), runtime-sized `[:array T]` placement, cyclic structs, and refusal of `:bool` / `[:vec :bool n]` in host-shareable uniform/storage buffers and `@location` interfaces.
  4. Host-independent canonical formatting (`#?(:jolt ... :cljd ... :clj ... :cljs ...)` ordered everywhere): shortest round-trip AbstractFloat with pinned `< 1e-4` / `>= 1e7` scientific threshold, `-0.0` preservation, binary32 rounding + `f` suffix for `[:f32 n]`, canonical parameterized types (`vec3<f32>`, `mat4x4<f32>`), 4-space indentation, and WGSL-safe tree-preserving minimal parenthesization (preserving right-nested float trees `a + (b + c)` / `a * (b * c)` while keeping left-nested Clenshaw lines flat).
- [`test/yang/wgsl_test.cljc`](file:///Users/sto/workspace/datomworld-wgsl-1/test/yang/wgsl_test.cljc): Comprehensive test suite covering golden `chebyshev-fn` and `mesh-unlit-module` fixtures, all v1 decl/type/stmt/expr forms, tree-preserving parenthesization, WGSL bitwise/shift parens, edge floats & int boundaries, Hiccup flattening & randomized map determinism, reachable helper pruning & shadowing, full negative refusal matrix, and a `#?(:clj ...)` namespace allowlist & portability hygiene audit across all four reader features (`:clj`, `:cljs`, `:cljd`, `:jolt`).

### Subtle Design Notes
- **Compound divide-assign keyword (`/=`)**: Literal `:/=` is rejected by Clojure's `LispReader` (`Invalid token: :/=`) because `/` separates namespace and name for non-bare-slash tokens. `yang.wgsl` supports both programmatic `(keyword "/=")` (matching the spec table) and readable `:div=` without writing unreadable tokens in `.cljc` source.
- **`INT_MIN` (`[:i32 -2147483648]`)**: Emits `i32(-2147483648)` rather than `-2147483648i`, because W3C WGSL parses `-2147483648i` as unary `-` over an out-of-range `2147483648i` literal, whereas `i32(-2147483648)` converts an `AbstractInt` cleanly in Naga and Tint.
- **WGSL strict non-mixing precedence**: Bitwise (`&`, `|`, `^`), shift (`<<`, `>>`), comparison, and logical (`&&`, `||`) operators parenthesize mixed/shift operands strictly per W3C WGSL §8.19 so emitted WGSL never triggers Naga/Tint precedence parse errors.
- **Self-contained ASCII validation**: Identifier and `:f32-lit` validation use `dao.host.text` code-unit scanning rather than host regex dialects, avoiding JVM/JS/Dart/Chez regex edge-case drift and trailing-newline `$` pitfalls.

### Verification Results
- `clj -M:test -n yang.wgsl-test` → **Ran 11 tests containing 871 assertions. 0 failures, 0 errors.**
- `clj -M:kondo --lint src/cljc/yang/wgsl.cljc test/yang/wgsl_test.cljc` → **linting took 1415ms, errors: 0, warnings: 0.**
- `clj ./bin/analyze-deps.clj` → Exited 0; zero SCCs size > 1; zero cycles involving `yang.wgsl`; `dep-graph.dot` confirms `yang.wgsl` has only 3 outgoing leaf edges (`dao.host.bytes`, `dao.host.hash`, `dao.host.text`, `Ca=0 Ce=3`). (The 2 pre-existing self-loop reports are unrelated to `yang.wgsl`: `dao.nao.wgpu` and `dao.stream.pipe`.)
- `git diff --stat && git status -s` → Only `src/dev/subsystems.edn` (modified, `+5`), `src/cljc/yang/wgsl.cljc` (untracked), and `test/yang/wgsl_test.cljc` (untracked) changed; nothing committed or pushed.

Ready for independent Codex review and 4-runtime (CLJ / CLJS / CLJD / Jolt) + Naga/WebGPU verification.
