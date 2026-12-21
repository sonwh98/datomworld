Completed-GMT: 2026-12-21 18:39:30 GMT
Completed-Local: 2026-12-22 01:39:30 +0700
Coding-Agent: codex
Model: gpt-6.2-sol

# P3 close-out prep R2

**PREP only. Execution requires owner ratification under [V:498](../../docs/design/dao.postgraphics.v11.md#L498).** No retirement ran and no files were deleted. The Mac demo, signed Flutter workload disposition, Canvas soak, standalone rebuilds and remaining umbrella gates still apply. Tooling commit `bf1ce7b0` on `feat/p3-closeout-prep` addresses review `1797731200000`. This report supersedes the affected rows and projection in [R1](1797730000000-engineer-closeout-prep.gpt-6.2-sol.findings.md), which retains the evidence key and original run.

**Projected gross deletion falls from 33 files / 13,474 LOC to 31 files / 12,746 LOC** including one binary in both runs. The difference is 2 files and 728 LOC of retained DAO unit tests. The 11 new rewrite rows add 10,307 LOC to the rewrite inventory only. Actual net LOC and behavioral verification under [V:528](../../docs/design/dao.postgraphics.v11.md#L528) remain due at cutover.

## Manifest changes

P1-1 adds six surviving callers. P1-2 keeps direct math and packing coverage alongside raster. The 21 historical tests now comprise 3 deletion candidates, 15 migrations and 3 retained suites. P2-3 adds four native source/probe rows and the export documentation. The table gives every changed row in the [77-path manifest](../../tools/u7-retirement-manifest.json).

| Path | Disposition | Evidence and cutover obligation |
| --- | --- | --- |
| `native/jolt-wgpu/probes/batch_abi_capability_matrix.rs` | rewrite | N/S · Replace the mesh.wgsl include at line 1693 with a shared Yang shader or fixture and retain the batch capability test. |
| `src/cljc/dao/postgraphics/math.cljc` | rewrite | G · Preserve EPSILON, reject! and finite-number? behavior when moving validation helpers. Retain direct geometry coverage. |
| `src/cljc/dao/postgraphics/path.cljc` | rewrite | G/P · Move validation dependencies while preserving checked path construction for Canvas. |
| `src/cljc/dao/postgraphics/raster.cljc` | rewrite | G/A · Move validation dependencies and keep the independent §7 CPU oracle. |
| `src/cljc/dao/postgraphics/constructed.cljc` | rewrite | G/P · Replace binary/command-layouts and validation dependencies. Preserve checked construction for packing and both Canvas peers. Run constructed_audit_test.clj. |
| `src/cljc/dao/sdl3/events.cljc` | rewrite | N · Decouple read-uint, read-i32 and read-f32 from the retired binary namespace while preserving SDL input decoding. |
| `native/jolt-wgpu/src/batch/ffi.rs` | rewrite | N · Replace legacy-abi export guards and verify the surviving batch symbols. |
| `native/jolt-wgpu/src/events.rs` | rewrite | N · Reconcile legacy-abi and legacy-headless-readback cfgs with surviving event tests. |
| `native/jolt-wgpu/src/surface.rs` | rewrite | N · Reconcile legacy-abi and legacy-headless-readback cfgs with surviving surface tests. |
| `native/jolt-wgpu/probes/headless_readback.rs` | rewrite | N/A · Port legacy FFI checks and readback coverage together with the Cargo legacy-headless-readback target gate. |
| `native/jolt-wgpu/README.md` | rewrite | N · Update the legacy-abi and exports-legacy.darwin instructions at line 93 for batch exports. |
| `test/dao/postgraphics/math_test.cljc` | test-keep | G · Keep direct dao.postgraphics.math coverage and move the validation/EPSILON reference with the implementation. Yang scene tests exercise separate code. |
| `test/dao/postgraphics/packing_test.cljc` | test-keep | G/P · Keep direct dao.postgraphics.packing coverage for both Canvas peers. Yang packing tests exercise separate code. |

### P2-3 integration checks beyond the historical inventory

These checks carry forward R1's peer, launcher, probe and dependency-graph gates. They add no projected deletions. Migrate dependencies and re-run the affected workloads or record an approved disposition at cutover.

| Callers | Required check |
| --- | --- |
| `test/dao/gui/interaction_test.cljc`, `test/dao/host/number_jolt_test.jolt` | Replace lowering and validation imports respectively. Preserve interaction and numeric rejection assertions. |
| `test/datomworld/demo/{earth_moon_mac_test.cljc,window_resize_test.clj,windowed_skip_test.clj}`, `src/cljc/datomworld/demo/earth_moon_mac.cljc` | Migrate binary, lowering and renderer references including quoted namespace bindings in the skip test. |
| `src/cljd/datomworld/demo/{earth_moon,solar_system,voxel}.cljd` | Resolve Flutter GPU imports under the signed inventory and verify Canvas behavior. Refresh the GPU labels in `src/cljs/datomworld/demo/solar_system.cljs`. |
| `demo/{earth_moon_android,earth_moon_mac,postgraphics_mac,postgraphics_input}.jolt`, `demo/{postgraphics_input,postgraphics_input_check}.cljc` | Rewire native dispatch, binary input and rendering. Check both input decoding and demo replay. |
| `src/dev/jolt_j2_lane.clj`, `test/yin/vm/store_write_audit_test.clj` | Reconcile runner lists with surviving suites and review the lowering path in the store-write allowlist. |
| `bench/postgraphics/{p0_w2,p2_w2,p0_game,p0_sparse}.cljc` | Map binary, lowering, mock and renderer benchmarks and both validation consumers. Preserve historical measurement scope. |
| `tools/earth-moon-app/encode.clj`, `tools/earth-moon-android/render.clj`, `tools/chez-android/live-encode.clj` | Migrate binary, lowering and Jolt GPU references before rebuilding encoders. |
| `tools/jolt-wgpu-build.sh`, `tools/earth-moon-{app,ios,launcher-app}/build.sh`, `tools/earth-moon-launcher-app/native/jolt_wgpu_abi.h` | Synchronize feature flags, relay ABI and export checks with Cargo and the surviving batch exports. |

## Audit behavior and verification

- **P2-1 and P3-3.** [The audit](../../tools/u7-retirement-audit.py) reads the manifest from the dry-run revision or audit AFTER commit. Dry-run revisions must contain the manifest. BEFORE must be an ancestor of AFTER. For every changed path with rename detection disabled, both committed blobs are counted independently. Any NUL anywhere marks a binary, which contributes zero LOC. Missing paths contribute zero. Text includes blank lines and an unterminated final line. Net is AFTER minus BEFORE across the entire range, including any metadata changes. Both gross summaries include binary counts. Invalid UTF-8 produces a controlled error.
- **P2-2.** All 15 migrations currently require original paths. For an approved transplant, record the original path as a key in `test_replacements` and its verified destination test path as the value before the isolated range so metadata edits stay outside the measurement. The source remains `test-migrate`. Only that class allows substitution. AFTER must contain the declared destination. Path checks cannot establish assertion equivalence, which still needs independent coverage review.
- **Checks.** A dry run at `197771aa0` reproduced R1. Synthetic Git snapshots with a dirty working manifest passed with a mapped test move, a NUL after 9,000 bytes, both binary/text transitions and unterminated lines (4 LOC before, 5 after, +1 net, 3 binary changes). Unmapped moves, missing destinations, a surviving deletion target, reversed and unrelated ranges and invalid UTF-8 all failed as expected. No project cutover was simulated against the live tree.

## Upgrade and transfer corrections

- **P3-1.** The local `v30.0.1:CHANGELOG.md` credits [#9819](https://github.com/gfx-rs/wgpu/pull/9819) for resolving Metal color-space constants dynamically. §6.5's #10067 remains an unverified issue reference.
- **P3-2.** For [#9351](https://github.com/gfx-rs/wgpu/pull/9351) in v30+, surviving `native/jolt-wgpu/src/batch/execute.rs:1803–1807` passes `&buffers` to `VertexState`. Build optional layout slots and wrap each populated layout in `Some(...)` during the upgrade. The pin is unchanged.
- **P3-4.** Outside the WGSL ledger, GLSL `src/shaders/simple_mesh.frag:23,29` uses sRGB powers 2.4 and 1/2.4. It remains `owner-delete`. Review both transfers if Flutter GPU survives.

## Committed dry run

```text
$ tools/u7-retirement-audit.py --dry-run bf1ce7b0
Pow ledger verified at baseline: frozen browser baseline (exempt until retirement)
Pow ledger verified at baseline: baked legacy native WGSL (deletion-class)
Would delete after cutover gates (baseline bf1ce7b0ab72582e3b75acb81e3ef041d735ec2c):
delete          389  src/cljs/dao/postgraphics/web/gpu.cljs
delete          205  src/cljs/dao/postgraphics/web/gpu/device.cljs
delete          523  src/cljs/dao/postgraphics/web/gpu/draw.cljs
delete           89  src/cljs/dao/postgraphics/web/gpu/lifecycle.cljs
delete          532  src/cljs/dao/postgraphics/web/gpu/resources.cljs
delete          559  src/cljs/dao/postgraphics/web/pipeline.cljs
delete          669  src/cljs/dao/postgraphics/web/wgsl.cljs
delete          164  src/cljc/dao/postgraphics/wgsl.cljc
delete          756  src/cljc/dao/postgraphics/binary.cljc
delete         3283  src/cljc/dao/postgraphics/wgpu_renderer.cljc
delete          601  src/cljc/dao/postgraphics/mock_wgpu.cljc
delete         2037  src/cljc/dao/postgraphics/lowering.cljc
delete          253  src/cljc/dao/postgraphics/validation.cljc
delete          493  src/jolt/dao/postgraphics/wgpu.jolt
delete          629  native/jolt-wgpu/src/legacy.rs
delete           22  native/jolt-wgpu/exports-legacy.darwin
delete          181  native/jolt-wgpu/src/ui.wgsl
delete           44  native/jolt-wgpu/src/mesh.wgsl
delete           19  native/jolt-wgpu/src/mesh_unlit.wgsl
delete          110  native/jolt-wgpu/src/post.wgsl
delete           77  native/jolt-wgpu/src/cascades.wgsl
owner-delete    525  src/cljd/dao/postgraphics/flutter/gpu.cljd
owner-delete     83  src/shaders/simple_mesh.frag
owner-delete     27  src/shaders/simple_mesh.vert
owner-delete     10  src/shaders/simple_mesh.shaderbundle.json
owner-delete binary  assets/shaders/simple_mesh.shaderbundle
owner-delete      4  assets/shaders/simple_mesh.shaderbundle.sha256
owner-delete     96  bin/compile-shaders.sh
test-delete     217  test/dao/postgraphics/binary_test.cljc
test-delete     131  test/dao/postgraphics/wgpu_dispatch_check.jolt
test-delete      18  test/dao/postgraphics/wgsl_test.cljc
delete: 21 files, 11635 LOC, 0 binary
owner-delete: 7 files, 745 LOC, 1 binary
rewrite: 28 files, 18144 LOC, 0 binary
test-delete: 3 files, 366 LOC, 0 binary
test-keep: 3 files, 1989 LOC, 0 binary
test-migrate: 15 files, 10759 LOC, 0 binary
Projected gross deletion: 31 files, 12746 LOC, 1 binary
Execution requires owner ratification. Dry run only. Zero files changed.
```
