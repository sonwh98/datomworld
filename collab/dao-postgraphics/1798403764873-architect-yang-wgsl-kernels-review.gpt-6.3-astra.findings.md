Completed-GMT: 2026-12-27 20:37:47 GMT  
Completed-Local: 2026-12-28 03:37:47 Asia/Ho_Chi_Minh  
Coding-Agent: codex  
Session-ID: 01a2b938-6609-7671-aa59-eaefbad14c3d

# Architectural review — `yang.postgraphics.kernels` and `yang.wgsl`

**Verdict: REJECT WITH BLOCKERS as currently specified.**

The architectural direction is sound. A restricted, inspectable semantic kernel language with independent software and GPU interpretations, backed by a structured WGSL emitter, fits datom.world's foundational commitments.

The proposals nevertheless rely on admission guarantees that the current implementation does not establish, omit existing competing compilation paths, and leave several ownership and identity contracts unresolved. These issues must be resolved before authorizing implementation against the proposed slice gates.

**Findings:** 5 blockers, 8 high-severity revisions, 5 medium-severity revisions.

## 1. Blocking architectural findings

| Severity | File:line | Invariant/evidence | Recommended correction |
|---|---|---|---|
| **BLOCKER B1** | `yang.wgsl.md:30–31`; `yang.postgraphics.kernels.md:61,141–143` | **Admission and authority are conflated.** The WGSL proposal describes kernels as safe to admit by content hash from untrusted peers. `uast.cljc:1157–1159` checks that the supplied identity is a qualified keyword. `:admitted` is itself ordinary reproducible data. Neither a hash nor that status establishes authorization, approved generator provenance, or permission to access resources. This conflicts with ADR 0002, ABI §3 and v11 §2.1.1. | Require local resolution and verification of definition content, locally trusted admission policy, semantic manifest, approved lowering manifest, role, signature, resource limits and binding authority. Re-admit untrusted definitions locally. Prohibit peer-supplied admission results and target EDN from serving as execution authority. |
| **BLOCKER B2** | `yang.postgraphics.kernels.md:22,96–106`; `uast.cljc:722–783,984–1011` | **The claimed static proof is unsound.** Fold admission checks the loop budget without checking `count ≤ field.length`. The accumulator is classified as uniformly varying across no invocations, even when initialized from a varying input. The work calculation takes the largest nested product and omits cumulative sibling/output work and invoked function expansion. A zero-count fold also inherits its body's range instead of its initializer's range. These invalidate reliance on the proof for indexing, derivative safety and bounded work. | Add a mandatory admission-hardening slice before kernel emission. Prove field bounds, accumulator uniformity and sound range propagation through iteration. Account for complete reachable work, including calls and outputs. Require negative regression fixtures for each case. |
| **BLOCKER B3** | `yang.postgraphics.kernels.md:22–23,129–133,151–155,177` | **Exact simulation semantics are incompatible with the proposed oracle.** `uast.cljc:1484–1488` specifies binary64 arithmetic. v11 §3.2.1 requires binary32 rounding after every operation, fixed ordering, no contraction and bitwise parity for exact mode. Existing `dao/engine.cljc:249,362–380` already implements an exact reference and upfront backend selection. `kern-2` tests only visual tolerance. | Define a distinct exact-f32 evaluation profile or retain the existing exact simulation interpreter. Require bitwise per-tick parity or select CPU before starting. Keep visual tolerance explicitly separate. Preserve checkpoint, recovery and revision-generation rules. |
| **BLOCKER B4** | `yang.postgraphics.kernels.md:23,149–156,178`; `yang.wgsl.md:181–186` | **The baseline audit misses two existing compilers.** `yang/postgraphics/wgpu.cljc:83–96,190–230` already specializes admitted fragment graphs, checks approval pins and emits WGSL. `yang/postgraphics/wgpu/compute.cljc:41–114` already emits advection WGSL and defines its bindings. The zero-direct-callers observation is accurate but insufficient to establish that these paths are absent. Wave 1 consequently risks introducing competing semantic, specialization and generation authorities. | Inventory both existing paths. Define which functions are refactored, replaced or retained. Preserve their approval checks, interface limits, binding layouts and existing tests. Route the applicable paths through one governed lowering implementation after parity gates. |
| **BLOCKER B5** | `yang.postgraphics.kernels.md:26–38,141–143,180`; `yang.wgsl.md:23–31,183–186` | **Unitarity stops at the normalized kernel graph.** The proposed polyglot pipeline promises equivalent normalized graphs and identical emitted WGSL without specifying how the originating Universal AST remains retrievable after normalization, inlining, specialization and target lowering. `uast.cljc:1046–1079` retains the normalized restricted graph and its address, excluding the original definition identity from that graph. The master architecture requires retrieval of the Universal AST wherever code is lowered. | Require an addressed derivation record linking the original Universal AST or canonical direct definition, frontend revision, restricted graph, admission policy, lowering manifest, specialization and emitted artifact. Keep source-specific provenance separate from reusable semantic cache identity. Add a retrieval test after cache eviction and independent replay. |

### Why B2 is a release blocker

The following cases are concrete consequences of the current code, established by static inspection.

| Counterexample | Present behavior | Required behavior |
|---|---|---|
| Fold twice over a field declared with length one | The fold budget check permits two iterations. The CPU evaluator checks bounds later at `uast.cljc:1436–1441`. | Reject statically before either backend receives the graph. |
| Branch on a varying fold accumulator and evaluate a derivative inside the branch | `:fold/acc` receives unconditional `true` uniformity at `uast.cljc:724`. | Propagate actual accumulator uniformity and reject divergent derivative use. |
| Two independent nested `64 × 64` folds | The maximum reported product can remain 4096 despite 8192 aggregate iterations. | Enforce the declared aggregate work budget. |
| Zero-iteration fold initialized with an out-of-bounds index, with a safe constant body | The proof uses the body's range at `uast.cljc:783`. The evaluator returns the initializer. | Prove the actual result range or refuse the subsequent indexed read. |

These are existing implementation defects. Their architectural significance arises because the new proposals explicitly depend on the stronger guarantees.

## 2. Required high-severity revisions

| Severity | File:line | Invariant/evidence | Recommended correction |
|---|---|---|---|
| **HIGH H1** | `yang.wgsl.md:5,195,205`; `src/dev/subsystems.edn:47–87` | `yang.wgsl` has no registered subsystem prefix. `yang.postgraphics` is repository Layer 3, while v11 calls its compiler role Layer 2. `dao.nao` is repository Layer 1 and v11 architectural Layer 3. | Explicitly distinguish repository dependency layers from v11 pipeline layers. Register `yang.wgsl` as a Layer 3 subsystem or place the emitter under `yang.postgraphics.wgpu.wgsl`. |
| **HIGH H2** | `yang.wgsl.md:105,118,122–175,205–206`; `yang.postgraphics.kernels.md:74,114` | The generic emitter depends on `shaders.source/content-hash`, while the source migration may require the emitter to produce the existing shared shader strings. This creates an avoidable dependency-cycle risk and couples generic serialization to a graphics suite. | Move exact UTF-8 SHA-256 calculation into the emitter or a neutral dependency shared by both namespaces. Keep the sRGB library in the graphics compiler. Require an acyclic dependency audit. |
| **HIGH H3** | `yang.postgraphics.kernels.md:61–77,111–114,176`; `yang.wgsl.md:183–186,205–208` | The public compiler contract and the internal lowering contract are ambiguous. `kern-1` delivers a WGSL-producing compiler, while `wgsl-4` subsequently changes how it emits WGSL. This permits a temporary duplicate emitter and unclear acceptance dependencies. | Specify `lower-wgsl` producing target EDN and `compile-wgsl` composing lowering with `yang.wgsl/emit`. Make the emitter and required helper library prerequisites of the first completed kernel compiler slice. |
| **HIGH H4** | `yang.postgraphics.kernels.md:64–75,113–114`; `uast.cljc:1203–1222`; `yang/postgraphics/wgpu.cljc:83–96` | `:output-transfer` affects emitted code but is absent from the current specialization basis. The two existing specialization implementations also return different digest representations, and the existing WGPU implementation validates a typed attribute signature. The proposed example supplies only attribute names. | Establish one canonical specialization basis and digest encoding. Include all code-generating options through explicit target specialization or a versioned manifest. Preserve signature validation. Feed the resulting digest into the existing `:specialization-digest` command field and retain complete pipeline identity. |
| **HIGH H5** | `yang.postgraphics.kernels.md:89–120`; `uast.cljc:148–163,324–357,1336–1389,1459–1476` | Fixing rounding and modulo leaves substantial semantic mismatches. Integer arithmetic currently passes through doubles, vector comparisons can produce vector results despite scalar boolean inference, and boolean outputs fail numeric finiteness checking. The proposed literal suffix descriptions also disagree with `yang.wgsl.md:85`. | Define an operator-by-type conformance matrix covering integer overflow, division, casts, negative and zero divisors, vector comparisons, boolean outputs, f32 conversion and exceptional values. Reject unsupported combinations before emission. Gate every admitted combination across CPU and target implementations. |
| **HIGH H6** | `yang.postgraphics.kernels.md:128–132,167,177`; `uast.cljc:1387–1389,1418–1423,1479–1495` | `evaluate` explicitly refuses derivative primitives and has no quad evaluator interface. Implicit-LOD sampling passes a missing LOD to a local sampler. The proposed opt-in mode does not define quad alignment, helper lanes, boundaries, intermediate derivatives or implicit sampling semantics. The supplied sampler is a host function. | Make derivative-free evaluation the initial portable profile. Explicitly reject implicit LOD without supported quad semantics. Define a separate gated quad interpreter with pinned semantics before advertising support. Construct sampler functions locally from validated data and keep them out of streams, manifests and portable caches. |
| **HIGH H7** | `yang.postgraphics.kernels.md:52,111,128,152,178`; `yang.wgsl.md:112,185` | Helper reachability cannot determine the semantic location of color conversions. The current mesh shader distinguishes hardware decoding from manual decoding, and `draw2d.cljc:103–114` distinguishes interpolation and premultiplication. Automatic conversion based only on domain transitions risks double decoding, encoded-space blending or premature HDR clipping. | Specify explicit input realization, working space, alpha convention, interpolation, tone mapping and output-transfer ownership. The kernel lowerer inserts the correct calls. The emitter only resolves dependencies. Require the complete transfer matrix and strict ramp probes. |
| **HIGH H8** | `yang.postgraphics.kernels.md:151–156,179`; `dao.star.v3.md:199` | `kern-4` permits a fragment kernel **or** a compute-generated buffer. `star3-4` requires both, including single-owner revision assembly and exact texel hit mapping. The proposed gate omits presentation revision correlation, lease retirement and uncertain submission handling. | Require both contributor paths independently. Add all `star3-4` hit-mapping variables, sealed-revision custody, delayed-reader recovery, explicit fallback and separate semantic/lowering manifest verification. |

## 3. Medium-severity revisions and implementation gaps

| Severity | File:line | Invariant/evidence | Recommended correction |
|---|---|---|---|
| **MEDIUM M1** | `yang.wgsl.md:31,39–93,205` | The advertised target coverage includes atomics, barriers and compute kernels. The documented grammar lacks a complete representation of those types and statement forms, including a clear void-function convention. | Publish a closed, versioned supported grammar. Explicitly defer advanced constructs until their grammar, validation and fixtures exist. |
| **MEDIUM M2** | `yang.wgsl.md:133–145,167–170` | The pilot is inconsistent with its grammar. The constant-term expression inside syntax quotation does not unquote `(nth series 0)`. `sample_image` receives an extra nested vector. The chained `:f :color :rgb` member form exceeds the documented member-access arity. | Correct the executable examples and make them golden fixtures for the grammar. Require all published examples to validate and compile. |
| **MEDIUM M3** | `yang.wgsl.md:37,111–118,205`; `yang.postgraphics.kernels.md:89,113` | Byte identity across four runtimes is asserted without fully specifying numeric rendering, ordered traversal, sorting dependencies, qualified-name mapping, collision resolution or ambiguous sequence flattening. | Define canonical formatting independently of host printing. Specify deterministic tie-breaking, declaration ordering, identifier generation, exact decimal handling and context-sensitive sequence splicing. Test randomized map construction and equivalent numeric representations. |
| **MEDIUM M4** | `yang.postgraphics.kernels.md:52,152,178`; `dao/postgraphics/world.cljc:1684–1696,1796` | The current `paint?` admits colors and linear, radial or conic gradients. A custom addressed `:fill` definition cannot currently enter through that schema. MSDF is also a realization choice excluded from Layer 1 by v11 §2.2. | Define a profile-governed semantic paint reference with closed inputs and observable meaning. Keep MSDF selection, atlas and halo realization inside Yang. Include schema admission and negative-contract fixtures in `kern-3`. |
| **MEDIUM M5** | `yang.wgsl.md:118,206–207`; `test/yang/postgraphics/wgpu/srgb_transfer_test.clj:470–501,606–654` | The unchanged sRGB test reads `source/srgb-functions` and parses exact textual formatting. Canonical parenthesization or removal of that exported string can break the test independently of numerical correctness. Other shader suites still consume the same source exports. | Preserve the shared generated-string interface during migration or explicitly migrate the evidence harness to inspect actual emitted modules. Preserve coefficient, recurrence, exhaustive binary32 and no-power checks. Test every remaining consumer before removing existing exports. |

## 4. Subsystem and ownership ruling

The proposed documents need two explicitly named coordinate systems. Their current use of “Layer 2” is correct within v11's pipeline vocabulary but insufficient for repository dependency enforcement.

| Namespace | Repository layer | Architectural responsibility | Ruling |
|---|---:|---|---|
| `dao.postgraphics.uast` | 1 | v11 Layer 1 restricted kernel definition, admission and pure reference semantics | Keep |
| `dao.gui` | 1 | Star Stage 2 semantic UI | Keep free of target kernel data |
| `yang.gui` | 1 | GUI lowering under the registered GUI subsystem | Keep independent of the new GPU emitter |
| `yang.postgraphics.kernel-front` | 3 | Restricted Universal AST projection and admission | Appropriate with provenance and catalog rules |
| `yang.postgraphics.wgpu.uast` | 3 | v11 Layer 2 target lowering | Appropriate |
| `yang.postgraphics.software` | 3 | Independent World and kernel interpreter | Appropriate |
| `yang.wgsl` | Unregistered | Target syntax construction and serialization | Registration or namespace relocation required |
| `dao.nao.wgpu` | 1 | v11 Layer 3 command custody and device execution | Keep free of semantic and Yang dependencies |

**Recommended placement:** retain `src/cljc/yang/wgsl.cljc` if the emitter is intended to be reusable outside Postgraphics. Register it as a repository Layer 3 subsystem with no dependency on `yang.postgraphics.*`.

The following dependency structure preserves that independence.

```text
Yang language frontends
         │
         ▼
yang.postgraphics.kernel-front
         │
         ▼
dao.postgraphics.uast
  ├── admitted graph ──► yang.postgraphics.software
  │
  └── admitted graph ──► yang.postgraphics.wgpu.uast
                                  │
                graphics library ─┤
                                  ▼
                              yang.wgsl
                                  │
                         WGSL + source digest
                                  │
                                  ▼
                    yang.postgraphics.wgpu
                                  │
                         dao.stream commands
                                  ▼
                            dao.nao.wgpu
```

The arrows above describe data flow. Source-level dependencies must continue pointing from consumers toward their permitted dependencies. In particular, `dao.postgraphics.uast` must never require either Yang branch, and `dao.nao.wgpu` must never require a Yang compiler.

## 5. Security and admission boundary

**Current assessment: insufficient for untrusted kernel ingress.**

The distinction between restricted semantic UAST and full-power target EDN is correct. It becomes enforceable only when the design specifies who may construct each representation and under which authority.

| Input | Permitted treatment |
|---|---|
| Peer-supplied definition address | Resolve canonical content and verify identity under local policy. |
| Peer-supplied restricted graph | Perform local structural and semantic admission against locally selected limits. |
| Peer-supplied `{:status :admitted ...}` | Treat as untrusted data. Reconstruct admission evidence locally. |
| Peer-supplied `yang.wgsl` EDN or WGSL text | Reject from the portable kernel contributor path. |
| Locally approved built-in shader generator | Permit structured target EDN under the trusted generator policy. |
| Runtime texture or field reference | Resolve authorized immutable revisions and validate actual dimensions, ranges and formats. |
| Host sampler function | Construct and retain locally behind the software interpreter. |
| Compiled shader or GPU handle | Keep within the authorized local compilation and device custody domain. |

Additional admission hardening is necessary:

- `uast.cljc:166–191` validates required constant, field and texture properties without closing their key sets. Nested extension payloads require explicit exclusion tests under v11 §2.2.
- `uast.cljc:1128,1147` permits caller-supplied limits and stage selection. Establish trusted policy ownership and require consistency with the verified definition and target role.
- `uast.cljc:891–926` continues traversing after recording excess depth or complexity. Bound validation work itself and return structured refusals for malformed or oversized inputs.
- `uast.cljc:963–971,1017–1028` uses declared ranges and uniformity as proof assumptions. Verify runtime bindings against those assumptions before execution.

ADR 0002 also requires controlled execution to enforce capabilities, bounded output and accountable derivation. This proposal can reuse existing governance mechanisms. It should avoid claiming that structural kernel admission alone achieves that security model.

## 6. Pipeline identity and canonicalization

Four identities should remain distinct.

| Identity | Owner | Contents |
|---|---|---|
| Semantic definition | `dao.postgraphics` | Canonical definition and restricted graph content |
| Specialization | Governed Yang lowering using the shared specialization operation | Graph, approved manifest, entry, stage, typed attribute signature, precision, uniformity, features, typed constants and code-generating variants |
| Shader source | `yang.wgsl` or neutral digest utility | Lowercase SHA-256 of exact emitted UTF-8 bytes |
| Device pipeline | `dao.nao.wgpu` | Shader digests, specialization digest, layouts, bindings, entry points, formats and complete pipeline state |

The existing `dao.nao.wgpu` command vocabulary already supports `:specialization-digest` at `command.cljc:321`. The boundary incorporates it into pipeline identity at `boundary.cljc:542–544`.

**No host ABI extension is justified.**

The acceptance suite must establish both positive and negative cache behavior:

- Identical normalized definitions and target bases reuse the same specialization.
- Changes to output transfer, approved generator revision, attribute signature, typed constants or binding realization invalidate affected artifacts.
- Runtime parameter and field-value changes preserve specialization when their declared interfaces remain fixed.
- Pipeline format and blend changes invalidate the pipeline even when WGSL bytes remain identical.
- A stale specialization or mismatched manifest is rejected before submission.

## 7. Migration and falsifiability

### Existing slice assessment

| Slice | Assessment | Required improvement |
|---|---|---|
| `wgsl-1` | Partially falsifiable | Close the grammar, pin canonicalization, resolve namespace and hash ownership, and validate representative modules on actual WGSL validators. |
| `wgsl-2` | Falsifiable with migration risk | Exercise all nine target/image combinations, preserve transfer accuracy and verify existing source consumers. |
| `wgsl-3` | Generally sound | Include all entry points, premultiplication variants, target variants, layout offsets and software-reference evidence. |
| `wgsl-4` | Dependency conflict | Merge its integration contract into `kern-1` or establish it as an explicit prerequisite. |
| `kern-1` | Blocked | Require sound admission, the shared emitter, existing-specializer migration, typed numerical conformance and stale-cache negatives. |
| `kern-2` | Incomplete | Separate visual and exact modes. Test explicit and implicit derivatives, unsupported profiles and all relevant runtime lanes. |
| `kern-3` | Incomplete | Include World schema admission, approval pins, coverage refusal, existing compiler replacement and declared SDR fixture tiers. |
| `kern-4` | Insufficient for `star3-4` | Require both contributor branches, custody, exact presented-revision hit mapping and HTML fallback. |
| `kern-5` | Useful but underspecified | Pin frontend revisions and normalization rules. Verify independent Universal AST retrieval, unsupported syntax refusal and equivalent output. |

### Recommended dependency order

1. **Admission and baseline audit** — resolve B1–B5, freeze existing fragment and compute evidence, establish provenance and numerical profiles.
2. **`wgsl-1`** — land the registered, independently testable emitter and canonical digest owner.
3. **`wgsl-2`** — migrate the sRGB library and mesh-unlit pilot while preserving all existing consumers.
4. **`kern-1` + `wgsl-4`** — deliver one governed UAST-to-target-EDN-to-WGSL compiler.
5. **`kern-2`** — establish independent software semantics and numerical evidence.
6. **`wgsl-3` and `kern-3`** — migrate built-in 2D generation and integrate semantic contributor hooks under separate regression gates.
7. **`kern-4`** — complete the full `star3-4` contract.
8. **`kern-5`** — prove polyglot authoring, provenance and common admission.
9. **Wave 2** — selectively replace built-in mathematical implementations after their individual release gates pass.

`wgsl-3` has no inherent dependency on completed polyglot authoring. It may proceed independently once its emitter and library dependencies are settled.

### Wave 2 release restriction

`yang.postgraphics.kernels.md:156` proposes migrating post/tone operators where SDR/HDR parity passes.

However, `dao.postgraphics.v11.md:540` explicitly leaves **HDR Tier 3 unratified and prohibits qualifying runs until its bounds are pinned**. Tone mapping and multipass HDR effects therefore remain deferred.

The W2 gate at `v11.md:534` measures command encoding through final contiguous bytes. It cannot independently establish shader performance or frame-time nonregression. Pin a separate workload, hardware, warmup, measurement distribution and frame-time regression threshold before declaring a built-in replacement complete.

## 8. Foundational properties that pass review

| Property | Assessment |
|---|---|
| **Axiom 1 — Everything is a Stream** | **Pass in direction.** Pure compiler functions are valid interpreter components. Neither proposal requires a second portable I/O ABI. Driver ownership of publication, settlement and refusal remains necessary. |
| **Axiom 2 — Interpretation Creates Semantics** | **Pass.** One admitted graph interpreted independently by software and WGPU is a strong application of this axiom. |
| **Axiom 3 — Code and State are Datoms** | **Partial pass.** Structured kernel and target representations support inspection and derivation. Universal AST retrieval and provenance require B5. |
| **Unitarity** | **Blocked.** The source-to-derived retrieval chain is unspecified. |
| **No hidden global state** | **Pass in design.** Explicit inputs, immutable manifests and deterministic generation are compatible with the invariant. Local implementation scratch is acceptable when it does not escape. |
| **No implicit control flow** | **Conditional pass.** Structured conditionals, bounded folds and explicit refusal are appropriate. Pure branchless selection requires proof that eager evaluation preserves semantics. |
| **No interpretation/execution collapse** | **Pass.** The intended separation of admission, lowering, software interpretation and device execution is appropriate. |
| **No host closures crossing `dao.stream`** | **Conditional pass.** The target EDN prohibition is correct. The software sampler boundary requires explicit local-only custody. |
| **Independent software realization** | **Pass.** The software branch consumes the semantic graph directly and has no proposed dependency on WGPU command streams. |
| **GUI negative contract** | **Pass in direction.** Downstream binding to semantic surface slots preserves GUI independence. The full `star3-4` evidence gate remains incomplete. |
| **sRGB mathematical approach** | **Pass.** Preserving the existing piecewise Chebyshev/Clenshaw implementation and its numerical bounds is appropriate. Conversion placement requires H7. |
| **Malleability** | **Pass in direction.** Shared structured emission, composable helper declarations and incremental migration reduce duplication. A generic emitter must remain independent of graphics-specific policy. |
| **CLJ/CLJS/CLJD/Jolt portability** | **Unproven.** The proposed four-runtime gates are valuable. The existing `uast.cljc:1236–1240` ceiling implementation enumerates CLJ, CLJS and CLJD without an explicit Jolt branch. Actual compilation and numerical replay are required. |

## 9. Intentionally deferred work

The following omissions are acceptable if explicitly scoped as deferred:

- Full-power WGSL grammar beyond the constructs needed by approved initial generators.
- Software quad derivatives, provided unsupported definitions receive explicit refusal.
- Arbitrary user-code compilation, consistent with v11 §2.1.2.
- Complete migration of mesh, media, cascades, depth and post-processing shader suites.
- HDR Tier 3 and tone-map qualification pending ratified parity bounds.
- A complete new capability implementation, provided existing governance is required at ingress.
- Polyglot frontend coverage beyond the two pinned languages required for the initial equivalence demonstration.

These do not independently justify rejection.

## Final architectural decision

**Reject with blockers. Retain the proposed architectural direction and revise both documents together.**

The minimum approval conditions are:

1. Establish sound, locally governed kernel admission.
2. Preserve retrievable Universal AST and derivation provenance.
3. Reconcile the existing fragment and advection compilers with the proposed unified path.
4. Separate exact simulation semantics from visual reference semantics.
5. Establish one registered WGSL emitter, one source-hash owner and one canonical specialization contract.
6. Strengthen the migration and contributor gates to preserve v11 and `star3-4` requirements.

Once these conditions are incorporated, the architecture is a credible candidate for approval and incremental implementation.

**Review scope:** Read-only inspection of the requested documents and source files, supplemented by the existing World schema, WGPU specializer, compute implementation, engine parity logic, frontend catalog and sRGB tests. No files were edited. No runtime tests, GPU validation or benchmarks were executed. The implementation findings are based on static inspection.
