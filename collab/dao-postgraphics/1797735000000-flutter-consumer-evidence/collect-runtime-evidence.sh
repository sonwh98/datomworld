#!/usr/bin/env bash
# =============================================================================
# P1 runtime consumer-inventory evidence collector — Flutter Android demo app.
#
# Dispatch: collab/dao-postgraphics/1797735000000-engineer-flutter-ratification-packet.prompt.md
# Author:   qwen engineer seat (feat/flutter-ratification-packet).
#
# WHY THIS SCRIPT EXISTS: the authoring session had NO shell tool (run_shell_command
# and monitor were turned off), so it could not execute the emulator runs itself.
# This harness is the copy-pasteable execution path that produces the RUNTIME half
# of P1. Run it from the worktree root on the laptop that owns the `myandroid` AVD.
# It changes NO production src/ — it builds and drives the app exactly as shipped.
#
# What it captures, per feature (5 menu entries):
#   - a logcat slice (tags: flutter, AndroidRuntime, Impeller, DaoApp) covering the
#     backend-selection markers emitted by dao.postgraphics.flutter:
#       "Flutter selected :software for :auto ..."   (flutter.cljd:471)
#       "Flutter <mode> frame rejected: ..."         (flutter.cljd:487)
#   - a screencap PNG of the rendered feature,
#   - the uiautomator XML proving which screen is foreground.
# Plus once at startup: the Impeller backend line (Vulkan vs OpenGLES), the
# emulator property ro.kernel.qemu, and `dumpsys gfxinfo` frame stats.
#
# Backend selection note: the demo menu has NO per-feature backend toggle
# (main.cljd:24-135 is five feature buttons only). Every feature calls
# pg/postgraphics-widget with the default :auto backend. On the Android emulator
# the GPU probe refuses (gpu.cljd:168-176 is-emulator? reads ro.kernel.qemu=1 ->
# probe-engine returns {:status :unavailable :reason :emulator}), so :auto attempts
# GPU submission, catches the :pre-submit refusal, and selects :software. The
# "Flutter selected :software for :auto {:reason :emulator}" log line IS the
# exercised selection — it is observed, not assumed. Explicit :gpu / :software
# forcing needs a small CLJD harness entry + compile gate (see packet P1 §note);
# it is deliberately not shipped here unverified.
#
# Usage:
#   bash collab/dao-postgraphics/1797735000000-flutter-consumer-evidence/collect-runtime-evidence.sh
# Optional env:
#   AVD=myandroid            AVD name (docs/demo/mac-terminal.md uses myandroid API36 arm64-v8a)
#   ANDROID_SERIAL=emulator-5554   target a specific already-booted device
#   SKIP_BUILD=1             reuse an existing lib/cljd-out + APK (fast re-run)
#   EVIDENCE_DIR=<path>      override output dir (default: this script's directory)
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
cd "$ROOT"
EVIDENCE_DIR="${EVIDENCE_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
AVD="${AVD:-myandroid}"
mkdir -p "$EVIDENCE_DIR"

log() { printf '\n=== %s ===\n' "$*" | tee -a "$EVIDENCE_DIR/run.log"; }

# --- toolchain (mise pins: flutter 3.47.8 beta, android-sdk; mise.toml) --------
command -v mise >/dev/null || { echo "mise not on PATH"; exit 1; }
mise trust >/dev/null 2>&1 || true
MISE=(mise exec --)

ADB="${ADB:-adb}"
command -v "$ADB" >/dev/null || ADB="$HOME/.local/share/mise/installs/android-sdk/1.0/platform-tools/adb"
EMULATOR="${EMULATOR:-emulator}"
command -v "$EMULATOR" >/dev/null || EMULATOR="$HOME/.local/share/mise/installs/android-sdk/1.0/emulator/emulator"

# --- build the CLJD app (generates gitignored lib/cljd-out + lib/main.dart) ----
if [[ "${SKIP_BUILD:-0}" != "1" ]]; then
  log "cljd compile (datomworld.demo.main)"
  "${MISE[@]}" clj -M:clojuredart:cljd compile 2>&1 | tee "$EVIDENCE_DIR/build-cljd.log"
  log "flutter pub get"
  "${MISE[@]}" flutter pub get 2>&1 | tee "$EVIDENCE_DIR/pub-get.log"
  log "flutter build apk --debug"
  "${MISE[@]}" flutter build apk --debug 2>&1 | tee "$EVIDENCE_DIR/build-apk.log"
fi
APK="$ROOT/build/app/outputs/flutter-apk/app-debug.apk"
[[ -f "$APK" ]] || { echo "APK missing: $APK (run without SKIP_BUILD)"; exit 1; }

# --- boot / select the emulator ----------------------------------------------
if [[ -z "${ANDROID_SERIAL:-}" ]]; then
  if ! "$ADB" devices | grep -q 'emulator-.*device$'; then
    log "booting AVD $AVD (-gpu host)"
    "$EMULATOR" -avd "$AVD" -gpu host -no-snapshot-load >/dev/null 2>&1 &
    "$ADB" wait-for-device
    for _ in $(seq 1 120); do
      [[ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]] && break
      sleep 2
    done
  fi
  ANDROID_SERIAL="$("$ADB" devices | awk '/emulator-.*device$/{print $1; exit}')"
fi
export ANDROID_SERIAL
[[ -n "$ANDROID_SERIAL" ]] || { echo "no emulator device"; exit 1; }
log "device: $ANDROID_SERIAL"

# --- environment facts (emulator-only honesty) --------------------------------
{
  echo "device_serial=$ANDROID_SERIAL"
  echo "ro.kernel.qemu=$("$ADB" shell getprop ro.kernel.qemu | tr -d '\r')"
  echo "ro.build.version.sdk=$("$ADB" shell getprop ro.build.version.sdk | tr -d '\r')"
  echo "ro.product.model=$("$ADB" shell getprop ro.product.model | tr -d '\r')"
  echo "ro.hardware=$("$ADB" shell getprop ro.hardware | tr -d '\r')"
  echo "flutter_pin=$(grep -m1 'flutter = ' mise.toml)"
} | tee "$EVIDENCE_DIR/device-facts.txt"

# --- install + launch ---------------------------------------------------------
log "install + launch"
"$ADB" install -r "$APK" 2>&1 | tee -a "$EVIDENCE_DIR/run.log"
"$ADB" logcat -c
"$ADB" shell am start -n datomworld.demo/.MainActivity 2>&1 | tee -a "$EVIDENCE_DIR/run.log"
sleep 12   # first-frame compile + GPU probe + Impeller init

# Impeller backend selection (Vulkan vs OpenGLES) is logged by the engine at startup.
"$ADB" logcat -d -s flutter:I Impeller:I AndroidRuntime:E > "$EVIDENCE_DIR/startup-logcat.txt" || true
grep -iE 'impeller|vulkan|opengl|gpu' "$EVIDENCE_DIR/startup-logcat.txt" \
  > "$EVIDENCE_DIR/impeller-backend.txt" || true
"$ADB" shell screencap -p /sdcard/menu.png
"$ADB" pull /sdcard/menu.png "$EVIDENCE_DIR/00-menu.png" >/dev/null

# --- helper: tap a menu button by its visible label ---------------------------
tap_label() {
  local label="$1"
  "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  "$ADB" pull /sdcard/ui.xml "$EVIDENCE_DIR/ui-tmp.xml" >/dev/null 2>&1
  # bounds="[x1,y1][x2,y2]" on the node whose text= the label
  local bounds
  bounds="$(python3 - "$EVIDENCE_DIR/ui-tmp.xml" "$label" <<'PY'
import sys,re
xml=open(sys.argv[1],encoding='utf-8').read(); label=sys.argv[2]
for node in re.findall(r'<node[^>]*>', xml):
    if f'text="{label}"' in node:
        m=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if m:
            x1,y1,x2,y2=map(int,m.groups()); print((x1+x2)//2,(y1+y2)//2); break
PY
)"
  [[ -n "$bounds" ]] || { echo "button not found: $label" | tee -a "$EVIDENCE_DIR/run.log"; return 1; }
  # shellcheck disable=SC2086
  "$ADB" shell input tap $bounds
}

# --- per-feature capture ------------------------------------------------------
# label | slug | expected AppBar title
FEATURES=(
  "dao.gui Prototype|dao-gui|dao.gui demo"
  "Glowing Artifact Demo|artifact|Glowing Artifact"
  "Solar System Demo|solar-system|Solar System"
  "Earth and Moon Demo|earth-moon|Earth and Moon"
  "Voxel Demo|voxel|Voxel Demo"
)
i=0
for entry in "${FEATURES[@]}"; do
  i=$((i+1))
  IFS='|' read -r label slug title <<< "$entry"
  log "feature $i: $label"
  "$ADB" logcat -c
  tap_label "$label" || continue
  sleep 8   # let the scene animate + the backend-selection line emit
  "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  "$ADB" pull /sdcard/ui.xml "$EVIDENCE_DIR/$i-$slug-ui.xml" >/dev/null 2>&1
  "$ADB" logcat -d -s flutter:I Impeller:I AndroidRuntime:E DaoApp:I \
    > "$EVIDENCE_DIR/$i-$slug-logcat.txt" || true
  grep -E 'Flutter selected :software|frame rejected|:reason|Impeller|Vulkan|OpenGL' \
    "$EVIDENCE_DIR/$i-$slug-logcat.txt" > "$EVIDENCE_DIR/$i-$slug-backend-markers.txt" || true
  "$ADB" shell screencap -p "/sdcard/$slug.png"
  "$ADB" pull "/sdcard/$slug.png" "$EVIDENCE_DIR/$i-$slug.png" >/dev/null
  "$ADB" shell dumpsys gfxinfo datomworld.demo > "$EVIDENCE_DIR/$i-$slug-gfxinfo.txt" 2>&1 || true
  # confirm the feature screen is foreground, then return to the menu
  grep -q "$title" "$EVIDENCE_DIR/$i-$slug-ui.xml" \
    && echo "FOREGROUND OK: $title" | tee -a "$EVIDENCE_DIR/run.log" \
    || echo "FOREGROUND CHECK FAILED: expected '$title'" | tee -a "$EVIDENCE_DIR/run.log"
  "$ADB" shell input keyevent 4   # BACK -> Navigator.pop -> demo stop!
  sleep 3
done

log "DONE — evidence in $EVIDENCE_DIR"
echo "Next: fill the P1 runtime cells in the packet from the *-backend-markers.txt"
echo "and *-logcat.txt files, and attach the *.png screencaps. Emulator-only evidence:"
echo "the GPU probe refuses on qemu (reason :emulator), so every feature runs :software"
echo "here. Physical Vulkan / GLES-fallback / PowerVR behavior is P2's job."
