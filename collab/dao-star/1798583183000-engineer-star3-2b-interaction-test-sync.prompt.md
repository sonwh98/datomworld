# Reconciliation Prompt: `star3-2b` — Align with Newly-Green `test/dao/gui/interaction_test.cljc` on `master`

`master` (`ebe0e3bed` → `f251224f8`) has been merged into this worktree (`/Users/sto/workspace/datomworld-star3-2b`). A sibling seat fixed the previously-broken `test/dao/gui/interaction_test.cljc` on `master` (45 tests / 373 assertions, 0 failures).

When running `clojure -M:test -n dao.gui.interaction-test` against `star3-2b`, **15 failures** appeared across two causes:

1. **14 of 15 failures — JVM `Long` vs `Double` exact `=` in `test/dao/gui/interaction_test.cljc`:**
   - `lowers-shaped-and-themed-widgets` (`interaction_test.cljc:518, 520`): `[:translate 4 1]` vs `[:translate 4 1.0]`, `[24 1 1 20]` vs `[24 1.0 1 20]`
   - `spatial-surface-children-use-loose-constraints` (`interaction_test.cljc:777`): `[[21 3] [6 8]]` vs `[[21.0 3.0] [6 8]]`
   - `aspect-ratio-controls-layout-size` (`interaction_test.cljc:349`): `[[0 20.0] [8 6]]` vs `[[0.0 20.0] [8 6]]`, etc.
   - `constrained-layouts` (`interaction_test.cljc:303, 306, 308, 312`): `[[0 2.0] [20 10]]` vs `[[0.0 2.0] [20.0 10]]`, etc.
   - Because `dao.gui.layout` (`hpack`/`vpack`/`round-1e-6`) emits canonical `double`s, align `interaction_test.cljc` (or normalize expected values to canonical `double`s / numeric equality `==`) without weakening any geometric assertion. Ensure the fix works across JVM, CLJS, Jolt, and ClojureDart.

2. **1 of 15 failures — Grid `[:minmax [:px 7] [:fr 1]]` (`interaction_test.cljc:314`):**
   - `[:gui/grid {:width 101 :gap 2 :columns [[:px 10] :auto [:minmax [:px 7] [:fr 1]] [:fr 2]]} tile tile tile tile]`
   - Old pre-TeX expectation: `[[[0 0] [10 10]] [[12 0] [20 10]] [[34 0] [35.0 10]] [[71.0 0] [30.0 10]]]`
   - Current `star3-2b` (`allocate-tracks`): `([[0 0] [10.0 10]] [[12.0 0.0] [20.0 10]] [[34.0 0.0] [21.666667 10]] [[57.666667 0.0] [43.333333 10]])`
   - Check `docs/design/dao.gui.v2.md` and `docs/design/dao.star.v3.md` for `[:minmax [:px 7] [:fr 1]]` track sizing semantics:
     - In CSS Grid & `allocate-tracks`, `minmax(7px, 1fr)` + `2fr` over `65px` remaining space (`101 - 6 gaps - 10 - 20 = 65`) allocates `max(7, 65 * 1/3) = 21.666667` and `65 * 2/3 = 43.333333`.
     - Verify whether `21.666667` / `43.333333` is the spec-authoritative CSS Grid / TeX track behavior (and update `interaction_test.cljc:314` with a clear comment) OR if the spec specifies intrinsic base (`35.0` / `30.0`).

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.interaction-test -n dao.gui.layout-lowering-test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test -n dao.gui.runtime-test -n dao.gui.event.star3-1-policy-test -n dao.star.wgpu-ui-stream-test` — ALL must pass with **0 failures, 0 errors**.
2. Run `git diff --check` (exit 0).
3. Keep changes strictly bounded to `test/dao/gui/interaction_test.cljc` (and `src/cljc/dao/gui/layout.cljc` / `src/cljc/yang/gui.cljc` only if genuinely required by spec).
4. Report exact test counts and explain the `interaction_test.cljc:314` spec check.
