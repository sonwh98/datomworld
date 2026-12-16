Created-GMT: 2026-12-15 08:23:51 GMT
Created-Local: 2026-12-15 15:23:51 +0700
Coding-Agent: codex
Session-ID: 01a278af-f5a9-7300-8c8f-56a0259e75eb
# Task: dao-postgraphics-v11-p1-shared-shaders-r2
Role: Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-15 15:23:51 +0700 | Status: active | Rationale: Reconcile qwen4-max P2/P3 findings (R1–R4 + R5–R11) and add a runnable P1 visual spot-check demo per owner standing rule

Worktree: `/Users/sto/workspace/datomworld-pg-v11-p1-shaders` (branch `feat/postgraphics-v11-p1-shaders`).

Read first:
- `collab/dao-postgraphics/1797322310506-reviewer-p1-shared-shaders.qwen4-max.findings.md` (full `qwen4-max` review: verdict `READY`, 4 P2 findings R1–R4, 7 P3 findings R5–R11, 7 verification limits)
- `collab/dao-postgraphics/1797321046236-graphics-engineer-p1-shared-shaders.findings.md`

## Scope of R2 Reconciliation + P1 Visual Spot-Check Demo

1. **Resolve all 4 P2 findings (`R1`–`R4`) from `qwen4-max`'s review cleanly** (preserving frozen v10 shaders, wire codecs, and production renderers untouched!):
   - **R1 (Texture-modulation transfer order vs `raster.cljc`)**: Explicitly document and pin the candidate's physically-correct linear-space multiplication (`texel.rgb * linear_rgb(f.color.rgb)`) vs frozen `raster.cljc`'s `srgb->linear(texel * color)`, and add an independent non-white textured lit-mesh reference test (e.g. mid-gray / colored sRGB texture × non-white vertex color) exercising the actual linear-space order across CPU reference math, Chrome WebGPU, and native Cargo readback (`<= 2/255`).
   - **R2 (Non-degenerate GPU pilot coverage)**: Extend the GPU pilot (`p1_fixture.cljc`, `p1_mesh_test.cljs`, `native/jolt-wgpu/probes/p1_shared_mesh.rs`, and `mesh.txt` / exported fixtures as needed) so **non-zero normals** (with non-identity inverse-transpose transform), **directional + point light attenuation**, **Blinn-Phong specular**, **emissive**, **non-white `:srgb-unorm` texture + UV interpolation**, AND `mesh-depth` / `mesh-unlit` pipelines are exercised and checked against independent CPU expectations (`<= 2/255` SDR, `<= max(0.002, 0.002 * |expected|)` linear HDR). Keep the original 3-triangle clip/depth checks intact too!
   - **R3 (UI color-space & `@group(3)` binding contract)**: Add clear docstrings + explicit binding/color-space parity tests covering linear UI colors, `Parameters` (`@group(0)`), `@group(3)` `Instances` storage clamp, `gradient` linear-mix polarity, and WGSL compilation/validation of `fs_fill`, `fs_image`, `vs_instanced`, `fs_msdf`, and `fs_stencil` entry points (do NOT mutate frozen `ui.wgsl`).
   - **R4 (Bilateral filter texel units `post.cljc`)**: Fix `post.cljc:129` so depth taps map the color UV/pixel offset properly into `aux_depth` normalized coordinates rather than mixing `textureDimensions(current)` step units directly or assuming identical resolutions (preserve matching behavior when extents match and verify with half-res vs full-res UV unit tests/assertions in `p1_shaders_test.cljc`!).

2. **Address low-risk P3 cleanups (`R5`–`R11`) & linear HDR tolerance documentation**:
   - Export/derive `(compare, clear)` cleanly from `depth/convention` (`R5`), validate `near > 0` and `far > near` in `depth/perspective` (`R6`), document fullscreen `z = 0` depth-disabled expectation in `post.cljc` (`R7`), keep normalized double formatting (`R8`), document `1e-6` specular clamp & linear HDR tolerance (`max(0.002, 0.002*|expected|)`) in `p1-shaders` docs/findings (`R9`), clarify dead validation call (`R11`), and re-export all updated `.wgsl` / `hashes.edn` / `mesh.txt` fixtures consistently!

3. **Create a Runnable P1 Visual Spot-Check Demo (`bb demo:p1-shaders`)** per the Owner's standing request (*"at the completion of each phase, can you create a demo that I can test? This would be useful to spot check"*):
   - Add a clean Babashka task `demo:p1-shaders` in `bb.edn` (plus source/assets under `demo/` or `test/fixtures/postgraphics/p1/` — avoid widening `test:changed` unnecessarily if a self-contained `demo/p1_shaders_demo.clj` + `demo/p1_shaders.html` works cleanly!). Wait: `bb.edn` docstring should accurately describe exact flags!
   - What the demo should do when run by the user (`bb demo:p1-shaders`):
     - Starts a lightweight local HTTP server serving an interactive **WebGPU Spot-Check UI** generated directly from the **actual live `yang.postgraphics.wgpu.shaders.*` modules** (emitting all 12 variants + computing live SHA-256 hashes matching `hashes.edn`, compiling all 12 WGSL modules via `device.createShaderModule` + `getCompilationInfo`, AND rendering an interactive live scene you can inspect visually and toggle!).
     - Interactive controls visible on screen:
       - Depth mode toggle: `Standard-Z (less)` vs `Reverse-Z (greater)`
       - Output mode toggle: `Manual sRGB` vs `sRGB Attachment` vs `Linear HDR (Reinhard tone-mapped)`
       - Overlay toggles: **P1 Lit Textured Mesh** (rotating/tilted geometry with directional + point light + specular + emissive + checkerboard texture), **UI MSDF Text Halo + Gradient Rounded Rect / Stencil Mask**, **SSAO / Bloom post preview**, and **Cascade shadow bounds view**
       - Live table showing compilation status (`PASS`/`FAIL`) + SHA-256 of all 12 emitted WGSL modules!
     - Also support `--headless` (launching headless Chrome 159 with WebGPU to verify zero WGSL compile errors, live canvas non-blank render, and exit 0 automatically so the Orchestrator and CI/reviewers can verify the demo script runs cleanly!).

## Verification & Report

Re-run all checks directly after your final edit:
1. CLJ: `clojure -M:test -n dao.postgraphics.wgsl-test -n dao.postgraphics.math-test -n dao.postgraphics.raster-test -n dao.postgraphics.p1-shaders-test -n dao.postgraphics.constructed-audit-test`
2. CLJS: `bb test:sub:cljs dao.postgraphics`
3. CLJD (proxy unset): `env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.postgraphics.p1-shaders-test`
4. Cargo (layout 1 & layout 2, incl. `--test p1_shared_mesh`):
   - `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic`
   - `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features layout-2,test-readback,test-panic`
5. Jolt postgraphics: `bb test:jolt-postgraphics`
6. Headless spot-check demo smoke test: `bb demo:p1-shaders --headless` (verify exit 0, 12/12 WGSL compiled, non-blank pixels rendered!)
7. `shasum -a 256 test/fixtures/postgraphics/p1/mesh-*.wgsl`, `cljstyle check`, `clj -M:kondo --lint` (0 errors, 0 new warnings), `git diff --check`.
8. Update `collab/dao-postgraphics/1797321046236-graphics-engineer-p1-shared-shaders.findings.md` (append/update with an R2 section + exact launch instructions for `bb demo:p1-shaders` + updated SHA-256 hashes if any WGSL changed).

Do NOT commit or push.
