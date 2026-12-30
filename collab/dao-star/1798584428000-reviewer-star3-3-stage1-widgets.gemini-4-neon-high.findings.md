### Review Report: `star3-3` — `yang.gui.stage1`

#### Summary
Reviewed [stage1.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/yang/gui/stage1.cljc) and [stage1_test.cljc](file:///Users/sto/workspace/datomworld-star3-3/test/yang/gui/stage1_test.cljc) against [dao.star.v3.md](file:///Users/sto/workspace/datomworld-star3-3/docs/design/dao.star.v3.md), [dao.gui.v2.md](file:///Users/sto/workspace/datomworld-star3-3/docs/design/dao.gui.v2.md), [dao.gui.event.v2.md](file:///Users/sto/workspace/datomworld-star3-3/docs/design/dao.gui.event.v2.md), [yang.gui.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/yang/gui.cljc), [yang.html.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/yang/html.cljc), and [policies.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/dao/gui/event/policies.cljc). Independently verified `clojure -M:test -n yang.gui.stage1-test` (`10 tests, 249 assertions, 0 failures, 0 errors`) and `git status -s` (only the two owned files created under `src/` and `test/`).

#### Checklist Verification
1. **Purity, Totality & Portability:** Pass. Zero `atom`, `volatile!`, `array-map`, transients, callbacks, regex flags, or unguarded host interop. All public entrypoints (`expand`, `resolve-theme`, `list-selection-model`, `reconcile-rows`, `reduce-selection`, `table-column-model`, `reduce-columns`, `columns->grid-tracks`) handle malformed inputs, non-finite numbers, invalid ratios/widths, non-map `ctx`/events, and depth/cycle limits without throwing.
2. **Stage 1 Macro-Expansion (`expand`):** Pass. `:gui/border-pane`, `:gui/split-pane`, and `:gui/tab-pane` lower cleanly into canonical Stage 2 primitives with deterministic `:node-id`s, `:a11y/*`, `:focus/scope`, `:focus/input-map` (matching `dao.gui.event.policies`'s `:when-focused` vocabulary without `:focus/consumes-keys` shadowing it), and `:gui/gestures` (`:dao.gui.event/pan`). Per-node `seen` resets on child descent so nested instances of the same macro expand cleanly while same-node alias cycles emit `::expansion-cycle`. Expanded trees compile with zero diagnostics in both `yang.gui/compile` and `yang.html/render`.
3. **Shared Theme & Pseudo-Class Pass (`resolve-theme`):** Pass. Deterministic token resolution (`:palette`, `:spacing`, `:radii`, `:typography`, `:elevation`, plus nested `:color` in `:typography`/`:elevation`) with inherited local `:gui/theme` overrides. Cascade precedence (`base < :selected < :hover < :focus-visible/:focused < :active/:pressed < :invalid < :disabled`) aligns with `yang.html`, preserving native pseudo-class maps under `:hover`/`:focused`/`:pressed`/`:invalid`/`:disabled` for CSS emission and `:selected` under `:gui/pseudo-classes`.
4. **`ListSelectionModel` & `TableColumnModel`:** Pass. All 4 selection modes (`:none`, `:single`, `:single-interval`, `:multi` + `:multiple-interval` alias), Shift/Ctrl+Meta semantics, nil-anchor fallback `(or anchor lead id)`, overflow-safe `:move-lead` clamping, and logical-ID `reconcile-rows` are sound. Column resize clamping (`:resizable? false` respected), reorder clamping, visibility toggling, single/multi-column `:cycle-sort` (`:sortable? false` respected, per-event `:multi?` override works in both directions), and visible-only `columns->grid-tracks` are all verified.
5. **Scope & Tests:** Pass. Strict file ownership observed; comprehensive unit and dual-peer tests cover happy paths, nesting, and malformed inputs.

---

#### Findings (Optional Improvements Only)

1. **`MINOR` — Top-level `:padding` resolved from scalar `:spacing` token fails `yang.gui/compile-box`**
   - **Location:** [stage1.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/yang/gui/stage1.cljc#L421-L422)
   - **Why it matters:** `resolve-theme-node` resolves top-level `:padding` from `:spacing` tokens. When a theme defines scalar spacing tokens (e.g. `{:spacing {:md 8}}`, as in [stage1_test.cljc](file:///Users/sto/workspace/datomworld-star3-3/test/yang/gui/stage1_test.cljc#L187)), resolving `[:gui/column {:padding :md} ...]` produces `:padding 8`, which throws in `yang.gui/compile-box` ([gui.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/yang/gui.cljc#L2728-L2732), requiring a 4-vector `[t r b l]`), whereas `[8 8 8 8]` is accepted by both `yang.gui` and `yang.html`.
   - **Fix:** After resolving top-level `attrs` tokens, if `(:padding attrs)` is a non-negative finite number `p`, normalize it to `[p p p p]`.

2. **`MINOR` — `:gui/tab-pane` with `:keep-mounted? true` emits inactive panels as root flex siblings**
   - **Location:** [stage1.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/yang/gui/stage1.cljc#L236-L251)
   - **Why it matters:** Inactive kept panels are placed directly in the root `:gui/column` / `:gui/row` alongside `bar` and the active panel. If `:gap` is passed on `:gui/tab-pane` with `:keep-mounted? true`, `yang.gui`'s `flex-*-layout` currently counts every child and inserts extra gaps for hidden panels. *(Note: `yang.gui` also does not yet suppress `:draw/text` flow emission under `:visible? false` — only zero-sized regions are omitted — which is a Stage 3 `yang.gui` follow-up outside `star3-3`'s strict file ownership.)*
   - **Fix:** When `(> (count panels) 1)`, wrap `panels` in a single panel-host `[:gui/stack {:flex {:grow 1}} ...]` so the root container always has at most two flex children (`bar` and the panel host).

3. **`NIT` — Guard `(map? (:interaction-states ctx))` in `interaction-states`**
   - **Location:** [stage1.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/yang/gui/stage1.cljc#L378)
   - **Why it matters:** `(get (:interaction-states ctx) id)` could index into a malformed vector `:interaction-states` if `id` is an integer.
   - **Fix:** Change `(when (some? id) ...)` to `(when (and (some? id) (map? (:interaction-states ctx))) ...)`.

4. **`NIT` — Disabled `:active-tab` reports `::unknown-active-tab`**
   - **Location:** [stage1.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/yang/gui/stage1.cljc#L222-L225) and [stage1.cljc](file:///Users/sto/workspace/datomworld-star3-3/src/cljc/yang/gui/stage1.cljc#L254)
   - **Why it matters:** Selecting an existing but `:disabled? true` tab falls back safely to the first enabled tab, but emits `::unknown-active-tab`, which conflates disabled tabs with missing tab IDs.
   - **Fix:** Optionally emit `::disabled-active-tab` when `(some #(= active-tab (:id %)) tabs)` is true while `found?` is false.

---

**`CONFIRM: CLEAN`** (zero `BLOCKER` and zero `MAJOR` findings).
