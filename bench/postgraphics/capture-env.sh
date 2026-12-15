#!/bin/sh
# Emit only the machine and toolchain fields used to interpret this benchmark.
set -eu

date -u '+%Y-%m-%dT%H:%M:%SZ'
sw_vers
uname -rs
for key in hw.model hw.physicalcpu hw.memsize machdep.cpu.brand_string; do
  sysctl "$key" 2>/dev/null || printf '%s: unavailable\n' "$key"
done
node --version
clj -Sdescribe | awk '/:version/ {print $2}'
bb --version
java -version 2>&1
git rev-parse HEAD
git branch --show-current
