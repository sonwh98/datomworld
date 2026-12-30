**CONFIRM: CLEAN**

Both span endpoints now use `snap-coord` and reuse the shared pixel table. The same in-memory mutation from R2 triggered 28 signed `:x` assertions, confirming that the tests catch the regression.

The JVM lowering suite passed 12 tests and 1,108 assertions. The existing Node build passed 68 tests and 3,514 assertions. `git diff --check` passed. No files were edited.