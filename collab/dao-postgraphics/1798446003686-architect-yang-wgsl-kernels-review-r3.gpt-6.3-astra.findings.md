Completed-GMT: 2026-12-28 08:20:44 GMT  
Completed-Local: 2026-12-28 15:20:44 Asia/Ho_Chi_Minh  
Coding-Agent: codex  
Session-ID: 01a2b938-6609-7671-aa59-eaefbad14c3d

# R3 focused architectural sign-off

**Final verdict: APPROVED**

Both R2 blockers and all seven R2 notes are satisfactorily resolved at the design level. No remaining architectural blocker prevents committing the documents or beginning the prescribed implementation sequence.

## Disposition table

**K** = `docs/design/yang.postgraphics.kernels.md`  
**W** = `docs/design/yang.wgsl.md`

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| **R2-B1** — Interval soundness and unified fold-count proof | **CLOSED** | K:77–78, 177, 245. Wrap-aware transfer or conservative proof loss, inverted-interval rejection, unified count evidence and regression fixtures are mandatory. | Implement and demonstrate in `kern-0`. |
| **R2-B2** — Binding compatibility and regression migration | **CLOSED** | K:119, 147–153, 245–246. Three manifest-selected binding realizations preserve existing interfaces. Baseline freezing and subsequent assertion migration are explicitly separated. | Preserve independent semantic and layout evidence in `kern-1`. |
| **R2-N1** — Digest representation | **CLOSED** | K:119, 245–246. Canonical lowercase hexadecimal with explicit byte-vector round-trip verification. | Implement conversion tests. |
| **R2-N2** — Grammar mismatches | **CLOSED** | K:153, 159, 176; W:74–75, 88, 101, 130. Typed declarations, boolean vectors, attributed returns, inferred vector constructors and empty-body handling are defined. | Exercise the `wgsl-1` grammar fixtures. |
| **R2-N3** — Expression-tree preservation | **CLOSED** | W:164–166, 267. Exact expression-tree preservation, right-nested arithmetic fixtures and deterministic exponent thresholds are explicit. | Verify byte identity across all four runtimes. |
| **R2-N4** — Derivation lifecycle | **CLOSED** | K:84–107. Immutable source-admission and target-lowering records preserve provenance independently of semantic cache identity. Software-only records omit WGSL hashes. | Verify retrieval after eviction and replay. |
| **R2-N5** — Software dependency direction | **CLOSED** | K:188–193, 247. Yang owns software composition, reusable mathematics moves to a neutral namespace, and `dao.engine` exclusively owns exact simulation. | Enforce the stated dependency boundary. |
| **R2-N6** — Dependency gate enforcement | **CLOSED** | W:267. Explicit namespace allowlist testing supplements dependency analysis. | Execute during `wgsl-1`. |
| **R2-N7** — Operator matrix completeness | **CLOSED** | K:167, 169–181, 245. Complete signature coverage is required, including integer division, overflow, symmetric casts, boolean vectors and unsupported combinations. | Publish and execute the conformance matrix in `kern-0` and `kern-1`. |

## Nonblocking implementation clarifications

Three details should be carried into implementation and documentation cleanup.

1. **Compute dispatch dimensionality — K:154.** The wrapper calculates `i = gid.x`. Enforce one-dimensional workgroups and dispatches (`Y = Z = 1`) for this realization, or introduce verified multidimensional linearization. This follows directly from the required disjoint-output-store invariant.

2. **Admission fixture expectations — K:77–78, 245.** A disjoint clamp must produce the sound interval `[5,5]` for the supplied example. Reject unsafe dependent indexing. A valid nonliteral singleton count may either receive consistent work accounting or be conservatively refused. The regression gate should distinguish these outcomes.

3. **Documentation consistency — K:48, 72.** The earlier diagram still associates exact-f32 with `uast/evaluate`, and the admission introduction retains the earlier defect count. The revised normative sections K:73–82, 189 and 247 establish the correct requirements.

These are localized clarifications. The normative architecture and ownership decisions are sufficiently explicit for implementation.

## Authorization

| Decision | Status |
|---|---|
| Commit `yang.postgraphics.kernels.md` | **APPROVED** |
| Commit `yang.wgsl.md` | **APPROVED** |
| Begin `kern-0` | **AUTHORIZED** |
| Proceed to `wgsl-1` after `kern-0` passes | **AUTHORIZED** |
| Subsequent slices | Governed by the agreed dependency DAG and acceptance gates |

The architecture preserves local execution authority, Universal AST retrievability, independent software interpretation, versioned binding custody, deterministic target emission and the existing `dao.stream` boundary.

**Architectural sign-off is complete.** Implementation acceptance remains contingent on the specified falsifiable gates.

Review was read-only and focused on the amended sections. No files were edited or runtime tests executed.
