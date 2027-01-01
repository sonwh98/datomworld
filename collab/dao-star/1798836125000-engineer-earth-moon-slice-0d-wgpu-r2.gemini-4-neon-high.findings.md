Completed-GMT: 2027-01-01 20:51:03 GMT
Completed-Local: 2027-01-02 03:51:03 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: 84a70989-79c3-475a-8760-87f8122135d6
Model: gemini-4-neon-high

# Slice 0D Engineer Report — Executable Layer 2 GPU Scene + HUD Composition (Gate 4, Round 2)

**Branch**: `feat/earth-moon-0d` (based on `master@9f409ac20`)
**Commit**: `1588c4b6dc01041611384c85189b8f3a2d3e04dc` (pushed to `origin/feat/earth-moon-0d`)
**Governing Ruling**: `1798829103000-architect-slice-0d-portal-strategy-ruling.gemini-4-neon-high.findings.md` (Option A — isolated offscreen color+depth portal clear composited in painter order)

---

## 1. State Found vs State Left (Per File)

Prior delegate (`glm-5.4`) exhausted budget mid-run, leaving 14 uncommitted files (`clj-kondo`: 0 errors, 22 warnings; 6 test failures; 5 trapped `deftest`s never executing; multiple semantic and CLJD portability bugs).

| File | State Found | State Left (Committed in `1588c4b6`) |
|---|---|---|
| `src/cljc/yang/postgraphics/wgpu/scene.cljc` | Modified cleanly: added `depth-comparators`, `depth-pass?`, optional `:depth-compare` (default `:less`, rejecting unknown values with `:unsupported-depth-compare`) to `rasterize-triangle!`, `rasterize-line!`, `render-3d!`. 0 new public `defn`s. | Verified unchanged against ruling; 0 new public `defn`s; all rasterizer and scene-lowering regression tests green. |
| `src/cljc/yang/postgraphics/wgpu/scene_world.cljc` | New (3 public `defn`s: `scene-programs`, `lower-scene-world`, `scene-world-cpu-draws`). Had 2 kondo warnings (single-arg `and` at line 331, unused `factor` at line 823); missing Rule A5 camera-reachability check for explicit `:camera-id`; missing `:scene/group` cycle guard; unsafe `(zero? %)` on non-numeric scope element; unsafe `(count vertices)` on non-vector vertices; unvalidated non-qualified `:texture` lookup. | Fixed all issues: explicit `:camera-id` must be reachable from `root-id` (Rule A5); added ancestor cycle guard in `walk`; guarded `vertices` vector check, `scope` u32 predicate, and `qualified-keyword?` in `texture-of`; fixed both kondo warnings. Public surface verified: exactly 3 `defn`s (`scene-programs`, `lower-scene-world`, `scene-world-cpu-draws`). |
| `src/cljc/yang/postgraphics/wgpu/portal.cljc` | New (3 public `defn`s: `validate-portals`, `portal-programs`, `lower-portal-fragment`). Had 5 kondo warnings + 4 infos; **semantic bug #1**: `check-camera` accepted unreachable orphan `:scene/camera` nodes (unused `root-id` warning); **semantic bug #2**: `walk-ui` enforced portal-chain A2/A3/A4 restrictions on *every* `:ui/group` including sibling HUD groups with no `:view/portal` descendants; **semantic bug #3**: `resolve-space` ignored explicit `:target-extent` when `:physical-placements` was nil, weakening Rule B3 resize-race enforcement; no `:ui/group` cycle guard. | Fixed all issues: `check-camera` enforces `(some #{camera} (reachable scene-world root-id))`; `walk-ui` accumulates ancestor violations (preserving A2 -> A3 -> A4 precedence) and enforces them only on `:view/portal` descendants, plus `:ui/group` cycle guard; `resolve-space` records `:surface-bounds` when `:target-extent` is supplied without `:physical-placements` so Rule B3 catches surface-shrink races pre-link; fixed all kondo warnings/infos (removed redundant `(long (scene/mfloor ...))`). Public surface verified: exactly 3 `defn`s (`validate-portals`, `portal-programs`, `lower-portal-fragment`). |
| `test/yang/postgraphics/wgpu/scene_world_test.cljc` | **Critical bug**: missing `)` on line 235 + extra `)` on line 351 trapped 4 `deftest`s (`rasterizer-depth-compare-coplanar`, `line-rasterizer-honors-depth-compare`, `render-3d-threads-depth-compare`, `cpu-draws-mirror-the-lowered-state`) plus `rasterize-scene!` *inside* `scene-world-refuses-fail-closed` (reported by kondo as 5 `inline def` warnings) — none of those 4 tests actually executed. Also had misplaced assertion message on line 222, 4 unused bindings, and once freed `cpu-draws-mirror-the-lowered-state` crashed with NPE because `[:scale 0.0001 0.0001 0.0001]` was singular (`det = 1e-12`) under `scene/mat4-invert`. | Fixed paren balance (all 11 top-level `deftest`s now run, 160 assertions); fixed `[:scale 0.01 0.01 0.01]` + explicit `:status :ok` assertions in `cpu-draws-mirror-the-lowered-state`; added Rule A5 orphan unreachable camera test; fixed misplaced assertion message and all unused bindings. 0 kondo warnings. |
| `test/yang/postgraphics/wgpu/portal_test.cljc` | Unused require `dao.postgraphics.profile`. Verified A5 refusal-table rows existed and passed. | Removed unused require; added A5 unreachable-camera and unresolved in-world root rows; added test proving sibling HUD `:ui/group` styling (opacity/rounded-rect clip) is permitted when not on a portal ancestor chain; added Rule B3 resize-race test (`:target-extent [32 24]` refusing default `[4 4 32 32]` portal pre-link). 18 `deftest`s, 249 assertions, 0 kondo warnings. |
| `test/dao/postgraphics/gate4_fixture.cljc` | 4 unused bindings (`r g b a` at line 307); `(sort-by (comp vec first) (:vertices op))` would throw on >1 vertex buffer slot; no CLJD JSON parse helper (`dart:convert`). | Fixed unused bindings (`[bytes]`); changed `(sort-by (comp vec first) ...)` to `(sort-by first ...)`; added portable `parse-json` (CLJ `clojure.data.json`, CLJS `js/JSON.parse`, CLJD `dart:convert/jsonDecode` + `dart->clj`) and `wire-json-data` string-key normalizer. 0 kondo warnings. |
| `test/dao/postgraphics/gate4_portal_shaders_test.cljc` | **4 defects**: (1) `frozen-wire-matches-the-live-lowering` failed all 6 assertions (compared keyword-keyed `live` against string-keyed `json/read-str` output, and lacked `:cljd` branch); (2) missing `)` at line 99 turned the `:sampler` `(is ...)` assertion into an unevaluated message argument to the first `(is ...)` (kondo info at line 100); (3) JVM-only `System/getenv` at line 209 inside unconditional `deftest live-browser-readback` broke CLJS/CLJD portability; (4) CLJD `read-file` returned a closure `#(.readAsStringSync ...)` instead of a string. | Fixed all 4 defects: `frozen-wire-matches-the-live-lowering` compares `wire-json-data` vs `parse-json` portably across CLJ/CLJS/CLJD; fixed paren balance in `offscreen-color-is-a-linear-sampled-attachment` so `:sampler` assertion runs; wrapped `System/getenv` inside `#?(:clj ... :default ...)` within unconditional `(deftest live-browser-readback ...)`; fixed CLJD `read-file` to call `(.readAsStringSync (io/File. path))`; removed stale docstring reference to nonexistent `dao.postgraphics.web.gate4-portal-test`. 8 `deftest`s, 149 assertions (+ 75 live WebGPU assertions under `POSTGRAPHICS_GATE4_LIVE=1`), 0 kondo warnings. |
| `test/fixtures/postgraphics/gate4/{browser.mjs,draw2d.wgsl,export.clj,goldens.edn,hashes.edn,mesh.wgsl,wire.json}` | Present, with Apple Metal-3 goldens in `goldens.edn` and frozen shaders/hashes/wire. | Verified byte-exact match against live lowering (`frozen-shader-content`, `frozen-wire-matches-the-live-lowering`), verified `export.clj` lints with 0 errors/0 warnings, and **re-verified live on Apple Metal-3 WebGPU via `browser.mjs`** (75/75 assertions passed). |

**Forbidden-file check**: Zero edits to `src/cljc/dao/nao/wgpu/**`, `src/cljc/yang/postgraphics/wgpu/shaders/mesh.cljc`, `yang.postgraphics.{interaction,a11y,software,shade}`, `yang.html`, `dao.html.router`, `datomworld.demo.*`, or `test/fixtures/postgraphics/p1/**`.

---

## 2. Verification & Exact Test Outputs

### 2.1 Initial Baseline Failures Found Before Fixes (Verbatim)

1. `clojure -M:test -n yang.postgraphics.wgpu.scene-world-test -n yang.postgraphics.wgpu.portal-test -n dao.postgraphics.gate4-portal-shaders-test`:
   - `Ran 35 tests containing 532 assertions. 6 failures, 0 errors.`
   - All 6 failures were in `dao.postgraphics.gate4-portal-shaders-test/frozen-wire-matches-the-live-lowering` (`gate4_portal_shaders_test.cljc:91` and 5x `:93`) due to keyword-keyed `live` vs string-keyed `frozen`.
2. After freeing the 4 trapped `deftest`s in `scene_world_test.cljc`:
   - `clojure -M:test -n yang.postgraphics.wgpu.scene-world-test`: `Ran 11 tests containing 158 assertions. 0 failures, 1 errors.`
   - Verbatim error:
     ```
     ERROR in (cpu-draws-mirror-the-lowered-state) (Numbers.java:1099)
     the depth compare reaches the rasterizer: an equal-depth scene under :less keeps the first draw
     expected: (not= (get (rasterize-scene! a) [16 16]) (get (rasterize-scene! b) [16 16]))
       actual: java.lang.NullPointerException: Cannot invoke "Object.getClass()" because "x" is null
     ```
   - Fixed by replacing singular `[:scale 0.0001 0.0001 0.0001]` with `[:scale 0.01 0.01 0.01]`, verified via G0-focused single-var run (`-v yang.postgraphics.wgpu.scene-world-test/cpu-draws-mirror-the-lowered-state`: `Ran 1 tests containing 15 assertions. 0 failures, 0 errors.`).
3. Initial sandboxed `POSTGRAPHICS_GATE4_LIVE=1` run failed because macOS sandbox blocked Chrome GPU process (`sandbox initialization failed: Operation not permitted`, `GPU process isn't usable. Goodbye.`). Re-ran unsandboxed (`BypassSandbox: true`) — passed on Apple Metal-3.

### 2.2 Final Post-Commit Verification Battery (All Green on `1588c4b6`)

| Check | Exact Command | Exact Output / Counts |
|---|---|---|
| Gate 4 combined (post-format committed tree) | `clojure -M:test -n yang.postgraphics.wgpu.scene-world-test -n yang.postgraphics.wgpu.portal-test -n dao.postgraphics.gate4-portal-shaders-test` | `Ran 37 tests containing 558 assertions. 0 failures, 0 errors.` |
| `scene-world-test` | `clojure -M:test -n yang.postgraphics.wgpu.scene-world-test` | `Ran 11 tests containing 160 assertions. 0 failures, 0 errors.` |
| `portal-test` | `clojure -M:test -n yang.postgraphics.wgpu.portal-test` | `Ran 18 tests containing 249 assertions. 0 failures, 0 errors.` |
| `gate4-portal-shaders-test` (frozen goldens + wire + oracle) | `clojure -M:test -n dao.postgraphics.gate4-portal-shaders-test` | `Ran 8 tests containing 149 assertions. 0 failures, 0 errors.` |
| Tier-4 LIVE WebGPU browser readback (Apple Metal-3, unsandboxed) | `POSTGRAPHICS_GATE4_LIVE=1 clojure -M:test -n dao.postgraphics.gate4-portal-shaders-test -v dao.postgraphics.gate4-portal-shaders-test/live-browser-readback` | `Gate 4 browser {:vendor apple, :architecture metal-3}` / `Ran 1 tests containing 75 assertions. 0 failures, 0 errors.` |
| Gate 16 no-cart dependency check | `zsh -ic 'bb -f src/dev/check_no_cart_dep.clj'` | `No-cart dependency check OK: clj=1066ns/218protected, cljs=864ns/206protected, cljd=850ns/197protected, jolt=1095ns/229protected` (exit 0) |
| Dependency & P1/scene regression tests | `clojure -M:test -n dao.nao.wgpu.dependency-test -n yang.postgraphics.dependency-test -n dao.postgraphics.p1-shaders-test -n yang.postgraphics.wgpu.scene-lowering-test` | `Ran 17 tests containing 290 assertions. 0 failures, 0 errors.` |
| Adjacent `wgpu` regression tests | `clojure -M:test -n yang.postgraphics.wgpu.raster-test -n yang.postgraphics.wgpu.composer-test -n yang.postgraphics.wgpu.gui-composition-test` | `Ran 85 tests containing 2030 assertions. 0 failures, 0 errors.` |
| `clj-kondo` lint (all 8 touched `.cljc`/`.clj` files, post-format) | `clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/scene.cljc src/cljc/yang/postgraphics/wgpu/scene_world.cljc src/cljc/yang/postgraphics/wgpu/portal.cljc test/yang/postgraphics/wgpu/scene_world_test.cljc test/yang/postgraphics/wgpu/portal_test.cljc test/dao/postgraphics/gate4_fixture.cljc test/dao/postgraphics/gate4_portal_shaders_test.cljc test/fixtures/postgraphics/gate4/export.clj` | `linting took 1974ms, errors: 0, warnings: 0` (exit 0) |

---

## 3. Gate-4 Exit Criteria -> Tier Proof Matrix

Offscreen color format locked to `:rgba8unorm-srgb` paired with `shaders/mesh/emit {:target :linear :image :linear}` (byte-identical to frozen P1 `mesh-linear.wgsl`, digest `053573efb524371e1fc20f5cc9e01365eded9c96ec8bc93ce9f454ea4393cff8`), with `fs_image` premultiplied-over compositing on `:rgba8unorm-srgb`/`:bgra8unorm-srgb`.

| Gate-4 Criterion | Tier 1 (Plan / Command Assertions, `.cljc`) | Tier 2 (CPU Reference Rasterizer + Compositor Oracle, `.cljc`) | Tier 3 (`dao.nao.wgpu.mock` + `composer/link` + `composer-flow`, `.cljc`) | Tier 4 (Real-WebGPU Apple Metal-3 + Frozen Goldens) |
|---|---|---|---|---|
| **(a) Outside-portal sentinel untouched** | `portal-test/criterion-a-plan-clears-only-the-offscreen-attachments`, `scene-world-test/lower-scene-world-emits-isolated-offscreen-step` (offscreen `[32 32 1]` attachments, `:load :load` root composite, `[4 4 32 32]` scissor) | `portal-test/criterion-a-sentinel-outside-portal-untouched` (exact `[255 0 255 255]` outside portal+HUD; `[4 5 10 255]` background + lit textured Earth inside) | `portal-test/multi-step-plan-settles-clean-with-revision-chaining`, `scene-world-test/scene-fragment-settles-through-the-mock` (`[1 0] -> [2 0]` revision chain, 0 in-flight, 0 refusals) | `a-sentinel` frame in `gate4-portal-shaders-test` (`goldens-match-the-cpu-oracle`, `goldens-encode-the-criteria`, `goldens-lock-the-offscreen-format-decision`, `live-browser-readback` on Apple Metal-3) |
| **(b) Equal-depth matches `:less-equal`** | `scene-world-test/depth-compare-is-parameterized`, `portal-test/criterion-b-emits-parameterized-less-equal-depth` (default `:less-equal`, parameterized `:less`/`:greater`/`:always`) | `scene-world-test/rasterizer-depth-compare-coplanar`, `line-rasterizer-honors-depth-compare`, `render-3d-threads-depth-compare`, `cpu-draws-mirror-the-lowered-state`, `portal-test/criterion-b-coplanar-equal-depth-matches-less-equal` (B green wins under `:less-equal`, A red wins under `:less`) | `portal-test/multi-step-plan-settles-clean-with-revision-chaining` (`:compare :less-equal` settled through `boundary/render-step` & `mock/execute`) | `b-coplanar-less-equal` (`[0 255 0 255]`) vs `b-coplanar-less` (`[255 0 0 255]`) in frozen goldens + live Apple Metal-3 readback |
| **(c) Overlapping HUD composites above portal** | `portal-test/criterion-c-root-composites-portal-then-hud-in-painter-order` (painter order `[image, solid, solid]`, pre-portal HUD, inter-portal HUD, duplicate HUD occurrence masking, `premultiplied-over` blend) | `portal-test/criterion-c-hud-composites-over-portal-pixels` (exact `profile/blend-pixel-premultiplied` over portal 3D pixels + opaque outside HUD + analytic linear mean check) | `portal-test/multi-step-plan-settles-clean-with-revision-chaining` (`:draw2d/image` + `:draw2d/solid` validated in one pass) | `c-hud-over-portal` frame in frozen goldens + live Apple Metal-3 readback (within <=2/255 of Tier 2 oracle) |
| **(d) Multi-portal ordering verified** | `portal-test/criterion-d-two-portals-get-isolated-steps-and-compose-in-order` (Steps 0 & 1 distinct offscreen color+depth IDs; Step 2 composites `portal-a` -> `portal-b` -> HUD) | `portal-test/criterion-d-two-overlapping-portals-keep-independent-depth-and-order` (independent depth buffers, `portal-b` wins overlap, HUD wins over overlap, sentinel untouched) | `portal-test/two-portal-plan-settles-clean` (3-step pass settles clean, 0 in-flight, exact resource accounting) | `d-two-portals` 3-step WebGPU frame in frozen goldens + live Apple Metal-3 readback |
| **(e) Pre-submission refusal of unsupported interleavings** | **Primary lowering-time proof**: `portal-test/lowering-refuses-unsupported-interleavings-pre-submission` (table-driven A1–A7 incl. all A5 subcases + portal cap >8 + sibling HUD isolation check), `validate-portals-alone-refuses-the-topology-rules`, `scene-world-test/scene-world-refuses-fail-closed` (zero commands emitted) | N/A (refused before execution) | **Primary submission-time proof**: `portal-test/submission-time-refusals-dispatch-nothing` (B1 missing offscreen backing -> `:missing-dependency`; B2 write+sample hazard -> `:validation`; B2 stale revision -> `:stale`; B3 format mismatch -> `:validation`; B3 surface-extent shrink -> `:portal-extent-out-of-bounds`; `(= 0 (:in-flight accounting))`) | N/A (refused before submission) |

---

## 4. UNFINISHED Items / Non-Run Lanes

- **Tier 4 (Real WebGPU)**: **COMPLETE** (both frozen goldens and live Apple Metal-3 Chrome readback verified with 0 failures).
- **CLJS & CLJD runtime test lanes**: Not executed in this laptop-local round (per brief, CLJS/CLJD remote execution is run by the orchestrator). All new `.cljc` files and tests obey the unconditional-`deftest` portability law, wrap JVM-only `System/getenv`/`ProcessBuilder` inside `#?(:clj ...)`, and provide `:clj`/`:cljs`/`:cljd` implementations for file reading and JSON parsing (`gate4_fixture.cljc`, `gate4_portal_shaders_test.cljc`), but **CLJS compile and CLJD Dart shard runs remain to be executed by the orchestrator**.

---

## 5. Residual Risks Carried Forward (Per Ruling §5)

1. **Per-frame offscreen VRAM churn & ledger pressure (Slices 1, 2, 4)**: `lower-portal-fragment` allocates attempt-scoped offscreen color+depth attachments; Slice 1/2 hosts must retire `:resources` immediately after frame completion or reuse stable attachment IDs across same-extent frames, fenced by `(active-device-gen, revision)`.
2. **Dual-peer browser HUD duplication (Slice 2)**: In simultaneous DOM + WebGPU `<canvas>` mode, Slice 2 must pass only the viewport portal projection to `<canvas>` so HUD controls are not drawn in both DOM (`yang.html`) and canvas.
3. **CLJS/CLJD runtime verification of `gate4_fixture` / `gate4_portal_shaders_test`**: Dart JSON decode (`dart->clj`) and `dart:io` file reads in `gate4_fixture.cljc`/`gate4_portal_shaders_test.cljc` follow the exact `cbor_fixtures.cljc` / `dao.star.signals` idioms, but have not yet been executed on the Dart runtime in this run.
4. **Tiled mobile GPU offscreen bandwidth (Slice 4 / Gate 6)**: Option A adds one offscreen pass + one composite pass per portal; any future single-portal full-target elision fast path (if Gate 6 mobile telemetry requires it) remains strictly opt-in behind `portal/lower-portal-fragment`.
