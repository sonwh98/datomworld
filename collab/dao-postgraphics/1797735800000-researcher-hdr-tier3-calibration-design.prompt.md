Created-GMT: 2026-12-22 02:45:00 GMT
Coding-Agent: agy
Session-ID: pending (agy)

# Task: Design the HDR Tier-3 calibration experiment package (research; NO normative pins)

Role: Graphics Researcher

## Context
The HDR parity tiers in dao.postgraphics.v11.md §9 pin Tiers 0-2 (fp16 working-unit abs+rel, PQ secondary gate). Tier 3 (multipass HDR effects, bloom, iterative/threshold filters, tone-map) is deliberately NOT pinned — V:532 prohibits fabricating bounds without calibration, and the architect plan-of-record (ledgered in findings 1797725200000, T3-1..T3-5) requires Experiments 1-4 BEFORE any numeric pin, as a post-U7 P4 amendment. Your job: DESIGN those experiments so the post-U7 amendment is execute-and-record, not design-from-scratch. This round pins NOTHING.

## Read-first
- §9 HDR parity tiers paragraph in docs/design/dao.postgraphics.v11.md (the pinned Tier 0-2 machinery: fp16 capture, working-unit comparator, tile caps, PQ secondary gate)
- collab/dao-postgraphics/1797721600000-gemini-desktop-hdr-tier3-calibration.gemini-4-neon.findings.md (the earlier calibration plan: separability math, ACES 2.0/OCIO v2.5.0+ oracle, HDR-FLIP exposure pinning, pycvvdp advisory-only, Exp1-4 sketch)
- collab/dao-postgraphics/1797725200000-architect-three-return-disposition.qwen4-max.findings.md Block 2 (T3-1..T3-5)

## Deliver (research findings only)
For each of Experiments 1-4, a COMPLETE execution design: hypothesis, independent/measured variables, the exact frames or probe sets to render on which backend legs, the comparator machinery re-used from Tier 0-2 (fp16 readback, working-unit abs+rel, tile stats), what number it yields, and how that number feeds the Tier-3 bound (per-operation-class: bloom, threshold/iterative filters, tone-map composition). Include:
- The separability-composition experiment (how linear non-expansive pass deltas compose; where N·δ holds and where hard thresholds break it)
- The tone-map operator sensitivity experiment (operator, exposure, peak-nits sweep; what gets frozen in the amendment)
- The oracle question: ACES 2.0 / OCIO v2.5.0+ as binary64 reference — the exact harness shape
- The advisory metrics protocol (HDR-FLIP cstart/cstop pinning, pycvvdp) kept strictly advisory
- A proposed amendment text SKELETON (numbers as ⟨TBD: from Exp n⟩ placeholders) for the Architect to rule on post-calibration
Explicit constraint restated: this document must not read as a pin; every numeric bound stays TBD pending the experiments.

## Deliver path
collab/dao-postgraphics/1797735800000-researcher-hdr-tier3-calibration-design.gemini-4-neon-high.findings.md in /Users/sto/workspace/datomworld. READ-ONLY otherwise.
