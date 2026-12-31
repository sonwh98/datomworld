# Engineering Task — `wgsl-8`: Polyglot `yang.postgraphics.yin-to-uast` Lowering & Source-Admission Provenance

You are acting as a **senior compilers & graphics engineer** implementing the **final slice (`wgsl-8`)** of `docs/design/yang.postgraphics.wgsl.md` in worktree `/Users/sto/workspace/datomworld-wgsl-8` (branch `feat/wgsl-8-yin-to-uast`, base `master@ae95e4e39`).

**Do NOT commit, merge, or push.** Leave all changes uncommitted in `/Users/sto/workspace/datomworld-wgsl-8` and write your findings report to:
`/Users/sto/workspace/datomworld-wgsl-8/collab/dao-postgraphics/1798661000000-graphics-engineer-wgsl-8-yin-to-uast.gemini-4-neon-high.findings.md`

---

## Authoritative Specification & Required Reading
Read these files thoroughly before writing code:
1. `/Users/sto/workspace/datomworld-wgsl-8/docs/design/yang.postgraphics.wgsl.md` — specifically **§5.2 (Unitarity & Two-Stage Addressed Derivation Provenance)**, **§7.4 (Polyglot Authoring — `yang.postgraphics.yin-to-uast`)**, **§9 (Negative Contract)**, and **§10 (`wgsl-8` deliverable & falsifiable acceptance gate)**.
2. `/Users/sto/workspace/datomworld-wgsl-8/src/cljc/dao/postgraphics/uast.cljc` — inspect `admit`, `specialization-key`, `source-admission-record`, `target-lowering-record`, `derivation-record?`, and all restricted UAST node types (`:literal`, `:param`, `:constant`, `:call`, `:combine`, `:component`, `:if`, `:invoke`, `:fold`, `:read`, `:sample`).
3. `/Users/sto/workspace/datomworld-wgsl-8/src/cljc/yang/clojure.cljc` — inspect how `yang.clojure/compile` produces canonical Yin Universal AST (`:type :literal`, `:variable`, `:application`, `:lambda`, `:if`, `:let` / immediate-lambda, etc.).
4. `/Users/sto/workspace/datomworld-wgsl-8/src/cljc/yang/python/antlr/lower.cljc`, `parser.cljc`, `uast.cljc`, and `contract.cljc` — inspect how `yang.python.antlr.*` parses Python source and lowers it to canonical Yin Universal AST! (Check how Python `def`, `return`, `if`/`else`, local assignments, arithmetic `+`/`-`/`*`/`/`, `mix(...)`/`clamp(...)`/`vec3(...)`, etc. appear in Yin Universal AST.)
5. `/Users/sto/workspace/datomworld-wgsl-8/src/cljc/yang/postgraphics/wgpu/uast.cljc` — inspect `compile-wgsl` and how it consumes `:source-derivation` + `:parent` to chain Stage-1 (`:source-admission`) → Stage-2 (`:target-lowering`) derivation records!
6. `/Users/sto/workspace/datomworld-wgsl-8/src/cljc/dao/jing.cljc` (or `dao.jing.mem`) — inspect content-addressed storage for persisting and retrieving the original Yin Universal AST by `:dao.postgraphics.derivation/source-ast` after cache eviction and independent replay!
7. `/Users/sto/workspace/datomworld-wgsl-8/src/dev/subsystems.edn` and `/Users/sto/workspace/datomworld-wgsl-8/test/yang/postgraphics/dependency_test.clj` — verify layer boundaries (`yang.postgraphics.yin-to-uast` is Layer 3; zero upward deps from `dao.*` into `yang.*`; zero `dao.nao.wgpu.*` deps in `yin-to-uast.cljc`!).

---

## Authorized Files (Strict Scope)
You may ONLY create or modify:
1. **NEW:** `src/cljc/yang/postgraphics/yin_to_uast.cljc` — pure, 4-runtime portable `.cljc` stream/AST pass lowering a restricted, typed subset of canonical Yin Universal AST into `:dao.postgraphics.model/definition`, running local `dao.postgraphics.uast/admit`, attaching an immutable Stage-1 `:source-admission` provenance record (`uast/source-admission-record`), and providing content-addressed store/replay helpers so the original Universal AST is retrievable after cache eviction!
2. **NEW:** `test/yang/postgraphics/yin_to_uast_test.cljc` — comprehensive 4-runtime portable `.cljc` test suite (CLJ, CLJS, CLJD, Jolt) proving all three `wgsl-8` acceptance gates!

**Do NOT modify:** `dao/postgraphics/*`, `dao/nao/wgpu/*`, `yang/wgsl.cljc`, `yang/clojure.cljc`, `yang/python/antlr/*`, `yang/postgraphics/wgpu/*`, or `yang/postgraphics/software.cljc`.

---

## Core Requirements (Design §5.2, §7.4, §9 & §10 `wgsl-8`)

### 1. Pure Yin Universal AST → `:dao.postgraphics.model/definition` Lowering (`yang.postgraphics.yin-to-uast`)
Design a clean, pure, total API in `yang.postgraphics.yin-to-uast`:
- **`lower-yin-ast`** (and **`admit-yin-ast`**):
  - Accepts:
    - `yin-ast`: canonical Yin Universal AST produced by any pinned Yang frontend (`yang.clojure`, `yang.python.antlr.*`, or future frontends like Scheme).
    - `spec`: typed shader interface / header specification (pure EDN, strictly validated with bounded traversal — rejecting sorted maps, nonfinite numbers, unknown keys, raw WGSL):
      ```clojure
      {:id         :hash/heat-ramp              ; definition ID
       :stage      :fragment                    ; :fragment | :vertex | :compute
       :frontend   {:id :yang.clojure :revision "yang.clojure-v1"} ; pinned frontend id + revision
       :inputs     [{:name :sim/heat :type :f32 :uniform false :units :normalized :domain :simulation :range [0.0 1.0]}]
       :constants  [{:name :heat/cold :type [:vec :f32 3] :value [0.05 0.25 0.85]} ...] ; optional
       :fields     [...]                        ; optional
       :textures   [...]                        ; optional
       :outputs    [{:name :out/color :type [:vec :f32 3]}]
       :param-map  {'heat :sim/heat ...}        ; optional mapping from source variable symbols/names to qualified UAST param/constant names
       :policy     ...}                         ; optional local policy override (limits stay locally owned!)
      ```
  - **Supported restricted Yin uAST subset** (normalized deterministically so equivalent Clojure & Python programs produce the **EXACT SAME** normalized `dao.postgraphics.uast` graph!):
    - Literals (`:literal` — finite numbers, booleans; coercing numeric literals cleanly to expected `:f32`/`:i32`/`:u32` context)
    - Variables (`:variable` — resolving local `let`/binding env, declared `:inputs`, `:constants`, or declared helper functions)
    - Local bindings (Clojure immediate-lambda `((fn [x] body) init)` / `:let` AND Python sequential `assign` / `def` / `return` blocks lowered by `yang.python.antlr.lower`! Inline/substitute pure non-recursive local bindings cleanly so equivalent Clojure `let` and Python `x = ...; return ...` normalize to the **exact same** restricted `dao.postgraphics.uast` expression tree!)
    - Arithmetic, comparison & shader primitives (`+`/`:add`, `-`/`:sub` & unary `:neg`, `*`/`:mul`, `/`/`:div`, `mod`/`:mod`, `<`/`:less`, `<=`/`:less-equal`, `>`/`:greater`, `>=`/`:greater-equal`, `=`/`==`/`:equal`, `mix`, `clamp`, `min`, `max`, `abs`, `floor`, `ceil`, `round`, `fract`, `sqrt`, `rsqrt`, `sin`, `cos`, `tan`, `exp`, `log`, `pow`, `dot`, `cross`, `length`, `normalize`, `step`, `smoothstep`, `select`, `vec2`/`vec3`/`vec4` → `:combine`, `.x`/`.y`/`.z`/`.w` / `nth` / indexing → `:component`)
    - Conditionals (`:if` → `{:type :if :test ... :then ... :else ...}`)
    - Acyclic pure helper calls (`:invoke` to declared non-recursive helpers)
    - Bounded folds if expressed via a restricted `fold` primitive
  - **Static Refusal with Exact Node-Path Diagnostics (`:status :refused`):**
    - MUST statically refuse unsupported constructs with `{:status :refused :reason <kw> :diagnostics [{:reason ... :node-path [...] ...}]}` (NEVER silently dropping or throwing uncaught exceptions!):
      - Closures / first-class functions escaping (`:lambda` in value position, capturing closures) → `:unsupported-closure`
      - Recursion (direct or mutual self-call in helper functions) → `:unsupported-recursion`
      - Unbounded loops (`while`, `loop`/`recur`, unbounded `for` / `dao.stream` iteration) → `:unsupported-unbounded-loop`
      - Host effects / IO / mutation (`set!`, `print`, `dao.stream/put!`, `yin/def` mutation, unknown host calls) → `:unsupported-effect`
      - Heap allocation (lists, maps, sets, dynamic objects, `assoc`, `conj`, `vector` of non-numeric/unsupported arity) → `:unsupported-allocation`
      - Oversized/deeply nested ASTs → `:depth-exceeded` / `:node-limit-exceeded` (bounded walk BEFORE `world/address`!)

### 2. Local Admission, Two-Stage Provenance & Unitarity / Replay After Cache Eviction (§5.2 & §10)
- `admit-yin-ast` MUST:
  1. Lower `yin-ast` → `:dao.postgraphics.model/definition`.
  2. Run **local** `dao.postgraphics.uast/admit` under local policy limits (never trusting pre-admitted graphs).
  3. Compute canonical content address of the original `yin-ast` (`source-ast-addr = (world/address yin-ast)` or `jing/segment-key` — verify `dao.postgraphics.world/address` works cleanly on Yin uAST maps, normalizing safely).
  4. Construct and validate the Stage-1 provenance record via `dao.postgraphics.uast/source-admission-record`:
     ```clojure
     {:dao.postgraphics.derivation/version    1
      :dao.postgraphics.derivation/kind       :source-admission
      :dao.postgraphics.derivation/source-ast <source-ast-addr>
      :dao.postgraphics.derivation/frontend   {:id <frontend-id> :revision <rev>}
      :dao.postgraphics.derivation/restricted <restricted-graph-addr>
      :dao.postgraphics.derivation/policy     <policy-digest>}
     ```
     Verified via `uast/derivation-record?`!
  5. Return `{:status :ok :definition ... :admitted ... :source-derivation ... :source-derivation-address ... :source-ast ... :source-ast-address ... :diagnostics []}`.
- **Content-Addressed Provenance Store & Replay (`store-provenance`, `retrieve-source-ast`, `replay-from-derivation`):**
  - Provide pure store/retrieve/replay helpers over a content-addressed map/store (or `dao.jing.mem` store):
    - Stores `source-ast` under `source-ast-addr`, `source-derivation` under `source-derivation-addr`, and `target-derivation` (from `wgpu-uast/compile-wgsl`) under `target-derivation-addr`.
    - Proves **unitarity**: given ONLY a Stage-2 `target-derivation` (after clearing/evicting all compiler caches!), `retrieve-source-ast` walks `target-derivation → :parent → source-derivation → :source-ast → original yin-ast`, and `replay-from-derivation` re-lowers and re-admits the retrieved original `yin-ast` independently to produce the **exact same** normalized `uast` graph, `specialization-key`, and byte-identical WGSL!

### 3. Polyglot Equivalence Gate (Two Pinned Frontends: `yang.clojure` + `yang.python.antlr.*`)
- In `test/yang/postgraphics/yin_to_uast_test.cljc`:
  1. **Gate 1 (Equivalent `:hash/heat-ramp` authored in TWO distinct pinned frontends):**
     - Author `:hash/heat-ramp` in **Clojure** (compiled live via `yang.clojure/compile`) AND in **Python** (compiled live via `yang.python.antlr.*` on CLJ/CLJS/CLJD, and verified via pinned canonical Python Yin uAST on Jolt if ANTLR Java/JS/Dart runtime is absent on Jolt — verify whether `yang.python.antlr.parser` works on CLJ, CLJS, CLJD, and Jolt!).
     - Lower BOTH through `yang.postgraphics.yin-to-uast/admit-yin-ast` → `yang.postgraphics.wgpu.uast/compile-wgsl` (with the Stage-1 `:source-derivation` attached!).
     - Assert:
       - Distinct `:source-ast` addresses (Clojure Yin uAST ≠ Python Yin uAST) and distinct `:frontend` tags (`:yang.clojure` vs `:yang.python.antlr`).
       - **IDENTICAL** normalized `dao.postgraphics.uast` graph (`= (:graph clj-admitted) (:graph py-admitted)`) and **IDENTICAL** restricted graph address!
       - **IDENTICAL** `specialization-key` lowercase-hex digest!
       - **BYTE-IDENTICAL** emitted WGSL and **IDENTICAL** SHA-256 `content-hash` (pinned across all 4 runtimes)!
       - Also test a second polyglot shader (e.g., `:material/velvet` or a conditional `if` shader) across both frontends!
  2. **Gate 2 (Static Refusals with Exact Node-Path Diagnostics):**
     - Test closures (`(fn [x] ...)` / Python `lambda`), recursion (`defn f ... (f ...)` / Python `def f(): return f()`), unbounded loops (`loop`/`recur` / Python `while True:`), host effects (`print` / `set!` / `dao.stream/put!`), heap allocation (`{:a 1}` / `[1 2 3 4 5]` / Python dict/list), and oversized/deeply nested ASTs — asserting structured `{:status :refused :reason ...}` with non-empty `:node-path` diagnostics!
  3. **Gate 3 (Unitarity: Retrieval & Independent Replay After Cache Eviction):**
     - Store `source-ast`, `source-derivation`, and Stage-2 `target-derivation` (from `compile-wgsl`) in the content-addressed store.
     - Evict/discard all in-memory compiler/admitted caches.
     - Starting ONLY from `target-derivation`, retrieve the original Yin Universal AST via `retrieve-source-ast`, assert exact equality with the original `yin-ast`, and run `replay-from-derivation` → `compile-wgsl` asserting **identical** normalized graph, `specialization-key`, and byte-identical WGSL!
  4. **Layer & Negative-Contract Audit:**
     - Confirm `yin_to_uast.cljc` has ZERO `dao.nao.wgpu.*` imports and ZERO raw WGSL strings, and `dao.postgraphics.*` has ZERO upward `yang.*` imports.

---

## Mandatory Verification Before Finishing
1. `clj -M:kondo --lint src/cljc/yang/postgraphics/yin_to_uast.cljc test/yang/postgraphics/yin_to_uast_test.cljc` (0 errors, 0 warnings).
2. `clj -M:test -e :slow -n yang.postgraphics.yin-to-uast-test -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.dependency-test` (0 failures, 0 errors).
3. `PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile yang.postgraphics.yin-to-uast-test && dart test test/cljd-out/yang/postgraphics/yin-to-uast-test_test.dart` (0 failures, 0 errors; restore `.flutter-plugins-dependencies` afterward).
4. `clj ./bin/analyze-deps.clj` (0 SCCs, 0 layer violations, zero upward `dao.* → yang.*` deps).
5. `git status --short` confirming only the 2 authorized new files were created.
