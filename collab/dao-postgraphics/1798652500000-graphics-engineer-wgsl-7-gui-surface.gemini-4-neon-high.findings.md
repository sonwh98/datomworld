# Findings Report — `wgsl-7`: Complete `:gui/surface` Fragment & Compute Contributors (`star3-4` Contract)

- **Worktree:** `/Users/sto/workspace/datomworld-wgsl-7`
- **Branch:** `feat/wgsl-7-gui-surface` (based on `master@e54e3dfd4`, uncommitted per instructions)
- **Authoring Specifications:** `docs/design/yang.postgraphics.wgsl.md` (§5.2, §7.4, §9, §10 `wgsl-7`), `docs/design/dao.star.v3.md` (`star3-4`)

---

## 1. Summary of Changes

### Authorized Files Modified / Created
1. **MODIFIED:** [`src/cljc/yang/postgraphics/surface.cljc`](file:///Users/sto/workspace/datomworld-wgsl-7/src/cljc/yang/postgraphics/surface.cljc)
2. **MODIFIED (lint-only):** [`test/yang/postgraphics/surface_test.cljc`](file:///Users/sto/workspace/datomworld-wgsl-7/test/yang/postgraphics/surface_test.cljc) — removed unused `:refer [testing]` and switched `#?(:cljd nil ... :clj ...)` to `#?@(:cljd [] ... :clj [...])` so `clj-kondo` reports 0 errors and 0 warnings while leaving all 8 existing tests (292 assertions) untouched.
3. **NEW:** [`test/yang/postgraphics/surface_wgsl7_test.cljc`](file:///Users/sto/workspace/datomworld-wgsl-7/test/yang/postgraphics/surface_wgsl7_test.cljc) — 4-runtime portable `.cljc` acceptance suite (6 `deftest` suites, 419 assertions on JVM; 6/6 passing on ClojureDart alongside 8/8 in `surface_test.cljc` = 14/14 Dart tests).

No unauthorized files were touched (`dao/gui/*`, `dao/nao/wgpu/*`, `dao/postgraphics/uast.cljc`, `yang/wgsl.cljc`, `yang/postgraphics/wgpu/uast.cljc`, `yang/postgraphics/software.cljc`, and `yang/html.cljc` are all unmodified).

---

## 2. Implementation Details by Requirement

### 2.1 Zero Raw WGSL String Templates (`surface.cljc`)
- Replaced `vertex-position`, `vertex-source`, `pixel-fragment`, and all `(str ...)` WGSL concatenations with closed v1 `yang.wgsl` EDN declarations:
  - `surface-position-edn` (`:fn :surface_position`)
  - `vertex-decls-edn` (`:fn :surface_vertex`, with optional `:struct :SurfaceVertex` when UV interpolation is active)
  - `pixel-fragment-decls-edn` / `pixel-blit-module-edn` (`:fn :surface_fragment` using `textureLoad` over `texture_2d<f32>`)
  - `compute-blit-module-edn` (`:struct :BlitDims`, `var<storage, read> compute_pixels: array<vec4<f32>>`, `output_rgb`, `:fn :surface_vertex`, `:fn :surface_compute_blit`)
- `lower-uast-wgpu` now calls `wgpu-uast/lower-wgsl`, merges the lowered fragment declarations with `(vertex-decls-edn (some? uv-name))` into a single `[:wgsl/module ...]`, emits ONCE via `(yang.wgsl/emit combined-edn {:library source/srgb-library})`, and attaches the verified Stage-2 target derivation record (`uast/target-lowering-record` with `:wgsl-hash (:content-hash emitted)`).
- `assemble-pixel-buffer-frame` emits `pixel-blit-module-edn` via `yang.wgsl/emit` and exposes `:wgsl` and `:content-hash`.
- Verified statically via JVM reader inspection in `surface_wgsl7_test.cljc`: zero raw WGSL tokens appear in any non-docstring string literal and the only `(str ...)` call in `surface.cljc` is `(str "blake3-" (world/digest manifest))`.

### 2.2 Fragment Software Contributor Routed Through `yang.postgraphics.software`
- `evaluate-uast-software` now routes through `software/prepare-visual-program` + `software/render-visual-surface`:
  - Derivative-bearing (`:dpdx`/`:dpdy`/`:fwidth`) and implicit-LOD `:sample` shaders are refused statically with `:derivative-unevaluable` BEFORE any pixel evaluation (`prepare-uast` checks `software/derivative-diagnostic` for `:software` role prior to coverage checks, and `software/prepare-visual-program` enforces defense-in-depth pre-flight refusal).
  - Returns verified Stage-1 (`:source-derivation`) and Stage-2 (`:derivation`) provenance records (`uast/derivation-record?` true, `:backend :software`, omitting `:wgsl-hash`) alongside `:specialization-key`.
  - Preserves 100% backwards compatibility with all `surface_test.cljc` assertions.
- Also hardened `seal-uast-revision` and `prepare-uast` to reject untrusted raw WGSL strings, `[:wgsl/module ...]` EDN, or maps carrying `:wgsl`/`:wgsl-edn` (`:untrusted-input`), as well as compute-staged lowering manifests (`:manifest-role`).

### 2.3 Compute-Generated `[field-id tick]` Buffer Contributor Path (WGPU & Software Peers)
Implemented pure, single-owner compute surface functions in `yang.postgraphics.surface`:
- **`seal-compute-surface-revision`**: seals `[field-id tick]` compute surface snapshots binding `:field-id`, single-owner `:owner-id`, strictly monotonic `:tick`, `:slot`, `:pixel-size`, `:definition`, `:semantic` pin, and `:workgroup-size` (default `[64 1 1]`, validated `1 <= X <= 256`, `Y = Z = 1`). Rejects untrusted raw WGSL/EDN, invalid workgroup bounds, wrong owner, mismatched `[field-id slot]`, unverified previous seals, and non-monotonic ticks.
- **`lower-compute-surface-wgpu`**:
  - Enforces separate verified semantic and lowering manifests (role-checked for `:wgpu`/`:compute-wgpu` and `:stage :compute`), verified `[field-id tick]` seal, local `uast/admit` (`{:stage :compute}`), workgroup bounds, and local approval pins.
  - Compiles the compute kernel via `wgpu-uast/compile-wgsl` (`:stage :compute`, `:binding-realization :packed-uniform-v1`, `:workgroup-size [X 1 1]`, `:output-length (* w h)` or `:count-param`, optional `:index-param`), packs uniforms via `wgpu-uast/pack-uniforms`, and emits a `yang.wgsl` compute-to-surface blit/present shader (with Chebyshev `srgb_encode` spliced on `:srgb`, zero `pow()`).
  - Builds a normalized `dao.nao.wgpu` command batch (`command/valid?`, zero host ABI changes, replayed cleanly through `dao.nao.wgpu.mock/replay`) with a 2-step pass: `:compute` step writing `[batch-id :compute-pixels]` (`[1 0]` -> `[2 0]`) followed by a `:render` blit step presenting `[2 0]` to `[batch-id :output]` (`[1 0]` -> `[2 0]`).
  - Returns `:batch`, `:commands`, `:program`, `:blit-program`, `:wgsl`, `:blit-wgsl`, `:content-hash`, `:blit-content-hash`, `:specialization-key`, `:derivation` (`:backend :wgpu`, `uast/derivation-record?`), `:source-derivation`, `:revision`, `:field-id`, `:tick`, `:field-revision`, `:manifest-id`, `:dispatch`, `:output`, `:compute-buffer`.
  - Pinned cross-runtime SHA-256 of the emitted compute WGSL (`compute-definition`): `5175642a81c20070a0368f6d607ad488e6f5e40213efe408dc762af809979b2f` (verified identical on Clojure JVM and ClojureDart Dart 3).
- **`evaluate-compute-surface-software`**:
  - Evaluates the exact same locally re-admitted compute definition independently via `software/evaluate-visual-compute` across all `(* w h)` elements, applies `:output-transfer`, quantizes RGBA8 bytes, seals the resulting `[field-id tick]` pixel buffer (chaining `:previous-buffer` when supplied), and attaches verified Stage-1 + Stage-2 software provenance (`:backend :software`, omitting `:wgsl-hash`).
  - Verified within `v11.md` §9 SDR parity (`verify-sdr-parity`) against both analytical references and the fragment-shader software peer across `:linear-srgb` and `:srgb`.

### 2.4 Lease Retirement, Delayed-Reader Recovery & Presented-Revision Correlation
Implemented pure, state-threaded custody & lease helpers in `yang.postgraphics.surface`:
- **`create-surface-custody`** & **`publish-surface-revision`**: enforce single-owner monotonic `[field-id tick]` revision chains (`:previous-id` continuity, `:owner-id`, `:field-id`, optional `:slot` identity, verified `sealed-buffer?`).
- **`acquire-surface-lease`** & **`release-surface-lease`**: allow readers to pin specific `[field-id tick]` revisions (with optional `:expires-at` tick bound), preventing reclamation while held.
- **`retire-surface-revisions`**: optionally expires leases where `:expires-at <= now-tick`, reclaims unpinned old revisions, NEVER reclaims any revision pinned by an active lease, and ALWAYS retains the authoritative current presented revision.
- **`read-surface-revision`**: serves active leased or retained revisions without tearing; when a delayed reader requests a retired revision (or presents an expired lease after retirement), refuses cleanly with `:reason :revision-retired` and a `:recovery :delayed-reader-recovery` diagnostic carrying `:requested-revision`, `:authoritative-revision`, `:authoritative-seal-id`, and `:authoritative-tick` so the reader recovers cleanly.
- **`correlate-presented-hit`**: correlates `:local-position` texel hit-testing strictly against custody's presented revision (rejecting retired revisions with `:delayed-reader-recovery` and mismatched seal IDs with `:stale-revision`) before delegating to `local-position->texel` across full DPI, origin, fit/crop, sampling, affine transform, boundary, and degenerate-transform geometry.

---

## 3. Verification Results

All 5 mandatory verification gates passed with zero errors and zero warnings:

| Gate | Command | Result |
|---|---|---|
| **1. clj-kondo** | `clj -M:kondo --lint src/cljc/yang/postgraphics/surface.cljc test/yang/postgraphics/surface_wgsl7_test.cljc test/yang/postgraphics/surface_test.cljc` | **PASS** — `errors: 0, warnings: 0` |
| **2. CLJ Test Suite** | `clj -M:test -e :slow -n yang.postgraphics.surface-test -n yang.postgraphics.surface-wgsl7-test -n yang.html-test -n yang.postgraphics.software-test -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.dependency-test` | **PASS** — `Ran 67 tests containing 2111 assertions. 0 failures, 0 errors.` |
| **3. ClojureDart** | `clojure -M:clojuredart:cljd compile yang.postgraphics.surface-test yang.postgraphics.surface-wgsl7-test && dart test test/cljd-out/yang/postgraphics/surface-test_test.dart test/cljd-out/yang/postgraphics/surface-wgsl7-test_test.dart` (restored `.flutter-plugins-dependencies`) | **PASS** — `Compilation succeeded`, `+14: All tests passed!` (cross-runtime pinned SHA-256 matched byte-for-byte) |
| **4. Dependency Analysis** | `clj ./bin/analyze-deps.clj` | **PASS** — `✓ No tightly coupled clusters (SCCs size > 1)`, 0 layer violations, 0 upward `dao.* → yang.*` deps (also verified across `:clj`/`:cljs`/`:cljd`/`:jolt` in `yang.postgraphics.dependency-test`) |
| **5. Git Scope Check** | `git status --short` | **PASS** — only `src/cljc/yang/postgraphics/surface.cljc`, `test/yang/postgraphics/surface_test.cljc`, and `test/yang/postgraphics/surface_wgsl7_test.cljc` modified/created (uncommitted) |

### Additional Notes
- **Mock Boundary Replay:** All three GPU command batches (`lower-uast-wgpu`, `assemble-pixel-buffer-frame`, and `lower-compute-surface-wgpu`'s 2-step compute+render pass) were replayed through `dao.nao.wgpu.mock/replay` (`dao.nao.wgpu.boundary`), verifying resource generations, expected/next revision transitions, binding layouts, and `:dao.nao.wgpu/completed` execution with zero boundary refusals.
- **Native WGPU Library:** Running optional `DATOM_SURFACE_NATIVE_TEST=1` noted `build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib` is not pre-built in this worktree; all portable command validation, `yang.wgsl` emission, mock boundary replay, and cross-runtime JVM/Dart suites passed 100%.
