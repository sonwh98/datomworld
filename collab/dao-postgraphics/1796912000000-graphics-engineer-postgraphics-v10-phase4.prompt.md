# Graphics Engineer Assignment — `dao.postgraphics` v10 Phase 4

Role: Graphics Engineer (see `docs/agents/roles/graphics-engineer.md`, if present, and `docs/design/dao.postgraphics.v10.md`).
Worktree: `/Users/sto/workspace/wt-postgraphics-v10-p4` (`feat/postgraphics-v10-phase4`, branched from `feat/postgraphics-v10-phase3` @ `f244bfb0`).
Master rule: Keep `/Users/sto/workspace/datomworld` (`master`) clean and untouched. Make all edits inside `/Users/sto/workspace/wt-postgraphics-v10-p4`. Do NOT commit — the Orchestrator commits after verification & Architect review.

## Authoritative Specification
Implement **all** Phase 4 deliverables and verification requirements from `docs/design/dao.postgraphics.v10.md` (**§5 Phase 4: Pluggable Unicode MSDF Typography, Halos & Transformed Text**, **§5.1**, **§5.2**, and **§7 Phase 4**). Also address relevant Phase 3 non-blocking MINORs where they naturally intersect Phase 4 (explicitly: update `docs/design/dao.postgraphics.v10.md` §5.2 `Parameters` / layout notes only if needed—do not weaken spec; keep bounded budgets & honest capability gates).

## Detailed Scope

### 1. Unified Atlas Snapshot Schema & Validation (`dao.postgraphics.font`, `dao.postgraphics.validation`, `dao.postgraphics.lowering`)
- Support an immutable unified **atlas snapshot** map anywhere `:font/atlas` is accepted (defaulting to the embedded 256×256 96-glyph reference `:alpha` atlas when `:font/atlas` is omitted):
  - `:atlas/id` (keyword/string/id; required non-nil)
  - `:atlas/generation` (positive integer, e.g. `1`)
  - `:atlas/kind` (`:alpha` or `:msdf`)
  - `:atlas/px-range` (finite number `> 0` for `:msdf`; default/ignored or `>= 0` for `:alpha`)
  - `:atlas/em-size` (finite number `> 0`, e.g. `20.0`)
  - `:atlas/pad-px` (finite number `>= 0`, e.g. `2.0`)
  - `:atlas/texture` (either a live GPU atlas handle `[:atlas id generation]`, a static image resource map `{:width w :height h :rgba ...}`, or the embedded reference atlas descriptor)
  - `:atlas/fallback` (optional fallback glyph descriptor map or codepoint)
  - `:atlas/glyphs` (map of Unicode codepoint integers or single-char keys -> glyph metric descriptor map)
    - Establish a clean, documented canonical glyph descriptor shape supporting both ASCII and non-ASCII Unicode codepoints, e.g.:
      - UV/texel coordinates & bounds (`:u0 :v0 :u1 :v1` or `:x :y :w :h` / padded bounds, normalized unambiguously)
      - Quad metrics in em/atlas units (`:advance`, `:bearing-x`/`:bearing-y` or `:left :top :width :height` / `:qw :qh`, with padded cell UV bounds `:cell-u0 :cell-v0 :cell-u1 :cell-v1` or derived cleanly from `:pad-px` & atlas dimensions so clamping never bleeds into neighboring atlas glyphs).
      - Document the exact fields in `dao.postgraphics.font` docstrings and build a constructor/normalizer for the embedded default monospace `:alpha` snapshot so embedded `:alpha` and custom `:msdf`/`:alpha` snapshots flow through the **exact same code path** (`validation` → `font/measure-text` → `lowering` → tessellation/rendering). (Complex OpenType shaping and BiDi are explicitly deferred.)
- Update `dao.postgraphics.font/measure-text` (keep `measure-text-advance` compatible as well, accepting optional 4th `atlas` arg) so callers can pass the atlas snapshot when measuring text.
- Validate `:draw/text` optional keys in `lowering.cljc`:
  - `:font/atlas` — validate snapshot schema (`:atlas/id`, `:atlas/generation`, `:atlas/kind` in `#{:alpha :msdf}`, `:atlas/em-size > 0`, `:atlas/pad-px >= 0`, `:atlas/px-range > 0` when `:msdf`, `:atlas/texture` valid `[:atlas id gen]` or image source map, `:atlas/glyphs` map).
  - `:halo-color` — valid RGBA color when present (default e.g. `[0.0 0.0 0.0 0.0]` or `[0 0 0 1]` when `:halo-width > 0`? Wait: reject missing/invalid color format when specified, default `[0.0 0.0 0.0 0.0]` if omitted unless `:halo-width > 0` — let's check: if `:halo-width > 0` and `:halo-color` is omitted vs provided, follow explicit validation or clean default, and **always reject `:halo-width < 0` or non-finite**, AND **reject `:halo-width > 0` whenever resolved `:atlas/kind` is `:alpha`** — including the embedded `:alpha` atlas!).
  - `:halo-width` — finite number `>= 0.0`.
  - `:rotation` — finite number (radians, default `0.0`).
  - `:glyphs-transform?` — boolean (default `false`).
  - `:path` — vector of `>= 2` `vec2` points when present; skips consecutive zero-length segments; if total arc length `== 0`, falls back to horizontal layout at the start point / `:position`; clips/omits glyphs whose baseline/anchor falls outside `[0, total-len]`.
  - `:path-align` — `#{:start :center :end}` (default `:start` or `:align`), `:path-offset` — finite number (default `0.0`).
- In `lowering.cljc` for `:draw/text`:
  - Lower `:glyphs-transformed? (boolean (get op :glyphs-transform? false))`, `:model-m (first (:model-stack state))`, `:op` (carrying normalized `:font/atlas`, `:halo-color`, `:halo-width`, `:rotation`, `:glyphs-transform?`, `:path`, `:path-align`, `:path-offset`, and resolved `:resource` if `:atlas/texture` is `[:atlas id gen]` or static texture), plus screen-anchor vs transformed `:position`/`:baseline-x`/`:baseline-y`!
  - Carefully check screen-anchor (`:glyphs-transform? false`) vs `:glyphs-transform? true`:
    - When `:glyphs-transform? false`: anchor (`:position` or `:path` control points) is transformed by `model-stack` top into screen space (y-up viewport coordinates, as before in Phase 3), leaving glyph quads in local screen space around that anchor; `eff-model-m` for glyph `g` scaling is identity, while `glyph-m` includes `:rotation` or path-tangent angle!
    - When `:glyphs-transform? true`: keep `:position`/`:path` in local coordinates (do NOT bake `model-m` into `:baseline-x`/`:baseline-y` twice!), emit vertices in local coordinates, preserve `:model-m` on the lowered draw so GPU transforms via `MVP = proj * model-m`, AND compute per-glyph `M_g = (m/mat4-mul eff-model-m glyph-m)` in `font.cljc`!

### 2. Per-Glyph Composed Affine MSDF Halo Math, Empty Glyphs & Cache Key (`dao.postgraphics.font`, `dao.postgraphics.wgpu-renderer`)
Implement **verbatim** the §5.2 math in `dao.postgraphics.font`:
- **Empty glyphs:** Skip any glyph with `qw <= 0`, `qh <= 0`, `du <= 0`, or `dv <= 0` before division (advance cursor cleanly, emit 0 vertices).
- **Composed affine edge scales:** For each glyph `g`:
  - `eff-model-m` is `model-m` when `:glyphs-transform? true`, else `(m/identity-mat4)`.
  - `glyph-m` encodes glyph `g`'s placement rotation (label `:rotation` or `:path` tangent angle at glyph `g`'s anchor).
  - `M_g = (m/mat4-mul eff-model-m glyph-m)`, 2×2 linear part `A_g = [[a00 a01] [a10 a11]]` (skip glyph if `|det(A_g)| <= 1e-12`).
  - Perpendicular screen-pixel edge scales:
    `sx_g = |det(A_g)| / hypot(a01, a11)`, `sy_g = |det(A_g)| / hypot(a00, a10)`
  - Texels per local unit:
    `tx_per_local = (du * atlas_w) / qw`, `ty_per_local = (dv * atlas_h) / qh`
  - `max_halo_texels = min(px_range * 0.5, pad_px)`
  - Floored quantized halo width (to `0.01 px`, using floor — never round up past padding):
    `max_halo_px_g = max_halo_texels * min(sx_g / tx_per_local, sy_g / ty_per_local)`
    `q_g = floor(min(halo_w_px, max_halo_px_g) * 100.0) / 100.0` (0.0 for `:alpha` or zero halo)
  - Axis texel expansions from `q_g`:
    `halo_tx_g = clamp(q_g / max(sx_g / tx_per_local, 1e-6), 0, max_halo_texels)`
    `halo_ty_g = clamp(q_g / max(sy_g / ty_per_local, 1e-6), 0, max_halo_texels)`
  - Expand glyph `g`'s local quad by `(halo_tx_g / tx_per_local, halo_ty_g / ty_per_local)` and normalized UVs by `(halo_tx_g / atlas_w, halo_ty_g / atlas_h)`, clamped strictly to glyph `g`'s padded atlas cell.
- **Per-glyph shader `effective_halo_px` runs:**
  - Partition emitted glyphs into contiguous runs (preserving glyph order!) by equal `q_g`, issuing one draw per run with `Parameters.effects.w = q_g` so geometry padding and fragment SDF halo width match identically per glyph even on curved `:path` labels under nonuniform scale (uniform/unclamped labels stay a single draw with 1 run!).
- **Geometry cache key (in `wgpu_renderer.cljc`):**
  Unconditionally include ALL baked placement, color, and per-glyph halo-expansion inputs in both screen-anchor and `:glyphs-transform? true` modes:
  `[atlas-id atlas-generation text font-size align color baseline-x baseline-y rotation path path-align path-offset glyphs-transform? per-glyph-halo-expansions]`,
  where `per-glyph-halo-expansions` is the ordered vector of `[halo-tx-g halo-ty-g quantized-effective-halo-px-g]` across emitted glyphs.

### 3. `fs_glyph` Shader & Renderer Pipeline (`native/jolt-wgpu/src/ui.wgsl`, `src/cljs/dao/postgraphics/web/wgsl.cljs`, `pipeline.cljs`, `web/gpu/draw.cljs`, `web/gpu/resources.cljs`, `wgpu_renderer.cljc`)
- **`native/jolt-wgpu/src/ui.wgsl` (`fs_glyph`):**
  - `mode = p.effects.x`:
    - `mode < 0.5` (`:alpha`): read coverage strictly from `texel.a` (never RGB median); ignore `halo_w`; `return output_color(vec4(f.color.rgb, f.color.a * texel.a * clip));`.
    - `0.5 <= mode < 1.5` (`:msdf`):
      `sd = (median(texel.r, texel.g, texel.b) - 0.5) * pixel_range`,
      `fill_a = clamp(sd + 0.5, 0.0, 1.0)`;
      if `effective_halo_px > 0.0 && p.stroke.a > 0.0` (where `effective_halo_px = p.effects.w`), compute `halo_a = clamp(sd + effective_halo_px + 0.5, 0.0, 1.0)` and premultiplied fill-over-halo composite (unpremultiplied before `output_color(...)` so both `UI_PREMULTIPLY=false` straight blend and `UI_PREMULTIPLY=true` premultiplied blend are exact!);
      when `halo_w == 0.0` (or `p.stroke.a == 0.0`), take the pre-Phase-4 path bit-identically (`vec4(f.color.rgb, f.color.a * fill_a * clip)`).
    - Keep `p.effects.x == 2.0` path intact if already present.
- **`wgpu_renderer.cljc` (`layout-2` vs `layout-1`):**
  - Under `:layout-2`, route `:draw/text` through builtin glyph pipeline `kind 12` (`fs_glyph`)! Pack the 192-byte `Parameters` uniform buffer cleanly (`transform` = MVP, `stroke` = `:halo-color`, `effects` = `[mode px_range 0.0 q_g]` with `mode` = `0.0` for `:alpha` / `1.0` for `:msdf`), bind the resolved atlas view (embedded `:alpha` atlas, static `:atlas/texture` map, or GPU `[:atlas id gen]` via `frame-atlas-keys`/`lowered-atlas-keys`/`ready-atlas`/`texture-view-for`) + linear clamped sampler, and emit one `{:op :uniforms ...}` + `{:op :draw :vertex-count ... :first-vertex ... :instance-count 1}` per contiguous `q_g` run from the shared vertex buffer!
  - Under `:legacy-mock` / `:native-layout-1`: keep `:alpha` non-halo text on pipeline `kind 1` (`IMAGE_2D`) while `frame-supported?` continues rejecting `:msdf` / `:halo-width > 0` atomically with `:wgpu/unsupported` (`:capability :msdf-glyph`). Also add `:text` atlas key scanning in `frame-atlas-keys` / `lowered-atlas-keys` / admission so `[:atlas id gen]` and custom CPU atlas snapshots participate in residency and reader-barrier synchronization identically to `:image/source`.
- **Browser WebGPU (`src/cljs/dao/postgraphics/web/wgsl.cljs`, `pipeline.cljs`, `web/gpu/draw.cljs`, `web/gpu/resources.cljs`):**
  - Add canonical browser `glyph-2d` WGSL (matching `ui.wgsl` `fs_glyph` `:alpha` + `:msdf` fill-over-halo math using `Parameters` uniform block at `@group(0) @binding(0)` and atlas texture/sampler at `@group(1)`).
  - Route `:text` in `web/pipeline.cljs` and `web/gpu/draw.cljs` to `:glyph-2d` with per-run `Parameters` uniforms (`effects.w = q_g`) and resolved `:font/atlas` texture upload/binding.
- **Canvas2D (`web/canvas.cljs`) & Flutter (`flutter.cljd`):**
  - Keep `:msdf-glyph false` in `web.cljs` (software) and `flutter.cljd`; refuse `:msdf` / `:halo-width > 0` atomically before rendering with `:wgpu/unsupported` / capability exception.
  - Handle non-halo `:alpha` text with `:rotation`, `:glyphs-transform?`, and `:path` cleanly (or explicit refusal if an unsupported text mode would silently misrender).

### 4. Verification Matrix (§7 Phase 4 + Native Metal Readbacks)
Add comprehensive unit, integration, and offscreen Metal readback tests covering EVERY item in §7 Phase 4:
1. `test/dao/postgraphics/font_test.cljc` (and `lowering_test.cljc` / `wgpu_renderer_test.cljc` as appropriate):
   - Two identical labels with distinct anchors and colors (both screen-anchor AND `:glyphs-transform? true`) produce distinct geometry cache keys and vertex data.
   - Same halo label at two scales produces distinct `[halo-tx halo-ty q_g]` and `Parameters.effects.w`.
   - Sheared/skewed MSDF glyph tests perpendicular scale math (`sx_g`, `sy_g`).
   - Zero-area glyph (`qw=0` / `qh=0` / `du=0` / `dv=0`) advances cursor with 0 vertices (no divide-by-zero).
   - Curved multi-glyph `:path` label under nonuniform scale where one rotated glyph reaches its `pad_px` limit while another does not (asserting contiguous run partitioning and multiple `q_g` draws vs single draw for uniform/unclamped).
   - Fixture immediately below a `0.01 px` quantization boundary (e.g., `0.006 px -> 0.00 px`, verifying quad expansion and `Parameters.effects.w` match `q_g` identically without exceeding padding).
   - Unified atlas snapshot parity across `validation` → `font/measure-text` → `lowering` → `wgpu_renderer`.
   - Non-ASCII Unicode MSDF, rotated labels, and curved `:path` labels (including zero-length segment skip, total-length 0 horizontal fallback, and outside `[0, total-len]` clipping).
   - Embedded `:alpha` atlas rejecting `:halo-width > 0` cleanly at validation.
2. `native/jolt-wgpu/probes/headless_readback.rs`:
   - Add `layout_two_phase4_readback` testing `kind 12` (`fs_glyph`) on real Metal GPU readback:
     - Embedded `:alpha` (`mode = 0.0`): opaque glyph texel renders fill color, transparent interior `[255 255 255 0]` stays transparent (`alpha == 0`, preserving interior even though RGB=255!).
     - MSDF (`mode = 1.0`, `halo_w = 0.0`): bit-exact / within tolerance sharp glyph interior vs exterior.
     - MSDF with halo (`mode = 1.0`, `effective_halo_px = q_g > 0`, `p.stroke = halo_color`): verify halo ring pixels render halo color over transparent background while glyph core renders fill color cleanly without dark fringes (recording `[backend format sample-count adapter]`, tolerance `<= 2/255`).

## Style & Cross-Host Portability Constraints
- Tri-host `.cljc` strictly portable across Clojure JVM, ClojureScript, and ClojureDart:
  - `:cljd` FIRST in every `#?` reader conditional (`#?(:cljd ... :clj ... :cljs ...)`).
  - Never use `(case x #{...} ...)`; use `contains?` / `cond` / scalar literals.
  - Heterogeneous `sort-by` must use `trace/edn-compare`.
  - Keep existing comments/docstrings unless code changes require updating them.
- Run and report exact post-edit verification inside `/Users/sto/workspace/wt-postgraphics-v10-p4`:
  - `git diff --check`
  - Scoped `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/cljd/dao/postgraphics src/jolt/dao/postgraphics test/dao/postgraphics` (exit 0)
  - `clj -M:kondo --lint src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/cljd/dao/postgraphics test/dao/postgraphics` (0 errors)
  - Clojure JVM `dao.postgraphics.*`
  - `bb deps:npm && bb test:changed:cljs` (and `test:sub:cljs dao.postgraphics` if needed)
  - `tools/jolt-wgpu-build.sh probe --layout-2` (Metal tests + ABI/exports)
  - Jolt `dao.postgraphics.*` + `wgpu_dispatch_check.jolt`
