Created-GMT: 2026-11-29 09:05:00 GMT
Created-Local: 2026-11-29 16:05:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: light-fix — earth_moon mac demo light-direction sign

Role: Clojure engineer (one-line demo fix + verification)

## Working directory
Jupiter scratch clone ~/ci/datomworld, branch light-fix (origin/master c3225b9d).

## Context
The mac wgpu earth_moon demo renders much darker than the cljs webGPU demo because of the
directional-light SIGN convention:
- The scene (src/cljc/datomworld/demo/earth_moon_scene.cljc:165) emits
  :direction [-0.4 0.7 0.9] — the WEB demo's shader (src/cljs/dao/postgraphics/web/gpu.cljs:115)
  uses it AS-IS as direction-to-light (legacy positive convention), so the web shows a bright
  upper-lit earth.
- The mac WGSL (native/jolt-wgpu/src/mesh.wgsl:34) NEGATES per the v4 normative contract
  (direction points from the light) — spec-correct, so with the scene's web-convention vector
  the visible face goes dark.

## Fix
In demo/earth_moon_mac.cljc `light-floats` (the :directional case, ~line 46): negate the
direction components when packing, with a one-line comment citing BOTH the v4 normative
negative-direction convention AND the web demo's positive-convention source vector — i.e.
`(map - (:direction light))` so the mac v4-normative shader lights the same hemisphere the
web demo lights. DO NOT change the scene file (shared with web) or the WGSL (normative).

## Gates
1. bash -lc "cd ~/ci/datomworld && clojure -M:test -n datomworld.demo.earth-moon-mac-test"
   — the existing hemisphere/tint assertions must still PASS (they derive the expected lit
   side from the same packed vector — if they now fail because they encode the web-positive
   expectation, update the expected values to match the negated packing and SAY SO).
2. bash -lc "cd ~/ci/datomworld && clojure -M:test -n datomworld.demo.earth-moon-scene-test"
   — green (scene untouched).
3. Commit on the branch; report the diff + gate outputs. No push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
