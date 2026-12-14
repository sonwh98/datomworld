# PHP permutation corpus partition

Base: `origin/master` at `0286e22c1`. The existing ordered `perms/full` program vector is partitioned by zero-based index modulo four. Each slow var runs its assigned programs through the unchanged `run-corpus` and `engine-result` path, including fresh `run-raw`, oracle lookup, comparison and throw/refusal detection. Every shard checks the original ID frequencies are all one and equal the combined shard frequencies, and prints executed, compared, missing and mismatched totals.

Independent ID audit: 5,932 programs, 5,932 unique IDs, shard sizes 1,483 each; all frequencies one and exact frequency maps equal (rc 0).

`bb gen:antlr`: rc 0 after activating mise (initial attempt without mise: rc 127, `bb` absent from PATH). `clojure -M:kondo --lint test/yang/php/antlr/e2e_test.clj`: rc 0, 0 errors and 0 warnings. `git diff --check`: rc 0.

The full oracle file was absent in this worktree and searched local CI trees on jupiter and shiva. No claim of full oracle parity is possible without 5,932 comparisons and zero mismatches.

Verification is in progress: four separate JVM shard runs, each followed by a second fresh JVM run. No execution result or baseline-count equality is asserted until their receipts are available. Logs and exit receipts are under `target/php-corpus-partition/` in this worktree.
