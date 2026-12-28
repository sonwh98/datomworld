Completed-GMT: 2026-12-28 18:13:14 GMT  
Completed-Local: 2026-12-29 01:13:14 Asia/Ho_Chi_Minh  
Coding-Agent: codex  
Session-ID: 01a2b938-6609-7671-aa59-eaefbad14c3d

# Architectural consolidation review

**Final verdict: APPROVED WITH MINOR NOTES**

The consolidated `docs/design/yang.postgraphics.wgsl.md` preserves the approved R3 architecture, governance boundaries, provenance requirements and acceptance gates. The consolidation improves discoverability and removes the previous cross-document coordination burden.

**No architectural blockers remain.** Committing the unified specification and commencing `wgsl-0` are authorized.

## 1. Findings

All line references below refer to `docs/design/yang.postgraphics.wgsl.md` unless otherwise indicated.

| Severity | File:line | Invariant/evidence | Recommended correction |
|---|---|---|---|
| **MINOR** | `yang.postgraphics.wgsl.md:39–46` | The pipeline diagram routes every GPU path through `composer-flow`. `dao.postgraphics.v11.md:206` and `wgpu/compute.cljc:1–6` require independent compute compilation bypassing display composition. `composer_flow.cljc:681–682` correctly provides a shared single-writer arbiter for display and physics. | Distinguish the display composer from shared device arbitration. Show independent display and compute plans converging at the single-writer arbiter before device submission. |
| **MINOR** | `yang.postgraphics.wgsl.md:27–32,315,437` | The diagram routes direct canonical EDN through `yang.postgraphics.yin-to-uast`, although §5.2 explicitly supports direct EDN admission. The renamed namespace describes a Yin-specific projection. | Draw direct EDN entering local admission directly, alongside the output of `yin-to-uast`. Both paths produce source-admission provenance. |
| **MINOR** | `yang.postgraphics.wgsl.md:376,380` | The claim that fixed-size `array<T,N>` fields match `compute.cljc:51–54` is inaccurate. Existing advection storage bindings at `compute.cljc:61–64` use runtime-sized arrays. | Qualify the fixed-size rule for general admitted fields. Explicitly preserve runtime-sized storage arrays for `:advect-compute-v1` where required by its existing interface. Correct the source lines. |
| **MINOR** | `yang.postgraphics.wgsl.md:74,420` | The baseline strategy describes a per-pixel evaluator invoked by `dao.postgraphics.raster` and Yang. §7.2 correctly assigns composition to Yang and prohibits upward dependencies. | Align line 74 with §7.2 by stating that `yang.postgraphics.software` owns composition using neutral raster primitives and `uast/evaluate`. |
| **MINOR** | `yang.postgraphics.wgsl.md:89` | The CLJD hash dependency is described as `dart:crypto`. `src/cljc/dao/host/hash.cljc:16` imports `package:crypto/crypto.dart`. | Correct the package reference. |
| **MINOR** | `yang.postgraphics.wgsl.md:437,484` | `yang.scheme` is presented as an illustrative frontend, but no corresponding source namespace or registered subsystem was found. The repository contains `yang.clojure` and the `yang.python.antlr.*` family. | Use the existing Clojure and Python frontend implementations for the initial two-language gate, or explicitly label Scheme as a future candidate. |
| **MINOR** | `yang.postgraphics.wgsl.md:476` | The baseline-freeze gate refers to the `compute.cljc` test suite without identifying its actual test files. Existing compute coverage is found in `test/dao/engine_test.cljc` and `test/yang/postgraphics/catalog_test.cljc`. | Name both existing test files explicitly so implementers freeze the intended coverage. |

These findings concern diagram precision, interface documentation and repository references. The normative architecture remains intact.

## 2. R3 invariant preservation

| Architectural commitment | Disposition | Consolidated evidence |
|---|---|---|
| Axioms 1–3, pure data and explicit causality | **Preserved** | Lines 9–15, 49–59 |
| Local admission distinct from execution authority | **Preserved** | §1.4, lines 91–104 |
| Rejection of peer-supplied target IR and fabricated admission authority | **Preserved** | Lines 98–101, 461, 479 |
| Generic emitter independence and acyclic hash ownership | **Preserved** | §1.3, lines 84–89, 459, 477 |
| Closed WGSL grammar and explicit deferred features | **Preserved** | §§2.1–2.5 |
| Host-independent canonical formatting and expression-tree preservation | **Preserved** | §3, lines 220–225 |
| Six static-proof corrections and four ingress-hardening requirements | **Preserved** | §5.1, lines 299–310 |
| Universal AST retrieval and immutable two-stage provenance | **Preserved** | §5.2, lines 312–335, 484 |
| Four distinct identities and lowercase hexadecimal specialization digest | **Preserved** | §6.1, lines 341–351 |
| Manifest-selected binding realizations | **Preserved with minor clarification** | §6.3, lines 375–382 |
| Explicit semantic color-conversion ownership | **Preserved** | §6.4, lines 391–395 |
| Independent visual CPU interpretation and exact simulation ownership | **Preserved** | §§7.1–7.2, lines 415–421 |
| Local-only sampler custody and explicit derivative refusal | **Preserved** | Lines 103, 421–425, 480 |
| Semantic GUI and World negative contracts | **Preserved** | §§7.4, 9 |
| Both `star3-4` contributor paths and sealed-revision custody | **Preserved** | Lines 433, 483 |
| Wave 2 HDR Tier 3 deferral and independent frame-time gate | **Preserved** | §8, lines 446–449 |
| Existing `dao.nao.wgpu` host ABI | **Preserved** | Lines 349–351, 482 |

The separation between the two compiler stages survives consolidation. In particular, `yang.wgsl` remains a trusted generic target serializer. Semantic interpretation, admission and target policy retain their distinct owners.

## 3. Verification of the three R3 clarifications

| R3 clarification | Disposition | Evidence |
|---|---|---|
| One-dimensional compute dispatch | **CLOSED** | Line 382 explicitly requires `Y = Z = 1` for workgroups and dispatches using `gid.x`. |
| Correct disjoint-clamp and singleton-count expectations | **CLOSED** | Line 476 requires `[5,5]`, refusal of unsafe dependent indexing, and consistent work accounting or conservative refusal for singleton counts. |
| Diagram and defect-count consistency | **CLOSED** | Line 37 assigns standalone software evaluation to the visual profile. Lines 300–310 enumerate six proof defects and four ingress gaps. Line 417 reserves exact simulation for `dao.engine`. |

## 4. Namespace and subsystem verification

| Namespace | Repository layer | v11 role | Assessment |
|---|---:|---|---|
| `dao.postgraphics.uast` | 1 | Layer 1 semantic admission and reference evaluation | Correct |
| `yang.postgraphics.yin-to-uast` | 3 | Layer 2 restricted frontend projection | Correct |
| `yang.postgraphics.wgpu.uast` | 3 | Layer 2 GPU lowering | Correct |
| `yang.postgraphics.software` | 3 | Independent Layer 2 software realization | Correct |
| `yang.wgsl` | 3, planned registration | Layer 2 generic target emission | Correct |
| `yang.postgraphics.wgpu.composer-flow` | 3 | Live orchestration and device arbitration | Correct with diagram clarification |
| `dao.nao.wgpu` | 1 | Layer 3 device custody and execution | Correct |

The `yang.postgraphics.yin-to-uast` rename fits the existing longest-prefix registration at `src/dev/subsystems.edn:85–87`. Its conventional source path is:

```text
src/cljc/yang/postgraphics/yin_to_uast.cljc
```

No additional subsystem registration is necessary for that namespace. The independent `yang.wgsl` registration remains correctly assigned to `wgsl-1`.

The document title `yang.postgraphics.wgsl` functions as the unified specification name. It does not create an additional implementation namespace or competing emitter.

## 5. Unified slice DAG and acceptance gates

| Unified slice | Approved predecessor | Disposition |
|---|---|---|
| `wgsl-0` | `kern-0` | **Preserved**, including strengthened proof fixtures |
| `wgsl-1` | `wgsl-1` | **Preserved**, including explicit dependency allowlist |
| `wgsl-2` | `wgsl-2` | **Preserved**, including nine transfer combinations and exhaustive sRGB evidence |
| `wgsl-3` | `kern-1` + former `wgsl-4` | **Preserved**, including the prohibition on temporary raw-string emission |
| `wgsl-4` | `kern-2` | **Preserved**, including exact/visual ownership and pre-frame derivative refusal |
| `wgsl-5` | Former `wgsl-3` | **Preserved**, including binding sizes, variants and software-reference parity |
| `wgsl-6` | `kern-3` | **Preserved**, including semantic paint admission and compute migration |
| `wgsl-7` | `kern-4` | **Preserved**, including both contributor paths and custody |
| `wgsl-8` | `kern-5` | **Preserved**, including independent replay and Universal AST retrieval |

The dependency sequence at line 472 is coherent:

```text
wgsl-0 → wgsl-1 → wgsl-2 → wgsl-3
                               ├── wgsl-4 ──┐
                               └── wgsl-5 ──┤
                                            ▼
                                         wgsl-6
                                            ↓
                                         wgsl-7
                                            ↓
                                         wgsl-8
```

`wgsl-4` and `wgsl-5` may proceed independently after `wgsl-3`. Both must pass before `wgsl-6`.

The internal section references are consistent with the consolidated numbering. No stale `kern-*` slice identifiers, `kernel-front` namespace references or references to the retired design-document filenames were found. All explicit relative Markdown links in the consolidated document resolve to existing files.

## 6. Final authorization

| Decision | Status |
|---|---|
| Accept consolidation into `docs/design/yang.postgraphics.wgsl.md` | **APPROVED** |
| Commit the unified design specification | **AUTHORIZED** |
| Begin `wgsl-0` | **AUTHORIZED** |
| Proceed to `wgsl-1` after successful `wgsl-0` acceptance | **AUTHORIZED** |
| Subsequent implementation slices | Subject to §10 prerequisite and acceptance gates |

**Architectural sign-off: APPROVED WITH MINOR NOTES.**

The consolidation preserves the R3-approved design and removes unnecessary coordination between separate specifications. The minor corrections can be incorporated without another architectural review round.

Review scope was read-only. All 484 lines of the consolidated specification were reviewed, with targeted repository and cross-reference verification. No files were edited, and no implementation, GPU or runtime acceptance results are claimed.
