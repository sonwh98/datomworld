Created-GMT: 2027-01-01 21:22:00 GMT
Created-Local: 2027-01-02 04:22:00 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: f32b6887-44b7-41a2-acfd-da93090db5f9 (resume of the Slice 0D portal-strategy ruling conversation)
# Task: Slice 0D review-round dispositions (codex r1 REJECT — 3 scope questions)
Role: Lead System Architect
Implementers:
- Model: gemini-4-neon-high (agy) | Assigned: 2027-01-02 04:22:00 +07 | Status: active | Rationale: same Architect as ruling 1798829103000 (conversation continuity); these are scope questions your own ruling left open, surfaced by the r1 adversarial review.

The codex `gpt-6.3-astra` adversarial review of Slice 0D commit `1588c4b6` returned **REJECT** (3 BLOCKER, 8 MAJOR, 2 MINOR). Full findings: `/Users/sto/workspace/datomworld/collab/dao-star/1798840100000-reviewer-earth-moon-slice-0d-gate4-r1.gpt-6.3-astra.findings.md`. The orchestrator accepts all findings for the fix round EXCEPT three that need YOUR binding disposition (they are scope/design calls your ruling did not settle). Read the findings file first, then rule on exactly these:

**Q1 (MAJOR, finding row 6 — canonical HUD fonts).** The canonical Earth/Moon HUD buttons contain `:gui/text`; `yang.gui` emits `:font/default` (gui.cljc:3095-3102), but the portal composite's HUD delegation accepts only `:font/monospace` and `:font/system-monospace` (draw2d.cljc:4937-4948). Gate-4 fixtures use solid rectangles, so today's tests never hit this; the canonical snapshot (plan §3.1) uses text buttons. Options: (a) extend the HUD font realization in this fix round (bounded: map `:font/default` to an existing monospace realization, or add a styled-font path); (b) defer to Slice 1 with Gate 4(c) proven on shape fixtures only, recorded as a known scope note. Rule (a) or (b), with exact requirements if (a).

**Q2 (MAJOR, finding row 10 — `:scene/instances`).** Your ruling §§4-5 name `:scene/instance(s)` as carried material carriers; the implemented `scene-world` refuses them unconditionally. Options: (a) implement the bulk-placement subset in the fix round (instanced draws under the same Blinn-Phong pipeline); (b) explicit scope correction: defer `:scene/instances` to Slice 1 (the Gate-4 Earth/Moon fixture uses 3 direct meshes), amending the ruling's wording to mark the Slice 0D subset. Rule (a) or (b).

**Q3 (BLOCKER, finding row 1 — B2/B3 preflight ownership).** Codex verified the existing arbiter only catches B2/B3 hazards AFTER setup commands dispatch (`composer_flow.cljc:1014-1037,1141-1171`), while your ruling said "submission-time refusals are enforced by EXISTING machinery" and Gate 4(e) requires zero-dispatch refusal. The fix must preflight the complete linked batch BEFORE host handoff. Rule where this lives: (a) in `yang.postgraphics.wgpu.portal` as an extension of `validate-portals`/`lower-portal-fragment` (keeps composer/boundary untouched; may require a 4th public defn or richer `validate-portals` contract — state the allowed public-surface change under the malleability rule); (b) in `composer_flow`/`composer` (pre-dispatch batch validation — modifies existing files, wider blast radius); or (c) another placement you specify. Also rule what the tests must assert (zero-dispatch facts, unchanged resource accounting, arbiter reusability).

Constraints unchanged: malleability 2-5 public defns; `dao.nao.wgpu` closure; CLJ/CLJS/CLJD portability; fail-closed ethos. Answer directly with Q1/Q2/Q3 rulings and any additional requirements the fix brief must carry. Read-only; no file writes.
