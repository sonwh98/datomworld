# Review Prompt: `star3-2e` — Transactional `dao.gui.text` Editing Model (Gate G5)

You are reviewing an engineer's implementation of **`star3-2e`** in this worktree (`/Users/sto/workspace/datomworld-star3-2e`, branch `feat/star3-2e-text-editing`).

## Review Scope & Specs
Read:
1. `docs/design/dao.star.v3.md` (specifically Gate `G5` / `star3-2e` requirements)
2. `docs/design/dao.gui.v2.md` (transactional text editing, undo/redo coalescing, IME preedit provisional state, reflow dirty offset, clipboard/paste)
3. `collab/dao-star/1798482353000-engineer-star3-2e-text-editing.prompt.md` (the engineer's original prompt)
4. `collab/dao-star/1798482353000-engineer-star3-2e-text-editing.gpt-6.2-sol.findings.md` (the engineer's self-report)
5. `src/cljc/dao/gui/text.cljc` (check `git diff` as well)
6. `test/dao/gui/text_test.cljc`

## Review Checklist (Check Every Item Carefully)
1. **Transactional Model & Pure Filtering:**
   - Pure persistent data structures only (no `atom`, `volatile!`, mutable buffers, `array-map`, or callbacks).
   - Proposed edits and navigation are validated/filtered before applying; rejected or no-op edits do not corrupt undo/redo history or dirty offsets.
2. **Undo / Redo Coalescing & Boundaries:**
   - Adjacent typing and deletion coalesce properly; non-adjacent edits, cursor jumps, paste, programmatic mutations, and explicit transaction boundaries break coalescing.
   - New edits clear the redo stack deterministically.
   - Undo/redo restore both text content and selection/caret state accurately.
3. **IME Composition / Preedit Provisional State:**
   - Preedit composition stays provisional (does NOT pollute the undo stack, does NOT commit prematurely on intermediate preedit updates).
   - Canceling preedit cleanly restores pre-composition state; committing preedit creates a clean transactional edit and updates dirty offset.
   - Edge cases: starting IME with an active non-empty selection, undo/redo while preedit is active (or rejecting/canceling preedit before undo).
4. **Unicode Scalar Offsets & Reflow Dirty Offset:**
   - Caret, selection, edit ranges, and earliest affected reflow offset operate consistently on Unicode scalar values (surrogate pairs / astral codepoints like emoji must not split mid-codepoint or produce off-by-one scalar offsets across `:cljd`/`:jolt`/`:cljs`/`:clj`).
   - Check reader conditional ordering (`:cljd` before `:jolt`/`:cljs`/`:clj`).
5. **Clipboard / Paste Handling & Zero-Legacy Discipline:**
   - Inspect the engineer's note: *"Clipboard results can carry `:origin :paste`. For legacy callers, the next untagged commit after a clipboard read request is treated as paste."*
   - Check whether that pending-paste heuristic could misclassify an unrelated untagged commit (e.g. if a clipboard read fails/is canceled and the user later types or commits IME) or whether any dead/legacy compatibility code should be tightened or removed.
6. **Test Quality & Scope Discipline:**
   - Only `src/cljc/dao/gui/text.cljc` and `test/dao/gui/text_test.cljc` modified.
   - Independent JVM test run already executed by orchestrator: `clojure -M:test -n dao.gui.text-test` → 5 tests, 93 assertions, 0 failures, 0 errors.

## Output Format
Produce a concise, concrete review report:
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with `CONFIRM: CLEAN`.
- Otherwise conclude with `REQUEST_CHANGES` and a numbered action list for the engineer.
