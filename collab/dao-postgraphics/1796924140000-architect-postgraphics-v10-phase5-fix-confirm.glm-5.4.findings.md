Completed-GMT: 2026-12-10 17:47:20 GMT
Completed-Local: 2026-12-11 00:47:20 Asia/Ho_Chi_Minh (+07)

## 1. Per-finding confirmation

Both MAJORs are fixed, and the new Metal readbacks would each fail against the round-1 shaders. Two follow-ups from this round must land before commit (section 2).

This was a read-only source review. I re-ran `git diff --check` and `cljstyle check` on the 20 changed code files (both exit 0) and read the fixer's logs under `/tmp/pg5r-*`. I did not re-run the suites or the Metal probe. One slip: I copied `bb.edn` to `/tmp` for a formatter comparison and deleted it in the same command; nothing in the repo was touched.

| # | Finding | Status | Evidence |
|---|---|---|---|
| 1 | MAJOR-1 directional sign | **Fixed** | `mesh.wgsl:34` now uses `unit(light.vector.xyz)`. The demo compensation is gone (`earth_moon_mac.cljc:46`). `lit-directional-positive-z` reads white and would read black under the old sign. |
| 2 | MAJOR-2 shadow depth space | **Fixed** | `cascades.wgsl:45` compares `(projected.z - bias + 1) / 2` against the stored caster depth, which is the same test as the CPU's `z - bias <= z_caster`. Frame 115 renders a real caster. `real-caster-behind-shadowed` reads black and would read yellow before. |
| 3 | MINOR-3 specular and light colour | **Fixed**, with a spec consequence (F2) | `mesh.wgsl:43` uses specular as authored. `web/wgsl.cljs:304` linearises light colour. `lit-mid-gray-with-linear-specular` reads 92/127 against 92/128. |
| 4 | MINOR-4 past the last split | **Fixed** | `cascades.wgsl:58-63` clamps to the final cascade. `past-last-split-uses-final-cascade` reads black and would read yellow before. |
| 5 | MINOR-5 WebGPU shadow maps | **Accepted as recorded** | Refusal kept; `draw.cljs:340` and `wgsl.cljs:190` carry a pending-decision marker; spec §6 says native-only. |
| 6 | MINOR-6 target albedo untested | **Fixed** | `phase5-render-target-mesh-albedo` accepts an rgba8 target and refuses a depth-only one. |
| 7 | MINOR-7 arena buffers | **Half fixed** | Digest keys (`wgpu_renderer.cljc:1768`, `:1914`) stop the CPU bytes being retained in keys. One GPU buffer per distinct payload is still never retired. |
| 8 | MINOR-8 demo opcode 10 | **Fixed** | `earth_moon_mac.cljc:115-116` emits `:lights` only for lit draws. |
| 9 | MINOR-9 / C1 Dart | Open by agreement | Post-push condition. |
| 10 | Carried (a) custom-atlas host test | **Fixed** | `canvas-refuses-custom-font-atlas-before-paint`. |
| 11 | Carried (b) spec update | **Fixed for the listed items** | Halo quantization (§5.2), atlas flags (§2.5, §5.1), light limit, albedo refusal, WebGPU shadow, shadow depth space (§6). One gap is F2. |
| 12 | Carried (c) `font-test` on Jolt | **Executed** | The fixer's extra Jolt run covered `font-test`, `path-test` and `raster-test`: 72 tests, 0 failures (`/tmp/pg5r-jolt-extra.log`). The standard lane still lists 7 namespaces. |
| 13 | Carried (d) real-browser run | Open | This round also edited the web shader, so that change is source-only. |
| 14 | Carried (e) buffer growth | **Half** | Same as row 7. |
| 15 | NITs | **Done or acceptable** | Mock zero-count clause removed. Capability maps shared. `bb.edn:7` and the `packing.cljc:22` docstring fixed. The default cargo profile now ran too (67 tests, `/tmp/pg5r-native-default.log`). The three skips are fine as known-open. |

**Kept mock guard: accepted.** For builtin kind 3 it matches native. wgpu 29 returns an empty layout for the missing group, so `create_bind_group` fails validation and the submit returns -7. For builtin kind 22 the pipeline does have a group-2 layout and native has no explicit rule, so the mock is merely stricter. The renderer never emits that combination.

**Correction to my round 1.** I wrote that no native test used a directional light. Two did, in the pre-negated form: the lit sphere probe (`headless_readback.rs:440`) and the 12-light oracle (`w0a_capability_matrix.rs:787`). Both were flipped and both pass. The oracle now matches native with `max_channel_err 0`.

## 2. Verdict

**FIXES CONFIRMED for MAJOR-1 and MAJOR-2. Commit is not cleared yet.** Two follow-ups from this round come first.

| Severity | file:line | Invariant / evidence | Recommended correction |
|---|---|---|---|
| MINOR (required) | `native/jolt-wgpu/probes/win32_demo.rs:718`, `:723-725` | Regression from the fix. The Win32/D3D12 earth-moon demo still encodes the sun as `[0.4, -0.7, -0.9]`, commented "negated direction". With the positive shader its sun now comes from the opposite side. It is a Windows-only binary, so no lane here sees it. | Use `[-0.4, 0.7, 0.9]` and fix the comment. The header at `:1` also still says "18-symbol" ABI. |
| MINOR (required) | `docs/design/dao.postgraphics.v4.md:272`, `:292-293`; `dao.postgraphics.wgpu.md:92-94`; `dao.postgraphics.flutter.md:1048-1049` | The lighting convention changed without a spec decision. v4 states `L = -normalize(light.direction)` and treats `:material/*` as sRGB. `wgpu.md` lists the raster's positive direction and raw specular as deviations to fix. Before this round native `mesh.wgsl` was the one implementation following v4. Now all four implementations agree with each other and with the scene data, but none follows v4's text. My round-1 advice to take the CPU reference as canonical was given without these lines in view. | Ratify in v10 §6: `:direction` is the surface-to-light vector and `:material/specular` is used as authored. Mark the v4 lines, the first two `wgpu.md` §2.1.4 items and the `flutter.md` sample as superseded. I recommend this over reversing, because reversing touches the raster, web, Flutter, the scene data and every fixture. |

**Non-blocking:**
- **Canvas2D lit meshes:** `canvas.cljs:44` flips `:mesh-3d-lit` from false to true. That is not in the dispositions. It matches what the software raster does and Flutter's map, and I found no test or spec row pinning the old value. Please confirm it is intended and add a §2.5 table row.
- **Arena buffers:** `wgpu_renderer.cljc:1768`, `:1914` still mint a buffer per distinct payload. Carried (e) stays open.
- **Mock comment:** `mock_wgpu.cljc:224` is exact for kind 3 only. Adding the rule to `replay.rs` beside the op-9 rule would make parity literal.
- **Stale comments:** `mesh.wgsl:17` and `mesh_unlit.wgsl:13` still say "OpenGL camera depth". The remap is now a documented contract (`cascades.wgsl:44`), so cross-reference it there.
- **Shadow guard:** `cascades.wgsl:41` has no `w <= eps` return-lit guard; the CPU and web paths do.
- **Spec hygiene:** `dao.postgraphics.v10.md:3` still says "Revision 6" though the text changed in five places. `:mesh-2d` is still absent from the §2.5 flag list.
- **Older, outside Phase 5:** `post.wsl:28,58` SSAO reconstructs from the remapped depth that builtin meshes write. Still open.
- **Not run:** the earth-moon native demo smoke after the encoder and shader flip, and a real-browser WebGPU run.

Once F1 and F2 land, commit on `feat/postgraphics-v10-phase5` is cleared. Stage `native/jolt-wgpu/src/mesh_unlit.wgsl`, which is still untracked. Leave `.jolt/cpcache/*.edn` out. Dart stays the post-push condition.

The follow-up list is in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cosmic-teapot.md`.
