# Dual peer Dart member collision

Base: origin/master c1911c023e56453d93ff7ede9839caf1aa909972. Branch: fix/dual-peer-values-collision.

`LocalLog` was a defrecord with a `values` field. ClojureDart emits its records as Dart Map implementations, whose generated `get values` conflicts with that field. Before the fix, `clojure -M:clojuredart:cljd compile dao.star.dual-peer-test` returned 0, but `dart analyze lib/cljd-out/dao/star/dual-peer.dart` returned 3 with `duplicate_definition`: `final values;` at line 44 and `get values` at line 423. Lines vary between generated versions. Renamed the internal field and update key to `log-items`; positional construction and stream behavior remain unchanged. After focused generation: `final log_items;` line 44, `get values` line 423; after the full compile they appear at lines 87 and 466. An intermediate `entries` name also collided with Map's generated getter and was discarded.

Verification:

- Focused final compile through each `bb src/dev/cljd_agg.clj --only dao.star.dual-peer-test` run: rc=0 twice; each run 7 tests passed.
- `clojure -M:test -n dao.star.dual-peer-test`: rc=0, 7 tests, 94 assertions, 0 failures/errors.
- `bb src/dev/cljd_agg.clj --no-run`: rc=0; full test namespace compile and shard emission, 375 generated test files. It reported no generated tests for dao.data.sorted-user-type-test, yang.typescript.antlr.source-call-test, and yin.repl.php-parser-test.
- `clj -M:kondo --lint src/cljc/dao/star/dual_peer.cljc`: rc=2, 0 errors and one pre-existing warning at line 114 (`Unresolved namespace py` in embedded source). The base source exhibits the same warning. This is not a clean lint exit.
- `dart analyze lib/cljd-out test/cljd-out`: rc=3, 137,147 issues, including missing test import URIs; zero `duplicate_definition` diagnostics. This is not an analyzer-clean tree.
- Generated-tree field/getter sweep: 813 files, 2,086 class sections; zero matching `final` fields and getters for `values`, `entries`, `iterator`, `isEmpty`, `length`, `first`, `last`. This is a textual check, not proof against other kinds of collision.

The separate `fix/dual-peer-theme-portability` round addresses a different defect in this namespace; coordinate the merge of both changes. This branch does not merge master.
