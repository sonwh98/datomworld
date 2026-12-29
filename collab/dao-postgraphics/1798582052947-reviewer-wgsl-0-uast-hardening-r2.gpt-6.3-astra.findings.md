Completed-GMT: 2026-12-29 22:08:51 GMT
Completed-Local: 2026-12-30 05:08:51 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2be04-13f9-7ac3-8e1c-34bfb4da7d1e

# wgsl-0 R2 consensus review

**Verdict: BLOCKED — further corrections required before Architect sign-off and merge to `master`.**

The R3/R4b implementation substantially improves admission soundness. Four of the five original P0 findings are closed. However, targeted JVM probes reproduced a remaining validation-budget bypass, a disagreement between admitted integer intervals and CPU execution, and incomplete provenance validation.

I independently reran `dao.postgraphics.uast-test` using the existing JVM classpath.

| Verification | Result |
|---|---|
| Reviewed HEAD | `ebe0e3bed` |
| UAST tests | 53 tests, 810 assertions |
| Failures / errors | 0 / 0 |
| Orchestrator's combined suite | 99 tests, 2167 assertions, passing |
| Orchestrator's lint | 0 errors, 0 warnings |
| CLJS / CLJD / Jolt execution | Pending |
| Files modified during review | None |

## 1. Disposition of all 20 Round 1 findings

Repository paths abbreviated below:

- `U` = `src/cljc/dao/postgraphics/uast.cljc`
- `T` = `test/dao/postgraphics/uast_test.cljc`
- `W` = `src/cljc/dao/postgraphics/world.cljc`

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| #1 P0 — Fold accumulator uniformity | **CLOSED** | U:1055–1077 restores the memo snapshot and re-infers a varying body under nonuniform accumulator assumptions. T:1290–1302 exercises the original bypass. | None. |
| #2 P0 — Fold initializer work | **CLOSED** | U:1331–1379 uses saturating arithmetic and accounts for initializer work independently of count. T:1303–1334 covers zero-count, nested and invoked initializers. | None. |
| #3 P0 — Policy limit bypass | **CLOSED** | U:600–612, 1523–1549 validates recognized keys and exact nonnegative integers before merging. T:1335–1357 covers NaN, infinity, nil and malformed inputs. | None. |
| #4 P0 — Stage substitution | **CLOSED** | U:1573–1584 validates the definition stage independently and rejects contradictory target stages. T:1384–1396 covers mismatches. | Preserve this check at backend integration. |
| #5 P0 — Bounded validation | **PARTIAL — OPEN** | U:509–534 filters non-map expression children. U:1201–1242 consequently skips malformed descendants. U:1443–1445 subsequently normalizes them. Confirmed bypass below. | Reject malformed child slots before filtering and bound all retained input data. |
| #6 P1 — Binary32 cast interval proof | **PARTIAL — OPEN** | U:698–726 quantizes proof endpoints, while U:2074–2091 still casts binary64 operands directly. JVM evaluation contradicted an admitted singleton interval. | Align discrete cast execution and proof semantics. |
| #7 P1 — Integer multiplication overflow | **CLOSED** | U:675–686, 751–756 checks interval products before multiplication. U:2094–2108, 2145 uses bounded 16-bit limbs. T:1418–1428 covers maximum-width products. | Confirm on non-JVM hosts. |
| #8 P1 — Invoked parameter types | **CLOSED** | U:2273–2281 binds argument types alongside values. T:1429–1438 covers integer division through invocation. | None. |
| #9 P1 — Floating modulo zero | **CLOSED** | U:2111–2120, 2151–2157 applies explicit zero-divisor refusal and floating floor modulo per lane. T:1439–1459 provides regressions. | Confirm host parity. |
| #10 P1 — Jolt reader ordering | **CLOSED BY INSPECTION** | U:28–32, 689–708, 1255, 1617–1648, 1816–1929 places Jolt-specific implementations before JVM alternatives. | Execute Jolt, CLJD and CLJS lanes before claiming four-runtime conformance. |
| #11 P1 — Boolean coercion | **CLOSED** | U:2125–2130 skips numeric conversion for logical operators. T:1460–1469 exercises boolean execution. | None. |
| #12 P1 — Primitive signature enforcement | **CLOSED for reported defects** | U:374–460 enforces arities, numeric component constraints and vector-only families. U:2159–2161 preserves integer absolute-value semantics. T:1470–1598 exercises the signature matrix. | Retain these tests during WGSL lowering. |
| #13 P1 — Integer vector lanes | **CLOSED** | U:182–196 validates each declared scalar lane. U:2254–2260 preserves integer combinations. T:1599–1611 covers invalid and valid lanes. | None. |
| #14 P1 — Host-shareable bool rejection | **CLOSED** | U:199–217, 253–259, 1293–1305 recursively excludes boolean storage and uniform types. T:1612–1627 covers nested arrays. | None. |
| #15 P1 — Malformed top-level definitions | **CLOSED for reported defects** | U:103–122 bounds array nesting. U:1523–1549 returns early on malformed containers. T:1628–1639 covers invalid envelopes. | Address remaining malformed descendants under #5. |
| #16 P2 — Inline-depth off by one | **CLOSED** | U:1107–1110 checks `>=` before entering another invocation. T:1640–1650 covers zero and one. | None. |
| #17 P2 — Signed-zero rounding | **PARTIAL** | U:1938–1955 correctly preserves negative zero from negative fractional inputs. T:1088–1096 verifies this. Literal `-0.0` still loses its sign through U:1443 and W:118–126. | Resolve the literal canonicalization boundary described below. |
| #18 P2 — Derivation validation | **PARTIAL — OPEN** | U:1749–1800 enforces segment addresses, closed keys and WGSL hash format, but U:1789, 1796 accepts arbitrary qualified keywords as policy and lowering digests. | Enforce canonical manifest and policy identities. |
| #19 P2 — Runtime parameter contracts | **CLOSED** | U:2339–2371, 2386–2389, 2406–2408 validates supplied types, array shapes and ranges and documents the backend contract. T:1651 onward covers runtime violations. | Enforce the same contract during backend integration. |
| #20 P3 — Direct digest assertions | **CLOSED** | T:1199–1231 compares digest values directly, checks 64 lowercase hex characters and tests manifest, attribute, target options and runtime parameter invariance. | None. |

**Disposition totals:** 15 closed, 1 closed by static inspection with runtime confirmation pending, and 4 partially resolved.

## 2. Outstanding actionable findings

### R2-01 — P0 | U:509–534, 1184–1198, 1201–1242, 1443–1445 | Malformed child values bypass validation depth and node accounting

The revised traversal correctly bounds ordinary expression trees and inline expansion. However, `slot` and `ordered-slot` silently omit children that are not maps.

`value-failures` verifies that a call's `:args` is a vector without requiring each element to be an expression map. An unused function is structurally traversed but receives no semantic inference, allowing malformed descendants to enter the normalized graph.

**Confirmed JVM counterexample:**

```clojure
(let [p (probe :f32 zero
               :functions
               {:f/unused
                {:params []
                 :body (call :neg
                             (nth (iterate vector 42) 60))}})]
  (select-keys
    (u/admit p {:limits {:max-nodes 3
                         :max-depth 2}})
    [:status :diagnostic]))
```

Observed:

```clojure
{:status :admitted}
```

A 60-level nested vector survives admission under a depth limit of two. Even `(call :neg 42)` in the unused function is admitted.

Subsequent normalization and content-address calculation process data that escaped the bounded expression traversal.

**Concrete fix**

- Require every expression-valued slot to contain a map.
- Require every ordered expression slot to be a vector of expression maps.
- Reject malformed children before filtering or enumerating them.
- Apply structural validation to every retained function, including unreachable functions.
- Bound descriptor and parameter collection sizes before unrestricted enumeration. U:1272–1283 and 1585–1602 still perform collection-wide operations outside the expression budget.

Add regressions for malformed single slots, ordered slots, unused functions and deeply nested non-expression values.

### R2-02 — P1 | U:711–726, 749–750, 2074–2091 | Binary32 cast proof disagrees with CPU evaluation

The original unsafe target index is correctly rejected by the new proof. A complementary counterexample exposes an inconsistency introduced by quantizing only the proof.

**Confirmed JVM counterexample:**

```clojure
(def idx
  (call :sub
        (call :i32 (lits 0.99999999 :f32))
        (lits 1 :i32)))
```

Admission of `(probe :i32 idx)` returned:

```clojure
{:status :admitted
 :range {:material/out [0 0]}}
```

Evaluation returned:

```clojure
{:outputs {:material/out -1}}
```

Used as an index into a length-one field:

```clojure
(probe :f32
       {:type :read
        :field :field/accumulator
        :index idx}
       :fields [(assoc accumulator-field :length 1)])
```

Admission succeeded. Evaluation with a correctly sized field raised:

```clojure
{:dao.postgraphics/refusal :index-out-of-range
 :detail {:index -1}}
```

The discrepancy is exact:

| Operation | Admission / binary32 | CPU / binary64 |
|---|---:|---:|
| Input | 1.0 | 0.99999999 |
| Cast to i32 | 1 | 0 |
| Subtract one | 0 | -1 |

This counterexample demonstrates an invalid CPU proof. The corresponding binary32 GPU index remains valid.

**Concrete fix:** Apply `f32-round` to float operands at the CPU's discrete integer cast boundary before clamping and truncation. Alternatively, compute an interval covering both execution models and reject dependent indexing when they disagree.

Add literal and parameter regressions for both `:i32` and `:u32`, including subtraction after conversion. Assert that evaluated discrete results lie within admitted intervals.

### R2-03 — P2 | U:1749–1800 | Policy and lowering provenance remain malleable

Segment validation and WGSL hash validation have improved considerably. However, `qualified-keyword?` establishes neither a digest namespace nor a digest representation.

**Confirmed JVM counterexample:**

```clojure
(u/derivation-record?
  (u/target-lowering-record
    {:parent (w/address {})
     :backend :software
     :lowering :garbage/placeholder
     :specialization (w/address {})}))
```

Observed:

```clojure
true
```

The equivalent issue exists for source admission's `:policy`.

The design at `docs/design/yang.postgraphics.wgsl.md:323,331` specifies policy and approved lowering manifest digests. T:1237–1244 still uses symbolic placeholders for both.

**Concrete fix:** Validate the canonical policy and lowering digest representation, including the expected namespace and digest payload. Keep manifest approval verification at the trusted policy boundary. Replace symbolic placeholders with actual digest fixtures and add wrong-namespace and malformed-digest rejection tests.

### R2-04 — P2 | U:1443–1445, 1938–1955; W:118–126 | Literal negative zero disappears before rounding

The revised rounding helper passes the original negative-half regression.

Independent JVM results:

| Input | Actual result |
|---|---:|
| `round(-0.5)` | `-0.0` |
| `round(-0.2)` | `-0.0` |
| `round(-0.0)` supplied as a parameter | `-0.0` |
| `round(-0.0)` supplied as a literal | `+0.0` |

The admitted literal graph contains:

```clojure
{:type :literal :value 0 :value-type :f32}
```

`world/normalize` canonicalizes integral floating inputs to exact integers, thereby losing the sign before the rounding helper executes.

**Concrete fix:** Establish an explicit policy for signed-zero literals consistent with canonical graph identity. Preserve the sign through a canonical typed representation where required, or document canonical positive-zero literals as an intentional exception and test that contract. Avoid changing global world normalization without reviewing its addressing invariants.

## 3. Additional review observations

### Static proof and work accounting

The accumulator fixpoint correctly rolls back optimistic memo entries. The revised aggregate work calculation includes initializer work, sibling folds, invoked functions and multiple outputs. Saturating arithmetic prevents large work calculations from overflowing before refusal.

No additional actionable findings in those paths.

### Specialization and layer boundaries

The specialization basis continues to include all four code-generating target options. The strengthened digest assertions address the original test weakness.

The namespace imports at U:25–32 introduce no upward `yang.*` dependency. Scheme math helpers are immutable namespace bindings, and proof accounting uses invocation-local state.

No additional actionable findings.

### Cross-runtime status

Jolt-specific reader branch ordering is now correct by inspection. The new Scheme math helpers, Dart `ByteData` conversion, CLJS `Math.fround`, exact multiplication and signed-zero handling warrant execution on the respective hosts.

I have not executed CLJS, CLJD or Jolt. The four-runtime acceptance gate in `docs/design/yang.postgraphics.wgsl.md:477` remains unverified.

## 4. Sign-off decision

| Gate | Decision |
|---|---|
| Original fold uniformity and work bypasses | PASS |
| Trusted limit and stage enforcement | PASS |
| Bounded ingress validation | **FAIL** |
| CPU and static interval agreement | **FAIL** |
| Arithmetic and operator regressions | PASS on JVM for covered cases |
| Signed-zero literal semantics | PARTIAL |
| Canonical specialization digest | PASS |
| Derivation provenance | PARTIAL |
| Frozen baseline preservation | PASS |
| Four-runtime verification | PENDING |

**Final disposition: BLOCKED.**

Return R2-01 through R2-04 to implementation. The validation bypass and contradictory cast proof independently prevent sign-off. Require their regression tests to pass alongside the existing 99-test combined suite, then complete cross-runtime verification before declaring the `wgsl-0` acceptance gate satisfied.
