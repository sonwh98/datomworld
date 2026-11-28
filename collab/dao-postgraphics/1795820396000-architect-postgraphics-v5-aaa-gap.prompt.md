Created-GMT: 2026-11-27 22:59:56 GMT
Created-Local: 2026-11-28 05:59:56 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: author dao.postgraphics v5 gap-analysis design (AAA graphics gap)

Role: Lead System Architect

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-28 06:00 +07 | Status: active | Rationale: strongest architectural authoring on the flat codex subscription; glm lane out of credits (routing-status 2026-11-28 05:41)

## Task

The owner asked whether `dao.postgraphics` (v1-v4) can produce AAA-quality game graphics; the
assessed answer is no (Blinn-Phong forward rendering, no PBR/skinning/instancing/compute,
no post chain). Your job: author a NEW design document,
**`docs/design/dao.postgraphics.v5.md`**, that (a) performs a rigorous gap analysis from v1-v4
to modern AAA rendering, and (b) specifies a v5 vocabulary/slice plan that closes roughly HALF
that gap while preserving — or explicitly pricing in changes to — datom.world's determinism
model (Test 2 purity, plain-data `dao.stream` effects, freezing-publication law, byte-exact
cross-host lowering).

Read first:
- docs/design/dao.postgraphics.md, dao.postgraphics.v2.md, dao.postgraphics.v4.md (the v1-v4 contracts)
- docs/design/dao.postgraphics.wgpu.md (the r4 native terminal: ordered pass segments, binary
  cfg/cmd encoding, capabilities blob, subresource rules — v5 must layer onto this, not fork it)
- docs/design/datom.world.abi.md and docs/design/dao.stream.host-boundary.md (boundary laws)
- docs/design/datom.world.md (master architecture, invariants)
- src/cljc/dao/postgraphics/*.cljc (what actually exists today)

## Required content for dao.postgraphics.v5.md

1. **Gap analysis**: a table of AAA rendering capabilities vs v4 status vs v5 target, each
   marked: in-scope for v5 / explicitly deferred / incompatible with the determinism model.
   Cover at minimum: PBR (metallic-roughness, IBL), skeletal animation + skinning + blend
   shapes, GPU instancing, compute shaders, post-processing chain (tonemap/bloom/SSAO/DOF),
   MSAA, transparency/depth sorting, LOD, decals, particles, GI (any form), volumetrics.
2. **Vocabulary**: new v4-backward-compatible frame-program extensions (draw kinds, state,
   resources) as plain-data EDN — show concrete example maps. State what crosses `dao.stream`
   as effects vs stays pure in Jolt. Skin matrices, instance data, and animation sampling must
   respect the freezing-publication law (who freezes what, when).
3. **Determinism pricing**: for each v5 feature, state whether byte-exact cross-host lowering
   is preserved, degraded (specify how), or waived (e.g. compute passes, float-atomic ops).
   Be explicit where GPU nondeterminism enters and how the stream contract absorbs it
   (e.g. outcomes-as-events, presentation-only divergence).
4. **Native ABI impact**: what the 18-symbol jolt-wgpu ABI (r4, layout=1) needs — a v5
   layout=2 proposal: new symbols (compute dispatch? bind groups with storage read-write?),
   new cfg/cmd opcodes (InstancedDraw? SkinPush?), capabilities additions. Follow r4's
   conventions (frozen byte buffers, ordered pass segments, two-phase validation).
5. **Slice plan** with falsifiable acceptance gates (v5-0..v5-n), sequenced after W0-W5,
   each independently testable with the mock-handler pattern where possible.
6. **Performance posture**: what frame budgets remain realistic under the 1-in-flight,
   Jolt-authored command model; where v5 requires relaxing r4's `max-in-flight = 1` or the
   ≤2 ms encode budget, and the measured gate that justifies each relaxation.
7. **Open decisions & risks**.

Style: match the existing design docs (status line with date + authorities, tables, code
fences, EDN examples). Ground every claim in the r4 document's actual mechanisms; do not
invent infrastructure that contradicts it. Mark speculative items explicitly as Open.

Constraints:
- Create ONLY `docs/design/dao.postgraphics.v5.md`. Do not edit any other file.
- This is a design/proposal document (status: design/plan). It will be reviewed adversarially
  before any implementation; do not modify r4 or the v1-v4 contracts.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: the document outline, the gap table's in-scope/deferred/incompatible verdicts,
the determinism-pricing highlights, and what you could NOT ground (listed for reviewers).
