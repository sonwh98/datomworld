Fixed. Both `lower-styled-runs` result maps now preserve `:id`, consistent with `:vector/shape` and `:ui/group`.

## Exact change

**`src/cljc/yang/postgraphics/wgpu/ui.cljc`** (3730 → 3732 lines) — two map entries added inside `lower-styled-runs`:

- **Line 2911**: `:approximate` result map — added `:id (:id node)` (between `:status` and `:kind`)
- **Line 3084**: `:ok` result map — added `:id (:id node)` (between `:status` and `:kind`)

Unconditional `:id (:id node)` matches the sibling branches exactly (shape/group embed `:id` the same way, nil when absent). The paragraph branch of `lower-ui-node*` passes the map through unchanged, so `:id` now flows into group `:children` — `(mapv :id (:children card-res))` yields `[:panel :label :action]`.

## Why nothing else moves

- `lower-styled-runs` has exactly one caller (the `:text/paragraph` branch, line 3392); no test asserts whole-map equality on paragraph results — the styled-runs and p4-r4 tests check individual keys (`:kind`, `:runs`, `:vertices`, `:opacity`, …), all unaffected.
- `:id` is a keyword/nil → `world/normalize` handles it; digest determinism and the reuse/stale-prefix tests are unaffected (same input still digests identically; those scenes use shapes).
- Map-entry-only edit: no paren-count change, no new requires, no reader conditionals touched. Only the 4 scope files remain modified; no commits/merges/pushes.

## Verification status

I still have no shell in this session (`run_shell_command`/`monitor` turned off), so I could not re-run the suite myself — the change is verified by re-reading both edited regions and tracing every paragraph-result consumer. Please re-run:

```
clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n yang.postgraphics.dependency-test
```

Expected: 44 tests, 1,924/1,924 assertions. The kondo/cljstyle commands from the previous handback still apply (this edit adds no lint-sensitive constructs).
