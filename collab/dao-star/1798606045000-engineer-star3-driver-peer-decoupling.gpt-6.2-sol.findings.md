Implemented pluggable Mode 1 peers in [dao.star.driver](/Users/sto/workspace/datomworld-star3-driver/src/cljc/dao/star/driver.cljc:83). GPU and HTML/SSE peers share one admitted snapshot and occurrence ID from a single VM step. Publication waits for the consumption fact to be accepted under a live lineage lease. Subscribe and stale requests replay the latest snapshot without resuming the VM. Legacy SSE callers retain their existing API.

| Verification | Tests | Assertions | Failures | Errors |
|---|---:|---:|---:|---:|
| Requested JVM command | 29 | 589 | 0 | 0 |
| Full `dao.star` JVM suite | 92 | 1,376 | 0 | 0 |
| Jolt peer suite | 5 | 49 | 0 | 0 |
| Cart demo, both baseline and updated driver | 43 | 595 | 280 | 1 |

`dao.star.cart-test` is absent from this checkout. The separate cart demo reproduced the same missing-image failures on the original driver. Jolt passed from a temporary project using an existing native library because this worktree lacks the build artifact. The worktree’s `.jolt` cache is unchanged, and `git diff --check` passed.

- **Completed-GMT** 2026-12-30 04:58:24 GMT
- **Completed-Local** 2026-12-30 11:58:24 +0700
- **Coding-Agent** codex
- **Session-ID** `01a2c547-1284-7762-b470-feabb70c74a5`