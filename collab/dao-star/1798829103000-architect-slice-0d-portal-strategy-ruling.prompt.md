Created-GMT: 2027-01-01 18:47:00 GMT
Created-Local: 2027-01-02 01:47:00 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: Slice 0D portal strategy ruling (offscreen composite vs full-viewport restriction)
Role: Lead System Architect
Implementers:
- Model: gemini-4-neon-high (agy) | Assigned: 2027-01-02 01:47:00 +07 | Status: active | Rationale: moderate architectural ruling per docs/agents/routing-status.md routing table; keeps the shared codex pool reserved for the Slice 0D adversarial review round.

You are issuing a binding architectural ruling for **Slice 0D** of the Earth/Moon → Unified `dao.star` v3 track in `/Users/sto/workspace/datomworld` (read-only task: read files, issue the ruling; write nothing).

Read first:
- `collab/dao-star/1798829103000-orchestrator-slice-0d-wgpu-baseline-survey.glm-5.3-flash.findings.md` (fresh baseline survey: what exists vs missing, file:line citations)
- `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md` — governing R7 plan, esp. §5 Slice 0D row and §7 Gate 4 row

## The question

The R7 plan (§5, Slice 0D) says the Layer 2 GPU work must deliver:

> "isolated offscreen color+depth portal clear composited in painter order (**or** full-viewport root portal restriction refusing unsupported interleavings pre-submission)"

i.e. two plan-sanctioned options for the portal execution story:

- **Option A (offscreen composite)**: render each portal's World scene into an isolated offscreen color+depth attachment with its own clear, then composite results onto the root target in painter order; HUD overlays composite above portals.
- **Option B (full-viewport restriction)**: restrict root portals to full-viewport, refuse unsupported interleavings pre-submission, no offscreen intermediate.

## Tension you must resolve

Gate 4's exit criteria (§7) require ALL of:
1. "Outside-portal sentinel untouched" — implies a render target region outside a portal extent that must remain untouched (the portal pass must not overwrite it).
2. "Overlapping HUD composites above portal".
3. "**Multi-portal ordering** verified".
4. "Pre-submission refusal of unsupported interleavings".

Under Option B (full-viewport-only root portals), criteria 1 and 3 appear hard to express: a full-viewport portal leaves nothing outside-portal on the same target, and two full-viewport portals overlapping on one target are exactly the interleaving B refuses — so what does "multi-portal ordering verified" then prove? Survey facts to weigh (see findings file for citations): the UI lowering already produces portal plan nodes with a unique `isolation-key` (draw2d.cljc:4728-4769, no consumer); `gui_composition_test.cljc:1441-1475` already asserts two-portal + HUD sibling ordering at plan level; no offscreen pass emission or portal clear/composite executor exists anywhere yet.

Also weigh forward compatibility: Slice 2 (browser `earth_moon_web.cljs`) mounts the canonical snapshot whose `:gui/viewport-3d` carries `:ops [{:portal/root :datomworld.earth-moon/scene} cam-op]` with a HUD `:gui/row` sibling (§3.1 canonical fixture) — one root portal + HUD for the demo itself; and §4.2 dual-peer web mounting.

## Deliverable — answer directly in your final response (no plan artifact, no approval request)

1. **RULING**: Option A, Option B, or a bounded hybrid (state exactly what, e.g. "A for N-portals, pre-submission refusal rules X"). Justify against the four Gate-4 criteria and the forward slices.
2. **Refusal rules** (exact, checkable): which portal arrangements must be REFUSED pre-submission under your ruling (e.g. nested portals, portal inside HUD overlay subtree, unclipped extent, …), and where the refusal lives (lowering-time vs submission-time).
3. **Gate-4 test mapping**: for each of the 5 exit criteria, which proof tier proves it (CPU reference rasterizer / P1-style real-WebGPU golden frames / `dao.nao.wgpu.mock` command assertions / plan-level), consistent with the survey's infrastructure inventory.
4. **Namespace placement**: confirm or correct the survey's proposed placement (new `yang.postgraphics.wgpu` namespace beside `scene.cljc`; nothing under `dao/nao/wgpu/`; malleability rule 2-5 public defns per namespace).
5. **Residual risks** for Slices 1/2 created by your ruling.

Constraints you must respect (non-negotiable): zero `dao.star.cart*` deps from the protected namespaces; `dao.nao.wgpu` closure (dependency-test protected list); `yang.html`/`dao.html.router` injectability; malleability (2-5 public entry points per namespace); portable CLJ/CLJS/CLJD (unconditional `deftest` declarations in .cljc; host-boundary effect handlers, never divergent portable code).

Output format: markdown, sections 1-5 above, cite file:line from the survey or repo for every load-bearing claim. This ruling will be recorded verbatim as the collab findings artifact and governs the Slice 0D engineer brief.
