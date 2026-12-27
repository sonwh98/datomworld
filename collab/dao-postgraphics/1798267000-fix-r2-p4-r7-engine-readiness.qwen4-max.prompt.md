I ran `clojure -M:test -n dao.engine-test` on your Track 3 edits in `/Users/sto/workspace/datomworld-p4-r7-readiness`. 19 of 22 tests (448/453 assertions) ALREADY passed! Only 3 tiny issues remain:

1. **`gap-halt-checkpoint-replay-and-d6-retention-pruning` (`engine_test.cljc:426`) and `r2-regression-failed-replay-discards-provisional-publication-events` (`engine_test.cljc:865-866`)**:
   - Existing tests expect tampered replay inputs on the SAME generation to produce `{:event :dao.engine/step-rejected :reason :replay-digest-mismatch}` (not `{:event :dao.engine/refused :reason :replay-inputs-mismatch}`).
   - Fix: Only apply the cross-generation `:inputs` check when `(not= generation (:generation retained))` (leaving same-generation replay to the existing `:replay-digest-mismatch` check), OR on cross-generation input mismatch emit `:dao.engine/step-rejected` / `:replay-inputs-mismatch` without breaking same-generation `:replay-digest-mismatch`.
2. **`r7-regression-replay-inputs-must-match-across-generations` (`engine_test.cljc:1249`)**:
   - Visual-mode backend switch (`:cpu` -> `:wgpu` with slightly different float output) produces a different digest (`c41b...` vs `6686...`) when replayed with valid matching inputs — assert that `s-ok` succeeded and updated/preserved `:inputs` rather than expecting bit-exact CPU==visual digest equality (or pass matching CPU values in the test).
3. **`r7-integration-compile-enqueue-schedule-turn-mock-execution` (`engine_test.cljc:1441`)**:
   - `java.lang.UnsupportedOperationException: nth not supported on this type: PersistentArrayMap` at `engine_test.cljc:1441` — `mock/execute` returns a map `{:device ... :facts ...}` (not a vector `[device facts]`), so destructure `{:keys [device facts]}` instead of `[device facts]`!

Fix these 3 spots cleanly (do NOT commit/merge/push) and report exact file/line changes.
