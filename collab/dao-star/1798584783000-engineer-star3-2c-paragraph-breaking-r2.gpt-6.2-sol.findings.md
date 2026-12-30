Fixed all six R2 findings in [paragraph.cljc](/Users/sto/workspace/datomworld-star3-2c/src/cljc/dao/gui/layout/paragraph.cljc) and added regressions in [layout_paragraph_test.cljc](/Users/sto/workspace/datomworld-star3-2c/test/dao/gui/layout_paragraph_test.cljc).

1. Incremental reflow revalidates the frozen boundary, reflows zero-width breaks at the edit offset, and terminates when the item stream shrinks.
2. Ragged and centered lines preserve natural glue widths. DP scores non-final slack against a finite allowance of half the line measure.
3. Consecutive newlines produce distinct empty caret ranges.
4. Suffix resynchronization checks the trailing newline before reusing old lines.
5. Invalid options and non-map items return structured diagnostics.
6. Missing shaping bindings return a capability diagnostic, and rounding normalizes negative zero.

JVM and Jolt each passed **14 tests and 829 assertions**, with **0 failures and 0 errors**. `git diff --check` exited 0. No untracked `.jolt/` changes remain.

**Completed-GMT** 2026-12-29 22:55:45 GMT  
**Completed-Local** 2026-12-30 05:55:45 +07  
**Coding-Agent** Codex