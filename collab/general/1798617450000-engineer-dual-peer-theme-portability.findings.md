# Dual-peer theme portability

Base: freshly fetched origin/master c1911c023e56453d93ff7ede9839caf1aa909972; the existing worktree was at that exact commit (not a fresh clone). Before changes, JVM `clojure -M:test -n dao.star.dual-peer-test` passed 7 tests / 94 assertions. Node `node target/node-tests.js --test=dao.star.dual-peer-test` reproduced the reported three errors, 7 tests / 64 assertions. The Node bundle was compiled from this checkout after `bb deps:npm` and `bb gen:antlr`.

The source theme contains fractional literals. Compiling the app turns the literals into addressed Jing float64 values; on JS those are explicit float carriers, not host numbers. The VM publishes the carrier in the UI snapshot. `dao.star.ui` delegates leaf admission to `dao.stream.codec/portable-value?`, whose portable domain accepts finite bounded host numbers, but not the carrier. JVM float64 is a host double, explaining the discrepancy. The numeric predicate is correct; accepting an arbitrary carrier in that validator would not produce a portable stream value.

The app now calls `data/float-value` on the three float literals when constructing the snapshot, converting them to host numbers at publication. The test asserts the published palette values; existing composition and replay checks remain intact. Kondo's existing unresolved namespace warning on the intentionally symbolic Python case is locally suppressed, and unused test refers removed.

Verification after the fix:

- Node dual-peer twice: each 7 tests / 95 assertions, 0 failures / 0 errors.
- JVM dual-peer: 7 tests / 95 assertions, 0 failures / 0 errors.
- JVM `dao.star.wgpu-ui-stream-test` and `dao.stream.codec-test`: combined 21 tests / 628 assertions, 0 failures / 0 errors.
- Node `dao.star.wgpu-ui-stream-test`: 12 tests / 387 assertions, 0 failures / 0 errors.
- `clojure -M:kondo --lint src/cljc/dao/star/dual_peer.cljc test/dao/star/dual_peer_test.cljc`: 0 errors / 0 warnings.
- Node `dao.stream.codec-test`: 9 tests / 241 assertions, 0 failures / 0 errors.
