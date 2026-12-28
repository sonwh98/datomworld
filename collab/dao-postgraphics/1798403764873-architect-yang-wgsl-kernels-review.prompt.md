Created-GMT: 2026-12-27 20:36:04 GMT
Created-Local: 2026-12-28 03:36:04 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Architectural Review of yang.postgraphics.kernels.md and yang.wgsl.md

Role: Lead System Architect

Implementers:
- Model: gpt-6.3-astra | Assigned: 2026-12-28 03:36:04 +07 | Status: active | Rationale: Standard Architect seat per routing-status.md; independent GPT family for cross-family architectural review

Perform a read-only architecture review of the two proposed design documents:
- `docs/design/yang.postgraphics.kernels.md`
- `docs/design/yang.wgsl.md`

Read first:
- `docs/design/datom.world.md`
- `docs/design/datom.world.abi.md`
- `docs/design/dao.postgraphics.v11.md` (§2.1.2, §2.2, §3.1, §3.2, §3.2.1, §6.1, §7, §9)
- `docs/design/dao.star.v3.md` (§2.4, §3, `star3-4`)
- `docs/design/adr/0002-share-governed-computation-not-data.md`
- `docs/design/yang.postgraphics.kernels.md`
- `docs/design/yang.wgsl.md`
- `src/dev/subsystems.edn`
- `src/cljc/dao/postgraphics/uast.cljc`
- `src/cljc/yang/postgraphics/wgpu/shaders/source.cljc`
- `src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc`
- `src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc`

Evaluate:
1. **Foundational axioms & invariants**: Axiom 1 (streams), Axiom 2 (interpretation creates semantics), Axiom 3 (code/state as datoms), unitarity (Universal AST never lost), no hidden global state, no implicit control flow, no layer collapsing, no host closures crossing `dao.stream`.
2. **Subsystem & layer boundaries**: Check the claimed layer numbers and placements (`yang.wgsl` as `src/cljc/yang/wgsl.cljc` vs `src/dev/subsystems.edn` layers and prefixes; `yang.postgraphics` Layer 3 vs "Layer 2" in `dao.postgraphics.v11.md`; `dao.postgraphics.uast` vs `yang.postgraphics.wgpu.uast` vs `yang.postgraphics.software` vs `dao.nao.wgpu` vs `dao.gui`). Flag any layer/namespace mismatch or dependency inversion.
3. **Coherence between the two documents**: Check whether `yang.postgraphics.kernels.md` and `yang.wgsl.md` agree on lowering ownership (`compile-wgsl` emitting WGSL directly vs emitting `yang.wgsl` EDN), `content-hash` ownership (avoiding circular deps between `yang.wgsl` and `yang.postgraphics.wgpu.shaders.source`), `:specialization-key` / pipeline identity, sRGB handling, and slice ordering (`kern-1` vs `wgsl-1..wgsl-4`).
4. **Security & admission boundary**: Untrusted peer/agent kernel admission via `dao.postgraphics.uast/admit`, negative contracts, derivative policy (`:software/quad-derivatives`), and whether `yang.wgsl` vs `dao.postgraphics.uast` boundaries are airtight.
5. **CLJ/CLJS/CLJD/Jolt portability, migration risk, malleability, and falsifiable completion criteria**: Check whether slice gates are genuinely falsifiable, whether Wave 1 / Wave 2 migration avoids breaking existing `v11.md` invariants, and whether `yang.postgraphics.kernel-front` aligns with `Yin` Universal AST and `Yang` frontend conventions.

Distinguish architectural defects from implementation gaps or intentionally deferred work. Do not edit files. Produce the complete deliverable without waiting for a human.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <leave as pending or omit if unknown; orchestrator records captured thread_id>

Then report:
`severity | file:line | invariant/evidence | recommended correction`
Also confirm the requested properties that passed review, and give a clear overall architectural verdict (approve / approve with required revisions / reject with blockers).
