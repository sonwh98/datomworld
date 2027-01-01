Completed-GMT: 2027-01-01 21:29:12 GMT
Completed-Local: 2027-01-02 04:29:12 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: 4ab32493-8ee3-4889-adc4-51a762eeebdb
Model: gemini-4-neon-high

# Slice 0D Fix Round Findings (r3 — Codex r1 REJECT + Architect Dispositions 1798844000000)

- **Branch**: `feat/earth-moon-0d`
- **Base commit**: `dca37e637` (orchestrator CLJD reader-conditional fix preserved)
- **Fix commit**: `f7fc5fe4ca8596d0eac82fcc5b7a53e7d61e9c70` (`fix(yang.postgraphics): Slice 0D fix round — codex r1 findings per Architect dispositions 1798844000000 (B2/B3 zero-dispatch preflight, fonts, lighting, oracle fidelity, portability)`)
- **Public surface unchanged**: `portal.cljc` (3 public `defn`s), `scene_world.cljc` (3 public `defn`s), `composer_flow.cljc` (+0 new public `defn`s), `draw2d.cljc` (+0 new public `defn`s), `composer.cljc` (untouched), `dao/nao/wgpu/**` (untouched).

---

## Finding-by-Finding Disposition Table

| Finding / Ruling | What Changed | Test(s) Proving It |
|---|---|---|
| **BLOCKER-1 / B2+B3 zero-dispatch preflight** (Architect Q3 — Option b-strict) | Added private `preflight-display-batch!` in `src/cljc/yang/postgraphics/wgpu/composer_flow.cljc` invoked inside `submit-display!`'s `number` closure right after `composer/link` or `composer/finalize-plan` and before `hand-off`. Pure virtual projection over `(:commands numbered)` seeded from `device` (`:surfaces`, `:resources`+`:backings`, `:programs`), without mutating `device`, calling `boundary/append!`, or rejecting live `:pending` backpressure. Enforces B1 (`:missing-dependency`), B2 (target aliasing of `:surface` or texture subresources, intra-step write+sample overlap, sampler-kind binding mismatches, `:render-attachment` usage, exact `expected-revision` + consecutive `next-revision` chaining across steps), and B3 (surface/attachment format consistency when known, `:scissor`/`:viewport` bounds against configured surface/attachment extent -> `:extent-out-of-bounds`, surface `:generation` -> `:stale`). | `yang.postgraphics.wgpu.portal-test/submission-time-refusals-dispatch-nothing` (authored + closed `:commands` plans across B1 missing-dependency, B2 write+sample on texture slot `[1 0]`, B2 sampler-kind on `[1 1]`, B2 surface & texture aliasing, B2 stale revision, B3 format mismatch, B3 configured-surface shrink `[64 48]`->`[32 24]`; asserts `:refused`/`:plan-refused`/expected `:cause`, `nil` `:plan`, 0 host `execute` calls, 0 `:dao.nao.wgpu/dispatched` facts, unchanged `mock/accounting` + `:last-request`, unfrozen arbiter, and immediate clean follow-up success on the same arbiter). Regressions green in `composer-flow-test`, `composer-test`, `p4-soak-test`, `wgpu-ui-stream-test`. |
| **BLOCKER-2 (CLJD reader trap)** | Preserved orchestrator's `dca37e637` `#?(:cljd nil :clj ...)` gates in `gate4_fixture.cljc` and `gate4_portal_shaders_test.cljc`. | Verified `clj -M:clojuredart:cljd compile dao.postgraphics.gate4-portal-shaders-test dao.postgraphics.gate4-fixture yang.postgraphics.wgpu.portal-test yang.postgraphics.wgpu.scene-world-test` -> `Compilation succeeded - All clear!`. |
| **BLOCKER-3 (CLJS `integer?` on `[32.0 32]`)** | Replaced `[32.0 32]` with genuinely fractional `[32.5 32]` in `scene_world_test.cljc`, and documented the portable mathematical-integer contract in both `scene_world.cljc` (`positive-u32?`) and `scene_world_test.cljc`. | `yang.postgraphics.wgpu.scene-world-test/scene-world-refuses-fail-closed` — passes identically on both JVM (`46 tests / 776 assertions`) and CLJS/Node (`46 tests / 776 assertions`). |
| **MAJOR A5 (inline/external portal `:children`)** | Updated `check-children` in `src/cljc/yang/postgraphics/wgpu/portal.cljc`: external portals must omit `:children` (`(not (contains? node :children))`); inline portals must carry `(and (contains? node :children) (= [(:root node)] (:children node)))`. | `yang.postgraphics.wgpu.portal-test/lowering-refuses-unsupported-interleavings-pre-submission` & `validate-portals-alone-refuses-the-topology-rules` (added omitted, `nil`, `[]`, and extra-child rows for inline portals; `nil`, `[]`, and non-empty rows for external portals). |
| **MAJOR target-extent divergence** | Updated `physical-target-extent`, `resolve-space`, `validate-portals`, and `lower-portal-fragment` in `src/cljc/yang/postgraphics/wgpu/portal.cljc` to preserve exact integer `:physical-target-extent` (`long`s) and pass it into `draw2d/lower-ui-fragment` (avoiding JVM `integer?` rejection of doubles), so portal quads and HUD draws project onto identical dimensions. | `yang.postgraphics.wgpu.portal-test/fractional-dpr-snaps-portal-extents-like-draw2d` (logical `[64 48]`, DPR `1.5`, explicit `:target-extent [100 80]` != DPR-derived `[96 72]`; decodes both portal and HUD `Parameters` uniform buffers and asserts `m00 = 2/100`, `m11 = -2/80`). |
| **MAJOR fonts (Architect Q1 — Option a)** | Admitted `:font/default` alongside `#{:font/monospace :font/system-monospace}` in `draw2d.cljc`'s `paragraph-vertices` (`src/cljc/yang/postgraphics/wgpu/draw2d.cljc:4939`), realized via existing embedded atlas (`text/atlas-rgba-bytes`, `text/measure-text-advance`, `text/text-quad-vertices`), adding 0 public `defn`s and 0 shader/atlas changes. Kept all fail-closed guards (`:font/serif`, custom fonts, weight != 400, `:italic?`, `:wrap?`, non-ASCII). | `yang.postgraphics.wgpu.portal-test/canonical-compiled-gui-hud-lowers-and-settles-with-default-font` (compiles canonical `:gui/stack` with `:gui/viewport-3d` + `:gui/row` + `:gui/button` + unstyled `[:gui/text {:value "Pause" / "Drag: Scrub" / "Reset"}]` via `yang.gui/compile-world` + `text/measure-text`, lowers through `portal/lower-portal-fragment`, asserts `:draw2d/glyph` ops after `:draw2d/image` + 256×256 atlas put, settles via `cf/submit-display!` + mock) and `unsupported-hud-fonts-and-non-ascii-still-refuse-fail-closed` (`:font/serif`, `"Ω"` -> `:unsupported-paragraph`, 0 commands). |
| **MAJOR zero-light 96-byte minimum binding** | Updated `lighting-bytes` in `src/cljc/yang/postgraphics/wgpu/scene_world.cljc` to emit one zeroed 48-byte dummy `Light` when logical light count is 0 (96 bytes total, `camera_count.w == 0.0`, per `docs/design/dao.postgraphics.v10.md:251`), and declared `{:min-size 96}` on `[2 0] :read-only-storage` in `scene-programs`. | `yang.postgraphics.wgpu.scene-world-test/zero-light-scene-emits-96-byte-minimum-lighting-binding` + `scene-programs-reuse-frozen-mesh-shader` + Tier 4 live Chrome WebGPU frame `:e-zero-light` (`gate4_portal_shaders_test`). |
| **MAJOR light direction (`w=0`) + ancestor transforms** | Replaced `pose-direction` (`scene/pose-point`) with `mat4-transform-dir` (homogeneous `w=0`) + `world-direction` composing `own-model * pose->mat4(pose)` in `scene_world.cljc`. Recorded `{:id :model}` for cameras in `walk` and composed `camera-model * pose->mat4(pose)` in `camera-of` (updating both view matrix and world camera position). | `yang.postgraphics.wgpu.scene-world-test/light-direction-uses-w0-and-composes-ancestor-transforms` (directional light at `:position [0 0 1]` keeps `[0 0 -1]`; light under translated+rotated `:scene/group` rotates without translation contamination; camera under translated `:scene/group` reflects shifted world position & view). |
| **MAJOR CPU oracle fidelity (sRGB + post-interp normals)** | Rewrote `sample-linear` in `scene_world.cljc` to decode each of the 4 bilinearly tapped sRGB texels to linear BEFORE filtering interpolation (matching hardware `:rgba8unorm-srgb` sampling). Added private `prepare-mesh-vertex` keeping transformed normals unnormalized (`scene/apply-normal-matrix`) until fragment shading normalizes them (matching `mesh.wgsl:125,133`). Added contrasting 2×1 black/white texture + nonuniform `[:scale 4 1 1]` fixture `contrast-nonuniform-ui-world`. | `yang.postgraphics.wgpu.scene-world-test/cpu-oracle-matches-hardware-srgb-filtering-and-post-interp-normals` + Tier 4 live Chrome WebGPU frame `:f-contrast-nonuniform` (real Apple Metal-3 readback `[188 188 188 255]` and `[128 128 128 255]` match CPU oracle with **0/255 diff**). |
| **MAJOR A7 shadowed texture + `:scene/instances` scope** (Architect Q2 — Option b) | Collected all declared textures (`:scene/geometry :texture` AND `:material :base-color`) in `walk` and validated every declared ref against `:textures` via `texture-of` BEFORE selecting the effective texture in `lower-scene-world`. Kept bulk `:scene/instances` fail-closed refused (`:unsupported-scene-node` / `:node-kind-unsupported`) and documented the amended Slice 0D contract in `scene_world.cljc`'s docstring. | `yang.postgraphics.wgpu.scene-world-test/scene-world-refuses-fail-closed` (shadowed unresolved prototype `:texture` refused `:unresolved-texture-ref`; `:scene/instances` refused `:unsupported-scene-node`). |
| **MAJOR fail-closed geometry** | Updated `pack-geometry` and `material-of` in `scene_world.cljc`: absent `:indices` generates sequential triangles when `(zero? (mod n 3))` (refuses otherwise) and stores resolved `:triangles` for CPU draws; explicit empty `:indices []` refuses `:unsupported-scene-node`; per-vertex `:colors` refuses `:unsupported-scene-node`; explicit `:double-sided? false` (on geometry or material) refuses fail-closed instead of emitting `:cull :none`. | `yang.postgraphics.wgpu.scene-world-test/fail-closed-geometry-indices-colors-and-sidedness` (tests all 5 cases). |
| **MAJOR fixture node IDs** | Replaced qualified `(keyword (name (:id p)) "viewport")` with unqualified `(keyword (str (name (:id p)) "-viewport"))` in `test/dao/postgraphics/gate4_fixture.cljc` and updated test selectors in `portal_test.cljc`. | `yang.postgraphics.wgpu.portal-test/positive-fixture-worlds-have-empty-structural-diagnostics` asserts `(empty? (world/structural-diagnostics w))` for all 6 positive fixture worlds (`scene-world`, `ui-world`, `two-world`, `coplanar-ui-world`, `zero-light-ui-world`, `contrast-nonuniform-ui-world`). |
| **MINOR A3/A1** | Updated `translation-result` in `portal.cljc` to accept explicit identity/pure-2D-translation forms (`:matrix16`, `:matrix9`, `:affine`, `:scale` 1, `:rotate-*` 0, `:quaternion` identity, `:compose`) while refusing non-identity/non-translation. Updated `check-nested` in `portal.cljc` with `panel-embeds-portal-or-ui?` to classify `:scene/panel` embedding reachable UI/portals as A1 (`:nested-portal-unsupported`) and ordinary unsupported panels as A6 (`:unsupported-scene-node`). | `yang.postgraphics.wgpu.portal-test/a3-accepts-explicit-identity-transforms` + updated `refusal-table` rows for A3 non-identity `:matrix16`, A1 embedded-UI `:scene/panel`, and A6 ordinary `:scene/panel`. |
| **MINOR Tier-4 tightening** | Tightened live browser readback and frozen golden checks in `gate4_portal_shaders_test.cljc` to require **exact equality (±0)** on all sentinel probes. Added uncovered Portal-2-over-Portal-1 probe `[31 33]` (outside HUD `[30 24 8 8]`) and Portal-2-exclusive probes `[44 20]` and `[38 35]` to frame `:d-two-portals`, plus live frames `:e-zero-light` and `:f-contrast-nonuniform`. Regenerated `wire.json` and `goldens.edn` via `export.clj` + real Chrome WebGPU `browser.mjs`. | `dao.postgraphics.gate4-portal-shaders-test` (`goldens-match-the-cpu-oracle`, `goldens-encode-the-criteria`, `live-browser-readback` with `POSTGRAPHICS_GATE4_LIVE=1` -> 95 assertions, 0 failures). |
| **A4 partial-clip offscreen allocation** | Allocated offscreen color+depth attachments in `portal.cljc` to the clipped destination extent (`:clip-rect`), threading an exact NDC sub-frustum crop (`:frustum-rect`) into `scene_world/camera-of` when clipped and compositing `clip-rect` with `[0,0]->[1,1]` UVs and matching scissor. Updated `gate4_fixture/cpu-composite-root` to index offscreen images by `clip-rect` origin. | `yang.postgraphics.wgpu.portal-test/a4-partial-clip-allocates-clipped-offscreen-extent` (verifies `[16 24 1]` clipped offscreen allocation, `[8 8 16 24]` scissor, untouched cropped sentinel, and pixel agreement with unclipped portal). |

---

## Live Goldens Provenance

`test/fixtures/postgraphics/gate4/wire.json` and `test/fixtures/postgraphics/gate4/goldens.edn` were regenerated cleanly from the live lowering and real hardware Chrome WebGPU execution on this MacBook (never hand-edited):
1. `clojure -Sdeps '{:aliases {:gate4 {:extra-paths ["test"]}}}' -M:gate4 test/fixtures/postgraphics/gate4/export.clj` -> wrote `wire.json`, `hashes.edn`, `draw2d.wgsl`, `mesh.wgsl` (4 program hashes; `mesh.wgsl` remains byte-identical to `test/fixtures/postgraphics/p1/mesh-linear.wgsl`).
2. `node test/fixtures/postgraphics/gate4/browser.mjs < test/fixtures/postgraphics/gate4/wire.json > <capture.json>` — ran outside the Seatbelt sandbox (`BypassSandbox: true`, because macOS Chrome's GPU process cannot initialize its own sandbox inside Seatbelt: `GPU process isn't usable`). Adapter: `{:vendor "apple", :architecture "metal-3"}`, 7/7 frames validated with zero WebGPU validation or OOM errors.
3. `clojure -Sdeps '{:aliases {:gate4 {:extra-paths ["test"]}}}' -M:gate4 test/fixtures/postgraphics/gate4/export.clj <capture.json>` -> froze `goldens.edn`.
4. `POSTGRAPHICS_GATE4_LIVE=1 clojure -M:test -n dao.postgraphics.gate4-portal-shaders-test -v dao.postgraphics.gate4-portal-shaders-test/live-browser-readback` — ran outside sandbox (`BypassSandbox: true`), passed all 95 assertions (0 failures, 0 errors), including exact ±0 sentinel checks and 0/255 diff on `[8 16]` (`[188 188 188 255]`) and `[24 16]` (`[128 128 128 255]`) of `:f-contrast-nonuniform`.

---

## Verification Battery (Verbatim Outputs)

### 1. Slice 0D Core Tests (JVM)
```
$ clojure -M:test -n yang.postgraphics.wgpu.scene-world-test -n yang.postgraphics.wgpu.portal-test -n dao.postgraphics.gate4-portal-shaders-test
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.postgraphics.gate4-portal-shaders-test

Testing yang.postgraphics.wgpu.portal-test

Testing yang.postgraphics.wgpu.scene-world-test

Ran 46 tests containing 776 assertions.
0 failures, 0 errors.
```

### 2. Slice 0D Core Tests (CLJS / Node — bonus cross-host check)
```
$ zsh -ic 'clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge "{:ns-regexp \"^(yang\\\\.postgraphics\\\\.wgpu\\\\.(scene-world|portal)-test|dao\\\\.postgraphics\\\\.gate4-portal-shaders-test)$\"}"'
[:test] Build completed. (123 files, 122 compiled, 0 warnings, 7.19s)

$ NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js
Testing dao.postgraphics.gate4-portal-shaders-test

Testing yang.postgraphics.wgpu.portal-test

Testing yang.postgraphics.wgpu.scene-world-test

Ran 46 tests containing 776 assertions.
0 failures, 0 errors.
```

### 3. Regression Suite (JVM)
```
$ clojure -M:test -n yang.postgraphics.wgpu.scene-lowering-test -n yang.postgraphics.wgpu.raster-test -n yang.postgraphics.wgpu.composer-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.composer-flow-test -n dao.postgraphics.p4-soak-test -n dao.star.wgpu-ui-stream-test -n dao.postgraphics.p1-shaders-test
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.postgraphics.p1-shaders-test

Testing dao.postgraphics.p4-soak-test

Testing dao.star.wgpu-ui-stream-test

Testing yang.postgraphics.composer-flow-test

Testing yang.postgraphics.wgpu.composer-test

Testing yang.postgraphics.wgpu.gui-composition-test

Testing yang.postgraphics.wgpu.raster-test

Testing yang.postgraphics.wgpu.scene-lowering-test

Ran 171 tests containing 3856 assertions.
0 failures, 0 errors.
```

### 4. Cart Dependency & Namespace Dependency Checks
```
$ zsh -ic 'bb -f src/dev/check_no_cart_dep.clj'
No-cart dependency check OK: clj=1066ns/218protected, cljs=864ns/206protected, cljd=850ns/197protected, jolt=1095ns/229protected

$ clojure -M:test -n dao.nao.wgpu.dependency-test
Testing dao.nao.wgpu.dependency-test
Ran 1 tests containing 99 assertions.
0 failures, 0 errors.

$ clojure -M:test -n yang.postgraphics.dependency-test
Testing yang.postgraphics.dependency-test
Ran 2 tests containing 61 assertions.
0 failures, 0 errors.
```

### 5. `clj-kondo` Lint (All Touched Files)
```
$ clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/composer_flow.cljc src/cljc/yang/postgraphics/wgpu/draw2d.cljc src/cljc/yang/postgraphics/wgpu/portal.cljc src/cljc/yang/postgraphics/wgpu/scene.cljc src/cljc/yang/postgraphics/wgpu/scene_world.cljc test/dao/postgraphics/gate4_fixture.cljc test/dao/postgraphics/gate4_portal_shaders_test.cljc test/yang/postgraphics/wgpu/portal_test.cljc test/yang/postgraphics/wgpu/scene_world_test.cljc test/fixtures/postgraphics/gate4/export.clj
linting took 6125ms, errors: 0, warnings: 0
```

### 6. ClojureDart Compilation
Ran with `BypassSandbox: true` because Flutter's tool bootstrap writes `/Users/sto/.config/flutter`, which is outside the sandbox write allowlist:
```
$ zsh -ic 'clj -M:clojuredart:cljd compile dao.postgraphics.gate4-portal-shaders-test dao.postgraphics.gate4-fixture yang.postgraphics.wgpu.portal-test yang.postgraphics.wgpu.scene-world-test'
Compiling to Dart... @04:27:09
  dao.postgraphics.gate4-fixture
  dao.postgraphics.gate4-portal-shaders-test
  yang.postgraphics.wgpu.portal-test
  yang.postgraphics.wgpu.scene-world-test
Compilation succeeded - All clear! 👌 @04:27:19
```

### 7. Live Chrome WebGPU Readback Test
Ran with `BypassSandbox: true` because Chrome's macOS GPU process cannot initialize inside the Seatbelt sandbox:
```
$ POSTGRAPHICS_GATE4_LIVE=1 clojure -M:test -n dao.postgraphics.gate4-portal-shaders-test -v dao.postgraphics.gate4-portal-shaders-test/live-browser-readback
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.postgraphics.gate4-portal-shaders-test
Gate 4 browser {:vendor apple, :architecture metal-3}

Ran 1 tests containing 95 assertions.
0 failures, 0 errors.
```

---

## Remaining / Unrun Items

- Full `bb test:cljd` Dart VM test execution (as opposed to `clj -M:clojuredart:cljd compile`, which succeeded cleanly for all 4 Slice 0D namespaces) was not executed in this fix round. All 46 Slice 0D tests / 776 assertions were executed and passed on both JVM and CLJS/Node, plus live Chrome Apple Metal-3 WebGPU.
- Full multi-subsystem `bb test:sub yang.postgraphics dao.postgraphics` across all 3 lanes remains for the orchestrator's tri-host gate run if required.
