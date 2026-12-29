Both R4 fixes are verified.

- **Item 4:** Only expanded memo components write intrinsic summaries. Warming the cache in a 10-unit fixed column preserves the 25-unit `:auto` width and produces the same World as a cold compile. [Cache write](/Users/sto/workspace/datomworld-star3-2b/src/cljc/yang/gui.cljc:2704) · [Regression test](/Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc:1021)
- **Item 6:** Equal `1e308` and equal `1e-320` grow weights each allocate `[10.0 10.0]` at target `20`. The mixed pair reports `:dao.gui.layout/numeric-range` through both the allocator and `yang.gui/compile`. [Regression test](/Users/sto/workspace/datomworld-star3-2b/test/dao/gui/layout_lowering_test.cljc:690)

My JVM rerun passed **82 tests and 1,466 assertions**, with zero failures or errors. `git diff --check` passed.

**CONFIRM: CLEAN**