I'll start by reading the review prompt file and the architectural guidelines in `docs/design/datom.world.md` to understand the scope, review criteria, and project invariants.
I've reviewed the review prompt and architectural rules. Next, I'm reading the design specs (`dao.star.v3.md`, `dao.gui.v2.md`), the engineer's task prompt and findings, and both the implementation and test files, while also checking git status to verify the change scope.
I've read the specs, implementation, and tests. Next, I'm inspecting `dao/gui/layout.cljc` and `dao/gui/text.cljc` to verify alignment with the existing rounding/packing primitives and `:invalidated-from` editing semantics.
I've finished a deep audit of `paragraph.cljc` and found several critical issues to verify. I'm going to run a read-only Clojure evaluation to reproduce and confirm:
1. Non-map items throwing instead of returning a structured diagnostic.
2. Knuth–Plass DP under ragged alignments (`:left`, `:right`, `:center`) producing front-starved lines and shrinking word spaces on overflow.
3. Empty line `:start`/`:end` offsets colliding after consecutive forced breaks.
4. An infinite loop in `greedy-break` when incremental reflow encounters a shrunk item vector (`from > (count items)`).
5. Cross-runtime `(long x)` behavior and existing `layout.cljc` tests.
I've reproduced the infinite loop on deleted zero-width breaks, the empty-line `:start`/`:end` collision, and space-shrinking under `:align :left`. I'm going to terminate the lingering JVM thread and run a second targeted check for ragged-right line selection, `:shrink 0` behavior, non-map items, and `greedy-break` overflow.
# Code Review: `star3-2c` — Bounded Knuth–Plass DP vs Incremental Greedy Paragraph Breaking (Gates G3 & G4)

**Scope Reviewed:**
- [paragraph.cljc](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc)
- [layout_paragraph_test.cljc](file:///Users/sto/workspace/datomworld-star3-2c/test/dao/gui/layout_paragraph_test.cljc)

**What Passed Cleanly:**
- **Purity & Portability:** Zero `atom`, `volatile!`, `array-map`, `transient`, host interop, regexes, or callbacks stored in plan state. Reader conditionals in [layout_paragraph_test.cljc](file:///Users/sto/workspace/datomworld-star3-2c/test/dao/gui/layout_paragraph_test.cljc#L4-L7) follow `:cljd` → `:jolt` → `:cljs` → `:clj` order.
- **Scope & Layer 1 Purity:** Only the two scoped files were created; Layer 1 World is untouched.
- **Core Justified Knuth–Plass DP:** Exhaustive oracle agreement on justified text, `monotonic?`-guarded active-node retirement, `(L + b)^2 + P(p) + F + A` demerits, `:looseness`, hard/forbidden breaks, and deterministic budget-cap fallback (`:max-active-nodes`, `:max-steps`, `:max-items`) are cleanly structured.
- **Two-Step `:shape-text` Seam:** Immutable shaping facts are preserved and reused across width changes without re-shaping.
- **Consuming-Space Line-Boundary Deletion:** Deleting a consuming space at `[4, 5)` (`:invalidated-from 4 < :next-offset 5`) properly sets `frozen = 0` and re-breaks the previous line. (Editing strictly inside Line `k` past a consuming break keeps Line `k - 1` frozen, consistent with `dao.gui.v2.md` §4's caret-stability rule.)

---

## Findings

### 1. `[BLOCKER]` Infinite Loop & Silent Content Drop in Incremental Greedy at Zero-Width Break Boundaries / Shrunk Item Streams
- **Locations:**
  - [paragraph.cljc:278](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L278) (`done? (= i n)` in `greedy-break`)
  - [paragraph.cljc:352-359](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L352-L359) (`affected-line`)
  - [paragraph.cljc:368-380](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L368-L380) (`greedy-lines`)
- **Why it matters:**
  1. `affected-line` freezes line `mid` whenever `(<= (:next-offset (nth lines mid)) dirty)` — even when the line ended at a **zero-width break opportunity** (e.g., discretionary hyphen or CJK penalty with `(:end line) == (:next-offset line) == dirty`).
  2. `greedy-lines` never validates that the frozen prefix's boundary (`from = (:next (peek prefix))`) is still within `(count items)` and that the items before `from` (and the break item itself) are unchanged from `previous-plan`.
  3. Because `greedy-break` checks `(= i n)` instead of `(>= i n)` and `greedy-lines` checks `(= (:next previous) (count items))`, any edit that removes a zero-width break opportunity and shrinks `(count items)` below `from` causes `greedy-break` to start with `i > n`, skip `valid-item?`, never satisfy `(= i n)`, and **hang in an infinite loop** (reproduced with `[box(0..4,w=4) penalty(4..4,cost=0) box(4..8,w=4)]` edited at `:invalidated-from 4` to `[box(0..4,w=4)]`).
  4. If the same zero-width boundary edit leaves `(count items) == from` (e.g., merging `[box(0..4) penalty(4..4) box(4..8)]` into `[box(0..5,w=6) box(5..9,w=4)]` at `:invalidated-from 4`), `greedy-lines` sees `done? = true` immediately and **silently drops all remaining content**, returning stale Line 0 alone.
- **Concrete fix:**
  1. In `greedy-break`, use `done? (>= i n)`. In `greedy-lines`, use `(>= (:next previous) (count items))`.
  2. In `affected-line`, only treat line `mid` as strictly before `dirty` when `(< (:next-offset line) dirty)`, OR when `(= (:next-offset line) dirty)` AND the line ended in a consuming break (`(< (:end line) (:next-offset line))`) — i.e., never freeze a line whose zero-width break sits at `dirty`.
  3. Before freezing `prefix` in `greedy-lines`, verify that `previous-plan` had no fatal input errors, that `(<= from (count items))`, and (at minimum) that the frozen boundary item `(:break-index (peek prefix))` still matches `old-items` (or walk `frozen` back while `from > (count items)` or boundary invariants fail). Add regression tests for both the shrunk-items case and the zero-width-break-removal case.

---

### 2. `[MAJOR]` Ragged Alignments (`:left`, `:right`, `:center`) Are Broken in Two Ways: Front-Starved KP Breaks and Space-Shrinking on Overflow
- **Location:** [paragraph.cljc:122-145](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L122-L145) (`fit`), [paragraph.cljc:314](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L314) (`materialize-line`)
- **Why it matters:**
  1. **Front-starved / inverted Knuth–Plass line breaks:** `fit` assigns `:badness 0` and `:fitness 1` to *every* non-overfull line whenever `align != :justify`. Consequently, every legal `k`-line partition has identical demerits, and `node-rank`'s earliest-predecessor tie-breaker systematically puts the **minimum possible content on early lines** and packs the tail:
     - `words [2 2 2 4]` (`:shrink 0`, `width = 10`, `:align :left`) produces widths **`[2.0 10.0]`** (Line 0 is 80% empty). Same for `:center` (`[2.0 10.0]` instead of balanced `[5.0 7.0]`).
     - `words [2 2 2 2 2 2 2]` (`:shrink 0`, `width = 10`, `:align :left`) produces widths **`[2.0 8.0 8.0]`** under KP vs `[8.0 8.0 2.0]` under greedy.
  2. **Inter-word spaces shrink below natural width on ragged/centered lines:** Because `ragged?` is `(and (not (neg? delta)) (or (not= :justify align) (ending? break)))`, whenever `delta < 0` (`natural > width`), `ragged?` flips to `false`, falling through to `pack-totals` and setting `:target width`. Thus:
     - `3 + sp(1, shrink=1) + 4 + sp(1, shrink=1) + 4 = 13` at `width = 12`, `:align :left`, `:mode :greedy` produces **1 line of width `12.0` with `:ratio -0.5`** (spaces compressed in half on a left-aligned line).
     - `words [2 2 2 4]` (`:shrink 1`, natural `13`) at `width = 12`, `:align :left`, `:mode :knuth-plass` squeezes all 4 words onto **1 line of width `12.0`**.
- **Concrete fix:**
  1. Separate `justify?` (`(= :justify align)`) from `ending?`: for non-`:justify` alignments, never shrink or stretch inter-word glue (`:target nil` always in `materialize-line`, and any `delta < 0` is strictly overfull with `overfull = (- delta)` and `feasible? = false`).
  2. For non-final lines in Knuth–Plass under `:left`/`:ragged-right`, `:right`/`:ragged-left`, and `:center`, score raggedness with finite stretch (e.g., configurable `:ragged-stretch` or a deterministic finite fraction of `width` in `fit` for badness calculation while keeping `:target nil` for packing) so shorter non-final lines incur positive badness `100 * (delta / S)^3` and KP produces balanced ragged/centered paragraphs (while forced/final lines keep `badness = 0`). Add tests verifying both non-shrinking spaces and balanced multi-line `:left`/`:right`/`:center` DP output.

---

### 3. `[MAJOR]` Empty Forced Lines Report `:start` / `:end` Offsets After the Newline Instead of Before It
- **Location:** [paragraph.cljc:331-332](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L331-L332) (`materialize-line`), and test assertion at [layout_paragraph_test.cljc:133](file:///Users/sto/workspace/datomworld-star3-2c/test/dao/gui/layout_paragraph_test.cljc#L133)
- **Why it matters:** When an empty line ends at a consuming forced break (e.g. `"\n\n"` modeled as `[(penalty 0 1 0 :forced false) (penalty 1 2 0 :forced false)]`), `(= body-start body-end)` falls back to `(:offset break)` — which is `(:end penalty)` (the scalar *after* `\n`), not `(:start penalty)` (the scalar *before* `\n`). For `"\n\n"`, `break-lines` emits line ranges:
  - Line 0: `[1 1]` (should be `[0 0]`)
  - Line 1: `[2 2]` (should be `[1 1]`)
  - Line 2: `[2 2]` (correct)
  Lines 1 and 2 report identical `[2 2]` ranges while offsets `0` and `1` appear in no line's `[:start :end]` range, breaking caret/hit-test geometry in `realize-lines` (Gate G4).
- **Concrete fix:** When `(= body-start body-end)` and `selected` is present (non-final penalty break), derive the empty line's `:start` and `:end` from `(:start selected)` (keeping `:next-offset` as `(:offset break)` = `(:end selected)`). Update [layout_paragraph_test.cljc:133](file:///Users/sto/workspace/datomworld-star3-2c/test/dao/gui/layout_paragraph_test.cljc#L133) from `[2 5 5]` to `[2 4 5]` and add a `"\n\n"` test checking `[0 0]`, `[1 1]`, `[2 2]`.

---

### 4. `[MAJOR]` `resync?` Can Reattach a Stale Trailing Empty Line When `terminal-line?` Changes at `common-start`
- **Location:** [paragraph.cljc:387-395](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L387-L395) (`reuse?` in `greedy-lines`)
- **Why it matters:** When `(:next line) == common-start == (count items)` and the final break item changed from a consuming forced break (`:start 3 :end 4`) to a non-consuming forced break (`:start 4 :end 4`), all fields in `select-keys` (`:next`, `:next-offset`, `:fitness`, `:flagged?`, `:total-demerits`, `:diagnostics-through-line`) still match `old`, so `reuse?` reattaches `old-lines`'s trailing empty line. Reproduced: full greedy returns 1 line, while incremental greedy with `:resync? true` returns 2 lines (`:resynced-suffix-lines 1`).
- **Concrete fix:** In `reuse?`, require `(< (:next line) (count items))` (or also check `(= (terminal-line? items (:next line)) (terminal-line? old-items (:next old)))`). Add a regression test.

---

### 5. `[MAJOR]` Malformed Option Values Throw Exceptions or Silently Produce `NaN` / Unknown `:mode`
- **Location:** [paragraph.cljc:480-505](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L480-L505) (`break-lines`)
- **Why it matters:** The negative/robustness contract requires structured diagnostics without throwing. Currently:
  - `{:max-active-nodes nil}`, `{:max-items nil}`, `{:looseness nil}`, `{:tolerance nil}` throw `NullPointerException`.
  - `{:line-penalty ##NaN}` succeeds with empty `:diagnostics` and propagates `##NaN` into `:demerits`.
  - `{:mode :bogus}` silently runs greedy and reports `:mode :bogus` with no diagnostic.
- **Concrete fix:** Validate `options` (map?, known `:mode` in `#{:knuth-plass :greedy :incremental-greedy}`, known `:align` in `#{:justify :left :ragged-right :right :ragged-left :center}`, finite valid numeric bounds for `:max-active-nodes`, `:max-steps`, `:max-items`, `:tolerance`, `:looseness`, `:line-penalty`, `:flagged-demerit`, `:fitness-demerit`) and return `{:error {:type ::invalid-options ...}}` on invalid options instead of throwing or silently emitting `NaN`.

---

### 6. `[MINOR]` `shape-text` Lacks Missing-Capability Guard & `round-even` Omits `-0.0` Guard
- **Locations:**
  - [paragraph.cljc:5-10](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L5-L10) (`shape-text`)
  - [paragraph.cljc:26-32](file:///Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc#L26-L32) (`round-even`)
- **Why it matters:**
  - `realize-lines` handles a missing binding gracefully with `{:diagnostics [{:type ::unsupported-realization}]}`, whereas `(shape-text nil spans)` throws `NullPointerException`.
  - `layout.cljc`'s `round-even` explicitly normalizes `-0.0` via `(if (zero? x) 0 (long x))` and `(if (zero? lower) 0 lower)` for cross-runtime consistency; `paragraph.cljc`'s copy omits both guards (safe today only because `units` maps `zero?` to `0.0`).
- **Concrete fix:** Guard `(if (fn? shape-and-analyze) ... {:diagnostics [{:type ::unsupported-shaping}]})` in `shape-text`, and match `layout.cljc`'s `-0.0` guards in `round-even`.

---

## Verdict: **`REQUEST_CHANGES`**

### Action List for Engineer
1. **[BLOCKER]** Fix the infinite loop and silent content drop in incremental greedy: use `(>= i n)` / `(>= (:next previous) (count items))`, prevent `affected-line` from freezing a line across a zero-width break at `dirty`, and validate that the frozen prefix boundary (`from` and the preceding break item) remains valid against `items` before reusing `prefix`. Add tests for shrunk item vectors and zero-width break edits.
2. **[MAJOR]** Fix ragged alignments (`:left`/`:ragged-right`, `:right`/`:ragged-left`, `:center`) in `fit` and `materialize-line`: never shrink inter-word glue on non-justified lines (always `:target nil`, `delta < 0` is overfull), and apply finite ragged stretch scoring on non-final lines in Knuth–Plass DP so ragged/centered paragraphs are balanced rather than front-starved. Add multi-line ragged/center DP and non-shrinking tests.
3. **[MAJOR]** Fix empty forced-line `:start`/`:end` reporting in `materialize-line` to use `(:start selected)` instead of `(:offset break)` so consecutive newlines produce distinct `[0 0]`, `[1 1]`, `[2 2]` ranges for caret realization. Update the existing test assertion and add a consecutive-newline test.
4. **[MAJOR]** Guard `reuse?` in `greedy-lines` against `terminal-line?` mismatches when `(:next line) == common-start == (count items)` (require `(< (:next line) (count items))` or matching `terminal-line?`). Add a regression test.
5. **[MAJOR]** Validate `break-lines` option maps (`:mode`, `:align`, budgets, penalties, tolerance, looseness) and emit a structured diagnostic instead of throwing `NullPointerException` or propagating `NaN`. Add negative option tests.
6. **[MINOR]** Add a missing-binding guard to `shape-text` and align `round-even` with `dao.gui.layout`'s `-0.0` guards.
