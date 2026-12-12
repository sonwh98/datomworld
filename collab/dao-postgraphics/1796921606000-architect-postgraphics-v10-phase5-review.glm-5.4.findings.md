Completed-GMT: 2026-12-10 17:19:23 GMT
Completed-Local: 2026-12-11 00:19:23 Asia/Ho_Chi_Minh (+07)

## 1. Verdict

**CHANGES REQUESTED.** The §6 matrix is wired as specified and every §7 Phase 5 assertion has a test. But the two native materials this round makes reachable are wrong in ways the tests do not reach:

- **Lit meshes:** directional lighting is inverted.
- **Shadowed meshes:** shadow depth is produced and compared in different spaces.

Both fixes are small, and nothing else blocks.

This was a read-only source review. I re-ran `git diff --check` and `cljstyle check` (both exit 0) and read the engineer's logs under `/tmp/pg5-*`. I did not re-run the suites and could not run a Metal probe, so both MAJORs come from reading the shaders. Each has a one-case probe below that confirms or refutes it. The follow-up list is in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cosmic-teapot.md`.

## 2. Findings

BLOCKER: none.

| # | Severity | file:line | Invariant / evidence | Recommended correction |
|---|---|---|---|---|
| 1 | MAJOR | `native/jolt-wgpu/src/mesh.wgsl:34` | Lit kind 2 inverts directional lights relative to the reference and the web. | Remove the negation (with the demo's compensating one), or negate only in the native packing; add a directional readback. |
| 2 | MAJOR | `native/jolt-wgpu/src/cascades.wgsl:50` | Casters store remapped depth; `fs_shadowed` compares unremapped depth. Shadows under-trigger. | Make both sides use one depth space; add a readback that renders a caster. |
| 3 | MINOR | `mesh.wgsl:43`, `web/wgsl.cljs:303` | Other lighting gaps: native linearises `:material/specular` (CPU and web do not); web skips linearising light colours (CPU `raster.cljc:232` and native do). | Take the CPU reference as canonical; extend the readback with a mid-gray light and a specular term. |
| 4 | MINOR | `cascades.wgsl:60` | Past the last split `fs_shadowed` returns unshadowed; `raster/select-cascade` (`raster.cljc:770-781`) and web clamp to the final cascade. | Clamp `index`, or record the deviation; add a past-last-split readback. |
| 5 | MINOR | `src/cljs/dao/postgraphics/web.cljs:76` | Browser WebGPU shadow maps went from working to refused (`:mesh-3d-shadowed true → false`). `web/gpu/draw.cljs:340-415` and `web/wgsl.cljs:190-276` are dead code; `csm-cascaded-shadows-dispatch-and-uniforms` was deleted. No bundled demo uses `:shadow/source`. | Owner decision: port to the untextured kind-22 semantic or delete the code; record WebGPU `false` in the spec. |
| 6 | MINOR | `wgpu_renderer.cljc:1570-1576`, `:1596-1603` | Mesh albedo from a render target and `:mesh-albedo-requires-color-texture` are new and untested. | Add an rgba8-target acceptance case and a depth-only refusal case. |
| 7 | MINOR | `wgpu_renderer.cljc:1767` | Carried (e), one more site: each distinct lighting payload gets a permanent storage buffer keyed on the full frozen bytes. The key keeps the CPU bytes even with `:resource/retain-cpu? false`. The uniform arena (`:1912`) behaves the same. | Retire or ring per-frame buffers; key on a digest. |
| 8 | MINOR | `datomworld/demo/earth_moon_mac.cljc:110-116` | A second direct encoder emits opcode 10 under builtin kind 3 for unlit draws. That was legal and is now rejected. It is latent because the scene never disables lighting. | Emit `:lights` only for lit draws. |
| 9 | MINOR (C1) | (verification) | Dart lane not run. Only `flutter_test.cljd` executed on Dart (5 passed, `/tmp/pg5-flutter-run.log`). The `.cljc` changes and the two Phase 5 renderer tests did not. | Run `bb test:sub:cljd dao.postgraphics` on jupiter. |

**MAJOR-1, directional light sign.**
- The lighting block stores `:direction` unchanged (`packing.cljc:81`) and `encode-lighting-arena` sends it to native (`wgpu_renderer.cljc:1761`).
- `mesh.wgsl:34` negates it.
- The reference and the browser shader use the positive vector, so a normal equal to the direction is lit. This is `raster.cljc:238`, pinned by `raster_test` `blinn-phong-directional-diffuse` and `earth_moon_mac_test.cljc:226`, and `web/wgsl.cljs:316`.
- Only the earth-moon demo compensates, by negating in its own encoder (`earth_moon_mac.cljc:47`).
- A mesh lit by `{:direction [0 0 1]}` with normals `[0 0 1]` is therefore bright on Canvas2D, Flutter and WebGPU, and dark on Metal.
- Lit meshes were refused before this round, so this is newly reachable.
- No native test uses a directional or point light: probe cases 108 and 109 use ambient lights, and the Jolt dispatch mesh has zero lights.

To confirm: bind one directional light (`kind.x = 1`, vector `[0 0 1]`) through opcode 10 to a quad with normals `[0 0 1]`. It must be lit. If you fix the shader, drop the demo's negation in the same change, or the demo inverts.

**MAJOR-2, shadow depth space.**
- Shadow casters are drawn with builtin kind 3, whose vertex shader remaps depth (`mesh_unlit.wgsl:14`): a point at NDC depth `z` is stored as `(z+1)/2`.
- `fs_shadowed` compares the unremapped `projected.z` against that map (`cascades.wgsl:40-50,63`).
- The portable camera already emits [0,1] depth (`math.cljc:486-501`), and the browser shader does not remap.
- So an occluder at 0.25 is stored as 0.625, and a receiver just behind it at 0.30 passes the test and stays lit.
- Every native shadow readback clears the cascade map instead of rendering a caster: base probe lines 1092–1120 and Phase 5 cases 110 and 111.

To confirm: render the z=+0.5 quad into cascade map 47 with an identity camera, then draw receivers at z=+0.5 and z=+0.6. The second must be black; the current sources give yellow. Either remove the remap from the three vertex shaders (some Phase 3 probe fixtures expect raw z=−0.5 to give 0.25 and need new positions), or remap `projected.z` in `visibility`. The same remap squeezes ordinary depth into [0.5, 1] and feeds `post.wgsl:28,58` the wrong depth; that is older and outside this phase.

**Carried Phase 4 notes, all still open:**
- (a) `canvas.cljs:412-414`: the `:custom-font-atlas` refusal still has no Canvas2D or Flutter host test. Only `wgpu_renderer_test.cljc:3679` covers it.
- (b) `docs/design/dao.postgraphics.v10.md` is untouched. Still owed are the halo quantization rule, `:custom-font-atlas` and `:gpu-font-atlas`. Now also owed:
  - `:mesh-3d-light-limit`, `:mesh-light-limit-exceeded` and `:mesh-albedo-requires-color-texture`;
  - WebGPU `:mesh-3d-shadowed false`;
  - the stale `max-packed-lights` docstring at `packing.cljc:22-26`.
- (c) The Jolt run covered 7 namespaces. `font-test`, `path-test` and `raster-test` are still out.
- (d) There is still no real-browser WebGPU run, and this round flips a WebGPU capability.
- (e) See finding 7.

**NITs:**
- `mock_wgpu.cljc:223-226,241,243` has three clauses stricter than native:
  - count 0 is rejected under builtin kind 2, while `replay.rs:374-384` has no count rule;
  - opcode 10 is forbidden under builtin 3 and 22, while native relies on wgpu's missing-layout error;
  - layout-1 cfg carries no `:wgsl-len`, so every legacy-mock pipeline counts as builtin.
- `canvas.cljs:392` and `gpu.cljs:320-322` hard-code capability maps. `{:version 2 ...}` defaults every unspecified layout-2 capability to true, contradicting `canvas2d-capabilities` (`web.cljs:81`). `:mesh-3d-light-limit` is missing from `webgpu-capabilities` (`web.cljs:62`).
- Only the `--layout-2` cargo profile ran after the shared `context.rs` edit.
- `wgpu_renderer.cljc:1658`: under `:xr/multiview-eyes` the camera is nil, so `world_to_view` is identity.
- `packing.cljc:61`: the 3-arity `logical-limit` truncation is unreachable from the renderer and has no unit test.
- `bb.edn:7` still says "eighteen-symbol ABI".

## 3. Confirmation

**§6 matrix:** implemented as written, apart from the two MAJORs.
- **Unlit kind 3:** `mesh_unlit.wgsl` references only groups 0 and 1. `context.rs:711-741` selects it for builtin kind 3, and the module-derived layouts stop at two (`:815-833`). A missing or `:placeholder` texture binds one shared 1×1 white texture (`wgpu_renderer.cljc:1079-1080`).
- **Lit kind 2:**
  - `max_lights = (max_storage_buffer_binding_size − 48) / 48` (`:1749`).
  - Slices are byte-padded to `min_storage_buffer_offset_alignment` (`:1759-1760`).
  - Zero lights bind one zeroed slot with `camera_count.w = 0` (`:1752-1753`), and the test asserts bytes 12 and 48–95.
  - The 48 B header plus 48 B `Light` layout matches the WGSL structs.
- **Shadowed kind 22:** `fs_shadowed`, no opcode 9 or 10, `world_to_view` in slot 2 (`:1656-1658`), one `0x1d` record.
- **Rejection:** the first clause of `frame-supported?` (`:107-109`), evaluated at the top of `encode-frame` (`:1779`) before any effect exists.
- **Mock:** alignment, binding size, buffer bound and storage usage are checked at `mock_wgpu.cljc:227-230`, returning -7 like `replay.rs:374-384`.

**§7 Phase 5 coverage:** each named assertion has a test.
- Legacy rejection at `wgpu_renderer_test.cljc:829`.
- Standalone unlit and alternating kinds 2/3/16 in the Metal probe.
- Lit zero-light and two-light; unlit textured and untextured.
- Kind 22 across a split with a moving camera.
- Refusals on the renderer, WebGPU, Flutter and Canvas2D.
- MSAA resolve then 2D/text overlay, in the probe and a lowering test.
- The 9 readbacks log `[Metal Rgba8Unorm 1|4 Apple M1 Pro]` at ≤ 2/255.

The gaps are the ones behind the MAJORs: lit is ambient-only, and shadow maps are only cleared.

**Tri-host portability:** holds by inspection for `.cljc`: no `case` on sets, no new reader conditionals, no new `sort-by`. One thing to watch on the Dart run is `(mod (- n) align)` at `:1759`, the only negative-dividend `mod` in the diff. After this round:
- native has all three materials;
- WebGPU and Flutter have unlit and lit up to 8 lights, refused above that instead of truncated;
- shadowed meshes are native-only.

**Commit readiness:** not ready. Fix MAJOR-1 and MAJOR-2 with the two readbacks, then re-review. When committing, stage `native/jolt-wgpu/src/mesh_unlit.wgsl`. The build needs it and it is still untracked. Leave `.jolt/cpcache/*.edn` out.
