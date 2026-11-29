Created-GMT: 2026-11-29 07:10:00 GMT
Created-Local: 2026-11-29 14:10:00 +07
Coding-Agent: agy
Session-ID: pending (capture conversation_id)
# Task: author the W3 design — path tessellation + glyph-atlas text (dao.postgraphics)

Role: Lead System Architect / graphics design

Implementers:
- Model: gemini-4-argon-high | Assigned: 2026-11-29 14:10 +07 | Status: active | Rationale: owner routing — agy jupiter available, codex+glm engaged on other slices; strongest design authoring available

## Task

Author a NEW design document `docs/design/dao.postgraphics.w3.md` (status: design/plan) —
the W3 slice design for `dao.postgraphics`: 2D path tessellation and glyph-atlas text,
per the r4 slice plan row W3 and the v3 precision contract. This will be implemented against
the merged native stack (native/jolt-wgpu + binary encoders + wgpu_renderer) and must follow
its conventions.

Read first (in the same working directory — a fresh clone of origin/master):
- docs/design/dao.postgraphics.wgpu.md — §6 (solid-2d/text-2d pipeline rows, path/text
  strategy), §9 (W3 gate row), §5 (binary formats your design must extend), §7 (namespaces),
  §10.2 (font rasterization options)
- docs/design/dao.postgraphics.v3.md — the v3 path/text precision contract (joins, caps,
  unwrapped :start/:center/:end alignment)
- docs/design/dao.postgraphics.md — v1 2D vocabulary (:draw/path, :draw/text, :image/fit)
- src/cljc/dao/postgraphics/lowering.cljc + binary.cljc + wgpu_renderer.cljc (the merged stack
  your design extends)
- src/cljc/datomworld/demo/earth_moon_mac.cljc (the direct-drive demo pattern W3 will follow)

## Required content

1. **Path tessellation**: Bézier flattening tolerance, non-zero-winding triangulation
   algorithm (ear-clipping vs sweep — pick one, justify), stroke expansion (screen-pixel
   width, joins: round/miter/bevel per v3, caps), analytical-AA coverage alpha on outer edges,
   all in pure .cljc producing Packed12F vertices. Name the new namespace(s).
2. **Glyph-atlas text**: embedded monospace bitmap font (r4 §10.2's zero-dependency option) —
   propose the concrete embedded atlas (glyph set, cell metrics, generation method: checked-in
   binary resource vs build-time generation), atlas upload via write-texture, glyph quads in
   screen space, text alignment :start/:center/:end per v3, advance from the atlas metrics
   (retiring the count*0.6 heuristic per r4 §2.1-1 W3 prerequisite).
3. **Binary format additions**: new cfg kinds / opcode shapes (TessellationData path? or
   mesh-style buffers for path vertices; text atlas texture + glyph-quad draws) — follow the
   established cfg/cmd conventions, exact byte layouts.
4. **WGSL**: text-2d sampler pipeline + path solid-fill reuse of solid-2d; alpha handling per
   the analytical coverage.
5. **Gates**: falsifiable W3 acceptance fixtures — path fill/stroke vs a CPU raster oracle,
   join/cap shape assertions, text alignment per v3 precision, live-window text+path frame in
   the mac demo.
6. **Slice plan (W3-a/W3-b/...)**, **open decisions** (e.g. SDF vs coverage alpha, kerning
   scope), **risks**.

Style: match the existing design docs. Ground every claim in the merged stack; mark
speculative items Open.

Constraints: create ONLY docs/design/dao.postgraphics.w3.md in this clone. Do not edit any
other file. Commit it on a branch named w3-design (git commit; DO NOT push).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: outline, key decisions, what you could not ground.
