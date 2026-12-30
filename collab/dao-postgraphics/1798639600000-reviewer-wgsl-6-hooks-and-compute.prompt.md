# Independent Adversarial Code Review — `wgsl-6` (Semantic Paint Reference, 2D/3D Hooks & `compute.cljc` Migration)

You are acting as an **independent senior graphics, compilers & security reviewer** (OpenAI/Codex family) auditing slice **`wgsl-6`** authored by a Gemini engineer in worktree `/Users/sto/workspace/datomworld-wgsl-6` (branch `feat/wgsl-6-hooks-and-compute`, base `master@9a3c47d27`).

**Mode:** Read-only review mode. Do NOT modify any tracked repository files.

## Authoritative Specification & Files
1. `/Users/sto/workspace/datomworld-wgsl-6/docs/design/yang.postgraphics.wgsl.md` — §7.4, §9 (Negative Contract), §10 (`wgsl-6`).
2. Modified/created files:
   - `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/dao/postgraphics/world.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/yang/postgraphics/wgpu/draw2d.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/yang/postgraphics/wgpu/scene.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-6/src/cljc/yang/postgraphics/wgpu/compute.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-6/test/yang/postgraphics/wgpu/wgsl6_hooks_and_compute_test.cljc`
3. Author findings report:
   - `/Users/sto/workspace/datomworld-wgsl-6/collab/dao-postgraphics/1798638200000-graphics-engineer-wgsl-6-hooks-and-compute.gemini-4-neon-high.findings.md`

## Adversarial Review Checklist
1. **Layer 1 Negative Contract (`dao.postgraphics.world/paint?`):**
   - Is `:kind :semantic` paint strictly closed? Can ANY forbidden key (`:wgsl`, `:wgsl-edn`, `:msdf`, `:atlas`, `:halo`, `:group`, `:binding`, `:gpu-handle`, unknown extra keys, sorted-maps, nonfinite numbers, closures/functions) slip past `paint?`?
   - Are existing solid color and `:linear`/`:radial`/`:conic` gradient paints 100% preserved?
2. **2D Custom Fill (`draw2d.cljc`) & 3D Material/Emissive Hooks (`scene.cljc`):**
   - Do both hooks enforce local lookup, local re-admission, approval pin verification, profile governance, and zero `dao.nao.wgpu` host ABI changes (`command/valid?`)?
   - Can peer-supplied WGSL, unapproved shaders, unknown shaders, derivative-bearing shaders, or malformed inputs bypass refusal?
   - Do uniform parameter packing and software parity checks align with `yang.postgraphics.wgpu.uast` and `yang.postgraphics.software`?
3. **`compute.cljc` `advect-wgsl` Migration onto `yang.wgsl`:**
   - Diff the emitted `advect-wgsl` against `git show master:src/cljc/yang/postgraphics/wgpu/compute.cljc`! Verify 100% semantic & ABI equivalence (`Params` 32-byte 8-field struct, `[0 0]..[0 3]` bindings, `wrap_f32` 64-iteration loop, exact fixed operation order matching `dao.engine/advect-step-cpu`, `workgroup-size` validation `1..256`).
   - Validate the emitted `advect-wgsl` (and emitted 2D fill / 3D `:hash/heat-ramp` / `:material/velvet` shaders) with **Naga 31.0.1** and **Chrome WebGPU** if available!
   - Confirm ZERO raw `(str ...)` WGSL templates remain in `compute.cljc`.
4. **Scope & 4-Runtime Portability:**
   - Confirm zero unauthorized files touched, zero upward `dao.* → yang.*` dependencies, and clean 4-runtime portability.

## Required Verdict Format
List every defect by severity (`P0` / `P1` / `P2` / `P3`) with exact file/line references and concrete reproduction/fix. End with `VERDICT: APPROVED` or `VERDICT: CHANGES REQUESTED`.
