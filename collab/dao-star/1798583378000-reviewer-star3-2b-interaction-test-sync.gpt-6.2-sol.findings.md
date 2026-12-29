- `num=` uses pure, portable `.cljc` operations. It compares numeric leaves exactly with `==` and preserves sequence lengths, element order, map keys, and nonnumeric values. The geometry assertions retain zero tolerance. [Test helper](/Users/sto/workspace/datomworld-star3-2b/test/dao/gui/interaction_test.cljc:289)
- The grid expectation matches §3.1. Fixed and auto tracks plus gaps leave 65 units. The 7-unit minimum does not bind, so the `1fr` and `2fr` tracks receive `21.666667` and `43.333333` after canonical rounding. [Grid fixture](/Users/sto/workspace/datomworld-star3-2b/test/dao/gui/interaction_test.cljc:329) · [Layout spec](/Users/sto/workspace/datomworld-star3-2b/docs/design/dao.gui.v2.md:145)

Only `test/dao/gui/interaction_test.cljc` changed. My JVM rerun passed **177 tests and 2,451 assertions**, and `git diff --check` passed. The other runtimes were reviewed statically.

**CONFIRM: CLEAN**