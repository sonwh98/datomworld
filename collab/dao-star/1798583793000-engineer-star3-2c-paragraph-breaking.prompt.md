# Engineer Prompt: `star3-2c` — Bounded Knuth–Plass DP vs Incremental Greedy Paragraph Breaking + Two-Step `:shape-text` Seam (Gates G3 & G4)

You are implementing **`star3-2c`** in this worktree (`/Users/sto/workspace/datomworld-star3-2c`, branch `feat/star3-2c-paragraph-breaking`).

## Authoritative Specs (Read First)
1. `docs/design/dao.star.v3.md` (specifically TeX paragraph breaking, Gates `G3` & `G4`, derived Stage 3 paragraph plan, Layer 1 World purity)
2. `docs/design/dao.gui.v2.md` (bounded Knuth–Plass DP with mandatory deterministic greedy fallback + diagnostic for read-only prose; incremental greedy with frozen prefix for active editors; two-step `:shape-text` seam; `1e-6` ties-to-even rounding)
3. `src/cljc/dao/gui/layout.cljc` (existing TeX `set-glue`, `hpack`, `vpack`, `round-even`, `round-1e-6`)
4. `src/cljc/dao/gui/text.cljc` (transactional text editing & `:invalidated-from` Unicode scalar dirty offset)

## Strict File Ownership (DO NOT Touch Other Files)
You may ONLY create/edit:
- `src/cljc/dao/gui/layout/paragraph.cljc` (new)
- `test/dao/gui/layout_paragraph_test.cljc` (new)

Do NOT modify `dao/gui/layout.cljc`, `yang/gui.cljc`, `yang/html.cljc`, `yang/postgraphics/*`, or `native/`.

## Requirements (Gates G3 & G4)
1. **Pure Functional Portable `.cljc`:**
   - Zero `atom`, `volatile!`, `array-map`, callbacks stored in state, or hidden mutable state.
   - Any reader conditionals must order `:cljd` before `:jolt` / `:cljs` / `:clj`.
   - Zero Java-only regex flags (`(?i)`), zero unguarded host interop.
   - Canonical `1e-6` ties-to-even rounding and `-0.0` normalization (matching `dao.gui.layout`).
2. **Two-Step `:shape-text` Seam (Shaping vs Line Breaking):**
   - Represent shaped inline items as pure TeX item streams (`:box`, `:glue`, `:penalty`, carrying scalar `:start`/`:end` ranges, `:width`, `:ascent`, `:descent`, optional `:cap-height`, `:stretch`, `:shrink`, `:cost`, `:flagged?`).
   - Support a pure two-step protocol:
     1. Measure/shape inline segments once into a shaped item list (reusable across width changes without re-shaping!).
     2. Break the shaped item list into a **derived Stage 3 paragraph plan** (`{:lines [...] :mode ... :diagnostics [...] :demerits ... :frozen-prefix-lines ...}`) for any target measure `line-width` (or per-line width function/vector).
   - Never mutate or pollute Layer 1 World with TeX tuples or paragraph-plan internals.
3. **Bounded Knuth–Plass DP for Read-Only Prose (Gate G3):**
   - Implement classic Knuth–Plass optimal line breaking over `:box`/`:glue`/`:penalty` streams:
     - Active-node pruning via adjustment ratio `r` and tolerance/looseness, demerits `d = (linepenalty + badness)^2 + penalty^2` (+ fitness-class mismatch + consecutive flagged-penalty demerits).
     - Explicit hard breaks (`penalty <= -10000`) and forbidden breaks (`penalty >= 10000`).
     - Support `:justify`, `:left` / `:ragged-right`, `:right` / `:ragged-left`, `:center` alignment modes cleanly.
     - Strictly bounded DP work budget (e.g. `:max-active-nodes` and `:max-steps` / `:max-items` with explicit defaults per spec): when the budget is exceeded or no feasible DP path exists within tolerance, **deterministically fall back to greedy line breaking** AND emit a structured diagnostic (e.g., `:dao.gui.layout.paragraph/dp-budget-exceeded` or `:dao.gui.layout.paragraph/dp-infeasible-fallback`), NEVER hanging or throwing!
   - Handle overlong single unbreakable boxes (wider than `line-width`) deterministically without infinite loops, emitting an overfull diagnostic.
4. **Incremental Greedy Breaking with Frozen Prefix for Active Editors (Gate G4):**
   - For active editable text (`:mode :incremental-greedy`), accept the previous paragraph plan + `:invalidated-from` Unicode scalar offset (from `dao.gui.text`).
   - **Freeze all lines strictly before the affected line** (preserving exact line identity & break points, zero recomputation of frozen prefix lines!) and reflow ONLY from the affected line onward!
   - Support an optional `:previous-plan` + `:dirty-offset` (and optional `:resync?` early-stop when a subsequent line break resynchronizes with the previous plan's remaining suffix!).
   - Verify via instrumented / step-counted tests that editing near the end of a long paragraph touches ONLY the affected suffix lines and leaves the frozen prefix byte-for-byte identical.
5. **Comprehensive Tests (`test/dao/gui/layout_paragraph_test.cljc`):**
   - Gate G3: optimal DP produces strictly lower demerits / more even spacing than greedy on classic prose fixtures; hard breaks, forbidden breaks, hyphenation flagged penalties, ragged-right/center/justify, overlong words.
   - Gate G3 fallback: exceeding `:max-active-nodes` or `:max-steps` deterministically falls back to greedy and emits the exact diagnostic.
   - Gate G4: incremental greedy with `:invalidated-from` freezes prefix lines (verified by exact identity + work/line-break count), handles edits at start/middle/end, handles Unicode scalar offsets (emoji/astral codepoints), and resynchronizes suffix cleanly.
   - Negative/robustness contract: empty stream, zero/negative/non-finite line widths, NaN/Inf item widths -> structured diagnostics, never throws or hangs.

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.layout-paragraph-test` (0 failures, 0 errors).
2. Also verify on Jolt if available (`jolt -Srepro -M:jolt:test -n dao.gui.layout-paragraph-test`).
3. Run `git diff --check` (exit 0).
4. Include Completed-GMT, Completed-Local, Coding-Agent, and exact test/assertion counts in your final report.
