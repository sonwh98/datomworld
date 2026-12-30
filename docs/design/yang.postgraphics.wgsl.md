# Design: `yang.postgraphics.wgsl` — Unified Yin UAST, WGSL EDN & Shader Compilation Pipeline

Status: **design / approved** (2026-12-29; Architectural sign-off: Codex `gpt-6.3-astra`; Engineering sign-off: Qwen `qwen4-max`).

Unifies the two WGSL compilation stages in `datom.world` into one specification:
- **Part I (`wgsl-edn → wgsl`):** A pure `.cljc` CHP-inspired **EDN-to-WGSL emitter** (`src/cljc/yang/wgsl.cljc`, repository Layer 3) that eliminates raw `(str ...)` WGSL concatenation across `yang.postgraphics.wgpu.shaders/*` and serves as the single structurally validated WGSL backend.
- **Part II (`yin-uast → postgraphics-uast → wgsl-edn` + CPU oracle):** Completes and hardens the restricted `yin.vm` UAST shader, material, pixel, and compute path specified in [`dao.postgraphics.v11.md`](./dao.postgraphics.v11.md) (§2.1.2, §3.1, §3.2, §3.2.1, §6.1, §9) and [`dao.star.v3.md`](./dao.star.v3.md) (§2.4, §3, `star3-4`), hardening `src/cljc/dao/postgraphics/uast.cljc`, consolidating GPU lowering onto `yang.postgraphics.wgpu.uast` → `yang.wgsl`, and pairing it with independent software realization (`yang.postgraphics.software` / `dao.postgraphics.raster`).

Authorities, in precedence order:
1. [`datom.world.md`](./datom.world.md) & [`datom.world.abi.md`](./datom.world.abi.md) — Axioms 1–3, unitarity (Universal AST always retrievable), pure data over streams, deterministic canonicalization, no hidden mutable state, no host closures crossing `dao.stream`.
2. [`dao.postgraphics.v11.md`](./dao.postgraphics.v11.md) — v11 Layer 1/2/3 boundary (§2.1.1, §2.1.2, §2.2), custom materials (§3.2), `dao.engine` exact vs. visual compute parity (§3.2.1), pipeline identity (§6.1), exact piecewise IEC 61966-2-1 sRGB polynomial curves & SDR/HDR parity tiers (§9).
3. [`dao.star.v3.md`](./dao.star.v3.md) — downstream pixel/compute contributors bound to `:gui/surface` slots (§2.4, §3, `star3-4`).
4. [`adr/0002-share-governed-computation-not-data.md`](./adr/0002-share-governed-computation-not-data.md) — inspectable, typed, governed computation with capability/accountability enforcement.
5. [`src/dev/subsystems.edn`](../../src/dev/subsystems.edn) — repository dependency-layer registry.
6. Existing baseline implementations: [`src/cljc/dao/postgraphics/uast.cljc`](../../src/cljc/dao/postgraphics/uast.cljc), [`src/cljc/yang/postgraphics/wgpu.cljc`](../../src/cljc/yang/postgraphics/wgpu.cljc), [`src/cljc/yang/postgraphics/wgpu/compute.cljc`](../../src/cljc/yang/postgraphics/wgpu/compute.cljc), [`src/cljc/yang/postgraphics/software.cljc`](../../src/cljc/yang/postgraphics/software.cljc), [`src/cljc/dao/engine.cljc`](../../src/cljc/dao/engine.cljc), [`src/cljc/yang/postgraphics/wgpu/shaders/source.cljc`](../../src/cljc/yang/postgraphics/wgpu/shaders/source.cljc), [`mesh_unlit.cljc`](../../src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc), [`draw2d.cljc`](../../src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc), and [`test/yang/postgraphics/wgpu/srgb_transfer_test.clj`](../../test/yang/postgraphics/wgpu/srgb_transfer_test.clj).

---

## 1. Overview, Pipeline & Layer Boundaries

### 1.1 End-to-End Pipeline: CHP for WGSL + Nile/Gezira at WGPU Scale
In **CHP (Clojure Hiccup Page)**, host Clojure computes structured Hiccup EDN that lowers deterministically to HTML. In **Nile / Gezira**, visual shaders are authored once in a tiny, pure, statically bounded dataflow language and lowered mechanically to multiple execution targets.

`yang.postgraphics.wgsl` combines both ideas into one composable pipeline:

```text
Yang frontend subset (Clojure / Python) ──► yang.postgraphics.yin-to-uast ─┐
                                                                           ├─► dao.postgraphics.uast/admit (LOCAL re-admission + policy
Direct canonical EDN definition ───────────────────────────────────────────┘     + two-stage derivation provenance record)
                                                                                       │ admitted typed graph + sound proofs
                                     ┌─────────────────────────────────────────────────┴──────────────────────────┐
                                     ▼                                                                            ▼
                   yang.postgraphics.wgpu.uast                                             yang.postgraphics.software
                         (uast -> wgsl-edn)                                                (uast/evaluate :profile/visual
                                     │                                                      over neutral raster primitives)
Locally approved built-in shaders ───┤                                                                            │
(source, mesh_unlit, draw2d, compute)│                                                                            ▼
                                     ▼                                                        CPU oracle / software peer
                          yang.wgsl/emit (wgsl-edn -> wgsl)
                   (flatten -> validate -> prune :library -> canonical WGSL + SHA-256)
                                     │
                    ┌────────────────┴────────────────┐
                    ▼                                 ▼
      Display shaders (wgpu composer)    Compute shaders (wgpu.compute, bypasses display composition)
                    └────────────────┬────────────────┘
                                     ▼
            composer-flow single-writer arbiter -> dao.stream -> dao.nao.wgpu
```

Conceptually, the portable GPU path reads as one linear composition:

```clojure
(-> yin-uast
    yin->postgraphics-uast
    uast/admit
    uast->wgsl-edn
    wgsl-edn->wgsl)
```

Built-in Layer 2 shaders (`source.cljc`, `mesh_unlit.cljc`, `draw2d.cljc`, `compute.cljc`) enter directly at `wgsl-edn->wgsl` (`yang.wgsl/emit`).

### 1.2 Honest Baseline Audit & Consolidation Plan
Inspecting the repository reveals four existing components that this design reconciles rather than duplicating:

1. **`src/cljc/dao/postgraphics/uast.cljc`** (repository Layer 1, v11 Layer 1): implements `admit`, `specialization-key`, and `evaluate` (binary64 CPU reference). It currently has zero direct callers in `src/`, **and** static inspection identified concrete soundness bugs in `:fold` proof checking (`B2`, fixed in `wgsl-0`) and operator/type parity gaps (`wgsl-0`).
2. **`src/cljc/yang/postgraphics/wgpu.cljc`** (lines 83–230): **already exists** as an ad-hoc single-output fragment specializer (`specialization-key`, `emit-expression`, `specialize`, `compile-member`) that validates approval pins (`approved = [graph-address manifest]`), layout order, and typed `attribute-signature`, then concatenates raw WGSL strings.
3. **`src/cljc/yang/postgraphics/wgpu/compute.cljc`** (lines 41–114): **already exists** as a standalone WGSL compute emitter (`advect-wgsl`, `advect-bindings`, `compile-program`) paired with `dao.engine/advect-step-cpu` (`src/cljc/dao/engine.cljc:249,362–380`), which enforces `v11.md` §3.2.1 exact-mode binary32 parity and upfront CPU selection.
4. **`src/cljc/yang/postgraphics/software.cljc`** (lines 1–31): is currently a **whole-frame coverage gate and op projector**, not a per-pixel evaluator. Actual software rasterization lives in `dao.postgraphics.raster` and CPU shading helpers live in `yang.postgraphics.wgpu.scene` (lines 1122–1230).

Consolidation strategy (one governed path, zero competing authorities):
- **`yang.wgsl`** (`src/cljc/yang/wgsl.cljc`) becomes the single generic EDN-to-WGSL emitter replacing brittle `(str ...)` templates across `yang.postgraphics.wgpu.shaders/*`.
- **`yang.postgraphics.wgpu.uast`** becomes the single governed UAST-to-WGSL lowering compiler (repository Layer 3, v11 Layer 2), emitting **`yang.wgsl` EDN** via `lower-wgsl` and compiling through `yang.wgsl/emit`.
- **`yang.postgraphics.wgpu/specialize`** (`wgpu.cljc`) is refactored in `wgsl-3` to delegate to `yang.postgraphics.wgpu.uast`, preserving its approval pins, interface limits, binding layouts, and existing tests.
- **`yang.postgraphics.wgpu.compute/advect-wgsl`** migrates its WGSL generation onto `yang.wgsl` (and admitted compute UAST for visual-mode compute shaders), while **retaining `dao.engine`'s exact-f32 binary32 interpreter and upfront backend selection** for exact-mode simulations (`v11.md` §3.2.1).
- **Software pixel evaluation** is built explicitly in `yang.postgraphics.software` as a composable per-pixel evaluator using neutral raster primitives and `dao.postgraphics.uast/evaluate` (keeping `dao.postgraphics.raster` free of upward `yang.*` dependencies).

### 1.3 Coordinate Systems: Repository Layers vs. `v11.md` Pipeline Layers
Even though both stages live in this combined design spec, their **code dependency boundaries stay strictly separated**:

| Namespace | Repository Layer (`subsystems.edn`) | `v11.md` Pipeline Layer | Responsibility |
|---|---:|---|---|
| `dao.host.{bytes,float,hash,text}` | 0 | — | Leaf UTF-8 encoding, IEEE-754 float digits/bits, and SHA-256 primitives |
| `dao.postgraphics.uast` | 1 | Layer 1 (semantic) | Restricted uAST admission, proofs, and CPU reference semantics |
| `dao.nao.wgpu` | 1 | Layer 3 (device custody) | Command custody, pipeline identity, and GPU execution (zero Yang deps) |
| `yang.wgsl` | **3 (registered in `wgsl-1`)** | Layer 2 (target syntax) | Pure generic EDN-to-WGSL emitter & SHA-256 source digest owner |
| `yang.postgraphics.*` | 3 | Layer 2 (lowering) | Graphics shader libraries, UAST-to-WGSL lowering, software realization |

- **`yang.wgsl` registration (`wgsl-1`):** Register `{:name "yang.wgsl" :prefixes ["yang.wgsl"] :layer 3}` in `src/dev/subsystems.edn`.
- **Acyclic dependency invariant:** `yang.wgsl` may depend **only** on `clojure.string` and Layer 0 `dao.host.{bytes,float,hash,text}`. It MUST NEVER require `yang.postgraphics.*`, `dao.postgraphics.*`, `dao.gui.*`, or `dao.nao.*`.
- **Source-hash ownership:** `yang.wgsl/content-hash` computes lowercase SHA-256 of exact emitted UTF-8 bytes directly via `dao.host.{bytes,hash,text}` (verified synchronous across CLJ, CLJS via `@noble/hashes`, CLJD via `package:crypto/crypto.dart`, and Jolt). `yang.postgraphics.wgpu.shaders.source/content-hash` delegates to `yang.wgsl/content-hash` during migration, eliminating any `source ↔ yang.wgsl` cycle.

### 1.4 Security & Governance Boundary
- **`dao.postgraphics.uast`** is the **restricted, portable, locally re-admitted semantic shader IR** executable on both GPU and CPU.
- **`yang.wgsl`** is **trusted local Layer 2 generator IR**—covering structs, `@group`/`@binding` layouts, entry points, runtime-sized storage arrays, control flow, and built-in shader libraries.
- **Admission is not execution authority:** `dao.postgraphics.uast/admit` proves structural and static-resource properties of a restricted graph; it does **not** establish provenance, capability, or permission to execute (`adr/0002`, `datom.world.abi.md` §3, `v11.md` §2.1.1).

| Input | Required Local Governance Treatment |
|---|---|
| Peer-supplied definition address | Resolve canonical content locally and verify content digest under local policy. |
| Peer-supplied restricted graph | **Re-admit locally** via `dao.postgraphics.uast/admit` against locally owned policy limits, target stage, and approved semantic/lowering manifests. |
| Peer-supplied `{:status :admitted ...}` map | **Untrusted data.** Never trust as execution authority; always re-admit locally. |
| Peer-supplied `yang.wgsl` EDN or raw WGSL | **Reject** on all portable contributor paths; only locally approved built-in shader generators and locally governed `yang.postgraphics.wgpu.uast` lowering may feed `yang.wgsl/emit`. |
| Runtime field / texture binding | Resolve authorized immutable revisions locally and validate actual dimensions, formats, and declared range/uniformity assumptions before execution. |
| Host sampler function | Constructed and retained strictly locally inside the software interpreter; never placed in streams, manifests, or portable caches. |
| Compiled shader / GPU pipeline handle | Remains inside local `dao.nao.wgpu` device custody. |

---

# Part I — `wgsl-edn → wgsl`: CHP-Inspired EDN-to-WGSL Emitter (`yang.wgsl`)

## 2. Closed, Versioned WGSL EDN Grammar (`:version 1`)

Every form is plain EDN (vectors, maps, keywords, numbers, booleans, exact-decimal wrappers).

**Context-sensitive Hiccup flattening:** Nested sequences and `nil` are flattened and elided **only** inside:
1. The top-level declaration list of `[:wgsl/module & decls]`, and
2. Statement lists (`:fn` body, `:if` then/else blocks, `:for` body, `:while` body, `:switch` case bodies).

Nested sequences or `nil` inside expression positions (such as `:call` argument lists, binary/n-ary operator operands, struct field descriptors, or parameter lists) are **syntax errors**, never silently flattened.

### 2.1 Module & Top-Level Declarations (`v1`)

| Form | WGSL Output |
|---|---|
| `[:wgsl/module & decls]` | Complete WGSL module |
| `[:const :UI_PREMULTIPLY true]` / `[:const name type expr]` | `const UI_PREMULTIPLY = true;` / `const name: T = expr;` |
| `[:struct :Vertex [[:position :vec3f {:location 0}] [:uv :vec2f {:location 1}]]]` | `struct Vertex { @location(0) position: vec3<f32>, @location(1) uv: vec2<f32>, }` |
| `[:var {:group 0 :binding 0 :space :uniform} :p :Parameters]` | `@group(0) @binding(0) var<uniform> p: Parameters;` |
| `[:var {:group 2 :binding 0 :space :storage :access :read} :paints :Paints]` | `@group(2) @binding(0) var<storage, read> paints: Paints;` |
| `[:var {:group 0 :binding 1 :space :storage :access :read-write} :dst [:array :vec2f]]` | `@group(0) @binding(1) var<storage, read_write> dst: array<vec2<f32>>;` |
| `[:var {:group 1 :binding 0} :atlas [:texture-2d :f32]]` | `@group(1) @binding(0) var atlas: texture_2d<f32>;` |
| `[:fn name params ret & body]` | Helper function without options map (`fn name(...) -> ret { ... }`; omit `-> ret` when `ret` is `nil` or `:void`; `ret` may also be `[type attr-map]` such as `[:vec4f {:location 0}]`) |
| `[:fn name params ret opts & body]` | Function with explicit `map?` options (after checking `(>= (count form) 5)`, `opts` is distinguished strictly by `(map? (nth form 4))`; empty body `[:fn name params ret]` is valid when `ret` is `:void`/`nil`) |

- **Closed v1 parameter/field attributes:** `{:location N}` (non-negative integer) and `{:builtin b}` where `b ∈ #{:position :vertex_index :instance_index :global_invocation_id}` (covers the entire current WGSL corpus; `depth.cljc` is pure matrix math with no WGSL).
- **Closed v1 function options:** `{:stage :vertex | :fragment | :compute}` and `{:workgroup-size [x y z]}` (positive integers; valid only when `:stage :compute`).

### 2.2 Types (`v1`)

| EDN Type | Canonical WGSL Output |
|---|---|
| `:f32`, `:i32`, `:u32`, `:bool` | `f32`, `i32`, `u32`, `bool` |
| `:void` / `nil` (return type only) | omitted (`fn f(...) { ... }`) |
| `:vec2f`, `:vec3f`, `:vec4f` or `[:vec2 :f32]`, `[:vec3 :f32]`, `[:vec4 :f32]` | `vec2<f32>`, `vec3<f32>`, `vec4<f32>` (canonical parameterized spelling) |
| `:vec2u`, `:vec3u`, `:vec4u`, `:vec2i`, `:vec3i`, `:vec4i` (or `[:vecN :u32/:i32]`) | `vec2<u32>`, `vec3<u32>`, `vec4<u32>`, `vec2<i32>`, `vec3<i32>`, `vec4<i32>` |
| `[:vec2 :bool]`, `[:vec3 :bool]`, `[:vec4 :bool]` (or `[:vec :bool n]`) | `vec2<bool>`, `vec3<bool>`, `vec4<bool>` (expression/local-only; refused in host-shareable uniform/storage buffer interfaces) |
| `:mat2x2f`, `:mat3x3f`, `:mat4x4f` (or `[:matNxN :f32]`) | `mat2x2<f32>`, `mat3x3<f32>`, `mat4x4<f32>` |
| `[:array T N]` / `[:array T]` | `array<T, N>` / `array<T>` (runtime-sized) |
| `[:texture-2d :f32]`, `:texture-depth-2d`, `:sampler` | `texture_2d<f32>`, `texture_depth_2d`, `sampler` |
| `[:texture-storage-2d format access]` (e.g. `[:texture-storage-2d :rgba8unorm :write]`) | `texture_storage_2d<rgba8unorm, write>` |
| `:Vertex`, `:Fragment`, `:Parameters`, ... | Declared struct type identifier |

### 2.3 Statements (`v1`)

| Form | WGSL Output |
|---|---|
| `[:let :x expr]` / `[:let :x type expr]` | `let x = expr;` / `let x: T = expr;` |
| `[:var :t expr]` / `[:var :t type expr]` | `var t = expr;` / `var t: T = expr;` |
| `[:var-decl :t type]` | `var t: T;` (explicitly typed, uninitialized local variable, unambiguous from 3-element `[:var :t expr]`) |
| `[:set! target expr]` | `target = expr;` |
| `[:+= target expr]` (`:-=`, `:*=`, `:/=`) | `target += expr;` |
| `[:++ target]` / `[:-- target]` | `target++;` / `target--;` |
| `[:expr expr]` | `expr;` (expression statement, e.g. `textureStore(...);`) |
| `[:if test then-stmts]` / `[:if test then-stmts else-stmts]` | `if (test) { ... } else { ... }` |
| `[:for init cond step & body]` | `for (init; cond; step) { ... }` |
| `[:while cond & body]` | `while (cond) { ... }` |
| `[:switch expr [case-val-or-vec & body] ... [:default & body]]` | `switch (expr) { case ...: { ... } default: { ... } }` |
| `[:break]` / `[:continue]` | `break;` / `continue;` |
| `[:return expr]` / `[:return]` | `return expr;` / `return;` |
| `[:discard]` | `discard;` |

### 2.4 Expressions & Exact Numeric Literals (`v1`)

| Form | WGSL Output |
|---|---|
| `true`, `false` | `true`, `false` |
| `[:i32 n]`, `[:u32 n]` | `Ni`, `Nu` (checked in `[-2^31, 2^31-1]` / `[0, 2^32-1]`) |
| `[:f32 n]` | Exact canonical binary32 decimal + `f` suffix (e.g. `2.0f`; rounded via per-runtime binary32 primitive) |
| `[:f32-lit "0.65849721431732177734375"]` | Exact bit-pinned decimal literal (validated regex, preserves Chebyshev coefficients verbatim) |
| bare number `1.0`, `0.5` | Canonical AbstractFloat decimal (always includes `.0` or `e`; never integer-looking in JS; integer contexts MUST use explicit `[:i32 n]` or `[:u32 n]` rather than bare numbers) |
| `:x` | Identifier `x` |
| `[:+ a b ...]`, `[:- a b]`, `[:* a b ...]`, `[:/ a b]`, `[:% a b]` | Arithmetic operators |
| `[:bit-and a b]`, `[:bit-or a b]`, `[:bit-xor a b]`, `[:bit-not a]`, `[:shl a b]`, `[:shr a b]` | Bitwise and shift operators (`&`, `\|`, `^`, `~`, `<<`, `>>`) |
| `[:neg a]`, `[:! a]`, `[:& expr]` | Unary negation `(-a)`, logical not `(!a)`, address-of `(&expr)` |
| `[:== a b]`, `[:!= a b]`, `[:< a b]`, `[:<= a b]`, `[:> a b]`, `[:>= a b]`, `[:&& a b ...]`, `[:|| a b ...]` | Comparisons and logical operators |
| `[:. expr :field]` | Strict binary member/swizzle access (`expr.field`; chain via `[:. [:. :f :color] :rgb]`) |
| `[:nth expr idx]` | Indexing (`paints.entries[paint]`) |
| `[:call target arg ...]` | Function call or type/array/struct constructor (`target` may be a function/struct keyword, a component-less vector constructor `:vec2`/`:vec3`/`:vec4`, or a type vector such as `[:vec3 :f32]`, `[:vec2 :i32]`, or `[:array :f32 5]`) |

### 2.5 Explicitly Deferred WGSL Features (`v2+`)
The following WGSL features are **out of scope for `v1`** and MUST be refused with `:yang.wgsl/unknown-form` until versioned grammar, validation, and Naga/WebGPU golden fixtures exist:
- Atomic types and operations (`atomic<u32>`, `atomicAdd`, etc.)
- Workgroup memory (`var<workgroup>`) and barriers (`workgroupBarrier`, `storageBarrier`)
- `bitcast<T>`, `@align`, `@size`, `@interpolate`, `@invariant`, `@builtin(frag_depth)`

---

## 3. Pure Compiler Passes (`yang.wgsl/emit`)

```clojure
(yang.wgsl/emit module-edn)
(yang.wgsl/emit module-edn {:library srgb-library})
;; =>
{:status       :ok
 :wgsl         "..."                  ; deterministic canonical UTF-8 WGSL
 :content-hash "..."                  ; lowercase SHA-256 via yang.wgsl/content-hash
 :bindings     [{:group 0 :binding 0 :name :matrices :space :uniform :type :Matrices} ...]
 :entry-points [{:name :vs_main :stage :vertex} {:name :fs_main :stage :fragment}]
 :diagnostics  []}
```

1. **Context-Sensitive Hiccup Flattening:** Flattens nested seqs and drops `nil` strictly in module declaration lists and statement blocks (never in expression/argument lists).
2. **Reachable Helper Splicing (Dead-Helper Pruning):** Given an optional `:library` map (`{helper-kw decl-edn}`), walks the static call/type-reference graph starting from all module declarations (entry points, top-level vars, structs, consts) and splices **only transitively referenced library declarations**, once each, in deterministic topological order (tie-broken by lexicographic `name` of the declaration keyword, independent of Clojure map iteration order). Helper cycles return `:yang.wgsl/cyclic-library`.
3. **Static Structural Validation (Honest Scope):** Validates before emitting bytes:
   - Closed v1 form tags and arities (`:yang.wgsl/unknown-form`, `:yang.wgsl/invalid-arity`).
   - Valid WGSL ASCII identifiers rejecting WGSL reserved words and injection/punctuation characters (`:yang.wgsl/invalid-identifier`).
   - Finite numeric literals, exact `:i32`/`:u32` bounds, and valid `:f32-lit` decimal syntax (`:yang.wgsl/invalid-literal`).
   - No duplicate top-level names, no duplicate `[group binding]` pairs, and no duplicate `@location(N)` within an entry-point interface (`:yang.wgsl/duplicate-name`, `:yang.wgsl/duplicate-binding`, `:yang.wgsl/duplicate-location`).
   - Structural placement checks: runtime-sized `[:array T]` permitted only as the final member of a storage-bound struct or directly as a `var<storage, ...>` type (`:yang.wgsl/invalid-runtime-array`).
   - **Explicit boundary:** Full WGSL type checking, uniform alignment/stride legality, and driver compatibility are enforced by **Naga (native)** and **Chrome WebGPU** gates, not re-implemented as a full WGSL typechecker inside `yang.wgsl`.
4. **Canonical Deterministic Formatting (Cross-Runtime Byte Identity):**
   - **Numeric formatting (host-independent):** Never rely on host `(str x)` for floats. Format binary64/AbstractFloat via shortest round-trip decimal, forcing `.0` when no fractional part or exponent is present (preventing CLJS `"1"` vs CLJ `"1.0"`), lowercase `e`, no `+` in exponents, no leading-zero exponent padding, and pinned positional-vs-exponent threshold (scientific notation strictly when `|x| > 0` and `|x| < 1e-4` or `|x| >= 1e7`; positional otherwise, matching `1e-6` and `0.0031308`). Format `[:f32 n]` by rounding through the per-runtime binary32 primitive (`float` on CLJ, `Math/fround` on CLJS, `Float32List` on CLJD, f32 primitive on Jolt) before emitting with `f` suffix.
   - **Canonical type spelling & signature spacing:** Always emit parameterized WGSL types (`vec3<f32>`, `mat4x4<f32>`) regardless of whether the input used `:vec3f` or `[:vec3 :f32]`, with canonical 4-space indentation and `fn name(p: T) -> R {\n` signature spacing.
   - **Tree-preserving deterministic parenthesization:** Emit precedence-aware minimal parenthesization that **preserves the exact EDN expression tree** (adding parentheses whenever a child has lower precedence, non-associative equal precedence, **or** right-nested equal-precedence floating-point arithmetic such as `a + (b + c)` and `a * (b * c)`, so floating-point evaluation order is never reassociated). Left-nested `[:+ [:+ a b] c]` and `[:- [:+ a b] c]` emit without redundant outer parens (`a + b - c`), preserving readability and `srgb_transfer_test.clj` Clenshaw lines.
   - **Binding & entry-point metadata:** Extracted directly from the validated EDN and sorted deterministically by `[group binding]` / declaration order.
   - **Digest:** `:content-hash` computed via `yang.wgsl/content-hash` over exact emitted UTF-8 bytes.

---

## 4. Concrete Built-In Shader Pilot (`shaders/source.cljc` & `shaders/mesh_unlit.cljc`)

### 4.1 `chebyshev-fn` (Plain Data Construction, No Syntax-Quote Trap)

```clojure
(defn chebyshev-fn
  "Build a :fn EDN declaration for a Chebyshev series evaluated via Clenshaw's recurrence."
  [fn-name series]
  (let [n (dec (count series))]
    (when (< n 2)
      (throw (ex-info "A Chebyshev series shorter than degree 2" {:name fn-name})))
    (into [:fn fn-name [[:z [:vec3 :f32]]] [:vec3 :f32]
           [:let :w [:* 2.0 :z]]]
          (conj
            (mapv (fn [k]
                    (let [bk  (keyword (str "b" k))
                          bk1 (keyword (str "b" (inc k)))
                          bk2 (keyword (str "b" (+ k 2)))
                          ck  [:call [:vec3 :f32] [:f32-lit (nth series k)]]]
                      [:let bk
                       (cond
                         (= k n)       ck
                         (= k (dec n)) [:+ ck [:* :w bk1]]
                         :else         [:- [:+ ck [:* :w bk1]] bk2])]))
                  (range n 0 -1))
            [:return [:- [:+ [:call [:vec3 :f32] [:f32-lit (nth series 0)]] [:* :z :b1]] :b2]]))))
```

Plain vector construction (`into` / `mapv` / `conj`) evaluates `(nth series 0)` at runtime identically across CLJ, CLJS, CLJD, and Jolt—with zero syntax-quote symbol qualification drift—and uses canonical `[:vec3 :f32]` (`vec3<f32>`).

### 4.2 `mesh-unlit` Module (Strictly Conforming to `v1` Grammar)

```clojure
(defn mesh-unlit-module
  [{:keys [target image] :or {target :linear image :linear}}]
  [:wgsl/module
   source/mesh-bindings-edn
   (source/mesh-image-edn image)
   (source/output-transfer-edn target)
   [:struct :Fragment
    [[:position :vec4f {:builtin :position}]
     [:uv       :vec2f {:location 0}]
     [:color    :vec4f {:location 3}]]]
   [:fn :vs_main [[:v :Vertex]] :Fragment {:stage :vertex}
    [:return [:call :Fragment
              [:* [:. :matrices :mvp] [:call :vec4 [:. :v :position] 1.0]]
              [:. :v :uv]
              [:. :v :color]]]]
   [:fn :fs_main [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:let :texel [:call :sample_image [:. :f :uv]]]
    [:return [:call :vec4
              [:call :output_rgb [:* [:. :texel :rgb] [:call :linear_rgb [:. [:. :f :color] :rgb]]]]
              [:* [:. :texel :a] [:. [:. :f :color] :a]]]]]])

;; Emit with automatic reachable sRGB helper splicing:
(yang.wgsl/emit (mesh-unlit-module {:target :srgb-unorm :image :linear})
                {:library source/srgb-library})
```

### 4.3 Preserving `source.cljc` Consumers & `srgb_transfer_test.clj` During Migration
- Existing shader suites (`mesh`, `draw2d`, `post`, `cascades`, `media`) and `test/yang/postgraphics/wgpu/srgb_transfer_test.clj` currently consume `source/srgb-functions`, `source/output-transfer`, and `source/srgb-input` as WGSL strings.
- In `wgsl-2`, `source.cljc` keeps those string exports by emitting them through `yang.wgsl/emit` (backed by `source/srgb-library` EDN), eliminating raw `(str ...)` templates without breaking downstream callers.
- Because `srgb_transfer_test.clj:481–509` regex-parses exact formatting of the Clenshaw lines (`vec3<f32>(c) + w * bK - bJ;` with 4-space indent and minimal parens), canonical precedence-aware formatting + `vec3<f32>` spelling is designed to preserve those lines; if any structural parser line in `srgb_transfer_test.clj` must be updated for whitespace/formatting, the change MUST be explicit in `wgsl-2` while preserving 100% of coefficient, recurrence, exhaustive binary32 (`≤ 4.98e-6` encode, `≤ 7.4e-7` decode), and no-`pow` assertions.

---

# Part II — `yin-uast → postgraphics-uast → wgsl-edn` (+ CPU Oracle)

## 5. Mandatory Admission Hardening (`wgsl-0`) & Derivation Provenance

### 5.1 Mandatory Admission Hardening (`wgsl-0`, Prerequisite to Emission)
Before any backend relies on `uast/admit` proofs, `wgsl-0` MUST fix all six static-proof soundness defects and four ingress-hardening gaps in `src/cljc/dao/postgraphics/uast.cljc`:
1. **Fold field bounds:** Prove `count ≤ field.length` statically (currently permits folding 2 iterations over a length-1 field).
2. **Fold accumulator uniformity:** Propagate actual uniformity of `:init` and `:body` for `:fold/acc` instead of unconditionally assigning `true` (`uast.cljc:724`), preventing divergent derivatives inside fold-dependent branches.
3. **Aggregate work budget:** Sum cumulative work across sibling folds, multiple outputs, and inlined `:invoke` expansions against `:max-work` (4096) instead of taking only the maximum nested product.
4. **Zero-count fold range:** When `:count` is proved `0`, propagate `:init`'s interval range rather than `:body`'s range (`uast.cljc:783`).
5. **Wrap-sound interval proofs & inverted-interval refusal (`R2-B1`):** Every inferred interval MUST be a sound overapproximation under the declared 32-bit modular integer execution semantics. Fix `uast.cljc:516–518` (which currently intersects intervals for `:clamp`, yielding inverted `[5, -10]` for `clamp([-10,-10], 5, 10)`) and explicitly reject inverted intervals in `within?`. For modular 32-bit integer arithmetic (`:add`/`:sub`/`:mul`/`:neg`/`:mod`), use wrap-aware interval transfer OR conservatively drop the range proof (returning unknown) whenever the mathematical interval leaves `[i32-min, i32-max]` / `[0, u32-max]`, refusing any dependent `:read` index or `:fold` bound.
6. **Unified fold-count proof representation (`R2-B1`):** Compute fold admission (`uast.cljc:741–755`) and work budgeting (`count-value`, `uast.cljc:984–991`) from the exact same verified count representation so non-literal proved singleton counts cannot bypass work calculation.
7. **Closed descriptor key sets:** Reject unknown keys inside `:constants`, `:fields`, and `:textures` descriptors (`uast.cljc:166–191`) per `v11.md` §2.2.
8. **Trusted policy ownership:** Limits and target stage come from local policy, not caller-supplied untrusted arguments (`uast.cljc:1128,1147`), and must match the verified definition and target role.
9. **Bounded validation work:** Abort traversal immediately upon depth/complexity overflow (`uast.cljc:891–926`) and return structured refusals for malformed/oversized inputs.
10. **Four-runtime portability:** Add explicit Jolt runtime support alongside CLJ, CLJS, and CLJD (e.g. `uast.cljc:1236–1240` ceiling implementation).

### 5.2 Unitarity & Two-Stage Addressed Derivation Provenance
`datom.world.md` requires that the Universal AST is **never lost** wherever code is lowered. Because `uast.cljc:1046–1079` stores only the normalized restricted graph, derivation provenance is recorded immutably in **two stages** (stored separately from the semantic cache key):

1. **Source-to-Restricted Provenance** (emitted by `yin-to-uast` or direct EDN admission):
```clojure
{:dao.postgraphics.derivation/version    1
 :dao.postgraphics.derivation/kind       :source-admission
 :dao.postgraphics.derivation/source-ast :segment/...   ; original Yin Universal AST or canonical direct EDN address
 :dao.postgraphics.derivation/frontend   {:id :yang.clojure :revision "..."} ; or {:id :direct-edn}
 :dao.postgraphics.derivation/restricted :segment/...   ; normalized dao.postgraphics.uast graph address
 :dao.postgraphics.derivation/policy     :hash/...}     ; local admission policy digest
```
2. **Target Derivation Record** (emitted after successful specialization/lowering; software-only realizations omit `:wgsl-hash` rather than fabricating one):
```clojure
{:dao.postgraphics.derivation/version        1
 :dao.postgraphics.derivation/kind           :target-lowering
 :dao.postgraphics.derivation/parent         :segment/... ; address of source-admission record
 :dao.postgraphics.derivation/backend        :wgpu        ; :wgpu | :software
 :dao.postgraphics.derivation/lowering       :hash/...    ; approved lowering manifest digest
 :dao.postgraphics.derivation/specialization :segment/... ; canonical specialization key address
 :dao.postgraphics.derivation/wgsl-hash      "..."}       ; present iff :backend :wgpu (yang.wgsl/content-hash)
```

Keeping source-specific provenance in immutable derivation records preserves **both** unitarity (any lowered shader or software realization can retrieve its originating Universal AST after cache eviction and replay) and semantic deduplication (equivalent programs authored in Clojure and Scheme hit the same specialization key).

---

## 6. Pure UAST → `yang.wgsl` EDN Lowering (`yang.postgraphics.wgpu.uast`)

### 6.1 Four Distinct Identities (Zero Host ABI Changes)
To eliminate drift between `uast.cljc:1203–1222` and `wgpu.cljc:83–96`, four identities are kept strictly distinct:

| Identity | Owner | Contents |
|---|---|---|
| **Semantic definition** | `dao.postgraphics.uast` | Canonical normalized restricted graph content |
| **Specialization** | Single canonical `specialization-key` | Graph address, approved `:manifest`, `:entry`, `:stage`, typed `:attribute-signature` (`[[name type uniform?] ...]`), `:precision`, uniformity, `:features`, typed `:constants`, and **all code-generating target options** (`:output-transfer`, `:alpha-mode`, `:binding-realization`, `:workgroup-size`). Canonical digest representation is **lowercase hexadecimal** (matching `uast.cljc:1220–1222` and `dao/nao/wgpu/command.cljc:321` `hex?`; any byte-vector view in `wgpu.cljc` converts explicitly with round-trip tests). |
| **Shader source** | `yang.wgsl/content-hash` | Lowercase SHA-256 of exact emitted UTF-8 WGSL bytes |
| **Device pipeline** | `dao.nao.wgpu` | Shader source digests, existing `:specialization-digest` (`command.cljc:321`, `boundary.cljc:542–544`), layouts, bindings, entry points, target formats, blend state |

No `dao.nao.wgpu` host ABI additions are required.

### 6.2 Split API: `lower-wgsl` and `compile-wgsl`
```clojure
(lower-wgsl admitted basis)
;; basis => {:manifest            :hash/wgpu-uast-gen-v1
;;           :approved            [graph-address manifest]   ; from local generator policy
;;           :binding-realization :packed-uniform-v1         ; :packed-uniform-v1 | :legacy-material-v1 | :advect-compute-v1
;;           :entry               :shader/main
;;           :attribute-signature [[:uv [:vec :f32 2] false] [:heat :f32 true]]
;;           :precision           :f32
;;           :features            #{}
;;           :workgroup-size      [64 1 1]                  ; required iff :stage :compute
;;           :output-transfer     :linear                    ; :linear | :srgb-target | :srgb-unorm
;;           :alpha-mode          :premultiplied}            ; :premultiplied | :straight
;; => {:status :ok :wgsl-edn [:wgsl/module ...] :specialization-key {...} :layout {...}}

(compile-wgsl admitted basis)
;; Composes (lower-wgsl admitted basis) with (yang.wgsl/emit wgsl-edn {:library source/srgb-library})
;; => {:status :ok :wgsl "..." :content-hash "..." :specialization-key {...} :bindings [...] :diagnostics []}
```

### 6.3 Type, Buffer Layout & Control-Flow Lowering Rules
1. **Type Mapping:** `:f32`/`:i32`/`:u32`/`:bool` → `f32`/`i32`/`u32`/`bool`; `[:vec t n]` → `[:vecN t]`; `[:mat :f32 n]` → `[:matNxN :f32]`; `[:array t n]` → `[:array t n]`.
2. **Versioned WGSL Address-Space & Binding Realizations (`R2-B2`):**
   - **Declared `:fields`** (up to `max-field-length` = 1,000,000) ALWAYS lower to bare **`var<storage, read> field_F: array<T, N>;`** for general admitted fields (matching `wgpu.cljc:209–213`, never `var<uniform>`), avoiding WGSL's 16-byte uniform array stride constraint and 64 KB `maxUniformBufferBindingSize` limit; `:advect-compute-v1` preserves runtime-sized `array<T>` storage bindings matching `compute.cljc:61–64`.
   - **Three explicit, manifest-selected `:binding-realization` profiles** (included in `specialization-key` so layouts never collide):
     - `:packed-uniform-v1` (default for new uAST shaders): packs uniform `:params` into one deterministic `UniformParams` struct at `@group(0) @binding(0) var<uniform>` via an explicit WGSL layout calculator (aligning `vec3<f32>` / `mat4x4<f32>` to 16 bytes) paired with a host-side packing mirror, followed by `:fields` (`var<storage, read>`) and `:textures` + samplers ordered by canonical `pr-str` of qualified `:name`.
     - `:legacy-material-v1` (consolidation profile for `wgpu.cljc/specialize`): preserves individual uniform bindings followed by storage fields in the approved `:layout` order (`wgpu.cljc:194–223`).
     - `:advect-compute-v1` (consolidation profile for `compute.cljc:61–64`): preserves runtime-sized `[0 0]` `src_field` (`storage, read`), `[0 1]` `dst_field` (`storage, read_write`), `[0 2]` `params` (`uniform`), `[0 3]` `wind_field` (`storage, read`).
   - Boolean scalars and `[:vec :bool n]` are refused in host-shareable uniform/storage buffer interfaces (WGSL prohibits `bool` in host-shareable address spaces).
3. **Emitter-Owned Compute Scaffolding (`:stage :compute`):** Because `dao.postgraphics.uast` forbids effect/write nodes (`:store`/`:write`/`:texture-store`), `lower-wgsl` generates the pure compute entry-point wrapper around the admitted element expression: `@compute @workgroup_size(X, 1, 1)` (enforcing 1D workgroups and dispatches `Y = Z = 1` for this realization to guarantee disjoint per-index writes — `lower-wgsl` MUST refuse `y ≠ 1` or `z ≠ 1` with a structured diagnostic, never silently truncating), `@builtin(global_invocation_id) gid: vec3<u32>`, linear element index `i = gid.x`, bounds guard `if (i >= <bound>) { return; }` where `<bound>` is resolved from a manifest-pinned declared `:params` entry or derived from the output field length (refusing structurally when absent), and disjoint output store `dst_field[i] = <output expr>;` bound to a `var<storage, read_write>` output buffer per declared `:outputs` entry.
4. **Topological SSA Emission (`[:let :vN ...]`)**: Post-order emission prevents exponential blowup on shared subexpressions and keeps emitted WGSL readable and diffable.
5. **Acyclic `:invoke` Lowering:** Inline deterministically up to `uast/admit`'s proved `:max-inline-depth` (8) or emit specialized helper `[:fn ...]` declarations in canonical name-sorted order—preserving per-call-site stage and uniformity specialization (so a helper containing implicit-LOD `:sample` is never shared into a `:compute` call site).
6. **Structured `:if` Lowering:**
   - Emit `[:call :select else_v then_v cond_v]` **only** when the result type is a scalar or vector (`:f32`, `:i32`, `:u32`, `:bool`, `[:vec ...]`), both branches are pure value expressions with no `:sample`/`:fold`, and eager evaluation preserves semantics (no division/index trap in the untaken branch).
   - For matrix/array result types or side-condition/complex branches, emit structured `[:var-decl :rN T]` + `[:if cond_v [... [:set! :rN then_v]] [... [:set! :rN else_v]]]`.
7. **Bounded `:fold` & Proved `:read` Lowering:** With `wgsl-0` proving `count ≤ field.length` and aggregate `:max-work ≤ 4096`, emit bounded `[:for ...]` with constant `C` and direct storage reads `[:nth :field_F [:call :u32 idx]]`.
8. **`:sample` Lowering:** Without `:lod` (admitted only in `:fragment` + uniform control): `[:call :textureSample :tex_T :samp_T uv]`. With `:lod`: `[:call :textureSampleLevel :tex_T :samp_T uv lod]`.

### 6.4 Color-Space & Transfer Ownership
`yang.postgraphics.wgpu.uast`—not `yang.wgsl`—owns semantic placement of color conversions:
- Inputs declare explicit realization (`:linear`, `:hardware-srgb`, or `:encoded-srgb-unorm`), working space (`:linear-srgb`), alpha convention (`:premultiplied` vs `:straight`), and `:output-transfer` (`:linear` | `:srgb-target` | `:srgb-unorm`).
- `lower-wgsl` inserts `[:call :linear_rgb ...]` only on `:encoded-srgb-unorm` inputs (preventing double-decoding of hardware sRGB views) and `[:call :output_rgb ...]` at the final output stage (preventing encoded-space blending or premature HDR clipping).
- `yang.wgsl/emit` with `{:library source/srgb-library}` then splices only the referenced Chebyshev/Clenshaw helpers—zero WGSL `pow()` calls are ever emitted for sRGB encode/decode.

### 6.5 Operator-by-Type CPU ↔ WGSL Parity Conformance Matrix (`wgsl-0` / `wgsl-3`)
Static inspection of `uast.cljc` revealed multiple divergences beyond `:round` and `:mod`. `wgsl-0` + `wgsl-3` publish a complete supported signature table covering every primitive family in `uast.cljc:224–273,324–357,1341–1386` (including integer division, signed `INT_MIN / -1` overflow, mixed scalar/vector ops, and transcendentals), refusing unsupported combinations at admission, and pinning the following conformance rules across CLJ, CLJS, CLJD, Jolt, and WGSL:

| Operator / Construct | Current `uast.cljc` Defect | Required Conformance Rule |
|---|---|---|
| `:round` | `round-half-up` (`uast.cljc:1262–1265`) | Update CPU evaluator to IEEE 754 **ties-to-even** matching WGSL `round(x)`. |
| `:mod` & integer `:div` | Float formula `x - y * floor(x/y)` is ill-typed for ints; `uast.cljc:1345` divides ints via host doubles (`7 / 2 → 3.5` vs WGSL `3`); `y = 0` throws on CPU vs indeterminate in WGSL; negative divisor has no proved range; signed `INT_MIN / -1` traps | Float `:mod`: `x - y * floor(x / y)`. Integer `:mod`: branchless floor-mod via `%` + sign correction. Integer `:div`: pin CPU evaluator to truncation-toward-zero matching WGSL (e.g. `7/2 → 3`, `-7/2 → -3`), or refuse integer `:div` at admission. Zero divisors and signed `INT_MIN / -1` refused statically when provable or guarded/refused per profile. Document negative-divisor unproved range. |
| Vector comparisons (`:less`, etc.) | Typed scalar `:bool` (`uast.cljc:348–357`) while `evaluate` returns bool vector (`:1377–1382`); `check-output` rejects all `:bool` outputs as `:nonfinite-output` (`:1459–1463`) | Extend `vector-type?` (`uast.cljc:78–83`) and `primitive-type` to support `[:vec :bool n]`; require scalar `:bool` for `:if` tests; allow `:bool` and `[:vec :bool n]` outputs in `check-output` (while refusing `bool` in host-shareable buffers). |
| Integer `:add`/`:sub`/`:mul`/`:neg` | Host arbitrary-precision ints (no 32-bit wrap) vs WGSL modular i32/u32 wrap | Apply explicit 32-bit modular wrap (`i32` / `u32`) in CPU evaluator to match WGSL, **and** enforce wrap-sound interval proofs in `uast/admit` (§5.1 item 5). |
| `:i32` / `:u32` casts | `:u32` clamps negatives to 0 (`uast.cljc:1386`), `:i32` has no range clamp; WGSL out-of-range float→int is indeterminate | Apply identical target-range clamping on **both** CPU (`uast/evaluate`) and lowered WGSL, or refuse unproven out-of-range casts at admission. |
| `:normalize` | Returns input unchanged at zero length (`uast.cljc:1357–1358`) vs WGSL NaN/indeterminate | Guard zero-length norm in lowered WGSL (`select(v, normalize(v), dot(v, v) > 0.0f)`) or refuse unproven zero vectors. |
| `:pow` | `Math/pow` defined for negative base + integer exp; WGSL `pow(e1 < 0)` is indeterminate | Refuse unproven negative bases at admission or guard domain explicitly; never use `:pow` for sRGB transfer. |
| Numeric literals | Float/int suffix drift across emitters | Exact binary32 decimal expansion + `f`/`i`/`u` suffixes per §2.4 & §3. |

---

## 7. Dual CPU Profiles, Software Pixel Realization & Four Shader Domains

### 7.1 Explicit Separation of Evaluation Ownership (`v11.md` §3.2.1)
- **Visual Reference Profile (`:profile/visual`):** Owned by `dao.postgraphics.uast/evaluate` (with `wgsl-0` parity fixes) for 2D fills, 3D materials, `:gui/surface` pixel shaders, and visual-mode compute. Verified empirically per fixture within `v11.md` §3.2.1 visual bounds (≤ 2 f32 ULP or `1e-6` near zero) and §9 SDR parity tiers.
- **Exact Simulation Profile (`:profile/exact-f32`):** Owned **exclusively** by `dao.engine`'s pinned exact interpreter (`advect-step-cpu` + `select-backend`, `src/cljc/dao/engine.cljc:249,362–380`)—never duplicated inside `uast/evaluate`. Preserves binary32 rounding after every operation, fixed evaluation order, no contraction/reassociation, bitwise per-tick parity, checkpoint/recovery, revision generation, and upfront CPU selection when exact GPU parity is unavailable.

### 7.2 Software Pixel Realization (`yang.postgraphics.software` + `dao.postgraphics.raster`)
Because `yang.postgraphics.software` is currently a coverage gate only (`software.cljc:1–31`), `wgsl-4` explicitly builds the per-pixel evaluation and compositing layer in Yang (`yang.postgraphics.software`), extracting any reusable pure CPU shade math currently inside `yang.postgraphics.wgpu.scene` (`scene.cljc:1122–1230`) into a neutral pure-math namespace so **`dao.postgraphics.raster` never acquires an upward dependency on `yang.*`** and software realization never requires GPU command execution:
- For each covered pixel/sample, supplies `{:params {...} :fields {...} :samples {...}}` with locally constructed host samplers (never serialized) and composites linear-light output under the identical working color space and transfer rules (`v11.md` §9).

### 7.3 Explicit Derivative Policy
- **Initial portable profile (derivative-free):** `uast/evaluate` refuses `:dpdx`, `:dpdy`, `:fwidth`, and implicit-LOD `:sample` on CPU with `:derivative-unevaluable` (never silently approximated). Shaders targeting dual CPU+GPU portability avoid implicit derivatives or pass explicit `:lod` to `:sample`.
- **Deferred `:software/quad-derivatives`:** Explicitly deferred to a future gated 2×2 quad interpreter slice that pins quad alignment, helper-lane handling, boundary clamping, intermediate derivative propagation, and implicit-LOD computation before advertising support.

### 7.4 Four Shader Domains, World Schema & Polyglot Frontends

| Domain | Stage | Semantic Hook | Schema / Custody Notes |
|---|---|---|---|
| **2D Paint, Fill & Blend** | `:fragment` | `:vector/shape` `:fill` / `:blend` (`v11.md` §3.1) | Extend `dao.postgraphics.world/paint?` (`world.cljc:1684–1696`) with a profile-governed semantic paint reference with closed inputs; keep MSDF atlas/halo realization strictly in Yang (never Layer 1). |
| **3D Material & Appearance** | `:fragment` | `:scene/instance` `:material` / `:emissive` (`v11.md` §3.2) | Consolidates `wgpu.cljc/specialize` approval pins and `wgpu/scene.cljc` emissive/material hooks. |
| **`:gui/surface` Pixel & Compute Contributors** | `:fragment` & `:compute` | Downstream contributors bound to `dao.gui` `:gui/surface` (`dao.star.v3.md` `star3-4`) | Requires **both** fragment-shader and compute-generated `[field-id tick]` paths independently, plus exact texel hit-mapping, single-owner sealed-revision assembly, presentation revision correlation, lease retirement, delayed-reader recovery, and `yang.html` fallback. |
| **Compute & Field Shaders** | `:compute` | `dao.engine` simulation stages (`v11.md` §3.2.1) | Preserves `dao.engine` exact-f32 mode; visual-mode compute lowers through `yang.postgraphics.wgpu.uast` → `yang.wgsl`. |

**Polyglot Authoring (`yang.postgraphics.yin-to-uast`):**
- Pure `Yang` stream pass lowering a restricted, typed subset of canonical `Yin` `uAST` (from pinned frontend revisions of `yang.clojure` and `yang.python.antlr.*`, with future frontends such as Scheme supported via the same contract) into a `:dao.postgraphics.model/definition`, attaching a **source-admission provenance record** (§5.2), and running local `dao.postgraphics.uast/admit`.
- Unsupported constructs (closures, heap allocation, recursion, unbounded loops, host effects) are refused statically with exact node-path diagnostics.

---

# Part III — Migration, Negative Contract & Unified Slice Plan

## 8. Incremental Migration Strategy & Wave 2 Restrictions

1. **Wave 1 — Hardening, Consolidation & Additive Hooks:** Harden `uast.cljc` (`wgsl-0`), land `yang.wgsl` (`wgsl-1..2`), consolidate `wgpu.cljc/specialize` onto `yang.postgraphics.wgpu.uast` (`wgsl-3`), build software pixel evaluation (`wgsl-4`), migrate `draw2d` (`wgsl-5`), and wire additive hooks (`wgsl-6`, `wgsl-7`, `wgsl-8`).
2. **Wave 2 — Selective Built-In Consolidation (Gated):**
   - **HDR Tier 3 / Tone-Map Deferral:** Per `dao.postgraphics.v11.md:540`, HDR Tier 3 bounds remain unratified; migrating post/tone-map HDR operators is **explicitly deferred** until Tier 3 bounds are ratified.
   - **Frame-Time Non-Regression Gate:** `v11.md:534` W2 measures command encoding only, not shader execution time. Every Wave 2 built-in replacement requires a pinned workload, hardware target, warmup, measurement distribution, and frame-time non-regression threshold alongside §9 SDR parity.

---

## 9. Negative Contract (Strict Layer Boundaries)

| Excluded | Proper Owner |
|---|---|
| Raw escape strings (`[:wgsl/raw "..."]`) inside `yang.wgsl` EDN | Forbidden—every construct lowers through closed v1 EDN |
| Raw WGSL strings, `yang.wgsl` EDN, `@group`/`@binding` numbers, or GPU handles in Layer 1 (`dao.postgraphics`) or Stage 2 (`dao.gui`) | `yang.postgraphics.wgpu.uast`, `yang.wgsl` (v11 Layer 2 / repo Layer 3), and `dao.nao.wgpu` (v11 Layer 3 / repo Layer 1) |
| Any dependency from `yang.wgsl` onto `yang.postgraphics.*`, `dao.postgraphics.*`, `dao.gui.*`, or `dao.nao.*` | `yang.wgsl` is repository Layer 3 depending only on `clojure.string` and Layer 0 `dao.host.{bytes,float,hash,text}` |
| Any upward dependency from `dao.postgraphics.uast` or `dao.nao.wgpu` onto `yang.*` | Strictly acyclic downward dependencies verified by `clj ./bin/analyze-deps.clj` |
| Peer-supplied `{:status :admitted ...}`, `yang.wgsl` EDN, or raw WGSL treated as execution authority | Local re-admission + local governance policy (§1.4) |
| Host closures, mutable state, or runtime GPU handles inside `yang.wgsl` modules | Pure EDN data only; GPU resource creation stays in `dao.nao.wgpu` |
| MSDF selection, atlas layout, or halo parameters in Layer 1 `dao.postgraphics.world` | Yang realization layer (`v11.md` §2.2) |
| Raw WGSL `pow()` for sRGB encode/decode, or implicit color conversion inside `yang.wgsl` | Explicit placement in `yang.postgraphics.wgpu.uast` splicing `source/srgb-library` |
| Silent CPU approximation of `:dpdx`/`:dpdy`/`:fwidth` or implicit-LOD `:sample` | Explicit `:derivative-unevaluable` refusal until gated quad interpreter lands |

---

## 10. Unified Slice Plan & Falsifiable Acceptance Gates

Single dependency DAG:
`wgsl-0` → `wgsl-1` → `wgsl-2` → `wgsl-3` → `{wgsl-4, wgsl-5}` → `wgsl-6` → `wgsl-7` → `wgsl-8`.

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **wgsl-0** | Fix all static-proof soundness bugs (§5.1 items 1–6: fold length, fold-acc uniformity, aggregate work, zero-count fold range, wrap-sound interval proofs & inverted-clamp refusal, unified fold-count proof) and ingress-hardening gaps (§5.1 items 7–10) in `dao.postgraphics.uast`; implement operator-by-type parity fixes (§6.5, incl. `:round`, `:mod`, integer `:div` truncation-toward-zero, vector-bool typing, bool outputs, i32/u32 wrap, symmetric cast clamping); define canonical lowercase-hex `specialization-key` and two-stage derivation record schemas (§5.2); freeze baseline tests for `wgpu.cljc` (`test/yang/postgraphics/wgpu_test.cljc`) and `compute.cljc` (`test/dao/engine_test.cljc`, `test/yang/postgraphics/catalog_test.cljc`) unchanged | (1) All `B2` and `R2-B1` counterexamples (over-length fold, divergent derivative via fold acc, aggregate `2 × 64×64` work overflow, zero-count fold OOB init, modular overflow/underflow index `1u - min(x + 1u, 1u)`) plus unknown descriptor keys and oversized ASTs are refused statically before evaluation; disjoint clamp `[-10,-10]` to `[5,10]` infers sound `[5,5]` (rejecting unsafe dependent indexing), and non-literal singleton fold counts either receive consistent work accounting or are conservatively refused; (2) table-driven operator × edge-case suite (including `7/2`, `-7/2`, `INT_MIN/-1`) passes identically across CLJ, CLJS, CLJD, and Jolt; (3) distinct `:output-transfer` / `:binding-realization` / manifest / attribute-signature values produce distinct lowercase-hex `specialization-key` digests while runtime param changes preserve the key; (4) existing `wgpu_test.cljc`, `engine_test.cljc`, and `catalog_test.cljc` suites pass unchanged. |
| **wgsl-1** | Register `yang.wgsl` (Layer 3) in `src/dev/subsystems.edn`; implement pure `.cljc` `src/cljc/yang/wgsl.cljc` (v1 closed grammar, context-sensitive flattener, structural validator, topological reachable-helper pruner, host-independent float/canonical tree-preserving formatter, binding/entry-point extractor, `yang.wgsl/content-hash` over `dao.host.{bytes,hash,text}`) | (1) Identical emitted WGSL bytes and `:content-hash` across CLJ, CLJS, CLJD, and Jolt for golden fixtures covering all v1 grammar forms (including `[:var-decl]`, `[:vec :bool n]`, component-less `:vec2/:vec3/:vec4`, right-nested float trees `a + (b + c)` / `a * (b * c)`), randomized map construction, and edge floats (`1.0`, `0.0`, `1e-6`, `0.0031308`, `12.92`, `-0.0`, `:f32-lit`); (2) malformed identifiers, reserved words, unknown/deferred tags (atomics/barriers), expression-position nested seqs, boolean vectors in host-shareable buffer structs, duplicate `[group binding]` / `@location`, invalid runtime-sized array placement, helper cycles, and non-finite literals return structured `:yang.wgsl/*` refusals; (3) representative emitted modules pass Naga (native) and Chrome WebGPU validation; (4) `clj ./bin/analyze-deps.clj` **plus an explicit namespace allowlist test** confirm `yang.wgsl` imports ONLY `clojure.string` and `dao.host.{bytes,float,hash,text}`. |
| **wgsl-2** | Migrate `yang.postgraphics.wgpu.shaders.{source,mesh_unlit}` to `yang.wgsl`; delegate `source/content-hash` to `yang.wgsl/content-hash`; preserve string exports for unmigrated shader suites | (1) Emitted `mesh_unlit` WGSL passes Naga (native) and Chrome WebGPU validation for all 9 `{:target :image}` combinations (`{:linear :srgb-target :srgb-unorm}` × `{:linear :srgb-unorm :depth}`); (2) `test/yang/postgraphics/wgpu/srgb_transfer_test.clj` passes with identical Chebyshev error bounds (`≤ 4.98e-6` encode, `≤ 7.4e-7` decode), exhaustive binary32 checks, and zero `pow()` calls; (3) all existing `mesh`, `draw2d`, `post`, `cascades`, and `media` tests pass unchanged; (4) zero raw `(str ...)` WGSL templates remain in `source.cljc` and `mesh_unlit.cljc`. |
| **wgsl-3** | Implement pure `yang.postgraphics.wgpu.uast` (`lower-wgsl` → `yang.wgsl/emit` + `compile-wgsl`, zero raw WGSL templates, compute scaffolding per §6.3 rule 3); refactor `yang.postgraphics.wgpu/specialize` onto it via `:legacy-material-v1` preserving approval pins and interface limits; explicitly migrate formatting/unrolling string assertions in `test/yang/postgraphics/wgpu_test.cljc` while preserving all semantic, approval, layout, digest, and bounds assertions (`R2-B2`); enforce `var<storage, read>` for fields, versioned binding realizations, scalar/vector-only `select`, explicit color-conversion placement, and target derivation records | (1) Identical `specialization-key` and `content-hash` across CLJ, CLJS, CLJD, and Jolt for `:hash/heat-ramp`, `:material/velvet`, visual `:hash/advect` (compute scaffolding), 2D gradient fill, and scalar-array/vec3/matrix-if layout fixtures; (2) every emitted WGSL module passes Naga (native) and Chrome WebGPU validation with zero warnings/errors; (3) stale specialization, mismatched approval manifest, and peer-supplied `{:status :admitted}` / `yang.wgsl` EDN are rejected before submission; (4) migrated `wgpu_test.cljc` passes through the consolidated path with independent CPU result verification, approval rejection, binding identity, and digest round-trip checks intact; (5) no temporary raw-string UAST emitter is ever introduced. |
| **wgsl-4** | Build per-pixel software shader evaluation & compositing in `yang.postgraphics.software` (extracting neutral pure shade math out of `wgpu.scene` with zero upward `dao.postgraphics.raster → yang.*` dep); enforce `:profile/visual` (`uast/evaluate`) vs `:profile/exact-f32` (`dao.engine` exclusive ownership) | (1) Visual profile: table-driven operator × edge-case fixtures plus `:hash/heat-ramp`, `:material/velvet`, and visual `:hash/advect` match across native `dao.nao.wgpu`, Chrome WebGPU, and software peer within `v11.md` §3.2.1 visual bounds; (2) Exact profile: `:hash/advect` executes exclusively via `dao.engine` (`advect-step-cpu` / `select-backend`) matching bit-for-bit per tick or selecting CPU upfront before tick 0; (3) derivative-bearing and implicit-LOD shaders refuse cleanly with `:derivative-unevaluable` on CPU before committing partial frame output. |
| **wgsl-5** | Migrate `yang.postgraphics.wgpu.shaders.draw2d` (full 2D/UI shader corpus, all entry points, `UI_PREMULTIPLY` and target variants) | Emitted `draw2d` WGSL compiles cleanly in Naga and Chrome WebGPU for all premultiply/target variants, preserves exact `draw2d` struct sizes/offsets (`Parameters` 192 B, `Paint` 560 B, `Instance` 48 B, `Instances` header 48 B), and passes `dao.postgraphics.v11.md` §9 Workload A SDR parity tiers across native, browser, and software reference. |
| **wgsl-6** | Extend `dao.postgraphics.world/paint?` with profile-governed semantic paint reference; wire `yang.postgraphics.wgpu.draw2d` (custom `:vector/shape` `:fill`) and `yang.postgraphics.wgpu.scene` (`:emissive` & custom `:material`); migrate `compute.cljc` `advect-wgsl` onto `yang.wgsl` | Custom 2D procedural fill and 3D `:hash/heat-ramp` / `:material/velvet` fixtures render within `v11.md` §9 SDR parity tiers across native `dao.nao.wgpu`, Chrome WebGPU, and software peer with zero `dao.nao.wgpu` host ABI changes; negative-contract tests confirm zero MSDF/WGSL fields in `dao.postgraphics.world` and clean refusal for unsupported coverage. |
| **wgsl-7** | Complete `dao.star.v3.md` `star3-4` contract for `:gui/surface` contributors through separate verified semantic and lowering manifests | (1) Negative-contract audit confirms zero WGSL/pixel fields in `dao.gui`; (2) **both** fragment-shader AND compute-generated `[field-id tick]` buffer contributors pass §9 SDR parity tiers on `dao.nao.wgpu` and software peer independently; (3) exact presented-revision texel hit-mapping, single-owner sealed-revision assembly, lease retirement, delayed-reader recovery, and `yang.html` declarative fallback all pass falsifiable tests. |
| **wgsl-8** | Implement `yang.postgraphics.yin-to-uast` lowering restricted `Yin` `uAST` from two pinned `Yang` frontends (`yang.clojure` and `yang.python.antlr.*`; future frontends such as Scheme follow the same contract) → `dao.postgraphics.uast` → local `admit` + source-admission provenance record | (1) Equivalent `:hash/heat-ramp` shaders authored in two distinct pinned frontends lower to identical normalized `uast` graphs, identical `specialization-key` digests, and byte-identical WGSL; (2) unsupported syntax (closures, recursion, unbounded loops, host effects) returns structured node-path refusals; (3) original Universal AST is retrievable from the derivation record after cache eviction and independent replay. |
