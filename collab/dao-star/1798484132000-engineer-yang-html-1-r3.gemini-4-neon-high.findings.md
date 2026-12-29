```text
Completed-GMT: 2026-12-28 19:00:19 GMT
Completed-Local: 2026-12-29 02:00:19 +07
Coding-Agent: agy
Session-ID: pending
```

All 8 remaining R2 review items have been resolved in [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc) with targeted regression tests in [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc).

### Item-by-Item Mapping (R3 Items 1–8)

1. **Row identity:**
   - Qualified `:row/identity :index` row identities in `extract-row-identity` with the container's stable identity (`[:row-index container-id index]`) so sibling index-keyed lists never emit identical DOM IDs or action targets ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1486-L1522)).
   - Keyed `<tr>` table row wrappers via `:explicit-dom-id` strictly from logical `:row/id` (`id="dao-row-..."`), independent of any distinct `:node-id` dispatch target ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1538-L1562)).
   - Added regression test for two sibling `:row/identity :index` lists and a table row with distinct `:row/id` vs `:node-id`.
2. **Scoped traversal:**
   - Updated `tab-step` so calling without an explicit scope derives the active traversal pool from the current node's `:focus/cycle-root` or `:focus/scope` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L886-L905)).
   - Updated `scan-structural-traps` to traverse `(seq? node)` children along the exact same `(conj path idx)` paths used by `render-node` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L748-L761)).
   - Added regression tests for unscoped `tab-step` on interleaved `:left`/`:right` scopes (`A -> C`, not `B`) and traps nested inside sequence children.
3. **Declarative focus patches:**
   - Filtered `effective-focus-id` against the eligible candidates inside `(scoped-focus-order focus-model)` before emitting `data-dao-focus-target` and `daoFocusId`, preventing out-of-trap focus publication ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1980-L2006)).
   - Always emit explicit clear values in `:signals` (`"daoFocusId"` → `nil`, `"daoFocusOrder"` → `[]`, `"daoActiveTrap"` → `nil`) so Datastar merge patches never retain stale values.
   - Added regression tests for explicit clear signals and out-of-trap focus filtering.
4. **Virtual window & extent index:**
   - Replaced linear chunk scans in `build-extent-index`, `update-extent-index`, `extent-index-get`, `extent-index-offset`, and `extent-index-find` with an immutable O(log N) balanced persistent chunk tree ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L557-L716)).
   - Clamped scroll offset to `[0, max-scroll]` *before* computing `first-visible`/`last-visible` in `compute-virtual-window` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1140-L1225)).
   - Added recursive `merge-signals` across all container/sibling merges so sibling virtualized views preserve all entries in `daoScrollCorrections`.
   - Added regression tests verifying 100px list + 40px viewport at offset `100 -> 60` renders visible rows `[3, 4]`, O(log N) tree offset/find equivalence on 5,000 rows, and sibling `daoScrollCorrections` preservation.
5. **Editor observation binding:**
   - Replaced lowercased attribute-name binding `data-bind:<key>` with case-preserving `data-bind="<signal-key>"` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1420-L1424)), matching `:signals` and `data-dao-value-signal` verbatim.
   - Added regression assertion verifying parsed `data-bind` equals `data-dao-value-signal` and resolves directly in `:signals`.
6. **Native pseudo-class cascade:**
   - Partitioned validated node declarations in `build-common-attrs` so base values of pseudo-controlled CSS properties emit in the scoped stylesheet base rule (`#<dom-id> { ... }`) ahead of `#<dom-id>:hover` / `:focus-visible` / `:active` / `:disabled` rather than inline `style="..."`, while keeping reserved structural declarations inline and authoritative ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1295-L1330)).
   - Added regression assertions verifying base fill appears in `#<dom-id> { ... }` before `#<dom-id>:hover { ... }` and is omitted from inline `style="..."`.
7. **Required surface fallback:**
   - Added `resolve-validated-contributor` to validate contributor payloads (`:hiccup`, `:canvas`, `:svg`, `:summary-table`) *before* selecting a contributor branch, routing invalid/empty descriptors through the fallback + `:realization :required` diagnostic path with `:yang.html/invalid-surface-contributor` ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1760-L1835)).
   - Added regression test for a required surface with `{:mode :hiccup}` and missing tree.
8. **Total rendering:**
   - Guarded `:gui/style :elevation :offset` against scalar values before destructuring, validated `:extent-index` `:count` (and structure) before numeric comparisons (emitting `:yang.html/invalid-extent-index`), and guarded `:interaction-states` entries against scalars before set conversion (emitting `:yang.html/invalid-interaction-states`).
   - Added regression tests for all three malformed shapes in `negative-contract-and-portable-regex-test`.

### Verification Outputs

- `clojure -M:test -n yang.html-test`:
```text
Running tests in #{"test"}

Testing yang.html-test

Ran 12 tests containing 352 assertions.
0 failures, 0 errors.
```
- `git diff --check`: exited `0` (clean).
- Modified/created code files remain strictly bounded to `src/cljc/yang/html.cljc`, `test/yang/html_test.cljc`, and `src/dev/subsystems.edn`.
