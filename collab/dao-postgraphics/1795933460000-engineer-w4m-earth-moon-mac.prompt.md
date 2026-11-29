Created-GMT: 2026-11-29 06:17:40 GMT
Created-Local: 2026-11-29 13:17:40 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W4-mac — earth_moon running on the wGPU mac desktop terminal

Role: Systems + graphics engineer

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 13:17 +07 | Status: active | Rationale: authored r4 §6 (mesh-3d/lighting/textures spec) and the merged crate; owner requested earth_moon on the mac wGPU terminal

## Working directory

Git worktree `/Users/sto/workspace/datomworld-pt-w4m` (detached at origin/master 19461132).
`mise trust` first. The merged stack you build on: native/jolt-wgpu (SURF_WINDOW lifecycle,
18-symbol ABI, validator corpus), src/jolt/dao/postgraphics/wgpu.jolt (18 defcfn), sdl3.jolt +
shim, demo/postgraphics_mac.jolt (solid-2d live window), src/cljc/dao/postgraphics/{binary,
wgpu_renderer,mock_wgpu}.cljc (W1 encoders + renderer), the P0-merged lowering (ordered
segments), and the PURE scene at src/cljc/datomworld/demo/earth_moon_scene.cljc +
earth_moon_runner.cljc (the JS/Flutter demos' shared scene: sphere-mesh, ring-mesh,
lighting ops, :draw3d/mesh with :texture/source).

## Goal

`bb demo:earth-moon-mac --frames N --auto-close`: a real macOS SDL3 window rendering the
earth_moon scene — lit, textured sphere meshes (earth + moon + optional ring) orbiting per the
scene's tick! animation — through the FULL stack: scene frames → terminal stream → lower-frame
(ordered segments) → binary.cljc encode → wgpu.jolt submit → Metal. Machine-verified readback.

## Two phases, in order (STOP after phase 1 for the report, then continue)

**Phase 1 — native crate: mesh-3d + lighting + textures (Rust)**
- Pipeline kinds per r4 §6.1: MESH_LIT (Blinn-Phong, per the v4 equation — negative
  directional-light convention, specular linearization, sRGB output on UNORM targets) and
  MESH_UNLIT if needed by the scene. Vertex layout: the 48-byte Packed12F (pos/uv/normal/color)
  from packing.cljc.
- Texture binding: BIND_TEXTURE paths + WGSL sampler; write_texture already exists.
- Lights: BIND_LIGHTS storage-buffer segments per §5.3 (aligned strides) + the uniform header
  (camera pos, specular, emissive, lighting-enabled) — the demo drives 1 directional + 1 ambient.
- Index buffers: DRAW_INDEXED with u32 indices (sphere/ring meshes are indexed).
- Probes: extend headless_readback with a lit+textured sphere-frame test (texture uploaded
  procedurally in the probe; assert lit-side vs shadow-side pixel difference and texture tint).
- All existing gates stay green (cargo build/test, bb build/probe, corpus 274/274, exports 22 —
  new pipeline kinds are data, not symbols).

**Phase 2 — CLJC encode + Jolt demo wiring**
- Texture acquisition: check `assets/` or `resources/` for earth/moon image files (the cljs demo
  loads asset paths). If decodable images exist WITHOUT adding a dependency (raw RGBA or a
  format you can decode with existing repo code), load them; otherwise generate procedural
  stand-ins in pure CLJC (ring: the runner's own ring-darkness gradient; earth: blue/green
  latitude bands + noise; moon: gray + crater speckle) and DOCUMENT the substitution.
- Lower the scene's frame via lowering.cljc (realized-resource cache supplies mesh + texture
  resources as admitted frozen bytes), encode via binary.cljc, submit via wgpu.jolt each tick.
- `bb demo:earth-moon-mac`: --frames N (default 600 — several orbit steps), --auto-close,
  event drain, clean teardown. Self-check: readback after a known tick (offscreen identical
  scene as the W2 demo does) asserting (a) the lit hemisphere differs from the shadow
  hemisphere, (b) earth's texture tint is present. Print the summary line.
- Reuse wgpu_renderer.cljc's state rules where applicable (id monotonicity, caching); if the
  renderer's mock-oriented path doesn't fit the native direct-drive, drive binary.cljc directly
  and document why.

## Constraints

- native/jolt-wgpu/src may change (pipeline kinds are data; NO new C symbols — 22 exports fixed).
- bb.edn strictly additive (one demo task + build glue). Do not touch bb.edn other tasks,
  deps.edn, the cljs/cljd demos, docs/ (STOP and report instead).
- All existing gates green at every phase boundary.
- FOREGROUND only, explicit timeouts.

## Gates

Phase 1: cargo build --release --locked && cargo test -p jolt-wgpu --locked && bb build:jolt-wgpu
&& bb probe:jolt-wgpu all exit 0 (report new test counts).
Phase 2: bb demo:earth-moon-mac --frames 600 --auto-close exit 0 with readback PASS (both
assertions); --frames 30 repeatability; probe re-run green. Paste summary lines.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
