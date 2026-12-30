# Web feature image rejection investigation

Baseline: origin/master c1911c023e56453d93ff7ede9839caf1aa909972, jupiter.
The nightly log reports the two asserted failures and a separate browser readback failure.

`check-target-source!` interprets a keyword other than `:image/placeholder` as a target ID if it is not in the resource cache, or if it names a target. Unknown target IDs are rejected with `:validation-failure` before resource resolution. Commit 00fd21d1 introduced that interpretation in the v4 lowering; 7e3edcb1 extended it to persistent targets. The feature test arrived later in bf03eb18. The v7 failure contract requires unknown persistent target IDs to fail validation. The WebGPU documentation now explicitly describes keyword disambiguation; the test expects validation failure for the two unknown target IDs. The existing unresolved string-resource test retains the `:unloadable-image` contract. No production behavior changed.

Verification on jupiter:
- Fresh clone of c1911c02, fresh shadow `:test` compile and `node target/node-tests.js --test=dao.postgraphics.web.feature-test`: 7 tests, 20 assertions, 2 failures, both the reported mismatch.
- Two independent fresh shadow test compiles with the corrected test: focused namespace each 7 tests, 20 assertions, 0 failures/errors. Builds emitted two unrelated warnings in dao.host.conformance-test and yang.typescript-callsite-test.
- `bb test:sub:clj dao.postgraphics`, twice in separate worktrees: each 25 namespaces, 482 tests, 0 failures/errors. The web namespace is CLJS-only; this is its shared JVM subsystem equivalent.
- `clojure -M:kondo --lint test/dao.postgraphics/web/feature_test.cljs`: 0 errors, 0 warnings. `git diff --check` clean.
- The host has no system Chrome. A local Chromium initially failed WebGPU evaluation without an adapter; using `--use-angle=swiftshader --enable-unsafe-swiftshader` passed `dao.postgraphics.web.p1-mesh-test` (1 test, 39 assertions).
- Full Node shard: twice, each from an independently fresh compiled bundle, selected using the nightly shard namespace list and run with local Chromium/SwiftShader: 527 tests, 5,820 assertions, 0 failures/errors each. Logs: `/tmp/web-feature-node-shard-swift-1.log` and `/tmp/web-feature-node-shard-swift-2.log`. The original no-SwiftShader attempts were stopped after their browser failure to free resources for these runs.
