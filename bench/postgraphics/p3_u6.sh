#!/usr/bin/env bash
# P3 U6: native flat-command codec qualification (the U6 gate: Jolt steady
# p95 <= 1.10x the frozen quiet-host anchor; architect ruling 1797722400000).
#
# Run from the repository root on the capture host, with bash, a JDK, the
# Clojure CLI and cargo on PATH:
#
#   bash bench/postgraphics/p3_u6.sh            # JVM lane, and Jolt when a pinned JOLT_HOME resolves
#   bash bench/postgraphics/p3_u6.sh --jvm-only
#   bash bench/postgraphics/p3_u6.sh --jolt-only
#   bash bench/postgraphics/p3_u6.sh --pilot    # smoke: two warm and five timed frames, no idle wait
#
# One run reproduces every number of the qualification:
#   1. the quiet-host capture rule: before each capture, a 60 s window with
#      nothing of this script running and a 1-minute load average at or below
#      1.0; load and the busiest processes are logged at start and end
#   2. three independent captures per lane (bench/postgraphics/p3_u6.cljc on
#      the JVM, bench/postgraphics/p3_u6.jolt on Jolt), one at a time
#   3. every capture's frames decoded to bytes
#   4. transcripts of each frame from the portable decoder and from the
#      independent Rust reader: the U6 frames and the seven U1 fixtures
#   5. a sensitivity control: one changed byte of the gated frame
#   6. the Rust reader's decode rate on the gated frame
#   7. the summary: frame agreement, transcript agreement, the gate
#
# Artifacts land under U6_OUT (default build/p3-u6). With U6_PUBLISH=1 the
# evidence is also copied to bench/postgraphics/results/p3-u6.
#
# The Jolt lane needs the pinned toolchain and its native libraries
# (bb bootstrap:jolt, bb gen:antlr --target cpp, bb build:jolt-native).
#
# Exit status: 0 when the lead lane's verdict is MET, 2 when it is not, 1 for
# a harness failure (a capture that fails, a frame that differs between
# captures, a transcript the two decoders disagree on, a failed control), 3
# when the host never became idle. U6_LANE picks the lead lane (jolt, the lane
# of the U6 row; jvm for --jvm-only).
set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)
cd "$root"

out=${U6_OUT:-build/p3-u6}
results=${U6_RESULTS:-bench/postgraphics/results/p3-u6}
runs=${U6_RUNS:-3}
crate=native/jolt-wgpu-codec
reader="$root/$crate/target/release/dwgb"
reader_debug="$root/$crate/target/debug/dwgb"
fixtures=test/fixtures/postgraphics/v11/p3-u1
workloads="w2-1000 w2-250 w2-500 w2-2000 u1-mixed u1-blob u1-empty"
lanes=""
pilot=0
idle_wait=60
for arg in "$@"; do
  case "$arg" in
    --jvm-only) lanes=jvm ;;
    --jolt-only) lanes=jolt ;;
    --pilot) pilot=1; idle_wait=0 ;;
    *) echo "p3_u6: unknown argument $arg" >&2; exit 1 ;;
  esac
done
if [ -z "$lanes" ]; then
  lanes=jvm
  if [ -f build/tools/jolt-env.sh ] || [ -n "${JOLT_HOME:-}" ]; then lanes="jvm jolt"; fi
fi
[ "$lanes" = jvm ] && export U6_LANE=${U6_LANE:-jvm}

jvm() {
  clojure -Sdeps '{:aliases {:bench {:extra-paths ["." "test"]}}}' -M:bench "$@"
}

jolt() {
  [ ! -f build/tools/jolt-env.sh ] || . build/tools/jolt-env.sh
  JOLT_TARGET=chez "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test "$@"
}

note() {
  printf '%s\n' "$*" | tee -a "$out/load.txt"
}

load1() {
  if [ -r /proc/loadavg ]; then cut -d' ' -f1 /proc/loadavg
  else uptime | sed -E 's/.*load averages?: ([0-9.]+).*/\1/'; fi
}

busiest() {
  # sed, not head: head closes the pipe early and pipefail would turn the
  # producer's SIGPIPE into a failure.
  ps -eo pcpu,pmem,etime,user,comm | sort -k1 -nr | sed -n '1,7p'
}

decode() {
  if base64 --help 2>&1 | grep -q -- '-d, --decode'; then
    base64 -d < "$1" > "$2"
  else
    openssl base64 -d -A -in "$1" -out "$2"
  fi
}

sha256() {
  if command -v sha256sum > /dev/null; then sha256sum "$@"; else shasum -a 256 "$@"; fi
}

tools() {
  {
    echo "date $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "commit $(git rev-parse HEAD) ($(git branch --show-current))"
    echo "kernel $(uname -srm)"
    if [ -r /proc/cpuinfo ]; then
      grep -m1 'model name' /proc/cpuinfo
      echo "processors $(grep -c ^processor /proc/cpuinfo)"
    fi
    echo "governor $(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor 2>/dev/null)"
    java -version 2>&1 | sed 's/^/java /'
    clojure -Sdescribe 2>/dev/null | awk '/:version/ {print "clojure-cli " $2}'
    cargo --version
    rustc --version
    if [ -f build/tools/jolt-env.sh ]; then
      . build/tools/jolt-env.sh
      echo "jolt $(git -C "$JOLT_HOME" rev-parse HEAD) chez $("$JOLT_CHEZ" --version 2> /dev/null < /dev/null)"
    fi
  } > "$out/tools.txt"
}

wait_for_idle() {
  local waited=0 load limit=${U6_IDLE_LIMIT:-900}
  sleep "$idle_wait"
  waited=$idle_wait
  while :; do
    load=$(load1)
    if awk -v load="$load" 'BEGIN { exit !(load <= 1.0) }'; then
      note "pre-idle $1: ${waited}s idle, load $load, $(date -u +%Y-%m-%dT%H:%M:%SZ)"
      return 0
    fi
    if [ "$pilot" = 1 ] || [ "${U6_ALLOW_CONTENDED:-0}" = 1 ]; then
      note "CONTENDED $1: load $load; allowed, so falsification only"
      return 0
    fi
    if [ "$waited" -ge "$limit" ]; then
      note "NOT IDLE $1: load $load after ${waited}s; no capture"
      exit 3
    fi
    sleep 30
    waited=$((waited + 30))
  done
}

capture() {
  local lane=$1 run=$2 dir=$out/$1/run-$2 f
  mkdir -p "$dir/frames"
  wait_for_idle "$lane run $run"
  note "START $lane run $run $(date -u +%Y-%m-%dT%H:%M:%SZ) load $(load1)"
  busiest | tee -a "$out/load.txt" > /dev/null
  case $lane in
    jvm)
      U6_RUN=$run U6_OUT="$dir" U6_PILOT=$pilot jvm -m bench.postgraphics.p3-u6 bench > "$dir/capture.log" 2>&1 \
        || { tail -n 25 "$dir/capture.log"; exit 1; } ;;
    jolt)
      U6_RUN=$run U6_OUT="$dir" U6_PILOT=$pilot jolt bench/postgraphics/p3_u6.jolt > "$dir/capture.log" 2>&1 \
        || { tail -n 25 "$dir/capture.log"; exit 1; } ;;
  esac
  note "END   $lane run $run $(date -u +%Y-%m-%dT%H:%M:%SZ) load $(load1)"
  busiest | tee -a "$out/load.txt" > /dev/null
  grep -v '^Loading initial Timbre' "$dir/capture.log"
  for f in "$dir"/frames/*.b64; do decode "$f" "${f%.b64}.bin"; done
}

parity() {
  local first=$1 w f
  mkdir -p "$out/parity"
  for w in $workloads; do cp "$out/$first/run-1/frames/$w.bin" "$out/parity/$w.bin"; done
  cp "$fixtures"/*.bin "$out/parity/"
  cp "$out/parity/w2-1000.bin" "$out/parity/control.bin"
  printf '\013' | dd of="$out/parity/control.bin" bs=1 seek=24 count=1 conv=notrunc 2> /dev/null
  jvm -m bench.postgraphics.p3-u6 parity "$out/parity" > "$out/parity/portable.log" 2>&1 \
    || { tail -n 25 "$out/parity/portable.log"; exit 1; }
  (cd "$crate" && cargo build --release --bin dwgb) > "$out/parity/cargo.log" 2>&1 \
    || { tail -n 25 "$out/parity/cargo.log"; exit 1; }
  for f in "$out"/parity/*.bin; do "$reader" transcript "$f" > "${f%.bin}.rust.txt"; done
  {
    printf '%-14s %9s %7s  %-64s %-64s %s\n' batch bytes lines portable-sha256 rust-sha256 transcripts
    for f in "$out"/parity/*.bin; do
      printf '%-14s %9d %7d  %s %s %s\n' "$(basename "$f" .bin)" "$(wc -c < "$f")" \
        "$(wc -l < "${f%.bin}.portable.txt")" "$(sha256 "${f%.bin}.portable.txt" | cut -d' ' -f1)" \
        "$(sha256 "${f%.bin}.rust.txt" | cut -d' ' -f1)" \
        "$(cmp -s "${f%.bin}.portable.txt" "${f%.bin}.rust.txt" && echo identical || echo DIFFERS)"
    done
  } > "$out/parity.txt"
  cat "$out/parity.txt"
}

control() {
  local p=$out/parity a b
  changed() { diff "$1" "$2" | grep -c '^>' || true; }
  a=$(changed "$p/w2-1000.portable.txt" "$p/control.portable.txt")
  b=$(changed "$p/w2-1000.rust.txt" "$p/control.rust.txt")
  {
    echo "control: byte 25 of the gated frame, the low byte of the request pair, 10 -> 11"
    echo "portable transcript lines changed: $a"
    echo "rust transcript lines changed: $b"
    echo "control transcripts: $(cmp -s "$p/control.portable.txt" "$p/control.rust.txt" && echo identical || echo DIFFERS)"
    echo "--- portable, gated frame against the control"
    diff "$p/w2-1000.portable.txt" "$p/control.portable.txt" || true
    echo "--- rust, gated frame against the control"
    diff "$p/w2-1000.rust.txt" "$p/control.rust.txt" || true
  } > "$out/control.txt"
  cat "$out/control.txt"
  if [ "$a" != 1 ] || [ "$b" != 1 ] || ! cmp -s "$p/control.portable.txt" "$p/control.rust.txt"; then
    echo "p3_u6: the sensitivity control failed" >&2
    exit 1
  fi
}

reader() {
  local warm=200 iters=2000
  (cd "$crate" && cargo build --bin dwgb) > "$out/reader-build.log" 2>&1 \
    || { tail -n 25 "$out/reader-build.log"; exit 1; }
  if [ "$pilot" = 1 ]; then warm=5; iters=50; fi
  wait_for_idle "rust reader"
  "$reader" bench "$out/parity/w2-1000.bin" --warm "$warm" --iters "$iters" > "$out/reader-release.txt"
  # cargo build --bin dwgb (no --release) above produces the debug binary;
  # the debug row must execute it, not the release reader.
  "$reader_debug" bench "$out/parity/w2-1000.bin" --warm 20 --iters 200 > "$out/reader-debug.txt"
  cat "$out/reader-release.txt" "$out/reader-debug.txt"
}

publish() {
  local lane run w
  mkdir -p "$results/frames"
  cp "$out/summary.edn" "$out/load.txt" "$out/tools.txt" "$out/control.txt" "$out/parity.txt" \
    "$out"/reader-release.txt "$out"/reader-debug.txt "$results/"
  for lane in $captured; do
    mkdir -p "$results/$lane"
    for run in $(seq 1 "$runs"); do
      cp "$out/$lane/run-$run/run-$run.edn" "$results/$lane/"
    done
  done
  for w in $workloads; do cp "$out/parity/$w.bin" "$results/frames/$w.bin"; done
  echo "published to $results"
}

rm -rf "$out/jvm" "$out/jolt" "$out/parity"
mkdir -p "$out"
: > "$out/load.txt"
tools
cat "$out/tools.txt"
captured=""
first=""
for lane in $lanes; do
  if [ "$lane" = jolt ]; then
    { [ -f build/tools/jolt-env.sh ] || [ -n "${JOLT_HOME:-}" ]; } \
      || { echo "p3_u6: no pinned Jolt toolchain; run bb bootstrap:jolt" >&2; exit 1; }
  fi
  for run in $(seq 1 "$runs"); do capture "$lane" "$run"; done
  captured="$captured $lane"
  [ -n "$first" ] || first=$lane
done
parity "$first"
control
reader
rc=0
U6_OUT="$out" jvm -m bench.postgraphics.p3-u6 summary > "$out/summary.log" 2>&1 || rc=$?
grep -v '^Loading initial Timbre' "$out/summary.log" || tail -n 40 "$out/summary.log"
[ "${U6_PUBLISH:-0}" = 1 ] && publish
exit "$rc"
