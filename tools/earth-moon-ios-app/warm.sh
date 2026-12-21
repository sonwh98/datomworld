#!/usr/bin/env bash
# Warms the Jolt loader's per-namespace AOT cache once, ON THE TARGET CHEZ, with
# the driver's own require closure, so the app loads compiled namespaces instead
# of compiling them from source on every launch.
#
# The cache is keyed by source content and by a fingerprint of the runtime
# sources, not by path, so a cache warmed here hits inside the installed bundle:
# stage.sh ships the same bytes, and copies this directory to jolt-aot-cache/
# in the bundle. Without it, the first launch of the app warms a cache in place
# instead (same end state, one slow launch).
#
# Usage: tools/earth-moon-ios-app/warm.sh
# Env:   IOS_SIMULATOR (UDID), JOLT_AOT_CACHE_DIR (default build/ios-app-toolchain/aot-cache),
#        plus harness.sh's
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
TOOLS="$ROOT/tools/earth-moon-ios-app"
STAGE="$ROOT/build/ios-app-warm"
RUN="$STAGE/run"
CACHE=${JOLT_AOT_CACHE_DIR:-$ROOT/build/ios-app-toolchain/aot-cache}
JOLT=${JOLT_HOME:-$ROOT/build/tools/jolt}
SIM=${IOS_SIMULATOR:-$(xcrun simctl list devices available | awk -F '[()]' '/iPhone 17 Pro \(/ {print $2; exit}')}
[[ -n "$SIM" ]] || { echo 'IOS_WARM no available iPhone 17 Pro simulator' >&2; exit 2; }
export JOLT_HOME="$JOLT"
mkdir -p "$STAGE"
"$TOOLS/harness.sh" "$RUN"
rm -rf "$CACHE"
mkdir -p "$CACHE"

STATE=$(xcrun simctl list devices | awk -v id="$SIM" 'index($0,id){if($0~/Booted/) print "Booted"; else print "Shutdown"}')
if [[ "$STATE" != Booted ]]; then timeout 120s xcrun simctl boot "$SIM"; fi
timeout 180s xcrun simctl bootstatus "$SIM" -b >/dev/null

START=$(python3 -c 'import time; print(int(time.time()*1000))')
set +e
# --warm-only runs just the driver's ns form: every namespace the app needs,
# loaded once so each is compiled into the cache. A cold run; expect minutes.
SIMCTL_CHILD_DAO_JOLT_CACHE_DIR="$CACHE" timeout 1800s xcrun simctl spawn "$SIM" "$RUN/scheme" \
  -Srepro -M:jolt earth_moon_ios.jolt --warm-only 2>&1 | tee "$STAGE/warm.log"
RC=${PIPESTATUS[0]}
set -e
END=$(python3 -c 'import time; print(int(time.time()*1000))')
echo "IOS_WARM wall_ms=$((END - START)) exit=$RC"
grep -q 'EARTH_MOON_IOS_WARM' "$STAGE/warm.log" || { echo "IOS_WARM FAIL; see $STAGE/warm.log" >&2; exit 1; }
echo "IOS_WARM PASS cache=$CACHE generations=$(ls "$CACHE" | tr '\n' ' ') artifacts=$(find "$CACHE" -name '*.so' | wc -l | tr -d ' ') size=$(du -sh "$CACHE" | awk '{print $1}')"
