`clojure -M:test -n dao.engine-test` passed **531 / 532 assertions!** Only 1 line failed at `test/dao/engine_test.cljc:1674`:
`expected: (some? (mock-fact traces1 :dao.nao.wgpu/readback-failed))`
`actual: (not (some? nil))`
Check what event `dao.nao.wgpu.mock/execute` actually emits when given `{rb-request {:submit :reject}}` (read `src/cljc/dao/nao/wgpu/mock.cljc` or `boundary.cljc`) and update lines 1674–1676 (and the `:status` passed to `engine/apply-result-fact` at line 1682 if needed) to match the actual mock event! Do NOT commit/merge/push. Report the exact change.
