Completed-GMT: 2026-12-30 05:16:32 GMT
Completed-Local: 2026-12-30 12:16:32 ICT
Coding-Agent: codex
Session-ID: 01a2c3fa-4166-7c01-bd7c-a5b244418e76

# `wgsl-1` — R2 consensus follow-up

**Verdict: BLOCKED.**

All 15 original counterexamples have been addressed. Four additional adversarial probes exposed remaining validation defects, including a regression in decimal exponent handling and a bypass of the new stage-interface validator.

Reviewed branch `feat/wgsl-1-edn-emitter` at `a68039cf3655cbb1e7426d6c02dca9cf1b49a681`, including the uncommitted R2 implementation, tests and design amendments.

No files were edited.

## 1. Round 1b disposition

Line references below use `W` for `src/cljc/yang/wgsl.cljc`, `T` for `test/yang/wgsl_test.cljc`, and `D` for `docs/design/yang.postgraphics.wgsl.md`.

| ID | Original finding | Disposition | R2 evidence |
|---|---|---|---|
| P1-1 | Binary64 formatting and digest divergence | **Closed** | `W:109–171,179–205`, `T:221–250`. Shared `float-digits` conversion and pinned minimum-subnormal digest. |
| P1-2 | Template-list ambiguity across call arguments | **Closed** | `W:2624–2649,2665–2670,2735–2739`, `T:546–561`. Comparisons, shifts and nested logical expressions receive protection. |
| P1-3 | Runtime-array struct constructors in constants | **Closed** | `W:1984–2012,2347–2359`, `T:958–968`. Shared expression traversal checks typed, inferred and nested initializers. |
| P1-4 | Deferred `workgroupUniformLoad` accepted | **Closed** | `W:244–248,1433–1436`, `T:776–777`. Explicit deferred-target refusal. |
| P1-5 | Illegal compute-interface golden fixture | **Closed** | `W:401–409`, `T:391–403,425`. Vertex indices moved to a separate vertex entry point. Additional validator gaps are reported below. |
| P2-1 | Invalid suffix-only decimal spelling | **Closed** | `W:370–379`, `T:995–997`. Leading-zero suffix-only literals are rejected. New exponent regression reported below. |
| P2-2 | Arbitrary expressions emitted as statements | **Closed for original cases** | `W:1552–1560`, `T:847–852`. Non-call expressions are rejected. Must-use calls remain a separate gap. |
| P2-3 | Missing and repeated switch defaults | **Closed** | `W:1634–1677`, `T:854–872`. Counts individual defaults and rejects duplicate literal/identifier selectors. |
| P2-4 | Flattening promotes body maps into options | **Closed** | `W:574–599,658–667`, `T:826–833`. Original options position is preserved explicitly. |
| P2-5 | Undeclared named types | **Closed** | `W:1964–1981,2293,2333,2350,2370,2419`, `T:835–843`. Non-builtin type references resolve against declared structs. |
| P2-6 | Exponential repeated struct traversal | **Closed** | `W:2131–2219,2283–2286`, `T:667–685`. Immutable memoization eliminates the original diamond-graph expansion. |
| P2-7 | Strict namespace allowlist violation | **Closed** | `W:27–32`, `T:1022–1043`, `D:89,460,478`. Exact revised dependency set, with no direct platform imports. |
| P2-8 | Incorrect deferred-attribute diagnostic | **Closed** | `W:256–261,1123–1128,1147–1151`, `T:785–799`. Deferred attributes and `frag_depth` receive `:yang.wgsl/unknown-form`. |
| P2-9 | Missing complete source and digest goldens | **Closed** | `T:205–346`. Hard-coded complete source and SHA-256 fixtures cover the numerical, Clenshaw, mesh and compute examples. |
| P3-1 | Malformed reachable library name causes internal error | **Closed** | `W:1024–1040`, `T:1011–1013`. Identifier validation precedes `name`. |

**Original counterexample closure: 15/15.**

## 2. Additional actionable findings

### P1 | `src/cljc/yang/wgsl.cljc:316-327,356-386` | Exponent saturation bypasses finite-literal validation | Preserve the effective decimal exponent

R2 caps the absolute exponent at `10000` before accounting for fractional digit count. A sufficiently long mantissa can cancel this cap, making the validated value materially different from the emitted literal.

Independently reproduced on CLJ:

```clojure
(let [z (apply str (repeat 10000 "0"))
      s (str "0." z "1e10400f")]
  (wgsl/emit [:wgsl/module [:const :C [:f32-lit s]]]))
```

| Property | Observed |
|---|---|
| Actual decimal value | `1e399` |
| JVM `Float/parseFloat` | `##Inf` |
| R2 emitter | `:status :ok` |
| Diagnostics | `[]` |

The original string is emitted verbatim despite its overflowing value.

The inverse failure also reproduces:

```clojure
(let [s (str "1" (apply str (repeat 10040 "0"))
             "e-10040f")]
  (wgsl/emit [:wgsl/module [:const :C [:f32-lit s]]]))
```

This represents exactly `1.0`. R2 returns `:yang.wgsl/invalid-literal`.

The underlying Layer 0 implementation already accounts for significant digits and exponent scaling in `src/cljc/dao/host/float.cljc:405–438`. The information loss occurs before that implementation receives the exponent.

**Concrete fix:** Replace the fixed exponent cap with a bound derived from mantissa length plus a sufficient binary64 overflow/underflow margin, or preserve the exact exponent through the Layer 0 integer implementation. Add both counterexamples as portable regression tests.

This violates the mandatory finite-literal structural-validation gate in §3.

### P2 | `src/cljc/yang/wgsl.cljc:1874-1881,2430-2449` | Empty return-attribute map bypasses stage validation | Normalize return descriptors before interface inspection

Reproduced:

```clojure
[:wgsl/module
 [:struct :S [[:p :vec4f {:builtin :position}]]]
 [:fn :f [] [:S {}] {:stage :fragment}
  [:return [:call :S]]]]
```

R2 returns `:ok` and emits:

```wgsl
struct S {
    @builtin(position) p: vec4<f32>,
}
@fragment fn f() -> S {
    return S();
}
```

Replacing `[:S {}]` with `:S` correctly returns `:yang.wgsl/invalid-attribute`.

The two descriptors emit equivalent return syntax. Their validation results differ because the interface check only follows a struct when `ret` itself is a keyword.

The [WGSL built-in interface rules](https://www.w3.org/TR/WGSL/#builtin-inputs-outputs) prohibit `position` as a fragment-stage output.

**Concrete fix:** Decompose every return descriptor into its underlying type and attributes once. Validate named struct interfaces using that underlying type, including empty attribute wrappers. Reject incompatible outer attributes on struct descriptors.

### P2 | `src/cljc/yang/wgsl.cljc:2181-2219,2364-2416` | Duplicate builtins and compute locations pass entry-point validation | Track builtin uniqueness and stage-specific location legality

Two independent JVM probes returned `:ok`.

**Duplicate compute builtin**

```clojure
[:wgsl/module
 [:fn :f
  [[:a :vec3u {:builtin :global_invocation_id}]
   [:b :vec3u {:builtin :global_invocation_id}]]
  nil
  {:stage :compute :workgroup-size [1 1 1]}]]
```

**User-defined compute input**

```clojure
[:wgsl/module
 [:fn :f [[:a :f32 {:location 0}]]
  nil {:stage :compute :workgroup-size [1 1 1]}]]
```

The implementation accumulates `seen-locs` but has no equivalent cross-parameter `seen-builtins` state. Its builtin summary also collapses duplicates into a set. Location validation checks uniqueness without rejecting compute-stage user-defined inputs.

WGSL prohibits duplicate builtin inputs and disallows user-defined compute-stage inputs and outputs under [§13.3.1](https://www.w3.org/TR/WGSL/#shader-stage-inputs-and-outputs).

**Concrete fix:** Accumulate builtin names alongside locations across direct parameters and struct summaries. Preserve duplicate builtin information in summaries. Reject nonempty location interfaces on compute entry points.

### P2 | `src/cljc/yang/wgsl.cljc:1552-1560,2781-2782` | Constructor and must-use calls remain invalid expression statements | Distinguish statement-capable calls from value-producing constructors

R2 correctly rejects `[:expr 1.0]`. However, checking only that the operand starts with `:call` still allows illegal WGSL statements.

Reproduced:

```clojure
[:wgsl/module
 [:fn :f [] nil
  [:expr [:call :vec2 1.0 2.0]]]]
```

Result:

```wgsl
fn f() {
    vec2(1.0, 2.0);
}
```

The same issue occurs with `[:expr [:call :abs 1.0]]`.

WGSL constructors have `@must_use` semantics. Their results cannot be discarded through ordinary call statements. See the [WGSL constructor definitions](https://www.w3.org/TR/WGSL/#constructor-builtin-functions) and [must-use rules](https://www.w3.org/TR/WGSL/#must-use-attribute).

**Concrete fix:** Reject known constructors and must-use builtins in statement position, including `:for` initializers and steps. Alternatively, deliberately lower discarded value expressions into legal phony assignments where applicable. Preserve legitimate calls such as `textureStore`.

## 3. Independent verification

| Check | Result |
|---|---|
| Branch and baseline | Confirmed `feat/wgsl-1-edn-emitter` at `a68039cf3`. |
| JVM suite | **11 tests, 1,125 assertions, 0 failures, 0 errors.** Independently rerun using the cached classpath. |
| CLJS suite | **10 tests, 1,111 assertions, 0 failures, 0 errors.** Independently rerun using the compiled Node artifact and available sibling-workspace dependencies. |
| Binary32 rounding differential | **20,000 sampled binary64 bit patterns, zero finite-input rounding mismatches** against JVM binary32 conversion, including signed-zero comparison. |
| CLJD | Orchestrator-reported 10/10 passing. |
| Jolt | Orchestrator-reported 11 tests, 1,125 passing assertions. |
| Lint | Orchestrator-reported zero errors and warnings. |
| Dependency graph | Orchestrator-reported zero cycles, `Ca=0 Ce=4`. Source inspection confirms the revised allowlist. |
| Native Naga | **Unverified.** Standalone CLI unavailable. |
| Chrome WebGPU/Tint | **Unverified.** External validation remains outstanding. |

## 4. Security and architectural assessment

No new raw-WGSL injection path, forbidden namespace dependency, hidden mutable compiler state or reachable-library ordering regression was identified.

The shared `dao.host.float` migration resolves the original minimum-subnormal byte-identity discrepancy. Its pure binary32 conversion also passed the independent differential probe.

The exponent defect concerns numeric admission and invalid generated source. I found no evidence that it permits arbitrary WGSL text injection. The trusted-local governance boundary in §1.4 remains appropriate.

The memoized struct traversal addresses the original exponential expansion. The unconditional `O(V+E)` documentation deserves qualification because sorted traversal and growing location-set unions can incur additional costs, although I did not identify a recurrence of the original exponential defect.

## 5. Final sign-off

**BLOCKED — 15 original findings addressed, four additional actionable findings outstanding (1 P1, 3 P2).**

The minimum remaining work is to correct exponent saturation, normalize attributed struct returns, enforce entry-point builtin/location constraints, and close the must-use statement gap. Add portable regression fixtures for each and rerun the existing four-runtime gates.

Representative Naga and Chrome WebGPU validation remains external and unverified under `docs/design/yang.postgraphics.wgsl.md:478`.

**Read-only R2 review complete. No files modified.**
