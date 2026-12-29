Completed-GMT: 2026-12-29 22:06:27 GMT
Completed-Local: 2026-12-30 05:06:27 +07
Coding-Agent: agy
Session-ID: 2532706b-b8ef-4997-9c5d-cef9a96a4137

All 20 Codex review findings (`#1–#20`) are fixed, verified, and passing with zero test failures/errors and zero `clj-kondo` warnings/errors.

### Syntax Fix & R4b Audit Highlights

- Fixed the unmatched `when` form in `admit` in [uast.cljc](file:///Users/sto/workspace/datomworld-wgsl-0/src/cljc/dao/postgraphics/uast.cljc) plus several residual bugs uncovered during full-file audit:
  - `admit` previously called `limits-valid?` on `nil` when `:limits` was omitted and evaluated `effective-limits` before validating `opts`/`definition` container shapes.
  - `primitive-type`'s special `:mix` branch bypassed `family-ops` `:only :f32`, `:step`/`:dot`/`:normalize`/`:length` still admitted integers, and integer `:abs` returned a float.
  - `safe-add`/`safe-mul`/`sat+`/`sat*` used non-portable `+'`/`*'` and an off-typo `safe-int-limit`.
  - `cast-range-to-int` skipped `f32-round` on large integral `:f32` literals; `:cljd` reader branches were shadowed by `:clj` in `f32-round`, `mceil`, and catch error extraction.
  - `derivation-record?` required `qualified-keyword?` for `:frontend :id` (rejecting canonical `:yang.clojure`) and used `re-matches` instead of portable character validation.
  - `shape-visit` / `check-functions` still did a second traversal via `nodes-of`/`walk` and scanned unbounded non-map `:args` vectors.
  - `the-cpu-evaluator-answers-the-fixture-samples` in [uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-0/test/dao/postgraphics/uast_test.cljc) fed out-of-range `-0.5`/`2.0` to `heat_ramp` (`:range [0 1]`); updated to assert both `:param-out-of-range` on bounded `heat_ramp` and exact clamped fixture outputs on the unbounded variant, and updated `(chain 9)` → `(chain 8)` with `(chain 9)` refused under the fixed `:max-inline-depth 8` ceiling.

### Status of All 20 Findings (`#1–#20`)

**P0 — Admission soundness and resource limits**
1. **Fold accumulator uniformity fixpoint — Fixed & tested:** Re-infers fold `:body` under `:acc-uniform false` with body memo snapshot rolled back when `:init` is uniform and `:body` is varying; regression `a-uniform-init-varying-body-fold-refuses-a-divergent-derivative` passes.
2. **Fold initializer work — Fixed & tested:** `expression-work` accounts `init` once via portable saturating arithmetic `sat+`/`sat*` (`(+ (work init) (* count (max 1 (work body))))`), even at `count = 0`; regressions cover expensive zero-count init, small zero-count init, nested initializers, and invoked initializer functions.
3. **Policy limit validation — Fixed & tested:** `admit` validates `opts` and `:limits` before `effective-limits` or proof context creation, rejecting `nil`, non-maps, `##NaN`, `##Inf`, floats, negatives, and unknown keys with `:limits-invalid`; valid integers remain capped at `policy-limits`.
4. **Stage mismatch refusal — Fixed & tested:** Definition `:stage` is validated independently and any mismatch with `:stage` in `opts` is refused structurally with `:stage-mismatch` before proof creation.
5. **Single fail-fast bounded validation traversal — Fixed & tested:** `ordered-slot` bounds input before filtering, `shape-visit` enforces O(1) vector-slot width checks and a shared decrementing budget across outputs and functions, collects `:invoke` targets in the same single pass (removing `walk`/`nodes-of`/`calls-in`), and skips remaining passes on structural failure; `infer` enforces its decrementing node budget across inline expansions. Regressions cover wide malformed `:args` (maps and non-maps) and exponential acyclic inline DAG blowup.

**P1 — Static proofs, arithmetic and portability**
6. **Binary32 float→int cast range proof — Fixed & tested:** `cast-range-to-int` quantizes `:f32` endpoints through portable `f32-round` before checking target bounds and truncating; regressions cover `0.99999999`, `-0.99999999`, `[0.0 0.99999999]` param range, and `2147483647` `:f32` boundary.
7. **Overflow-safe u32/i32 multiplication — Fixed & tested:** `safe-add`/`safe-mul`/`safe-neg` use overflow-free `integer/safe-native?` pre-checks (no `+'`/`*'`), and `mul32` computes exact low-32-bit products via 16-bit limbs; regressions cover `4294967295u * 4294967295u = 1u`, `2147483647i * 2147483647i = 1i`, and dropped overflow interval proofs.
8. **Bind parameter types on `:invoke` — Fixed & tested:** `eval-node` binds `:param-types` alongside `:params` on `:invoke`; regression verifies `7i / 2i -> 3`.
9. **Float `:mod` by zero — Fixed & tested:** `float-mod` implements `x - y * floor(x / y)` with explicit zero-divisor refusal `:division-by-zero` per lane; regressions cover scalar/vector float `:mod` by zero and signed/fractional float operands.
10. **Jolt (and CLJD) reader conditional ordering — Fixed:** Every `#?` / `#?@` in [uast.cljc](file:///Users/sto/workspace/datomworld-wgsl-0/src/cljc/dao/postgraphics/uast.cljc) orders `:jolt` before `:cljd` before `:clj` before `:cljs`, with Scheme math helpers under `:jolt` (avoiding `dao.postgraphics.math` JVM calls on Jolt) and `ByteData` `f32-round` under `:cljd`.
11. **Boolean logical ops — Fixed & tested:** `apply-primitive` skips float coercion for `:not`, `:and`, `:or`; execution tests cover all three.
12. **Complete primitive signature & arity enforcement — Fixed & tested:** Enforces exact arities before destructuring, restricts `:mix`, `:step`, `:dot`, `:normalize`, `:length` to `:f32` (and vector-only for `:dot`/`:normalize`/`:length`), and preserves exact integers in integer `:abs`; includes an admitted-signature vs. evaluator result-type conformance test across `:f32`, `:i32`, `:u32`, `:bool`, vectors, and matrices.
13. **Integer vector validation & `:combine` — Fixed & tested:** `value-fits-type?` validates every vector lane against its declared scalar type, and `:combine` preserves exact integers for integer vectors.
14. **Host-shareable buffer type validation — Fixed & tested:** Recursive `host-shareable-type?` rejects `:bool`, `[:vec :bool n]`, and nested arrays thereof in `:fields` and uniform `:inputs` while keeping boolean expressions and outputs legal.
15. **Malformed top-level input refusal — Fixed & tested:** Non-map definitions (`123`, `nil`, `[]`), non-map `opts`/limits, and deeply nested array types (bounded by `max-type-depth = 8`) return immediate structured refusals without throwing.

**P2 — Conformance and provenance**
16. **Off-by-one `:max-inline-depth` — Fixed & tested:** Checks `(>= (:inline-depth env) (:max-inline-depth limits))` before recursing; `:max-inline-depth 0` rejects any `:invoke`, `:max-inline-depth 1` admits 1, default `8` admits `(chain 8)` and rejects `(chain 9)`.
17. **Signed zero in `round(-0.5)` — Fixed & tested:** `floor-d` uses IEEE floating-point floor directly (no JVM `long` truncation) and `round-ties-even` preserves `-0.0` via `float/signed`; sign-sensitive assertions verify `round(-0.5)`, `round(-0.2)`, and `round(0.5)`.
18. **Strict `derivation-record?` validation — Fixed & tested:** Enforces closed per-kind key sets, `world/content-address?` for segment addresses, canonical `frontend-descriptor?` (`{:id kw :revision str}`), qualified keywords for `:policy`/`:lowering`, and portable 64-char lowercase hex `hex64?` for `:wgsl-hash` iff `:backend :wgpu`; tests construct target parent from `(w/address source)` and reject empty/short/extra-key records.
19. **Validate runtime parameter types and ranges in `evaluate` — Fixed & tested:** `check-param-value` validates supplied `:params` against declared types (including fixed arrays) and `:range` before evaluation (`:param-type-mismatch` / `:param-out-of-range`), and `evaluate`'s docstring documents the matching mandatory contract for backend binding preparation.

**P3 — Regression quality**
20. **Direct `:digest` assertions — Fixed & tested:** `the-specialization-key-folds-code-generating-target-options` compares `:digest` directly across all target options, manifest, attribute signature, and runtime param changes and asserts exact `[0-9a-f]{64}` format.

### Verification Commands & Results

- **Tests:**
  ```
  clj -M:test -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu-test -n dao.engine-test -n yang.postgraphics.catalog-test
  ```
  Result: `Ran 99 tests containing 2167 assertions. 0 failures, 0 errors.`
- **Lint:**
  ```
  clj -M:kondo --lint src/cljc/dao/postgraphics/uast.cljc test/dao/postgraphics/uast_test.cljc
  ```
  Result: `errors: 0, warnings: 0`

### Changed Files

- [uast.cljc](file:///Users/sto/workspace/datomworld-wgsl-0/src/cljc/dao/postgraphics/uast.cljc)
- [uast_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-0/test/dao/postgraphics/uast_test.cljc)

Frozen baselines (`wgpu_test.cljc`, `engine_test.cljc`, `catalog_test.cljc`) are untouched, nothing was committed or pushed, and the workspace is ready for resumed Codex adversarial review.
