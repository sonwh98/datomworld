Completed-GMT: 2026-12-28 18:59:33 GMT
Completed-Local: 2026-12-29 01:59:33 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2be04-13f9-7ac3-8e1c-34bfb4da7d1e

# wgsl-0 adversarial review

**Verdict: BLOCK Architect sign-off and merge to `master`.**

The implementation closes several original counterexamples, but admission remains unsound. Targeted JVM probes reproduced divergent derivative admission, aggregate work undercounting, policy bypass, stage substitution, arithmetic exceptions, and incorrect integer evaluation through `:invoke`.

The review was read-only against `feat/wgsl-0-uast-hardening`, HEAD `3ab8f67fe`. No files were edited. The orchestrator's reported passing suites do not cover the counterexamples below.

## Findings

File abbreviations used throughout the findings:

- `uast.cljc` = `src/cljc/dao/postgraphics/uast.cljc`
- `uast_test.cljc` = `test/dao/postgraphics/uast_test.cljc`

### P0 — Admission soundness and resource limits

**P0 | uast.cljc:857, 912–933 | Fold accumulator uniformity remains unsound across iterations | Compute a uniformity fixpoint or conservatively classify the accumulator as varying.**

The body is inferred once with `:acc-uniform` set exclusively from `:init`. The returned fold uniformity incorporates the body, but derivatives inside that body have already been approved.

A JVM probe admitted the following two-iteration fragment fold, with `heat` varying and `zero` uniform:

```clojure
(fold (lits 2 :i32)
      {:type :if
       :test (call :less {:type :fold/acc} (lits 0.5 :f32))
       :then heat
       :else (call :dpdx heat)})
```

Iteration zero assigns `heat` to the accumulator. Iteration one branches on varying data and executes a derivative in divergent control.

The current regression at `uast_test.cljc:902–925` exercises a varying initializer but misses the uniform-initializer/varying-body case.

Re-infer the body under the stabilized accumulator uniformity, ensuring the path-only memo at `uast.cljc:664–668` cannot reuse the optimistic proof.

**P0 | uast.cljc:1167–1170, 1879–1888 | Fold initializer work is completely omitted | Include initializer work exactly once, independently of the iteration count.**

The work calculation visits only the fold body. Evaluation always executes the initializer, including when the count is zero.

Confirmed JVM counterexample:

```clojure
(def bigf
  (fold (lits 64 :i32)
        (fold (lits 64 :i32) zero)))

(call :add bigf
      (assoc (fold (lits 0 :i32) zero)
             :init bigf))
```

Admission returned `:admitted` with `:work 4096`. Actual work is two independent 4096-iteration computations.

Use checked, saturating arithmetic equivalent to:

```clojure
(+ (work init)
   (* count (max 1 (work body))))
```

Add regressions covering expensive initializers, zero-count folds, nested initializers and invoked initializer functions.

**P0 | uast.cljc:541–553, 907–909, 1391–1395 | NaN disables the trusted work ceiling | Validate policy inputs before merging or comparing them.**

A JVM probe admitted two sibling 64×64 folds under:

```clojure
{:limits {:max-work ##NaN}}
```

The result had `:work 8192`. Comparisons against NaN do not enforce the ceiling. Supplying `nil` instead produced an uncaught `NullPointerException`.

Require recognized limit keys and exact, finite, nonnegative integer values within the local policy domain. Reject malformed options structurally before admission. Apply equivalent validation to all five limits.

The regression at `uast_test.cljc:1035–1039` tests ordinary numeric increases only.

**P0 | uast.cljc:1337–1338, 1352, 1238–1255 | Caller-selected stage can contradict the definition | Validate the definition stage independently and require equality with the trusted target role.**

Confirmed JVM counterexample:

```clojure
(u/admit
  (probe :f32 (call :dpdx zero) :stage :compute)
  {:stage :fragment})
```

Admission returned `:admitted`, with outer `:stage :fragment` and graph `:stage :compute`.

This bypasses derivative-stage enforcement and creates contradictory semantic and specialization identities. Reject stage mismatches before creating the proof context. The target stage must originate from trusted local policy.

**P0 | uast.cljc:448–453, 495–517, 669–672, 1045–1047, 1121–1123 | Validation is still unbounded after budget exhaustion | Use a single fail-fast traversal with a shared remaining budget.**

Multiple paths defeat §5.1 item 9:

- `ordered-slot` eagerly materializes every child.
- `tree-depth` traverses the complete width before `tree-count` runs.
- `tree-count` gives siblings independent budgets and checks their sum after all children have been processed.
- `infer` records complexity diagnostics but continues expanding expressions.
- `check-functions` performs another unrestricted traversal for cycle detection even after shape refusal.

An acyclic function graph with repeated invocations can therefore expand far beyond 4096 nodes during inference. A wide malformed expression can consume substantial memory before the first budget diagnostic.

Use a shared decrementing budget across outputs, functions and inline expansions. Abort immediately on exhaustion, bound child enumeration, and skip subsequent passes following structural failure.

### P1 — Static proofs, arithmetic and portability

**P1 | uast.cljc:698–700, 626–629, 714–723 | Binary64 float-to-integer range proofs can authorize an invalid binary32 index | Quantize to target precision before proving casts, or discard uncertain cast ranges.**

The following expression was admitted as a read into a length-one field:

```clojure
(call :i32 (lits 0.99999999 :f32))
```

Admission proves `[0 0]`. JVM binary32 conversion of `0.99999999` produces `1.0`, whose integer conversion is `1`, outside the field.

The binary64 oracle's visual tolerance cannot justify a discrete indexing proof. Model target rounding for literals and declared float ranges, including values adjacent to integer boundaries.

**P1 | uast.cljc:612–613, 1648–1658, 1732 | Integer multiplication overflows before modular reduction | Implement portable exact low-32-bit multiplication and overflow-safe interval transfer.**

Confirmed JVM counterexample:

```clojure
(call :mul
      (lits 4294967295 :u32)
      (lits 4294967295 :u32))
```

Admission throws `ArithmeticException: long overflow`. The required modular result is `1`.

The evaluator also multiplies before wrapping. CLJS binary64 multiplication loses low bits for sufficiently large operands. The existing `65536 × 65536` fixture at `uast_test.cljc:1104` does not expose either problem.

Use checked interval multiplication that drops uncertain proofs before overflowing. Use exact host arithmetic or bounded limb multiplication for evaluation.

**P1 | uast.cljc:1809–1813, 1842–1844, 1854–1858 | Invoked functions lose their parameter types during evaluation | Bind parameter values and parameter types together at every invocation.**

`expr-type` constructs an invocation-specific type environment, but `eval-node` passes the original environment into the invoked body.

A JVM probe admitted a function equivalent to:

```clojure
{:params [:fn/a]
 :body (call :div (param :fn/a) (lits 2 :i32))}
```

Invoking it with `7i` returned **3.5** despite the declared result being `:i32`.

This also affects modular arithmetic and float-versus-integer cast selection. Derive argument types in the caller environment and install them alongside the invoked parameter values.

**P1 | uast.cljc:789–800, 1738–1746 | Float modulo by zero escapes through host arithmetic | Guard zero divisors across float and integer scalar/vector signatures.**

Confirmed JVM counterexample:

```clojure
(call :mod (lits 1 :f32) zero)
```

Admission succeeds. Evaluation throws `ArithmeticException: Divide by zero` without a structured UAST refusal.

The floating path uses host `mod` directly on normalized operands. Implement the specified floating formula with explicit divisor checks and consistent per-lane refusal. Add positive and negative floating operands, fractional operands and zero-divisor fixtures.

**P1 | uast.cljc:1535–1545, 1082, 1241, 1377–1380 | Jolt reader branches are shadowed by earlier CLJ branches | Place `:jolt` before `:clj` and audit the selected host implementations.**

`docs/design/yin.repl-jolt-implementation.md:262–267` explicitly states that Jolt matches both `:jolt` and `:clj`, with the first matching branch winning.

Consequently, `mceil` selects `Math/ceil` instead of the newly introduced Scheme implementation. The added catch conditionals similarly select JVM `Throwable` first.

Related dependencies at `src/cljc/dao/postgraphics/math.cljc:130–142` select JVM floor and logarithm implementations. Verify these against actual Jolt host support. Exercise `double`, `long`, `mod`, `rem`, `quot`, and signed wrapping on all four runtimes. No new bitwise implementation was introduced in this diff.

**P1 | uast.cljc:1716–1717, 1594–1597, 1782–1784 | Boolean logical operators attempt numeric coercion | Delay float conversion until a numeric operator needs it.**

A JVM probe admitted `(call :not (lits true :bool))` and evaluation threw `ClassCastException` converting `Boolean` to `Number`.

The eager destructuring of `(map floats args)` occurs before dispatch. The new boolean output handling at `uast.cljc:1893–1912` cannot correct this earlier failure.

Add `:not`, `:and`, and `:or` execution tests alongside the comparison fixtures.

**P1 | uast.cljc:286–308, 359–372, 381–394, 1752–1760 | Primitive signatures still admit unsupported operation/type combinations | Define and enforce the complete operator-by-type matrix.**

A JVM probe admitted `(call :length zero)` and subsequently threw `IllegalArgumentException` while treating the scalar as a sequence.

Other exposed cases include scalar `:dot` and `:normalize`, integer `:mix`, and integer operations returning floating values. The special `:mix`, `:clamp` and `:step` branches also lack exact arity enforcement.

Restrict signatures to supported operand shapes and types. Validate arity before destructuring and test every admitted signature against its evaluator result type.

**P1 | uast.cljc:157–170, 742–765, 1841 | Integer vectors admit invalid components and lose integer representation during combination | Validate and preserve each vector component's declared type.**

The JVM accepted:

```clojure
(u/constant-valid?
  (constant :k/a [:vec :u32 2] [-1 0.5]))
```

Numeric vector validation checks finiteness independently of component type. `:combine` then converts all components to doubles, including integer components.

Recursively validate lanes against their scalar types and preserve exact integers in integer combinations.

**P1 | uast.cljc:78–85, 102–109, 209–215, 1126–1134 | Boolean types remain legal in host-shareable buffer descriptors | Introduce recursive host-shareable type validation.**

A JVM probe confirmed `field-valid?` accepts `[:vec :bool 2]`. Scalar bool fields and nested arrays of bool are likewise permitted.

This contradicts the expression-only documentation and the buffer restriction in `docs/design/yang.postgraphics.wgsl.md:377–382`. Reject these types in storage fields and uniform-buffer parameters while retaining boolean expression and output support.

**P1 | uast.cljc:1339–1349, 1371–1380 | Malformed top-level definitions escape structured refusal | Return immediately for invalid container shapes.**

`(u/admit 123)` produced `IllegalArgumentException: contains? not supported on type: java.lang.Long`.

The definition-map check records a diagnostic, then execution continues into `contains?` before the protected shape pass. Guard all structural operations with validated input shapes. Apply the same treatment to malformed limits and recursively nested array types.

### P2 — Conformance and provenance

**P2 | uast.cljc:949–951, 961 | Inline depth ceiling is off by one | Check the prospective inline depth.**

A JVM probe admitted one invocation under `{:limits {:max-inline-depth 0}}`. The current check compares the existing depth using `>` before incrementing it.

Reject when the current depth is already at the limit, or compare the incremented depth against the ceiling.

**P2 | uast.cljc:1556–1558, 1567–1577 | Ties-to-even rounding loses negative zero | Preserve the sign of zero for negative inputs rounding to zero.**

The JVM returned positive `0.0` for `round(-0.5)`. The floor helper also converts through a JVM `long` at `src/cljc/dao/postgraphics/math.cljc:130–134`, discarding signed zero.

Ordinary positive and negative half-integer ties are otherwise handled correctly. Add sign-sensitive assertions because ordinary numerical equality cannot distinguish the two zeros.

**P2 | uast.cljc:1487–1519; uast_test.cljc:1194–1207 | Derivation validation accepts meaningless addresses and hashes | Enforce canonical address and digest schemas.**

The following target record passed `derivation-record?` on the JVM:

```clojure
(u/target-lowering-record
  {:parent ""
   :backend :wgpu
   :lowering ""
   :specialization ""
   :wgsl-hash ""})
```

`address-like?` accepts arbitrary strings and qualified keywords. The WGSL hash check accepts any string. The test uses `"abc123"` and supplies the source AST address directly as the target parent.

Use `world/content-address?` from `src/cljc/dao/postgraphics/world.cljc:275–279` for segment addresses, validate policy and manifest identities according to their canonical schema, require 64 lowercase hexadecimal characters for WGSL SHA-256, and construct the target fixture from the actual source-admission record address. Reject incompatible extra record keys.

**P2 | uast.cljc:1825–1827, 1934–1948 | Evaluator trusts unvalidated runtime parameter values | Enforce declared parameter contracts at the evaluation boundary.**

Admission relies on parameter types, ranges, and uniformity at `uast.cljc:686–688, 1208–1213`. Evaluation checks only whether a parameter exists.

An out-of-range parameter can invalidate the admitted index proof or a nonnegative-base proof for `:pow`. Validate supplied values against declared types and ranges before evaluation, and specify the corresponding mandatory contract for backend binding preparation.

### P3 — Regression quality

**P3 | uast_test.cljc:1169–1191 | Specialization tests compare entire records instead of the digest itself | Compare `:digest` values directly.**

Changing `:basis` makes two specialization records unequal even if a future regression accidentally stops incorporating a target option into the digest.

The current implementation passed independent digest checks. Strengthen the suite to assert digest inequality for each changed option, manifest and attribute signature, digest equality for runtime parameter changes, and exact `[0-9a-f]{64}` formatting.

## Acceptance-gate assessment

| Requirement | Result |
|---|---|
| §5.1.1 Fold count ≤ field length | Pass |
| §5.1.2 Accumulator uniformity | **Fail** — iteration-dependent divergence |
| §5.1.3 Aggregate work | **Fail** — initializer omission |
| §5.1.4 Zero-count result interval | Pass |
| §5.1.5 Modular intervals and clamp | **Fail** — multiplication overflow and float-cast proof |
| §5.1.6 Unified fold-count proof | Pass — conservative literal/constant restriction |
| §5.1.7 Closed descriptor keys | Pass |
| §5.1.8 Trusted policy | **Fail** — NaN and stage substitution |
| §5.1.9 Bounded validation | **Fail** — unrestricted traversal remains |
| §5.1.10 Four-runtime portability | **Fail** — shadowed Jolt branches, execution pending |
| §6.5 Operator parity | **Fail** |
| §6.1 Specialization identity | Pass on JVM |
| §5.2 Derivation schemas | Partial — insufficient validation |
| Frozen baseline test files | Pass — unchanged tracked files |
| Layer boundaries and mutable state | Pass |

## Positive findings

- Fold length enforcement at `uast.cljc:903–905` closes the original over-length counterexample.
- Zero-count interval propagation at `uast.cljc:931–933` correctly selects the initializer.
- Disjoint clamp transfer at `uast.cljc:620–625` correctly clamps both endpoints. `within?` at `uast.cljc:565–568` explicitly rejects inverted intervals.
- Descriptor closure at `uast.cljc:177–226` is implemented consistently.
- Literal and typed-constant fold counts use compatible admission and accounting rules at `uast.cljc:890–897, 1147–1157`.
- `specialization-key` at `uast.cljc:1416–1430` preserves the historical basis when target options are absent. Independent JVM checks produced seven distinct 64-character lowercase-hex digests across the baseline and six target/manifest/signature changes. Runtime parameter changes preserved the baseline digest.
- The namespace requires at `uast.cljc:25–31` introduce no upward `yang.*` dependency. New internal helpers generally use `defn-` appropriately. Admission and work-accounting mutation remains invocation-local at `uast.cljc:1190–1199, 1227–1233, 1323–1326`. No hidden shared mutable state was identified.

## Verification and merge recommendation

I used the existing cached JVM test classpath for targeted counterexamples. I did not rerun the orchestrator's complete suite or lint, and did not execute CLJS, CLJD or Jolt. The latter three remain required verification gates after corrections.

**Return wgsl-0 to implementation.** Resolve the five P0 findings, the P1 correctness and portability defects, and the outstanding provenance requirements before Architect sign-off. Add the reproduced counterexamples to the regression suite and rerun all four runtime lanes with the frozen baselines unchanged.
