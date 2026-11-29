Created-GMT: 2026-11-29 10:25:00 GMT
Created-Local: 2026-11-29 17:25:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: earth_moon readback row-flip — complete the light-direction fix (r5 design-conformant)

Role: Clojure/Jolt engineer (small, fully-diagnosed fix)

## Working directory
Jupiter scratch clone ~/ci/datomworld, branch light-fix (has the packing negation at
earth_moon_mac.cljc light-floats + earth_moon_mac.jolt explicit-shader changes, both
UNCOMMITTED working-tree state from the previous round). Do NOT reset or discard them —
they are the intended state.

## Fully-diagnosed defect (orchestrator-verified on the real mac)

State: light-floats now packs NEGATED direction (v4-normative; shader negates again ->
effective light = the web demo's light position — visible face lit, matching the cljs
webGPU reference). The classifier (earth_moon_mac.cljc hemisphere-samples/pixel-oracle)
also negates the stored direction -> labels the +d (top/front) hemisphere as :lit.

EMPIRICAL FAILURE: GPU readback reports :lit-labeled samples DARK (means [0.5 2.2 14.7])
and :shadow-labeled BRIGHT ([18.0 70.6 125.4]) — inverted. Diagnosis: the earth_moon demo
readback samples data rows DIRECTLY (y as row), missing the Cartesian y-up -> readback row
flip ((H-1)-y per the design r2 review M7 "Cartesian y-up -> readback row (H-1)-y is
correct", and per the W3-b/c-added Cartesian readback mapping in the crate). The top
(lit) hemisphere's samples therefore read the mirrored bottom (shadow) rows. Before the
packing negation, the lit side was the BOTTOM hemisphere, so the missing flip
accidentally matched — which is why the original passed.

## Fix
In demo/earth_moon_mac.jolt (or the cljc readback helper — wherever the earth_moon
readback samples rows): apply the row flip y_row = (H-1) - y when reading the readback
buffer for the hemisphere/tint assertions. Match the crate's/W3 design's mapping exactly.

## Gates (report exact outputs)
1. bash -lc "cd ~/ci/datomworld && clojure -M:test -n datomworld.demo.earth-moon-mac-test"
   — green (7/57; unchanged, JVM-level).
2. JVM-level readback orientation check if a pure helper exists — extend the earth-moon
   mac test with a synthetic 2-row buffer asserting the flip (additive, small).
3. Cannot run the live mac demo on this Linux host — note it; the orchestrator verifies.

Commit on the branch (or leave working tree + /tmp/earthmoon-rowflip.patch if .git is
read-only). Report the diff.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
