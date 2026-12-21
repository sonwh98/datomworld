Created-GMT: 2026-12-19 23:05:00 GMT
Created-Local: 2026-12-21 06:05:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (glm CLI)

# Task: P3 hardening — implement the Sobel M1-M9 mutation suite for the U5 comparator selftest (the Sobel adoption gate G1, pre-positioned)

Role: Test Engineer
Implementers:
- Model: GLM-5.4 | Status: active | Rationale: scoped test-infrastructure work; glm lane free; the Sobel adoption gate G1 requires this suite to exist with 100% kill rate before any Sobel adoption

## Context
The Sobel edge-mask comparator is DEFERRED post-P3 (architect disposition of 1797723000002, ledgered) — its adoption gate G1 requires the M1-M9 mutation suite with 100% kill rate BEFORE Sobel could ever be adopted. This round pre-positions that suite in the comparator's selftest so the gate is ready when (if) adoption is evaluated. The comparator: tools/p3-replay.py (on master; its selftest already has: one-pixel shift, uniform +3/255 drift, gamma-curve drift, NV12 mismatched-siting, mask-coverage and InfoQueue synthetic checks — see the selftest section).

## Specification source (authoritative — read first)
- The Sobel adoption gate: collab/dao-postgraphics/1797725200000-architect-three-return-disposition.qwen4-max.findings.md (Block 3, G1-G5)
- The full spec: collab/dao-postgraphics/1797724100002-gemini-desktop-skia-sobel-internals.gemini-4-neon.findings.md §RECOMMENDED SPECIFICATION (mask derivation, two-population bounds, M1-M9 table)
- The comparator: tools/p3-replay.py (master) — selftest structure, tiers, judge()

## Worktree + branch
Create worktree /Users/sto/workspace/datomworld-sobel-mutations, branch feat/sobel-mutation-suite off origin/master current tip. NO master ops.

## Deliverables
The M1-M9 mutation cases implemented in the selftest, EACH asserting its mutation FAILS the comparator under the spec's two-population model (interior inherits pinned V:530 tiers verbatim; edge population separate/bounded; NV12/flat NEVER masked):
- M1 edge_interior_color_swap (recolor 1-2px along reference Sobel edges → must FAIL edge-tier)
- M2 thin_stroke_drop (erase a 1-2px line inside the mask → must FAIL)
- M3 geom_shift_1px/2px (2px unconditional FAIL; 1px non-silent)
- M4 nv12_chroma_only_edge (isoluminant chroma corruption, luma Sobel blind → FAIL via unmasked chroma path)
- M5 nv12_chroma_bleed_at_luma_edge (±40/255 UV bleed at luma edges → FAIL)
- M6 flat_interior_leakage (+3/+4 delta 3-5px from an edge, inside a tile → FAIL strict interior)
- M7 low_contrast_gradient_banding (64→96 ramp quantized 4-8/255 → FAIL; also proves low T_edge doesn't misclassify ramps)
- M8 mask_coverage_runaway_noise (±30/255 impulses in 5-10% of a tile → FAIL via ref-only mask keeping noise interior)
- M9 single_tile_defect_dilution (16×16 wrong-color square on a large frame → FAIL via tile caps)
Each case: synthetic frame construction (no fixture decoder), the mutation applied, the comparator judged, the assertion that it FAILS the named bound(s). The suite proves the two-population + strict-interior design cannot hide these defect classes.

## Verify
- The full selftest green INCLUDING the new cases (all FAIL-as-expected)
- python3 syntax clean; no production src/ touched (tools/ + tests only)

## Deliver
Commit test(p3): sobel m1-m9 mutation suite for the comparator selftest; push feat/sobel-mutation-suite; findings -> collab/dao-postgraphics/1797728200000-engineer-sobel-mutations.glm-5.4.findings.md (header + per-case FAIL evidence). NO master ops.
