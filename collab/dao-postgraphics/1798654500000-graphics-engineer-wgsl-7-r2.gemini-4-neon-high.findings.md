# R2 Remediation Report — `wgsl-7` (`:gui/surface` Fragment & Compute Contributors)

- **Worktree:** `/Users/sto/workspace/datomworld-wgsl-7` (`feat/wgsl-7-gui-surface`, uncommitted)
- **Reviewed Findings Addressed:** `1798653800000-reviewer-wgsl-7-gui-surface.gpt-6.3-astra.findings.md` (5 P1 + 2 P2 — **7/7 resolved**)
- **Authorized Files Touched:**
  - `src/cljc/yang/postgraphics/surface.cljc`
  - `src/cljc/yang/gui.cljc` (lines 2248–2268 only, strictly for P1-5)
  - `test/yang/postgraphics/surface_wgsl7_test.cljc`

---

## Fixes Implemented

| ID | Severity | Defect | Resolution | Regression Test |
|---|---|---|---|---|
| **P1-1** | P1 | Compute `:count-param` bypass broke GPU/software pixel-count parity and was absent from the sealed payload. | Sealed `:count-param` into `compute-payload` and enforced in both `seal-compute-surface-revision` and `prepare-compute-surface` (both WGPU and software peers) that any `:count-param` names a declared uniform `:u32`/`:i32` input whose runtime value strictly equals `(* w h)` (refusing mismatches with `:count-mismatch` and unsealed injections with `:unverified-revision`). | `:count-param :heat/width` (= 2 on 2×2) refused at seal (`:count-mismatch`) and unsealed injection refused (`:unverified-revision`); exact matching `:count-param :heat/count` (= 4) succeeds on both peers with mock replay. |
| **P1-2** | P1 | `evaluate-compute-surface-software` accepted mismatched `:previous-buffer` across fields, owners, dimensions, encodings, or broken tick chains. | Added `validate-previous-compute-buffer` run fail-fast before compute evaluation verifying `sealed-buffer?`, `:field-id`, `:owner-id`, `:pixel-size`, `:encoding`, monotonic `:tick`, and `(= (:previous-tick revision) (:tick previous-buffer))`. | `:field/compute-heatmap` tick-7 buffer passed into `:other` tick-8 refused (`:field-mismatch`), plus `:wrong-owner`, `:encoding-mismatch`, `:stale-revision` (broken chain), and `:pixel-size-mismatch`. |
| **P1-3** | P1 | `evaluate-uast-software` discarded straight-alpha RGB when `alpha == 0.0` via `render-visual-surface` source-over compositing against transparent black, diverging from Chrome GPU readback `[64 64 128 0]`. | Switched `evaluate-uast-software` per-pixel evaluation to `software/evaluate-visual-pixel` (after pre-flight `software/prepare-visual-program`), preserving straight-alpha RGB when `alpha == 0.0` across `:linear-srgb` and `:srgb`. | Fragment alpha `0.0` fixture with RGB `[0.25 0.25 0.5]` produces exact `[0.25 0.25 0.5 0.0]` (`[64 64 128 0]` quantized) and encoded sRGB RGB with `0.0` alpha. |
| **P1-4** | P1 | `correlate-presented-hit` allowed omitted presentation IDs and unleased hits against stale retained revisions. | Required explicit `:presented-revision` or `:presented-seal-id` (refusing omitted identity with `:stale-revision` + `:missing-presentation-identity`). Without `:lease-id`, hits must match custody's current authoritative revision/seal (retired revisions refuse with `:revision-retired` / `:delayed-reader-recovery`; stale retained revisions refuse with `:stale-revision`). Historical retained revisions succeed ONLY with an explicitly validated active `:lease-id`. | Verified omitted presentation IDs refuse, stale tick-1 retained revision without lease refuses (`:stale-revision`), and tick-1 WITH active `:lease/hist` succeeds with exact tick-1 RGBA. |
| **P1-5** | P1 | `yang.gui` admitted `:wgsl-edn [:wgsl/module]` inside `:gui/surface` `:surface/data`. | Extended `surface-realization-keys` in `src/cljc/yang/gui.cljc` with `:wgsl-edn`, `:wgsl/module`, `:binding`, `:group`, `:uniform`, `:storage`, `:workgroup-size`, `:gpu/handle`, `:msdf`, `:atlas`, `:halo`, and added `wgsl-module-form?` rejection for any `[:wgsl/module ...]` vector anywhere in `:gui/surface` attrs/data/children. | Verified all extended keys top-level & nested, plus `{:wgsl-edn [:wgsl/module]}` and `{:payload [:wgsl/module [:fn :f [] :void]]}` in `:surface/data`, are rejected with `:dao.gui/invalid-surface-slot` / `:realization-keys`. |
| **P2-6** | P2 | Fragment `prepare-uast` did not check optional `(:stage semantic-manifest)`. | Required `(or (not (contains? semantic-manifest :stage)) (= :fragment (:stage semantic-manifest)))` in `prepare-uast` (refusing `:compute` with `:manifest-role`), mirroring `prepare-compute-surface`. | Fragment semantic manifest declaring `:stage :compute` with valid recomputed pins/seal refused (`:manifest-role`) on both WGPU and software peers. |
| **P2-7** | P2 | 1D compute dispatch could exceed WebGPU baseline `maxComputeWorkgroupsPerDimension` (65,535). | Added `max-compute-dispatch-x` (`65535`) check in `prepare-compute-surface` and `compute-render-batch`, refusing `dispatch-x > 65535` with `:dispatch-limit-exceeded`. | 256×256 surface with `[1 1 1]` workgroup (dispatch `[65536 1 1]`) refused (`:dispatch-limit-exceeded`) on both peers; 256×256 with `[64 1 1]` succeeds with `:dispatch [1024 1 1]`. |

---

## Verification

- **`clj-kondo` (surface files):** `errors: 0, warnings: 0` (`src/cljc/yang/postgraphics/surface.cljc`, `test/yang/postgraphics/surface_wgsl7_test.cljc`, `test/yang/postgraphics/surface_test.cljc`). Also linted `src/cljc/yang/gui.cljc` (0 errors; only 1 unrelated pre-existing warning at line 2549 outside our authorized lines 2248–2268).
- **CLJ Tests (9 namespaces):** `yang.postgraphics.surface-test`, `yang.postgraphics.surface-wgsl7-test`, `yang.gui-test`, `yang.gui.stage1-test`, `yang.gui.world-test`, `yang.html-test`, `yang.postgraphics.software-test`, `yang.postgraphics.wgpu.uast-test`, `yang.postgraphics.dependency-test` — **Ran 134 tests containing 2856 assertions. 0 failures, 0 errors.**
- **ClojureDart (`cljd compile` + `dart test`):** `yang.postgraphics.surface-test` + `yang.postgraphics.surface-wgsl7-test` — **Compilation succeeded, `+14: All tests passed!`** (`.flutter-plugins-dependencies` restored).
- **`clj ./bin/analyze-deps.clj`:** `✓ No tightly coupled clusters (SCCs size > 1)`, 0 layer violations.
- **`git status --short`:** only authorized files modified/created; nothing committed, merged, or pushed.
