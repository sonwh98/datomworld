# Review Prompt: `star3-2d` — Persistent Chunked Prefix-Sum Extent Index (`dao.gui.layout.index`)

You are reviewing an engineer's implementation of **`star3-2d`** in this worktree (`/Users/sto/workspace/datomworld-star3-2d`, branch `feat/star3-2d-chunk-index`).

## Review Scope & Specs
Read:
1. `docs/design/dao.star.v3.md` (specifically the TeX / virtualized layout sections and Gate `G6` / `star3-2d` requirements)
2. `docs/design/dao.gui.v2.md` (persistent chunked prefix-sum index, anchor preservation, fractional DPI / `1e-6` ties-to-even rounding)
3. `collab/dao-star/1798482353000-engineer-star3-2d-chunk-index.prompt.md` (the engineer's original prompt)
4. `collab/dao-star/1798482353000-engineer-star3-2d-chunk-index.gpt-6.2-sol.findings.md` (the engineer's self-report)
5. `src/cljc/dao/gui/layout/index.cljc`
6. `test/dao/gui/layout_index_test.cljc`

## Review Checklist (Check Every Item Carefully)
1. **Persistent Chunked Prefix-Sum Tree & Structural Sharing:**
   - Pure persistent Clojure/EDN data structures (no `atom`, `volatile!`, mutable arrays, `array-map`, or hidden mutable state).
   - `O(log N)` point update (`update-extent` / `set-extent`), prefix-sum query (`offset-of` / `prefix-sum`), and coordinate-to-item lookup (`find-at-offset` / `item-at-offset`).
   - Verify whether inserting/removing/updating chunks or items preserves structural sharing and tree balance / branching factor invariants.
2. **Gate G6 Complexity & Seek-Once Window Traversal:**
   - Does `window-range` / `visible-window` seek once via the prefix-sum tree and then iterate sequentially over the visible window (i.e. `O(log N + k)` reads, NOT `O(k log N)` repeated root-to-leaf lookups)?
   - Check the read-count instrumentation and test assertions for `N = 1,000 / 10,000 / 100,000` (cold vs warm, single-item mutation, window query). Does the test actually prove sublinear `O(log N)` scaling and `O(log N + k)` window traversal, or could a degenerate path slip through?
3. **Floating-Point Determinism (`1e-6` ties-to-even & `-0.0` normalization):**
   - Check how extents and prefix sums are quantized/rounded (banker's rounding / ties-to-even at `1e-6`, `-0.0` normalized to `0.0`).
   - Check edge cases: zero-extent items, huge counts / large floats, negative or NaN/Inf inputs (are invalid inputs rejected or handled deterministically?), exact boundary hits on `offset == prefix-sum(i)`.
4. **Anchor Preservation on Mutation:**
   - When an item before, at, or after the current scroll anchor changes height (or is inserted/removed, if supported), is the anchor item's visual offset preserved deterministically? Check edge cases (empty index, anchor at index 0, anchor at last item, clamping scroll offset to `[0, max-scroll]`, viewport larger than total extent).
5. **Four-Runtime `.cljc` Portability (`:cljd`, `:jolt`, `:cljs`, `:clj`):**
   - Any reader conditionals must place `:cljd` before `:jolt` / `:cljs` / `:clj`.
   - No JVM-only `java.lang.Math` or `Double/isNaN` leaks outside `#?(:clj ...)`, no `BigDecimal` or JVM-only numeric towers unless guarded and semantically identical across runtimes.
6. **Test Quality & Scope Discipline:**
   - Are there any stray files or edits outside `src/cljc/dao/gui/layout/index.cljc` and `test/dao/gui/layout_index_test.cljc`?
   - Independent JVM test run already executed by orchestrator: `clojure -M:test -n dao.gui.layout-index-test` → 7 tests, 1,180 assertions, 0 failures, 0 errors.

## Output Format
Produce a concise, concrete review report:
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with `CONFIRM: CLEAN`.
- Otherwise conclude with `REQUEST_CHANGES` and a numbered action list for the engineer.
