# Engineering Task — `wgsl-4`: Per-Pixel Software Shader Evaluation, Compositing & Dual CPU Profiles

You are acting as a **senior graphics & systems engineer** implementing slice **`wgsl-4`** of `docs/design/yang.postgraphics.wgsl.md` in worktree `/Users/sto/workspace/datomworld-wgsl-4` (branch `feat/wgsl-4-software-eval`, base `master@3940cdbea`).

**Do NOT commit, merge, or push.** Leave all changes uncommitted in `/Users/sto/workspace/datomworld-wgsl-4` and write your findings report to:
`/Users/sto/workspace/datomworld-wgsl-4/collab/dao-postgraphics/1798633800000-graphics-engineer-wgsl-4-software-eval.gemini-4-neon-high.findings.md`

---

## Authoritative Specification & Required Reading
Read these files before writing code:
1. `/Users/sto/workspace/datomworld-wgsl-4/docs/design/yang.postgraphics.wgsl.md` — specifically **§7 (Dual CPU Profiles, Software Pixel Realization & Four Shader Domains)**, **§5.2 (Two-Stage Addressed Derivation Provenance — note software-only realizations OMIT `:wgsl-hash`)**, **§6.4 (Color-Space & Transfer Ownership)**, **§9 (Negative Contract)**, and **§10 (`wgsl-4` deliverable & falsifiable acceptance gate)**.
2. `/Users/sto/workspace/datomworld-wgsl-4/src/cljc/yang/postgraphics/software.cljc` — existing 31-line coverage gate (`project`) that MUST remain 100% backwards-compatible.
3. `/Users/sto/workspace/datomworld-wgsl-4/src/cljc/yang/postgraphics/wgpu/scene.cljc` — inspect the reusable pure CPU shade math (`blinn-phong`, `shade-mesh-fragment`, texture sampling / sRGB helpers around lines 1000–1240) to extract cleanly into a neutral pure-math namespace in Yang (so `yang.postgraphics.software` never imports `yang.postgraphics.wgpu.*` and `dao.postgraphics.raster` NEVER acquires an upward dependency on `yang.*`).
4. `/Users/sto/workspace/datomworld-wgsl-4/src/cljc/dao/postgraphics/uast.cljc` — inspect `admit`, `evaluate`, `specialization-key`, `source-admission-record`, `target-lowering-record`, `derivation-record?`, and `:derivative-unevaluable` refusal.
5. `/Users/sto/workspace/datomworld-wgsl-4/src/cljc/dao/engine.cljc` — inspect `advect-step-cpu`, `select-backend`, and exact-f32 ownership (`:profile/exact-f32` MUST execute exclusively via `dao.engine`, NEVER duplicated inside `uast/evaluate` or `software.cljc`).
6. `/Users/sto/workspace/datomworld-wgsl-4/src/dev/subsystems.edn` and `/Users/sto/workspace/datomworld-wgsl-4/test/yang/postgraphics/dependency_test.clj` — verify layer boundaries (`yang.postgraphics.*` is Layer 3; zero upward deps from `dao.*` into `yang.*`; `yang.postgraphics.software` MUST NOT depend on `yang.postgraphics.wgpu.*` or `dao.nao.wgpu.*`).

---

## Authorized Files (Strict Scope)
You may ONLY create or modify:
1. **NEW:** `src/cljc/yang/postgraphics/shade.cljc` — neutral pure-math CPU shading/sampling/color-transfer helpers extracted from `yang.postgraphics.wgpu.scene` (zero `wgpu` / `dao.nao.wgpu` imports, 4-runtime portable).
2. **MODIFY:** `src/cljc/yang/postgraphics/wgpu/scene.cljc` — delegate the extracted pure CPU shade math (`blinn-phong`, `shade-mesh-fragment`, etc.) to `yang.postgraphics.shade` preserving exact public var names and behavior (zero regressions in `scene_lowering_test.cljc` or any demo tests!).
3. **MODIFY:** `src/cljc/yang/postgraphics/software.cljc` — keep existing `project` intact AND build the complete per-pixel software shader evaluation, linear-light compositing, dual-profile dispatch (`:profile/visual` vs `:profile/exact-f32`), software derivation provenance, and fail-closed `:derivative-unevaluable` handling.
4. **NEW:** `test/yang/postgraphics/software_test.cljc` — comprehensive 4-runtime portable `.cljc` test suite (CLJ, CLJS, CLJD, Jolt) covering every `wgsl-4` acceptance gate.

**Do NOT modify:** `dao/postgraphics/uast.cljc`, `dao/postgraphics/raster.cljc`, `dao/engine.cljc`, `yang/wgsl.cljc`, `yang/postgraphics/wgpu/uast.cljc`, `yang/postgraphics/wgpu/shaders/*`, or `dao/nao/wgpu/*`.

---

## Core Requirements (Design §7 & §10 `wgsl-4`)

### 1. Neutral Pure Shade Math Extraction (`yang.postgraphics.shade`)
- Extract reusable pure CPU shade math (`blinn-phong`, `shade-mesh-fragment`, and their pure vector/sRGB/texture-sampling helpers) out of `yang.postgraphics.wgpu.scene` into `yang.postgraphics.shade`.
- `yang.postgraphics.wgpu.scene` delegates to `yang.postgraphics.shade` with identical public signatures and behavior.
- `yang.postgraphics.software` and `yang.postgraphics.shade` MUST have **zero** dependencies on `yang.postgraphics.wgpu.*` or `dao.nao.wgpu.*`, and `dao.postgraphics.*` MUST have **zero** dependencies on `yang.*`.

### 2. Dual CPU Evaluation Profiles (§7.1)
Implement explicit profile-governed execution in `yang.postgraphics.software`:
- **`:profile/visual` (`evaluate-visual-pixel`, `render-visual-surface`, `evaluate-visual-compute`):**
  - Locally re-admits / verifies `admitted` through `dao.postgraphics.uast/admit` (never trusting peer-supplied `{:status :admitted ...}` unverified; rejects raw WGSL or `yang.wgsl` EDN!).
  - **Pre-flight derivative gate (before committing any pixel / frame output):** Checks for `:dpdx`, `:dpdy`, `:fwidth`, or implicit-LOD `:sample` (sample without `:lod`) statically across the admitted graph AND during evaluation; refuses immediately with `{:status :refused :reason :derivative-unevaluable ...}` BEFORE allocating or mutating any output frame buffer!
  - For each covered pixel `(x, y)` (or sample), builds `{:params ... :fields ... :samples ...}` with locally constructed host samplers (never serialized), applies `:input-realizations` (`:encoded-srgb-unorm` decoded to linear-sRGB; `:linear` / `:hardware-srgb` passed directly — preventing double-decode), evaluates via `dao.postgraphics.uast/evaluate`, applies linear-light compositing (`:premultiplied` / `:straight` source-over in linear-sRGB working space), and applies final `:output-transfer` (`:linear` | `:srgb-target` | `:srgb-unorm`) matching `v11.md` §9 and `wgsl-3` §6.4!
  - Emits a valid Stage-2 `dao.postgraphics.uast/target-lowering-record` with `:dao.postgraphics.derivation/backend :software` and **OMITS `:wgsl-hash`** (verified via `uast/derivation-record?`!).
- **`:profile/exact-f32` (`run-exact-simulation` / `dispatch-compute`):**
  - Routes `:profile/exact-f32` **exclusively** to `dao.engine` (`dao.engine/select-backend` + `dao.engine/advect-step-cpu`), NEVER duplicating exact-f32 simulation logic inside `uast/evaluate` or `software.cljc`.
  - Preserves upfront CPU selection before tick 0 when exact GPU parity is unavailable, and verifies bitwise per-tick parity with `dao.engine/advect-step-cpu`.
  - Refuses any attempt to run `:profile/exact-f32` through `uast/evaluate` (structured refusal `:exact-profile-requires-engine`).

### 3. Portable 4-Runtime Test Suite (`test/yang/postgraphics/software_test.cljc`)
Remember 4-runtime portability rules:
- NO vector-constant `(case ...)` forms (CLJD fails with `cljd-hash not implemented for PersistentVector` — always use `cond`).
- NO `re-matches` in portable `.cljc` tests (Jolt).
- Reader conditional order: `#?(:jolt ... :cljd ... :clj ... :cljs ...)` or `#?(:cljd nil :clj ...)` for JVM-only static audits.
- Test coverage MUST include:
  1. **Visual profile parity fixtures:** `:hash/heat-ramp`, `:material/velvet`, 2D gradient fill (`:linear` vs `:srgb-unorm`, `:premultiplied` vs `:straight`), visual `:hash/advect` compute field evaluation, and table-driven operator × edge-case fixtures matching `uast/evaluate` within `v11.md` §3.2.1 visual bounds (`≤ 2 f32 ULP` or `1e-6` near zero).
  2. **Per-pixel surface rendering & linear-light compositing:** Multi-layer source-over compositing in linear-sRGB, explicit-LOD texture sampling via local host samplers, `:encoded-srgb-unorm` vs `:linear` input realizations (no double-decode), and `:srgb-unorm` output encoding.
  3. **Exact profile exclusive ownership:** `:profile/exact-f32` routes exclusively through `dao.engine/select-backend` + `dao.engine/advect-step-cpu`, matching bit-for-bit across ticks, selecting CPU upfront before tick 0 when exact GPU parity is unavailable, and refusing `:profile/exact-f32` through visual UAST path.
  4. **Derivative refusal before partial frame output:** Shaders containing `:dpdx`, `:dpdy`, `:fwidth`, or implicit-LOD `:sample` refuse cleanly with `:derivative-unevaluable` and produce zero partial pixel/frame output.
  5. **Governance & provenance:** Untrusted/tampered `{:status :admitted ...}` or raw WGSL/EDN refused; software `target-lowering-record` passes `uast/derivation-record?` with `:backend :software` and **no `:wgsl-hash`**.
  6. **Existing `software/project` coverage gate** regressions + **`yang.postgraphics.shade`** unit tests + **layer isolation audit** confirming zero `wgpu`/`dao.nao.wgpu` imports in `software.cljc` and `shade.cljc`.

---

## Mandatory Verification Before Finishing
1. `clj -M:kondo --lint src/cljc/yang/postgraphics/shade.cljc src/cljc/yang/postgraphics/software.cljc src/cljc/yang/postgraphics/wgpu/scene.cljc test/yang/postgraphics/software_test.cljc` (0 errors, 0 warnings).
2. `clj -M:test -e :slow -n yang.postgraphics.software-test -n yang.postgraphics.wgpu.scene-lowering-test -n dao.engine-test -n dao.postgraphics.uast-test -n yang.postgraphics.dependency-test` (0 failures, 0 errors).
3. `PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile yang.postgraphics.software-test && dart test test/cljd-out/yang/postgraphics/software-test_test.dart` (0 failures, 0 errors; restore `.flutter-plugins-dependencies` afterward).
4. `clj ./bin/analyze-deps.clj` (0 SCCs, 0 layer violations, zero upward `dao.* → yang.*` deps).
5. `git status --short` confirming only authorized files were created/modified.
