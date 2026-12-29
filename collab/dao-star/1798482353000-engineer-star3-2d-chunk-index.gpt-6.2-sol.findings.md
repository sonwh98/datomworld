Completed-GMT: 2026-12-28 18:33:06 GMT  
Completed-Local: 2026-12-29 01:33:06 Asia/Ho_Chi_Minh (+07)  
Coding-Agent: codex  
Session-ID: 01a2bde8-2d7d-7553-9860-fbc67bc9f514

Implemented the persistent extent index in [index.cljc](/Users/sto/workspace/datomworld-star3-2d/src/cljc/dao/gui/layout/index.cljc). It uses integer micro-unit sums, bounded chunks, constant-time fixed-extent lookup, and seek-once window traversal. It also supports persistent replacements, explicitly tagged estimates, and stable-row anchor correction.

The [Gate G6 tests](/Users/sto/workspace/datomworld-star3-2d/test/dao/gui/layout_index_test.cljc) verified one cold construction per dataset, zero full-dataset scans during warm queries, logarithmic lookup and replacement, and exact agreement with the randomized prefix-sum oracle. Runtime verification was JVM-only.

### Pinned JVM timing

Apple M1 Pro, 8 cores, 16 GB, macOS 26.7.3, Clojure 1.12.4 on OpenJDK 17.0.18 arm64, running from source with G1 GC and a fixed 256 MiB heap. The benchmark used 100,000 rows with extents of 16–31 units, a 480-unit viewport showing 20–22 rows, and four overscan rows per side. Each warm operation had 20,000 warm-up iterations and 10,000 timed samples.

| Index operation | Cold build | Warm p50 | Warm p95 |
|---|---:|---:|---:|
| Build or rebuild from supplied extents | 63.022875 ms | | |
| Scroll window | | 0.009917 ms | 0.029625 ms |
| Replace one extent | | 0.002459 ms | 0.006583 ms |

The window p95 met the 1 ms target. These timings cover index operations only. The cold build excludes preparation of the input extent vector, and the window excludes row measurement and rendering.

### Verification output

`clojure -M:test -n dao.gui.layout-index-test`

```text
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.gui.layout-index-test
G6 child reads for offset lookup, row lookup, replacement by size [[1000 [17 17 17]] [10000 [21 21 21]] [100000 [32 32 32]]]
G6 maximum warm window child and row reads across 120 queries [42 96]

Ran 7 tests containing 1180 assertions.
0 failures, 0 errors.
```

`git diff --check` exited successfully with no output. Direct whitespace checks on both new files reported no diagnostics.

`git status --short`

```text
?? collab/dao-star/1798482353000-engineer-star3-2d-chunk-index.gpt-6.2-sol.stdout.log
?? collab/dao-star/1798482353000-engineer-star3-2d-chunk-index.prompt.md
?? src/cljc/dao/gui/layout/index.cljc
?? test/dao/gui/layout_index_test.cljc
```
