Created-GMT: 2026-12-27 19:22:18 GMT
Created-Local: 2026-12-28 02:22:18 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Phase B Slice 3 (`star3-2a`) — Pure TeX Boxes, Glue & Penalties Layout Kernel in `dao.gui.layout`

Role: Compiler & UI Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-28 02:22:18 +07 | Status: active | Rationale: Implement `star3-2a` pure flat-data TeX boxes/glue/penalties packing kernel (`set-glue`, `hpack`, `vpack`, tuple validation, deterministic diagnostics, Gate G1) in `src/cljc/dao/gui/layout.cljc`.

## Authorities (Read First)

- `docs/design/datom.world.md` & `docs/design/datom.world.abi.md`
- `docs/design/dao.gui.v2.md` (§3.1 — normative TeX tuple grammar, pure function surface, packing algorithm, baseline-first equations, canonical `1e-6` ties-to-even rounding)
- `docs/design/dao.star.v3.md` (§2.4, §5 `star3-2` / `star3-2a`, Gate G1)
- `collab/dao-star/1798397133000-architect-tex-boxes-glue-layout-design.gpt-6.3-astra.findings.md` (§2 & §8 Gate G1)
- Existing source:
  - `src/cljc/dao/gui/layout.cljc`

## Working Directory & Bounded File Ownership

Work strictly inside `/Users/sto/workspace/datomworld-star3-2a` (branch `feat/star3-2a-tex-kernel` off `master@f1e59e15b`).
- **Authorized files to create/edit:**
  - `src/cljc/dao/gui/layout.cljc`
  - `test/dao/gui/layout_tex_test.cljc` (new)
- **Do NOT touch:** `src/cljc/yang/gui.cljc`, `src/cljc/dao/gui/event*`, `src/cljc/yang/postgraphics/wgpu*`, `src/cljc/dao/star/*`, `native/jolt-wgpu/`.
- **Preserve existing public functions** in `src/cljc/dao/gui/layout.cljc` (`layout/box`, `layout/window`, etc.) completely compatible — do NOT overload `layout/box` with the tuple constructor!
- **Do NOT** run `git commit`, `git push`, or `git merge`.

## Requirements (`dao.gui.v2.md` §3.1 & Gate G1)

1. **Canonical Flat-Data Tuples & Validation:**
   - `[:box id width height depth]` (optional 6th element or companion metric map if needed, keeping canonical 5-element vector `[:box id width height depth]` valid; all dimensions finite and `>= 0`).
   - `[:glue natural stretch stretch-order shrink shrink-order]` (finite `>= 0` numbers; independent orders ranked `0 < :fil < :fill < :filll`).
   - `[:penalty width cost flagged?]` (finite `width >= 0`; `cost` is a signed integer OR `:forced` OR `:forbidden` — never host `##Inf`/`##-Inf`; `flagged?` boolean).
   - Malformed tuples (wrong tag, wrong arity, negative/NaN/infinite dimensions, invalid glue order, invalid penalty cost/flag) produce qualified diagnostics (never silent corruption or uncaught host exceptions).
2. **Pure Packing Functions (`set-glue`, `hpack`, `vpack`):**
   - `(set-glue totals target)`:
     - Given accumulated natural extent `N` and 4-order stretch/shrink totals + target `T` (or `nil`/`:unbounded` → natural extent subject to minimum):
     - Computes `Δ = T - N`, selects `:stretch` (`Δ > 0`) or `:shrink` (`Δ < 0`) or `:natural` (`Δ = 0`), picks highest order with positive coefficient sum `S`, computes `r = |Δ| / S`, caps ordinary (`order 0`) finite shrink ratio at `1.0`.
     - Ordinary glue badness: `min(10000, round-to-even(100 * |r|^3))`; higher-order adjustment has badness `0`.
     - Detects overfull (insufficient shrink, preserving exact negative/positive unresolved `:residual`), underfull (unavailable stretch or ordinary stretch exceeding declared tolerance), and returns deterministic `{:direction ... :order ... :ratio ... :badness ... :residual ... :diagnostics [...]}`.
   - `(hpack items target)` & `(vpack items target)` (also accepting optional `opts` map for e.g. `:min-extent` / `:tolerance`):
     - Two linear traversals (`O(n)`), constant-size aggregate state, output proportional to item count.
     - `hpack`: boxes contribute `width` horizontally; baseline-first cross-axis `H = max h_i`, `D = max d_i`, child top-relative y-offset `H - h_i`, external height `H + D`. Unselected penalties contribute `0`.
     - `vpack`: boxes contribute `height + depth` vertically; cross-axis width `max w_i`.
     - Canonical **`1e-6` ties-to-even rounding** (normalize numeric inputs, fixed accumulation order, round cumulative placement boundaries before deriving adjacent extents so no artificial gaps accumulate; validate common safe numeric range across CLJ/CLJS/CLJD/Jolt).
     - Return map: `{:extent ... :natural ... :height ... :depth ... :width ... :glue-set {...} :badness ... :residual ... :placements [...] :diagnostics [...]}`.
3. **Strict Purity & Four-Runtime Portability:**
   - Pure reductions / `loop`/`recur` over persistent values ONLY — **zero** atoms, volatiles, transients, `array-map`, host objects, or dependence on map iteration order.
   - `:cljd` before `:jolt` / `:cljs` / `:clj` in any reader conditionals.
4. **Gate G1 Tests (`test/dao/gui/layout_tex_test.cljc`):**
   - 100-unit natural line with stretch weights `1:3` packed to `140` assigns exactly `+10` and `+30`.
   - Higher-order glue (`:fil`, `:fill`, `:filll`) suppresses lower-order adjustment with badness `0`.
   - Insufficient finite shrink caps ratio at `1.0`, reports overfull diagnostic, and preserves exact `:residual`.
   - Unavailable stretch / excessive ordinary stretch reports underfull diagnostic and exact `:residual`.
   - Baseline-first composition: mixed `[:box :a 50 12 3]` + `[:box :b 16 16 0]` → `H = 16.0`, `D = 3.0`, external height `19.0`, `:a` at `y = 4.0`, `:b` at `y = 0.0`.
   - Empty, rigid, unbounded, forced, forbidden, and malformed-tuple fixtures terminate deterministically with qualified diagnostics.
   - Ties-to-even `1e-6` rounding & cumulative boundary rounding (no accumulated 1-ULP gaps).
   - Instrumented linear work growth (`O(n)` across e.g. `n = 100`, `1000`, `4000` items).

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact thread_id if known>
```
