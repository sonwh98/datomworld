# Engineering Findings Report — `wgsl-8`: Polyglot `yang.postgraphics.yin-to-uast` Lowering & Source-Admission Provenance

**Worktree:** `/Users/sto/workspace/datomworld-wgsl-8` (branch `feat/wgsl-8-yin-to-uast`, base `master@ae95e4e39`)  
**Status:** Complete — all 4 mandatory verification gates passed with 0 errors and 0 warnings; changes left uncommitted per instructions.

---

## 1. Authorized Files Created

1. **`src/cljc/yang/postgraphics/yin_to_uast.cljc`** (Layer 3, pure 4-runtime portable `.cljc`)
   - Pure, total lowering pass from canonical Yin Universal AST (produced by any pinned Yang frontend such as `yang.clojure` or `yang.python.antlr.*`) into a Layer 1 `:dao.postgraphics.model/definition`.
   - Local static admission via `dao.postgraphics.uast/admit` under locally owned policy ceilings.
   - Stage-1 `:source-admission` provenance construction (`dao.postgraphics.uast/source-admission-record`) validated via `dao.postgraphics.uast/derivation-record?`, chaining cleanly into `yang.postgraphics.wgpu.uast/compile-wgsl`'s Stage-2 `:target-lowering` record.
   - Content-addressed provenance storage, original Yin Universal AST retrieval, and independent unitarity replay after cache eviction (supporting both a pure immutable `provenance-store` map and any `dao.jing` byte-store handle such as `dao.jing.mem/create-content-mem`).

2. **`test/yang/postgraphics/yin_to_uast_test.cljc`** (4-runtime portable `.cljc` test suite)
   - Comprehensive verification of all three `wgsl-8` acceptance gates plus Layer/Negative-Contract audit across JVM and ClojureDart (with live `yang.clojure` and live `yang.python.antlr.*` compilation on both runtimes).

No other source or test files were modified.

---

## 2. Architecture & Design Highlights

### 2.1 Pure Cross-Frontend Normalization (`lower-yin-ast`)
- **Frontend-agnostic Yin uAST consumption:** `yang.postgraphics.yin-to-uast` does not import `yang.clojure`, `yang.python.*`, `yang.wgsl`, `yang.postgraphics.wgpu.*`, or `dao.nao.wgpu.*`. Its entire require set is strictly Layer 0/1: `clojure.string`, `dao.host.{float,integer,number}`, `dao.jing`, `dao.jing.cbor`, `dao.postgraphics.{uast,world}`.
- **Unified sequence & binding normalization:**
  - `flatten-discard-seq` flattens both right-nested Clojure `do` sequences (`((fn [_] rest) first)`) and left-nested Python `u/seq-nodes` sequences (`((fn [%_] last) ((fn [%_] mid) first))`) into one canonical left-to-right statement vector.
  - Pure Clojure `let` bindings (immediate-lambda applications) and Python local cell assignments (`cell/new` + `cell/set!` + `py/local-get` + `py/call-ec` return continuations, including `if`/`else` returns, early returns, and branch-local assignments) normalize via pure SSA substitution into the **exact same** restricted `dao.postgraphics.uast` expression tree.
  - Substitution is strictly budgeted (`charge-substituted-node!`) against local `:max-nodes` ceilings so exponential `let`-DAG expansion terminates with `:node-limit-exceeded` instead of overflowing memory.
- **Full restricted UAST coverage:**
  - Literals (`:f32`, `:i32`, `:u32`, `:bool`) with host-portable float unboxing (`cbor/float64?`, `dao.host.number/float-value`, `{:py/float x}`), sibling scalar type coercion, and explicit scalar casts (`f32`/`i32`/`u32`).
  - Variables resolving local lexical bindings, `:param-map`, and unambiguous `snake_case`/`kebab-case` interface descriptors (`:inputs`, `:constants`, `:fields`, `:textures`, and top-level helper `:functions`).
  - Primitives: arithmetic (`+`, `-`, unary `-`, `*`, `/`, `//`, `mod`), comparisons (`<`, `<=`, `>`, `>=`, `=`, `==`, `not=`, `!=`), boolean ops (`not`, `and`, `or`, including Python `fold-bool` short-circuit patterns), math/shader builtins (`mix`, `clamp`, `min`, `max`, `abs`, `floor`, `ceil`, `round`, `fract`, `sqrt`, `rsqrt`, `sin`, `cos`, `exp`, `exp2`, `log`, `log2`, `pow`, `dot`, `cross`, `length`, `normalize`, `step`, `mat-vec`, `mat-mat`, `dpdx`, `dpdy`, `fwidth`), and deterministic shader sugar (`tan` -> `sin/cos`, `smoothstep`, `select` -> `:if`).
  - Vector construction (`vec2`/`vec3`/`vec4` -> `:combine`), component access (`.x`/`.y`/`.z`/`.w`/`.r`/`.g`/`.b`/`.a`, `(:x v)`, `(nth v 0)`, `v.x`, `v[0]` -> `:component`), field indexing (`read` / `field[i]` -> `:read`), texture sampling (`sample` with optional explicit `:lod` -> `:sample`), acyclic helper calls (`defn`/`def` -> `:invoke`), and bounded folds (`fold` with non-escaping inline 3-arg combiner -> `:fold`).

### 2.2 Static Refusals & Bounded Hardening (Gate 2)
- **Fail-fast bounded pre-walk (`bounded-check`)** runs on both `spec` and `yin-ast` *before* any `dao.jing/segment-key`, `world/address`, or lowering traversal:
  - Rejects depth overflow (`:depth-exceeded`), node-count overflow (`:node-limit-exceeded`), sorted collections (`:sorted-collection`), nonfinite numbers (`:nonfinite-number`), and unknown/raw-WGSL keys in `spec` (`:invalid-spec`).
  - Caller `:policy` overrides can tighten limits below local ceilings, never raise them above `dao.postgraphics.uast/policy-limits`.
- **Static construct refusals** all return `{:status :refused :reason <kw> :diagnostics [{:reason <kw> :node-path [...] :message ...}]}` with non-empty `:node-path`:
  - `:unsupported-closure` — escaping `:lambda`, Python `lambda` / nested `def`, first-class function values, indirect calls, variadic/default/kwonly params.
  - `:unsupported-recursion` — direct self-calls and mutual recursion cycles across helpers and entry functions (DFS cycle detection with exact call-site `:node-path`).
  - `:unsupported-unbounded-loop` — self-applying loop combinators (Clojure `loop`/`recur` via `dsg__loop*`, Python `while`/`for` via `%w*`), `py/for-each`, `py/iterable`, `while`/`for`/`loop`/`recur`.
  - `:unsupported-effect` — `print`, `set!`, `dao.stream/put!`, non-function `yin/def`, `py/global-set` inside functions, `try`/`raise`/`with`/`import`/`yield`, unknown host calls.
  - `:unsupported-allocation` — literal and dynamic maps, vectors, sets, tuples, lists, `assoc`, `conj`, `py/list`, `py/dict-from`, `py/make-class`, comprehensions.

### 2.3 Two-Stage Provenance & Unitarity Replay (Gate 3, Design §5.2)
- **Why `dao.jing/segment-key` for `source-ast-address`:** `dao.postgraphics.world/normalize` rejects Clojure symbols (`symbol?`), whereas canonical Yin Universal ASTs contain variable/parameter symbols. `dao.jing/segment-key` encodes canonical CBOR bytes via `dao.jing.cbor` and produces a canonical BLAKE3 address (`:segment/blake3-<64-hex>`) that satisfies `world/content-address?` and round-trips losslessly through `dao.jing/materialize!` and `dao.jing/get`.
- **Address identity across Stage-1 & Stage-2:** Every leaf in `uast/source-admission-record` and `uast/target-lowering-record` is a keyword, string, map, or exact integer `1`, so `(jing/segment-key rec)` equals `(world/address rec)`. Thus `wgpu-uast/compile-wgsl`'s `:dao.postgraphics.derivation/parent` address resolves directly in a DaoJing content store.
- **Unitarity replay (`store-provenance`, `retrieve-source-ast`, `replay-from-derivation`):** Given *only* a Stage-2 `:target-lowering` record (or its `:segment/blake3-...` address) after all compiler/admitted caches are discarded, `retrieve-source-ast` traverses `target-derivation -> :parent -> source-derivation -> :source-ast -> original yin-ast` (hash-verifying every step), and `replay-from-derivation` independently re-lowers, locally re-admits, and verifies that the re-derived restricted graph address matches `:dao.postgraphics.derivation/restricted`.

---

## 3. Pinned Cross-Frontend & Cross-Runtime Digests Verified

| Shader Fixture | Frontends Verified Live | Normalized UAST Graph | `specialization-key` Digest (lowercase hex) | WGSL SHA-256 `content-hash` |
|---|---|---|---|---|
| `:hash/heat-ramp` (`:linear`) | `yang.clojure` (expr & `defn`), `yang.python.antlr` (4 styles) | Identical | `89c14593df40893d48f43a14c47eb47792456e073b8ef6081960a02a9f9af2a9` | `33537d36b9d90804a9053d75ce7fbccb727be6a542223a6cbb257d4f256e4830` |
| `:hash/heat-ramp` (`:srgb-unorm`) | `yang.clojure`, `yang.python.antlr` (4 styles) | Identical | `db2eaf2ee445a6dc9b47327f23aea1ddc84c154cee207c3849a1f44bd8d3a2b2` | `893ce56959bc5bb186ba649228e4500b09b62e88450fc0ca41900915e4f255ce` |
| `:material/velvet` (`:linear`) | `yang.clojure` (`defn` + `fold`), `yang.python.antlr` (`def` + `fold`) | Identical | `e3e7f40cb2a2c08d94662c672fcaadf3f16efc75061d33101591e94cedd56870` | `1e9fb628c4e72e65b9e77e6b55ac61c9f62cfc56234e7913a2ff89f1a8b18b17` |

All three pinned digest pairs match the existing `test/yang/postgraphics/wgpu/uast_test.cljc` cross-runtime golden table byte-for-byte.

---

## 4. Verification Results

All mandatory verification checks were executed and passed:

1. **`clj-kondo` Lint:**
   ```
   clj -M:kondo --lint src/cljc/yang/postgraphics/yin_to_uast.cljc test/yang/postgraphics/yin_to_uast_test.cljc
   ```
   Result: **0 errors, 0 warnings** (`linting took 912ms`).

2. **JVM Test Suite:**
   ```
   clj -M:test -e :slow -n yang.postgraphics.yin-to-uast-test -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.dependency-test
   ```
   Result: **Ran 90 tests containing 1851 assertions. 0 failures, 0 errors.**

3. **ClojureDart Compilation & Dart Test Execution:**
   ```
   PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:$PATH" clojure -M:clojuredart:cljd compile yang.postgraphics.yin-to-uast-test && dart test test/cljd-out/yang/postgraphics/yin-to-uast-test_test.dart
   ```
   Result: **`Compilation succeeded - Easy peasy!`** and **`+10: All tests passed!`** (with live Clojure and live Python ANTLR parsing/lowering in Dart; `.flutter-plugins-dependencies` restored afterward).

4. **Dependency & Layer Audit:**
   ```
   clj ./bin/analyze-deps.clj
   ```
   Result: **`✓ No tightly coupled clusters (SCCs size > 1)`**; `yang.postgraphics.yin-to-uast (in:0, out:7)` sits cleanly in Layer 3 with zero upward dependencies from `dao.*` into `yang.*` and zero `dao.nao.wgpu.*` / `yang.wgsl` / `yang.postgraphics.wgpu.*` imports.
   *(Note: pre-existing `dao.postgraphics.canvas` has a legacy require on `yang.postgraphics.software`, untouched and outside `wgsl-8` scope; `dao.postgraphics.{uast,world,raster,profile,math}` have zero `yang.*` imports, and zero `dao.postgraphics.*` files import `yin-to-uast`, `wgpu`, or `wgsl`.)*

5. **Worktree Hygiene (`git status --short`):**
   - `?? src/cljc/yang/postgraphics/yin_to_uast.cljc`
   - `?? test/yang/postgraphics/yin_to_uast_test.cljc`
   - `?? collab/dao-postgraphics/1798661000000-graphics-engineer-wgsl-8-yin-to-uast.gemini-4-neon-high.findings.md` (plus pre-existing prompt & stdout log)
   - No commits, merges, or pushes performed.
