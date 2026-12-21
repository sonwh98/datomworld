#!/usr/bin/env bash
# P1 consumer-inventory runtime evidence: install the v10 Flutter demo APK on the
# emulator, launch each of the 5 demo features, screencap the menu and each result.
# Evidence lands in build/demo/p1-menu/. Screenshots are reviewed by the owner for
# the P1 signature (static half: collab/dao-postgraphics/1797726500000).
set -euo pipefail
cd "$(dirname "$0")/../.."
fail() { echo "P1-MENU-ANDROID ERROR: $2" >&2; exit "$1"; }
ys="0.16,0.28,0.40,0.52,0.64"
while (($#)); do
  case "$1" in
    --ys) ys=$2; shift 2 ;;
    --help) echo 'Usage: bb demo:p1-menu-android [--ys "0.16,0.28,0.40,0.52,0.64"]'; exit 0 ;;
    *) fail 2 "Unknown argument: $1" ;;
  esac
done
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}
[[ -x "$sdk/platform-tools/adb" ]] || sdk=$HOME/Library/Android/sdk
adb=${ADB:-$sdk/platform-tools/adb}
[[ -x "$adb" ]] || fail 3 "adb missing: $adb"
devices=$("$adb" devices)
serial=${ANDROID_SERIAL:-$(echo "$devices" | awk '/^emulator-.*[[:space:]]device$/ {print $1; exit}')}
if [[ -z "$serial" ]]; then
  echo 'EMULATOR unavailable; auto-start attempt: emulator -avd myandroid -gpu host'
  [[ -x "$sdk/emulator/emulator" ]] || fail 3 "emulator executable missing"
  mkdir -p build/demo/p1-menu
  nohup "$sdk/emulator/emulator" -avd myandroid -gpu host > build/demo/p1-menu/emulator.log 2>&1 &
  for ((i=0;i<120;i++)); do
    devices=$("$adb" devices)
    serial=$(echo "$devices" | awk '/^emulator-.*[[:space:]]device$/ {print $1; exit}')
    [[ -z "$serial" ]] || break
    sleep 2
  done
fi
[[ "$serial" == emulator-* ]] || fail 3 'No emulator after auto-start'
a() { "$adb" -s "$serial" "$@"; }
a get-state >/dev/null || fail 3 "adb connection missing for $serial"
booted=no
for ((i=0;i<120;i++)); do
  if [[ $(a shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; then booted=yes; break; fi
  sleep 2
done
[[ "$booted" == yes ]] || fail 3 'Emulator boot timed out'
echo "EMULATOR ready device=$serial"
size=$(a shell wm size | tr -d '\r')
w=$(echo "$size" | grep -oE '[0-9]+x[0-9]+' | head -1 | cut -dx -f1)
h=$(echo "$size" | grep -oE '[0-9]+x[0-9]+' | head -1 | cut -dx -f2)
[[ -n "$w" && -n "$h" ]] || fail 3 "Cannot read screen size: $size"
echo "SCREEN ${w}x${h}"
stage=build/demo/p1-menu; mkdir -p "$stage"
echo "== gradle assembleDebug (mise flutter 3.47.8 active via mise.toml) =="
( cd android && mise exec -- ./gradlew assembleDebug ) > "$stage/gradle.log" 2>&1 || fail 4 "gradle assembleDebug failed; see $stage/gradle.log"
apk=android/app/build/outputs/apk/debug/app-debug.apk
[[ -f "$apk" ]] || fail 4 "APK missing after build"
a install -r "$apk" || fail 4 'adb install failed'
a shell am force-stop datomworld.demo || true
sleep 1
a shell am start -n datomworld.demo/.MainActivity || fail 4 'am start failed'
sleep 6
shot() { a exec-out screencap -p > "$stage/$1.png" 2>/dev/null; echo "SHOT $1"; }
shot menu
IFS=',' read -ra ypos <<< "$ys"
names=(earth-moon solar-system voxel dao-gui artifact)
i=0
for y in "${ypos[@]}"; do
  x=$(( w / 2 )); yy=$(python3 -c "print(int($h * $y))")
  a shell input tap "$x" "$yy"
  sleep 5
  shot "feature-${names[$i]}"
  a shell input keyevent 4
  sleep 3
  i=$((i+1))
done
echo "== DONE; evidence in $stage (menu + 5 features). Review screenshots for render/blank per feature."
