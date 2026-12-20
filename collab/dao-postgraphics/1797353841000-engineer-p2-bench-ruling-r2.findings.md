Completed-GMT: 2026-12-15 20:48:25 GMT
Completed-Local: 2026-12-16 03:48:25 +07
Coding-Agent: glm
Session-ID: 1136223C-A295-4BE0-B803-597B534E73DB

# P2 benchmark pacing-ruling implementation — r2 findings

This completes both prompts, `1797352138-engineer-p2-bench-ruling` (r1, killed
mid-turn after its reads) and `1797353841000-…-r2`. Rulings 1–3 are implemented
under `bench/postgraphics/` and verified on the JVM, CLJS and Jolt. Nothing is
committed. The fresh Jolt Sparse UI `:spin` anchor is
`bench/postgraphics/results/pacing-ruling/sparse-jolt-spin.{edn,log}`: work p95
**3.987000 ms**, which falsifies the §9 1.5 ms bound at P0.

The ruling's Game enumeration is incomplete. Enumerated from the code and
confirmed on the raw rows, the Game boundary-successor set has **38** frames,
not 21.

Worktree `/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling`, branch
`feat/postgraphics-v11-p2-bench-ruling` at `81c9a588`. The three drivers carry
the edits uncommitted; their SHA-256 values, embedded in every new record under
`:environment :source-sha256`, are:

```text
190edbfb3940a9a5cfd9ec2f29d704e7b648521314a0d23d1272593705ce83b7  bench/postgraphics/p0_common.cljc
370889e94dc44ce53d592c053348eaa8bd8db2b26cb47fce652d33d670491ce2  bench/postgraphics/p0_sparse.cljc
8f2ead7d18ca337a861c6360ad0cc5405fece4e221ebdb52556abbeec4871326  bench/postgraphics/p0_game.cljc
956e8729486af38a69902e9d5f8ca1b30b7a3f7d748a101276328db74c40e68a  bench/postgraphics/p0_w2.cljc (untouched)
```

## Files changed

| File | +/− | What |
| --- | --- | --- |
| `bench/postgraphics/p0_common.cljc` | +37/−6 | `boundary-successor?`, `deadline-account`, `column-fn` added; `write-results!` takes `P0_RESULTS_DIR` and no longer throws on the JVM. `deadline-misses` (`:73-75`) is byte-identical. |
| `bench/postgraphics/p0_sparse.cljc` | +41/−28 | measure loop re-anchors and tags (`:81-103`); report emits the account, named columns, per-phase percentiles, `:boundary-successor-jitter-ms` (`:106-135`) |
| `bench/postgraphics/p0_game.cljc` | +33/−18 | same (`:163-206`, `:209-236`) |
| `bench/postgraphics/SPEC.md` | +175/−15 | deadline accounting, pacing regime and gate records, Jolt launch convention, JVM lane, W2 gap note restored |
| `bench/postgraphics/results/pacing-ruling/` | new, 55 files, 22 MB | round B (9 records), `round-a/` (8 records, 10 MB), environment maps, toolchain logs, `verify.log`, READMEs |

No r5 record under `results/` was rewritten (`git status` shows only the four
files above and the new directory). `p0_w2.cljc`, the three `.jolt` drivers,
`capture-env.sh`, `deps.edn` and `shadow-cljs.edn` are untouched.

## Ruling 3 — re-anchoring, tagging, dual reporting

**What the drivers do now.**

- A frame followed by untimed audit or forced-GC work is a *boundary frame*. Its
  successor's deadline is `(+ (common/now) frame-ms)`, taken after that work
  settles, instead of `(+ start frame-ms)`. Every other frame is unchanged, so a
  genuine overrun still shows in its successor's jitter.
- The successor's row carries `true` in a new `:boundary-successor?` column,
  placed one slot **before** `:jitter-ms`. The frozen predicate reads
  `(peek %)` for the jitter, so the tag cannot be appended.
- `:deadline-misses` is a map for new records:
  `{:raw :adjusted :boundary-successor-misses}`, with
  `raw = boundary-successor-misses + adjusted`. `:raw` is the unchanged
  predicate over every row. Pre-ruling records keep their scalar raw count.
- Nothing is dropped: `:jitter-ms` covers all rows,
  `:boundary-successor-jitter-ms` the tagged rows, and `:boundary-frames` lists
  boundary frames by row index.

**Boundary sets, enumerated from the code and confirmed on the rows.**

| Driver | Boundary frames | Tagged successors |
| --- | --- | --- |
| Sparse | audit at `n = 500..10000` (forced GC at 1,000/5,000/10,000 coincides): 20 | 19 |
| Game | pin digest at `f = 500..10000`, audit at `f = 501..9501`, forced GC coinciding with pin digests: 39 | 38 |

**Correction.** Ruling 3 lists the Game successors as the audit successors
502…9502 plus forced-GC successors 1,001/5,001, that is 21. That omits the
heavier half. `retain!` computes the pin's stored digest at `f ≡ 0 mod 500`,
untimed: 25–33 ms on Jolt and 5.8–7.6 ms on CLJS. Its successors are
`f = 501…9501`, and they already include 1,001 and 5,001. In the r5
`game-jolt-spin` rows all 38 start 20–29 ms late, so its split is
**58 = 38 + 20**, not the reviewer's 19 + 39 (one half) or the ruling's
enumeration (2 + 56).

**Effect on real captures.** Before the ruling every Sparse audit successor
missed, by 1.2–1.5 s on CLJS and 3.6–4.9 s on Jolt. Under `:spin` every tagged
Sparse frame now starts within 0.036 ms of its deadline, and every tagged Jolt
Game frame within 0.0037 ms.

**r5 records, derived and not rewritten** (`results/pacing-ruling/verify.log`
recounts them):

| r5 record | Pacing | Role | raw = boundary-successor + adjusted |
| --- | --- | --- | --- |
| `sparse-cljs-spin` | `:spin` | normative | 23 = 19 + 4 |
| `sparse-cljs-sleep` | `:sleep` | informational | 344 = 19 + 325 |
| `game-cljs-spin` | `:spin` | normative | 3 = 0 + 3 |
| `game-cljs-sleep` | `:sleep` | informational | 80 = 7 + 73 |
| `game-jolt-spin` | `:spin` | normative | 58 = 38 + 20 |
| `sparse-jolt` (pre-r5) | none recorded | discarded as a gate input | 151 = 19 + 132 |

## Captures

All numbers are from the EDN records. Every capture ran alone, in the order
below, on the pinned machine (MacBookPro18,3, M1 Pro, 16 GB, macOS 26.7.3,
Node v26.1.0, Chez 10.4.1, Java 21.0.2). `D` is
`bench/postgraphics/results/pacing-ruling/` from the repo root and
`results/pacing-ruling/` from `bench/postgraphics/`.

Jolt, from the repo root. The log's first line is the direct launcher's
identity gate:

```sh
. build/tools/jolt-env.sh
export JOLT_TARGET=chez
{
  "$JOLT_HOME/bin/jolt" -Srepro -M:jolt -e '(println "jolt-target: chez")'
  P0_PACING=<spin|sleep> P0_COMMAND='<the same command>' P0_RESULTS_DIR="$D" "$JOLT_HOME/bin/jolt" -Srepro -M:jolt bench/postgraphics/p0_<sparse|game>_jolt.jolt
} > "$D/<sparse|game>-jolt-<spin|sleep>.log" 2>&1
```

CLJS, from `bench/postgraphics/`:

```sh
P0_PACING=<spin|sleep> P0_RESULTS_DIR=results/pacing-ruling/ P0_COMMAND='<the same command>' \
node --expose-gc ../../target/p0-<sparse|game>.js > results/pacing-ruling/<sparse|game>-cljs-<spin|sleep>.log 2>&1
```

JVM, from the repo root (the Homebrew `clojure` wrapper runs openjdk 17 whatever
`JAVA_HOME` says, so the pinned Java 21 is called directly):

```sh
P0_PACING=spin P0_RESULTS_DIR="$D" P0_COMMAND='<the same command>' \
"$JAVA21_HOME/bin/java" -cp "$(clj -Sdeps '{:aliases {:p0 {:extra-paths ["."]}}}' -Spath -M:p0)" \
clojure.main -m bench.postgraphics.p0-sparse > "$D/sparse-clj-spin.log" 2>&1
```

### Round B — the records (2026-12-15 19:50–20:09 UTC, final drivers)

| Record | Pacing | Role | Work p50 / p95 / p99 (ms) | Start jitter p50 / p95 / max (ms) | raw = boundary-successor + adjusted |
| --- | --- | --- | --- | --- | --- |
| `sparse-jolt-spin` | `:spin` | **Jolt Sparse UI P0 anchor** | 3.017000 / **3.987000** / 10.757000 | 0.000667 / 0.004667 / 28.494667 | 218 = 0 + 218 |
| `sparse-jolt-sleep` | `:sleep` | informational | 3.394000 / 4.199000 / 9.175000 | 1.252667 / 1.360667 / 91.434667 | 210 = 0 + 210 |
| `game-jolt-spin` | `:spin` | check against the r5 anchor | 3.453000 / 3.692000 / 4.122000 | 0.000667 / 0.002667 / 21.216667 | 47 = 0 + 47 |
| `game-jolt-sleep` | `:sleep` | informational | 4.409000 / 4.780000 / 4.989000 | 1.974667 / 2.334667 / 11.146667 | 61 = 0 + 61 |
| `sparse-cljs-spin` | `:spin` | check against the r5 anchor | 0.926125 / 1.391667 / 3.823583 | 0.000584 / 0.003834 / 14.388542 | 62 = 0 + 62 |
| `sparse-cljs-sleep` | `:sleep` | informational | 1.194167 / 1.712625 / 4.051167 | 1.899876 / 3.673834 / 17.767667 | 88 = 1 + 87 |
| `game-cljs-spin` | `:spin` | check against the r5 anchor | 1.515917 / 1.746166 / 5.735625 | 0.000500 / 0.004417 / 29.278542 | 95 = 1 + 94 |
| `game-cljs-sleep` | `:sleep` | informational | 1.823167 / 2.176625 / 6.230583 | 3.242500 / 3.420167 / 18.029667 | 139 = 1 + 138 |
| `sparse-clj-spin` | `:spin` | JVM verification lane | 0.604875 / 0.833000 / 2.212750 | 0.001750 / 0.007209 / 11.452751 | 39 = 0 + 39 |

### Round A — the same set 40 minutes earlier, kept for variance

Captured before two later driver edits, so its records embed other source
hashes (`round-a/README.md` states them). When the JVM summary defect below
forced a driver change, I chose to re-capture the whole set with the final
sources rather than leave records whose hashes no longer matched the tree.
That choice was made before round B ran. The two rounds' work p95 differ by up
to 16 %.

| Record | Work p50 / p95 / p99 (ms) | raw = boundary-successor + adjusted |
| --- | --- | --- |
| `sparse-jolt-spin` | 2.847000 / 3.884000 / 6.594000 | 112 = 2 + 110 |
| `sparse-jolt-sleep` | 3.414000 / 4.202000 / 9.643000 | 225 = 1 + 224 |
| `game-jolt-spin` | 3.486000 / 4.190000 / 12.226000 | 262 = 2 + 260 |
| `sparse-cljs-spin` | 0.886667 / 1.304750 / 2.469500 | 24 = 0 + 24 |
| `sparse-cljs-sleep` | 1.193875 / 1.986083 / 4.914084 | 95 = 0 + 95 |
| `game-cljs-spin` | 1.495166 / 1.667833 / 2.419291 | 34 = 0 + 34 |
| `game-cljs-sleep` | 1.785458 / 2.169625 / 4.784625 | 95 = 1 + 94 |
| `sparse-clj-spin` | 0.610833 / 1.016667 / 2.655917 | 54 = 0 + 54 (its log is the pre-fix summary failure) |

## Ruling 2 — the Jolt Sparse UI `:spin` anchor

`sparse-jolt-spin`: measured `2026-12-15T19:50:21Z`, `:pacing :spin`,
`:command "P0_PACING=spin P0_RESULTS_DIR=bench/postgraphics/results/pacing-ruling/ \"$JOLT_HOME/bin/jolt\" -Srepro -M:jolt bench/postgraphics/p0_sparse_jolt.jolt"`,
log first line `jolt-target: chez`.

The Ruling 1 telemetry, from the record:

| Item | Value |
| --- | --- |
| Work p50 / p95 / p99 | 3.017000 / 3.987000 / 10.757000 ms |
| Assembly p50 / p95 / p99, total | 0.012000 / 0.025000 / 0.042000 ms, 177.706 ms |
| Validation p50 / p95 / p99, total | 0.008000 / 0.014000 / 0.023000 ms, 103.990 ms |
| Hash p50 / p95 / p99, total | 2.994000 / 3.953000 / 10.048000 ms, 32873.299 ms |
| Publish p50 / p95 / p99, total | 0.002000 / 0.004000 / 0.006000 ms, 19.296 ms |
| Start jitter p50 / p95 / p99 / max | 0.000667 / 0.004667 / 3.533667 / 28.494667 ms |
| Deadline misses | raw 218 = 0 boundary-successor + 218 adjusted |
| Tagged frames' jitter | max 0.035667 ms |
| GC | 13,761 collections, pause 1255.857 ms, 115,481,538,944 bytes allocated |
| Post-GC live bytes at 1,000 / 5,000 / 10,000 | 118,196,248 / 119,199,944 / 120,474,040 |
| Digests and checks | 72,072 calls, max 10 per frame (cap 15), 20/20 full root checks equal |
| Final root | `ef2c5c48…df5f3a3a`, the same as the pre-r5 capture |

Against the discarded pre-r5 `sparse-jolt`: 2.986000 / 4.227000 / 8.066000 ms,
jitter max 4873.885 ms, misses 151 = 19 + 132. The p95 moved from 4.227 to
3.884–3.987 ms across the two fresh captures.

Provenance, all in this worktree, all from the existing tasks:

- `bb bootstrap:jolt` cloned the pinned fork at
  `45fe5194b76c25bb94175b9eb3bff122916c82a8` with 7 submodules verified
  (`bootstrap.log`). The first attempt was refused because this worktree's
  `mise.toml` is not trusted (`bootstrap-untrusted-mise.log`). The rerun used
  `MISE_NO_CONFIG=1`: no `mise trust`, nothing installed.
- `clj -M:antlr-gen --target cpp`, then `bb build:jolt-native`: both archives
  accepted at their pinned SHA-256, libcrypto qualified (OpenSSL 3.6.3,
  `a12805a1…`), export allowlists exact (`antlr-gen-cpp.log`, `jolt-native.log`).
  The provenance gate did not refuse.
- `(jing/content-hash {:a 1})` is `084ca53c…d2ce0` on the JVM and on Jolt
  (`jolt-hash.log`).
- `sh bench/postgraphics/capture-env.sh` → `env.log`, composed into `env.edn`
  and `env-jolt.edn`.

## Ruling 1 — `:spin` normative, `:sleep` informational

- `SPEC.md` now states the regime, the mandatory telemetry per record, and
  that `:sleep` never passes or falsifies a gate.
- The two CLJS `:sleep` rows are informational in `SPEC.md`'s tables.
- Both pacing modes are captured on CLJS and on Jolt in this round, so
  `:sleep` telemetry sits alongside every `:spin` record.
- `p0_sparse` now emits per-phase percentiles, which Ruling 1 lists as
  mandatory and the r5 Sparse records never had. `p0_game` already did.

The `:sleep` regime moved on the same hardware pin: CLJS Sparse `:sleep` work
p95 is 1.713–1.986 ms here against 4.892 ms in r5. That spread supports the
ruling's reading that `:sleep` times the scheduler, not the pipeline.

## Which §9 gate rows the anchors bind for P2

| §9 row (`dao.postgraphics.v11.md`) | CLJS anchor | Jolt anchor | At the P0 bound |
| --- | --- | --- | --- |
| Sparse UI admission, warm p95 ≥ 1.5 ms (`:525`) | r5 `results/sparse-cljs-spin`, 1.249208 ms | `results/pacing-ruling/sparse-jolt-spin`, 3.987000 ms | CLJS pass, Jolt falsified |
| Heterogeneous game admission, warm p95 ≥ 2.0 ms (`:526`) | r5 `results/game-cljs-spin`, 1.717708 ms | r5 `results/game-jolt-spin`, 3.566000 ms | CLJS pass, Jolt falsified |

- P2 reads `:spin` work p95 against the absolute bound and against these
  anchors, like for like. Round B's other `:spin` records sit near the r5
  anchors without replacing them: CLJS Sparse 1.392 vs 1.249 ms (1.305 in
  round A), CLJS Game 1.746 vs 1.718 ms, Jolt Game 3.692 vs 3.566 ms.
- The deadline-policy pin (`:545`) reads raw and adjusted misses and the jitter
  of both modes. The `:sleep` records feed the Cadence row (`:523`).
- W2 (`:537`) is untouched this round. The explicit gap is back in `SPEC.md`:
  the separate end-to-end timing is unmeasured, and the gate row stays open on
  that point.

## Verification

| Check | Result | Log |
| --- | --- | --- |
| `cljstyle check` on the four drivers (pinned 0.17.642) | exit 0, no output | `results/pacing-ruling/cljstyle.log` (0 bytes) |
| `clj -M:kondo --lint bench/postgraphics/` | `linting took 10408ms, errors: 0, warnings: 0` | `results/pacing-ruling/lint.log` |
| `git diff --check` | clean | — |
| CLJS release builds on Java 21 | 0 warnings | `release-sparse.log`, `release-game.log` |
| JVM logic check, pacing off | Sparse 19 tagged of 20 boundary frames; Game 38 of 39; every tag follows a boundary frame | `results/pacing-ruling/jvm-logic-smoke.log` |
| Round B, 9 captures | all exit 0; every record `ALL-OK` | `results/pacing-ruling/verify.log` |
| Round A, 8 records | all `ALL-OK` on row-level checks | same |

The recount in `verify.log` loads each EDN and rebuilds from its raw rows, with
the frozen predicate and a boundary set derived from frame arithmetic rather
than from the tags: row count and width, tag positions, `:boundary-frames`,
raw against `deadline-misses`, boundary misses by tag and by set, the split,
every column's five nearest-rank statistics, tagged-jitter max, phase totals,
metadata, and equality of the log line with the EDN summary. The harness
sources are scratch, in this worktree's gitignored `target/analysis/`
(`smoke.clj`, `verify_records.clj`, `capture.clj`); `SPEC.md` carries the
five-line recount.

## Flags for the orchestrator

1. **Both Jolt anchors are red at P0.** Jolt Sparse UI is at 3.987 ms against
   1.5 ms and Jolt Game at 3.566 ms against 2.0 ms. A P2 gate on Jolt falsifies
   unless Jolt gets 2.6× and 1.8× faster, so the Architect should say what a
   P2 "pass" means on Jolt: the absolute bound, or a regression bound against
   the anchor.
2. **The host was shared.** Load averages ran 2.9–9.2 on 8 cores during both
   rounds (`load.txt`), and other sessions' JVMs were running. Adjusted miss
   counts are far higher than r5's (62 against 4 on CLJS Sparse), which fits
   that contention, and the two rounds differ by up to 16 % in work p95. The
   anchor's verdict does not depend on it. A P2 gate round needs a quiet-host
   rule fixed before the run.
3. **I overlapped one capture.** A digest-parity probe of mine (a Jolt child
   under a wrapper JVM, about 20 s) ran during round B's `game-cljs-spin`, at
   20:00:31Z. I kept that record; its p95 (1.746 ms) is in line with r5 and
   round A. `jolt-hash.log` was regenerated from raw output after the captures.
4. **Three changes go beyond the literal tasks.** Accept or revert each:
   `P0_RESULTS_DIR`, so a round cannot overwrite an r5 record; the Sparse
   per-phase percentiles; and the JVM summary fix below.
5. **A pre-existing defect is fixed.** `write-results!` did
   `(update :gc dissoc :events-ms)`, which throws on the JVM, where the GC
   observer answers `:unmeasured`. No CLJ record existed in r5. The summary
   print now guards on `map?`; CLJS and Jolt behavior is identical.
6. **`:deadline-misses` changes type** from a count to a map in new records.
   Anything reading it as a number must read `:raw` or `:adjusted`.
7. **`bench/postgraphics/bench` is not a launcher.** It is a directory of three
   symlinks that let shadow-cljs resolve the `bench.postgraphics.*` namespaces.
   It carries no pacing logic and needed no change. The JDK class loader does
   not follow those symlinks, so the JVM lane puts `.` on the classpath.
8. **The r5 baselines report is not on this branch.**
   `collab/dao-postgraphics/1797249683562-p0-baselines.md` is committed only
   in `4c4bba2c`, on `feat/postgraphics-v11-p0-bench` (local and origin). It still labels the CLJS
   `:sleep` rows "Falsified" and carries no adjusted counts; Ruling 1's
   reclassification and the derived table above need a docs follow-up there.
   Its four source SHA-256 values also predate the pre-commit hook reformat
   and do not match the committed drivers (HEAD: `5c7dea44…`, `b987b1a8…`,
   `8251eed1…`, `956e8729…`).
9. **The Game driver has no `:clj` scratch**, so there is no JVM Game record.
   Its loop was checked on the JVM only with a stubbed frame body, and for
   real on CLJS and Jolt.
10. **`round-a/` adds 10 MB in 20 files.** It is variance data only. Drop it
    before committing if size matters; then also drop the round A table here
    and the `round-a/` mentions in `SPEC.md` and the README.
11. **Not run or not done:** full `bb test` (forbidden), Dart lanes (no Dart
    path in scope), a W2 re-capture, any commit, push or merge. `jolt
    --version` reports `dev-g45fe5194b`; r5 recorded `dev-g45fe5194`.
