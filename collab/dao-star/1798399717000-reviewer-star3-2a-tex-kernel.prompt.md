Created-GMT: 2026-12-27 19:28:37 GMT
Created-Local: 2026-12-28 02:28:37 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Cross-Family Adversarial Review — `star3-2a` TeX Boxes, Glue & Penalties Layout Kernel

Role: Review (Cross-Family Adversarial Code Review)

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-28 02:28:37 +07 | Status: active | Rationale: Cross-family adversarial review (Gemini) of GPT-authored (`codex` `gpt-6.2-sol`, `01a2b8f5-82da-70f0-9028-5a49acf95b1b`) `star3-2a` TeX layout kernel before landing.

## Scope & Authorities

Worktree: `/Users/sto/workspace/datomworld-star3-2a` (branch `feat/star3-2a-tex-kernel` off `master@f1e59e15b`).
Files changed:
- `src/cljc/dao/gui/layout.cljc`
- `test/dao/gui/layout_tex_test.cljc`

Authorities: `docs/design/dao.gui.v2.md` §3.1, `docs/design/dao.star.v3.md` §2.4 & §5 (`star3-2a`, Gate G1), `docs/design/datom.world.md`, `docs/agents/malleability.md`.

## Already Verified (Do Not Re-Run Redundant Suites)

- `clojure -M:test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test` → **65 tests, 483 assertions, 0 failures, 0 errors**.
- `git diff --check` → clean.

## Review Checklist (Read-Only — Do Not Edit Any Files)

1. **Exact TeX packing math & diagnostics (`dao.gui.v2.md` §3.1, Gate G1):**
   - Check `[:box id width height depth]`, `[:glue natural stretch stretch-order shrink shrink-order]`, `[:penalty width cost flagged?]` validation (finite nonnegative dims, `0 < :fil < :fill < :filll`, signed int / `:forced` / `:forbidden`, no host `##Inf`, qualified diagnostics on malformed tuples).
   - Check `set-glue`, `hpack`, `vpack`: two linear traversals, highest-order glue precedence, finite shrink cap at `1.0`, exact badness `min(10000, round-to-even(100 * |r|^3))`, exact overfull/underfull diagnostics & `:residual`, baseline-first `H = max h_i`, `D = max d_i`, child `y = H - h_i`, external height `H + D`, `vpack` vertical `height + depth` & max width.
   - Check canonical **`1e-6` ties-to-even rounding** and cumulative boundary rounding (no accumulated ULP gaps; safe numeric range check across all 4 runtimes; check for float edge cases like negative zero `-0.0` or banker's rounding ties!).
2. **Purity, portability & backward compatibility:**
   - Zero atoms, volatiles, transients, `array-map`, callbacks, or map-iteration-order dependence.
   - `:cljd` before `:jolt` / `:cljs` / `:clj` in all reader conditionals.
   - Existing `layout/box` and `layout/window` preserved untouched/compatible.
   - `malleability.md` public/private hygiene (`defn-` for all internal helpers).
3. **Gate G1 test coverage:** Verify all G1 requirements are genuinely tested (not tautological).
4. State explicitly whether you issue **CONFIRM: CLEAN** or **HOLD** with findings (`severity | file:line | issue | required fix`).

Begin your final response exactly with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: pending
```
