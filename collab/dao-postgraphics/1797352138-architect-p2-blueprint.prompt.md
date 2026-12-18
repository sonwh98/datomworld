# Task: P2 Architecture Blueprint (Waves A, C, and D) — Read-Only

You are the **Architect** (`qwen4-max`) designing the concrete implementation blueprint for **Phase P2 (Portable custody, browser first)** of `docs/design/dao.postgraphics.v11.md` (§§2–9).

Do **not** modify any files. Return your complete structured blueprint directly in your final response (it will be archived to `collab/dao-postgraphics/1797352138-architect-p2-blueprint.qwen4-max.findings.md`).

## Context
- `docs/design/dao.nao.wgpu.md` (including Track 3 P2/P3 polish landed at `81c9a588`) is on `master`.
- Layer 3 (`src/cljc/dao/nao/wgpu/{schema,ledger,custody,mock}.cljc`) is being implemented concurrently in an isolated worktree (`feat/postgraphics-v11-p2-custody`) directly from `docs/design/dao.nao.wgpu.md` with zero dependencies on `dao.postgraphics.*`, `yang.*`, or `yin.vm`.
- Phase P1 (`feat/postgraphics-v11-p1-shaders`) consolidated the 5 WGSL shader suites under `src/cljc/yang/postgraphics/wgpu/shaders/` (included via `--include-directories` so you can inspect `source.cljc`, `ui.cljc`, `mesh.cljc`, `mesh_unlit.cljc`, `depth.cljc`, `cascades.cljc`, `post.cljc`).

## Required Reading (Read Directly)
1. `docs/design/dao.postgraphics.v11.md` (§§2–9)
2. `docs/design/dao.nao.wgpu.md`
3. `src/cljc/yang/frontend.cljc` and `src/cljc/yang/stage.cljc`
4. `src/cljc/dao/gui/compiler.cljc`
5. `src/cljc/dao/postgraphics/lowering.cljc`
6. `src/cljs/dao/postgraphics/web/canvas.cljs` and `src/cljs/dao/postgraphics/web.cljs`
7. `src/cljd/dao/postgraphics/flutter.cljd` and `src/cljd/dao/postgraphics/flutter/canvas.cljd`
8. `/Users/sto/workspace/datomworld-pg-v11-p1-shaders/src/cljc/yang/postgraphics/wgpu/shaders/source.cljc`

## Deliverable Sections
Produce an unambiguous execution blueprint covering:

1. **Wave A (Layer 1 — Semantic Profiles & World Emission)**:
   - Exact namespaces, schemas, and public APIs for `dao.postgraphics` profiles/styles and `dao.gui.compiler` World emission.
   - How frozen v10 CLJS (`src/cljc/dao/postgraphics/lowering.cljc`) remains untouched and buildable until P3 sign-off without import cycles or breakages.
2. **Wave C (Layer 2 — `yang.postgraphics` Catalog, Stages, Sibling Compilers & Cadence)**:
   - Exact namespaces under `src/cljc/yang/postgraphics/` (catalog, static stages, 4 sibling compilers — UI, scene, post, composite/blit per v11 — cadence composer, manifest emission into `dao.nao.wgpu.stream`, and integration with `yang.postgraphics.wgpu.shaders.source`).
   - Concrete data contracts connecting Layer 1 -> Layer 2 -> Layer 3 (`dao.nao.wgpu.schema` / `custody` / `ledger`).
   - Exact parity against `docs/design/dao.nao.wgpu.md` manifest schemas (`dao.postgraphics` & `yang.postgraphics`).
3. **Wave D (Browser + Peer Migration + Custom Materials + Admission + P2 Visual Demo)**:
   - Chrome thin executor candidate (reconciling `src/cljs/dao/postgraphics/web.cljs`, `web/canvas.cljs`, and new/migrated thin WebGPU executor driven by `dao.nao.wgpu.stream` / `custody`).
   - Peer surface migration strategy for `flutter.cljd` / `flutter/canvas.cljd` (keeping `bb test:cljd` green in P2 before native Jolt P3).
   - Custom material contract across P1 WGSL + Layer 2 + Chrome thin executor.
   - P2 Sparse UI + Heterogeneous Game admission harness wiring (matching P0 baseline + `qwen4-max` Ruling 1–3 `:spin` criteria).
   - **P2 Phase-Exit Visual Spot-Check Demo** design (`bb demo:p2-*`): what interactive Chrome scene demonstrates custody/eviction, multi-pass/cadence, profiles, and custom material, plus `--headless` assertion check.
4. **Worktree Split & Parallel File Ownership**:
   - Partition Waves A, C, and D so parallel worktrees have strictly disjoint file ownership (or explicit sequential dependencies where unavoidable), listing exact files owned by each wave and exact verification commands (`clj`, `cljs`, `cljd`, `jolt`, `cljstyle`, `kondo`).
5. **Risk & Pitfall Checklist**:
   - Concrete gotchas (CLJS bundle/shadow buildability, v10 vs v11 coexistence, 40-byte stream layout vs CLJ/CLJS/CLJD/Jolt host differences, atlas R->R+1 barrier, 2-surface/16-image VRAM accounting).
