Completed-GMT: 2026-12-21 18:22:06 GMT
Completed-Local: 2026-12-22 01:22:06 +0700
Coding-Agent: codex
Model: gpt-6.2-sol

# P3 close-out engineering

**PREP only. Execution requires owner ratification per [V:498][u7].** The Mac demo, signed Flutter workload disposition and remaining umbrella-gate conditions still apply. This round changed no baseline files and ran no retirement. Base `56a7bbc49d9a23ae9f7005bb99a9a4b18b90ca5e` was the fetched `origin/master` tip. All changes are on `feat/p3-closeout-prep`.

## wgpu upgrade precondition

Cloned [gfx-rs/wgpu](https://github.com/gfx-rs/wgpu) into `/tmp/wgpu-check` and checked out `v31.0.1`. Used `git show` for the exact patches, `git tag --contains` for release ancestry, and `git grep` on each v29.0.0–v29.0.4 tree for the #9551 code changes so a cherry-pick with a different SHA would be detectable. Compared the tagged changelogs and corresponding API/core/HAL source. These are source and release checks. The datomworld wgpu pin remains `=29.0.4`.

| Upstream change | First released tag and containment | Checkout-verified finding |
| --- | --- | --- |
| [#9551](https://github.com/gfx-rs/wgpu/commit/d73c7560b4be124e4ae27fd8c6147a51a6591714) · DX12 multi-planar copies | **v30.0.0** (`8bf3e5ff4`). Present in v30.0.0–v30.0.2 and v31.0.0–v31.0.1. No backport signature in v29.0.0–v29.0.4. | Core admits one NV12/P010 source plane into a matching single-plane destination and bounds-checks source origin and extents in plane texels. DX12 fixes both buffer-texture directions and selects the correct plane subresource for copies and views. |
| [#9624](https://github.com/gfx-rs/wgpu/commit/0a8aefdad0423ee8f4f758a2707bd114be73437f) · Metal NV12/P010 | **v31.0.0** (`a2491cfa2`), also in v31.0.1 (`c1581b33f`). The v30 tags exclude the change. | Metal advertises NV12/P010 and represents the planes as separate Metal textures. The patch touches `CHANGELOG.md`, `wgpu-types/src/features.rs` and `wgpu-hal/src/metal/{adapter,command,device,mod,surface}.rs`. |

### Exact #9551 diff

| Changed file | Change |
| --- | --- |
| `CHANGELOG.md` | Describes plane extraction, DX12 plane wrapping and buffer-copy/view fixes. |
| `tests/tests/wgpu-gpu/planar_texture/mod.rs` | Adds an NV12 test that uploads unequal patterns to both planes, copies into `R8Unorm` and `Rg8Unorm` textures, and checks byte-identical readback. The new round trip uses NV12. The core rule also handles P010. |
| `wgpu-core/src/command/transfer.rs` | Adds the planar-to-single-plane compatibility branch to `copy_texture_to_texture`, checks plane width and height against source origin and copy size, permits the chosen source aspect and keeps the full destination-aspect requirement. |
| `wgpu-hal/src/auxil/dxgi/conv.rs` | Resolves a single planar aspect to its DXGI copy-footprint format, covering buffer-to-texture and texture-to-buffer including staged upload. |
| `wgpu-hal/src/dx12/device.rs` | Computes the view subresource from the selected plane and initializes the optional plane override on raw and allocated textures. |
| `wgpu-hal/src/dx12/mod.rs` | Adds `Texture::with_plane_slice` and applies the override in `calc_subresource_for_copy`. Ordinary surface images have no override. Importers must uphold the documented aliasing and synchronization obligations. |
| `wgpu-hal/src/dx12/view.rs` | Uses the aspect-derived or overridden plane for D2/D2Array SRV, UAV and RTV descriptors. |

The existing tagged `wgpu-hal/src/dx12/command.rs` routes texture-to-texture and both buffer-texture directions through those helpers. #9551 changes the helpers and core validation. The new compatibility branch is directional, from a planar source to a single-plane destination.

### §6.5 migration checklist

| Roadmap item | Tagged result and migration |
| --- | --- |
| `frame.present()` → `queue.present(frame)` | **30.0.0, [#9361](https://github.com/gfx-rs/wgpu/pull/9361).** Correct the PR attribution from #9109. The method stays in 31. Preserve same-task presentation and the existing `:presented` contract. In 31, optional `present_with_damage` is separate ([#10152](https://github.com/gfx-rs/wgpu/pull/10152)). |
| WGSL integer I/O | **30.0.0, [#9321](https://github.com/gfx-rs/wgpu/pull/9321).** Add explicit `@interpolate(flat)` to inter-stage integer varyings. Apply the rule at stage boundaries. Audit the stage interfaces of the shared P010 shaders that sample `R16Uint`. [#9351](https://github.com/gfx-rs/wgpu/pull/9351) is the separate v30 change to optional vertex buffer slots. |
| `Features` split | **Already in 25.0.0, [#6905](https://github.com/gfx-rs/wgpu/pull/6905) and [#7086](https://github.com/gfx-rs/wgpu/pull/7086).** Tagged v29.0.4, v30.0.0 and v31.0.1 all have the `features_wgpu` and `features_webgpu` fields. Use named masks in the native handler and keep upstream raw bits out of the portable wire. Preserve the seam's word partition and the v1 codec's WebGPU-only field. |
| `Queue::submit` → `Option<SubmissionIndex>` | **31.0.0, [#10218](https://github.com/gfx-rs/wgpu/pull/10218).** v30 returns `SubmissionIndex`. On native, `None` means the submission failed before reaching the driver. Emit no acceptance/completion fact and install no fence wait for that result. On upstream WebGPU, `None` is always returned because waiting for a specific index is unsupported. Keep that distinction in the host handler. |
| `STRICT_WEBGPU_COMPLIANCE` | **30.0.0, [#9586](https://github.com/gfx-rs/wgpu/pull/9586).** Keep the native capability probe outside strict mode because strict mode can reject an adapter, filter features and change limits. In both checked release lines, `wgpu-core/src/instance.rs` masks with `all_webgpu_mask() \| EXEMPT_FEATURES`. `wgpu-core/src/limits.rs` explicitly exempts NV12, P010, EXTERNAL_TEXTURE and 16-bit normalized formats. The roadmap's claim that the flag masks those three media features is incorrect. The 31 release adds strict-mode adapter reuse and device-limit changes. |
| Metal alpha mode | **31.0.0, [#9922](https://github.com/gfx-rs/wgpu/pull/9922).** Metal advertises `PreMultiplied` in place of `PostMultiplied`. Select a supported alpha mode for transparent surfaces. |
| Metal sampler array limit | **31.0.0, [#10649](https://github.com/gfx-rs/wgpu/pull/10649).** `wgpu-hal/src/metal/adapter.rs` lowers the Apple7-and-later/Mac2 family branch from 1,024 to 996 samplers per shader stage for binding arrays. Check this limit when deriving capacity. |
| `UNRESTRICTED_BYTES_PER_ROW` | **31.0.0, [#10619](https://github.com/gfx-rs/wgpu/pull/10619).** For buffer–texture copies the feature replaces the 256-byte row-pitch alignment requirement with texel-block-copy-size alignment. Probe it and retain padded copies when unavailable. DX12 support depends on the device's unrestricted-pitch capability. |
| Version floor | Keep **30.0.2** as the roadmap floor. The [v30.0.1 notes](https://github.com/gfx-rs/wgpu/releases/tag/v30.0.1) already include the Vulkan acquire-fence fix [#9855](https://github.com/gfx-rs/wgpu/issues/9855) and dynamic loading for the macOS startup failure [#10067](https://github.com/gfx-rs/wgpu/issues/10067). The [v30.0.2 notes](https://github.com/gfx-rs/wgpu/releases/tag/v30.0.2) add the required HDR/P3 color-space indirection fix [#10175](https://github.com/gfx-rs/wgpu/pull/10175). Prefer **31.0.1+** per the roadmap. The [31.0.1 patch](https://github.com/gfx-rs/wgpu/releases/tag/v31.0.1) fixes dependency resolution for `wgpu-sync`. |

The [v31.0.0 notes](https://github.com/gfx-rs/wgpu/releases/tag/v31.0.0) also add `DeviceDescriptor::default_queue`, texture view `swizzle`, and `TextureDescriptor::texture_binding_view_dimension`. Check explicit descriptor literals and drop native mapped buffer views before unmap/destroy/poll/submit/configure as described in those notes. The obsolete `parking_lot` Cargo feature also drops in 31. These are upgrade-PR checks alongside the requested §6.5 rows.

## U7 file manifest

The machine-readable [manifest and pow ledger](../../tools/u7-retirement-manifest.json) drives the audit. The 21 baseline test paths come from `git ls-tree -r --name-only 2da7f24a0 -- test/dao/postgraphics/`, the commit that introduced v11. [V:528][audit] requires mapping the tests with zero lost behavioral coverage. Five files are whole-file deletion candidates after their gates. Fifteen contain assertions to preserve or transplant and one directly tests the retained CPU oracle. Some mapped gate results cover only a subset of an old suite. Those rows give the surviving coverage obligation.

### Evidence referenced by the manifest

- **A** · [§9.5][parity] workloads A/B/C and strict probes. [U5 acceptance][u5], [piecewise replay review][srgb], [falsifiers][falsifiers] and [Kraken D3D12/WARP 6/6][warp]. The piecewise run reproduced 44/44 four-lane cells. WARP certifies correctness for the sign-off streams.
- **B** · v11 §9 Terminal portability, Compiler boundaries, Composition and Cadence. [D2 browser review][d2], the shared `test/yang/postgraphics/wgpu/composer_test.cljc`, `test/dao/nao/wgpu/web_test.cljs` and portable `test/dao/postgraphics/wgpu/terminal_test.cljc`.
- **C** · v11 §9 Cache and custody, Atlas and transients. [D1 four-runtime coverage map][d1] and `test/dao/nao/wgpu/boundary_test.cljc`.
- **D** · v11 §9 Terminal portability and [W §9.1–4][parity] stream/lifecycle checks. [U2 seam acceptance evidence][u2] and [chain12 tracker][chain].
- **G** · v11 §9 Geometry. [D1 migrated raster/geometry evidence][d1] and `test/yang/postgraphics/wgpu/{ui,text,math,packing,raster}_test.cljc`.
- **N** · v11 §9 Native boundary, [U2 seam review][u2] and [chain12][chain]. The surviving targets include `test/dao/nao/wgpu_batch_check.jolt`, `test/dao/nao/wgpu/{flat_codec,batch_abi}_test.cljc` and `native/jolt-wgpu/src/batch/ffi_tests.rs`.
- **P** · v11 §9 Peer honesty and [V:498][u7] GUI/Canvas prerequisites. [P2 peer/migration disposition in the tracker][chain], `test/dao/gui/compiler_test.clj` and [architect P1–P3 Flutter packet][flutter]. Signed runtime inventory, pinned-SDK Canvas soak and the surviving-tree audit remain cutover requirements. The [consumer inventory][inventory] is a draft.
- **S** · v11 §8 P1 shared-source gate, [P1 review][p1], `test/dao/postgraphics/p1_shaders_test.cljc` and `test/dao/postgraphics/web/p1_mesh_test.cljs`. Add the [piecewise re-pin][srgb] for shared transfer claims.
- **W** · v11 §9 W2 ([ratified full-path bounds][w2]) and [U6 flat-v1 encode gate][u6]. Both measurements retain their own scoped baselines.

`delete`, `owner-delete` and `test-delete` are the gross deletion projection. `rewrite`, `test-migrate` and `test-keep` identify files that carry surviving behavior. A test moved out of its original path requires updating its manifest disposition with the verified replacement. The [§7 transplant ledger][transplant] and the [atomic coverage rule][cutover] govern the cutover.

| Path | Disposition | Replacement evidence and remaining check |
| --- | --- | --- |
| `src/cljs/dao/postgraphics/web/gpu.cljs` | delete | B/A · Candidate command dispatch and workload A/B/C replay. Transplant remaining peer-facing behavior with web/gpu_test.cljs. |
| `src/cljs/dao/postgraphics/web/gpu/device.cljs` | delete | B/D · Web device attach and loss through the thin executor and shared boundary. |
| `src/cljs/dao/postgraphics/web/gpu/draw.cljs` | delete | B/A · Shared ordered pass emission, workload A stencil and B/C depth and overlays. |
| `src/cljs/dao/postgraphics/web/gpu/lifecycle.cljs` | delete | B/D · Shared accepted, presented and retired states, with epoch recovery. |
| `src/cljs/dao/postgraphics/web/gpu/resources.cljs` | delete | C/B · Shared custody, transients, atlas and residency budgets. |
| `src/cljs/dao/postgraphics/web/pipeline.cljs` | delete | B/A/S · Explicit pipeline descriptors and shared A/B/C specializations. |
| `src/cljs/dao/postgraphics/web/wgsl.cljs` | delete | S/A · Shared corpus and re-pinned sRGB replay. Browser entry in pow ledger. |
| `src/cljc/dao/postgraphics/wgsl.cljc` | delete | S/A · Packed12F built-ins give way to shared UI, text and workload A shaders. |
| `src/cljc/dao/postgraphics/binary.cljc` | delete | N/W · Flat v1 bytes and independent Rust reader replace the legacy descriptors, ops and poll formats. |
| `src/cljc/dao/postgraphics/wgpu_renderer.cljc` | delete | C/B/A · Shared compile, custody and pass sequencing. Reconcile the renderer test coverage before removal. |
| `src/cljc/dao/postgraphics/mock_wgpu.cljc` | delete | C · Command-map mock admission, delayed facts and certified retirement. |
| `src/cljc/dao/postgraphics/lowering.cljc` | delete | B/A/P · World admission and Yang compilation cover the candidate. Port any remaining peer calls and retire flat lowering atomically. |
| `src/cljc/dao/postgraphics/validation.cljc` | delete | B/C · Layer-1 admission plus physical validation at the shared boundary. Preserve pure predicates and coverage mapped in lowering_test.cljc. |
| `src/jolt/dao/postgraphics/wgpu.jolt` | delete | N/W · dao.nao.wgpu batch FFI, dispatch and flat-v1 transport. Migrate SDL and launcher consumers. |
| `native/jolt-wgpu/src/legacy.rs` | delete | N · Batch exports and lifecycle, readback and ownership checks. Migrate remaining legacy callers. |
| `native/jolt-wgpu/exports-legacy.darwin` | delete | N · Audited batch export list in exports.darwin. Mac demo is still a cutover gate. |
| `native/jolt-wgpu/src/ui.wgsl` | delete | S/A · Shared UI shader, stencil and outlined text in workload A. Native pow ledger. |
| `native/jolt-wgpu/src/mesh.wgsl` | delete | S/A · Shared lit mesh, animated PBR in B and the 3D layer in C. Native pow ledger. |
| `native/jolt-wgpu/src/mesh_unlit.wgsl` | delete | S/A · Shared unlit and depth variants, P1 shared mesh and parity depth probes. Native pow ledger. |
| `native/jolt-wgpu/src/post.wgsl` | delete | S/A · Shared post corpus and transfer/depth probes. Retain independent CSM/SSAO/TAA oracle tests where parity fixtures lack those cases. |
| `native/jolt-wgpu/src/cascades.wgsl` | delete | S/A · Shared cascades and shadow/depth probes. Retain separate cascade regression coverage. |
| `src/cljd/dao/postgraphics/flutter/gpu.cljd` | owner-delete | P · Canvas build and peer honesty evidence. P1–P3 and owner workload disposition required for Android GPU removal. |
| `src/shaders/simple_mesh.frag` | owner-delete | P · Flutter GPU-only fragment shader. Same signed inventory and Canvas disposition as flutter/gpu.cljd. |
| `src/shaders/simple_mesh.vert` | owner-delete | P · Flutter GPU-only vertex shader. Same signed inventory and Canvas disposition as flutter/gpu.cljd. |
| `src/shaders/simple_mesh.shaderbundle.json` | owner-delete | P · Flutter GPU-only shaderbundle recipe, subject to signed workload disposition. |
| `assets/shaders/simple_mesh.shaderbundle` | owner-delete | P · Flutter GPU-only compiled bundle, subject to signed workload disposition. |
| `assets/shaders/simple_mesh.shaderbundle.sha256` | owner-delete | P · Stamp for the Flutter GPU-only bundle, subject to signed workload disposition. |
| `bin/compile-shaders.sh` | owner-delete | P · Flutter GPU-only bundle build script, subject to signed workload disposition. |
| `src/cljs/dao/postgraphics/web.cljs` | rewrite | B/P · Keep browser shell, replace legacy GPU dispatch and wire Canvas to the supported software projection. |
| `src/cljs/dao/postgraphics/web/canvas.cljs` | rewrite | P · Keep the Canvas peer and paint-3d!, remove frozen renderer/lowering dependencies. |
| `src/cljd/dao/postgraphics/flutter.cljd` | rewrite | P · Keep backend honesty and Canvas shell while removing Flutter GPU entry points and legacy lowering references. |
| `src/cljd/dao/postgraphics/flutter/canvas.cljd` | rewrite | P · Keep Canvas paint and software preflight coverage. |
| `src/cljd/dao/postgraphics/flutter/texture.cljd` | rewrite | P · Preserve peer CPU texture and sampler helpers. Remove only GPU-owned branches identified by the signed inventory. |
| `pubspec.yaml` | rewrite | P · Remove Flutter GPU dependency and shaderbundle registration when the GPU-only assets are retired. |
| `pubspec.lock` | rewrite | P · Regenerate the pinned Flutter dependency lock as part of the standalone peer rebuild. |
| `android/app/src/main/AndroidManifest.xml` | rewrite | P · Remove the Flutter GPU opt-in after the owner workload disposition and Canvas soak. |
| `src/jolt/dao/sdl3/sdl3.jolt` | rewrite | N · Keep SDL host surface ownership and move the frozen Jolt ABI caller to the batch seam before the Mac demo and standalone rebuild. |
| `src/cljc/dao/gui/compiler.cljc` | rewrite | B/P · P2 World emission and GUI Canvas evidence. Remove the flat-op producer at cutover with the GUI contract change. |
| `docs/design/dao.gui.v2.md` | rewrite | B/P · Adopt the World-emission GUI contract at cutover. |
| `src/cljc/dao/postgraphics/terminal.cljc` | rewrite | B/C · Keep cursor and presentation ownership. Reconcile legacy terminal tests during migration. |
| `native/jolt-wgpu/src/lib.rs` | rewrite | N · Remove legacy cfg/include and wire helpers that have no batch callers. |
| `native/jolt-wgpu/src/context.rs` | rewrite | N/S · Preserve isolation and readback behavior while removing baked shader includes and pipeline selection. |
| `native/jolt-wgpu/src/replay.rs` | rewrite | N · Replace Layout-1/2 decoder and replay per §7, using the generic object tables and batch replay. |
| `native/jolt-wgpu/Cargo.toml` | rewrite | N · Remove predecessor features and migrate dependent probe targets. |
| `native/jolt-wgpu/build.rs` | rewrite | N · Keep batch export generation and remove the legacy export path. |
| `test/dao/postgraphics/binary_test.cljc` | test-delete | N/W · Replace legacy wire round trips with flat_codec_test.cljc, command and batch ABI validation, and the independent Rust reader. Obsolete byte vectors can stay historical. |
| `test/dao/postgraphics/flutter_cljd_test.cljd` | test-migrate | P/A · Canvas near-plane, normal transform, custom camera and text-baseline checks exercise surviving code. Keep or transplant these cases. |
| `test/dao/postgraphics/flutter_test.cljd` | test-migrate | P · Retire Impeller and shaderbundle cases after ratification. Keep explicit-backend refusal, atomic fallback, clear, and last-image Canvas checks. |
| `test/dao/postgraphics/font_test.cljc` | test-migrate | G/A · Yang text_test.cljc carries glyph metrics, shear and halo. Preserve the distinct nonfinite-ascent validation until equivalent coverage is proven. |
| `test/dao/postgraphics/lowering_ordered_segments_test.cljc` | test-migrate | A/B · Composer authored-order and sealed-target hazard tests cover ordering. Preserve clear/camera transitions and empty depth clear cases pending a target-by-target mapping. |
| `test/dao/postgraphics/lowering_test.cljc` | test-migrate | A/B/C · World/profile admission, composer and shared boundary cover candidate paths. Migrate pure predicates and independently map XR, TAA, SSAO, MSAA and validation refusal cases. |
| `test/dao/postgraphics/math_test.cljc` | test-delete | G · Yang math_test.cljc carries the named projection, normal, clip and camera cases. Confirm the surviving code paths under the Geometry gate. |
| `test/dao/postgraphics/packing_test.cljc` | test-delete | G/N · Yang packing_test.cljc carries the named packing/index/default cases plus transfer alignment. Native batch checks exercise the wire boundary. |
| `test/dao/postgraphics/path_test.cljc` | test-migrate | G/A · Yang ui_test.cljc covers winding, AA, geometry, dashes and stencil. Keep the checked construction contract until separately mapped. |
| `test/dao/postgraphics/raster_test.cljc` | test-keep | G/A · §7 retains the CPU oracle. Yang raster_test.cljc has corresponding named checks, including CSM/SSAO and TAA. Retain direct coverage of the surviving dao raster implementation. |
| `test/dao/postgraphics/terminal_async_accounting_test.cljc` | test-migrate | C/B · Shared boundary and portable terminal cover acceptance and presentation; preserve deadlines, pressure and retry/recovery cases exercised by the old terminal. |
| `test/dao/postgraphics/terminal_test.cljc` | test-migrate | B/C · Portable terminal correlates generation/presentation. Keep cursor mint/rebind, transport-error, gap, end and close cases for the surviving driver. |
| `test/dao/postgraphics/v3_compliance_repro_test.cljd` | test-migrate | P/G · Preserve direct Flutter Canvas text compliance. §9.5 A proves GPU text parity. |
| `test/dao/postgraphics/w3_integration_test.cljc` | test-migrate | A/B/C · Yang UI, boundary and workload A carry portable drawing/custody; move standalone image-through-terminal and bitmap recovery coverage, including helpers imported from wgpu_renderer_test.cljc. |
| `test/dao/postgraphics/w3_oracle_test.cljc` | test-migrate | G/A · Yang UI plus strict workload A transfer refs. Preserve independent bytecode, t45, bilinear and anisotropic oracles where the candidate only exercises full images. |
| `test/dao/postgraphics/web/canvas_test.cljs` | test-migrate | P · Retain browser Canvas paint, clipping and whole-frame refusal tests while migrating away from v10 lowering. |
| `test/dao/postgraphics/web/gpu_test.cljs` | test-migrate | B/A/D · dao.nao.wgpu web tests and parity cover dispatch, generation and several GPU capabilities. Move surviving feature/refusal coverage, including XR, compressed/external textures, before dropping old entry points. |
| `test/dao/postgraphics/web_test.cljs` | test-migrate | P/B/C · Keep Canvas fallback, XR, iframe, host events and terminal lifecycle behavior in surviving shell tests. |
| `test/dao/postgraphics/wgpu_dispatch_check.jolt` | test-delete | N · test/dao/nao/wgpu_batch_check.jolt replaces the dispatch smoke on the batch FFI. Migrate demo bindings and rerun the native dispatch gate. |
| `test/dao/postgraphics/wgpu_renderer_test.cljc` | test-migrate | C/A/N · Boundary atlas/cache/eviction and batch lifecycle tests plus replay. Audit each still-supported XR, external texture, MSAA and target lifecycle assertion before retirement. |
| `test/dao/postgraphics/wgsl_test.cljc` | test-delete | S/A · p1_shaders_test.cljc and p1_mesh_test.cljs exercise shared-source specialization and entry points, with rendered replay in A/B/C. |

### Cutover integration checks

The current browser and Flutter shells still import the frozen renderer or lowering in places. Verify the actual browser and Jolt dependency graphs after removing them. Use the P2 candidate and standalone build results as pre-cutover evidence. Re-run both peers against the surviving tree.

The current legacy native seam has live callers outside the 21-file baseline, including `src/jolt/dao/sdl3/sdl3.jolt`, `demo/postgraphics_mac.jolt`, `demo/earth_moon_{android,mac}.jolt`, Android and iOS launcher build/FFI sources under `tools/earth-moon-*`, and native predecessor probes. Migrate retained consumers to the batch seam or record their approved disposition before removing exports. In particular, the newly landed Android launcher still builds with `legacy-abi,test-readback` and ships a relay header for that ABI. The GUI flat-op removal and build/test-target updates belong to the same atomic cutover. Keep the Mac demo as a gate using its [runbook][mac]. Rebuild both standalone Canvas peers and check the peer honesty and terminal/native gates again. Verify there is no old decoder reachability, duplicate browser policy, upward event dependency or lost behavioral coverage per V:528.

### Pow ledger

The [piecewise review][srgb] identifies two classes. The script checks the baseline line locations and sRGB expressions and requires each ledger path to be a manifest deletion. The after audit checks that all those paths and all native `.wgsl` under `native/jolt-wgpu/` are absent. The portable shader-source and replay checks remain part of V:528.

| Class | Checked sRGB calls | Other pow expressions in those files |
| --- | --- | --- |
| Frozen browser baseline, exempt until retirement | `src/cljs/dao/postgraphics/web/wgsl.cljs:158,164,349` | Specular lighting at 223 and 233. |
| Baked legacy native WGSL, deletion-class | `native/jolt-wgpu/src/ui.wgsl:60,63`, `native/jolt-wgpu/src/mesh.wgsl:11,12`, `native/jolt-wgpu/src/mesh_unlit.wgsl:8,9` | Specular lighting in `mesh.wgsl:38`. |

### LOC audit and dry run

[tools/u7-retirement-audit.py](../../tools/u7-retirement-audit.py) uses committed trees. LOC counts physical text lines, including comments, blanks and an unterminated last line. Binary files are counted independently. After the authorized cutover commits, run the audit on the isolated range so additions and rewrites enter the actual net result.

```sh
tools/u7-retirement-audit.py --dry-run
tools/u7-retirement-audit.py --audit <pre-cutover-commit> <post-cutover-commit>
```

Dry-run output at `56a7bbc49` follows. The command prints each of the 33 projected deletion paths with its LOC before this summary.

```text
Pow ledger verified at baseline: frozen browser baseline (exempt until retirement)
Pow ledger verified at baseline: baked legacy native WGSL (deletion-class)
delete: 21 files, 11635 LOC, 0 binary
owner-delete: 7 files, 745 LOC, 1 binary
rewrite: 17 files, 7837 LOC, 0 binary
test-delete: 5 files, 1094 LOC, 0 binary
test-keep: 1 files, 1261 LOC, 0 binary
test-migrate: 15 files, 10759 LOC, 0 binary
Projected gross deletion: 33 files, 13474 LOC
Execution requires owner ratification. Dry run only. Zero files changed.
```

The audit is read-only. A synthetic Git tree comparison passed with text addition, rewrite and deletion, an unterminated last line and one binary deletion. The audit rejected a synthetic after tree that still contained a retirement path. V:528's actual delta and post-cutover builds are due when the cutover runs.

[u7]: ../../docs/design/dao.postgraphics.v11.md#L498
[audit]: ../../docs/design/dao.postgraphics.v11.md#L528
[transplant]: ../../docs/design/dao.postgraphics.v11.md#7-transplant-and-deletion-ledger
[cutover]: ../../docs/design/dao.nao.wgpu.md#82-coverage-before-deletion
[parity]: ../../docs/design/dao.nao.wgpu.md#9-verification-and-acceptance
[u5]: 1797719800000-architect-u5-gate-acceptance.qwen4-max.findings.md
[srgb]: 1797723800000-reviewer-piecewise.deepseek-v4-pro.findings.md
[falsifiers]: 1797721000000-engineer-p3-falsifiers.qwen.findings.md
[warp]: 1797727600000-engineer-kraken-d3d12-parity.gpt-6.2-sol.findings.md
[d1]: 1797592661000-engineer-p2-wave-d1-final.gpt-6.2-sol.findings.md
[d2]: 1797649296000-reviewer-p2-wave-d2.qwen4-max.findings.md
[u2]: 1797716210000-reviewer-u2-seam-ffi.deepseek-v4-pro.findings.md
[chain]: 1797364200000-orchestrator-p2-gate-tracker.md#L168
[flutter]: 1797725200000-architect-three-return-disposition.qwen4-max.findings.md
[inventory]: 1797726500000-orchestrator-p1-consumer-inventory-draft.md
[p1]: 1797335321018-reviewer-p1-shared-shaders-r3.qwen4-max.findings.md
[w2]: 1797665655000-architect-w2-ruling.qwen4-max.findings.md
[u6]: 1797722400000-architect-u6-gate-rescope.qwen4-max.findings.md
[mac]: 1797726000000-orchestrator-p3-mac-demo-runbook.md
