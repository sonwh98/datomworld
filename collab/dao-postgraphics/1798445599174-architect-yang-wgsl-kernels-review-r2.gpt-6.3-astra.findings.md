Completed-GMT: 2026-12-28 08:14:40 GMT  
Completed-Local: 2026-12-28 15:14:40 Asia/Ho_Chi_Minh  
Coding-Agent: codex  
Session-ID: 01a2b938-6609-7671-aa59-eaefbad14c3d

# R2 architectural sign-off review

**Final architectural verdict: REJECTED WITH BLOCKERS**

The revised documents substantially improve the architecture. The governance boundary, independent interpretations, derivation provenance, compiler ownership and migration sequence are now coherent.

Two remaining blockers prevent unconditional sign-off. The first concerns static proof soundness under the newly specified integer arithmetic. The second concerns incompatible binding and regression-test preservation requirements.

Both are localized corrections. Neither requires reconsidering the overall architecture.

| Decision | Disposition |
|---|---|
| Commit both documents as approved designs | **No — resolve R2-B1 and R2-B2 first** |
| Authorize `kern-0` hardening work | **Yes**, incorporating the additional proof obligations below |
| Authorize `wgsl-1` implementation | **After `kern-0` passes**, consistent with the revised DAG |
| Authorize subsequent migration slices | Subject to their prerequisite gates |

## 1. Round 1 disposition

References below abbreviate `yang.postgraphics.kernels.md` as **K** and `yang.wgsl.md` as **W**. Line numbers refer to the revised documents.

### Original blockers

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| **B1 — Admission vs. execution authority** | **CLOSED** | K:58–69, 212–214, 229; W:46–49, 250–254. Local content verification, re-admission, trusted policy, binding authorization and rejection of peer target IR are explicit. | Implement the specified ingress and negative fixtures. |
| **B2 — Static proof soundness** | **PARTIALLY CLOSED** | K:71–80, 228 explicitly covers all four R1 counterexamples, closed descriptors, trusted limits and bounded validation. The revised integer semantics introduce an additional proof obligation. | Resolve **R2-B1** before accepting `kern-0`. |
| **B3 — Exact simulation parity** | **CLOSED** | K:27, 34, 168–172, 191, 230. Distinct visual and exact-f32 profiles preserve binary32 operation ordering, bitwise per-tick parity and upfront CPU selection. | Preserve the existing `dao.engine` reference and recovery behavior in implementation. |
| **B4 — Existing compiler inventory and consolidation** | **PARTIALLY CLOSED** | K:22–35, 201, 228–231. Both existing compiler paths and the actual software realization are now inventoried. The single governed lowering destination is correct. | Resolve the migration incompatibilities in **R2-B2**. |
| **B5 — Unitarity and provenance** | **CLOSED** | K:82–96, 194, 229, 233. The addressed derivation record preserves source identity separately from semantic deduplication and requires retrieval after eviction and replay. | Exercise original-source retrieval for equivalent frontend programs sharing one specialization. |

### Original high-severity findings

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| **H1 — Subsystem and layer placement** | **CLOSED AT DESIGN LEVEL** | W:31–43, 265; K:12, 32, 212–214. Repository layers and v11 roles are explicitly distinguished. | Register `yang.wgsl` in `wgsl-1`. The current `src/dev/subsystems.edn` does not yet contain that prefix. This is scheduled implementation work. |
| **H2 — Content-hash ownership and dependency cycle** | **CLOSED** | W:43–44, 146, 166, 251, 265–266. The generic emitter owns SHA-256 through Layer 0 primitives. Graphics source delegates downward. | Verify the dependency allowlist during `wgsl-1`. |
| **H3 — Lowering ownership and slice ordering** | **CLOSED** | K:114–130, 223–229; W:236–242, 260–268. `lower-wgsl` produces EDN, `compile-wgsl` composes the emitter, and `wgsl-4` is absorbed into `kern-1`. | No architectural change required. |
| **H4 — Specialization and pipeline identity** | **CLOSED WITH NOTE** | K:102–129, 228–229. All four identities are distinguished, including transfer, alpha mode, typed signatures and binding realization. | Specify the canonical digest representation and explicit conversion to the existing command field. See R2-N1. |
| **H5 — Operator-by-type parity** | **PARTIALLY CLOSED** | K:152–164, 228–230 covers the major identified mismatches. Integer wrap and vector boolean semantics require corresponding proof and grammar changes. | Resolve R2-B1 and R2-N2. Complete the supported operator matrix during hardening. |
| **H6 — Derivative policy and sampler custody** | **CLOSED** | K:67–68, 174–180, 217, 230. Local-only samplers, explicit implicit-LOD refusal and gated future quad evaluation are correctly specified. | Verify unsupported derivatives fail before committing a partially rendered frame. |
| **H7 — Color conversion ownership** | **CLOSED** | K:146–150, 216; W:238–242, 266–267. The semantic lowerer places conversions and the generic emitter resolves reachable dependencies. | Preserve hardware/manual transfer, alpha and interpolation coverage in fixtures. |
| **H8 — Complete `star3-4` contract** | **CLOSED** | K:190, 232 requires both contributor paths independently, sealed revisions, presented-revision mapping, lease retirement and HTML fallback. | Use all hit-mapping parameters and custody failure cases inherited from `dao.star.v3.md:199`. |

### Original medium-severity findings

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| **M1 — Grammar scope and completeness** | **CLOSED WITH NOTE** | W:53–134, 154–160. Versioned constructs, void functions, compute support and explicit deferrals are now specified. | Reconcile the two cross-document grammar mismatches in R2-N2. |
| **M2 — Invalid pilot examples** | **CLOSED** | W:172–226. Plain vector construction replaces the syntax-quote error. `sample_image` and nested member access now conform to the proposed forms. | Retain executable golden fixtures in `wgsl-2`. |
| **M3 — Cross-runtime canonicalization** | **CLOSED WITH NOTE** | W:57–61, 152–166, 265. Flattening contexts, deterministic helper ordering, numerical formatting and metadata ordering are explicit. | Clarify expression-tree preservation under minimal parentheses and qualified identifier mapping. See R2-N3. |
| **M4 — Semantic paint admission and MSDF boundary** | **CLOSED** | K:188, 215, 231. Profile-governed semantic paint references are explicit. Target-specific MSDF realization stays below semantics. | Implement the schema and negative fixtures in `kern-3`. |
| **M5 — sRGB harness and existing consumers** | **CLOSED** | W:229–232, 266–267. Existing string exports survive migration, formatting-sensitive parser changes are explicit, and numerical evidence must be preserved. | Apply the same migration discipline to the existing fragment specializer tests under R2-B2. |

**R1 summary:** 15 findings are closed or closed with implementation notes. Three remain partially closed through the two R2 blockers.

## 2. Remaining blockers

### R2-B1 — Static interval proofs must agree with the new arithmetic semantics

**Severity: BLOCKER**

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| Integer wrap, interval soundness and fold-count proof consistency | **OPEN** | K:71–80, 143, 158–161, 228; `src/cljc/dao/postgraphics/uast.cljc:485–521,737–783,984–1011` | Extend `kern-0` to require sound interval transfer under every admitted integer operation and one consistent fold-count proof. |

The R1 fold corrections are necessary and correctly specified. However, K:160 introduces explicit modular 32-bit arithmetic while the existing interval interpreter computes ordinary mathematical addition, subtraction and multiplication.

This creates a new disagreement between the proof interpreter and the execution interpreters.

Consider an unsigned integer parameter `x` whose verified range is `[4294967295, 4294967295]`, and the following index expression.

```clojure
1u - min(x + 1u, 1u)
```

The mathematical interval evaluator derives `0`. Under the proposed modular arithmetic, `x + 1u` wraps to `0`, producing index `1`.

A length-one field therefore admits an invalid index if the existing interval algorithm is retained.

There are two further concrete issues in the current implementation.

- **Invalid clamp intervals.** `uast.cljc:516–518` computes the intersection of intervals instead of applying clamp to both endpoints. Clamping `[-10,-10]` to `[5,10]` yields `[5,-10]` in the current proof calculation. `within?` does not reject inverted intervals.
- **Inconsistent fold-count interpretation.** `uast.cljc:741–755` accepts a proved singleton range, while `count-value` at lines 984–991 recognizes only literals and named constants. A singleton-valued parameter or expression can consequently reach a work calculation that does not understand its representation.

These issues affect v11 §2.1.2's static indexing and work guarantees.

**Required design amendment to `kern-0`:**

1. Every inferred interval must be a sound overapproximation under the actual declared execution semantics.
2. Reject inverted intervals.
3. Use wrap-aware interval transfer, or conservatively lose the proof and refuse any dependent indexing or loop bound.
4. Compute fold bounds and work from the same verified count representation.
5. Require regression fixtures for modular overflow, underflow, disjoint clamp intervals and nonliteral singleton counts.

A conservative refusal is sufficient for the first implementation. Sophisticated modular interval analysis can remain deferred.

### R2-B2 — Preservation of existing compiler contracts conflicts with the new lowering rules

**Severity: BLOCKER**

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| Existing layouts and regression tests cannot all be preserved under the unconditional new packing and emission rules | **OPEN** | K:33–34, 135–143, 228–231; W:162–164; `src/cljc/yang/postgraphics/wgpu.cljc:194–223`; `src/cljc/yang/postgraphics/wgpu/compute.cljc:49–114`; `test/yang/postgraphics/wgpu_test.cljc:15–104` | Define versioned binding realizations and an explicit migration contract for formatting-sensitive regression tests. |

The revised baseline audit correctly identifies the existing compilers. The remaining problem is the compatibility promise.

#### Binding layouts

| Existing behavior | Revised requirement | Conflict |
|---|---|---|
| The material specializer emits individual uniform bindings followed by fields. | K:136 requires one packed `UniformParams` at group 0, binding 0. | Multiple existing uniform bindings cannot retain their original layout under unconditional packing. |
| Existing advection binds source storage at `[0 0]`, destination storage at `[0 1]`, uniform parameters at `[0 2]` and wind storage at `[0 3]`. | K:136 fixes the uniform struct at `[0 0]`. | Applying the generic rule to the existing compute interface creates a binding collision. |
| Existing material layout follows the approved ordered binding interface. | K:137 orders bindings by printed qualified names. | Reordering can change existing binding indices. |

The new specialization basis already includes binding realization. That provides the appropriate solution.

Define explicit, approved binding realizations for the existing material interface, existing advection interface and new packed-uniform interface. Select them through the lowering manifest and include their identities in specialization.

#### Existing regression tests

`test/yang/postgraphics/wgpu_test.cljc` contains stronger textual assumptions than the revised design acknowledges.

- Lines 29–44 parse two-space-indented SSA assignments and a specific `5e-1f` representation.
- Lines 47–63 compare the complete generated fragment shader against an exact string.
- Lines 80–104 expect statically unrolled folds containing `field0[0]` and `field0[1]`.

W:164 specifies four-space indentation. K:143 specifies bounded `for` loops. The new emitter therefore cannot satisfy these existing textual assertions unchanged.

**Required correction:** freeze the current tests unchanged during `kern-0`, then explicitly migrate their formatting and lowering-shape assertions in `kern-1`. Preserve independent CPU result checking, approval rejection, binding identity, digest validity, bounds validation and source determinism.

This follows the migration treatment already established for `srgb_transfer_test.clj` in W:229–232.

## 3. Additional R2 findings

These are localized specification corrections. They do not independently block the architectural direction.

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| **R2-N1 — Canonical specialization digest representation** | **Minor required clarification** | K:102–110; `uast.cljc:1220–1222` returns a hexadecimal digest, `wgpu.cljc:95–96` returns a byte vector, and `dao/nao/wgpu/command.cljc:321` expects `hex?`. | Choose one canonical persistence/command representation, preferably lowercase hexadecimal. Make any byte-vector conversion explicit and test round-trip identity. Preserve the existing program content digest separately. |
| **R2-N2 — Cross-document grammar gaps** | **Minor required correction** | K:142 requires `[:var :rN T]` as an uninitialized declaration. W:99 assigns that three-element form initializer semantics. K:159 introduces `[:vec :bool n]`, while W:84–92 enumerates only numeric vector types. | Add an unambiguous typed, uninitialized local declaration and boolean vector types. Define boolean packing or typed refusal for host-shareable buffer interfaces. Document the attributed function-return form used at W:218. |
| **R2-N3 — Arithmetic tree preservation** | **Minor required clarification** | W:164 allows minimal parentheses for equal-precedence operators. Floating-point arithmetic is not associative. K:172 explicitly requires fixed evaluation order for exact simulation. | Preserve the EDN expression tree, including `a + (b + c)` and `a * (b * c)`. Add canonical formatting fixtures for right-nested operations and mixed operators. |
| **R2-N4 — Derivation record lifecycle** | **Implementation note** | K:83–96, 194, 229, 233. The frontend is described as attaching a derivation record before the final specialization and shader digest exist. | Produce immutable source-to-restricted provenance first. Append the target derivation after successful specialization and emission. Permit a software-only derivation without a fabricated WGSL digest. |
| **R2-N5 — Software dependency direction** | **Implementation note** | K:28, 35, 175–176 references CPU helpers currently housed in `yang.postgraphics.wgpu.scene`. | Extract reusable pure mathematics into a suitable neutral namespace or keep composition in Yang. Prevent `dao.postgraphics.raster` from acquiring an upward dependency on `yang.*`, and prevent software realization from requiring GPU command execution. |
| **R2-N6 — Dependency gate enforcement** | **Implementation note** | W:43, 265; `bin/analyze-deps.clj:1–10,139–198` provides general dependency and cycle analysis. | Add an explicit namespace allowlist assertion. A cycle-free dependency graph alone does not establish that the emitter imports only its four permitted dependencies. |
| **R2-N7 — Operator matrix completeness** | **Implementation note** | K:152–164 claims every operator is pinned. `uast.cljc:224–273,324–357,1341–1386` supports additional operator families including integer division, mixed vector/scalar operations and transcendental functions. | Enumerate supported signatures and refusal cases, including integer division, signed overflow, zero divisors and invalid scalar/vector combinations. Scope the no-`pow()` rule at K:150 explicitly to sRGB conversion, consistently with K:163 and 216. |

## 4. Confirmed architectural properties

| Property | R2 assessment |
|---|---|
| Axiom 1 — Everything is a Stream | **Pass.** The proposed composition preserves the existing command stream and introduces no additional ecosystem ABI. |
| Axiom 2 — Interpretation Creates Semantics | **Pass.** Independent software and GPU interpreters consume the same admitted semantic definition. |
| Axiom 3 — Code and State are Datoms | **Pass at design level.** Structured source, restricted graph and addressed derivation records satisfy the intended direction. |
| Unitarity | **Pass at design level.** Retrieval after cache eviction is now a falsifiable completion criterion. |
| No hidden global state | **Pass.** The proposed compiler is pure, with explicit policy, specialization and library inputs. |
| No implicit control flow | **Pass in principle.** Structured branches, bounded folds and explicit refusal are specified. R2-B1 governs the remaining proof obligations. |
| No host closures crossing `dao.stream` | **Pass.** Sampler custody is explicitly local. |
| No layer collapsing | **Pass in design.** Semantic admission, target lowering, target serialization and device execution have distinct owners. |
| ADR 0002 governance | **Pass in design.** Structural acceptance is explicitly separated from locally governed execution authority. |
| Independent software realization | **Pass**, subject to the dependency direction described in R2-N5. |
| Semantic GUI exclusion | **Pass.** Both target representations and pixel realization stay downstream of `dao.gui`. |
| sRGB handling | **Pass.** Explicit semantic conversion ownership and preserved numerical evidence are appropriate. |
| Four-runtime portability | **Appropriate gates specified.** Runtime evidence remains implementation work. |
| Wave 2 HDR restrictions | **Pass.** Tier 3 and tone-map migration are explicitly deferred. Frame-time measurement has a separate gate from W2 encoding. |

## 5. Slice authorization

The revised dependency sequence is coherent.

```text
kern-0
  ↓
wgsl-1
  ↓
wgsl-2
  ↓
kern-1  (includes wgsl-4)
  ├── kern-2
  └── wgsl-3
         ↓
       kern-3
         ↓
       kern-4
         ↓
       kern-5
```

Both `kern-2` and `wgsl-3` must settle successfully before `kern-3`.

### `kern-0`

**Authorized to begin.** The hardening work remains valuable under every viable resolution of the outstanding issues.

Its acceptance gate must include R2-B1's interval and count-proof cases. Freeze the existing fragment and compute tests before changing their implementation contracts.

### `wgsl-1`

**Architecturally authorized following successful `kern-0`.** Resolve the grammar ambiguities from R2-N2 and expression preservation from R2-N3 before freezing the emitter's golden fixtures.

The proposed generic emitter placement, dependency direction, hash ownership, structural validation boundary and cross-runtime determinism requirements are accepted.

### `kern-1` and subsequent migration

Resolve R2-B2 before refactoring the existing specializer. Require explicit evidence that approved binding realizations and independent regression behavior survive consolidation.

## Final ruling

**REJECTED WITH BLOCKERS for final design sign-off.**

The revised documents have resolved the major R1 architectural concerns. The remaining corrections are narrowly defined:

1. **Make static proofs sound under the newly declared arithmetic semantics.**
2. **Reconcile binding-layout preservation and existing regression evidence with the new emitter.**

After those amendments, the design is suitable for a focused sign-off review without reopening the overall architectural direction.

**Review scope:** Both revised documents were reread in full. Relevant existing admission, compiler, compute, hashing, command, regression-test and dependency-analysis contracts were cross-checked. This was a read-only architectural review. No repository files were edited, and no runtime, GPU or benchmark results are claimed.
