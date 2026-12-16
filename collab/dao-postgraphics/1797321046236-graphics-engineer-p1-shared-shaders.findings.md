# Postgraphics v11 P1 shared shaders

Base `ede6506e` on `feat/postgraphics-v11-p1-shaders`. The five portable suites emit WGSL with SHA-256 over exact UTF-8 bytes. The CLJS pilot submits freshly emitted WGSL to Chrome. The native pilot embeds six generated mesh variants, each checked byte-for-byte against the portable emitter. The v10 shader files, production pipelines, and both wire layouts were preserved.

The candidate uses WebGPU clip depth directly and pairs standard or reverse projection with the matching compare operation and clear value. SSAO reconstructs depth at the sampled texel center, rejects clear depth and invalid projections, orients its normal toward the camera, and applies view-space bias and range. The cascade receiver guards positive `w` and clip bounds before sampling and uses the matching depth comparison and bias sign. Linear HDR, hardware sRGB, and explicitly encoded UNORM outputs are distinct. The post suite includes Reinhard tone mapping and bloom. UI retains alpha coverage, premultiplied MSDF fill-over-halo, and a stencil entry point for masked writes.

## R2 reconciliation and visual spot-check

From the worktree root run `bb demo:p1-shaders`. Open the printed `http://127.0.0.1:<port>/` URL in a WebGPU-capable Chrome. The server emits the 12 modules from the current CLJC sources at startup. Restart after changing the emitters. Press Ctrl-C in the terminal to stop the server.

Pause the rotating checkerboard knot and switch between standard and reverse Z. Compare manual sRGB with the sRGB attachment, then choose linear HDR to see the Reinhard highlight roll-off. Toggle the mesh, the stenciled gradient and outlined P1 glyphs, the SSAO and bloom previews, and the cascade receiver. The dashed rectangle marks the shadow projection bounds. The module table checks browser compilation and compares Web Crypto SHA-256 with both the live emitter and the frozen hashes.

Run `bb demo:p1-shaders --headless` for an automatic check. Set `POSTGRAPHICS_CHROME` to override the Chrome executable. The probe checks the central mesh viewport in all six depth/output combinations. It exits after the checks and closes the loopback server.

| Review | Resolution |
| --- | --- |
| R1 | P1 independently decodes authored vertex RGB and the texture, then multiplies in linear space. Frozen `raster/shade-mesh-fragment` decodes the encoded product. Mid-gray inputs distinguish the two by more than 2/255. The textured CPU oracle uses independent screen-to-world coordinates, sRGB transfer functions and `raster/blinn-phong`. |
| R2 | Five additional textured frames exercise interpolated UVs, a 2×1 gray/colored texture, a shear and nonuniform scale, inverse-transpose normals, directional and attenuated point lights, specular, emissive, a deliberately overstated light count, and lit/unlit depth sampling. Four original clip/depth frames remain. |
| R3 | UI inputs and stops are linear. Gradient mode.z of 1 mixes directly, 0 mixes encoded colors then decodes. Group 0 contains the 192-byte Parameters block. Group 3 contains a 48-byte instance header followed by 48-byte records bounded by the physical array length. Portable tests pin these contracts. Chrome builds pipelines for fill, instanced image, MSDF, stencil and gradient. |
| R4 | Bilateral offsets and spatial sigma use current-color pixels. Clamp the selected color texel, normalize its center, then resolve the corresponding depth texel. Tests pin equal extents, half-resolution color, boundary clamping and two fragments in the same color texel. |
| R5–R7 | Each frame exports the compare and clear pair from `depth/convention` for both probes. Perspective requires finite 0 < near < far. Fullscreen post passes use z = 0 with depth testing and writes disabled. |
| R8–R9 | JVM export fixes trace spelling and portable tests compare parsed numbers. A 1e-6 floor on N·H keeps the zero-shininess exponentiation defined. SDR error must be ≤2/255 per channel. The linear RGBA16Float bound is max(0.002, 0.002 × absolute reference) per channel, with alpha ≤0.002 for the fixture. |
| R10–R11 | Both mesh probes use explicit layouts with non-filtering samplers for depth, and omit lighting storage for unlit shaders. The cascades emitter documents the validation-only call that rejects unknown depth modes. |

## Frozen comparison

The original four frames use three overlapping triangles, a white 1×1 texture, ambient light, and a 0.125–1024 perspective camera. The nearest triangle should clip, the far triangle should fail depth, and the middle triangle should supply the visible color. Samples are at top-left-origin pixel coordinates (4,4), (0,0), and (3,5) on an 8×8 target. Inputs and CPU-derived reference channels are in `test/fixtures/postgraphics/p1/mesh.txt`.

| Case | Readbacks on Chrome 159 (Apple Metal 3) and wgpu 29 (Apple M1 Pro Metal, both Cargo layouts) | Maximum CPU error |
| --- | --- | --- |
| Standard Z, shader-encoded sRGB | [44,92,140,255], [0,0,0,255], [44,92,140,255] | 0/255 |
| Reverse Z, shader-encoded sRGB | [44,92,140,255], [0,0,0,255], [44,92,140,255] | 0/255 |
| Standard Z, sRGB attachment | [44,92,140,255], [0,0,0,255], [44,92,140,255] | 0/255 |
| Standard Z, RGBA16Float | [0.20349121,0.85595703,2.08984375,1], [0,0,0,1], [0.20349121,0.85595703,2.08984375,1] | 0.000243 absolute |
| Textured lit, manual sRGB | [147,99,111,255], [143,110,78,255], [120,109,95,255] | 0/255 |
| Textured lit, hardware sRGB input | Linear RGBA16Float | ≤0.000152 |
| Lit depth image | Linear RGBA16Float | ≤0.000164 |
| Unlit encoded texture | Linear RGBA16Float | ≤0.000032 |
| Unlit depth image | Linear RGBA16Float | ≤0.000005 |

All SDR samples met the 2/255 per-channel threshold, with zero peer difference. RGBA16Float met the P1 linear tolerance and retained a channel above 1. Chrome validated 12 emitted modules. Numeric GPU parity covers the nine mesh frames. The demo renders the UI, AO, bloom and shadow previews for visual inspection. The preview effects lack per-pixel CPU comparisons. Device evidence is limited to this Apple Metal host.

## SHA-256

CLJ, CLJS, ClojureDart and Jolt matched all 12 hashes. The table is generated from `test/fixtures/postgraphics/p1/hashes.edn`. Each portable parity test independently emits and hashes all 12 variants. The native artifacts were also hashed with `shasum`.

| Variant | SHA-256 |
| --- | --- |
| mesh-manual | `2a4a269dbb66cf156fa97fbadbba43d353d1eb8725a41f2223aaa0c17ed37392` |
| mesh-attachment | `c2c13ba10bc3b90e00be591bc3e4d9aff48018c6ec33583c1348fcd4df2a41e8` |
| mesh-linear | `fc60cb3d6f42ae69c7eb739aacff409209dc4f797335f81ee179eead49a919d4` |
| mesh-depth | `8ae343ccc44b8c84595be48a69ac40dc4cbac02daa9fa97b3b8384d37ee72c19` |
| mesh-unlit | `d4b526ff608f067761d6be6e5cd678fc8691aed15dd5eafa056b54bc3f7342b8` |
| mesh-unlit-depth | `e812331591f9564ad4c5bdb2b7227381a88a0c6820dcad00825b6993bef05ce6` |
| ui | `157378672f609e5bfc9b4a462bc600f8c1fbd1f87c98518fdb8c95cb6ceb1968` |
| ui-straight | `01e0e56ce140c8a9ef1112c6a07a95e9ad5fd37ca1125725f34d60b85d2e87be` |
| cascades | `610e8e61435e21042c6b7641ad54973f26992aeb6dd5127c71a0e8b1eaf2a2db` |
| cascades-reverse | `06d7f99b8d9aa7191b728ed99cd7a33a95c1f6b14c5e5a08de65b01a2d34f2fd` |
| post | `dab8bafbf712a437ef6aa6d785d0d78450ef26ba92f9a9d23fb138d1fdfbdd2b` |
| post-reverse | `241f9fa171bd541b0c42451c2c076a9624dd65df0895cf57293b7952f748897a` |

Regeneration command

```sh
clojure -Sdeps '{:aliases {:p1 {:extra-paths ["test"]}}}' -M:p1 test/fixtures/postgraphics/p1/export.clj
shasum -a 256 test/fixtures/postgraphics/p1/*.wgsl
```

## R2 verification

| Command | Result |
| --- | --- |
| `clojure -M:test -n dao.postgraphics.wgsl-test -n dao.postgraphics.math-test -n dao.postgraphics.raster-test -n dao.postgraphics.p1-shaders-test -n dao.postgraphics.constructed-audit-test` | 105 tests, 364 assertions passed |
| `env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.postgraphics.p1-shaders-test` | 7 tests passed, including the ClojureDart Object catch and fixture parity |
| `bb test:sub:cljs dao.postgraphics` | 19 namespaces, 437 tests and 54,648 assertions passed. All 24 Shadow inference warnings originate in frozen browser sources and tests. |
| `bb test:jolt-postgraphics` | 15 namespaces, 359 tests and 54,047 assertions passed with JVM count parity |
| `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic` | 68 passed |
| `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features layout-2,test-readback,test-panic` | 68 passed |
| Both Cargo commands with `--test p1_shared_mesh -- --nocapture` | Nine frames passed on each layout |
| `bb demo:p1-shaders --headless` | 12/12 compiled, 12/12 hashes matched. Manual, attachment and HDR yielded 6,909, 6,911 and 6,985 bright sample pixels respectively in each depth mode |
| `shasum -a 256 test/fixtures/postgraphics/p1/*.wgsl` | All six exported mesh hashes match the table |
| `git diff --check` | Passed |

```sh
cljstyle check src/cljc/yang/postgraphics/wgpu/shaders test/dao/postgraphics/{p1_fixture.cljc,p1_shaders_test.cljc,web/p1_mesh_test.cljs} test/fixtures/postgraphics/p1/export.clj src/dev/jolt_j2_lane.clj demo/p1_shaders_demo.clj
clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/shaders test/dao/postgraphics/{p1_fixture.cljc,p1_shaders_test.cljc,web/p1_mesh_test.cljs} test/fixtures/postgraphics/p1/export.clj src/dev/jolt_j2_lane.clj demo/p1_shaders_demo.clj bb.edn
git diff --exit-code ede6506e -- native/jolt-wgpu/src src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/jolt/dao/postgraphics
```

Formatting passed. Kondo reported zero errors and zero warnings. The demo and exporter use separate namespaces. The baseline source diff was empty.

## Files

- `src/cljc/yang/postgraphics/wgpu/shaders/` added `ui.cljc`, `mesh.cljc`, `mesh_unlit.cljc`, `cascades.cljc`, `post.cljc`, `depth.cljc`, and `source.cljc`.
- `test/dao/postgraphics/` added `p1_fixture.cljc`, `p1_shaders_test.cljc`, and `web/p1_mesh_test.cljs`.
- `test/fixtures/postgraphics/p1/` added `browser.mjs`, `export.clj`, `hashes.edn`, `mesh.txt`, `mesh-manual.wgsl`, `mesh-attachment.wgsl`, `mesh-linear.wgsl`, `mesh-depth.wgsl`, `mesh-unlit.wgsl`, and `mesh-unlit-depth.wgsl`.
- `native/jolt-wgpu/Cargo.toml` registers the new `native/jolt-wgpu/probes/p1_shared_mesh.rs` test target.
- `src/dev/jolt_j2_lane.clj` updates the test inventory and parity classpath.
- `bb.edn` registers the demo using `demo/p1_shaders_demo.clj`, `demo/p1_server.mjs`, `demo/p1_shaders.html`, and `demo/p1_scene.js`.
- This findings report records the commands and comparison trace.

## R3 — Metal window and Chrome checks

From the worktree root run `bb demo:p1-shaders-mac` on macOS. The launcher needs Clojure, Node, Cargo and SDL3. Set `SDL3_LIBRARY` to the dylib path if needed. The loader also checks `JOLT_SDL3_LIBRARY` before defaulting to `/opt/homebrew/lib/libSDL3.dylib`.

The resizable window starts in standard Z with HDR, bloom and Reinhard tone mapping. The lower-left inset shows SSAO visibility. Press **D** to switch between standard Z (less, clear 1) and reverse Z (greater, clear 0). Press **O** to cycle through manual sRGB, sRGB attachment and linear HDR. **Space** pauses or resumes the knot. **Esc** or the close button exits.

`--frames N` limits frame attempts. The first six attempts in bounded runs cycle through HDR, manual and attachment under standard Z then reverse Z. The demo checks the first six frames and the final frame for at least 1,000 bright pixels above the inset. It gives AppKit up to 350 ms to expose the first drawable. A bounded run with zero presentations fails unless `--allow-occluded` is set. That option still requires SDL, Metal and a passing offscreen readback. Presentation counts track calls to wgpu present.

- **N1** — `demo/p1_shaders_demo.clj` exports `(depth/perspective 1.5 2.4 1 30 mode)`, its `math/mat4-invert` inverse and the depth convention for each mode. Chrome and Metal consume the same matrices, knot, checkerboard and lights.
- **N2** — Chrome now copies all four canvases before awaiting GPU mapping. The gate counts pixels different from the corner clear color in the central mesh region and across each preview. It rejects uniform canvases. These checks detect missing content and do not establish numerical parity for the post effects.
- **N3** — The quad now uses explicit top-first UVs. In Cartesian screen coordinates the top edge is `y+h`, which already sampled atlas row zero in the earlier implementation. The gate checks a white P stroke at (86,496) and an empty lower region at (86,544) to detect vertical inversion.

`bb.edn` and `native/jolt-wgpu/Cargo.toml` register the launcher and binary. `demo/p1_mac.mjs` verifies all 12 live SHA-256 hashes against the frozen corpus, writes a temporary bundle and runs `p1-shaders-mac-demo` with locked dependencies. `demo/p1_geometry.mjs` supplies both hosts via the launcher and `demo/p1_server.mjs`. `demo/p1_scene.js` implements the browser checks. `native/jolt-wgpu/probes/p1_mac_demo.rs` loads SDL3 dynamically, keeps the view alive through surface teardown and fits a 960×600 scene into the window. It uses the live mesh variants, bloom extraction, two blur passes, Reinhard with bloom, SSAO and the post copy pass. No crate or frozen source changed.

### R3 verification

`bb demo:p1-shaders --headless` passed 12/12 compilations and 12/12 hashes. Each depth mode produced these counts.

| Output | Main | AO | Bloom | Cascade |
| --- | ---: | ---: | ---: | ---: |
| Manual | 110726 | 604 | 12808 | 8109 |
| Attachment | 110726 | 604 | 10116 | 8109 |
| HDR | 115044 | 604 | 10174 | 8109 |

Apple M1 Pro Metal verified all 12 live hashes on each launch. The 180-frame run averaged 108.0 presentations per second including startup and readbacks. All six combinations passed. The automated runs did not exercise physical key presses or manual resizing.

| Command | Final output |
| --- | --- |
| `bb demo:p1-shaders-mac --frames 3 --allow-occluded` | `DEMO_P1_MAC frames=3 presented=3 skipped=0 bright=97803 pixel=PASS` |
| `bb demo:p1-shaders-mac --frames 1` | `DEMO_P1_MAC frames=1 presented=1 skipped=0 bright=99994 pixel=PASS` |
| `bb demo:p1-shaders-mac --frames 180` | `DEMO_P1_MAC frames=180 presented=180 skipped=0 bright=67186 pixel=PASS` |

| R3 check | Result |
| --- | --- |
| `clojure -M:test -n dao.postgraphics.wgsl-test -n dao.postgraphics.math-test -n dao.postgraphics.raster-test -n dao.postgraphics.p1-shaders-test -n dao.postgraphics.constructed-audit-test` | 105 tests, 364 assertions passed |
| `env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.postgraphics.p1-shaders-test` | 7 passed |
| `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic` | 68 passed including the shared mesh pilot |
| `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features layout-2,test-readback,test-panic` | 68 passed including the shared mesh pilot |
| `cljstyle check src/cljc/yang/postgraphics/wgpu/shaders test/dao/postgraphics/{p1_fixture.cljc,p1_shaders_test.cljc,web/p1_mesh_test.cljs} test/fixtures/postgraphics/p1/export.clj src/dev/jolt_j2_lane.clj demo/p1_shaders_demo.clj` | Passed |
| `clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/shaders test/dao/postgraphics/{p1_fixture.cljc,p1_shaders_test.cljc,web/p1_mesh_test.cljs} test/fixtures/postgraphics/p1/export.clj src/dev/jolt_j2_lane.clj demo/p1_shaders_demo.clj bb.edn` | 0 errors, 0 warnings |
| `rustfmt --edition 2021 --check native/jolt-wgpu/probes/p1_mac_demo.rs` | Passed |
| `shasum -a 256 test/fixtures/postgraphics/p1/*.wgsl` | All six hashes match the SHA-256 table and hashes.edn |
| `git diff --check` | Passed |
| `git diff --exit-code ede6506e -- native/jolt-wgpu/Cargo.lock native/jolt-wgpu/src src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/jolt/dao/postgraphics` | Empty |
| `bb test:sub:cljs dao.postgraphics` | 19 namespaces, 437 tests, 54,648 assertions passed |
| `bb test:jolt-postgraphics` | 15 namespaces, 359 tests, 54,047 assertions passed with JVM parity |

Shadow reported 24 existing inference warnings. Both Cargo layouts reported the four existing Win32 demo test warnings. The frozen baseline and lockfile remain unchanged.
