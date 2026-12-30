# Review Prompt: `star3-2c` — Bounded Knuth–Plass DP vs Incremental Greedy Paragraph Breaking (Gates G3 & G4)

You are reviewing an engineer's implementation of **`star3-2c`** in this worktree (`/Users/sto/workspace/datomworld-star3-2c`, branch `feat/star3-2c-paragraph-breaking`).

## Review Scope & Specs
Read:
1. `docs/design/dao.star.v3.md` (TeX paragraph breaking, Gates `G3` & `G4`, derived Stage 3 paragraph plan, Layer 1 World purity)
2. `docs/design/dao.gui.v2.md` (bounded Knuth–Plass DP + mandatory deterministic greedy fallback + diagnostic, incremental greedy with frozen prefix, two-step `:shape-text` seam, `1e-6` ties-to-even rounding)
3. `collab/dao-star/1798583793000-engineer-star3-2c-paragraph-breaking.prompt.md`
4. `collab/dao-star/1798583793000-engineer-star3-2c-paragraph-breaking.gpt-6.2-sol.findings.md`
5. `src/cljc/dao/gui/layout/paragraph.cljc`
6. `test/dao/gui/layout_paragraph_test.cljc`

## Review Checklist (Check Every Item Carefully)
1. **Purity, Determinism & Portability:**
   - Zero `atom`, `volatile!`, `array-map`, callbacks stored in state, or hidden mutable state.
   - Four-runtime `.cljc` portability (`:cljd` before `:jolt` / `:cljs` / `:clj`, no Java `(?i)` regex flags, no unguarded host interop).
   - Canonical `1e-6` ties-to-even rounding and `-0.0` normalization.
2. **Two-Step `:shape-text` Seam:**
   - Shaping facts are immutable, reusable across width changes without re-shaping, and cleanly separated from breaking/realization.
   - Check realization seam contract (passing pinned plan to provider without leaking TeX tuples into Layer 1 World).
3. **Bounded Knuth–Plass DP (Gate G3):**
   - Verify active-node pruning, adjustment ratio `r`, demerits formula (`(linepenalty + badness)^2 + penalty^2`, fitness-class mismatch, consecutive flagged penalties), hard breaks (`penalty <= -10000`), forbidden breaks (`penalty >= 10000`), alignment modes (`:justify`, `:left`/`:ragged-right`, `:right`/`:ragged-left`, `:center`), and overlong unbreakable words.
   - Verify DP budget caps (`:max-active-nodes`, `:max-steps`, `:max-items`) strictly bound runtime/memory and deterministically fall back to greedy + structured diagnostic when exceeded or infeasible.
   - Check edge cases: trailing glue/penalties stripped at line breaks, negative/zero stretch or shrink, non-finite inputs (`NaN`, `##Inf`, `##-Inf`), empty streams, zero/negative line widths.
4. **Incremental Greedy with Frozen Prefix (Gate G4):**
   - Verify `:invalidated-from` / `:dirty-offset` freezes all lines strictly before the affected line (exact object/value identity preserved, zero recomputation of frozen prefix).
   - Check edge cases: edit at offset `0`, edit at line boundary (e.g., deleting a space that could pull a word back onto the previous line — does it re-break the previous line when needed, or could it leave stale breaks?), edit at end of paragraph, astral Unicode scalar offsets, and suffix resynchronization correctness.
5. **Scope & Tests:**
   - Only `src/cljc/dao/gui/layout/paragraph.cljc` and `test/dao/gui/layout_paragraph_test.cljc` created.
   - Independent JVM verification by orchestrator already passed: `clojure -M:test -n dao.gui.layout-paragraph-test` → 9 tests, 694 assertions, 0 failures, 0 errors; `git diff --check` clean.

## Output Format
Produce a concise, concrete review report:
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with **`CONFIRM: CLEAN`**.
- Otherwise conclude with **`REQUEST_CHANGES`** and a numbered action list for the engineer.
