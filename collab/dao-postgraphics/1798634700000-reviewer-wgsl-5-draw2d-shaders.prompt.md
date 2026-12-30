# Independent Adversarial Code Review — `wgsl-5` (`yang.postgraphics.wgpu.shaders.draw2d`)

You are acting as an **independent senior graphics & shaders reviewer** (OpenAI/Codex family) auditing slice **`wgsl-5`** authored by a Gemini engineer in worktree `/Users/sto/workspace/datomworld-wgsl-5` (branch `feat/wgsl-5-draw2d-shaders`, base `master@3940cdbea`).

**Mode:** Read-only review mode. Do NOT modify any tracked repository files.

## Authoritative Specification & Files
1. `/Users/sto/workspace/datomworld-wgsl-5/docs/design/yang.postgraphics.wgsl.md` — §4 & §10 (`wgsl-5`).
2. Modified/created files:
   - `/Users/sto/workspace/datomworld-wgsl-5/src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-5/test/yang/postgraphics/wgpu/draw2d_wgsl_test.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-5/test/fixtures/postgraphics/p1/hashes.edn`
   - `/Users/sto/workspace/datomworld-wgsl-5/test/dao/postgraphics/p1_shaders_test.cljc` (1-line canonical `if (...)` paren update)
3. Author findings report:
   - `/Users/sto/workspace/datomworld-wgsl-5/collab/dao-postgraphics/1798633900000-graphics-engineer-wgsl-5-draw2d-shaders.gemini-4-neon-high.findings.md`

## Adversarial Review Checklist
1. **Exact WGSL Semantic & ABI Equivalence:**
   - Diff the emitted WGSL against `git show master:src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc` line-by-line across ALL 6 `{:target :premultiply?}` variants (`{:linear :srgb-target :srgb-unorm}` × `{true false}`).
   - Verify exact struct layouts & sizes (`Parameters` 192 B, `Stop` 32 B, `Paint` 560 B, `Paints` 1120 B, `Instance` 48 B, `Instances` 48 B header + runtime-sized `entries`), `@group`/`@binding` numbers, `@location`/`@builtin` attributes, all 12 entry points, and all mathematical formulas (`rounded_distance`, `coverage`, `clipped`, `gradient`, `output_color`, `rectangle`, `glyph`, `normal_cdf`, `vs_instanced`, `fs_blur`).
   - Verify `srgb_encode` / `srgb_decode` Chebyshev helpers are spliced once in topological order with zero `pow(`.
2. **External GPU Validation (Naga 31.0.1 + Chrome WebGPU):**
   - Validate ALL 6 `{:target :premultiply?}` variants of `draw2d/emit` with both Naga 31.0.1 and Chrome WebGPU (`createShaderModule` + `getCompilationInfo`), confirming zero errors and zero warnings!
3. **Zero Raw WGSL Templates & Scope Discipline:**
   - Confirm zero `(str ...)` WGSL templates remain in `shaders/draw2d.cljc`, `p1/hashes.edn` changed ONLY `"ui"` and `"ui-straight"`, and zero unauthorized files were touched.
4. **4-Runtime Portability:**
   - Confirm `draw2d.cljc` and `draw2d_wgsl_test.cljc` are clean across CLJ, CLJS, CLJD, and Jolt.

## Required Verdict Format
List any P0/P1/P2/P3 findings with exact file/line references, and end with `VERDICT: APPROVED` or `VERDICT: CHANGES REQUESTED`.
