<!-- Promoted from the agy stdout log by the orchestrator. Role: engineer reviewer (cross-family vs codex/glm authors). Model: claude-sonnet-5-5-high. Conversation: cafc2e22-0b8f-4f00-b317-57602bea19dc. Status: SUCCESS. Duration: 541s. -->
This is a read-only review, so I'll skip the approval step and start on the diff.
The output was truncated, so I'll read the changed regions directly.
Completed-GMT: 2026-12-11 03:09:37 GMT
Completed-Local: 2026-12-11 10:09:37 +07

I did not write a plan artifact, because the prompt is read-only and nothing needed approval. I did not modify any files or run any suites.

**1. Verdict: CHANGES REQUESTED**

**2. Findings**

MAJOR | `src/shaders/simple_mesh.frag:54` (fed by `src/cljd/dao/postgraphics/flutter/gpu.cljd:291`) | Flutter's lit shader still uses `vec3 lc = colorIntensity.rgb;`, so light colours are never linearized. `packed-lighting-block` supplies sRGB light colours.<br>The CPU raster (`raster.cljc:232`), native `mesh.wgsl` (`linear(light.color.rgb)`) and the WebGPU `wgsl.cljs` all linearize them. This commit fixed WebGPU, but Flutter was missed.<br>A mid-grey `(0.5)` light gives linear 0.214 on three hosts and 0.5 on Flutter, so any non-white light renders too bright. Flutter advertises `:mesh-3d-lit true`. §6 says all four implementations follate the convention, which is false for light colour. | Use `vec3 lc = srgbToLinear(colorIntensity.rgb);` and rebuild `simple_mesh.shaderbundle`. Add a non-white light colour fixture. Until then, state the exception in §6.

MINOR | `native/jolt-wgpu/src/mesh_unlit.wgsl:13`, `mesh.wgsl:18`, `cascades.wgsl:36` | The native vertex stages apply `z = (z + w) * 0.5` to matrices that are already v2 `[0, w]` (`math.cljc:496`). WebGPU `wgsl.cljs:115` and the CPU raster do not remap.<br>Geometry between the eye and the near plane (clip z in `[-w, 0)`) is not clipped on native. Depth precision is halved. Shadow casters and receivers agree with each other, so shadows are correct.<br>The line in `mesh.wgsl` is old, but this commit copies it into the new `mesh_unlit.wgsl`. It is the same root cause as the known SSAO item. | Remove the remap in all three shaders, or document the native-only near-plane behaviour in §6 and add a mesh-crossing-near-plane readback.

MINOR | `native/jolt-wgpu/src/cascades.wgsl:74`; `src/cljs/dao/postgraphics/web/wgsl.cljs:286-288` | Colour encoding on non-8-bit targets (`rgba16f`/`rgba32f`) is inconsistent.<br>Native kinds 2 and 3 write linear values there (`OUTPUT_COLOR`). Native kind 22 returns the raw sRGB vertex colour. WebGPU's unlit early return ignores `encode` and emits sRGB, while its lit path emits linear. | Route kind 22 and the WebGPU unlit path through the same target-dependent output encoding as the lit path.

NIT | `src/cljc/datomworld/demo/earth_moon_mac.cljc:36-49,116` | `light-floats` has no zero-light dummy slot. A lit draw with no lights would bind a 48-byte segment, below the shader's 96-byte minimum binding, and fail native validation. The demo scene always has lights, so it is unreachable today. | Reuse `packing/packed-lighting-block` with a physical count of at least 1.

**3. What I checked**
I read the 33-file diff against the v10 §6/§7 text and traced the shaders, `context.rs` group derivation, `replay.rs` opcodes 10 and 0x1d, the lighting arena and the mock. I cross-checked sign, specular and colour handling across `raster.cljc`, `mesh.wgsl`, `wgsl.cljs` and `simple_mesh.frag`. I also reviewed the Phase 5 readback probe expectations and the capability maps in `gpu.cljs`, `canvas.cljs` and `flutter.cljd`.

These are fine. Shadow depth space, the `(z+1)/2` compare and the cascade clamp past the last split are internally consistent. Kind 3 has no group 2, and custom WGSL layouts come from the module. Arena alignment, the `max_lights` bound, the zero-light dummy and the digest keys are correct. Rejections are atomic because `encode-frame` is pure. Mock parity with the native storage checks holds, and the `.cljc` changes have no portability hazards.
