# Engineer Prompt: `star3-3` — Stage 1 Macro-Expansion, Shared Theme/Pseudo-Class Pass & Selection/Column Models (`yang.gui.stage1`)

You are implementing **`star3-3`** in this worktree (`/Users/sto/workspace/datomworld-star3-3`, branch `feat/star3-3-stage1-widgets`).

## Authoritative Specs (Read First)
1. `docs/design/dao.star.v3.md` (specifically Stage 1 macro-expansion pipeline, `:gui/border-pane`, `:gui/split-pane`, `:gui/tab-pane`, shared theme & pseudo-class resolution, `ListSelectionModel` & `TableColumnModel`, pure stream-transforming architecture)
2. `docs/design/dao.gui.v2.md` and `docs/design/dao.gui.event.v2.md` (declarative focus scopes, traps, key claims, `:on-tap`, `:gui/gestures`, `:a11y/*`)
3. `src/cljc/yang/gui.cljc` and `src/cljc/yang/html.cljc` (so Stage 1 outputs valid canonical Stage 2 `dao.gui` Hiccup consumable by BOTH Peer View A `yang.gui` AND Peer View B `yang.html`!)

## Strict File Ownership (DO NOT Touch Other Files)
You may ONLY create/edit:
- `src/cljc/yang/gui/stage1.cljc` (new)
- `test/yang/gui/stage1_test.cljc` (new)

Do NOT modify `yang/gui.cljc`, `yang/html.cljc`, `dao/gui/layout.cljc`, `yang/postgraphics/*`, or `native/`.

## Requirements
1. **Pure Functional Portable `.cljc`:**
   - Zero `atom`, `volatile!`, `array-map`, callbacks stored in state, or hidden mutable state.
   - Any reader conditionals must place `:cljd` before `:jolt` / `:cljs` / `:clj`.
   - Total functions: malformed Stage 1 forms return diagnostics + safe fallback without throwing.
2. **Stage 1 Macro-Expansion Pass (`expand`):**
   - Pure tree transformation `(expand form ctx)` returning `{:tree <canonical-stage2-hiccup> :diagnostics [...]}` (and recursive expansion until fixed point with cycle/depth guard so nested macros expand cleanly).
   - Implement the 3 composite Swing/desktop layout & navigation widgets expanding strictly into canonical Stage 2 `dao.gui` primitives (`:gui/column`, `:gui/row`, `:gui/stack`, `:gui/button`, `:gui/text`, `:rect`, etc.) with proper `:node-id`, `:a11y/*`, `:focus/*`, and `:on-tap` / drag recognizers:
     - **`:gui/border-pane`**: `:north`/`:top`, `:south`/`:bottom`, `:west`/`:left`, `:east`/`:right`, `:center` slots lowered into nested `:gui/column` + `:gui/row` with `:center` receiving `{:flex {:grow 1}}`, omitting absent slots cleanly.
     - **`:gui/split-pane`**: `:orientation` (`:horizontal` / `:vertical`), `:ratio` (clamped to `[:min-ratio :max-ratio]` in `(0, 1)`), `:divider-size`, `:first`/`:second` (or two children) lowered into `:gui/row`/`:gui/column` with flex weights + an interactive focusable/draggable divider handle (`:a11y/role :separator`, keyboard arrow-step & drag recognizer metadata).
     - **`:gui/tab-pane`**: `:tabs` (`[{:id ... :label ... :content ... :disabled? ...}]`), `:active-tab`, `:placement` (`:top`/`:bottom`/`:left`/`:right`) lowered into tablist bar (`:a11y/role :tablist`, tab buttons with `:a11y/role :tab`, `:a11y/selected?`, `:focus/scope`, arrow-key navigation intent) + active tabpanel (`:a11y/role :tabpanel`) — rendering ONLY the active panel's content (or preserving `:keep-mounted?` with `:visible? false :managed? false`).
   - Verify in tests that every expanded Stage 2 tree compiles cleanly through BOTH `yang.gui/compile` (Peer View A) AND `yang.html/render` (Peer View B) with zero errors!
3. **Shared Theme & Pseudo-Class Resolution Pass (`resolve-theme`):**
   - Pure pass resolving `:gui/theme` tokens (colors, spacing, radii, typography, elevation) and `:gui/style` pseudo-class overlays (`:hover`, `:focus-visible`, `:active`, `:disabled`, `:selected`) against a node's `:interaction-states` / `:disabled?` / `:selected?` in deterministic cascade order, while preserving pseudo-class declarations for Peer View B (`yang.html`) CSS lowering!
4. **Pure `ListSelectionModel` & `TableColumnModel` State & Reducers:**
   - **`ListSelectionModel`:** Pure persistent state + reducer supporting `:none`, `:single`, `:single-interval`, and `:multi` selection modes, `:select` (with `:shift?` / `:ctrl-or-meta?` anchor/lead range semantics), `:toggle`, `:select-all`, `:clear`, `:move-lead`, and stable logical row-ID sets (surviving row reorder/insert/remove via `reconcile-rows`).
   - **`TableColumnModel`:** Pure persistent state + reducer supporting column definitions (`:id`, `:label`, `:width`, `:min-width`, `:max-width`, `:resizable?`, `:visible?`, `:sortable?`), `:resize-column` (clamped to `[min, max]`), `:reorder-column`, `:toggle-visibility`, `:cycle-sort` (`:asc` → `:desc` → `nil`, single & multi-column sort), and pure projection to `dao.gui` grid track specs (`columns->grid-tracks`).
5. **Comprehensive Tests (`test/yang/gui/stage1_test.cljc`):**
   - All 3 macro expansions (`:gui/border-pane`, `:gui/split-pane`, `:gui/tab-pane`), nested composition, dual peer-view compilation (`yang.gui/compile` + `yang.html/render`).
   - Shared theme token resolution + pseudo-class cascade order.
   - `ListSelectionModel` (all 4 modes, shift-range, ctrl-toggle, row-ID reconciliation) and `TableColumnModel` (resize clamping, reorder, visibility, sort cycling, grid-track projection).
   - Negative/malformed input tests (missing slots, invalid ratio, unknown active-tab, non-finite widths, depth guard -> diagnostics, never throws).

## Verification Requirements
1. Run `clojure -M:test -n yang.gui.stage1-test` (0 failures, 0 errors).
2. Also verify `jolt -Srepro -M:jolt:test -n yang.gui.stage1-test` if available (do NOT commit `.jolt/`).
3. Run `git diff --check` (exit 0).
4. Include Completed-GMT, Completed-Local, Coding-Agent, and exact test/assertion counts in your final report.
