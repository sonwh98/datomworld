# Engineering Findings Report — `wgsl-4`: Per-Pixel Software Shader Evaluation, Compositing & Dual CPU Profiles

**Slice:** `wgsl-4` (`docs/design/yang.postgraphics.wgsl.md` §5.2, §6.4, §7, §9, §10)
**Worktree:** `/Users/sto/workspace/datomworld-wgsl-4` (branch `feat/wgsl-4-software-eval`, base `master@3940cdbea`)
**Status:** Implemented in strict scope (uncommitted as instructed; zero commits, merges, or pushes). **One pre-existing out-of-scope test conflict documented in §4 below (`test/yang/postgraphics/dependency_test.clj:75`).**

---

## 1. Executive Summary

Implemented slice `wgsl-4` strictly within the 4 authorized files:

1. **Created [`src/cljc/yang/postgraphics/shade.cljc`](file:///Users/sto/workspace/datomworld-wgsl-4/src/cljc/yang/postgraphics/shade.cljc)** — neutral, pure-math, 4-runtime portable (CLJ, CLJS, CLJD, Jolt) CPU shading, texture sampling, IEC 61966-2-1 sRGB transfer, and linear-light Porter-Duff compositing namespace. Has **zero** dependencies on `yang.postgraphics.wgpu.*`, `dao.nao.wgpu.*`, `dao.postgraphics.*`, `yang.wgsl`, or `yin.vm.*` (depends solely on Layer 0 `dao.host.bytes` plus runtime math).
2. **Modified [`src/cljc/yang/postgraphics/wgpu/scene.cljc`](file:///Users/sto/workspace/datomworld-wgsl-4/src/cljc/yang/postgraphics/wgpu/scene.cljc)** — delegated all extracted pure CPU shade math (`vec3-sub`, `vec3-add`, `dot3`, `vec3-normalize`, `srgb->linear`, `linear->srgb`, `vertex-attrs`, `sample-texture`, `sample-texture-2d`, `generate-mipmaps`, `mip-level-for-triangle`, `blinn-phong`, `shade-mesh-fragment`, `clamp01`) to `yang.postgraphics.shade`, removing 266 net lines of duplicated math while preserving 100% of public var names, signatures, and behavior (zero regressions in `scene_lowering_test.cljc` and `raster_test.cljc`).
3. **Modified [`src/cljc/yang/postgraphics/software.cljc`](file:///Users/sto/workspace/datomworld-wgsl-4/src/cljc/yang/postgraphics/software.cljc)** — kept the existing 31-line `project` whole-frame coverage gate 100% backwards-compatible and added the complete dual-profile CPU realization layer:
   - **`:profile/visual`:** `prepare-visual-program`, `evaluate-visual-pixel`, `render-visual-surface`, `evaluate-visual-compute` with local re-admission via `dao.postgraphics.uast/admit`, pre-flight static derivative gate (`:derivative-unevaluable` before any buffer allocation or pixel emission), linear-light Porter-Duff compositing (`:premultiplied` & `:straight`), explicit `:input-realizations` (`:encoded-srgb-unorm` decoded once; `:linear` and `:hardware-srgb` passed directly with no double-decode), final `:output-transfer` (`:linear` | `:srgb-target` | `:srgb-unorm`), strictly local host texture samplers (never serialized), and verified Stage-1 + Stage-2 software derivation provenance (`:dao.postgraphics.derivation/backend :software`, **omitting `:dao.postgraphics.derivation/wgsl-hash`**).
   - **`:profile/exact-f32`:** `select-compute-backend`, `run-exact-simulation`, and `dispatch-compute`, routing exact-f32 simulation **exclusively** through `dao.engine` (`select-backend`, `open-stage`, `submit-tick`, `advect-step-cpu`, `apply-result-fact`, `verify-parity :exact`) with upfront CPU selection before tick 0 and bitwise binary32 per-tick parity. Refuses any attempt to execute `:profile/exact-f32` through `uast/evaluate` with `:exact-profile-requires-engine`.
4. **Created [`test/yang/postgraphics/software_test.cljc`](file:///Users/sto/workspace/datomworld-wgsl-4/test/yang/postgraphics/software_test.cljc)** — 4-runtime portable test suite (12 tests / 234 assertions on CLJ; 11 portable tests passing on ClojureDart/Dart VM) covering all `wgsl-4` acceptance gates.

No unauthorized files were created or modified.

---

## 2. Detailed Implementation Architecture

### 2.1 Neutral Pure Shade Math Extraction (`yang.postgraphics.shade` & `wgpu/scene.cljc`)
- Extracted pure vector math (`vec3-sub`, `vec3-add`, `dot3`, `vec3-normalize`), IEC 61966-2-1 sRGB encode/decode (`srgb-decode-channel`, `srgb-encode-channel`, `srgb->linear`, `linear->srgb`, `srgb-decode-rgb`, `srgb-encode-rgb`), §6.4 color-transfer ownership (`output-rgb`, `apply-input-realization`, `apply-output-transfer`), linear-light Porter-Duff source-over compositing (`premultiply`, `unpremultiply`, `composite-over-premultiplied`, `composite-over-straight`, `composite-over`), texture sampling & mipmapping (`vertex-attrs`, `sample-texture`, `sample-texture-2d`, `generate-mipmaps`, `mip-level-for-triangle`, `make-texture-sampler`), and linear-space Blinn-Phong shading (`blinn-phong`, `shade-mesh-fragment`).
- Added explicit `:jolt` transcendental branches (`scheme-sqrt`, `scheme-pow`, `scheme-floor`, `scheme-log`) and avoided `transient` vectors in `generate-mipmaps` so `shade.cljc` is cleanly portable across CLJ, CLJS, CLJD, and Jolt.
- `yang.postgraphics.wgpu.scene` delegates directly to `yang.postgraphics.shade` with identical public signatures and behavior. `dao.postgraphics.raster` remains untouched with zero `yang.*` dependencies.

### 2.2 Governance, Local Re-Admission & Stage-2 Software Provenance (`yang.postgraphics.software`)
- **Untrusted Input Rejection (§1.4):** Rejects raw WGSL strings, `yang.wgsl` EDN (`[:wgsl/module ...]`), maps containing `:wgsl-edn` or `:wgsl`, sorted maps, oversized structures, and non-maps immediately with `{:status :refused :reason :untrusted-input ...}`.
- **Local Re-Admission (`verify-local-admission`):** Never trusts peer-supplied `{:status :admitted ...}` records. Recomputes `(world/address (:graph rec))`, validates exact agreement with `(:graph (:key rec))`, `:stage`, `:uniformity`, and normalized `:constants`, and re-admits the graph locally via `dao.postgraphics.uast/admit` under local policy limits. Tampered graphs, tampered digests/uniformity, or inadmissible nodes (e.g. `:effect`) fail closed with `:unverified-admission`. Optional `:approved [graph-addr manifest]` pins are verified and refused on mismatch with `:unapproved-specialization`.
- **Two-Stage Provenance (§5.2):** Emits Stage-1 `uast/source-admission-record` and Stage-2 `uast/target-lowering-record` with `:dao.postgraphics.derivation/backend :software` and **no `:dao.postgraphics.derivation/wgsl-hash` key**, both verified via `uast/derivation-record?`.

### 2.3 Pre-Flight Fail-Closed Derivative Gate & Atomic Surface Rendering (§7.2–§7.3)
- **Pre-Flight Static Scan (`derivative-diagnostic`):** Walks all `:bodies` and `:functions` of the locally admitted graph for `:dpdx`, `:dpdy`, `:fwidth`, or implicit-LOD `:sample` (missing `:lod`). Refuses immediately with `{:status :refused :reason :derivative-unevaluable ...}` before allocating any frame buffer or calling any `:put-pixel!` sink.
- **Defense-in-Depth Runtime Guard:** Locally constructed host samplers (both texture-descriptor samplers from `shade/make-texture-sampler` and wrapped user-supplied local `:samples` closures) also refuse `(nil? lod)` with `:derivative-unevaluable`, and `eval-uast-safe` catches any `:dao.postgraphics/refusal` into a structured refusal map.
- **Atomic Frame Buffer Commit (`render-visual-surface`):** Pre-flights every layer in a multi-layer surface before pixel evaluation, composites covered pixels in linear-sRGB working space (`:premultiplied` or `:straight` source-over), applies final `:output-transfer` (`:linear` | `:srgb-target` | `:srgb-unorm`) once after compositing, and invokes `:put-pixel!` only after all pixels succeed—guaranteeing zero partial frame output on both static derivative refusals and mid-frame runtime refusals (e.g. `:param-out-of-range`).

### 2.4 Dual CPU Profile Separation (`:profile/visual` vs `:profile/exact-f32`, §7.1)
- **`:profile/visual`:** Runs strictly through `dao.postgraphics.uast/evaluate` (`evaluate-visual-pixel`, `render-visual-surface`, `evaluate-visual-compute`, `dispatch-compute :profile/visual`). Matches `uast/evaluate` within `v11.md` §3.2.1 visual bounds (`engine/verify-parity :visual`, ≤ 2 f32 ULP or 1e-6 near zero) across `:hash/heat-ramp`, `:material/velvet`, 2D gradient fill, visual `:hash/advect`, and table-driven operator × edge-case fixtures (`:round` ties-to-even, float `:mod`, integer `:div` truncation toward zero, `u32` modular wrap, float→`u32` clamp, zero-length `:normalize`, vector-bool comparisons).
- **`:profile/exact-f32`:** Owned exclusively by `dao.engine` (`select-compute-backend` → `dao.engine/select-backend`; `run-exact-simulation` → `dao.engine/open-stage` + `dao.engine/submit-tick` + `dao.engine/advect-step-cpu` + `dao.engine/apply-result-fact` + `dao.engine/verify-parity :exact`). Preserves upfront CPU selection before tick 0 (`:exact-mode-cpu-upfront`) when exact GPU parity is unavailable, and verifies bitwise per-tick binary32 parity (`engine/f32-bits`) against direct `dao.engine/advect-step-cpu`. Any attempt to pass `:profile/exact-f32` into the visual UAST path (`prepare-visual-program`, `evaluate-visual-pixel`, `render-visual-surface`, `evaluate-visual-compute`, or `dispatch-compute :profile/exact-f32 {:shader ...}`) is refused with `:exact-profile-requires-engine`.

---

## 3. Verification Results

| Gate | Command | Result |
|---|---|---|
| **clj-kondo lint** | `clj -M:kondo --lint src/cljc/yang/postgraphics/shade.cljc src/cljc/yang/postgraphics/software.cljc src/cljc/yang/postgraphics/wgpu/scene.cljc test/yang/postgraphics/software_test.cljc` | **PASS** — `errors: 0, warnings: 0` (1203ms) |
| **CLJ `software-test` standalone** | `clj -M:test -n yang.postgraphics.software-test` | **PASS** — 12 tests, 234 assertions, 0 failures, 0 errors |
| **CLJ core + regression suites** | `clj -M:test -e :slow -n yang.postgraphics.software-test -n yang.postgraphics.wgpu.scene-lowering-test -n yang.postgraphics.wgpu.raster-test -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.wgpu-test -n dao.engine-test -n dao.postgraphics.uast-test -n yang.postgraphics.catalog-test` | **PASS** — 190 tests, 3,191 assertions, 0 failures, 0 errors |
| **ClojureDart compile + Dart test** | `PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile yang.postgraphics.software-test && dart test test/cljd-out/yang/postgraphics/software-test_test.dart` | **PASS** — `+11: All tests passed!` (`.flutter-plugins-dependencies` clean) |
| **Dependency graph analysis** | `clj ./bin/analyze-deps.clj` | **PASS** — `0` SCCs (`✓ No tightly coupled clusters (SCCs size > 1)`), zero new circular dependencies (only the 2 pre-existing self-edges `dao.nao.wgpu` / `dao.stream.pipe`) |
| **`yang.postgraphics.dependency-test`** | `clj -M:test -n yang.postgraphics.dependency-test` | **FAIL (4 failures in `sibling-isolation`)** — see §4 architectural blocker below |
| **Strict scope check** | `git status --short` | **PASS** — only the 4 authorized files (+ collab prompt/logs/findings) modified/untracked |

---

## 4. Explicit Out-of-Scope Test Blocker & Dependency Transparency (`test/yang/postgraphics/dependency_test.clj`)

### 4.1 `sibling-isolation` Conflict (`test/yang/postgraphics/dependency_test.clj:72-76`)
Running `clj -M:test -n yang.postgraphics.dependency-test` fails **4 assertions** (one per target `:clj`, `:cljs`, `:cljd`, `:jolt`) in `sibling-isolation`:

```clojure
(deftest sibling-isolation
  (doseq [target [:clj :cljs :cljd :jolt]
          root '[yang.postgraphics.interaction yang.postgraphics.software yang.postgraphics.a11y]]
    (is (empty? (filter #(re-find #"^(yang\.postgraphics\.wgpu|dao\.postgraphics|yin\.vm)(\.|$)" (str %))
                        (keys (graph target [root])))))))
```

Observed failure output:
```text
FAIL in (sibling-isolation) (dependency_test.clj:75)
expected: (empty? (filter ... (keys (graph target [root]))))
  actual: (not (empty? (dao.postgraphics.profile dao.postgraphics.world dao.postgraphics.math dao.postgraphics.uast)))
```

**Root Cause:**
- `test/yang/postgraphics/dependency_test.clj` was written in Wave C (`1cc0fd044`) when `yang.postgraphics.software` was a 31-line stub with zero `:require` clauses. Its `sibling-isolation` regex (`#"^(yang\.postgraphics\.wgpu|dao\.postgraphics|yin\.vm)(\.|$)"`) forbids `yang.postgraphics.software` from importing **any** `dao.postgraphics.*` namespace.
- However, `docs/design/yang.postgraphics.wgsl.md` (§1.1, §1.2, §1.3, §7.1, §7.2) and the `wgsl-4` task specification explicitly require `yang.postgraphics.software` (Layer 3) to locally re-admit via `dao.postgraphics.uast/admit`, evaluate via `dao.postgraphics.uast/evaluate`, emit `dao.postgraphics.uast/target-lowering-record`, and hash via `dao.postgraphics.world/address` — all **downward** Layer 3 → Layer 1 dependencies per `src/dev/subsystems.edn`.
- `test/yang/postgraphics/dependency_test.clj` was **not** included in the Authorized Files list, so per strict scope rules and anti-bypass policy it was **left untouched** and no dynamic-require workaround was used.

**Recommended Resolution (requires orchestrator/owner scope authorization):**
Update `sibling-isolation` in `test/yang/postgraphics/dependency_test.clj` so that:
- `yang.postgraphics.interaction` and `yang.postgraphics.a11y` keep the existing regex `#"^(yang\.postgraphics\.wgpu|dao\.postgraphics|yin\.vm)(\.|$)"`, while
- `yang.postgraphics.software` enforces isolation from GPU/VM siblings via `#"^(yang\.postgraphics\.wgpu|yin\.vm)(\.|$)"` (and explicitly confirms zero `dao.nao.wgpu.command`/`boundary`/`custodian`/`mock`/`native`/`web` device imports while allowing downward Layer 3 → Layer 1 `dao.postgraphics.{uast,world,profile,math}`).

### 4.2 Additional Pre-Existing Dependency Observations (for Reviewer Transparency)
1. **Pre-existing upward dependency `dao.postgraphics.canvas` → `yang.postgraphics.software`:** `src/cljc/dao/postgraphics/canvas.cljc:16` (Layer 1) already required `yang.postgraphics.software` (Layer 3) prior to `wgsl-4` (introduced in commit `2acddd10f`). Adding downward `yang.postgraphics.software` → `dao.postgraphics.uast` does **not** create a cycle or SCC (`analyze-deps.clj` reports 0 SCCs), because `dao.postgraphics.uast` → `dao.postgraphics.world` does not depend on `canvas`.
2. **Transitive `dao.engine` → `dao.nao.wgpu.word`:** `yang.postgraphics.software` has **zero direct imports** of `yang.postgraphics.wgpu.*` or `dao.nao.wgpu.*` (verified by `layer-isolation-static-audit` in `software_test.cljc`). Because `wgsl-4` requires `:profile/exact-f32` to route exclusively to `dao.engine`, `dao.engine` transitively brings in `dao.nao.wgpu.word` (pure 64-bit unsigned integer pair arithmetic `[lo hi]`, zero GPU command/device execution).
