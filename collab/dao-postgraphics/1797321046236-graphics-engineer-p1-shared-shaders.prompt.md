Created-GMT: 2026-12-15 07:50:46 GMT
Created-Local: 2026-12-15 14:50:46 +0700
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: dao-postgraphics-v11-p1-shared-shaders
Role: Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-15 14:50:46 +0700 | Status: active | Rationale: Execute Phase P1 — Shared shader source in isolated worktree feat/postgraphics-v11-p1-shaders

Worktree: `/Users/sto/workspace/datomworld-pg-v11-p1-shaders` (branch `feat/postgraphics-v11-p1-shaders`, branched off `master@0c0c96e4` with P0 Track A `a8f3b1b3`, Track B1 `cde4c26b`, and Track B2 `2e80c81d` merged locally).

Read first:
- `docs/design/dao.postgraphics.v11.md` (§5.1 Portable geometry and typography, §7 Transplant and deletion ledger, §8 P1 — Shared shader source, §9 Verification matrix)
- `docs/design/dao.nao.wgpu.md`
- `docs/agents/build-n-test.md`
- Existing WGSL sources & shader tests:
  - `native/jolt-wgpu/src/{ui,mesh,mesh_unlit,cascades,post}.wgsl`
  - `src/cljc/dao/postgraphics/wgsl.cljc`
  - `src/cljs/dao/postgraphics/web/wgsl.cljs`
  - `src/cljs/dao/postgraphics/web/gpu.cljs`
  - `native/jolt-wgpu/src/` (shader loading / `include_str!` / context / mesh / cascades / post / ui pipelines)
  - `native/jolt-wgpu/probes/headless_readback.rs`
  - `test/dao/postgraphics/wgsl_test.cljc`
  - `test/dao/postgraphics/web/gpu_test.cljs`

## Scope & Contract (P1 — Shared shader source)

Execute §8 P1 cleanly inside `/Users/sto/workspace/datomworld-pg-v11-p1-shaders` **without deleting or breaking the frozen v10 baseline** (P0–P3 rule: "Maintain separate build targets with no shared compatibility decoder until P3 sign-off. A failed pre-cutover proof leaves the isolated baseline available"; baseline test inventory must stay green!):

1. **Consolidate five suites under `src/cljc/yang/postgraphics/wgpu/shaders/` (`yang.postgraphics.wgpu.shaders.*`)**:
   - Cover the five suites (`ui`, `mesh`, `mesh_unlit`, `cascades`, `post` — inspect all 5 `.wgsl` files plus `dao/postgraphics/wgsl.cljc` and `dao/postgraphics/web/wgsl.cljs` first so every entry point and uniform/storage/vertex layout is faithfully represented and documented).
   - Provide deterministic WGSL emission + canonical content hash (`hash` / SHA-256 or repo hash helper) in portable `.cljc` so identical inputs produce **identical WGSL bytes and hashes** across CLJ, CLJS, CLJD, and Jolt.
   - Keep `src/cljc/yang/postgraphics/wgpu/shaders/*` cleanly free of host/backend imports (`.cljc` pure semantic/WGSL emission + `dao.host.hash` or portable hash helper if already portable).
2. **Required P1 correctness fixes in the consolidated shaders + pilot path**:
   - **Depth**: correct near-depth / projection depth precision and reverse/standard-Z consistency with `math.cljc`.
   - **AO reconstruction**: fix ambient occlusion reconstruction/sampling/normal handling where broken in post/SSAO pass.
   - **Cascade `w` guard**: guard cascade shadow projection divide-by-`w` (`w > eps` / safe bounds) against non-positive / zero-`w` artifacts.
   - **Float/sRGB output**: handle linear vs sRGB target encoding / HDR-to-SDR tonemap & sRGB output path consistently between native and browser.
   - **Glyph & stencil entry points**: preserve/correct MSDF glyph rendering and stencil fill/clipping entry points across the consolidated shader modules.
3. **Pilot mesh on both hosts & freeze comparison traces**:
   - Pilot the consolidated P1 shared mesh shader (`yang.postgraphics.wgpu.shaders.mesh` / emitted WGSL) on **both**:
     - Browser candidate lane (CLJS / `web/gpu_test.cljs` or new P1 pilot test verified under `bb test:sub:cljs dao.postgraphics`), verifying WGSL validation/emission and pilot mesh execution trace/comparison.
     - Native (`native/jolt-wgpu` headless probe / Cargo test using the generated/embedded shared WGSL or runtime-submitted WGSL pilot artifact — keeping the v10 baseline tests & readbacks green!).
   - Freeze deterministic comparison traces/fixtures (e.g. canonical mesh + camera + light input, emitted WGSL hashes, and expected readback samples) and verify CPU-covered reference readbacks match within `2/255` per SDR channel!
4. **Preserve baseline & old-wire freeze**:
   - Do NOT delete frozen v10 files (`web/wgsl.cljs`, `dao/postgraphics/wgsl.cljc`, `native/jolt-wgpu/src/*.wgsl`) — v10 baseline stays intact & green until P3 sign-off!
   - Do NOT run full `bb test`. Do NOT commit or push.

## Required Verification (run directly after final edit)

1. Portable CLJ focused tests (existing baseline + new `yang.postgraphics.wgpu.shaders.*` tests):
   `clojure -M:test -n dao.postgraphics.wgsl-test -n dao.postgraphics.math-test -n dao.postgraphics.raster-test ...` (include all new P1 shader & pilot test namespaces).
2. CLJS subsystem suite:
   `bb test:sub:cljs dao.postgraphics` (all existing 17+ namespaces + new P1 tests green).
3. Rust Cargo headless + capability probes (both layouts):
   - `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic`
   - `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features layout-2,test-readback,test-panic`
4. Jolt targeted postgraphics shader & renderer tests (all postgraphics Jolt namespaces green, including new P1 shader hash checks if runnable under Jolt).
5. `cljstyle check` on all new/modified `.cljc`/`.cljs`/`.jolt` files, `clj -M:kondo --lint` on all new/modified Lisp files (0 errors, 0 new warnings), `git diff --check`.
6. Write a concise summary report to `collab/dao-postgraphics/1797321046236-graphics-engineer-p1-shared-shaders.findings.md` with exact commands, test counts, WGSL hashes across runtimes, pilot readback diffs (`<= 2/255`), and list of changed/added files.
