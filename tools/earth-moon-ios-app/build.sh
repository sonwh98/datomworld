#!/usr/bin/env bash
# Builds the iOS launcher app with xcodebuild for the iOS simulator.
#
#   build.sh            build the app target (xcodebuild build) and print the .app
#   build.sh test       xcodebuild test: the unit tests (hosted in the app, one
#                       bounded live render) and the UI tests (launcher tap,
#                       drag), on IOS_SIMULATOR (default: first iPhone 17 Pro)
#   build.sh build-for-testing
#
# Prerequisites: tools/earth-moon-ios-app/toolchain.sh and `bb bootstrap:jolt`.
# The app links the static archives by absolute path (CHEZ_IOS_ROOT,
# CHEZ_IOS_PREFIX, JOLT_WGPU_ARCHIVE build settings; override on the command
# line) and a build phase stages the runtime with stage.sh.
#
# Env: IOS_SIMULATOR (UDID), DAO_EVIDENCE_DIR (UI test screenshots), plus the
# toolchain variables above.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
IOS="$ROOT/ios"
STAGE="$ROOT/build/ios-app"
ACTION=${1:-build}
[[ $# -eq 0 ]] || shift
SIM=${IOS_SIMULATOR:-$(xcrun simctl list devices available | awk -F '[()]' '/iPhone 17 Pro \(/ {print $2; exit}')}
mkdir -p "$STAGE"
# build takes a generic simulator; test needs a concrete, booted one.
if [[ "$ACTION" == test ]]; then DEST=(-destination "platform=iOS Simulator,id=$SIM"); else DEST=(-destination 'generic/platform=iOS Simulator'); fi

xcodebuild -project "$IOS/DatomWorld.xcodeproj" -scheme DatomWorld -configuration Debug \
  -derivedDataPath "$STAGE/DerivedData" "${DEST[@]}" \
  ${DAO_EVIDENCE_DIR:+TEST_RUNNER_DAO_EVIDENCE_DIR="$ROOT/$DAO_EVIDENCE_DIR"} \
  "$ACTION" "$@" > "$STAGE/xcodebuild-$ACTION.log" 2>&1 || {
    echo "IOS_XCODEBUILD FAIL ($ACTION); last error lines:" >&2
    grep -E "error:|\*\* .*FAILED|Assertion|XCTAssert" "$STAGE/xcodebuild-$ACTION.log" | tail -30 >&2 || true
    exit 1; }
grep -E "\*\* (BUILD|TEST) .* \*\*" "$STAGE/xcodebuild-$ACTION.log" | tail -2
case "$ACTION" in
  build|build-for-testing)
    APP="$STAGE/DerivedData/Build/Products/Debug-iphonesimulator/DatomWorld.app"
    [[ -d "$APP" ]] || { echo "IOS_XCODEBUILD FAIL no app at $APP" >&2; exit 1; }
    echo "IOS_APP_BUILD PASS app=$APP"
    echo "IOS_APP_SIGNATURE $(codesign -dv "$APP" 2>&1 | grep -E "Identifier|Signature" | tr '\n' ' ')"
    echo "IOS_APP_EXEC_PLATFORM $(xcrun vtool -arch arm64 -show-build "$APP/DatomWorld" 2>/dev/null | grep -E 'platform' | tr -s ' ')"
    echo "IOS_APP_EXPORTS jolt_wgpu=$(nm -gU "$APP/DatomWorld" | grep -c '_jolt_wgpu_') dao_ios=$(nm -gU "$APP/DatomWorld" | grep -c '_dao_ios_')"
    echo "IOS_APP_RUNTIME files=$(find "$APP/jolt" "$APP/project" -type f 2>/dev/null | wc -l | tr -d ' ') boot=$(ls -la "$APP"/petite.boot "$APP"/scheme.boot 2>/dev/null | awk '{print $5}' | tr '\n' ' ') aot-cache-artifacts=$(find "$APP/jolt-aot-cache" -name '*.so' 2>/dev/null | wc -l | tr -d ' ')"
    du -sh "$APP" | awk '{print "IOS_APP_SIZE " $1}'
    ;;
  test)
    grep -E "Test Suite 'All tests'|Executed [0-9]+ tests|passed|failed|error:" "$STAGE/xcodebuild-$ACTION.log" | tail -12
    ;;
esac
