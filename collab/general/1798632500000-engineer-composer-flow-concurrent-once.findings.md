# Composer flow concurrent submissions findings

Base: origin/master `a48b823878a9285e5529054e493487e254fd03ed`, fetched before work. Clean clone used for baseline. The initially isolated JVM namespace run passed twice (55 tests, 1,188 assertions each). Under simultaneous JVM load, the single concurrent test reproduced the reported four failures both at current master (201 expected, 200 executed and distinct) and at `002f6c23` (201 expected, 198 executed and distinct). The composer-flow implementation and this test are unchanged between these commits; no intervening fix for this symptom was identified. A green isolated run does not rule out the intermittent failure.

The composer documents a retryable `:busy` refusal when its slot is occupied. The test retried up to 100,000 times in a tight loop, so contention or descheduling could exhaust that iteration budget before a slot became available. The matching execution and distinct counts provide no evidence of duplicate execution. The test now paces retries with a 1 ms sleep and bounds each submission by a 30-second monotonic deadline, retaining all status, execution count, uniqueness, and state assertions. No production contract or assertions changed. Removed an existing unused test binding to make the touched namespace lint clean.

Verification on jupiter:

- Before the fix, clean current-tip clone: composer-flow namespace twice, 55 tests / 1,188 assertions / 0 failures each. Concurrent focused runs on current tip and `002f6c23`: 4 failures each as described above.
- After the fix: composer-flow namespace twice, 55 tests / 1,188 assertions / 0 failures each. Two simultaneous focused JVM runs: 1 test / 7 assertions / 0 failures each.
- `clojure -M:kondo --lint test/yang/postgraphics/composer_flow_test.cljc`: 0 errors, 0 warnings (baseline had one unused-binding warning).
- Current-tip `dao.nao.wgpu.dependency-test`: 1 test / 101 assertions / 1 failure. The ClojureScript source closure includes forbidden `dao.gui`, `dao.postgraphics`, and `yang` namespaces. This is not covered by the layout golden re-pin; `src/cljs/dao/nao/wgpu/web_ui.cljs` changed after the old tip. The exact offending edge has not been investigated here.
- Current-tip `dao.gui.layout-integration-test`: 15 tests / 550 assertions / 0 failures, including the golden test re-pinned by `41714d33`.
- Node: `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:autorun false}'` succeeded (910 files, five warnings in other test namespaces); `node target/node-tests.js --test=yang.postgraphics.composer-flow-test` passed 55 tests / 1,177 assertions / 0 failures. The concurrent thread test is JVM-only.
