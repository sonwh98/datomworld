# VM store-write audit allowlist findings

- Fresh worktree: `/home/sto/ci/vm-allowlist-work/vm-store-write-allowlist`, based on fetched `origin/master` at `b05a5a9f0427f87773ae6bef7a8c6f4266377be0`.
- Baseline `clojure -M:test -n yin.vm.store-write-audit-test`: 3 tests, 129 assertions, 1 failure, 0 errors. The source map contained `src/cljc/dao/postgraphics/lowering.cljc` `{["segment" :map] 2}` missing from the allowlist.
- Added that entry and the W5 reason: `segment` constructs postgraphics lowering state, with color and depth attachment `:store` operations. The subsequent exact-map equality passes with that single addition, establishing that no other map differences remain.
- Verification: `clojure -M:test -n yin.vm.store-write-audit-test` passed twice in separate JVMs, each 3 tests, 129 assertions, 0 failures, 0 errors. `clojure -M:kondo --lint test/yin/vm/store_write_audit_test.clj`: 0 errors, 0 warnings. `git diff --check` passed.
- Commit `63fef7fe` on `fix/vm-store-write-allowlist`, pushed to origin. Commit changes only `test/yin/vm/store_write_audit_test.clj`. No merge performed.
