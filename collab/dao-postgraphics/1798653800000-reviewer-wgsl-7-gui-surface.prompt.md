# Independent Adversarial Code Review — `wgsl-7` (`:gui/surface` Fragment & Compute Contributors, `star3-4`)

You are acting as an **independent senior graphics, compilers & security reviewer** (OpenAI/Codex family) auditing slice **`wgsl-7`** authored by a Gemini engineer in worktree `/Users/sto/workspace/datomworld-wgsl-7` (branch `feat/wgsl-7-gui-surface`, base `master@e54e3dfd4`).

**Mode:** Read-only review mode. Do NOT modify any tracked repository files.

## Authoritative Specification & Files
1. `/Users/sto/workspace/datomworld-wgsl-7/docs/design/yang.postgraphics.wgsl.md` — §5.2, §7.4, §9, §10 (`wgsl-7`).
2. `/Users/sto/workspace/datomworld-wgsl-7/docs/design/dao.star.v3.md` — `star3-4` `:gui/surface` contract.
3. Modified/created files:
   - `/Users/sto/workspace/datomworld-wgsl-7/src/cljc/yang/postgraphics/surface.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-7/test/yang/postgraphics/surface_test.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-7/test/yang/postgraphics/surface_wgsl7_test.cljc`
4. Author findings report:
   - `/Users/sto/workspace/datomworld-wgsl-7/collab/dao-postgraphics/1798652500000-graphics-engineer-wgsl-7-gui-surface.gemini-4-neon-high.findings.md`

## Adversarial Review Checklist
1. **Zero Raw WGSL String Templates & External GPU Validation (Naga 31.0.1 + Chrome WebGPU):**
   - Confirm ZERO raw WGSL strings and ZERO `(str ...)` WGSL concatenation remain in `surface.cljc`.
   - Validate ALL emitted WGSL modules from `surface.cljc` (fragment surface shader, pixel-buffer blit shader, compute-surface kernel + compute-surface blit/present shader) against **Naga 31.0.1** and **Chrome WebGPU** (`createShaderModule` + `getCompilationInfo`) if available!
2. **Negative Contract (`dao.gui`) & Separate Verified Manifests:**
   - Confirm zero WGSL/pixel/GPU fields in `dao.gui` and zero `dao.nao.wgpu` host ABI changes.
   - Verify separate semantic & lowering manifests are strictly role-checked (swapped, unpinned, or forged manifests refused across BOTH fragment and compute paths).
3. **Fragment Contributor (`lower-uast-wgpu` + `evaluate-uast-software`):**
   - Confirm `evaluate-uast-software` delegates cleanly to `yang.postgraphics.software`, refuses derivatives (`:dpdx`/`:dpdy`/`:fwidth`) and implicit-LOD `:sample` pre-flight (`:derivative-unevaluable`), and produces Stage-2 `:backend :software` provenance omitting `:wgsl-hash`.
   - Confirm `lower-uast-wgpu` produces Stage-2 `:backend :wgpu` provenance with `:wgsl-hash` and `command/valid?` batches.
4. **Compute-Generated `[field-id tick]` Buffer Contributor (`seal-compute-surface-revision`, `lower-compute-surface-wgpu`, `evaluate-compute-surface-software`):**
   - Verify single-owner monotonic `[field-id tick]` sealing, workgroup bounds (`1 <= X <= 256`, `Y = Z = 1`), local `uast/admit` (`:stage :compute`), approval pin enforcement, `command/valid?` compute + blit batch, Stage-2 provenance on both backends, and §9 SDR parity between WGPU and software peer.
   - Probe for any bypasses: forged seals, untrusted WGSL/EDN, wrong stage, derivative-bearing compute defs, malformed sizes/options, out-of-range params.
5. **Presented-Revision Correlation, Texel Hit-Mapping, Lease Retirement & Delayed-Reader Recovery:**
   - Verify `local-position->texel` rejects stale/mismatched presented revisions and handles DPI/scale, crop/fit, origin conventions, boundary inclusion, nearest/linear, and degenerate transforms.
   - Probe `acquire-surface-lease` / `release-surface-lease` / `retire-surface-revisions` / `read-surface-revision`: active leases MUST pin revisions against retirement; releasing leases allows reclaiming old revisions while preserving the current presented revision; delayed readers requesting retired revisions receive structured recovery pointing to the authoritative presented revision.
6. **Scope & 4-Runtime Portability:**
   - Confirm zero unauthorized files touched, zero upward deps, and clean 4-runtime behavior.

## Required Verdict Format
List every defect by severity (`P0` / `P1` / `P2` / `P3`) with exact file/line references and concrete reproduction/fix. End with `VERDICT: APPROVED` or `VERDICT: CHANGES REQUESTED`.
