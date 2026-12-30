Completed-GMT: 2026-12-30 04:47:35 GMT
Completed-Local: 2026-12-30 11:47:35 ICT
Coding-Agent: codex
Session-ID: 01a2c3fa-4166-7c01-bd7c-a5b244418e76

# Adversarial review — `wgsl-1`

**Verdict: BLOCKED — not ready for commit or merge to `master`.**

The emitter has reproducible cross-runtime digest divergence, accepts invalid WGSL, and contains structural-validation bypasses. The existing four-runtime test results do not establish all §10 acceptance gates.

**Review scope:** `feat/wgsl-1-edn-emitter`, working tree based on `f251224f8`. The local `master` reference has advanced to `8a7214f1c`, so this review uses the explicitly requested baseline.

No files were edited.

## P1 — Blocking findings

### P1 | `src/cljc/yang/wgsl.cljc:152-158,217-244` | Cross-runtime source and SHA-256 divergence | Implement a genuinely shared shortest-round-trip conversion

`raw-double-str` delegates significant-digit selection to each runtime. Subsequent normalization adjusts presentation without correcting differences in significant digits.

I independently reproduced this with the smallest positive IEEE-754 binary64 value, using the JVM emitter and the compiled CLJS emitter.

```clojure
[:wgsl/module [:const :C 5e-324]]
```

| Runtime | Emitted declaration | SHA-256 |
|---|---|---|
| CLJ, Java 21 | `const C = 4.9e-324;` | `40cdbc350255abfbb5902421d613435e1c6327ccd190e7aca220f6de53fb7a84` |
| CLJS, Node | `const C = 5e-324;` | `5823af7b064252536d7d6908dbef615263dfdd38495be7bc984193545b39474d` |

Both return `:status :ok`.

This directly violates canonical formatting and content identity under §3 and §10.

**Concrete fix:** Use a portable binary64-to-decimal algorithm with explicit shortest-representation and tie-breaking rules. Add shared expected-source and digest fixtures for subnormal minima, adjacent representable values, exponent boundaries and randomized finite binary64 values.

### P1 | `src/cljc/yang/wgsl.cljc:2371-2409,2487-2491` | Valid comparison trees become ambiguous WGSL template lists | Parenthesize comparison arguments where template discovery can cross argument boundaries

The precedence implementation handles individual expression trees but omits WGSL's earlier template-list discovery phase.

Reproduced with:

```clojure
[:wgsl/module
 [:fn :f [[:a :f32] [:b :f32]] [:vec2 :bool]
  [:return [:call :vec2 [:< :a :b] [:> :a :b]]]]]
```

The emitter returns `:ok` with:

```wgsl
fn f(a: f32, b: f32) -> vec2<bool> {
    return vec2(a < b, a > b);
}
```

WGSL can interpret `< b, a >` as a template list attached to the first `a`. Whitespace does not resolve this ambiguity. The [W3C template-list discovery rules](https://www.w3.org/TR/WGSL/#template-list-discovery) give template recognition priority during parsing.

**Concrete fix:** Emit `vec2((a < b), (a > b))` and add regression cases covering comparisons and shifts across adjacent call or constructor arguments.

### P1 | `src/cljc/yang/wgsl.cljc:1917-1940,2182-2186` | Runtime-sized struct construction bypasses validation in constants | Apply constructor validation to every expression root

The statement validator explicitly refuses construction of runtime-sized structs. The module-level `:const` branch checks only an explicitly supplied type.

Reproduced:

```clojure
[:wgsl/module
 [:struct :S [[:xs [:array :u32]]]]
 [:var {:group 0 :binding 0 :space :storage} :buf :S]
 [:const :C [:call :S]]]
```

The emitter returns `:ok` with:

```wgsl
struct S {
    xs: array<u32>,
}
@group(0) @binding(0) var<storage> buf: S;
const C = S();
```

`S` is non-constructible. An otherwise correctly storage-bound runtime-array struct can escape into a constant initializer.

**Concrete fix:** Extract `check-expr` into a shared private validator and invoke it for typed and inferred constant initializers, including nested constructors. Return `:yang.wgsl/invalid-runtime-array`.

### P1 | `src/cljc/yang/wgsl.cljc:283-287,1393-1411` | Deferred synchronization operation bypasses the v1 grammar | Refuse `workgroupUniformLoad`

The deferred-target set omits `:workgroupUniformLoad`.

Reproduced:

```clojure
[:wgsl/module
 [:fn :f [] nil
  [:let :x [:call :workgroupUniformLoad [:& :a]]]]]
```

Result:

```wgsl
fn f() {
    let x = workgroupUniformLoad(&a);
}
```

The emitter returns `:ok`. The identifier `a` is intentionally unresolved in this minimal grammar probe. The deferred operation itself has already passed validation.

The [WGSL definition of workgroupUniformLoad](https://www.w3.org/TR/WGSL/#workgroupUniformLoad-builtin) specifies control-barrier synchronization affecting workgroup memory. This falls inside the explicitly deferred §2.5 category.

**Concrete fix:** Add `:workgroupUniformLoad` to the deferred-target set and test every deferred synchronization primitive independently. Maintain the exclusion table against the supported WGSL specification.

### P1 | `test/yang/wgsl_test.cljc:243-246,275` | Positive comprehensive fixture requires an illegal compute interface | Separate vertex-only and compute-only builtins into valid entry points

The all-v1 fixture places both `@builtin(vertex_index)` and `@builtin(instance_index)` on a compute entry point. Line 275 explicitly asserts this output.

These are vertex-stage inputs under the [WGSL built-in value definitions](https://www.w3.org/TR/WGSL/#builtin-values).

Consequently, this positive fixture cannot establish successful representative shader validation even if every source-string assertion passes.

**Concrete fix:** Move vertex and instance indices into a valid vertex entry point returning a position. Keep `global_invocation_id` on the compute entry point. Add native Naga and Chrome WebGPU compilation checks for both modules. A small stage/direction compatibility table would also catch this mistake locally.

## P2 — Correctness and contract violations

### P2 | `src/cljc/yang/wgsl.cljc:342-396,2466-2467` | Invalid decimal spellings pass `:f32-lit` | Match the WGSL decimal productions exactly

Reproduced:

```clojure
[:wgsl/module [:const :C [:f32-lit "01f"]]]
```

Result: `:ok`, emitting `const C = 01f;`.

The scanner accepts arbitrary leading zeros on a suffix-only decimal. The [WGSL decimal floating-point literal grammar](https://www.w3.org/TR/WGSL/#floating-point-literals) permits `0f` or a nonzero-leading integer with the suffix in this production.

**Concrete fix:** Distinguish suffix-only, decimal-point and exponent productions. Reject `"01f"`, `"00f"` and `"-01f"` while preserving valid decimal-point and exponent spellings.

### P2 | `src/cljc/yang/wgsl.cljc:1504-1507,2533-2534,2577-2578` | Arbitrary expressions become invalid WGSL statements | Constrain expression statements or emit phony assignments

Reproduced:

```clojure
[:wgsl/module [:fn :f [] nil [:expr 1.0]]]
```

Result:

```wgsl
fn f() {
    1.0;
}
```

WGSL has no general expression-statement production. This affects `:for` clauses as well, because `:expr` belongs to both accepted tag sets at lines 1433–1437.

**Concrete fix:** Restrict `:expr` to legal call statements for v1. If unused value expressions are required, introduce a deliberate lowering to WGSL [phony assignment](https://www.w3.org/TR/WGSL/#phony-assignment-section) where legal. Preserve ordinary void calls such as `textureStore`.

### P2 | `src/cljc/yang/wgsl.cljc:1570-1605,2606-2624` | Switch validation accepts missing and repeated defaults | Enforce exactly one default selector

Both of these returned `:ok`:

```clojure
[:switch [:i32 0] [[:i32 1]]]

[:switch [:i32 0] [[:default :default]]]
```

The first emits a switch without a default. The second emits `case default, default:`.

The implementation checks only whether the number of default-containing clauses exceeds one. Converting `some` to a boolean also hides duplicate defaults within one selector vector.

The [WGSL switch rules](https://www.w3.org/TR/WGSL/#switch-statement) require exactly one default clause and prohibit repeated default tokens within a selector list.

**Concrete fix:** Count actual default selectors and require exactly one. Also reject repeated identical literal case values during structural validation.

### P2 | `src/cljc/yang/wgsl.cljc:570-581,640-648,1768,2671` | Statement flattening promotes body maps into function options | Preserve the original function-header boundary

Reproduced:

```clojure
[:wgsl/module
 [:fn :f [] nil nil
  {:stage :compute :workgroup-size [1 1 1]}]]
```

Result:

```wgsl
@compute @workgroup_size(1, 1, 1) fn f() {
}
```

The original fifth element is `nil`. It is correctly classified as a body element on the first parse. Normalization removes it, moves the following map into the options position, and subsequent parsing silently promotes the helper into a compute entry point.

A nested body containing `[{}]` is silently accepted as an empty function as well.

This violates the strict original-position check in `docs/design/yang.postgraphics.wgsl.md:133`.

**Concrete fix:** Preserve parsed options separately from normalized statements, or reject a leading normalized body map when the original form had no options. Never reinterpret flattened body data as declaration metadata.

### P2 | `src/cljc/yang/wgsl.cljc:1139-1166,2077-2252` | Arbitrary identifier-shaped keywords escape the closed type grammar | Resolve named types against declared structs

Reproduced:

```clojure
[:wgsl/module
 [:fn :f [] nil [:var-decl :x :Missing]]]
```

The emitter returns `:ok`, producing `var x: Missing;`.

Similarly, `[:const :x :vec2h [:call :vec2h]]` emits an unsupported half-precision type and constructor without an enabling directive.

The fallback validates spelling only. It does not establish that the keyword names a declared struct, as required by §2.2.

**Concrete fix:** After reachable library splicing, resolve all non-builtin type keywords against the complete struct-name set. Retain forward references. This requires name resolution without implementing general expression type checking.

### P2 | `src/cljc/yang/wgsl.cljc:1874-1892,2060-2074` | Shared struct graphs can trigger exponential validation work | Memoize completed struct summaries

Both recursive traversals carry a path-local `visited` set. They independently expand every sibling occurrence of an already traversed struct.

A family of declarations such as:

```clojure
[:struct :S0 [[:x :f32]]]
[:struct :S1 [[:a :S0] [:b :S0]]]
[:struct :S2 [[:a :S1] [:b :S1]]]
;; Continue the same pattern.
```

creates exponentially many traversal paths from a linear number of declarations. Binding the final struct as a storage buffer exercises the host-shareability traversal.

This is a static complexity finding. I deliberately avoided executing an unbounded resource-exhaustion probe.

The trusted-local boundary in §1.4 reduces exposure, but generated EDN can still stall compilation.

**Concrete fix:** Compute host-shareability once per struct with a per-emission immutable memo table. For location checks, propagate a location set plus a duplicate flag instead of materializing every repeated occurrence.

### P2 | `src/cljc/yang/wgsl.cljc:21-27,55-98; test/yang/wgsl_test.cljc:728-749` | Namespace allowlist test weakens the explicit acceptance gate | Move runtime adapters behind approved host primitives

The implementation directly requires `jolt.scheme` and imports `dart:typed_data`. The test explicitly permits these additions.

The governing design at `docs/design/yang.postgraphics.wgsl.md:88-90,478` restricts the emitter to `clojure.string` and `dao.host.{bytes,hash,text}`.

The dependency graph can remain acyclic while violating this separate requirement.

**Concrete fix:** Move the platform-specific numeric adapters into an approved Layer 0 host namespace and enforce the same exact require set for every feature. If these platform imports are an intentional architectural exception, amend the design explicitly before treating this gate as satisfied.

### P2 | `src/cljc/yang/wgsl.cljc:1091-1095,1110-1115; test/yang/wgsl_test.cljc:578-588` | Deferred attributes return the wrong diagnostic code | Align refusal codes with §2.5

The emitter correctly rejects `@align`, `@size`, `@interpolate`, `@invariant` and `@builtin(frag_depth)`. However, the tests require `:yang.wgsl/invalid-attribute`.

`docs/design/yang.postgraphics.wgsl.md:191-194` explicitly requires `:yang.wgsl/unknown-form` for these deferred features.

**Concrete fix:** Classify explicitly deferred attributes and builtins before ordinary invalid-attribute handling. Update the negative fixtures to enforce the prescribed diagnostic.

### P2 | `test/yang/wgsl_test.cljc:175-213,254-280,340-380,387-421` | Existing golden tests do not prove complete cross-runtime byte identity | Pin complete module sources or independently established digests

The mesh fixtures chiefly use substring assertions. Line 199 compares the returned hash with a fresh invocation of the same hash implementation over that runtime's own output.

The precedence fixture also deliberately uses `f32` operands for bitwise and logical operations, making it suitable for formatter checks but unsuitable for WGSL compilation validation.

**Concrete fix:** Keep focused formatting tests and add complete, type-correct golden modules with shared hard-coded source bytes and SHA-256 values. Run those fixtures unchanged across all four runtimes and feed their emitted bytes into both required shader validators.

## P3 — Diagnostic robustness

### P3 | `src/cljc/yang/wgsl.cljc:1003-1011,2773-2775` | Malformed reachable library names trigger a caught host exception | Validate declaration names before calling `name`

Reproduced:

```clojure
(wgsl/emit
 [:wgsl/module [:const :C :x]]
 {:library {:x [:const 42 1.0]}})
```

The result is structured `:error`, but its diagnostic is `:yang.wgsl/internal-error` containing a JVM `ClassCastException`.

The mismatch path calls `(name dname)` before establishing that `dname` is a keyword.

**Concrete fix:** Validate `dname` with `valid-ident-kw?` first. Use `pr-str` when describing malformed values. Return a stable `:yang.wgsl/invalid-identifier` or `:yang.wgsl/invalid-options` diagnostic with the library path.

I did not reproduce an uncaught exception from ordinary finite EDN on the JVM. The catch-all currently masks this particular validation defect.

## Checks with no actionable findings

| Area | Assessment and evidence |
|---|---|
| Subsystem registration | Correct Layer 3 registration at `src/dev/subsystems.edn:84-87`. |
| Direct raw injection | No successful raw WGSL, comment or newline injection identified through the reviewed plain-EDN identifier and decimal paths. See `src/cljc/yang/wgsl.cljc:305-339,342-396`. |
| Texture and workgroup injection | Closed texture format/access tables and integer workgroup checks at `src/cljc/yang/wgsl.cljc:444-459,1253-1281,1825-1837`. |
| Raw forms and basic deferred tags | Unknown form handling and explicit atomic, barrier and bitcast refusals are present at `src/cljc/yang/wgsl.cljc:1141-1142,1174-1175,1393-1397,1424-1426,1742-1744`. The synchronization omission is reported above. |
| Arithmetic tree preservation | Right-nested arithmetic retains parentheses, left-nested Clenshaw forms remain flat, and nested negation avoids accidental decrement tokens. See `src/cljc/yang/wgsl.cljc:2331-2422`. |
| Integer extrema | Correct special handling of `i32(-2147483648)` at `src/cljc/yang/wgsl.cljc:2453-2461`. |
| Ordinary numerical fixtures | The requested `-0.0`, `1.0`, `1e-6`, `0.0031308`, `12.92` and pinned coefficient cases are covered at `test/yang/wgsl_test.cljc:393-421`. |
| Library ordering and shadowing | Local/parameter shadowing, transitive type collection, module precedence and lexicographically ordered Kahn traversal are implemented at `src/cljc/yang/wgsl.cljc:702-750,772-789,824-841,890-940,984-1069`. |
| Duplicate names and bindings | Explicit structural checks at `src/cljc/yang/wgsl.cljc:2087-2106`. |
| Ordinary location and boolean checks | Direct scalar/vector bool checks, nested host-buffer traversal and combined input-location checking are present at `src/cljc/yang/wgsl.cljc:1866-1892,2174-2177,2201-2238`. |
| Content hashing | Direct SHA-256 of UTF-8 bytes with lowercase hexadecimal encoding at `src/cljc/yang/wgsl.cljc:37-47`. The demonstrated digest discrepancy originates upstream in formatting. |
| Mutable state and public API | No hidden mutable compiler state identified. Public functions are `content-hash` and `emit`. Other implementation functions use private definitions. |

## Verification status

| Gate | Result |
|---|---|
| CLJ | Independently reran **11 tests, 871 assertions, 0 failures, 0 errors** using the existing classpath. |
| CLJS | Independently reran the existing compiled Node suite using available sibling-workspace dependencies. **10 tests, 859 assertions, 0 failures, 0 errors**. |
| CLJD | Orchestrator-reported 10/10 pass. |
| Jolt | Orchestrator-reported 859/859 assertions pass. |
| Lint | Orchestrator-reported clean. |
| Dependency cycles | Orchestrator-reported zero cycles. |
| Strict dependency allowlist | **Failed against the written design.** |
| Cross-runtime canonical bytes | **Failed by independently reproduced counterexample.** |
| Native Naga validation | **Unverified.** Standalone CLI unavailable. |
| Chrome WebGPU/Tint validation | **Unverified.** No successful shader compilation evidence established during this review. |

## Merge decision

**BLOCKED.**

Resolve the P1 findings, close the structural and canonicalization gaps, restore the specified dependency boundary, and obtain representative native Naga and Chrome WebGPU validation before merge.

The existing green test runs establish useful portability coverage. They do not satisfy the complete `wgsl-1` acceptance gate at `docs/design/yang.postgraphics.wgsl.md:478`.

**Read-only review complete. No files modified.**
