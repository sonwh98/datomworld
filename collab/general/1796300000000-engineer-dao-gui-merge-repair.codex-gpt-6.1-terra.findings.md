# dao.gui merge repair findings

Base: origin/master e45aa677. Branch: fix/dao-gui-merge-repair. The owner expanded the source boundary to include `src/cljc/dao/postgraphics/lowering.cljc`. No test file was edited.

## Attribution and repair

Tree comparison of merge a3edba42 with feature parent cff2fef7 confirms the merge discarded `presented-region` and `clip-screen-rect` in `dao.postgraphics.lowering`. The former projected clipped screen bounds, affine quad and local size, precedence-based region paint order, node ID, interaction path and intersected touch action. The latter normalized clip maps to `:clip/bounds`; its use was dropped from scissor and draw clip handling as well as geometry projection. The merge retained the first parent's older `:meta/region` report. Current master retained this regression: `git diff a3edba42 e45aa677 -- src/cljc/dao/postgraphics/lowering.cljc` is empty. This is tree-comparison attribution, not a bisect. The feature parent and merge have identical `test/dao/gui/interaction_test.cljc` contents.

Restored those feature-parent functions and their consumers, preserving the retained target-aware viewport, clip resolution on target transitions, and persistent render-target changes. Existing metadata, screen rectangle, op index, paint order and interaction path remain in the geometry report. Draw clip vectors and scissors again receive bounds rather than affine clip maps.

## Verification

- JVM `clojure -M:test -n dao.gui.interaction-test`, two fresh JVM processes: each 18 tests, 186 assertions, 0 failures, 0 errors.
- Node: compiled shadow test bundle with `:autorun false` and namespace regex restricted to `dao.gui.interaction-test`; ran `node target/node-tests.js --test=dao.gui.interaction-test`. Repeated after deleting `.shadow-cljs/builds/test` and the bundle, rebuilding 78 files each time. Each run: 18 tests, 186 assertions, 0 failures, 0 errors.
- `bb test:sub:clj dao.gui`: 16 namespaces, 290 tests, 0 failures (fast tier).
- JVM `dao.postgraphics.lowering-test`: 26 tests, 44 assertions, 0 failures, 0 errors; `dao.postgraphics.lowering-ordered-segments-test`: 6 tests, 26 assertions, 0 failures, 0 errors.
- `clojure -M:kondo --lint src/cljc/dao/postgraphics/lowering.cljc`: 0 errors, 0 warnings. `git diff --check` clean.
