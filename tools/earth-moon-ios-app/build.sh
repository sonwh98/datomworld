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
# Env: IOS_SIMULATOR (UDID), DAO_EVIDENCE_DIR (where the UI test's screenshots
# and status lines are exported after a test run, relative to the repository
# root; see export_evidence below) or IOS_EVIDENCE_XCRESULT (the result bundle
# to export from, default the newest), plus the toolchain variables above.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
bash "$ROOT/tools/earth-moon-mobile/build.sh" ios-sim
IOS="$ROOT/ios"
STAGE="$ROOT/build/ios-app"
ACTION=${1:-build}
[[ $# -eq 0 ]] || shift
SIM=${IOS_SIMULATOR:-$(xcrun simctl list devices available | awk -F '[()]' '/iPhone 17 Pro \(/ {print $2; exit}')}
mkdir -p "$STAGE"
# build takes a generic simulator; test needs a concrete, booted one.
if [[ "$ACTION" == test ]]; then DEST=(-destination "platform=iOS Simulator,id=$SIM"); else DEST=(-destination 'generic/platform=iOS Simulator'); fi

# The UI test attaches its screenshots to the result bundle: DAO_EVIDENCE_DIR
# does not reach the UI test runner as a TEST_RUNNER_ variable on Xcode 27.2
# (observed unset in the runner), so the runner cannot write them itself. They
# are exported from the newest result bundle under their attachment names, with
# the test's screen recording when Xcode kept one (it does so for failed runs
# only), the EVIDENCE lines the runner printed and the hosted live render's
# lines. Runs after a failed test too, and never removes what an earlier run
# left: a unit-only run has no screenshots. IOS_EVIDENCE_XCRESULT names the
# bundle to export from instead of the newest one.
export_evidence() {
  local out="$ROOT/$DAO_EVIDENCE_DIR" result tmp
  result=${IOS_EVIDENCE_XCRESULT:-$(ls -td "$STAGE"/DerivedData/Logs/Test/*.xcresult | head -1)}
  [[ -n "$result" ]] || { echo "IOS_EVIDENCE no result bundle to export from" >&2; return; }
  mkdir -p "$out"
  tmp=$(mktemp -d)
  STATUS_PY=0
  xcrun xcresulttool export attachments --path "$result" --output-path "$tmp" >/dev/null \
    || { echo "IOS_EVIDENCE WARN export failed from $result" >&2; STATUS_PY=1; }
  if [[ "$STATUS_PY" -eq 0 ]]; then
    # Exit 3 when nothing was copied.
    python3 - "$tmp" "$out" <<'PYE' || STATUS_PY=$?
import json, os, re, shutil, sys
src, dst = sys.argv[1], sys.argv[2]
copied = 0
for test in json.load(open(os.path.join(src, "manifest.json"))):
    for a in test.get("attachments", []):
        name = a.get("suggestedHumanReadableName") or ""
        # Xcode appends "<counter>_<UUID>" before the extension.
        m = re.match(r"^(.*?)(?:_\d+_[0-9A-F-]{36})?(\.\w+)$", name)
        if not m:
            continue
        stem, ext = m.group(1), m.group(2).lower()
        if ext == ".png":
            target = stem + ext
        elif ext == ".mp4" and name.startswith("Screen Recording"):
            target = "ui-test-screen-recording" + ext
        else:
            continue
        shutil.copyfile(os.path.join(src, a["exportedFileName"]), os.path.join(dst, target))
        print("IOS_EVIDENCE exported", target)
        copied += 1
sys.exit(0 if copied else 3)
PYE
  fi
  rm -rf "$tmp"
  [[ "$STATUS_PY" -eq 0 ]] || echo "IOS_EVIDENCE WARN no screenshots exported from $result" >&2
  # Each log is replaced only by a run that printed such lines.
  if grep -q "^EVIDENCE " "$STAGE/xcodebuild-$ACTION.log"; then
    grep "^EVIDENCE " "$STAGE/xcodebuild-$ACTION.log" | sed 's/^EVIDENCE //' > "$out/status.log"
  fi
  if grep -qE "^LIVE_RENDER|^LIVE_CAMERA" "$STAGE/xcodebuild-$ACTION.log"; then
    grep -E "^LIVE_RENDER|^LIVE_CAMERA" "$STAGE/xcodebuild-$ACTION.log" > "$out/live-render.log"
  fi
  echo "IOS_EVIDENCE dir=$out files=$(ls "$out" | wc -l | tr -d ' ')"
}

STATUS=0
xcodebuild -project "$IOS/DatomWorld.xcodeproj" -scheme DatomWorld -configuration Debug \
  -derivedDataPath "$STAGE/DerivedData" "${DEST[@]}" \
  "$ACTION" "$@" > "$STAGE/xcodebuild-$ACTION.log" 2>&1 || STATUS=$?
if [[ "$STATUS" -ne 0 ]]; then
  echo "IOS_XCODEBUILD FAIL ($ACTION, exit $STATUS); last error lines:" >&2
  grep -E "error:|\*\* .*FAILED|Assertion|XCTAssert|Terminating app" "$STAGE/xcodebuild-$ACTION.log" | tail -30 >&2 || true
fi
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
    [[ -n "${DAO_EVIDENCE_DIR:-}" ]] && export_evidence
    ;;
esac
exit "$STATUS"

