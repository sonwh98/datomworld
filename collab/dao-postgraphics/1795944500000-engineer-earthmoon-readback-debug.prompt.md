Created-GMT: 2026-11-29 10:35:00 GMT
Created-Local: 2026-11-29 17:35:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: earth_moon readback debugging — full-frame dump vs CPU oracle, fix the mapping

Role: Graphics engineer (debugging with the render in hand — you have display access on this
mac; the screen may be locked but presentation/offscreen-readback worked in prior runs)

## Working directory
Local mac worktree /Users/sto/workspace/datomworld-pt-w4m, branch detached at 57e5a400 WITH
two uncommitted patch layers applied:
1. the light-sign fix (earth_moon_mac.cljc light-floats negates :direction — v4-normative,
   KEEP; the cljs webGPU demo is the visual reference and it lights with the positive
   convention via gpu.cljs:115, so the negated packing + negating shader = web-matching
   light position);
2. the row-flip attempt (earth_moon_mac.jolt readback row (H-1)-y + test changes — JUST
   APPLIED, and the readback STILL fails with DIFFERENT values: lit=[22.2 19.9 18.7]
   (gray/moon-like) shadow=[16.5 62.6 116.9] (blue/earth-like), texture-tint FAIL).

## Your job — debug PROPERLY with frame-level evidence (no more sample-point guesswork)

1. Dump the FULL readback frame (all pixels, PPM or PNG written to /tmp) from the demo at
   tick=0 (earth center-frame, moon somewhere per the orbit).
2. Render the SAME tick-0 scene with raster/render-2d! (the W3-b/c CPU oracle) to a
   matching buffer, same dump.
3. Diff the two frames: locate the earth disc, moon disc, lit/shadow hemispheres in EACH.
   Determine the actual spatial relationship (x mirror? y flip? both? moon overlapping the
   sample region? UV orientation in write-texture?).
4. Fix the demo readback sampling (earth_moon_mac.jolt/cljc) so the hemisphere/tint
   assertions sample the CORRECT pixels — accounting for any real overlaps (e.g. if the
   moon occludes the top of the earth at tick 0, pick sample coordinates/tick accordingly —
   a later tick or offset sample points are both acceptable, document the choice).
5. Verify: bb demo:earth-moon-mac --frames 120 --auto-close exit 0 with hemisphere=PASS and
   texture-tint=PASS, and the frame dumps as evidence (attach paths).
6. Re-run the JVM earth_moon tests (7/57) — keep green, extend if the fix adds pure logic.

Constraints: earth_moon_mac.{cljc,jolt} + tests only. KEEP the light-sign fix (negated
packing is v4-normative + web-matching). bb build:jolt-wgpu if the dylib needs a rebuild.
Do not touch native/jolt-wgpu/src, voxel_input.cljc, input-gui files, docs/, deps.edn.

Report: the frame dumps' paths, the spatial findings (what was actually where), the fix,
gate outputs. Begin with Completed-GMT/Completed-Local stamps.
