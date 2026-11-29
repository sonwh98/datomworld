Created-GMT: 2026-11-29 06:25:45 GMT
Created-Local: 2026-11-29 13:25:45 +07
Coding-Agent: glm
Session-ID: f75f3f03-4edf-4d1e-8f29-9fbfd4dbc888
# Task: W4-mac Phase 2 completion — earth_moon mac demo (by-state takeover)

Role: Clojure/Jolt engineer (implementation)

Implementers:
- Model: glm-5.3 | Assigned: 2026-11-29 13:25 +07 | Status: active | Rationale: codex hit its usage limit mid-phase-2 (resets 17:57); glm credits restored; phase 2 is CLJC/Jolt wiring — glm home turf. Phase 1 (Rust, codex) is COMPLETE and green.

## Working directory

Git worktree `/Users/sto/workspace/datomworld-pt-w4m` (detached at 19461132). The work is
UNCOMMITTED, mid-phase-2. Take over by state:

**Phase 1 DONE (do not redo, verify only):** native/jolt-wgpu mesh-3d + lighting + textures
(context.rs, lib.rs, mesh.wgsl, headless_readback.rs edits) — all four gates exited 0 at the
phase boundary (release build, cargo tests incl. two new sphere pixel assertions, bb
build:jolt-wgpu, bb probe:jolt-wgpu; corpus 274/274; exports 22). Re-run the four gates to
confirm on your seat.

**Phase 2 PARTIAL (your job — finish it):**
- `src/cljc/datomworld/demo/earth_moon_mac.cljc` (NEW, 138 lines): procedural RGBA textures
  (earth/moon/ring — JPEG assets have no Jolt decoder; this substitution is AUTHORIZED, keep
  the docstring), align-up, light-floats (§5.3 storage payload, no 8-light truncation), and a
  partially-built ordered encoder preserving lower-frame segment order with uniform+light
  arenas. Finish: mesh vertex/index packing (packing.cljc Packed12F), draw-indexed opcodes,
  pipeline cfg for MESH_LIT, resource realization feeding the realized-resource cache, and
  whatever remains for a complete frame encode.
- `demo/earth_moon_mac.jolt` (NEW, 156 lines): the Jolt demo driver — finish wiring to
  sdl3.jolt window + wgpu.jolt submit per tick from earth-moon-runner (tick! advances orbit),
  event drain, --frames/--auto-close/--layout-mismatch flags mirroring
  demo/postgraphics_mac.jolt, and the offscreen-identical-scene readback self-check asserting:
  (a) lit hemisphere != shadow hemisphere, (b) earth texture tint present.
- `bb.edn`: add ONLY the `demo:earth-moon-mac` task (additive; build glue already wired for
  mesh.wgsl? check tools/jolt-wgpu-build.sh — mesh.wgsl is NEW and may need install into the
  built lib path; extend the build script additively if so).

Still excluded: deps.edn, docs/, the cljs/cljd demos, native ABI changes (no new C symbols).

## Gates (all must pass; report exact commands + outputs)

1. Four native gates re-confirmed: cargo build --release --locked; cargo test -p jolt-wgpu
   --locked; bb build:jolt-wgpu; bb probe:jolt-wgpu (export JOLT_HOME etc. NOT needed for
   these; they are cargo/shell only).
2. `bb demo:earth-moon-mac --frames 600 --auto-close` exit 0: layout PASS, readback both
   assertions PASS, summary line (frames, avg-present-ms, pixel PASS).
3. `--frames 30` repeatability run.
4. Post-demo probe re-run green (no regression).
5. JVM: the new earth_moon_mac CLJC must at least load/compile — add a compile-smoke check
   (e.g. clojure -M:e -p or a small test asserting encode determinism: same scene state ->
   byte-identical encode twice). NOTE: you may create
   test/datomworld/demo/earth_moon_mac_test.cljc for encode-determinism + arena-alignment
   assertions (additive, allowed).

FOREGROUND only, explicit timeouts. Report: files finished/changed, exact gate outputs, the
procedural-texture documentation, decisions taken with r4 citations, STOP items. Do NOT commit.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
