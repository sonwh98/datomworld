Created-GMT: 2026-12-30 12:53:20 GMT
Created-Local: 2026-12-30 19:53:20 +07
Coding-Agent: codex
Session-ID: 01a2c703-b9a5-7610-b218-79dfe69e01ed
# Task: engineer-star3-4-surface-contributors
Role: Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798635200000 | Status: active | Rationale: Implement star3-4 downstream pixel/shader contributor contract (:gui/surface semantic slot -> yang.postgraphics.surface UAST shader & sealed [field-id tick] pixel buffer + yang.html fallback parity)

# Implementation Brief: `star3-4` — Downstream Pixel / Shader Contributor Contract

You are implementing **`star3-4`** from `docs/design/dao.star.v3.md` (§2.2, §2.4, §3, §5 `star3-4`) in this worktree (`/Users/sto/workspace/datomworld-star3-4`, branch `feat/star3-4-surface-contributors`, based on `master@3940cdbea` which already includes `wgsl-1`/`wgsl-2`/`wgsl-3`).

## Authoritative Specs & Existing Code to Read First
1. `docs/design/dao.star.v3.md` (§2.2, §2.4, §3 Negative Contract, §5 `star3-4`)
2. `docs/design/dao.postgraphics.v11.md` (§2.1.1 / §2.1.2 UAST & separate semantic/lowering manifests, §5.0 contributor contract, §9 SDR parity tier)
3. `docs/design/yang.html.md` (§3 `:gui/surface` declarative fallback / dual-attach slot)
4. `src/cljc/dao/postgraphics/uast.cljc` (`admit`, `evaluate` CPU oracle)
5. `src/cljc/yang/postgraphics/wgpu/uast.cljc` (`lower-wgsl`, `compile-wgsl`, `uniform-layout`, `pack-uniforms`)
6. `src/cljc/yang/gui.cljc` (how `:gui/foreign-surface` and `:meta/region` / `:vector/shape` / `:image/rect` are compiled; where `:gui/surface` semantic slot should be admitted and forbidden keys rejected)
7. `src/cljc/yang/html.cljc` (lines ~3663–4260 — existing declarative `:gui/surface` lowering; DO NOT break it)
8. `src/cljc/yang/postgraphics/software.cljc` & `src/cljc/dao/postgraphics/raster.cljc`
9. `src/cljc/dao/nao/wgpu/command.cljc` (`valid?`, `normalize`)

## Authorized File Scope (Strictly Disjoint from Sibling `wgsl-4` / `wgsl-5` Branches!)
- **Create:**
  - `src/cljc/yang/postgraphics/surface.cljc` — Pure, portable `.cljc` downstream contributor contract for `:gui/surface` slots (separate semantic & lowering manifests, UAST shader contributor → `yang.postgraphics.wgpu.uast/compile-wgsl` + `dao.nao.wgpu` commands + independent `dao.postgraphics.uast/evaluate` CPU/software oracle SDR parity verification, sealed `[field-id tick]` single-owner pixel buffer assembly, and exact `:local-position` → texel hit mapping).
  - `test/yang/postgraphics/surface_test.cljc` — Comprehensive `.cljc` test suite covering every requirement of `star3-4` Gate (1), (2), and (3), including negative-contract audit, GPU/software parity, sealed pixel buffer hit mapping, and `yang.html` dual-attach/fallback parity.
- **Modify (minimal, surgical):**
  - `src/cljc/yang/gui.cljc` — Add `:gui/surface` semantic slot handling (distinct from `:gui/foreign-surface` / `:view/surface`, NO foreign attachment generations) and strict negative-contract rejection of forbidden pixel/shader/WGSL/HTML/CSS keys on `:gui/surface`.
  - `test/yang/gui_test.cljc` or `test/dao/gui/interaction_test.cljc` (ONLY if needed for `:gui/surface` unit coverage; otherwise keep all new tests in `test/yang/postgraphics/surface_test.cljc`).
- **DO NOT MODIFY** `src/cljc/yang/postgraphics/software.cljc`, `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`, or `src/cljc/yang/html.cljc` (sibling branches `wgsl-4`/`wgsl-5` own `software.cljc` and `draw2d.cljc`; `yang.html.cljc` already supports `:gui/surface` cleanly).

## Architectural & Acceptance Requirements

### 1. Gate (1) — Negative Contract & `:gui/surface` Semantic Slot (`yang.gui`)
- `:gui/surface` is a **semantic contributor slot** (e.g., `[:gui/surface {:node-id :heatmap :surface/kind :app/heatmap :width 200 :height 100 :surface/data {...}}]`).
- It is strictly **distinct** from `:gui/foreign-surface` / `:view/surface`: it MUST NOT emit `:op/kind :view/surface` or foreign attachment generation metadata (`:foreign/id`, `:attachment/generation`).
- Instead, `yang.gui` lowers `:gui/surface` into a clean Layer 1 semantic slot / region representation (e.g. `:meta/region` + logical bounding box, carrying semantic slot metadata `:surface/kind`, `:node-id`, logical `width`/`height` — zero pixel/shader/WGSL fields).
- **Negative-contract audit:** Reject with a deterministic typed diagnostic/refusal (never silently pass through) if ANY forbidden realization key appears on `:gui/surface`:
  - `:pixels`, `:rgba`, `:pixel-buffer`, `:encoding`, `:filter`, `:dirty-rects`, `:wgsl`, `:wgsl-source`, `:shader`, `:shader-source`, `:resource/id`, `:gpu/resource`, `:html`, `:css`, `:css-selector`, `:dom/node`, or any host closure / function value.
- Must work identically across CLJ, CLJS, CLJD, and Jolt (`:cljd` before `:jolt`/`:cljs`/`:clj` in all reader conditionals; zero `array-map`; zero `atom`/`volatile!`).

### 2. Gate (2) — Admitted Yin UAST Pixel Contributor (GPU + Independent Software Oracle Parity)
- Implement manifest verification in `yang.postgraphics.surface`:
  - **Separate verified semantic manifest** (slot kind, observable visual meaning, domain input schema, declared output color space, semantic revision) AND **lowering manifest** (target role `:wgpu` vs `:software`, supported coverage, pinned semantic-manifest hash/id, lowering revision).
  - Refuse with typed diagnostics on missing/mismatched manifest role, semantic/lowering manifest mismatch, unverified or non-monotonic sealed revision, or uncovered/refused UAST graph.
- **UAST shader contributor:**
  - Accepts an admitted `dao.postgraphics.uast` fragment/pixel definition (re-validated via `dao.postgraphics.uast/admit` — never trust pre-admitted flags!).
  - **GPU path (`lower-uast-wgpu`):** Lowers through `yang.postgraphics.wgpu.uast/compile-wgsl` (producing real WGSL via `yang.wgsl/emit`, `:content-hash`, `:specialization-key`, `:layout`, `:bindings`) and emits a normalized, valid `dao.nao.wgpu` command batch (`dao.nao.wgpu.command/valid?` = true for every command) with authoritative sealed revision metadata.
  - **Independent software oracle path (`evaluate-uast-software`):** Independently evaluates the same admitted UAST definition across a sample pixel grid using `dao.postgraphics.uast/evaluate` (producing SDR `[r g b a]` pixels) with its own `:software` lowering manifest and sealed revision.
  - **SDR Parity Check (`verify-sdr-parity`):** Compares GPU-expected / reference outputs vs independent software oracle pixels against `dao.postgraphics.v11.md` §9 SDR parity tier (explicit per-channel / quantized 8-bit tolerance, finite-only, alpha agreement, deterministic report `{:status :ok|:refused :tier ... :max-channel-delta ...}`).

### 3. Gate (3) — Sealed `[field-id tick]` Pixel Buffer Contributor & Exact Texel Hit Mapping + `yang.html` Fallback
- **Single-owner sealed pixel buffer (`create-pixel-buffer`, `seal-pixel-buffer-tick`, `assemble-pixel-buffer-frame`):**
  - Identified by `[field-id tick]` with explicit single-owner token (`:owner-id`), monotonic strictly-increasing `:tick` (stale/duplicate tick or wrong owner refused with typed diagnostic), declared `:pixel-size [pw ph]`, `:encoding` (e.g. `:rgba8unorm` / `:rgba8unorm-srgb`), and validated byte-length (`= (* 4 pw ph) (count pixels)`).
  - Supports dirty-rect updates strictly at the downstream contributor layer (validated bounds within `[0, pw) x [0, ph)`, never leaked into `dao.gui`), producing a new immutable sealed revision.
  - Produces valid `dao.nao.wgpu` upload/draw command batches (`command/valid?`) for GPU and independent pixel reads for software.
- **Exact `:local-position` → texel hit mapping (`local-position->texel`):**
  - Pure function taking `{:local-position [lx ly] :logical-size [lw lh] :pixel-size [pw ph] :origin (:top-left | :bottom-left) :dpi-scale d :fit (:fill | :contain | :cover | :crop) :crop-rect [cx cy cw ch] :sampling (:nearest | :linear) :transform m :presented-revision rev :expected-revision exp-rev}`:
    - Verifies finite inputs, positive dimensions, positive finite `dpi-scale`, non-degenerate transform (explicitly refuses singular/degenerate transforms with typed diagnostic), and revision match (refuses stale/mismatched presented geometry revision!).
    - Computes exact fit/letterbox/crop viewport rect and enforces **half-open boundary inclusion** `[x0, x1) x [y0, y1)` (returning `:out-of-bounds` cleanly outside the mapped image rect, including on the far right/bottom boundary).
    - Handles `:top-left` vs `:bottom-left` origin flip accurately.
    - For `:nearest`: returns exact integer texel `[tx ty]` clamped to `[0, pw-1] x [0, ph-1]` plus normalized `[u v]`.
    - For `:linear`: returns continuous texel coordinates `[fx fy]`, 4-tap bilinear neighborhood `[[x0 y0 w00] [x1 y0 w10] [x0 y1 w01] [x1 y1 w11]]` with weights summing to `1.0` within `1e-6`, plus sampled RGBA when a sealed buffer is supplied.
- **`yang.html` fallback / dual-attach parity:**
  - In `test/yang/postgraphics/surface_test.cljc`, feed the **exact same `:gui/surface` semantic tree** into BOTH `yang.gui/compile` → `yang.postgraphics.surface` AND `yang.html/compile` (with a declarative HTML contributor / dual-attach slot), asserting:
    - Zero `:yang.html/unsupported-gpu-node` diagnostics,
    - Clean declarative fallback / `data-dao-slot` rendering in `yang.html`,
    - Zero leakage of pixel/WGSL fields into `dao.gui`.

## Verification (FOREGROUND only, no backgrounding)
1. Run JVM tests:
   - `clojure -M:test -n yang.postgraphics.surface-test`
   - `clojure -M:test -n yang.html-test`
   - `clojure -M:test -n dao.gui.interaction-test`
   - `clojure -M:test -n dao.gui.layout-integration-test`
2. Run Jolt tests on the new suite:
   - `sh -c '. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yang.postgraphics.surface-test'`
3. Run targeted CLJS/Node compilation & test (NOT the full 90-minute build!):
   - `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "yang\\.postgraphics\\.surface-test"}'`
   - `node target/node-tests.js --test=yang.postgraphics.surface-test`
4. Run `git diff --check` and `git status --short`.
5. Report exact file list, design summary, and every test command + count to stdout.
