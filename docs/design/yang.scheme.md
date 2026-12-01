---
description: Compiling R7RS-small Scheme libraries and programs into Yin VM Universal AST — portable .cljc reader, dao.stream-composed define-library and hygienic syntax-rules expansion interpreter (compile-time and runtime), three-tier hybrid scm prelude, dual R7RS/Clojure-core profiles, and ADR-0004 stream bindings.
---

# yang.scheme: compiling R7RS-small libraries to Yin VM Universal AST

**Status:** Proposed design, 2026-12-01. No implementation or completed acceptance gate is claimed.

**Authority:** Subordinate to [`datom.world.md`](./datom.world.md) (axioms, invariants, streams, host boundaries), [`adr/0004-external-effects-are-interpreted-stream-deposits.md`](./adr/0004-external-effects-are-interpreted-stream-deposits.md) (external effects as stream deposits), [`yang.preludes.md`](./yang.preludes.md) (three-tier hybrid prelude architecture, `yrt.*`, `:yang.semantics/descriptor`), [`yang.antlr.md`](./yang.antlr.md) (§3 frontend SPI, §8.10 `yang.call`, §8.11 cells), [`yin.vm.code-as-tuples.md`](./yin.vm.code-as-tuples.md), [`yin.vm.linker.md`](./yin.vm.linker.md), [`yin.vm.macro.md`](./yin.vm.macro.md), [`dao.jing.cbor.md`](./dao.jing.cbor.md), and [`src/cljc/yin/vm/docs/state.md`](../../src/cljc/yin/vm/docs/state.md).

---

## 1. Scope, goals, and pipeline overview

`yang.scheme` is a **language frontend** that compiles R7RS-small Scheme libraries (`define-library`) and top-level programs into canonical Yin VM Universal AST (`[e a v t m]` datoms) and content-addressed `yin.vm.linker` modules.

> **Direction distinction:** `yang.scheme` compiles *from* Scheme *to* Yin UAST (paralleling `yang.clojure`, `yang.python`, `yang.typescript`, and `yang.php`). Lowering *from* Yin UAST *to* Chez/Gambit Scheme is a separate backend track covered by Phase T3 / Direction A in [`yin.vm.debruijn.targets.md`](./yin.vm.debruijn.targets.md) and [`yang.wasm.md`](./yang.wasm.md). Together, the two tracks close a host/guest symmetry loop with Jolt (Chez Scheme) and Gambit/Wasm without collapsing frontend and backend layers.

### 1.1 Stream-composed compilation pipeline

Aligned with [`yin-yang.blog`](../../public/chp/blog/yin-yang.blog), `yang.scheme` separates reading, hygienic macro expansion, and Core-Scheme lowering into independent **`dao.stream` interpreters** rather than burying macro expansion inside a fixed host-only frontend pass:

```text
R7RS source bundle / runtime datum packets + pinned feature-set + dependency syntax interfaces (dao.stream)
  │
  ▼  1. Portable reader interpreter (yang.scheme.reader, .cljc — no ANTLR required)
        emits portable syntax-object packets {:datum d :scopes #{} :span span} onto dao.stream
  │
  ▼  2. Hygienic macro-expansion & library interpreter (yang.scheme.expand + yang.scheme.library)
        - independent dao.stream interpreter (reused identically at compile time and runtime)
        - evaluates cond-expand, include / include-ci, and import/export sets
        - performs two-pass hygienic syntax-rules expansion with cross-library referential transparency
        - emits three explicit stream outputs:
            ├─► resolved Core-Scheme packets  ──► 3. yang.scheme.lower (dao.stream)
            ├─► expansion provenance datoms   ──► dao.space (queryable side table)
            └─► :yang.scheme/syntax-interface ──► dao.jing (for downstream & runtime imports)
  │
  ▼  3. Core Scheme lowerer interpreter (yang.scheme.lower, parameterized by :yang.semantics/descriptor)
        - consumes ONLY resolved Core-Scheme packets (knows nothing about macros, cond-expand, or include)
        - assignment conversion (set!, letrec, letrec*) -> cell/new
        - calling convention -> yang.call + :arg-vector (fixed, dotted rest, case-lambda)
        - control & dynamic extent -> %capture + scm.rt dynamic state
        - tail marking (yang.tails/remark-tails) + C1 call-site annotation
  │
  ▼  4. Publication (yang.core.publication -> yin.vm.linker)
Canonical Yin UAST + C1 side table + :yin.module/manifest + syntax interface artifact
```

At compile time, `compile-library` / `compile-program` wire `reader → expand → lower → publish` over `dao.stream`. At runtime (`(scheme eval)`, `(scheme load)`, `(scheme repl)`), a running Yin VM task deposits datum/syntax packets onto an intake `dao.stream` observed by the **exact same `yang.scheme.expand` interpreter**, unifying compile-time and runtime macro expansion.

### 1.2 Non-goals and boundaries

- **No VM or existing-schema revisions:** Adds no UAST node tag, no VM opcode, no `yin.vm.linker` manifest schema revision, no `:yang.semantics/descriptor` schema revision, and no `yang.frontend` SPI revision (`:yang.frontend/spi 1`). It extends the `:pure` host module `yin.vm.float` with boxed transcendental exports (the `yang.preludes.md` §4.1 host-extension class; because host modules are name-admitted via `:yang.prelude/host-modules {:float {:required true}}`, existing prelude profiles need no re-pin) and defines one new companion EDN artifact schema (`:yang.scheme/syntax-interface`, schema 1).
- **R7RS-small first:** Targets R7RS-small (`define-library`, `syntax-rules`, the 16 standard `(scheme ...)` libraries, and pure SRFIs). R6RS / procedural `syntax-case` macros are explicitly deferred beyond v1.
- **No ambient host capabilities:** Filesystem, clock, environment variables, and external I/O ports never call host APIs directly; they lower to explicit `dao.stream` effect schemas per ADR 0004 or fail closed when unbound.

---

## 2. Derivation from foundations and non-negotiable invariants

1. **Everything is a Stream (ADR 0004):** `include` / `include-ci`, library discovery, hygienic macro expansion (`yang.scheme.expand`), `(scheme file)`, `(scheme time)`, and `(scheme process-context)` never touch ambient host state. Compile-time and runtime syntax packets flow across explicit `dao.stream` boundaries with pinned dependency interfaces; external I/O lowers to `dao.stream` deposits discharged by host interpreters.
2. **Interpretation Creates Semantics:** One R7RS source bundle is passive syntax. Its executable meaning is fixed by the tuple `(source-bundle, feature-set, frontend-revision, semantics-descriptor, runtime-profile, dependency-closure)` recorded in the compilation derivation record (`yang.preludes.md` §6.5).
3. **Code and State are Datoms (Unitarity):** Source bytes, reader spans, `cond-expand` branch choices, and `syntax-rules` expansion steps are emitted as stream-transportable provenance artifacts (projectable into `dao.space` for parallel querying)—never hashed into canonical UAST rows and never discarded.
4. **Everything is a Continuation (Hybrid Effect Boundary):**
   - **Tier 1 (`:pure` host core):** Exact integers (`yin.vm.integer`), boxed IEEE-754 floats (`yin.vm.float`), code-point strings and canonical collections (`yin.vm.data`), and byte helpers (`dao.host.bytes`).
   - **Tier 2 (Guest control over `%capture`):** Layer-2b `scm` owns Scheme continuations, winding, parameters, and exceptions. Layer-2a `yrt.effect` supplies cold policy traps and foreign-call bridging.
   - **Tier 3 (Minimal VM / stream effects):** `cell/*` (mutable bindings, mutable pairs/vectors/strings in native profile, task-local `scm.rt/*` state), `stream/*` (ports, file/time/process-context), and `:module/require`.
5. **Non-negotiable invariants:**
   - **No hidden global state:** `yrt.*` remains stateless; task-local Scheme runtime state (`scm.rt/ctx`, `scm.rt/wind`, `scm.rt/params`, `scm.rt/handlers`, and the private values tag) is allocated once per task in idempotent `scm/init!`.
   - **Security boundary (provenance doors):** `cell/dsg__new-provenance` and `cell/dsg__provenance` remain private to trusted Layer-2b runtime modules (`scm` / `clj`), never exported and never accessible to guest R7RS libraries (`yang.preludes.md` §2.2 invariant 8).
   - **No closed language registry:** `yang.core.*` and `yrt.*` contain zero Scheme-specific branches or type-tag checks.
   - **Continuation portability envelope (`state.md`):** `%capture` continuations are task-local and non-portable (`:yin.k/non-portable` under the lift encoder). Full multi-shot `call/cc` works within a task; cross-stream migration of paused `call/cc` continuations is out of scope until universal continuation serialization lands.

---

## 3. Lexical syntax and portable reader (`yang.scheme.reader`)

Because Scheme is s-expression based, `yang.scheme` requires no ANTLR grammar or C++ parser bridge. A single portable `.cljc` reader implements R7RS-small §7.1.1 lexical syntax (plus the explicit Chibi-compatible `#!fold-case` / `#!no-fold-case` superset extension) with deterministic, byte-identical syntax outputs across JVM, Node/CLJS, Dart/CLJD, and Jolt:

| R7RS lexical construct | Reader representation (syntax datum) | Notes |
|---|---|---|
| `#t`, `#true`, `#f`, `#false` | `true`, `false` | Distinct from `'()` and `nil`. |
| Identifiers & `\|escaped\|` | Tagged/portable symbol datum | Preserves exact case unless `include-ci` or the explicit `#!fold-case` superset extension (Chibi-compatible) is active. |
| Exact integers (`42`, `#xFF`, `#b1010`) | `dao.host.integer` exact integer | Arbitrary precision via `yin.vm.integer` / `scm/int-lit`. |
| Exact rationals (`3/4`, `-7/2`, `#e0.1`, `#e1e-2`) | `dao.jing.cbor/ratio` (or `{:scm/type :rat :n n :d d}`) | Normalized to lowest terms with positive denominator (see §13 D2). |
| Inexact reals (`1.5`, `1e10`, `#i3`, `+inf.0`, `-inf.0`, `+nan.0`) | Boxed `dao.jing.cbor/float64` | Never bare host doubles on guest frames (`yang.preludes.md` §4.1). |
| Complex (`1+2i`, `1@0.5`, `+i`) | `{:scm/type :complex :re r :im i}` | Exact or inexact components per R7RS exactness rules. |
| Characters (`#\a`, `#\space`, `#\newline`, `#\x03BB`) | `{:scm/type :char :cp int}` | Distinct from 1-code-point strings (`(char? "a")` is `#f`). |
| Strings (`"abc\n\x41;"`) | Raw string datum (lowered per profile) | Escapes and line-continuations resolved per R7RS §6.7. |
| Pairs / lists (`(a b)`, `(a . b)`, `()`) | Syntax list / dotted pair node | As data, the empty list lowers to `:scm/nil` or the truthy Clojure empty list. |
| Vectors (`#(1 2 3)`) | Syntax vector node | Self-evaluating literal (R7RS §6.8). Literal vectors are immutable in `r7rs-v1`; constructed mutable vectors are cell-backed. |
| Bytevectors (`#u8(0 255)`) | Syntax bytevector node | Elements validated in `[0, 255]` at read time. |
| Comments (`;`, `#\| ... \|#`, `#;datum`) | Discarded from datum; retained in source bytes | Nested `#\| ... \|#` supported per R7RS. |
| Datum labels (`#0=(a . #0#)`, `#1=#(1 #1#)`) | Graph-labeled syntax node | Supported in `:yang.scheme/r7rs-v1` (allocating cyclic cells at init); refused in immutable profiles. |

- **Numeric prefixes and precision:** Accept one radix and one exactness prefix in either order (`#e#x10` and `#x#e10` both yield exact `16`). Parse exact decimal digits and scientific exponents as integers, scale by a power of ten, and reduce the fraction without conversion through host float64. Thus `#e0.1` → `1/10` and `#e1e-2` → `1/100`.
- **Source coordinates:** Every syntax object carries `{:line :column :offset :end-offset :file}` metadata. The tuple boundary strips reader metadata from canonical UAST rows and emits it into occurrence side tables.
- **Determinism:** Malformed UTF-8, unclosed delimiters, invalid escapes, or out-of-range bytevector elements fail closed with `{:status :refused :reason :yang.scheme/read-error ...}`.

---

## 4. Compiling R7RS `define-library` to `yin.vm.linker` modules

R7RS-small §5.6 libraries map directly onto `yin.vm.linker` modules because R7RS already enforces static exports, explicit imports, and an acyclic library graph.

### 4.1 Library name → linker module symbol

An R7RS library name is a non-empty list of symbols and exact non-negative integers, e.g., `(scheme base)`, `(srfi 1)`, `(my-org data-v2)`. It maps injectively and deterministically to a linker module symbol:

```text
(part_1 part_2 ... part_k)  ──▶  scm.lib.<enc(part_1)>.<enc(part_2)>...<enc(part_k)>
```

where `<enc(p)>` escapes `.`, `/`, and `_` unambiguously so distinct R7RS library names never collide on the same linker module symbol.

### 4.2 Library compilation contract

Given a `(define-library <lib-name> <decl> ...)` form, `yang.scheme.library` processes declarations deterministically:

1. **`cond-expand`:** Evaluated first against an explicit, immutable, content-addressed **feature-set** (`#{:r7rs :ieee-float :exact-closed :full-unicode :yin-vm ...}` plus profile features such as `:yin-vm.mutable-pairs` or `:yin-vm.clojure-core`). Library-availability clauses `(library <name>)` check the explicit pinned dependency map—never ambient search paths.
2. **`include` / `include-ci` / `include-library-declarations`:** Resolved exclusively against an explicit **source bundle** (`{relative-path {:address <blake3> :source <utf8>}}`). Missing paths or path-traversal escapes (`..`) fail closed with `:yang.scheme/missing-include`. `include-ci` activates R7RS case folding on the included file only.
3. **`import` sets:** Processes `(import <import-set> ...)` including `(only ...)`, `(except ...)`, `(prefix ...)`, and `(rename ...)`.
   - Each imported library must appear in the pinned dependency closure (`lib-name -> {:module-address <blake3> :syntax-interface-address <blake3>}`).
   - Missing libraries, unknown exported identifiers, duplicate conflicting imports, or cyclic `import` chains fail closed before expansion.
   - Imported **runtime bindings** populate the lexical import table (`local-sym -> [target-module-sym target-export-sym access]`) and add `[target-module-sym target-module-address]` to `:yin.module/requires`.
   - Imported **macro bindings** populate the compile-time transformer environment directly from the dependency's pinned syntax interface artifact.
4. **`export`:** Separates `(export <export-spec> ...)` (including `(rename <internal> <external>)`) into two outputs:
   - **Runtime exports:** Published in `:yin.module/exports` of the compiled `yin.vm.linker` module.
   - **Syntax exports:** Published in a companion portable EDN **syntax interface artifact** (`:yang.scheme/syntax-interface`, schema 1), content-addressed alongside the module manifest.
5. **`begin` (and library body):** All `begin` declarations are concatenated in source order, partially expanded to discover definitions before deferred expressions are expanded (§5.2), and lowered into the library's module UAST tree (wide-app over definitions plus an idempotent `<mod>/init!` that runs top-level expressions exactly once per task in dependency-first order).

### 4.3 Cross-library referential transparency (unexported macro helpers)

An R7RS library may export a macro whose template references an *unexported* helper binding from that library:

```scheme
(define-library (example helper)
  (export with-tag)
  (import (scheme base))
  (begin
    (define (wrap-tag x) (cons 'tagged x))     ; NOT exported to user imports
    (define-syntax with-tag
      (syntax-rules ()
        ((with-tag e) (wrap-tag e))))))
```

When another library imports `(example helper)` and expands `(with-tag 42)`, the expanded UAST must call `wrap-tag` even though `wrap-tag` is not in `(example helper)`'s source-level export list.

`yang.scheme` resolves this cleanly within `yin.vm.linker`'s existing module model:
- During library compilation, the expander traces all free non-core identifiers referenced in the templates of exported macros.
- Any such internal binding is emitted as a qualified **hygiene-internal export** (`scm.lib.example.helper/__hyg_wrap-tag`) in the linker module's `:yin.module/exports`, while remaining absent from the library's source-level `:yang.scheme/value-exports` table in the syntax interface artifact.
- Downstream source `import`s consult `:yang.scheme/value-exports` (so user code cannot import `wrap-tag` directly), while macro expansion resolves the transformer's lexical scope reference directly to the qualified linker export `scm.lib.example.helper/__hyg_wrap-tag`.
- **Runtime export access:** Each runtime export in `:yang.scheme/syntax-interface` records `:access :value` for a direct value or `:access :cell` for a cell-backed binding. Hygiene-internal references carry the same metadata. An importer preserves access through renaming or prefixing and emits `(cell/get target/x)` for cell-backed reads. A library can mutate its own exported binding, and R7RS §5.6.1 prohibits `set!` on an imported binding.
- **Program definitions:** `compile-program` runs the same `mutated-vars` and `letrec*` analysis over top-level program definitions.

---

## 5. Hygienic macro expansion (`syntax-rules`) as a `dao.stream` interpreter

### 5.1 Why hygiene lives in a dedicated `dao.stream` expander, not `yin.vm.macro` or `yang.scheme.lower`

[`yin.vm.macro.md`](./yin.vm.macro.md) specifies a row-native, unhygienic `defmacro` expander operating over canonical UAST packets (`program-in -> expander -> program-out`). R7RS `syntax-rules`, `let-syntax`, and `letrec-syntax` require lexical scope sets, `free-identifier=?` literal matching, local scoped transformers, and cross-library syntax interfaces that precede UAST row emission.

At the same time, keeping macro expansion coupled inside `yang.scheme.lower` would turn `yang.scheme` into a closed host pipeline and force a separate mechanism for runtime `(scheme eval)` / `(scheme repl)`. Instead, `yang.scheme.expand` is an **independent `dao.stream` interpreter** positioned upstream of `yang.scheme.lower`:
- `yang.scheme.expand` observes syntax-object packets on `dao.stream` and emits resolved Core-Scheme packets downstream **before** UAST lowering.
- `yang.scheme.lower` consumes only Core-Scheme packets and remains completely macro-free; `yin.vm.macro.md` and all Yin VM evaluators remain untouched.
- Expansion provenance (which transformer expanded which source span into which core form) is emitted as stream-transportable provenance datoms (projectable into `dao.space`), preserving unitarity (`yang.tao.md` §9).

### 5.2 Scope-set expander contract

- **Syntax objects:** `{:datum d :scopes #{scope-id ...} :span span}`, where `scope-id` is a deterministic integer allocated from an explicit counter threaded through the expander state (never host `gensym` or wall-clock time).
- **Binding resolution:** An identifier resolves to the binding in the lexical environment whose name matches and whose scope set is the largest subset of the identifier's scopes (failing closed on ambiguity).
- **`syntax-rules` support:**
  - Standard `(syntax-rules (<literal> ...) <rule> ...)` and R7RS custom ellipsis `(syntax-rules <ellipsis> (<literal> ...) <rule> ...)`.
  - Pattern matching over lists, improper (dotted) lists, vectors, nested ellipses, underscore `_` wildcards, and literal identifiers matched via `free-identifier=?` (respecting local shadowing).
  - Template transcription with fresh introduction scopes flipped onto every macro-introduced identifier, guaranteeing both capture-avoidance and referential transparency.
  - The ellipsis escape `(... <template>)` transcribes its template with ellipsis interpretation disabled, using the active ellipsis identifier.
- **Use-site scopes:** Following Flatt's scope-set model, a macro application in a definition context adds a fresh use-site scope to its input. Track these scopes in the definition context and remove that context's use-site scopes from discovered binding identifiers at registration. Caller-supplied names can then bind in the surrounding body while introduction scopes protect generated names.
- **Two-pass partial expansion:** In library bodies and internal `lambda` bodies, expand head forms just far enough to expose `begin`, `define`, `define-values`, `define-record-type`, `define-syntax`, and the R7RS splicing forms `let-syntax`/`letrec-syntax`. Splice `begin` and local syntax bodies into the surrounding body while retaining lexical scope for local transformers. `letrec-syntax` puts the transformers in scope for their own specifications. Register all discovered bindings and transformers before expanding deferred RHSs and body expressions. Internal definitions have `letrec*` initialization order and permit forward references subject to §6.2.
- **Core syntax and constants:** `(scheme base)` exports `(syntax-error <msg> <arg> ...)`, which fails expansion with a diagnostic at the form's source span. Self-evaluating `#(...)` vectors contain literal data. Hoist quoted compound literals and self-evaluating compound constants to library initialization (or unit initialization for programs). In `r7rs-v1`, mark the entire literal graph immutable, including shared or cyclic components, and refuse mutators such as `set-car!`, `vector-set!`, and `string-set!` on constants.
- **`(scheme base)` bootstrap & minimal expander built-ins:** `(scheme base)` is compiled by `yang.scheme` from a pinned R7RS source bundle (declaring R7RS derived forms — `let`, `let*`, `cond`, `case`, `and`, `or`, `when`, `unless`, `do`, `let-values`, `let*-values`, `quasiquote`, `delay`, `delay-force`, `guard`, `parameterize`, etc. — as `syntax-rules` definitions, with `cond-expand` dispatching profile-specific control definitions in §8), and its content-addressed `:yang.scheme/syntax-interface` ships in the frontend closure. The expander's built-in table contains **only** the primitive syntax forms (`define-syntax`, `let-syntax`, `letrec-syntax`, `syntax-rules`, `cond-expand`, `include`, `include-ci`, `syntax-error`, and auxiliary literals `_`, `...`, `=>`, `else`) plus the §6 core forms (`lambda`, `case-lambda`, `if`, `set!`, `define`, `begin`, `quote`, `letrec`, `letrec*`, `define-record-type`, `define-values`) — nothing else. No derived-form transformer is hard-coded in `expand.cljc`, keeping compile-time and runtime expansion (§5.3.3) identically driven by content-addressed syntax interfaces with zero host compiler state.
- **Deterministic guards:** Explicit `:max-depth` (default `128`), `:max-steps` (default `100000`), and `:max-nodes` (default `100000`) fail closed with `{:status :refused :reason :yang.scheme/expansion-guard ...}`.

### 5.3 Stream-boundary wire contract & unified runtime expansion

Splitting `yang.scheme.expand` into its own `dao.stream` interpreter requires four wire-level invariants so hygiene and R7RS semantics hold identically at compile time and runtime:

1. **Resolved Core-Scheme packets on the wire (hygiene preservation):** After expansion, two distinct lexical bindings may share the same surface symbol (e.g., a macro-introduced `tmp` and a user's `tmp`). `yang.scheme.expand` must NOT strip scopes back to raw symbols; it emits **resolved Core-Scheme packets** where every binder and reference carries its deterministic unique target identity (`[:local <id>]`, `[:import <mod-sym> <export-sym> <access>]`, `[:hyg <mod-sym> <__hyg_sym> <access>]`). This keeps `yang.scheme.lower` hygiene-proof and free of scope-set machinery.
2. **Library / top-level form buffering:** Because R7RS permits forward references to later `define` and `define-syntax` forms inside a `define-library` or `lambda` body, the expander interpreter buffers at library or top-level form packet granularity to complete two-pass partial expansion (§5.2) before emitting resolved Core-Scheme packets.
3. **Runtime macro expansion via content-addressed syntax interfaces:** For `(scheme eval)`, `(scheme load)`, and `(scheme repl)`, a running Yin VM task deposits datum/syntax packets plus an `(environment ...)` descriptor onto an intake `dao.stream` observed by `yang.scheme.expand`. Because `:yang.scheme/syntax-interface` is a portable, content-addressed EDN artifact in `dao.jing`, attaching a runtime environment loads the imported libraries' `syntax-rules` transformers directly into the expander's cursor state—requiring zero host compiler state and zero duplication between compile-time and runtime expansion.
4. **Capability gating and resource bounds:** Dynamic evaluation (`(scheme eval)`, `(scheme load)`, `(scheme repl)`) is gated at lowering time by the descriptor capability `:modules/dynamic-eval` (default `:refused` → `:yang.semantics/unsupported-capability`, following `yang.preludes.md` §6.4.5 and the implemented `:modules/*` convention). There is no separate runtime gate: enabling `:modules/dynamic-eval :supported` obliges the composition to bind the intake `dao.stream` expander/lowerer/linker interpreter (subject to ShiBi authority where enforced), which enforces the same `:max-depth`, `:max-steps`, and `:max-nodes` guards so untrusted guest code cannot DoS the expander.

---

## 6. Core Scheme lowering to Yin UAST

After macro expansion, every R7RS library body reduces to a small core calculus:
`literal`, `variable`, `lambda`, `case-lambda`, `if`, `set!`, `define`, `begin`, `quote`, `letrec`, `letrec*`, `define-record-type`, `define-values`, and `application`.

### 6.1 Proper tail calls (TCO)

Yin.VM natively honors static tail marks set by `yang.tails/remark-tails` (`src/cljc/yang/tails.cljc:12-33`). Direct, higher-order, and cross-library Scheme calls use the same VM tail-call guarantee.

- Every authentic `scm` procedure cell carries a private `:scm/direct-entry` alongside its `:yang.call/entry`. Tail-position source sites are statically marked `:tail? true` by `yang.tails/remark-tails` and invoke `scm/invoke-callable` in tail position; after checking trusted callable provenance, `scm/invoke-callable` calls the direct entry directly in its own tail position (also statically tail-marked by `remark-tails`) with the positional argument vector, while non-tail source sites remain unmarked and receive the result normally.
- Scheme-to-Scheme calls through the direct entry perform zero `%capture` operations, zero `cell/new` bridge allocations, and push no `:scm/foreign-entry` marker frame (§7.1). The `clj/dsg__run-body` pattern would add two `%capture` operations and two `cell/new` allocations per tail call. As with `clj/invoke-known`, the fast path requires authenticated entry data.
- `scm/invoke-callable` uses the `yang.call` + `yrt.effect/call-ec` bridge only for foreign callables (and `:yang.call/entry` pushes a `:scm/foreign-entry` marker frame only on foreign-to-Scheme entries, §7.1), preserving the caller's protocol exit for foreign tail calls.

### 6.2 Assignment conversion (`set!`, `letrec`, `letrec*`)

Yin lexical frames are immutable. Before lowering a `lambda` or `letrec`/`letrec*` body, `yang.scheme.lower` runs a linear lexical pass computing `mutated-vars` (the set of bindings targeted by `set!` or initialized mutually recursively):
- **Immutable lexical bindings** (the common case) lower directly to plain Yin `:lambda` parameters—zero cell overhead.
- **Mutated bindings (`set!`)** are boxed at entry into `(cell/new init)`, read via `(cell/get v)`, and updated via `(cell/set! v val)`.
- **`letrec` / `letrec*`:** Apply a lightweight *Fixing Letrec* classification (Waddell/Sarkar/Dybvig) to separate pure `lambda` initializers from complex expressions. Tie unassigned recursive procedure groups directly where initialization semantics permit, avoiding `:scm/uninit` checks on their recursive calls.
- **General recursive bindings:** Allocate `(cell/new :scm/uninit)` before evaluating initializers and check potentially premature reads. For `letrec`, evaluate the initializers before assigning their results. For `letrec*`, evaluate and assign each initializer left-to-right.

### 6.3 Calling convention (`yang.call` + `:arg-vector`)

Every Scheme procedure lowers to an authenticated cell-backed callable over `yang.call` taking `dsg__av` (matching `yang.clojure`'s `:arg-vector` convention):
- **Fixed arity `(lambda (a b) body)`:** Checks `(= (data/count dsg__av) 2)`, binds `a`/`b` via `data/nth`, else raises an R7RS arity error.
- **Dotted variadic `(lambda (a b . rest) body)`:** Checks `(>= (data/count dsg__av) 2)`, binds `a`/`b`, and builds `rest` from indices `2..n-1` via `scm/vec->list` (or `clojure.core` list in `clojure-core-v1`).
- **`case-lambda`:** Compiles directly to sequential arity dispatch branches over `(data/count dsg__av)` (matching fixed and minimum-arity variadic clauses in written order).
- **`apply`:** `(apply f a b ... tail-list)` flattens the prefix arguments and `tail-list` into one argument vector and invokes `scm/invoke-callable` directly—preserving tail position when `apply` is in tail position.

### 6.4 Multiple return values (`values` / `call-with-values`)

- Single-value expressions (and `(values x)`) return `x` directly with **zero allocation or boxing overhead**.
- Zero-value `(values)` and multi-value `(values v1 v2 ...)` return a tagged carrier `{:scm/type :values :items [v1 v2 ...]}` with a private tag field holding the per-task generative sentinel `(cell/new :scm/values-tag)` allocated in `scm/init!`. Recognition checks sentinel identity so user maps cannot forge carriers.
- `(call-with-values producer consumer)` invokes `(producer)` and:
  - if the result is an authenticated `:values` carrier, invokes `consumer` with its `:items` vector (in tail position);
  - otherwise, invokes `consumer` with `[result]` (in tail position).
- Non-final `begin` expressions accept and discard any number of values, including zero. Single-value contexts accept a direct value and deterministically raise a wrong-number-of-values error for an authenticated carrier. The final `begin` expression inherits its enclosing context.
- `define-values` lowers directly onto `call-with-values`.

### 6.5 Disjoint record types (`define-record-type`)

Each `(define-record-type <name> (<ctor> <field> ...) <pred> (<field> <acc> [<mut>]) ...)` allocates a fresh generative type token `(cell/new {:scm/type :record-type :name '<name> :fields [...]})` at library init time. Record instances are authenticated cells `{:scm/type :record :rtd <token> :fields [v0 v1 ...]}` (in `r7rs-v1`) or tagged persistent maps (in `clojure-core-v1`), guaranteeing R7RS disjointness from pairs, vectors, maps, and other record types.

---

## 7. Continuations, `dynamic-wind`, exceptions, and `parameterize`

Scheme non-local control lives in Layer-2b `scm` over `%capture` and task-local cells, with zero VM kernel extensions.

### 7.1 `call/cc` (`call-with-current-continuation`)

- `call/cc` captures the current Yin continuation `k` via `:vm/current-continuation` (`%capture`) and snapshots the contents of `scm.rt/wind` (winding stack), `scm.rt/params` (dynamic parameter map), `scm.rt/handlers` (Scheme exception stack), and `scm.rt/ctx` (the `yrt.effect` context for policy traps), together with the innermost `:scm/foreign-entry` frame `:id` (or `nil` if none) from the captured `scm.rt/wind` stack.
- The continuation procedure accepts arbitrary arity. One argument passes directly to `k`. Zero arguments or multiple arguments travel in the authenticated `:values` carrier (§6.4).
- **Foreign-entry confinement (fail-closed):** A raw `%capture` transfer discards the current VM continuation and restores only `scm.rt/*`; allowing `k` to jump across a foreign `yang.call` frame (such as `(call/cc (lambda (k) (clojure-core/map (lambda (x) (k x)) coll)))`, where `clj/make-callable` entered under `yrt.effect/try-value`) would bypass the foreign runtime's `restore!` and leave a stale handler frame on `clj.rt/ctx` (`yang.preludes.md` §2.2.1). Therefore, every `yang.call` entry into `scm` (and **only** `:yang.call/entry` — never Scheme→Scheme `:scm/direct-entry` calls in §6.1) pushes a thunk-less `:scm/foreign-entry` marker frame (`{:kind :scm/foreign-entry :id <unique-frame-id> :parent <wind-frame>}`) onto `scm.rt/wind` on entry and pops it on exit. Before performing any winding transition or transferring to `k`, invoking `k` checks that its captured innermost `:scm/foreign-entry` `:id` equals the current `scm.rt/wind` stack's innermost `:scm/foreign-entry` `:id`; on mismatch, it **fails closed** by raising a Scheme error with reason `:scm/continuation-crosses-foreign-entry` instead of transferring. That error unwinds cleanly to the `yang.call` entry boundary and exits through `:yang.call/raise`, so the foreign runtime executes its own `restore!`.
- Within the same foreign-entry extent (matching innermost `:scm/foreign-entry` `:id`) and within the task, the procedure is abortive and multi-shot: it runs the winding transition when crossing extents, restores all four snapshots, and transfers to `k`.

### 7.2 `dynamic-wind`

`scm.rt/wind` holds a persistent linked list of frames — either winding frames or thunk-less foreign-entry marker frames:
```clojure
;; Winding frame (pushed by dynamic-wind):
{:kind :scm/wind :id <unique-frame-id> :before <thunk> :after <thunk>
 :params <param-map> :handlers <scheme-handler-stack>
 :ctx <yrt.effect-context> :parent <wind-frame>}

;; Foreign-entry marker frame (pushed ONLY by :yang.call/entry into scm; no thunks):
{:kind :scm/foreign-entry :id <unique-frame-id> :parent <wind-frame>}
```
1. `(dynamic-wind before thunk after)` runs `before`, pushes a `:scm/wind` frame recording the surrounding parameters, Scheme handlers, and `scm.rt/ctx`, runs `thunk`, pops the frame, runs `after`, and returns the result of `thunk` (preserving `:values`).
2. When transferring between winding stacks (having already passed §7.1's foreign-entry confinement check, so both stacks share the same innermost `:scm/foreign-entry` frame and the walk never crosses a marker), find their lowest common ancestor by frame ID. Walk out inner-to-outer, popping each `:scm/wind` frame before its `after` thunk (any `:scm/foreign-entry` marker carries no thunks). Walk in outer-to-inner, running each `:scm/wind` frame's `before` thunk before pushing its frame. Run both thunks in the frame's surrounding dynamic context, restoring the frame's parameters, Scheme handler stack, and `scm.rt/ctx` snapshot as the transition crosses intervening scopes—so a cold policy trap inside a `before`/`after` thunk resolves against that frame's surrounding context, not the source extent's. The final transfer installs the target snapshots (§7.1).
3. Winding and cleanup are driven exclusively by `scm.rt/wind`. At a `yang.call` entry into `scm` (or top-level `scm/run-unit`), the entry pushes its `:scm/foreign-entry` marker frame and scopes `scm.rt/handlers` to that entry extent; on normal return it pops the marker and restores the prior `scm.rt/handlers`, and on an uncaught Scheme exception (including `:scm/continuation-crosses-foreign-entry`) it runs the remaining `after` thunks by unwinding `scm.rt/wind` to that entry marker, pops the marker and restores the prior `scm.rt/handlers`, and translates the exception to the boundary protocol (`:yang.call/raise`) so any enclosing foreign caller runs its own cleanup and `restore!`.

### 7.3 Exceptions (`with-exception-handler`, `raise`, `raise-continuable`, `guard`)

- **Handler stack:** `scm.rt/handlers` is a task-local cell holding a persistent stack. `with-exception-handler` pushes a handler for the thunk's dynamic extent and restores the prior stack on normal return. Winding and continuation transfers restore the appropriate stack (§7.1–§7.2).
- **`raise-continuable`:** Pop the top handler and invoke it directly in the current dynamic extent, with the next handler current. Intermediate `parameterize` bindings remain visible and enclosing `after` thunks have yet to run. On normal return, restore the handler and return its result to the call site, preserving `:values`.
- **`raise`:** Pop and invoke the handler the same way. If it returns, raise a secondary non-continuable error with the popped handler still absent. An empty Scheme handler stack propagates the uncaught exception to the boundary in §7.2.
- **`guard`:** Lower via `call/cc` and `with-exception-handler` over the Scheme stack. Capture the raise-site continuation with the outer handler current, then escape to the guard extent to evaluate the `cond` clauses. If none matches, re-enter the raise-site extent and use `raise-continuable` on the original object with the outer handler current, preserving its returned values.
- **Policy boundary:** Reserve `yrt.effect/perform` strictly for Tier-1 cold policy traps (`:math/*`, `:int/*`). Scheme exception dispatch uses the persistent stack and direct invocation, preserving R7RS §6.11 dynamic extent and multi-shot continuation behavior.

### 7.4 Dynamic parameters (`make-parameter`, `parameterize`)

- `(make-parameter init [converter])` allocates an identity key `(cell/new {:scm/type :param :converter conv})` and stores its default value.
- `scm.rt/params` holds a persistent map `{param-cell current-value}` inside a task-local cell.
- `(parameterize ((p1 v1) ...) body ...)` wraps `body` in `dynamic-wind` that swaps `scm.rt/params` on entry and restores it on exit—so `call/cc` and `dynamic-wind` automatically preserve dynamic bindings with no extra mechanism.

---

## 8. Dual runtime profiles (`:yang.scheme/r7rs-v1` and `:yang.scheme/clojure-core-v1`)

Following [`yang.preludes.md`](./yang.preludes.md) §6, `yang.scheme.lower` is parameterized by a portable `:yang.semantics/descriptor` and registered in `yang.frontend` under two immutable revisions of `:yang.scheme/frontend`:

| Dimension | `:yang.scheme/r7rs-v1` (Native R7RS-small profile) | `:yang.scheme/clojure-core-v1` (N→1 Yin/Clojure profile) |
|---|---|---|
| **Primary purpose** | Compiling existing R7RS-small libraries and SRFIs with full semantic fidelity | Writing Scheme-syntax code directly over `clojure.core` and persistent Yin data |
| **Pairs & lists** | Cell-backed mutable pairs `{:scm/type :pair :car a :cdr d}`; `:mutation/pairs :cell` (`set-car!`/`set-cdr!` supported) | Persistent Yin lists/vectors; `:mutation/pairs :refused` (`set-car!`/`set-cdr!` refused with `:yang.semantics/unsupported-capability`) |
| **Empty list `'()`** | `:scm/nil` (truthy!) | Clojure empty list `()` (truthy) |
| **Booleans & truthiness** | Only `#f` is falsy; `'()`, `0`, `""` are truthy | `#f` and `nil` are falsy (Clojure truthiness) |
| **Vectors / strings / bytevectors** | Mutable cell-backed vectors, strings, and bytevectors (`:mutation/vectors :cell`, `:mutation/strings :cell`). String cells hold vectors of Unicode code points. | Persistent Yin vectors & raw UTF-8 strings; `:mutation/vectors :refused`, `:mutation/strings :refused` (`vector-set!`/`string-set!` refused with `:yang.semantics/unsupported-capability`) |
| **Equality** | `scm/eq?` (value or identity, as specified below), `eqv?` (value + exactness), cycle-safe `equal?` | `data/equiv` (kind-strict, IEEE-aware, persistent collections) |
| **Local mutation (`set!`, `letrec`)** | `:mutation/locals :cell` (assignment conversion) | `:mutation/locals :cell` (assignment conversion) |
| **Continuations & control** | Full multi-shot `call/cc` (`:control/call-cc :supported`, `:control/call-ec :supported`) + `dynamic-wind` + `parameterize` + `with-exception-handler`/`raise`/`raise-continuable`/`guard` (`:control/raise-continuable :supported`) over `scm.rt/*` (§7) | Escape-only `call/cc` via `clj.scm/call-ec` (`yrt.effect/call-ec` with an extent-liveness guard; `:control/call-cc :refused`, `:control/call-ec :supported`, zero-overhead interop with `clj`/`clj.py`); `guard` → `yrt.effect/try-orelse`, `dynamic-wind` → `yrt.effect/try-finally` (single pass), `parameterize` → swap + `yrt.effect/try-finally` (single pass); `raise-continuable` and returning exception handlers are `:refused` (`:control/raise-continuable :refused`) because `yrt.effect/raise` is abortive and `try-orelse` runs handlers post-`restore!` |
| **Dynamic evaluation** | `:modules/dynamic-eval :refused` (default; optional `:supported`, §5.3.4) | `:modules/dynamic-eval :refused` (default; optional `:supported`, §5.3.4) |
| **Interop** | Cross-language calls via `yang.call` boundary | Zero-marshalling calls into `clojure.core`, `yang.clojure`, and `clj.py` |

In `r7rs-v1`, `scm/eq?` compares symbols, booleans, characters, and `:scm/nil` by value. It compares mutable cells, procedures, records, and parameters by identity. String indexing and mutation operate on Unicode code points, avoiding UTF-16 surrogate indexing on JVM, Node, and Dart. Literal strings are immutable (§5.2).

In both profiles, `(if '() then else)` selects `then`. Interop `nil` remains falsy in `clojure-core-v1`.

`(scheme base)` is compiled from one pinned R7RS source bundle (§5.2), with its control forms and mutators profile-dispatched through `:yang.semantics/descriptor` (and profile `cond-expand` features such as `:yin-vm.clojure-core`). Every capability key (`:mutation/locals`, `:mutation/pairs`, `:mutation/vectors`, `:mutation/strings`, `:control/call-cc`, `:control/call-ec`, `:control/raise-continuable`, `:modules/dynamic-eval`) is a qualified keyword whose value stays strictly within `yang.core.semantics/validate-descriptor`'s schema-1 capability value set (`#{:cell :single-assignment :supported :refused :ambient-only}`, `src/cljc/yang/core/semantics.cljc:83`): full multi-shot vs. escape-only continuations are therefore encoded by `:control/call-cc` (`:supported` / `:refused`) paired with `:control/call-ec` (`:supported`) rather than introducing non-schema values (`:full` / `:escape-only`), keeping `:yang.semantics/schema 1` unchanged (§1.2). Under `clojure-core-v1`, `raise-continuable` fails closed at lowering time with `:yang.semantics/unsupported-capability` (`:capability :control/raise-continuable`), and a `with-exception-handler` handler that attempts to return to a raise site cannot resume and raises a non-continuable error.

Every hook in `:yang.semantics/hooks` (`scm/cons`, `scm/add`, `scm/eqv?`, `scm/call-cc`, `scm/run-main`, etc.) is namespace-qualified and validated against the descriptor's address-pinned closure using `yang.core.semantics/validate-descriptor` (`yang.preludes.md` §6.4).

---

## 9. Standard R7RS-small library inventory & ADR-0004 capability boundaries

All 16 standard R7RS-small libraries fall into four concrete implementation categories:

| Category | R7RS-small libraries | Implementation strategy |
|---|---|---|
| **Pure guest / Tier-1 baseline** | `(scheme base)`, `(scheme case-lambda)`, `(scheme cxr)`, `(scheme char)`, `(scheme lazy)`, `(scheme r5rs)` | Implemented directly over `scm` (or `clj.scm` under `clojure-core-v1`) + `yin.vm.data`, `yin.vm.integer`, `yin.vm.float`, `yrt.effect`, `yrt.int`. `(scheme base)` (as well as `(scheme cxr)`, `(scheme lazy)`, and `(scheme r5rs)`) is compiled by `yang.scheme` from a pinned R7RS source bundle whose `:yang.scheme/syntax-interface` ships in the frontend closure (§5.2), with its control forms and mutators profile-dispatched through `:yang.semantics/descriptor` (§8). `(scheme lazy)` uses iterative SRFI-45 promise forcing for constant-space `delay-force` chains. |
| **Small Tier-1 / prelude extensions** | `(scheme inexact)`, `(scheme complex)`, `(scheme read)`, `(scheme write)` | Add `:pure` boxed transcendental exports (`sin`, `cos`, `tan`, `asin`, `acos`, `atan`, `exp`, `log`, `sqrt`) to `yin.vm.float` (see §13 D3); implement complex arithmetic in `scm`; implement `read`, `display`, and all three `(scheme write)` writers (`write`, `write-shared`, `write-simple`) over string and bytevector ports in pure Scheme (and over stream ports when bound). `write` labels cycles, `write-shared` labels shared pairs and vectors, and `write-simple` omits labels and is for acyclic data. |
| **ADR-0004 stream-bound surfaces** | `(scheme file)`, `(scheme process-context)`, `(scheme time)`, plus external ports in `(scheme base)`/`(scheme read)`/`(scheme write)` | Lower to explicit `dao.stream` effect requests (`:scm.fs/open`, `:scm.fs/delete`, `:scm.time/current-second`, `:scm.time/jiffy`, `:scm.env/command-line`, `:scm.env/get-variable`, `:scm.port/read`, `:scm.port/write`) discharged by host interpreters holding the attenuated capability. Unbound surfaces fail closed with a qualified refusal or R7RS `file-error`. Because multi-shot `call/cc` in `r7rs-v1` re-executes dynamic extents without rolling back already-discharged stream deposits, re-entering an extent re-deposits its effect requests; per ADR-0004 Consequences, each non-idempotent bound surface (`:scm.fs/delete`, mutating `:scm.port/write`, etc.) must state its compensation/idempotency story in its binding spec (observational surfaces such as `:scm.time/*` and `:scm.env/*` need none). |
| **Dynamic compile-in-runtime (optional)** | `(scheme eval)`, `(scheme load)`, `(scheme repl)` | Gated at lowering time by the descriptor capability `:modules/dynamic-eval` (default `:refused` → `:yang.semantics/unsupported-capability`; no separate runtime gate). Enabling `:modules/dynamic-eval :supported` obliges the composition to bind an intake `dao.stream` serviced by the **same `yang.scheme.expand` → `yang.scheme.lower` → `yin.vm.linker` stream interpreters** used at compile time (§5.3), supporting full runtime hygienic macro expansion. |

---

## 10. Numeric tower & Tier-1 `:pure` host core alignment

R7RS-small §6.2 defines a tower of exact and inexact numbers (`integer ⊂ rational ⊂ real ⊂ complex`) with strict exactness propagation:

| Scheme numeric type | Representation in `scm` | Backing kernel |
|---|---|---|
| Exact integer | Raw exact integer (`dao.host.integer`) | `yin.vm.integer` + `yrt.int/check-limit` |
| Exact rational | `dao.jing.cbor/ratio` or `{:scm/type :rat :n num :d den}` | Exact `gcd` reduction over `yin.vm.integer`; `scm` explicitly demotes denominator-1 results to exact integers and accesses components via `ratio-numerator`/`ratio-denominator` (never host type checks, §13 D2) |
| Inexact real | Boxed `data/float64` (never raw host double) | `yin.vm.float` (`add`, `sub`, `mul`, `div`, `floor`, `fpow-half`, `format`, transcendentals) |
| Complex | `{:scm/type :complex :re r :im i}` | Guest arithmetic over exact/inexact real ops; auto-demotes to real when `im` is exact `0` |

- **Exactness contagion:** Operations on exact inputs produce exact outputs (`(/ 1 2)` → `1/2`, `(+ 1/2 1/3)` → `5/6`); an inexact operand promotes an arithmetic result to inexact (`(+ 1 0.5)` → `1.5`).
- **Mixed exact/inexact `=`:** Decode a finite IEEE-754 float64 into its exact dyadic rational `m * 2^e` and compare in exact arithmetic. The exact operand stays exact at arbitrary precision, so `(= 9007199254740993 9007199254740992.0)` → `#f`. An exact real is unequal to either infinity and to NaN.
- **Exactness and IEEE cases:** `(= 1 1.0)` → `#t` and `(eqv? 1 1.0)` → `#f`. `(= 0.0 -0.0)` → `#t`, `(eqv? 0.0 -0.0)` → `#f`, and `(= +nan.0 +nan.0)` → `#f`.
- **Cold policy traps:** Division by exact zero, integer bit/digit limits, and float overflow perform `:math/div-zero`, `:int/bit-limit`, `:int/digit-limit`, or `:math/overflow` via `yrt.effect/perform`. The `scm` policy handler delivers the trap outcome by invoking `perform`'s one-shot resume continuation with the outcome, so the `perform` call returns it at the operation site; a handler that instead returns normally aborts to the outer `handle` extent and the operation site never regains control. The operation site can then raise an R7RS error object (`error-object?`) through the Scheme handler stack in the operation's dynamic extent.

---

## 11. Namespace layout, malleability, and 4-host portability

### 11.1 Proposed namespace layout (`docs/agents/malleability.md`)

Fits cleanly into `yang.preludes.md` §8.2's acyclic dependency layers without adding cycles or exceeding degree bounds (`clj ./bin/analyze-deps.clj`):

```text
src/cljc/yang/scheme/
  reader.cljc       ; Portable R7RS-small .cljc reader stream interpreter -> syntax-object packets
  expand.cljc       ; Independent dao.stream hygienic syntax-rules expander -> resolved Core-Scheme packets + provenance
  library.cljc      ; define-library preprocessor (cond-expand, include, import/export, syntax interface)
  lower.cljc        ; Macro-free, descriptor-parameterized Core-Scheme -> Yin UAST stream interpreter + assignment conversion
  contract.cljc     ; Fixed Hook ABI table + entry-lowering contracts (r7rs-v1 & clojure-core-v1)
  prelude.cljc      ; Trusted Layer-2b `scm` runtime module (bundled + linked, owns provenance doors)
  clj_bridge.cljc   ; Layer-2b `clj.scm` adapter for :yang.scheme/clojure-core-v1 (delegates to clj, zero provenance doors)
src/cljc/yang/scheme.cljc ; Public frontend entry (stream pipeline wiring, read-forms, compile-library, compile-program, yang.frontend manifest)
```

`scm` owns private provenance doors (pinned by manifest address under `:trusted-prelude-modules`, `src/cljc/yang/core/prelude_admission.cljc:178-181`) rather than delegating to `clj` as `clj.py` does under `yang.preludes.md` §7.4, because `clj`'s callable bridge is bound to the `clj.rt/ctx` exception domain and the `:yin.k/ok` outcome protocol (`src/cljc/yang/clojure/prelude.cljc:82-85`, `:155-171`) and cannot host `r7rs-v1`'s `scm.rt/*` control domain; by contrast, `:yang.scheme/clojure-core-v1`'s `clj.scm` delegates directly to `clj` and owns zero provenance doors.

### 11.2 Four-host portability & determinism (JVM, Node/CLJS, Dart/CLJD, Jolt/Chez)

- **Identical content addresses:** All emitted UAST, syntax interface artifacts, module manifests, and C1 side tables sort keys canonically via `dao.jing/canonical-compare`.
- **No host-dependent identifiers:** Scope IDs, hygiene-internal export names, and compiler temporaries derive strictly from deterministic counters and structural paths.
- **No raw host doubles:** All inexact arithmetic stays boxed in `data/float64` across all four hosts.
- **ClojureDart AOT limits:** Large quoted prelude definitions use `yang.core.defquoted` (`yang.preludes.md` §8.1).
- **Jolt host conventions ([`src/jolt/README.md`](../../src/jolt/README.md)):** Small host differences in shared `.cljc` files use `#?(:cljd ... :jolt ... :clj ... :default ...)` arm order; whole-file `.jolt` overrides under `src/jolt/` are restricted to narrow host implementations only and are not clj-kondo-linted (formatted via `.cljstyle`).

---

## 12. Phased implementation roadmap and acceptance gates

| Slice | Scope & deliverables | Concrete acceptance gate |
|---|---|---|
| **S0 — Reader & `define-library` admission** | Implement `yang.scheme.reader` (full R7RS-small lexical grammar plus explicit `#!fold-case` superset extension, spans, datum labels) and `yang.scheme.library` (`cond-expand`, `include`/`include-ci` over explicit source bundles, `import`/`export` validation, acyclic DAG checks). | Positive & negative lexical fixture suite (exact/inexact numbers, chars, bytevectors, `#\|...\|#`, `#;`, explicit `#!fold-case` superset extension, datum labels); library-name → `scm.lib.*` encoding injectivity fixtures verifying distinct module symbols for collision candidates such as `(a.b)` vs `(a b)` and `(a_1)` vs the `_`-escaped form; deterministic refusal on missing includes, cycles, or duplicate imports; byte-identical syntax outputs across JVM, Node, Dart, and Jolt. |
| **S1 — Hygienic `syntax-rules` expander (`dao.stream` interpreter)** | Implement `yang.scheme.expand` as a `dao.stream` interpreter (scope-set algorithm, `define-syntax`, `let-syntax`, `letrec-syntax`, custom ellipses, `free-identifier=?`, cross-library syntax interface artifacts, `__hyg_*` helper export tracking, resolved Core-Scheme packet output, expansion guards). | R7RS hygiene test suite (capture avoidance, referential transparency across library boundaries, shadowed literals, nested ellipses, local `let-syntax` shadowing) run across the `reader → dao.stream → expand → dao.stream` wire boundary, verifying that resolved Core-Scheme packets preserve distinct binder identities for shadowed macro-introduced names. In both library and internal lambda bodies, a splicing `let-syntax` whose macro emits a `define` for a caller-supplied name makes the binding visible to the enclosing body, including forward references from deferred RHSs; a cross-library cell-export gate where the exporting library mutates one of its `:access :cell` exports and the importing library observes the update through `(cell/get target/x)` after import; no hard-coded derived-form transformer in `expand.cljc` (grep gate verifying `expand.cljc` binds only §5.2's primitive syntax and §6 core forms, with derived forms supplied by `(scheme base)`'s compiled `:yang.scheme/syntax-interface`); guard refusal tests (`:max-depth`, `:max-steps`); expansion provenance audit. |
| **S2 — Core lowerer, `scm` prelude & `(scheme base)` core** | Implement `yang.scheme.contract`, `yang.scheme.lower`, and trusted Layer-2b `scm` prelude (`yang.call` variadics & `case-lambda`, direct-entry Scheme TCO and foreign `yang.call` bridging, assignment conversion for `set!`/`letrec`/`letrec*`, mutable pairs/vectors/strings/bytevectors, `values`/`call-with-values`, `define-record-type`, numeric tower, cycle-safe `equal?`). | Bundled == linked parity across semantic, stack, and register VMs; 100k higher-order CPS tail calls through first-class Scheme procedures across libraries in constant stack space, with zero `%capture` operations in the measured call chain; 4-host parity on exact/inexact math, mutable pairs, `eq?`/`eqv?`/`equal?`, and `define-record-type`. Assert `(/ 4 2)` → exact integer `2` (explicit denominator-1 demotion), `(= 9007199254740993 9007199254740992.0)` → `#f`, `(= 0.0 -0.0)` → `#t`, `(eqv? 0.0 -0.0)` → `#f`, `(= +nan.0 +nan.0)` → `#f`, `#e0.1` → exact `1/10`, `#e1e-2` → exact `1/100`, and that `#e#x10` and `#x#e10` both read as exact `16`; exercise a `letrec` group whose initializers are pure `lambda`s and assert no `:scm/uninit` guard code remains on their recursive calls; exercise a supplementary-plane code-point string (`#\x1F600` at index 1) with `string-ref`/`string-set!` across all four hosts; and run a cold policy-trap fixture whose policy handler resumes `perform` so the raised R7RS error object surfaces at the operation site; `clj ./bin/analyze-deps.clj` clean. |
| **S3 — Control & dynamic extent** | Implement multi-shot `call/cc`, `dynamic-wind` winding stack (including `:scm/foreign-entry` marker confinement), `parameterize`, and `with-exception-handler`/`raise`/`raise-continuable`/`guard` over the persistent Scheme handler stack and `%capture`. | R7RS control corpus (Yin-Yang puzzle / multi-shot `call/cc`, nested `dynamic-wind` `before`/`after` ordering across jumps, `parameterize` restoration across `call/cc`, `guard` re-raise in original dynamic extent). Invoke a continuation captured inside a `raise-continuable` handler under `with-exception-handler` repeatedly and assert that each normal handler return delivers its values to the original call site and reinstates the handler. Assert that a handler sees a `parameterize` binding installed between it and the raise site, and that an enclosing `dynamic-wind` logs no `after` before the handler returns and exactly one on normal exit. Under `call-with-values`, invoke captured continuations with zero, one, and multiple arguments and assert the consumer receives exactly those arguments; assert that receiving zero or multiple values (an authenticated `:values` carrier) in a single-value context deterministically raises a wrong-number-of-values error while non-final `begin` positions discard them. Assert that a Scheme continuation invoked inside a Clojure higher-order function fails closed with `:scm/continuation-crosses-foreign-entry`, leaves `clj.rt/ctx` frame-identical, and allows a subsequent Clojure `throw` to reach its own handler; cross-VM parity. |
| **S4 — Standard libraries & real-world SRFI litmus tests** | Compile pure R7RS-small libraries (`(scheme base)`, `(scheme cxr)`, `(scheme char)`, `(scheme lazy)`, `(scheme case-lambda)`, `(scheme complex)`, `(scheme inexact)`, `(scheme read)`, `(scheme write)` over string/bytevector ports, `(scheme r5rs)`); add boxed transcendentals to `yin.vm.float`; compile and run real third-party R7RS libraries (e.g., **SRFI-1** list library and **miniKanren**). | Chibi-Scheme / R7RS-small compliance subset passing with Chez/Gambit oracle parity; a long `delay-force` chain forces in constant space and only `write-shared` emits datum labels on shared acyclic input and, for `write` and `write-shared`, on cyclic input (both terminate with labels); unmodified SRFI-1 and miniKanren R7RS libraries compile to content-addressed `yin.vm.linker` modules and pass their test suites on JVM, Node, Dart, and Jolt. |
| **S5 — ADR-0004 stream bindings, runtime expansion & `:yang.scheme/clojure-core-v1`** | Define `dao.stream` effect schemas and host interpreters for `(scheme file)`, `(scheme time)`, `(scheme process-context)`, external ports, and optional `(scheme eval)`/`(scheme load)`/`(scheme repl)` over `yang.scheme.expand`; introduce the `:modules/dynamic-eval` descriptor capability key (default `:refused`); implement `clj.scm` and `:yang.scheme/clojure-core-v1` descriptor for zero-marshalling interop with `yang.clojure` and `clj.py`. | Replayable effect-log fixtures for file/time/process-context; a multi-shot `call/cc` re-entry fixture after a discharged ADR-0004 stream effect asserting that re-entry deposits a fresh request (no silent rollback) and that non-idempotent surface specs declare their compensation posture; runtime `(eval '(my-macro ...) (environment ...))` expanding hygienically through the same `dao.stream` `yang.scheme.expand` interpreter (failing closed at lowering time with `:yang.semantics/unsupported-capability` when `:modules/dynamic-eval` is `:refused`, and failing closed when expansion guards trip when enabled); a refusal fixture verifying `raise-continuable` fails closed with `:yang.semantics/unsupported-capability` (`:capability :control/raise-continuable`) under `:yang.scheme/clojure-core-v1`; cross-syntax `yang.scheme` (`clojure-core-v1`) ↔ `yang.clojure` ↔ `clj.py` calls with shared persistent data and coherent exception unwinding. |

---

## 13. Open design decisions and risk register

### 13.1 Open decisions

1. **D1 — Default profile for `yang.scheme` (`:yang.scheme/r7rs-v1` vs. `:yang.scheme/clojure-core-v1`):**
   - [`yang.preludes.md`](./yang.preludes.md) D10 makes `clojure-core-v1` the default for `yang.python`/`yang.typescript`/`yang.php` so new code defaults to persistent Yin data.
   - *Recommended:* Default to `:yang.scheme/r7rs-v1` for existing R7RS-small libraries and SRFIs that depend on mutable pairs or full `call/cc`. Offer `:yang.scheme/clojure-core-v1` as an explicit pin for Clojure interop. Requires owner confirmation before S2.
2. **D2 — Exact rational representation:**
   - *Recommended (Option A):* Reuse `dao.jing.cbor/ratio` as the Tier-1 carrier, gated on identical arithmetic and canonicalization across JVM, Node, Dart, and Jolt. Because `dao.jing.cbor/ratio` keeps rational kind at denominator 1 (`src/cljc/dao/jing/cbor.cljc:290-296`) and JVM non-unit ratios are `clojure.lang.Ratio`, `scm` must explicitly demote denominator-1 results to exact integers (e.g., `(/ 4 2)` → exact integer `2`) and route `eqv?`, `write`, and rational accessors through `ratio-numerator` and `ratio-denominator` rather than host type checks.
   - *Option B:* Represent exact rationals in `scm` as `{:scm/type :rat :n num :d den}` over `yin.vm.integer`.
3. **D3 — Cross-host determinism of `(scheme inexact)` transcendentals (`sin`, `cos`, `exp`, `log`, `sqrt`):**
   - *Recommended:* Use deterministic software implementations in `yin.vm.float` so identical inputs produce identical float bits across hosts. A documented ULP tolerance envelope remains an option if the support profile permits host-dependent result bits.
4. **D4 — Multi-value carrier vs. CPS for `values`:**
   - *Recommended:* Use the authenticated `:values` carrier for zero and multiple values (§6.4), with a direct single-value path.
5. **D5 — Procedural macros (`syntax-case` / `er-macro-transformer`):**
   - *Recommended:* Defer past R7RS-small v1. Because `yang.scheme.expand` is already an independent `dao.stream` interpreter (§5.3), procedural transformers can be added later as bounded round-trips onto an effect-free Yin VM execution stream matching `yin.vm.macro.md` §5.2.

### 13.2 Risk register

| Risk | Mitigation |
|---|---|
| Unexported helper referenced by an exported `syntax-rules` macro breaks linker encapsulation | Emit qualified `__hyg_*` linker exports excluded from source-level `:yang.scheme/value-exports` (§4.3). |
| Mutable pair/vector cell overhead makes SRFI-1 or `equal?` slow on large structures | Keep immutable lexical locals unboxed (§6.2), batch vector/string scans over `yin.vm.data`, and offer `:yang.scheme/clojure-core-v1` for persistent workloads. |
| Cyclic mutable structures cause infinite recursion in `equal?` or `write` | Implement cycle-detecting `equal?` (union-find / visited-pair map) and datum-label handling in `write` and `write-shared` (§9). |
| `guard` re-raise runs in the wrong dynamic extent | Addressed in design by the §7.3 persistent handler-stack redesign and raise-site continuation restoration. Verify with the S3 dynamic-extent fixtures. |
| Non-portable `%capture` continuations leak into stream transport | Enforce `state.md`'s `:yin.k/non-portable` refusal on continuation serialization; document task-local scope explicitly. |
| Policy-trap handler confuses `perform` return-for-value with resume-for-value, aborting to the outer extent instead of delivering the trap outcome to the operation site | Document the one-shot resume-continuation delivery contract in §10 and gate a policy-trap fixture in S2 whose handler resumes and whose raised error surfaces at the operation site in the operation's dynamic extent. |
| A Scheme `call/cc` continuation transfer crosses a foreign `yang.call` entry (e.g., escaping out of a Clojure higher-order call) and leaves stale handler frames on the foreign runtime's `yrt.effect` context | Push a thunk-less `:scm/foreign-entry` marker frame (with unique `:id`) onto `scm.rt/wind` only at `:yang.call/entry` (never Scheme→Scheme direct-entry calls) and fail closed with `:scm/continuation-crosses-foreign-entry` whenever a continuation transfer's captured innermost foreign-entry `:id` differs from the current one (§7.1–§7.2); gate in S3 by verifying `clj.rt/ctx` remains frame-identical and a subsequent Clojure `throw` reaches its own handler. |
