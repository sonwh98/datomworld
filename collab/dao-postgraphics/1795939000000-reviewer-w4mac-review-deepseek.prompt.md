Created-GMT: 2026-11-29 08:20:00 GMT
Created-Local: 2026-11-29 15:20:00 +07
Coding-Agent: deepseek
Session-ID: bdd2ca2e-60d9-4399-883f-acb2b8dca894
# Task: adversarial review — W4-mac earth_moon slice (worktree /Users/sto/workspace/datomworld-pt-w4m, uncommitted, two phases/two authors)

Role: Review (adversarial). Authors: phase 1 (Rust) codex gpt-6.1-sol; phase 2 (CLJC/Jolt) glm-5.3 — both independent of you.

Review the working-tree diff vs HEAD (9 files: native crate mesh-3d/lighting/textures
[context.rs, lib.rs, mesh.wgsl, headless_readback.rs], validation.cljc :jolt branch [+3],
earth_moon_mac.cljc, earth_moon_mac.jolt, earth_moon_mac_test.cljc, bb.edn task).

Spec: docs/design/dao.postgraphics.wgpu.md §6.1 (MESH_LIT pipeline, v4 Blinn-Phong — NEGATIVE
directional-light convention, specular linearization, sRGB on UNORM), §5.3 (BIND_LIGHTS
aligned storage + uniform header), §5.2 (DRAW_INDEXED), §7.1 (renderer state rules).

Checklist (cite file:line):
1. Blinn-Phong equation fidelity vs v4 (light direction sign, specular linearization from
   sRGB, normal normalization, attenuation n/a for directional; hemisphere test in the probe
   actually distinguishes lit/shadow).
2. MESH_LIT cfg: depth Attachment/state bytes per §5.1 offsets 9-11; vertex layout Packed12F;
   index format u32; pipeline cache keys include depth/sample-kind.
3. BIND_LIGHTS: 48+count*48 payload, align-up stride to min_storage_buffer_offset_alignment,
   field order matches packing.cljc:52-54 verbatim; no 8-light truncation.
4. Uniform header: camera-pos + specular + shininess + emissive + lighting-enabled order per
   packing.cljc; dynamic offsets per draw (immutable snapshots).
5. DRAW_INDEXED: u32 indices, bounds arithmetic per §5.6 Phase 2
   (offset + (first+count)*stride <= buffer.size).
6. Textures: procedural generation deterministic (encode twice -> identical); write-texture
   rows/extent per §5.2 write-texture opcode; sampler per §5.4.
7. validation.cljc :jolt branch (+3 lines): justified, minimal, no test weakening.
8. The demo (earth_moon_mac.jolt + cljc): resource realization cache, monotonic ids, buffer
   reuse after present-ack, event drain, teardown; hemisphere/tint assertions non-trivial.
9. Run yourself: (a) cd native/jolt-wgpu && cargo test --locked; (b) cd worktree root &&
   export JOLT_HOME=/Users/sto/workspace/datomworld/build/tools/jolt JOLT_CHEZ=.../scheme
   JOLT_GAMBIT=.../gsi JOLT_PATCHES=.../jolt-patches.edn (paths in the main tree's
   build/tools/jolt-env.sh) && bb demo:earth-moon-mac --frames 60 --auto-close. Report outputs.
10. Known accepted items (do not re-flag): procedural textures (documented substitution),
    avg-present-ms 76ms on spheres (perf tuning deferred — correctness gates only), pre-existing
    yang.clojure-float-kind-test failure (unrelated, proven).

Verdict: APPROVE (commit+merge) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
