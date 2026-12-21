#!/usr/bin/env bash
# Command-line probe of the part of the iOS launcher that tools/chez-ios.md
# left unproven: does the Jolt SOURCE runtime boot on the tpb64l Chez inside the
# iOS simulator, and does dao.postgraphics.wgpu bind the statically linked batch
# ABI through the archive-link shape?
#
# harness.sh links the app's own native files behind the app's real dao_ios_run
# into a directory laid out like the app bundle, so the Chez boot, the static
# registration, the environment, the chdir and the JOLT_WGPU_LIBRARY-resolves-
# to-the-running-executable arrangement under test are the app's own. What it
# leaves out is only UIKit: no view, no touches, no on-screen presentation.
#
# Usage: tools/earth-moon-ios-app/probe.sh
# Env:   IOS_SIMULATOR (UDID; default first iPhone 17 Pro), plus harness.sh's
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
TOOLS="$ROOT/tools/earth-moon-ios-app"
STAGE="$ROOT/build/ios-app-probe"
RUN="$STAGE/run"
JOLT=${JOLT_HOME:-$ROOT/build/tools/jolt}
SIM=${IOS_SIMULATOR:-$(xcrun simctl list devices available | awk -F '[()]' '/iPhone 17 Pro \(/ {print $2; exit}')}
[[ -n "$SIM" ]] || { echo 'IOS_PROBE no available iPhone 17 Pro simulator' >&2; exit 2; }
export JOLT_HOME="$JOLT"
mkdir -p "$STAGE"
"$TOOLS/harness.sh" "$RUN"
cp "$TOOLS/probe.clj" "$RUN/project/probe.clj"

STATE=$(xcrun simctl list devices | awk -v id="$SIM" 'index($0,id){if($0~/Booted/) print "Booted"; else print "Shutdown"}')
if [[ "$STATE" != Booted ]]; then timeout 120s xcrun simctl boot "$SIM"; fi
timeout 180s xcrun simctl bootstatus "$SIM" -b >/dev/null
echo "IOS_PROBE simulator=$SIM state=$STATE jolt=$(git -C "$JOLT" rev-parse --short HEAD)"
echo "IOS_PROBE aot-cache=$(ls "$RUN/jolt-aot-cache" 2>/dev/null | wc -l | tr -d ' ') generation(s) bundled"

START=$(python3 -c 'import time; print(int(time.time()*1000))')
set +e
# No JOLT_* variables here on purpose: dao_ios_run derives all of them itself,
# as it does in the app. The only inputs are the executable's location and the
# Jolt CLI arguments. Spawned by absolute path: the iOS 26.2 runtime has no /bin/sh.
timeout 1800s xcrun simctl spawn "$SIM" "$RUN/scheme" -Srepro -M:jolt probe.clj 2>&1 | tee "$STAGE/probe.log"
RC=${PIPESTATUS[0]}
set -e
END=$(python3 -c 'import time; print(int(time.time()*1000))')
echo "IOS_PROBE wall_ms=$((END - START)) exit=$RC"
grep -q '^PROBE_PASS$' "$STAGE/probe.log" || { echo "IOS_PROBE FAIL (no PROBE_PASS); see $STAGE/probe.log" >&2; exit 1; }
echo "IOS_PROBE PASS log=$STAGE/probe.log"
