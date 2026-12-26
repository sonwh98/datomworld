# Pacing-ruling capture round

Nine records captured 2026-12-15 19:50–20:10 UTC (round B) in
`/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling` at `81c9a588`, with the
three admission drivers carrying Rulings 1–3 of the pacing ruling
(`collab/dao-postgraphics/1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md`).
`env-jolt.edn` and `env.edn` hold the driver SHA-256 values and the toolchain;
every record embeds its map under `:environment`.

## Roles

| Record | Role |
| --- | --- |
| `sparse-jolt-spin.{edn,log}` | **Jolt Sparse UI P0 anchor** (Ruling 2): normative, `:spin` |
| `sparse-jolt-sleep.{edn,log}` | informational cadence telemetry, never a gate input |
| `game-jolt-spin.{edn,log}` | Jolt Game under the new accounting; the r5 `../game-jolt-spin` stays the anchor |
| `game-jolt-sleep.{edn,log}` | informational cadence telemetry |
| `sparse-cljs-{spin,sleep}.{edn,log}` | CLJS under the new accounting; the r5 records stay the anchors; `:sleep` is informational |
| `game-cljs-{spin,sleep}.{edn,log}` | same for Game |
| `sparse-clj-spin.{edn,log}` | JVM verification lane; the Game driver has no `:clj` scratch |
| `round-a/` | the same set captured 40 minutes earlier, before two driver edits; variance only |

No r5 record under `results/` was rewritten. Their adjusted miss counts are
derived in `../SPEC.md`, never written back.

## Provenance

| File | What it shows |
| --- | --- |
| `env.log` | `sh bench/postgraphics/capture-env.sh` from the repo root, with the pinned Java 21 and babashka on `PATH` |
| `bootstrap-untrusted-mise.log` | first `bb bootstrap:jolt` refused: this worktree's `mise.toml` is not trusted |
| `bootstrap.log` | the rerun with `MISE_NO_CONFIG=1`: fork cloned at `45fe5194b76c25bb94175b9eb3bff122916c82a8`, 7 submodules verified, child identity `chez`, smoke `(+ 1 2) => 3`. No `mise trust`, nothing installed |
| `antlr-gen-cpp.log` | `clj -M:antlr-gen --target cpp`, which `build:jolt-native` needs first |
| `jolt-native.log` | `bb build:jolt-native` with `MISE_NO_CONFIG=1`: both archives accepted at their pinned SHA-256, libcrypto qualified (OpenSSL 3.6.3), wrappers exported exactly their allowlists |
| `jolt-hash.log` | `(jing/content-hash {:a 1})` is the same on the JVM and on Jolt with that wrapper |
| `npm.log`, `release-sparse.log`, `release-game.log` | `bb deps:npm`, then the two release builds on Java 21 (0 warnings) |
| `lint.log`, `cljstyle.log` | `clj -M:kondo --lint bench/postgraphics/` and `cljstyle check` on the four drivers. `cljstyle.log` is empty because the check printed nothing and exited 0 |
| `verify.log` | recount of every record in this round and in `round-a/` from its raw rows, and the derived r5 splits |
| `jvm-logic-smoke.log` | both measure loops on the JVM with pacing off: tag positions and boundary frames only, the timings in it are meaningless |
| `load.txt` | host load average before and after each capture |

The host was shared: load averages ran 2.9–7.7 on 8 cores while other
sessions worked (`load.txt`, `round-a/load.txt`). Two samples of each record
exist (this round and `round-a/`); their spread is the capture noise to expect.

## Commands

Every capture ran alone, in the order below, through `/bin/sh -c`. `D` is
`bench/postgraphics/results/pacing-ruling/` from the repo root and
`results/pacing-ruling/` from `bench/postgraphics/`.

Jolt, from the repo root (the first line of each log is the identity gate):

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
P0_PACING=<spin|sleep> P0_RESULTS_DIR=results/pacing-ruling/ \
P0_COMMAND='<the same command>' \
node --expose-gc ../../target/p0-<sparse|game>.js > results/pacing-ruling/<sparse|game>-cljs-<spin|sleep>.log 2>&1
```

JVM, from the repo root (the Homebrew `clojure` wrapper runs openjdk 17
whatever `JAVA_HOME` says, so the pinned Java 21 is called directly):

```sh
P0_PACING=spin P0_RESULTS_DIR="$D" P0_COMMAND='<the same command>' \
"$JAVA21_HOME/bin/java" -cp "$(clj -Sdeps '{:aliases {:p0 {:extra-paths ["."]}}}' -Spath -M:p0)" \
clojure.main -m bench.postgraphics.p0-sparse > "$D/sparse-clj-spin.log" 2>&1
```
