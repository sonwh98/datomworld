# Review Prompt: `star3-3` — Stage 1 Macro-Expansion, Shared Theme/Pseudo-Class Pass & Selection/Column Models (`yang.gui.stage1`)

You are reviewing an engineer's implementation of **`star3-3`** in this worktree (`/Users/sto/workspace/datomworld-star3-3`, branch `feat/star3-3-stage1-widgets`).

## Review Scope & Specs
Read:
1. `docs/design/dao.star.v3.md` (Stage 1 macro-expansion, `:gui/border-pane`, `:gui/split-pane`, `:gui/tab-pane`, shared theme & pseudo-class pass, `ListSelectionModel`, `TableColumnModel`)
2. `docs/design/dao.gui.v2.md` & `docs/design/dao.gui.event.v2.md` (declarative focus scopes, `:a11y/*`, `:on-tap`, `:gui/gestures`)
3. `collab/dao-star/1798583793000-engineer-star3-3-stage1-widgets.prompt.md`
4. `collab/dao-star/1798583793000-engineer-star3-3-stage1-widgets.gpt-6.2-sol.findings.md`
5. `src/cljc/yang/gui/stage1.cljc`
6. `test/yang/gui/stage1_test.cljc`

## Review Checklist (Check Every Item Carefully)
1. **Purity, Totality & Portability:**
   - Zero `atom`, `volatile!`, `array-map`, callbacks stored in state, or hidden mutable state.
   - Four-runtime `.cljc` portability (`:cljd` before `:jolt` / `:cljs` / `:clj`, zero Java `(?i)` regex flags, zero unguarded host interop).
   - Total functions: malformed inputs, non-finite numbers, invalid ratios, unknown active tabs, depth/cycle limits produce diagnostics + safe fallback without throwing.
2. **Stage 1 Macro-Expansion (`expand`):**
   - `:gui/border-pane` (`:north`/`:top`, `:south`/`:bottom`, `:west`/`:left`, `:east`/`:right`, `:center` with `{:flex {:grow 1}}`, omitting absent slots cleanly).
   - `:gui/split-pane` (`:orientation`, clamped `:ratio`, `:divider-size`, interactive focusable/draggable separator with `:a11y/role :separator`).
   - `:gui/tab-pane` (`:tabs`, `:active-tab`, `:placement`, `:a11y/role :tablist`/`:tab`/`:tabpanel`, `:a11y/selected?`, `:focus/scope`, `:keep-mounted?`).
   - Fixed-point recursive expansion with depth/cycle guard.
   - Check whether expanded Stage 2 trees are genuinely valid for BOTH `yang.gui/compile` AND `yang.html/render` (no missing `:node-id`s on interactive controls, no invalid props/diagnostics).
3. **Shared Theme & Pseudo-Class Resolution (`resolve-theme`):**
   - Deterministic token resolution and pseudo-class cascade order (`:hover`, `:focus-visible`, `:active`, `:disabled`, `:selected`), while preserving pseudo-class declarations for Peer View B (`yang.html`) CSS lowering!
4. **`ListSelectionModel` & `TableColumnModel`:**
   - `ListSelectionModel`: `:none`, `:single`, `:single-interval`, `:multi`, `:select` (shift-range + ctrl/meta toggle + anchor/lead), `:toggle`, `:select-all`, `:clear`, `:move-lead`, `reconcile-rows` preserving logical row-IDs across reorder/insert/remove. Check edge cases (empty rows, anchor removed during reconcile, shift-select when anchor is nil).
   - `TableColumnModel`: `:resize-column` clamped to `[min, max]` (respecting `:resizable? false`!), `:reorder-column` (bounds clamping/validation), `:toggle-visibility`, `:cycle-sort` (`:asc` → `:desc` → `nil`, single & multi-column, respecting `:sortable? false`!), `columns->grid-tracks` (excluding hidden columns).
5. **Scope & Tests:**
   - Only `src/cljc/yang/gui/stage1.cljc` and `test/yang/gui/stage1_test.cljc` created.
   - Independent JVM verification by orchestrator already passed: `clojure -M:test -n yang.gui.stage1-test` → 10 tests, 249 assertions, 0 failures, 0 errors; `git diff --check` clean.

## Output Format
Produce a concise, concrete review report:
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with **`CONFIRM: CLEAN`**.
- Otherwise conclude with **`REQUEST_CHANGES`** and a numbered action list for the engineer.
