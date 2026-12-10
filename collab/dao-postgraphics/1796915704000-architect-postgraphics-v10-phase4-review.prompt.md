Created-GMT: 2026-12-10 15:15:04 GMT
Created-Local: 2026-12-10 22:15:04 +07
Coding-Agent: glm
Session-ID: e35f7d37-10e9-4450-a09a-e4911b17eecb
# Task: Lead System Architect Review — `dao.postgraphics` v10 Phase 4 Implementation (Round 1)
Role: Lead System Architect
Implementers:
- Model: gpt-6.2-sol (fixes, this round if needed) / original Phase 4 edits by agy pro (`c0b06f42-77db-4e82-8b7e-f11fd7dfe0f3`) | Uncommitted Phase 4 changes in `/Users/sto/workspace/wt-postgraphics-v10-p4` on top of `f244bfb0`

## Context (continuing your Phase 2/3 reviews)
Phase 3 landed as `f244bfb0` (`APPROVED WITH CONDITIONS`, C1 cleared on jupiter). Phase 4 was implemented by the `V10 Phase 4 Engineer` (`agy` `pro`) across 21 files; the engineer's seat exhausted quota immediately after finishing, so these edits have been verified mechanically by the orchestrator but not yet independently reviewed. You are the independent cross-family Lead System Architect.

## Constraints
- **Read-only review (`--permission-mode plan`).** Do NOT modify any files or run git write commands.
- Working directory: `/Users/sto/workspace/wt-postgraphics-v10-p4` (branch `feat/postgraphics-v10-phase4`, base commit `f244bfb0`, uncommitted Phase 4 diff).
- Inspect `git status --short` and `git diff f244bfb0` across all 21 modified files:
  - `native/jolt-wgpu/src/ui.wgsl`
  - `native/jolt-wgpu/probes/headless_readback.rs`
  - `src/cljc/dao/postgraphics/font.cljc` (new/large: pluggable Unicode MSDF typography)
  - `src/cljc/dao/postgraphics/lowering.cljc`
  - `src/cljc/dao/postgraphics/math.cljc`
  - `src/cljc/dao/postgraphics/mock_wgpu.cljc`
  - `src/cljc/dao/postgraphics/validation.cljc`
  - `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
  - `src/cljd/dao/postgraphics/flutter.cljd`
  - `src/cljs/dao/postgraphics/web/canvas.cljs`
  - `src/cljs/dao/postgraphics/web/gpu/draw.cljs`
  - `src/cljs/dao/postgraphics/web/gpu/resources.cljs`
  - `src/cljs/dao/postgraphics/web/pipeline.cljs`
  - `src/cljs/dao/postgraphics/web/wgsl.cljs`
  - `test/dao/postgraphics/flutter_test.cljd`
  - `test/dao/postgraphics/font_test.cljc`
  - `test/dao/postgraphics/lowering_test.cljc`
  - `test/dao/postgraphics/web/canvas_test.cljs`
  - `test/dao/postgraphics/web/gpu_test.cljs`
  - `test/dao/postgraphics/web_test.cljs`
  - `test/dao/postgraphics/wgpu_renderer_test.cljc`
  (Ignore `?? .jolt/cpcache/k1392141558.edn` — untracked cache, never staged.)

## Authoritative Specification
Read `docs/design/dao.postgraphics.v10.md` — specifically:
- **§5.1 Unified Atlas Snapshot & Text Caching (`font.cljc`, `lowering.cljc`, `wgpu_renderer.cljc`)** — immutable atlas snapshot keys; `:draw/text` optional keys (`:font/atlas`, `:halo-color`, `:halo-width >= 0.0` requiring `:atlas/kind :msdf` when `> 0`, `:rotation`, `:glyphs-transform?`, `:path >= 2` points with zero-length skipping / zero-total-length horizontal fallback / out-of-range clipping, `:path-align`, `:path-offset`); the exact 17-element geometry cache key including ordered `per-glyph-halo-expansions`.
- **§5.2 Per-Glyph Composed Affine MSDF Halo Math, Empty Glyphs & Separate Alpha Branch (`ui.wgsl`)** — empty-glyph skip (`qw/qh/du/dv <= 0`), composed per-glyph affine `M_g` / 2×2 `A_g` (`|det| <= 1e-12` skip), `sx_g`/`sy_g` perpendicular screen-pixel edge scales, `tx_per_local`/`ty_per_local`, `max_halo_texels = min(px_range*0.5, pad_px)`, floored `q_g = floor(min(halo_w_px, max_halo_px_g) * 100.0)/100.0`, derived `halo_tx_g`/`halo_ty_g` clamps, quad/UV expansion clamped to padded cell, contiguous equal-`q_g` run partitioning with `Parameters.effects.w = q_g`, `fs_glyph` `:alpha` (`texel.a` only, halo ignored) vs `:msdf` (median SDF, premultiplied fill-over-halo, bit-identical at `halo_w == 0`).
- **§7 Verification Matrix (Phase 4)** — exact byte equality on wire formats, `[backend format sample-count adapter]` readback records with `<= 2/255` per-channel tolerance.

## Direct Orchestrator Verification Executed on `wt-postgraphics-v10-p4` (Post-Engineer, Pre-Review)
- `git diff --check`: exit 0
- `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/cljd/dao/postgraphics src/jolt/dao/postgraphics test/dao/postgraphics`: exit 0
- `clj -M:kondo --lint src/cljc src/cljs src/cljd test (postgraphics)`: 0 errors in `.cljc`/`.cljs` (`flutter.cljd` 10 expected pre-existing cljd-macro unresolved-symbol diagnostics + 7 warnings)
- **Clojure JVM** (`bb test:sub:clj dao.postgraphics`): **14 namespaces, 318 tests, 0 failures, 51 s, pass**
- **CLJS** (`bb deps:npm && bb test:sub:cljs dao.postgraphics`): **17 namespaces, 380 tests, 0 failures, 141 s, pass**
- **Rust & Metal** (`bash ./tools/jolt-wgpu-build.sh probe --layout-2`): exit 0 — **67 Cargo tests passed** (15 lib + 15 win32_demo + 16 headless_readback incl. **`layout_two_phase4_metal_readback` 11 cases, tolerance <= 2/255** + 21 w0a_capability_matrix), **22 ABI / 26 total exports** passed.
- **Jolt** (`wgpu_dispatch_check.jolt`): passed ("Jolt dispatcher checks passed").
- **Jolt namespaces** (`jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj` over `binary/path/lowering/terminal/terminal-async-accounting/wgpu-renderer/wgsl`-test): **7 namespaces, 194 tests, 52,113 assertions, 0 failures, 0 errors**.
- **Phase 4 Dart (`cljd`):** NOT yet run (worktree uncommitted). Per owner-authorized Option A it will run on `jupiter` after your sign-off and commit/push. Please verify static tri-host `.cljc` portability by inspection (`no case on sets`, `:cljd` first in reader conditionals, `trace/edn-compare` on heterogeneous `sort-by`).

## Specific Audit Focus Areas
1. **§5.1 Atlas snapshot & validation:** snapshot immutability/key completeness; `:halo-width > 0` requiring `:atlas/kind :msdf` (explicit refusal otherwise); `:path` semantics (zero-length segment skip, zero-total-length horizontal fallback, `[0, total-len]` clipping); exact cache-key tuple equality in both screen-anchor and `:glyphs-transform?` modes including ordered `per-glyph-halo-expansions` — look for any baked input missing from the key (stale-cache correctness).
2. **§5.2 Halo math parity (`ui.wgsl` native vs `web/wgsl.cljs` vs `mock_wgpu.cljc`):** composed affine math matches the spec formulas exactly; empty-glyph skips before division; `q_g` flooring; contiguous-run partitioning correctness (uniform labels single draw); `fs_glyph` alpha/msdf branches and bit-identical `halo_w == 0` behavior.
3. **Cross-host honesty:** `flutter.cljd`, `web/canvas.cljs`, `web/gpu/*` either implement Phase 4 text semantics consistently or refuse explicitly (no silent degradation); mock parity for new validation.
4. **Regression safety:** Phase 2/3 invariants (retirement accounting, eviction buckets, stencil clipping, instancing) not weakened by the 198-line `wgpu_renderer.cljc` and 124-line `validation.cljc` changes; probe/readback `headless_readback.rs` Phase 4 cases actually assert what §7 requires.
5. **§7 Phase 4 matrix completeness:** named tests present for each Phase 4 requirement; note any gaps as findings.
6. **Carried Phase 3 MINORs** (non-blocking, from `collab/dao-postgraphics/1796910300000-architect-postgraphics-v10-phase3-review-r3.glm-5.4.findings.md`): do not re-litigate; only flag if Phase 4 changes make one worse.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`).
2. Findings in exact format: `severity | file:line | invariant/evidence | recommended correction` (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`, or `None`).
3. Brief confirmation summary covering §5.1–§5.2, §7 Phase 4 coverage, tri-host portability, and commit readiness.
