Created-GMT: 2026-12-15 08:11:50 GMT
Created-Local: 2026-12-15 15:11:50 +0700
Coding-Agent: qwen
Session-ID: e27310fd-716d-4818-a9ca-4b58fb95f50c
# Task: dao-postgraphics-v11-p1-shared-shaders-review
Role: Reviewer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 15:11:50 +0700 | Status: completed | Rationale: Cross-family adversarial review of P1 shared shader source deliverables

---

Completed-GMT: 2026-12-15 08:58:40 GMT
Completed-Local: 2026-12-15 15:58:40 Asia/Ho_Chi_Minh (+07)

# Review — dao-postgraphics-v11-p1-shared-shaders

**Verdict: READY** for P1 exit. No P0 or P1 findings. Four P2 and seven P3 findings, all coverage/contract-drift hazards rather than gate failures. The three P1 exit criteria in `docs/design/dao.postgraphics.v11.md:507` are met by the evidence below.

## Method and tool limits (read first)

This run had **no shell, no `agent`, and no `skill` tool** — all three were denied by the non-interactive permission runtime. I could not execute `git diff`, `date`, `shasum`, or any test command. Everything below is from `read_file`/`grep_search`/`glob` plus the frozen git snapshot supplied at session start. Consequences:

- The completion timestamp above is **estimated**, anchored to the prompt's `Created-GMT: 2026-12-15 08:11:50`, not a measured clock reading.
- Frozen-baseline preservation is verified from the **session-start git snapshot**, not a live `git diff ede6506e`. That snapshot lists exactly two tracked modifications (`native/jolt-wgpu/Cargo.toml`, `src/dev/jolt_j2_lane.clj`); every other P1 path is untracked (`??`). That is sufficient to conclude no frozen file was mutated, but it is a snapshot, not a live re-check.
- All numeric test/hash results are **the Orchestrator's and implementer's reported runs**, which I did not re-execute. I independently re-derived the fixture math by hand (below) and cross-checked `hashes.edn` against the findings table.

## 1. Suite completeness and Layer 2 isolation — PASS

All five suites are present and emitted from portable `.cljc`: `ui` (2 variants), `mesh` (4), `mesh_unlit` (2), `cascades` (2), `post` (2) = 12, enumerated at `test/dao/postgraphics/p1_fixture.cljc:72-84`.

Dependency closure is clean. The only non-`shaders.*` requires in the whole corpus are `dao.host.{bytes,hash,text}` at `src/cljc/yang/postgraphics/wgpu/shaders/source.cljc:2-5`. Those are the sanctioned primitive profile (`src/cljc/dao/host/hash.cljc:1-12`, reader-conditional `:clj/:cljs/:cljd`), not Layer 3. **Zero** `dao.nao.*`, DOM, or FFI imports. A repo-wide grep for `yang.postgraphics.wgpu.shaders` returns only the corpus itself, `p1_fixture.cljc`, `p1_shaders_test.cljc:12`, and the design doc — **no production renderer or wire codec is wired to the candidate**, so P1 isolation holds.

Layouts re-derived and confirmed against the emitters:

| Block | Claim | Verified |
|---|---|---|
| `mesh-bindings` (`source.cljc:40`) | stride 48, loc 0/1/2/3 @ 0/12/20/32; Matrices 192 B | 12+8+12+16=48; 3×64=192 ✓ |
| `Lighting` (`mesh.cljc:15-20`) | 3×16 B header + 48 B `Light` records | `array<Light>` align 16 at offset 48 ✓ |
| `Parameters` (`ui.cljc:18-28`) | 192 B | 64 + 8×16 = 192 ✓ |
| `Paint` (`ui.cljc:30-35`) | 560 B ×2 | 48 + 16×32 = 560 ✓ |
| `Instance`/`Instances` (`ui.cljc:182-193`) | 48 B header, 48 B records | 16+16+4+4+8=48; 16+32=48 ✓ |
| post `Parameters` (`post.cljc:22-26`) | 144 B | 64+64+16=144 ✓ |
| cascades `Shadows` (`cascades.cljc:24-27`) | 16 B header + 4×80 B | 16 + 4×(64+16) = 336 ✓ |

WGSL syntax is proven, not just asserted: `browser.mjs:14-22` creates all 12 modules and fails on any `getCompilationInfo()` error; Naga validates the three mesh variants via `create_shader_module` in the probe. `select()` argument order was checked at every site (`source.cljc:24,28,35`, `cascades.cljc:62,69`, `post.cljc:87,88,91,101,105,107`) — all correct.

## 2. P1 correctness fixes — PASS (by inspection; GPU-unexercised except mesh)

- **Depth** (`depth.cljc:13-27`): standard `a=-far/span, b=-near·far/span` gives ndc 0 at `z=-near`, 1 at `z=-far`; reverse `a=near/span, b=near·far/span` gives 1 and 0. I re-derived both against the fixture's `near=0.125, far=1024` and reproduced the exact coefficients in `mesh.txt` rows 3–4 (`-1.0001220852154804`, `-0.12501526065193505`, `1.2208521548040532E-4`). `raw-webgpu-depth` (`p1_shaders_test.cljc:20-35`) independently pins standard against the frozen `math/build-camera` (`math.cljc:486-505`, which uses `far/(near-far)` — algebraically identical) and checks the large-ratio reverse coefficient.
- **SSAO** (`post.cljc:46-110`): texel-center reconstruction `(xy+0.5)/extent` at `:50`; clear-depth rejection via `DEPTH_CLEAR` at `:49`; `|w|>1e-6` guard at `:52`; normal flipped toward the camera at `:87-89` with a perspective/ortho discriminator on `projection[2].w`; view-space bias `max(options.y,0)` and range gate at `:105-107`. This is a genuine repair of the frozen `post.wgsl:38-40,52`, which hardcoded `d >= 1.0`, used raw `dpdx/dpdy` of view position, never oriented the normal, and compared in NDC units.
- **Cascade guard** (`cascades.cljc:52-72`): `!(point.w > 1e-6)` and `!all(...)`/`!(z>=0 && z<=1)` are NaN-safe rewrites of the frozen `point.w <= 1e-6` / `any(... > ...)`; bias sign flips with `REVERSE_DEPTH` at `:62` and the compare flips at `:69`; `min(count,4u)-1u` at `:76` fixes the frozen unbounded `count.x - 1u` (`cascades.wgsl:60`).
- **Output transfer** (`source.cljc:17-30`): three distinct paths, all three exercised on GPU — manual sRGB (`mesh-manual`), hardware sRGB (`mesh-attachment`, clamp-only), linear HDR (`mesh-linear`, identity, blue channel 2.09 > 1 retained).
- **Bloom/Reinhard** (`post.cljc:196-219`): threshold extract → separable 1/16·(1,4,6,4,1) blur → `exposed/(1+exposed)`. Transfer applied **only** at the tone-map entry points, matching §5.1.1 "apply output transfer exactly once".
- **MSDF** (`ui.cljc:135-160`): median-of-3, `sd=(median-0.5)·pixelRange`, `sd+0.5` fill, `sd+q+0.5` halo, premultiplied fill-over-halo at `:155-159` — matches §5.1.6 exactly. Alpha-coverage branch reads `texel.a` alone (`:143`).
- **Stencil**: `fs_stencil` present at `ui.cljc:171-173`.

## 3. Pilots and frozen traces — PASS, with a degenerate fixture

The CPU reference **is independent, not tautological**: `p1_shaders_test.cljc:38-41` calls the frozen oracle `raster/shade-mesh-fragment`, separate code from the emitter. I re-derived the expected channels by hand: `srgb→linear([0.25,0.5,0.75]) = [0.0508761, 0.2140411, 0.5225216]`; ×0.5 ambient → sRGB encode → ×255 round-half-up = **[44, 92, 140]** ✓; ×4 → **[0.2035044, 0.8561646, 2.0900862]** ✓. Clip/depth outcomes also re-derived: `z=-0.0625` → ndc −1.00012 (clipped), `z=-0.5` → ndc 0.75009 (fails `less`), `z=-0.25` → ndc 0.50006 (visible); reverse mirrors correctly. Pixel (0,0) maps to ndc (−0.875, 0.875), outside the triangle → clear black ✓.

`hashes.edn` matches the findings table for all 12 variants; `frozen-shader-content` (`p1_shaders_test.cljc:48-58`) re-emits and re-hashes independently and byte-compares the three committed `.wgsl` files. Tolerances are pinned identically in both hosts: SDR ≤2/255 (`p1_mesh_test.cljs:33`, `p1_shared_mesh.rs:243`), HDR `max(0.002, 0.002·|expected|)` (`p1_mesh_test.cljs:31`, `p1_shared_mesh.rs:225`). The probe's manual f16 decoder (`p1_shared_mesh.rs:18-29`) is correct and asserts `exponent < 31`.

**But the fixture is degenerate**, which is the substance of findings R2 and R3 below.

## 4. Frozen baseline preservation — PASS

Per the session-start snapshot, the only tracked modifications are `Cargo.toml` (adds `[[test]] p1_shared_mesh`, `required-features = ["test-readback"]`, lines 38-41) and `jolt_j2_lane.clj` (adds `dao.postgraphics.p1-shaders-test` to `postgraphics-suites:145`, adds `dao.postgraphics.web.p1-mesh-test` to the browser exclusion list at `:160`, JVM parity classpath `-A:jolt-test` at `:801`). The J2 manifest guard (`jolt_j2_lane.clj:407-448`) globs `*_test.*` under `test/dao/postgraphics`, so both new test files are accounted for and `p1_fixture.cljc` is correctly not inventoried. `native/jolt-wgpu/src/{ui,mesh,mesh_unlit,cascades,post}.wgsl`, `dao/postgraphics/wgsl.cljc`, and `web/wgsl.cljs` are absent from the modified list. I read all five frozen `.wgsl` files and the legacy trio and confirmed the candidate is a **parallel** corpus, not an edit of them.

---

## Findings

### P2 — moderate

**R1. CPU oracle and candidate shader use different texture-modulation transfer order; the white texture hides it.**
`src/cljc/yang/postgraphics/wgpu/shaders/mesh.cljc:38` computes `texel.rgb * linear_rgb(f.color.rgb)` (decode color, multiply in linear). The designated CPU oracle `src/cljc/dao/postgraphics/raster.cljc:304-310` computes `srgb->linear(texel * color)` — the frozen order, matching `native/jolt-wgpu/src/mesh.wgsl:24` and `mesh_unlit.wgsl:14`. The candidate's order is the physically correct one, but the two now disagree in general. `p1_shaders_test.cljc:38-41` passes no `:texture`, and both pilots bind a white 1×1 texel (`browser.mjs:32-38`, `p1_shared_mesh.rs:88-101`), so `texel=1.0` makes them coincide exactly.
*Failure scenario:* a mid-gray sRGB texel 0.5 with vertex color 0.5 → oracle `linear(0.25)=0.05088` → 64/255; candidate `0.21404×0.21404=0.04581` → 60/255. **≈3.3/255, above the P1 gate.** Any future textured-mesh parity test against `raster.cljc` will fail, or the oracle will be silently "corrected" to match. §7 already anticipates "independent fixtures for uncovered effects" — record this divergence explicitly before P2.

**R2. The GPU pilot exercises almost none of the lit-mesh or non-mesh code paths.**
`p1_fixture.cljc:24` emits **zero normals** (`0 0 0`); `:36` sets specular color black; `:37` sets emissive black; `:38` is a single ambient light (`kind.x=0`), which `mesh.cljc:48-51` short-circuits with `continue`. The texture is white and 1×1, so UV interpolation and `:srgb-unorm` texture decode are never sampled meaningfully. Consequently **unexercised on any GPU**: the inverse-transpose normal transform (`mesh.cljc:33`), N·L diffuse, Blinn-Phong specular (`:62-63`), point-light attenuation (`:56-60`), emissive add (`:65`), the `arrayLength` count clamp (`:45`), and all of `ui`, `cascades`, `post`, `mesh-depth`, `mesh-unlit` beyond module compilation. Only 3 of 12 variants ever get a pipeline/bind group. The findings report acknowledges the suite-level gap but not the *within-mesh* degeneracy.

**R3. UI color-space and binding contract changed with no test or pilot pinning it.**
`ui.cljc:112-115` now applies `output_rgb` inside `output_color`, and the docstring (`:10-11`) declares UI colors **linear**; the frozen `ui.wgsl:100-103` applies no transfer and treats stops as sRGB-encoded. `gradient` (`ui.cljc:103-107`) keeps the same `mode.z==1` polarity (linear-space mix) but now encodes→mixes→decodes for the default path, which is only correct for linear inputs. Separately, the instanced path moved from `@group(2)` (`wgsl.cljc:110`) to `@group(3)` (`ui.cljc:194`), and the group-0 block changed from `Uniforms{mvp,model,modelInv}` (`wgsl.cljc:83-87`) to `Parameters{transform,rect,radii,…}` — same 192 bytes, **incompatible contents**. `Paint.reserved` was renamed `padding` (`ui.cljc:33` vs `ui.wgsl:16`). `fs_fill`, `fs_image`, `vs_instanced` have no coverage at all. A P2/P3 host migrating instanced or gradient draws will bind the wrong block or supply sRGB colors into a linear pipeline. The instance *record* layout is faithfully preserved (48 B, same rotation math, plus a new `arrayLength` clamp at `:196`), so this is a contract-documentation/migration hazard, not a layout bug.

**R4. Bilateral filter mixes color-texel and depth-texel units.**
`post.cljc:129` offsets by `vec2(x,y)/vec2(size)` where `size = textureDimensions(current)` (`:122`), but the depth tap at `:130` resolves through `depth_size = textureDimensions(aux_depth)` (`:123`). When color and depth extents differ (half-res AO, the normal case for a separable blur chain), the spatial σ is applied in the wrong texel grid. The frozen `post.wgsl:69-71` had the same coupling, so this is inherited, but the new docstring explicitly promises "sigmas … in pixels", which is only true at matched resolutions.

### P3 — minor / cleanup

**R5. Native and browser frame tables can drift apart.** `p1_shared_mesh.rs:109-135` hardcodes `(source, format, compare, clear)` in Rust; `p1_fixture.cljc:49-58` hardcodes the same four frames in EDN, including `:compare "less"` / `:clear 1` as literals rather than deriving them from `depth/convention` (`depth.cljc:5-11`). Nothing cross-checks the two, and `depth/convention`'s compare/clear pairing is never asserted by any test. A change to one host's pairing would leave the other silently testing the old convention.

**R6. `depth/perspective` does not validate near/far.** `depth.cljc:19-27` divides by `(- far near)` with no guard for `near ≤ 0`, `far ≤ near`, or `near == far`, yielding Inf/NaN. This matches the frozen `math/build-camera:493` (also unguarded), so it is not a regression — but `convention`, `output-transfer` and `mesh-image` all fail closed on unknown keywords, so the new public Layer-2 API is inconsistently defensive.

**R7. Post fullscreen triangle always emits `z = 0`.** `post.cljc:40` is depth-mode-independent. Under reverse-Z with `:greater` and clear 0, a post pass that leaves depth testing enabled would fail every fragment. Inherited from `post.wgsl:22`; post passes are expected to disable depth, but the emitter neither documents nor enforces that while it *does* parameterize `DEPTH_CLEAR`.

**R8. Fixture literal vs exported trace differ in the last digit.** `p1_fixture.cljc:67,69` carries `2.0900862158735683`; `mesh.txt:8` carries `2.0900862158735682`. These parse to the same double (which is why `frozen-shader-content` passes, since it compares parsed rows, not text), but regenerating `export.clj` under a different host printer will churn the frozen trace bytes.

**R9. Specular clamp diverges from frozen.** `mesh.cljc:62` clamps `nh` to `1e-6`; `mesh.wgsl:33` clamps to `0.0`. This hardens `pow(0,0)` but is an undocumented numeric divergence (below 2/255 for any sane shininess).

**R10. Both pilots use auto layout.** `browser.mjs:49` (`layout: 'auto'`) and `p1_shared_mesh.rs:145` (`layout: None`). Acceptable for a probe, but §6.1 rejects `layout: "auto"` in the portable contract, so the pilots do not exercise the explicit bind-group-layout reflection P2/P3 will require. Relatedly, the `:depth` image variant (`source.cljc:64-65`) needs a non-filtering sampler per its docstring, and no pilot ever creates that bind group — sampler/depth-texture compatibility is unverified.

**R11. Dead validation call.** `cascades.cljc:12` invokes `(depth/convention depth-mode)` solely for its throw and discards the result. Intentional, but reads as an accident; a comment or an explicit `assert`-style helper would be clearer.

---

## Remaining verification limits (clean list)

1. **No live git/clock/test execution was possible** in this run (shell, `agent`, `skill` denied). Frozen-file preservation rests on the session-start snapshot; all green test counts are reported, not re-run.
2. **Visual parity unexercised on GPU:** AO/SSAO, bilateral, TAA, bloom/Reinhard, cascades (both depth modes), UI rrect/gradient/glyph/shadow/blur, stencil ops, instanced/fill/image entry points, and the `:depth` image variants. Nine of twelve variants are compile-validated only.
3. **Within-mesh parity unexercised:** normals, directional/point lights, specular, emissive, non-white textures, sRGB texture views, UV interpolation (R1/R2).
4. **`bb test:jolt-postgraphics` is covered** — `bb.edn:230-233` routes to the J2 lane, whose inventory now includes `p1-shaders-test` (`jolt_j2_lane.cljc:145`); the findings report 15 namespaces / 355 tests / JVM count parity. No additional Jolt work is needed for P1.
5. **No runnable human spot-check demo exists for the candidate corpus.** Both pilots are 8×8 headless readbacks of three triangles. §9's "Three workloads" gate (nested stencil UI with outlined curved text, skinned glTF PBR, YUV+3D+UI) and the Mac windowed demo remain open; they are P3 gates, not P1, but nothing in this deliverable lets a human look at AO, cascades, MSDF halos or bloom.
6. **Linear HDR tolerance (0.002 abs / 0.2% rel) is pinned only in test code**, not in a design doc, against §9's "Pin separate linear HDR tolerances before runs".
7. **Single-device evidence:** Chrome 159 / Apple Metal 3 and wgpu 29 / Apple M1 Pro Metal, both Cargo layouts. No Vulkan/D3D12 or non-Apple browser adapter was exercised.

## Verdict

**READY.** P1's three exit criteria are satisfied: 12 variants hash-pinned and cross-checked on CLJ/CLJS/CLJD/native, the baseline inventory is green including the Jolt lane, and the CPU-covered readbacks are within 0/255 SDR and 0.000243 linear. The frozen v10 shaders, production renderers and both wire layouts are untouched, and the candidate is not wired into any production path.

Carry R1–R4 into P2 as explicit work items — R1 in particular should be resolved (either reconcile the oracle or declare an independent textured-mesh fixture) **before** any textured-mesh parity claim is made, since the current trace cannot detect a >2/255 transfer-order error.
