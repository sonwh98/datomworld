#!/usr/bin/env bash
# The benchmark uses the repository's pinned Chez Jolt and jolt-crypto build.
set -euo pipefail

if [ -f build/tools/jolt-env.sh ]; then
  . build/tools/jolt-env.sh
fi
: "${JOLT_HOME:?Run bb bootstrap:jolt or use the pinned JOLT_HOME}"
out=build/p2-w2
mkdir -p "$out"
JOLT_TARGET=chez "$JOLT_HOME/bin/jolt" -Srepro -M:jolt bench/postgraphics/p2_w2.jolt
rustc --edition 2021 -O -D warnings bench/postgraphics/p2_w2_reader.rs -o "$out/reader"
openssl base64 -d -A -in "$out/baseline.b64" -out "$out/baseline.bin"
openssl base64 -d -A -in "$out/canonical.b64" -out "$out/canonical.cbor"
"$out/reader" "$out/baseline.bin" "$out/canonical.cbor"
if [ "${W2_PILOT:-0}" != 1 ]; then
  if command -v bb >/dev/null 2>&1; then
    bb -e '(when-not (:within-bounds? (clojure.edn/read-string (slurp "build/p2-w2/results.edn"))) (System/exit 1))'
  else
    # Same verdict without an ambient bb: results.edn is one pr-str line and
    # carries the single :within-bounds? gate flag.
    grep -q ':within-bounds? true' "$out/results.edn"
  fi
fi
