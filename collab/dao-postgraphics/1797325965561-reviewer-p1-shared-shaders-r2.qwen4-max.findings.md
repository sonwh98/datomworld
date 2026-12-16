Created-GMT: 2026-12-15 09:12:45 GMT
Created-Local: 2026-12-15 16:12:45 +0700
Coding-Agent: qwen
Session-ID: e27310fd-716d-4818-a9ca-4b58fb95f50c
# Task: dao-postgraphics-v11-p1-shared-shaders-r2-review
Role: Reviewer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 16:12:45 +0700 | Status: completed | Rationale: Cross-family consensus follow-up review of P1 R2 reconciliation and runnable visual demo

---

Completed-GMT: 2026-12-15 09:47:20 GMT
Completed-Local: 2026-12-15 16:47:20 Asia/Ho_Chi_Minh (+07)

# R2 Review — dao-postgraphics-v11-p1-shared-shaders

**Verdict: READY** for P1 exit. All four prior P2 findings (R1–R4) and all seven prior P3 findings (R5–R11) are **Closed**. Two new P2 and six new P3 findings, all in the *demo* and in *test-pin style* — none in the shader corpus, and none falsifying a P1 exit criterion.

## Method and tool limits

Same constraint as R1: **no shell, no `agent`, no `skill`** — all denied by the non-interactive runtime. I could not run `git diff`, `date`, `shasum`, or any test. Everything below is `read_file`/`grep_search`/`glob`, plus the Orchestrator's reported post-R2 runs. The timestamp above is **estimated** from the prompt's `Created-GMT: 09:12:45`, not a clock reading. Frozen-baseline preservation rests on the Orchestrator's `git diff --exit-code ede6506e -- native/jolt-wgpu/src src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/jolt/dao/postgraphics` → 0, which I could not re-execute; I did re-read the demo and fixture code to confirm no frozen namespace is referenced.

I re-derived the R2 fixture math **by hand** rather than trusting the reported greens. Results below.

## 1. Adjudication of prior findings

| ID | Status | Evidence |
|---|---|---|
| **R1** oracle/shader transfer order | **Closed** | `mesh.cljc:7-9` now documents the divergence explicitly. `p1_shaders_test.cljc:70-99` adds an independent analytic oracle (`reference`) using world coordinates, semantic lights and `raster/blinn-phong`, and `:96-99` asserts the mid-gray pair differs by **>2/255**. I verified `raster.cljc:215-274` matches the shader's lighting algebra (directional L, point `(1−d/r)²`, `Kd·(amb+diff)+Ks·spec+Ke`). |
| **R2** degenerate pilot | **Closed** | `p1_fixture.cljc:80-113` adds `shaded-vertices` (real normals `(1,0,1)`, UVs, shear+nonuniform scale), `shaded-lights` (directional + attenuated point, specular `(0.18,0.12,0.09)`/shininess 8, emissive, **count 3 against 2 physical records**), and 5 textured frames → 9 total. Both probes now build explicit layouts and render all 9. |
| **R3** UI contract unpinned | **Closed** | `ui.cljc:8-19` documents linear stops, `mode.z` polarity, group-0 `Parameters` vs the incompatible three-matrix block, group-3 instances and the `arrayLength` bound. `p1_shaders_test.cljc:102-118` pins the tokens; `browser.mjs:34-44` builds pipelines for `fs_fill`, `fs_image`+`vs_instanced`, `fs_msdf`, `fs_stencil`, `fs_gradient`. `fs_glyph` is preserved as a wrapper (`ui.cljc:141-146`), so no entry point was removed. |
| **R4** bilateral grid mixing | **Closed** | `post.cljc:119-141` clamps in the **color** grid (`color_xy`), derives `depth_uv` from that texel's center, then resolves `view_at(texel(depth_uv, depth_size), …)`. Center likewise normalized (`:123-125`). Matches the `tap` model in `p1_shaders_test.cljc:120-131`. |
| **R5** frame-table drift | **Closed** | `p1_fixture.cljc:115-121` derives `:compare`/`:clear` from `depth/convention`; `wire-fixture:139-149` exports them per frame; `p1_shared_mesh.rs:158-176` parses them from `mesh.txt`. `depth-contract` (`p1_shaders_test.cljc:61-68`) asserts both pairs. `mesh.txt` headers confirm all 9 rows. |
| **R6** unguarded near/far | **Closed** | `depth.cljc:19-20` `(when-not (< 0 near far ##Inf) (throw …))`; `p1_shaders_test.cljc:65-68` exercises `[0 1] [-1 1] [1 1] [2 1]`. |
| **R7** post z=0 undocumented | **Closed** | `post.cljc:9-10` "Fullscreen triangle at z = 0. Disable depth testing and writes in both conventions." The demo's `fullscreen` passes carry no depth attachment (`p1_scene.js:220-224`), consistent. |
| **R8** trace last-digit churn | **Closed** | `p1_fixture.cljc:67,69` now `…5682`, matching `mesh.txt`. `wire-fixture:135-137` states only the JVM writes the file and other runtimes compare parsed numbers. |
| **R9** specular clamp divergence | **Closed** | `mesh.cljc:10` documents the 1e-6 N·H floor as the zero-shininess `pow(0,0)` limit. Tolerances restated in the findings. |
| **R10** auto layout / depth sampler | **Closed (mesh scope)** | `p1_shared_mesh.rs:26-77` builds explicit `BindGroupLayout`s with `SamplerBindingType::NonFiltering`, `TextureSampleType::Depth`, and omits group 2 for unlit; `browser.mjs:73-84` mirrors it. The `:depth` bind group is now actually created and rendered. **Residual:** the UI pipeline loop (`browser.mjs:37`) and the whole demo (`p1_scene.js:131`) still use `layout:'auto'` — see N6. |
| **R11** dead validation call | **Closed** | `cascades.cljc:12` comment "Reject unknown modes before specializing the comparison and bias." |

### Independent numeric verification I performed

- **Shear/normal:** `model` col-major `[2 0 0 0 / 1 1 0 0 / …]` → world `x=2lx+ly`. `transpose(inverse_model)·(1,0,1) = (0.5,−0.5,1)` ✓ matches the comment at `p1_fixture.cljc:82-83`.
- **Screen mapping:** ndc vertices `(−1,−1),(3,−1),(−1,3)` at `w=1` → `uv = (x+0.5)/8, (y+0.5)/8` ✓, so the oracle's analytic inverse `world = [(x+0.5)/4−1, 1−(y+0.5)/4, −1]` (`p1_shaders_test.cljc:76`) is correct and genuinely independent of the matrix stack.
- **Nearest-texel assumption:** WebGPU/wgpu sampler defaults are `nearest`, so `(< x 4)` selecting pure texel0/texel1 is right. I confirmed `mesh-unlit` expectations equal `linear(192/255)·linear(0.5) = 0.112824` and `linear(128/255)·linear(0.5) = 0.046203` ✓.
- **Full lit chain at (4,4):** hand-computed diffuse `(1.3533, 1.4212, 1.5360)`, specular `(0.6956, 0.6719, 0.6822)`, emissive `(0.01533, 0.02721, 0.00598)` → linear `(0.29323, 0.12344, 0.15908)` vs the pinned `(0.2933023, 0.1237215, 0.1594348)` ✓ (delta from my rounding). sRGB encode → **147, 99, 111** ✓.
- **Depth frames:** `0.375·linear(0.5) = 0.0802654` ✓ matches `mesh-unlit-depth` at all three pixels, and the probes clear the depth input to exactly `0.375` (`browser.mjs:66-70`, `p1_shared_mesh.rs:288-299`).
- **R1 magnitude:** `255·(0.25098 − srgb(0.046201)) = 64.0 − 60.69 = 3.31 > 2` ✓.
- `hashes.edn` matches the R2 findings table for all 12 variants; the changed set (`mesh-manual`, `mesh-unlit`, `ui`, `ui-straight`, `post`, `post-reverse`) is exactly explained by the corpus option changes at `p1_fixture.cljc:60,64` and the `ui`/`post` emitter edits — the six unchanged hashes are consistent with unchanged emission.

## 2. Demo review

**Live sourcing — correct.** `bb.edn:14-16` → `demo/p1_server.mjs:11-14` runs `clojure -Sdeps {:aliases {:p1 {:extra-paths ["test"]}}} -M:p1 demo/p1_shaders_demo.clj`, which emits `fixture/corpus` from the current CLJC and ships `:live` (recomputed) and `:frozen` (`hashes.edn`) hashes. `p1_scene.js:60-77` compiles all 12, hashes with Web Crypto, and fails on drift against **both**. That is a genuine three-way pin, not a self-comparison.

**Zero contamination — confirmed.** A grep of `demo/` for `yang.postgraphics|dao.postgraphics.wgsl|web.wgsl|include_str!` returns only `p1_shaders_demo.clj:6` (`shaders.depth`). No frozen shader namespace, no wire codec, no production renderer. The server binds `127.0.0.1` with an ephemeral port (`p1_server.mjs:25`), serves a fixed three-entry route map (no filesystem path from the request), and sets `no-store`.

**Interactive controls — present and wired.** Depth select, output select, four layer checkboxes, pause button, fps readout (`p1_shaders.html:47-60`); `onchange → refresh` at `p1_scene.js:283`. Stencil path is real: `fs_stencil` with `writeMask:0`/`stencilWriteMask:255`/`passOp:'replace'`, then `compare:'equal'` at ref 1 for the gradient and MSDF (`p1_scene.js:164-180`).

**Things I checked and found correct** (worth recording so they aren't re-litigated): `multiply` (`:6-9`) is a proper column-major product; the rotation-transpose-plus-`10×` translation inverse (`:205-207`) is the correct inverse of the translated model; the hand-built `inverse` projection (`:194`) really does invert `projection` (I multiplied it out); the `paints` byte layout (`:159-162`) lands `mode` at 16 and `stops` at 48 exactly as `Paint` requires; `queue.writeBuffer` snapshots, so reusing the `params` array for `rect` then `text` is safe; `rgba8unorm ↔ rgba8unorm-srgb` `copyTextureToTexture` is format-class compatible; tone mapping is applied **only** for output 2, so no double transfer; the bloom chain binds `blur` as `history` (binding 2) correctly via the null-skipping `draw`.

## 3. New findings

### P2

**N1. The demo forks the perspective math instead of sourcing `depth/perspective`.**
`demo/p1_scene.js:191-196` hand-builds `a = clear ? -30/29 : 1/29`, `b = clear ? -30/29 : 30/29` and the inverse, hardcoding near=1/far=30/sx=1.5/sy=2.4. `demo/p1_shaders_demo.clj:11` exports only `depth/convention`, never the projection. I verified the JS is algebraically correct today — but it is a second implementation of the exact function R6 just hardened. A change to `depth/perspective` (the new finite guard, a reverse-Z coefficient refinement, a different clip convention) will not reach the demo, which will keep rendering the old convention while the hashes still pass. This is the R5 drift class reintroduced in new code. *Fix:* export `(depth/perspective 1.5 2.4 1 30 mode)` and its inverse in the CLJ payload and consume them.

**N2. The headless gate is blind to every preview effect.**
`demo/p1_scene.js:249-266` reads back only the 960×600 scene canvas, sampling `x∈[240,720)`, `y∈[100,500)`. The AO, bloom and cascade canvases are separate 320×200 elements and are **never read back**. So `fs_ssao`, `fs_bloom_extract_r1`, `fs_blur5_x/y_r1`, `fs_taa_init`, `fs_tonemap_reinhard*_r1` and `fs_shadowed` have zero per-pixel evidence on any host, and `nonBlankPixels:[6909,6911,6985,…]` proves only that the mesh viewport is non-blank in six depth/output combinations. Because `checkPixels` runs with the HTML default checkboxes, a regression that blanks *only* the previews still exits 0. The findings acknowledge "preview effects lack per-pixel CPU comparisons", but not that the new automated gate cannot see them at all.

### P3

**N3. Demo glyphs render vertically mirrored.** `demo/p1_scene.js:32-35` emits `uv=(u, 1−v)` while `image()` (`:104-110`) uploads the atlas top-first, so the quad's top edge samples the atlas' bottom row. The "P1" letters appear upside-down — cosmetic, demo-only, but it misleads the human MSDF spot-check.

**N4. The demo atlas is a box-union SDF, not a true MSDF.** `demo/p1_scene.js:39-51` writes channels `[dx, dy, min(dx,dy)]`, whose median is *always* `min(dx,dy)` — the third channel carries no independent information. I hand-checked interior `(20,16)`, counter `(30,28)` and exterior `(11,16)` samples: sign, fill and the q=3 halo width are all correct, so the median/fill/halo path *is* exercised. But it cannot demonstrate MSDF's corner preservation, which is the property §5.1.6 exists for. The field also saturates at 8px via `255*(0.5+v/16)` clamping.

**N5. `ui-binding-contract` pins exact source text including indentation.** `p1_shaders_test.cljc:106-118` asserts substrings such as `"if paints.entries[paint].mode.z == 1u {\n                return color;"`. Any reformatting of the emitter string breaks the test with no semantic change.

**N6. `bilateral-grid-contract`'s model is never executed against the shader.** `p1_shaders_test.cljc:120-131` checks two WGSL substrings plus a parallel Clojure `tap` model. I confirmed by reading `post.cljc:119-141` that they agree, and the three pinned cases (matched extents, half-res color, boundary clamp) are the right ones — but the test would still pass if the WGSL diverged from the model while retaining both substrings. R4's closure is therefore inspection-verified, not execution-verified.

**N7. Auto layout persists outside the mesh probes.** `browser.mjs:37` (UI entry-point pipelines) and `p1_scene.js:131` (every demo pipeline) use `layout:'auto'`, which §6.1 rejects in the portable contract. R10 is closed for the mesh pilots only; explicit-layout reflection for UI/post/cascades remains unexercised.

**N8. Minor demo robustness.** `p1_server.mjs:15` takes the **last stdout line** as JSON, so any trailing Clojure warning breaks startup; `p1_scene.js:275` resets the depth select but leaves output at index 2; `p1_shared_mesh.rs:288-299` drops the depth-clear `RenderPass` without an explicit `.end()` (works today, relies on implicit end); `ui.cljc:17-18` has a leftover mid-sentence docstring wrap ("UI colors / and color texture samples are linear").

## 4. Remaining verification limits

1. No live git/clock/test execution was possible; all green counts (CLJ 105/364, CLJD 7, CLJS 437/54648, Jolt 359/54047 with parity, Cargo 68 both layouts, demo 12/12) are the Orchestrator's reported runs.
2. **Nine mesh frames now have numeric GPU parity on both hosts.** Still no per-pixel GPU evidence for: SSAO, bilateral, TAA, bloom/Reinhard, cascades, and every UI entry point. The demo renders them for human eyes only (N2).
3. UV coverage is **texel selection under a nearest sampler**, not bilinear filtering; the oracle's `(< x 4)` hard switch depends on that. Filtering, mip LOD and wrap modes remain unexercised.
4. `vs_instanced` is pipeline-validated in Chrome but never rendered; the demo does not use it. Stencil is rendered in the demo but never read back.
5. The `reference` oracle hardcodes the transformed normal `[0.5 −0.5 1]` and the two texel choices rather than recomputing them; I verified both by hand, but they are pinned constants, not derived ones.
6. Linear HDR tolerance `max(0.002, 0.002·|ref|)` is still pinned only in test code, not a design doc (§9 "pin separate linear HDR tolerances before runs").
7. Single-device evidence: Chrome 159 / Apple Metal 3 and wgpu 29 / Apple M1 Pro Metal. No Vulkan/D3D12 or non-Apple adapter.
8. §9's "Three workloads" gate and the Mac windowed demo remain P3 items; the new spot-check is a useful human surface but is not a substitute.

## 5. Verdict

**READY.** The three P1 exit criteria at `docs/design/dao.postgraphics.v11.md:507` hold: identical hashes for identical inputs across CLJ/CLJS/CLJD/Jolt/native, the baseline inventory green including the Jolt lane with JVM count parity, and CPU-covered readbacks within 0/255 SDR and ≤0.000243 linear — now over **nine** frames instead of four, with an analytic oracle I independently reproduced. The frozen v10 shaders, production renderers and wire codecs are untouched, and the demo introduces no frozen or wire dependency.

R1–R11 are all closed. Carry **N1** (source the projection from `depth/perspective`) and **N2** (extend the headless readback to the preview canvases, or state the gate's boundary explicitly) into P2 as work items; neither blocks P1 exit, but N1 is the same drift class the R2 round just finished eliminating, and N2 is the difference between "a human can look at it" and "the gate checks it".
