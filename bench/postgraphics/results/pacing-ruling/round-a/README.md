# Round A — superseded by the records one level up

Eight records captured 2026-12-15 19:11–19:28 UTC with a driver revision that
predates two later edits, so their embedded `:source-sha256` values do not match
the drivers in the tree:

- `p0_common.cljc` `1fe4901fdf4335a27978eb8bcb205434b422737883d341cf28a631c765335e0e`
  (final: `190edbfb3940a9a5cfd9ec2f29d704e7b648521314a0d23d1272593705ce83b7`)
- `p0_sparse.cljc` `c0c02a6e662dbc498d70fc302a57456bbf9a0ce5db3ec74d05de7666caf83b6f`
  (final: `370889e94dc44ce53d592c053348eaa8bd8db2b26cb47fce652d33d670491ce2`)

What changed afterwards: `write-results!` no longer throws when the GC
observer answers `:unmeasured` (the JVM lane; round A's `sparse-clj-spin.log`
is that failure, written after its EDN), and the Sparse record now carries
per-phase percentiles. Neither changes a CLJS or Jolt timing path.

The full set was captured again with the final drivers (round B, one level up).
Round A is kept for variance only: its numbers are not an anchor and no gate
reads them. Host load was 2.9–7.7 on 8 cores throughout (`load.txt`).

| Record | Work p50 / p95 / p99 (ms) | Deadline misses raw = boundary + adjusted |
| --- | --- | --- |
| `sparse-jolt-spin` | 2.847000 / 3.884000 / 6.594000 | 112 = 2 + 110 |
| `sparse-jolt-sleep` | 3.414000 / 4.202000 / 9.643000 | 225 = 1 + 224 |
| `game-jolt-spin` | 3.486000 / 4.190000 / 12.226000 | 262 = 2 + 260 |
| `sparse-cljs-spin` | 0.886667 / 1.304750 / 2.469500 | 24 = 0 + 24 |
| `sparse-cljs-sleep` | 1.193875 / 1.986083 / 4.914084 | 95 = 0 + 95 |
| `game-cljs-spin` | 1.495166 / 1.667833 / 2.419291 | 34 = 0 + 34 |
| `game-cljs-sleep` | 1.785458 / 2.169625 / 4.784625 | 95 = 1 + 94 |
| `sparse-clj-spin` | 0.610833 / 1.016667 / 2.655917 | 54 = 0 + 54 |
