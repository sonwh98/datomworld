Created-GMT: 2026-12-30 13:16:30 GMT
Created-Local: 2026-12-30 20:16:30 +07
Coding-Agent: qwen
Session-ID: 275a80d0-7ffc-42c4-8fbc-f20a3e84ce6a
# Task: reviewer-star3-4-surface-contributors
Role: Code Reviewer
Implementers:
- Model: qwen4-max | Assigned: 1798636590000 | Status: active | Rationale: Cross-family read-only review of Codex (gpt-6.2-sol) star3-4 implementation

# Review Prompt: `star3-4` — Downstream Pixel / Shader Contributor Contract

You are performing a read-only cross-family code review of **`star3-4`** in `/Users/sto/workspace/datomworld-star3-4` (branch `feat/star3-4-surface-contributors`, authored by `codex` / `gpt-6.2-sol`, thread `01a2c703-b9a5-7610-b218-79dfe69e01ed`).

## Scope & Files to Read
1. `docs/design/dao.star.v3.md` (§2.2, §2.4, §3 Negative Contract, §5 `star3-4`)
2. `collab/dao-star/1798635200000-engineer-star3-4-surface-contributors.prompt.md`
3. `src/cljc/yang/gui.cljc` (review the `:gui/surface` addition and negative-contract checks)
4. `src/cljc/yang/postgraphics/surface.cljc`
5. `test/yang/postgraphics/surface_test.cljc`
6. Cross-check upstream contracts as needed in `src/cljc/dao/postgraphics/uast.cljc`, `src/cljc/yang/postgraphics/wgpu/uast.cljc`, `src/cljc/dao/nao/wgpu/command.cljc`, and `src/cljc/yang/html.cljc`.

## Review Checklist
1. **Purity, Portability & Scope:**
   - Pure functional `.cljc` (zero `array-map`, zero `atom`/`volatile!`/hidden global state; `:cljd` before `:jolt`/`:cljs`/`:clj` in every reader conditional).
   - Strictly disjoint from sibling `wgsl-4`/`wgsl-5` files (`software.cljc`, `draw2d.cljc`, `html.cljc` untouched).
2. **Gate (1) — Negative Contract & `:gui/surface` Semantic Slot (`yang.gui`):**
   - `:gui/surface` lowers to a clean Layer 1 semantic slot / `:meta/region` with logical bounds — strictly distinct from `:gui/foreign-surface` / `:view/surface` (zero foreign attachment generations).
   - Forbidden realization keys (`:pixels`, `:rgba`, `:pixel-buffer`, `:encoding`, `:filter`, `:dirty-rects`, `:wgsl`, `:shader`, `:resource/id`, `:html`, `:css`, host closures/functions, etc.) are deterministically refused with typed diagnostics rather than silently passed through.
3. **Gate (2) — Admitted UAST Pixel Contributor (GPU + Independent Software Oracle Parity):**
   - Separate verified semantic manifest and lowering manifest (`:wgpu` vs `:software`), with explicit manifest/role/revision mismatch refusal.
   - Re-admits UAST via `dao.postgraphics.uast/admit` (never trusts pre-admitted flags).
   - GPU path lowers via `yang.postgraphics.wgpu.uast/compile-wgsl` and emits normalized, valid `dao.nao.wgpu` commands (`command/valid?`).
   - Independent software oracle evaluates via `dao.postgraphics.uast/evaluate`; `verify-sdr-parity` checks finite-only SDR parity tolerance rigorously (no tautologies or mocked self-comparisons).
4. **Gate (3) — Sealed `[field-id tick]` Pixel Buffer & Exact `:local-position` → Texel Hit Mapping + `yang.html` Parity:**
   - Single-owner custody (`:owner-id`), strictly monotonic `:tick`, validated byte-length and dirty-rect bounds, immutable snapshots.
   - `local-position->texel` accurately handles logical/pixel sizes, `:top-left` vs `:bottom-left` origin, `dpi-scale`, `:fill`/`:contain`/`:cover`/`:crop`, half-open `[x0, x1) x [y0, y1)` boundary inclusion, `:nearest` & `:linear` (4-tap weights summing to 1.0), degenerate/singular transform refusal, and presented revision mismatch refusal.
   - Same `:gui/surface` semantic tree compiles cleanly through BOTH `yang.gui` → `yang.postgraphics.surface` AND `yang.html` with zero `:yang.html/unsupported-gpu-node` diagnostics.

## Output
Emit a structured review with severity-tagged findings (BLOCKER / MAJOR / MINOR / NIT) and an explicit final verdict (`CONFIRM: CLEAN` or `REQUEST_CHANGES`) directly to stdout without waiting for human input.
