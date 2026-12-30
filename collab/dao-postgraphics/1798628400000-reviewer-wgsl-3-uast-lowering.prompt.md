# Independent Adversarial Code Review — `wgsl-3` (`yang.postgraphics.wgpu.uast` + `wgpu.cljc/specialize`)

You are acting as an **independent senior graphics, compilers, and security reviewer** (OpenAI/Codex family) auditing an implementation authored by a Gemini engineer in worktree `/Users/sto/workspace/datomworld-wgsl-3` (branch `feat/wgsl-3-uast-lowering`, base `master@1994da9b1`).

**Mode:** Read-only review mode. Do NOT modify any tracked repository files. Output your complete structured markdown review report (the orchestrator captures it).

## Authoritative Specification & Context
Read these files carefully before judging:
1. `/Users/sto/workspace/datomworld-wgsl-3/docs/design/yang.postgraphics.wgsl.md` — specifically **§5.2 (Two-Stage Addressed Derivation Provenance)**, **§6 (Pure UAST → `yang.wgsl` EDN Lowering)**, **§9 (Negative Contract)**, and **§10 (`wgsl-3` deliverable & acceptance gate)**.
2. `/Users/sto/workspace/datomworld-wgsl-3/src/cljc/dao/postgraphics/uast.cljc` — `admit`, `specialization-key`, `target-lowering-record`, `derivation-record?`, `evaluate`.
3. `/Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/wgsl.cljc` — `emit`, `content-hash`, v1 grammar, validation rules.
4. Modified/created files in this slice:
   - `/Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu/uast.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-3/src/cljc/yang/postgraphics/wgpu.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu/uast_test.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-3/test/yang/postgraphics/wgpu_test.cljc`
5. Author's findings report:
   - `/Users/sto/workspace/datomworld-wgsl-3/collab/dao-postgraphics/1798626300000-graphics-engineer-wgsl-3-uast-lowering.gemini-4-neon-high.findings.md`

## Adversarial Review Checklist
Inspect every line of `uast.cljc`, `wgpu.cljc`, `uast_test.cljc`, and `wgpu_test.cljc` (`git diff master...HEAD` / `git diff`) with extreme skepticism:

1. **Governance, Trust Boundary & Re-Admission Soundness (§1.4, §5.2, §6.1, §9):**
   - Can a malicious peer smuggle an un-admitted graph, a forged `{:status :admitted ...}` map, tampered `:key`/`:constants`/`:uniformity`, stale approval pins, or raw `yang.wgsl` EDN past `lower-wgsl`, `compile-wgsl`, or `wgpu/specialize`?
   - Inspect `verify-local-admission` and the `:legacy-material-v1` legacy-name qualifier: could the qualifier accidentally relax any `uast/admit` soundness check or create an address-mismatch/confusion vulnerability?
   - Does `specialization-key` include ALL code-generating options (`:manifest`, `:entry`, `:stage`, `:attribute-signature`, `:precision`, `:uniformity`, `:features`, typed `:constants`, `:output-transfer`, `:alpha-mode`, `:binding-realization`, `:workgroup-size`, `:input-realizations`, `:count-param`, `:output-length`) so two different emitted WGSL programs can NEVER collide on the same specialization key?
   - Check the two-stage derivation provenance (`target-lowering-record`): is it valid per `uast/derivation-record?` and does it faithfully bind `:parent`, `:backend :wgpu`, `:lowering`, `:specialization`, and `:wgsl-hash`?

2. **WGSL Semantics, Type Safety & Operator Parity (§6.3, §6.5):**
   - Check EVERY lowered WGSL construct against W3C WGSL spec + Naga strict validation rules:
     - Uniform/storage buffer layouts (`uniform-layout` + `pack-uniforms`): std140/WGSL alignment rules (`vec3<f32>` 16B, `mat3x3<f32>` 3×16B=48B, `mat4x4<f32>` 64B, `mat2x2<f32>` 16B, uniform array stride 16B, struct size rounded to struct align, host-shareable `bool` / `vecN<bool>` refusal).
     - Fields ALWAYS `var<storage, read>` (never `var<uniform>`), except `:advect-compute-v1` runtime-sized storage arrays.
     - Compute scaffolding (`:stage :compute`): 1D `[X 1 1]` enforcement (refuse `y ≠ 1` or `z ≠ 1`), bounds guard `if (i >= bound) { return; }`, disjoint output store `dst_field[i] = ...`. What if there are multiple `:outputs` or non-`u32` `:count-param` (e.g. `i32`)? Check WGSL type matching in `i >= bound`!
     - Control flow (`:if` → `select` vs `[:var-decl]` + `[:if]`): is the `select` guard truly sound (scalar/vector only, no `:sample`/`:fold`/`:read`/`:div`/`:mod`/derivatives)? Is there any subtle bug in SSA scoping when emitting `[:if]` branches (e.g., SSA CSE cache leaking a binding defined inside a `then` branch into the `else` branch or after the `if`)?! **CHECK THIS CAREFULLY!**
     - Bounded `:fold` and `:invoke`: check SSA CSE cache / scoping inside `:for` loop bodies too! Does a `:let` bound inside a `:for` loop leak into outer scope or across iterations?
     - Operator parity: float `:mod`, signed/unsigned integer `:mod` (check WGSL bitwise `&` vs logical `&&` on `vecN<bool>` vs scalar `bool`!!), integer `:div`, unsigned `:neg`, `:rsqrt` → `inverseSqrt`, `:round`, `:normalize` zero-guard, float→`i32`/`u32` cast clamping (check scalar vs vector casts!), mixed scalar/vector ops (`:add`, `:mul`, `:clamp`, `:mix`, `:step`, etc.).
     - Color-space & transfer (§6.4): `:encoded-srgb-unorm` vs `:hardware-srgb` vs `:linear`, `:output-transfer`, `:alpha-mode`, zero `pow(` for sRGB.

3. **Zero Raw WGSL Templates & `wgpu.cljc` Consolidation (§6, §10 `wgsl-3`):**
   - Are `uast.cljc` and `wgpu.cljc` 100% free of raw `(str ...)` WGSL templates?
   - Does `wgpu.cljc/specialize` preserve its public contract (`{:key :freeze :program}`), `hex->bytes` digest round-trip, approval pins, interface limits, and exact refusal `:reason` codes?
   - Did `wgpu_test.cljc` ONLY migrate formatting/unrolling string assertions while keeping 100% of semantic/oracle/approval/bounds/digest checks intact?

4. **4-Runtime Portability & Scope Discipline:**
   - Check for any CLJ/CLJS/CLJD/Jolt portability traps (reader conditional order, `case` with vector constants, `int` on chars, `re-matches` in Jolt, etc.).
   - Confirm zero unauthorized files were touched and zero upward layer dependencies were introduced.

## Required Verdict Format
List every defect by severity (`P0` / `P1` / `P2` / `P3`) with exact file path, line number, concrete failure mode / counterexample, and exact fix.
End with one of:
- `VERDICT: APPROVED` (if zero P0/P1/P2 defects)
- `VERDICT: CHANGES REQUESTED` (if any P0/P1/P2 defect exists)
