Created-GMT: 2026-12-15 08:11:50 GMT
Created-Local: 2026-12-15 15:11:50 +0700
Coding-Agent: qwen
Session-ID: e27310fd-716d-4818-a9ca-4b58fb95f50c
# Task: dao-postgraphics-v11-p1-shared-shaders-review
Role: Reviewer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 15:11:50 +0700 | Status: active | Rationale: Cross-family adversarial review of P1 shared shader source deliverables (authored by codex gpt-6.2-sol)

Worktree: `/Users/sto/workspace/datomworld-pg-v11-p1-shaders` (branch `feat/postgraphics-v11-p1-shaders`).

Read first:
- `docs/design/dao.postgraphics.v11.md` (§5.1, §7, §8 P1 — Shared shader source, §9 Verification matrix)
- `docs/design/dao.nao.wgpu.md`
- `collab/dao-postgraphics/1797321046236-graphics-engineer-p1-shared-shaders.findings.md`
- Modified files (`git diff --stat` vs base `ede6506e`):
  - `native/jolt-wgpu/Cargo.toml`
  - `src/dev/jolt_j2_lane.clj`
- Added P1 deliverables:
  - `src/cljc/yang/postgraphics/wgpu/shaders/{source,depth,ui,mesh,mesh_unlit,cascades,post}.cljc`
  - `native/jolt-wgpu/probes/p1_shared_mesh.rs`
  - `test/dao/postgraphics/{p1_fixture.cljc,p1_shaders_test.cljc,web/p1_mesh_test.cljs}`
  - `test/fixtures/postgraphics/p1/{browser.mjs,export.clj,hashes.edn,mesh.txt,mesh-manual.wgsl,mesh-attachment.wgsl,mesh-linear.wgsl}`
- Frozen baseline reference files (verify untouched):
  - `native/jolt-wgpu/src/{ui,mesh,mesh_unlit,cascades,post}.wgsl`
  - `src/cljc/dao/postgraphics/wgsl.cljc`
  - `src/cljs/dao/postgraphics/web/wgsl.cljs`

## Orchestrator Independent Verification Results (Post-Edit)

Executed directly by the Orchestrator in `/Users/sto/workspace/datomworld-pg-v11-p1-shaders`:
- **CLJ focused**: `clojure -M:test -n dao.postgraphics.wgsl-test -n dao.postgraphics.math-test -n dao.postgraphics.raster-test -n dao.postgraphics.p1-shaders-test -n dao.postgraphics.constructed-audit-test` -> `Ran 101 tests containing 323 assertions. 0 failures, 0 errors.`
- **CLJS**: `bb test:sub:cljs dao.postgraphics` -> `19 namespaces, 433 tests containing 54583 assertions, 0 failures` (`status: pass`).
- **CLJD** (proxy unset): `bb src/dev/cljd_agg.clj --only dao.postgraphics.p1-shaders-test` -> `+3: All tests passed!` (exit 0).
- **Rust Cargo** (`--locked --features test-readback,test-panic` and `--locked --features layout-2,test-readback,test-panic`): `68 passed, 0 failed` on both layouts (including `p1_shared_mesh` `shared_mesh_matches_cpu_samples`).
- **Hashes**: `shasum -a 256 test/fixtures/postgraphics/p1/mesh-*.wgsl` matches `hashes.edn` (`c2c13b...`, `fc60cb...`, `d0969d...`).
- **Format & lint**: `cljstyle check`, `clj -M:kondo --lint` (`errors: 0, warnings: 0`), `git diff --check` all exited 0.

## Review Criteria (Read-Only `--approval-mode plan`)

Do NOT edit files. Inspect the added/modified code and evaluate adversarially:
1. **Shader suite completeness & Layer 2 isolation (`yang.postgraphics.wgpu.shaders.*`)**: Are all five suites (`ui`, `mesh`, `mesh_unlit`, `cascades`, `post`) cleanly represented with pure portable emission (no Layer 3 / host / DOM / FFI imports)? Does every variant match exact WGSL syntax, binding groups/locations, and vertex/uniform layouts?
2. **P1 correctness fixes**: Verify near/standard/reverse-Z depth handling, SSAO depth reconstruction & normal orientation & view-space bias/range, cascade `w` guard & clip-bounds check, linear HDR (`RGBA16Float`) vs hardware sRGB vs manual sRGB encoding (`srgb_from_linear`), Bloom/Reinhard post pipeline, MSDF glyph fill-over-halo, and stencil entry point.
3. **Browser + native mesh pilot & frozen traces**: Inspect `test/fixtures/postgraphics/p1/{mesh.txt,browser.mjs,export.clj,mesh-*.wgsl}`, `native/jolt-wgpu/probes/p1_shared_mesh.rs`, and `test/dao/postgraphics/web/p1_mesh_test.cljs`. Are CPU reference calculations independent and free of tautology? Does every SDR channel match within `<= 2/255` and float within linear tolerance? Note what visual parity remains unexercised (e.g. AO, cascade, UI glyph, stencil GPU render pilots, and note whether `bb test:jolt-postgraphics` or a runnable human spot-check demo still needs coverage).
4. **Frozen baseline preservation**: Confirm no frozen v10 shaders, production renderers, or wire codecs (Layout-1/Layout-2/old opcodes) were mutated or broken.

Classify every finding as **P0** (critical), **P1** (major), **P2** (moderate), or **P3** (minor/cleanup) with exact `file:line` citations, and emit an explicit **`READY`** or **`NOT READY`** verdict for P1 exit (plus list any remaining verification limits cleanly).

Begin your final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS Asia/Ho_Chi_Minh (+07)>
