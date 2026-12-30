# Independent Adversarial Code Review — `wgsl-4` (`yang.postgraphics.shade` + `yang.postgraphics.software`)

You are acting as an **independent senior graphics & systems reviewer** auditing slice **`wgsl-4`** authored by a Gemini engineer in worktree `/Users/sto/workspace/datomworld-wgsl-4` (branch `feat/wgsl-4-software-eval`, base `master@3940cdbea`).

**Mode:** Read-only review mode. Do NOT modify any tracked repository files.

## Authoritative Specification & Files
1. `/Users/sto/workspace/datomworld-wgsl-4/docs/design/yang.postgraphics.wgsl.md` — §5.2, §6.4, §7, §9, §10 (`wgsl-4`).
2. Modified/created files:
   - `/Users/sto/workspace/datomworld-wgsl-4/src/cljc/yang/postgraphics/shade.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-4/src/cljc/yang/postgraphics/software.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-4/src/cljc/yang/postgraphics/wgpu/scene.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-4/test/yang/postgraphics/software_test.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-4/test/yang/postgraphics/dependency_test.clj` (updated `sibling-isolation` for `yang.postgraphics.software` / `yang.postgraphics.shade`)
3. Author findings report:
   - `/Users/sto/workspace/datomworld-wgsl-4/collab/dao-postgraphics/1798633800000-graphics-engineer-wgsl-4-software-eval.gemini-4-neon-high.findings.md`

## Adversarial Review Checklist
1. **Neutral Shade Math Extraction & Layer Isolation (§7.2, §9):**
   - Confirm `shade.cljc` and `software.cljc` have ZERO direct imports of `yang.postgraphics.wgpu.*` or `dao.nao.wgpu.*`, and `dao.postgraphics.raster` has ZERO upward dependencies on `yang.*`.
   - Confirm `scene.cljc` delegation preserves 100% of existing public var names, signatures, and numerical behavior (`blinn-phong`, `shade-mesh-fragment`, texture sampling, sRGB helpers).
2. **Governance, Re-Admission & Software Provenance (§1.4, §5.2):**
   - Can an untrusted/tampered `{:status :admitted ...}`, raw WGSL string, `yang.wgsl` EDN, or sorted-map / deeply nested graph bypass local re-admission or throw uncaught exceptions?
   - Does Stage-2 `target-lowering-record` have `:dao.postgraphics.derivation/backend :software`, OMIT `:dao.postgraphics.derivation/wgsl-hash`, and pass `uast/derivation-record?`?
3. **Fail-Closed Derivative Policy & Atomic Frame Commit (§7.3):**
   - Are `:dpdx`, `:dpdy`, `:fwidth`, and implicit-LOD `:sample` (without `:lod`) refused statically BEFORE allocating or mutating any frame output (`:derivative-unevaluable`)?
   - What if a shader invokes a helper function containing `:dpdx` or implicit-LOD `:sample`? Is the pre-flight scan transitive across `:functions`?
   - Does `render-visual-surface` guarantee zero partial `:put-pixel!` writes on both static and mid-frame runtime refusals?
4. **Dual Profile Separation (`:profile/visual` vs `:profile/exact-f32`, §7.1):**
   - Does `:profile/exact-f32` route EXCLUSIVELY to `dao.engine` (`select-backend` + `advect-step-cpu`), selecting CPU upfront before tick 0 when exact GPU parity is unavailable, and refusing `:profile/exact-f32` through `uast/evaluate` (`:exact-profile-requires-engine`)?
   - Does `:profile/visual` preserve linear-light compositing (`:premultiplied` vs `:straight`), `:input-realizations` (no double-decode on `:hardware-srgb`/`:linear`), and `:output-transfer` (`:linear` | `:srgb-target` | `:srgb-unorm`)?
5. **4-Runtime Portability & Scope Discipline:**
   - Check `shade.cljc`, `software.cljc`, and `software_test.cljc` for any CLJ/CLJS/CLJD/Jolt traps.

## Required Verdict Format
List any P0/P1/P2/P3 findings with exact file/line references, and end with `VERDICT: APPROVED` or `VERDICT: CHANGES REQUESTED`.
