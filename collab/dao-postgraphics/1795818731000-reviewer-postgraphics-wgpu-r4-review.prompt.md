Created-GMT: 2026-11-27 22:32:11 GMT
Created-Local: 2026-11-28 05:32:11 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: adversarial review of the restored r4 design (dao.postgraphics.wgpu)

Role: Review (adversarial flavor — full design conformance review)

Implementers:
- Model: gemini-4-argon-high | Assigned: 2026-11-28 05:32 +07 | Status: active | Rationale: reviewer independence (GLM authored the restoration; Gemini family is independent); argon quota reset 2026-11-28 00:07 +07 per routing-status; strongest architectural scrutiny on the flat agy subscription

## Context

`docs/design/dao.postgraphics.wgpu.md` is a r4 design whose §4–§10 were accidentally lost in a
truncated write and were RE-AUTHORED (restored) by a glm-5.3 delegate from: the surviving
§1–§3.1 (normative, byte-identical to pre-edit backup), and four prior feasibility-review
findings files. The restoration delegate's own report is
`collab/dao-postgraphics/1795817828000-architect-postgraphics-wgpu-r4-restore-r3-glm.stdout.log`
— read it LAST; it lists the decisions it took where the lost r3 text was unrecoverable.
Your job is adversarial: find defects, contradictions, and ungrounded claims. This is a
restoration first reviewed as a design second — both lenses matter.

Read first, in order:
1. docs/design/dao.postgraphics.wgpu.md (the restored r4, 476 lines)
2. The four prior findings files in collab/dao-postgraphics/:
   - 1795795157000-architect-postgraphics-wgpu-feasibility.gpt-6.1-sol.findings.md
   - 1795797511000-architect-postgraphics-wgpu-feasibility-r2.gpt-6.1-sol.findings.md
   - 1795795157000-vm-engineer-postgraphics-wgpu-feasibility.glm-5.3.findings.md
   - 1795797511000-vm-engineer-postgraphics-wgpu-feasibility-r2.glm-5.3.findings.md
3. Governing contracts as needed: docs/design/datom.world.abi.md, docs/design/dao.stream.host-boundary.md, docs/design/dao.postgraphics.v4.md, docs/design/yin.repl-jolt-implementation.md, build/tools/jolt/stdlib/jolt/ffi.clj, src/cljc/dao/postgraphics/*.cljc
4. The restoration delegate's report (last, as claimed-decisions to verify, not truth)

## Review requirements

A. **Restoration integrity**: Is every restored section consistent with §1–§3.1? Specifically
   verify the delegate's flagged decisions: (1) the 18-symbol arithmetic (14 original +
   attach_surface + query_capabilities... it added detach_surface and create_texture_view to
   reach 18 — is that grounded and complete? name any missing symbol the §1–§3.1 commitments
   require); (2) process-scoped last_error vs r2-VM's recommendation and the single-drain
   contract; (3) no generate_mipmaps symbol — mip generation purely as pass encodings under the
   overlapping-subresource rule; (4) the poll out-buffer addition; (5) fresh opcode/error-code/
   descriptor numbering — internally consistent? cross-references (§4↔§5↔§7) resolve?
B. **Findings closure**: For each High/finding in the four files, state closed / partially
   closed / NOT addressed with file:line evidence. The r2-architect's two r3-introduced Highs
   (subresource-overlap mipmap rule; freeze-gate sequencing) deserve special attention — does
   the restored text actually fix them?
C. **New defects**: any contradictions, unimplementable steps, boundary violations
   (Test 2, freezing-publication, plain-data-only stream), or sequencing gaps introduced by the
   restoration itself.
D. **Verdict**: ready for architectural sign-off / feasible with corrections / infeasible —
   with the specific corrections needed before sign-off.

Do not edit files. Static analysis and read-only probes only (the sandbox cannot run the JVM;
do not attempt test runs).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: severity | file:line | invariant/evidence | recommended correction; the
findings-closure matrix; and the verdict.
