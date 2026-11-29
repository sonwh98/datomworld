Created-GMT: 2026-11-29 07:35:00 GMT
Created-Local: 2026-11-29 14:35:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: earth_moon demo — align pipeline! calls with the current wgpu.jolt WGSL transport

Role: Clojure/Jolt engineer (small integration fix)

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 14:35 +07 | Status: active | Rationale: authored the W3-b/c transport change this fix aligns to

## Working directory

Jupiter scratch clone ~/ci/datomworld, branch earthmoon-fix (clean at origin/master
c3225b9d). Use "bash -lc" for clojure runs. Do NOT push; commit on the branch and report
the sha (the orchestrator fetches back and runs the live mac demo).

## The defect (orchestrator-verified on a real mac at c3225b9d)

bb demo:earth-moon-mac --frames 600 --auto-close:
  Unhandled exception: pipeline cfg must be followed by UTF-8 WGSL (W0a convention)
  {:event :wgpu/error, :code -6, ...}
  at demo/earth_moon_mac.jolt:48 -> dao.postgraphics.wgpu/pipeline! (wgpu.jolt:92)

Root cause: W3-b/c (merged c3225b9d..dc5570be) changed the WGSL transport per the W3 design
§4.2 option (b) — wgpu.jolt/execute-effect! now decodes the 16-byte cfg and selects the
shader via shader-for-cfg at the Jolt boundary; the earth_moon demo (from the W4-mac era)
still calls gpu/pipeline! directly with the old cfg-only/W0a-convention byte layout.

## Fix scope (files you may edit)

- `demo/earth_moon_mac.jolt`: align its pipeline!/texture!/view! calls with the CURRENT
  wgpu.jolt conventions (read src/jolt/dao/postgraphics/wgpu.jolt and the working
  demo/postgraphics_mac.jolt as the reference for the correct call shapes — note
  postgraphics_mac.jolt works at this commit).
- If the old call path is genuinely gone, route the demo's effect submission through the
  execute-effect! path (as postgraphics_mac.jolt now does) rather than direct FFI calls.
- Only this demo file (+ a CLJC counterpart if earth_moon_mac.cljc feeds it bytes that must
  change shape — check and include if needed).

Do NOT touch: src/jolt/dao/postgraphics/wgpu.jolt, native/, the W3 namespaces, other demos,
deps.edn, docs/.

## Gates

1. bash -lc "cd ~/ci/datomworld && clojure -M:test -n datomworld.demo.earth-moon-mac-test"
   — green (7 tests currently; compile-level validation of your change).
2. Driver compile check as in prior slices (the live mac demo run is the orchestrator's).
3. Report: the old-vs-new call shapes, files changed, gate outputs. Commit on the branch.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
