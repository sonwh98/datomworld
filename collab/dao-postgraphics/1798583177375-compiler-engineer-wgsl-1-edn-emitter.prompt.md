Created-GMT: 2026-12-29 22:26:17 GMT
Created-Local: 2026-12-30 05:26:17 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Implement wgsl-1 — Pure .cljc EDN-to-WGSL Compiler (src/cljc/yang/wgsl.cljc)

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-30 05:26:17 +07 | Status: active | Rationale: Complex pure .cljc compiler slice per routing-status.md; independent Codex GPT reviewer will perform cross-family review

Implement slice **`wgsl-1`** in `/Users/sto/workspace/datomworld-wgsl-1` (branch `feat/wgsl-1-edn-emitter` from `master@f251224f8`).

Read first:
- `docs/design/yang.postgraphics.wgsl.md` (§1.3, §1.4, §2.1–2.5, §3, §4.1–4.2, §9, §10 `wgsl-1`)
- `src/dev/subsystems.edn`
- `src/cljc/yang/postgraphics/wgpu/shaders/source.cljc` (reference for `content-hash`, `chebyshev-wgsl`, `srgb-functions`, formatting expectations)
- `src/cljc/dao/postgraphics/uast.cljc` (reference for 4-runtime `#?(:jolt ... :cljd ... :clj ... :cljs ...)` reader conditional ordering and `f32-round`!)

Authorized files (edit/create ONLY these three files):
- `src/dev/subsystems.edn`
- `src/cljc/yang/wgsl.cljc`
- `test/yang/wgsl_test.cljc`

Do NOT modify any other files, and do NOT commit or push.

Acceptance criteria (every item is required for `wgsl-1`):
1. **Subsystem registration:** Register `{:name "yang.wgsl" :prefixes ["yang.wgsl"] :layer 3}` in `src/dev/subsystems.edn`.
2. **Strict acyclic leaf dependencies:** `src/cljc/yang/wgsl.cljc` MUST require **ONLY** `clojure.string` and Layer 0 `dao.host.bytes`, `dao.host.hash`, `dao.host.text` (plus host-only `#?(:jolt [jolt.scheme :as scheme])` / `#?(:cljd (:import ["dart:typed_data" ByteData]))` if needed for `f32-round`). Zero dependencies on `yang.postgraphics.*`, `dao.postgraphics.*`, `dao.gui.*`, or `dao.nao.*`.
3. **Public API (`yang.wgsl`):**
   - `(content-hash wgsl)` — lowercase 64-hex SHA-256 of exact emitted UTF-8 bytes via `dao.host.{bytes,hash,text}`.
   - `(emit module-edn)` / `(emit module-edn opts)` (supporting `{:library {kw decl-edn}}`) returning:
     - On success: `{:status :ok :wgsl "..." :content-hash "..." :bindings [...] :entry-points [...] :diagnostics []}`
     - On refusal: `{:status :error :wgsl nil :content-hash nil :bindings [] :entry-points [] :diagnostics [{:code :yang.wgsl/... :path [...] :message "..."} ...]}` (never throwing uncaught host exceptions on malformed EDN input!).
4. **Closed v1 grammar (§2.1–2.5):**
   - Module & decls: `[:wgsl/module & decls]`, `[:const name expr]` / `[:const name type expr]`, `[:struct name fields]`, `[:var opts name type]`, `[:fn name params ret & body]` and `[:fn name params ret opts & body]` (checking `(>= (count form) 5)` before `nth`, empty body allowed for `:void`/`nil`, `ret` supports `[type attr-map]` like `[:vec4f {:location 0}]`).
   - Closed v1 builtins: `#{:position :vertex_index :instance_index :global_invocation_id}`; closed v1 fn opts: `{:stage :vertex|:fragment|:compute, :workgroup-size [x y z]}`.
   - Types: `:f32`, `:i32`, `:u32`, `:bool`, `:void`/`nil`, `:vec2f..4f`, `:vec2u..4u`, `:vec2i..4i`, `[:vec2/:vec3/:vec4 :f32/:i32/:u32/:bool]` (and `[:vec :bool n]`), `:mat2x2f`/`:mat3x3f`/`:mat4x4f` (`[:matNxN :f32]`), `[:array T N]` / `[:array T]`, `[:texture-2d :f32]`, `:texture-depth-2d`, `:sampler`, `[:texture-storage-2d format access]`, and user struct names.
   - Statements: `[:let ...]`, `[:var ...]`, `[:var-decl :t type]`, `[:set! ...]`, `[:+=]`/`[:-=]`/`[:*=]`/`[:/=]`, `[:++]`/`[:--]`, `[:expr expr]`, `[:if ...]`, `[:for ...]`, `[:while ...]`, `[:switch ...]`, `[:break]`, `[:continue]`, `[:return]`/`[:return expr]`, `[:discard]`.
   - Expressions: booleans, `[:i32 n]`, `[:u32 n]`, `[:f32 n]`, `[:f32-lit "..."]`, bare AbstractFloat numbers, `:id`, arithmetic `:+ :- :* :/ :%`, bitwise/shift `:bit-and :bit-or :bit-xor :bit-not :shl :shr`, unary `:neg :! :&`, comparisons/logical `:== :!= :< :<= :> :>= :&& :||`, strict binary `[:. expr :field]`, `[:nth expr idx]`, `[:call target arg ...]` (where `target` is a keyword, component-less `:vec2/:vec3/:vec4`, or type vector like `[:vec3 :f32]` / `[:array :f32 5]`).
   - Explicitly refuse raw escape strings `[:wgsl/raw ...]` and deferred v2+ constructs (atomics, workgroup memory/barriers, `bitcast`, `@align`/`@size`/`@interpolate`/`@invariant`, `@builtin(frag_depth)`) with `:yang.wgsl/unknown-form` / `:yang.wgsl/invalid-attribute`.
5. **Four compiler passes (§3):**
   - Context-sensitive Hiccup flattening (ONLY in module decl list and statement blocks; expression-position nested seqs or `nil` are rejected structurally!).
   - Reachable helper splicing (`:library` map): walk static call/type references from module decls, splice only transitively referenced helpers once each in deterministic topological order (tie-broken by lexicographic `name`), refusing cycles with `:yang.wgsl/cyclic-library`.
   - Structural validation: closed tags/arities, WGSL ASCII identifiers rejecting reserved words & injection chars, finite literals & `:i32`/`:u32` bounds & `:f32-lit` regex, no duplicate top-level names / `[group binding]` / `@location(N)` in an interface, runtime-sized `[:array T]` only as final member of storage struct or directly on `var<storage, ...>`, `:bool` / `[:vec :bool n]` refused in host-shareable uniform/storage structs/vars.
   - Host-independent canonical formatting: shortest round-trip AbstractFloat (forcing `.0` when no fraction/exponent, lowercase `e`, no `+`/leading-zero padding, scientific notation strictly when `0 < |x| < 1e-4` or `|x| >= 1e7`, positional otherwise — matching `1e-6`, `0.0031308`, `12.92`, `1.0`, `0.0`, `-0.0`), binary32 rounding + `f` suffix for `[:f32 n]`, canonical parameterized types (`vec3<f32>`, `mat4x4<f32>`), 4-space indentation, `fn name(p: T) -> R {\n` spacing, tree-preserving minimal parenthesization (preserving right-nested equal-precedence float trees `a + (b + c)` / `a * (b * c)` while keeping left-nested `a + b - c` flat so Clenshaw lines match `srgb_transfer_test.clj`!).
   - Four-runtime portability: ALWAYS order `#?(:jolt ... :cljd ... :clj ... :cljs ...)`!
6. **Tests (`test/yang/wgsl_test.cljc`):**
   - Golden fixtures covering all v1 grammar forms (including `chebyshev-fn` and `mesh-unlit-module` from §4, `[:var-decl]`, `[:vec :bool n]`, component-less `:vec2/:vec3/:vec4`, right-nested float trees `a + (b + c)` / `a * (b * c)`), randomized map construction determinism, and edge floats (`1.0`, `0.0`, `1e-6`, `0.0031308`, `12.92`, `-0.0`, `:f32-lit`).
   - Negative refusal fixtures: malformed identifiers, WGSL reserved words, unknown/deferred tags, `[:wgsl/raw ...]`, expression-position nested seqs/nil, boolean vectors in host-shareable buffer structs, duplicate `[group binding]` / `@location` / top-level names, invalid runtime-sized array placement, helper cycles, non-finite / out-of-range literals.
   - Reachable helper pruning tests (unreferenced helpers omitted; transitive helpers emitted once in deterministic topological order).
   - Explicit `#?(:clj ...)` namespace allowlist test inspecting `src/cljc/yang/wgsl.cljc`'s `ns` form to assert it imports ONLY `clojure.string`, `dao.host.bytes`, `dao.host.hash`, `dao.host.text` (and optional host-only `jolt.scheme` / `dart:typed_data`).
7. **Verification (FOREGROUND ONLY!):**
   - `clj -M:test -n yang.wgsl-test`
   - `clj -M:kondo --lint src/cljc/yang/wgsl.cljc test/yang/wgsl_test.cljc`
   - `clj ./bin/analyze-deps.clj` (verify zero cycles and clean Layer 3 placement!)
   - `git diff --stat && git status -s`

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: <leave pending if unknown; orchestrator captures conversation_id>

Report changed files, exact test/lint/`analyze-deps` commands and assertion counts, any subtle design notes, and confirm readiness for independent Codex review and 4-runtime verification.
