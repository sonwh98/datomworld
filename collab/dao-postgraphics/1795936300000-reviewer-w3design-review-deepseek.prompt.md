Created-GMT: 2026-11-29 07:40:00 GMT
Created-Local: 2026-11-29 14:40:00 +07
Coding-Agent: deepseek
Session-ID: d0ad9201-0e92-475d-9df5-c6fba42c9a6a
# Task: adversarial review — dao.postgraphics.w3 design doc (commit 861bbcdf, on FETCH_HEAD)

Role: Review (adversarial design review). Author: agy gemini-4-argon-high on jupiter
(independent family, authored in a scratch clone; the commit is fetched into this repo's
object store — read it via: git show 861bbcdf:docs/design/dao.postgraphics.w3.md).

Spec ground truth: docs/design/dao.postgraphics.wgpu.md (r4, 616 lines) §5/§6/§9-W3,
docs/design/dao.postgraphics.v3.md (precision contract), docs/design/dao.postgraphics.md
(v1 vocabulary), and the merged implementation: src/cljc/dao/postgraphics/{lowering,binary,
wgpu_renderer,mock_wgpu,raster,packing}.cljc + native/jolt-wgpu/src/*.rs.

Checklist (cite file:line of the NEW doc + the ground-truth file):
1. Binary-format additions follow §5 conventions exactly (byte layouts, little-endian,
   reserved-zero rules, no new C symbols — pipeline kinds are data).
2. Tessellation spec soundness: 0.25px tolerance, sweep-line non-zero winding (self-
   intersections per v3), stroke expansion joins/caps per v3, 1-px analytical-AA via
   per-vertex coverage*alpha — is the coverage math actually exact at pixel centers as
   claimed, or hand-waved?
3. Glyph atlas: 96-glyph monospace 256x256 RGBA8_UNORM embedded atlas — is metric parity
   with the v3 contract actually derivable from the proposed metrics? measure-text-advance
   over Unicode scalar values — what happens for codepoints outside the 96-glyph set?
4. Coordinate-space claim (transform-to-target-local THEN tessellate, model=I, mvp=ortho):
   verify this is consistent with r4 §6's Packed12F contract and the v3 screen-pixel rules.
5. Grounding: every claim about the merged stack (wgpu_renderer :77-106 fill-rect-only,
   lowering.cljc:693 heuristic, context.rs:558 empty vertex buffers) — verify each against
   the actual files.
6. Gates: are the W3 acceptance fixtures falsifiable (CPU raster oracle render-2d! addition,
   join/cap assertions, alignment precision)? Nothing gated on an unfunded dependency?
7. Slice plan W3-a..: ordered, implementable against the merged stack without new symbols?
8. Any Test 2 / freezing-law violations (tessellation is pure CLJC — confirm no external IO
   sneaks in, e.g. font file loading claimed as pure).

Verdict: APPROVE (proceed to implementation dispatch) / APPROVE-with-ledger / REQUEST-CHANGES.
Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
