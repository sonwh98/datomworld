#!/usr/bin/env bash
# =============================================================================
# P2 Canvas-peer physical soak — one device class per invocation.
#
# Dispatch: collab/dao-postgraphics/1797736400000-engineer-p2-canvas-soak.prompt.md
# Plan:     packet 1797735000000 §P2.1 (procedures 1-5), README.md in this dir.
#
# Per feature (5 menu entries) it captures: cold launch + first capture,
# backend-selection markers, screencap, gfxinfo/meminfo, one slow HOME->5s->
# relaunch cycle, FAST_CYCLES fast <700 ms pause/resume cycles, the scroll/drag
# leg, and SUSTAINED_MIN minutes of sustained animation with 60 s samples.
# Logcat is dumped with -b all so ANR / system-buffer evidence is not lost.
#
# Variants:
#   canvas (default) — build in a disposable `git archive HEAD` copy with the
#     manifest EnableFlutterGPU meta-data flipped true->false, so :auto selects
#     :software (Canvas peer) for all five features on PHYSICAL hardware.
#     Production worktree untouched; copy removed on exit (KEEP_VARIANT=1 keeps).
#   shipped          — build the repo as-is; documents the retired-consumer
#     flutter_gpu leg (Vulkan) and the #196045 zero hazard (Mali GLES).
#
# Usage:
#   ANDROID_SERIAL=<physical serial> bash tools/p2-soak/soak-canvas-peer.sh <vulkan|mali-gles|powervr>
# Env: SOAK_VARIANT, SKIP_BUILD=1, SUSTAINED_MIN=10, FAST_CYCLES=20, EVIDENCE_DIR,
#      MENU_TAPS="x,y x,y x,y x,y x,y", CALIBRATE=1, KEEP_VARIANT=1, ADB,
#      FORCE_UNFIXED_SDK=1 (loud escape hatch; stamps the run invalid-for-P2.0)
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CLASS="${1:-}"
case "$CLASS" in
  vulkan|mali-gles|powervr) ;;
  *) echo "usage: ANDROID_SERIAL=<serial> bash tools/p2-soak/soak-canvas-peer.sh <vulkan|mali-gles|powervr>"; exit 64 ;;
esac
SERIAL="${ANDROID_SERIAL:?set ANDROID_SERIAL to a PHYSICAL device serial (enumerate-devices.sh)}"
VARIANT="${SOAK_VARIANT:-canvas}"
case "$VARIANT" in canvas|shipped) ;; *) echo "SOAK_VARIANT must be canvas|shipped"; exit 64 ;; esac
SUSTAINED_MIN="${SUSTAINED_MIN:-10}"
FAST_CYCLES="${FAST_CYCLES:-20}"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
EVIDENCE_DIR="${EVIDENCE_DIR:-$ROOT/collab/dao-postgraphics/1797736400000-p2-soak-evidence/runs/$CLASS-$VARIANT-$STAMP}"
mkdir -p "$EVIDENCE_DIR"

ADB="${ADB:-adb}"
command -v "$ADB" >/dev/null 2>&1 || ADB="$HOME/.local/share/mise/installs/android-sdk/1.0/platform-tools/adb"
command -v "$ADB" >/dev/null 2>&1 || { echo "adb not found (set ADB=...)"; exit 1; }
ad() { "$ADB" -s "$SERIAL" "$@"; }
prop() { ad shell getprop "$1" | tr -d '\r'; }
log() { printf '\n=== %s ===\n' "$*" | tee -a "$EVIDENCE_DIR/run.log"; }
now() { date -u +%Y-%m-%dT%H:%M:%SZ; }

# --- physical-device gate + SDK precondition ---------------------------------
[[ "$(prop ro.kernel.qemu)" == "1" ]] && {
  echo "REFUSED: $SERIAL is an emulator (ro.kernel.qemu=1). Packet P2.3: the emulator"
  echo "cannot represent any P2 physical class. Use a physical device serial."
  exit 1
}
PIN="$(grep -m1 'flutter = { version = "' "$ROOT/mise.toml" | sed 's/.*version = "\([^"]*\)".*/\1/')"
SDK_OK=1
case "$PIN" in
  3.52.*|3.5[3-9].*|3.[6-9][0-9].*|[4-9].*) ;;
  *) SDK_OK=0 ;;
esac
if [[ "$SDK_OK" != "1" && "${FORCE_UNFIXED_SDK:-0}" != "1" ]]; then
  echo "REFUSED: mise pin $PIN does not contain #195927 (verified container: beta"
  echo "3.52.0-0.2.pre; see collab/.../1797736400000-p2-soak-evidence/sdk-pin-resolution.md)."
  echo "Bump the pin (owner-signed) or set FORCE_UNFIXED_SDK=1 to run a run that is"
  echo "stamped INVALID for the P2.0 readback-ANR precondition."
  exit 2
fi

log "class=$CLASS variant=$VARIANT serial=$SERIAL pin=$PIN sdk_ok=$SDK_OK started=$(now)"
bash "$ROOT/tools/p2-soak/enumerate-devices.sh" "$EVIDENCE_DIR/device-census.txt" || true
OBSERVED_CLASS="$(awk -F'\t' -v s="$SERIAL" '$1==s{print $10}' "$EVIDENCE_DIR/device-census.txt" 2>/dev/null || true)"
if [[ "$OBSERVED_CLASS" != "$CLASS" ]]; then
  log "CLASS-MISMATCH: requested $CLASS, census says ${OBSERVED_CLASS:-unknown}. Run continues but checklist row 1 FAILS."
fi

# --- build -------------------------------------------------------------------
VDIR=""
cleanup() {
  if [[ -n "$VDIR" && "${KEEP_VARIANT:-0}" != "1" ]]; then rm -rf "$VDIR"; fi
}
trap cleanup EXIT
if [[ "${SKIP_BUILD:-0}" != "1" ]]; then
  if [[ "$VARIANT" == "canvas" ]]; then
    VDIR="$(mktemp -d /tmp/p2-soak-canvas-XXXXXX)"
    log "canvas variant: disposable copy of HEAD at $VDIR (production tree untouched)"
    git -C "$ROOT" archive HEAD | tar -x -C "$VDIR"
    MAN="$VDIR/android/app/src/main/AndroidManifest.xml"
    sed -i.bak '/EnableFlutterGPU/{n;s/android:value="true"/android:value="false"/;}' "$MAN"
    grep -A1 'EnableFlutterGPU' "$MAN" | grep -q 'android:value="false"' || {
      echo "variant flip failed: EnableFlutterGPU not false in $MAN"; exit 1; }
    BUILD_DIR="$VDIR"
  else
    BUILD_DIR="$ROOT"
  fi
  ( cd "$BUILD_DIR"
    mise trust >/dev/null 2>&1 || true
    log "cljd compile (datomworld.demo.main) in $BUILD_DIR"
    mise exec -- clj -M:clojuredart:cljd compile 2>&1 | tee "$EVIDENCE_DIR/build-cljd.log"
    mise exec -- flutter pub get 2>&1 | tee "$EVIDENCE_DIR/pub-get.log"
    mise exec -- flutter build apk --debug 2>&1 | tee "$EVIDENCE_DIR/build-apk.log"
    mise exec -- flutter --version 2>&1 | tee "$EVIDENCE_DIR/flutter-version.txt"
  )
  APK="$BUILD_DIR/build/app/outputs/flutter-apk/app-debug.apk"
elif [[ "$VARIANT" == "canvas" ]]; then
  # A repo-root APK is a SHIPPED build; reusing it for the canvas variant would
  # silently soak the wrong peer. Require the prior canvas APK explicitly.
  APK="${VARIANT_APK:?SKIP_BUILD=1 with SOAK_VARIANT=canvas requires VARIANT_APK=<prior canvas APK path from its build-info.txt>}"
else
  APK="$ROOT/build/app/outputs/flutter-apk/app-debug.apk"
fi
[[ -f "$APK" ]] || { echo "APK missing: $APK (run without SKIP_BUILD)"; exit 1; }
{
  echo "variant=$VARIANT"
  echo "head=$(git -C "$ROOT" rev-parse HEAD)"
  echo "pin=$PIN sdk_ok=$SDK_OK forced_unfixed=${FORCE_UNFIXED_SDK:-0}"
  echo "apk=$APK"
  echo "apk_sha256=$(shasum -a 256 "$APK" | awk '{print $1}')"
  if [[ "$VARIANT" == "canvas" && "${SKIP_BUILD:-0}" != "1" ]]; then
    echo "enable_flutter_gpu=$(grep -A1 'EnableFlutterGPU' "$VDIR/android/app/src/main/AndroidManifest.xml" | grep -o 'value="[a-z]*"')"
  elif [[ "$VARIANT" == "canvas" ]]; then
    echo "enable_flutter_gpu=unknown (SKIP_BUILD=1; verify against the prior canvas run's build-info.txt)"
  else
    echo "enable_flutter_gpu=$(grep -A1 'EnableFlutterGPU' "$ROOT/android/app/src/main/AndroidManifest.xml" | grep -o 'value="[a-z]*"')"
  fi
} | tee "$EVIDENCE_DIR/build-info.txt"

# --- install + launch + startup facts ----------------------------------------
log "install + launch $(now)"
ad install -r "$APK" 2>&1 | tee -a "$EVIDENCE_DIR/run.log"
ad logcat -c || true
ad shell am start -n datomworld.demo/.MainActivity 2>&1 | tee -a "$EVIDENCE_DIR/run.log"
sleep 12
ad logcat -b all -d > "$EVIDENCE_DIR/startup-logcat.txt" || true
grep -iE 'Using the Impeller|Vulkan|OpenGLES' "$EVIDENCE_DIR/startup-logcat.txt" \
  > "$EVIDENCE_DIR/impeller-backend.txt" || true
ad shell screencap -p /sdcard/p2-menu.png
ad pull /sdcard/p2-menu.png "$EVIDENCE_DIR/00-menu.png" >/dev/null
SIZE_LINE="$(ad shell wm size | tr -d '\r' | grep -v '^$' | tail -1)"
W="${SIZE_LINE##* }"; W="${W%x*}"; H="${SIZE_LINE##*x}"
echo "wm_size=${W}x${H}" | tee -a "$EVIDENCE_DIR/build-info.txt"

# --- tap calibration (reference: P1 menu screencap at 1080x2160) --------------
REF_TAPS=("540,727" "540,960" "540,1192" "540,1423" "540,1654")
TAPS=()
if [[ -n "${MENU_TAPS:-}" ]]; then
  read -r -a TAPS <<< "$MENU_TAPS"
else
  for t in "${REF_TAPS[@]}"; do
    TAPS+=("$(awk -v x="${t%,*}" -v y="${t#*,}" -v w="$W" -v h="$H" \
      'BEGIN{printf "%d,%d", int(x*w/1080+0.5), int(y*h/2160+0.5)}')")
  done
fi
[[ "${#TAPS[@]}" == "5" ]] || { echo "need exactly 5 taps (MENU_TAPS)"; exit 1; }
log "taps for ${W}x${H}: ${TAPS[*]}"
if [[ "${CALIBRATE:-0}" == "1" ]]; then
  log "CALIBRATE=1: review 00-menu.png against the taps above, then re-run without CALIBRATE (or set MENU_TAPS)."
  exit 0
fi
tap() { ad shell input tap "${1%,*}" "${1#*,}"; }
swipe() { ad shell input swipe "$1" "$2" "$3" "$4" "${5:-300}"; }

HARD_MARKERS='ANR in datomworld\.demo|BufferQueue has been abandoned|osup_sync_object_wait'
SOFT_MARKERS='Flutter selected :software for :auto|frame rejected|Using the Impeller|nativeSurfaceDestroyed|glReadPixels'

capture() { # capture <slug> <outfile-suffix>
  ad shell screencap -p "/sdcard/p2-$1.png"
  ad pull "/sdcard/p2-$1.png" "$EVIDENCE_DIR/$2.png" >/dev/null
  ad logcat -b all -d > "$EVIDENCE_DIR/$2-logcat.txt" || true
  grep -E "$HARD_MARKERS|$SOFT_MARKERS" "$EVIDENCE_DIR/$2-logcat.txt" \
    > "$EVIDENCE_DIR/$2-markers.txt" || true
  ad shell dumpsys gfxinfo datomworld.demo > "$EVIDENCE_DIR/$2-gfxinfo.txt" 2>&1 || true
  ad shell dumpsys meminfo datomworld.demo > "$EVIDENCE_DIR/$2-meminfo.txt" 2>&1 || true
}
resume_slow() { # one HOME -> 5 s -> task-forward cycle
  ad shell input keyevent KEYCODE_HOME; sleep 5
  ad shell am start -n datomworld.demo/.MainActivity >/dev/null; sleep 4
}
resume_fast() { # FAST_CYCLES pause/resume pairs, each < 700 ms
  local n
  for ((n=1; n<=FAST_CYCLES; n++)); do
    ad shell input keyevent KEYCODE_HOME; sleep 0.3
    ad shell am start -n datomworld.demo/.MainActivity >/dev/null; sleep 0.3
  done
}

FEATURES=(
  "dao-gui|dao.gui demo|scroll"
  "artifact|Glowing Artifact|drag+sustained"
  "solar-system|Solar System|sustained"
  "earth-moon|Earth and Moon|drag+sustained"
  "voxel|Voxel Demo|drag+sustained"
)
i=0
for entry in "${FEATURES[@]}"; do
  i=$((i+1))
  IFS='|' read -r slug title legs <<< "$entry"
  log "feature $i: $slug (legs: $legs) $(now)"
  ad logcat -c || true
  ad shell dumpsys gfxinfo datomworld.demo reset >/dev/null 2>&1 || true
  tap "${TAPS[$((i-1))]}"
  sleep 8
  capture "$slug" "f$i-$slug-cold"
  ad shell uiautomator dump /sdcard/p2-ui.xml >/dev/null 2>&1 || true
  ad pull /sdcard/p2-ui.xml "$EVIDENCE_DIR/f$i-$slug-ui.xml" >/dev/null 2>&1 || true
  grep -q "$title" "$EVIDENCE_DIR/f$i-$slug-ui.xml" 2>/dev/null \
    && echo "FOREGROUND OK: $title" | tee -a "$EVIDENCE_DIR/run.log" \
    || echo "FOREGROUND CHECK FAILED: expected '$title' (uiautomator may not see Flutter text; verify screencap)" | tee -a "$EVIDENCE_DIR/run.log"

  resume_slow
  capture "$slug" "f$i-$slug-resume"
  resume_fast
  capture "$slug" "f$i-$slug-fastcycles"

  case "$legs" in
    *scroll*)
      log "scroll leg: dao.gui ListView swipes (menu Column is non-scrollable by construction)"
      for s in 1 2 3 4 5 6 7 8 9 10; do
        if (( s % 2 == 1 )); then
          swipe "$((W/2))" "$((H*79/100))" "$((W/2))" "$((H*32/100))" 300
        else
          swipe "$((W/2))" "$((H*32/100))" "$((W/2))" "$((H*79/100))" 300
        fi
        [[ $s == 5 ]] && capture "$slug" "f$i-$slug-scroll-mid"
      done
      capture "$slug" "f$i-$slug-scroll-end"
      ;;
  esac
  case "$legs" in
    *drag*)
      log "drag-look leg: m/Listener pointer swipes on the frame surface"
      for s in 1 2 3 4 5 6; do
        if (( s % 2 == 1 )); then
          swipe "$((W/2))" "$((H/2))" "$((W*7/10))" "$((H*4/10))" 400
        else
          swipe "$((W*7/10))" "$((H*4/10))" "$((W/2))" "$((H/2))" 400
        fi
      done
      capture "$slug" "f$i-$slug-drag"
      ;;
  esac
  case "$legs" in
    *sustained*)
      log "sustained leg: ${SUSTAINED_MIN} min animating, 60 s samples"
      for ((m=1; m<=SUSTAINED_MIN; m++)); do
        sleep 60
        {
          echo "sample=$m at=$(now)"
          ad shell dumpsys gfxinfo datomworld.demo 2>&1
          ad shell dumpsys meminfo datomworld.demo 2>&1
          ad shell dumpsys battery 2>&1 | grep -i temperature || true
        } > "$EVIDENCE_DIR/f$i-$slug-sustained-$(printf '%02d' "$m").txt"
      done
      capture "$slug" "f$i-$slug-sustained-end"
      ;;
  esac
  ad shell input keyevent 4   # BACK -> Navigator.pop -> demo stop!
  sleep 3
done

# --- summary -----------------------------------------------------------------
ad logcat -b all -d > "$EVIDENCE_DIR/final-logcat.txt" || true
{
  echo "class=$CLASS observed_class=${OBSERVED_CLASS:-unknown} variant=$VARIANT serial=$SERIAL"
  echo "pin=$PIN sdk_ok=$SDK_OK forced_unfixed=${FORCE_UNFIXED_SDK:-0} finished=$(now)"
  [[ "$SDK_OK" == "1" ]] || echo "SDK-PRECONDITION-FAILED: run is INVALID for P2.0 (unfixed SDK)"
  [[ "$OBSERVED_CLASS" == "$CLASS" ]] || echo "CLASS-MISMATCH: requested $CLASS vs census ${OBSERVED_CLASS:-unknown}"
  for pat in 'ANR in datomworld\.demo' 'BufferQueue has been abandoned' 'osup_sync_object_wait' \
             'nativeSurfaceDestroyed' 'glReadPixels' 'Flutter selected :software for :auto' \
             'frame rejected'; do
    printf '%s\t%s\n' "$(grep -hE "$pat" "$EVIDENCE_DIR"/*-logcat.txt 2>/dev/null | wc -l | tr -d ' ')" "$pat"
  done
  echo "impeller_backend=$(grep -m1 -o 'Using the Impeller rendering backend ([A-Za-z]*)' "$EVIDENCE_DIR/impeller-backend.txt" || true)"
  echo "Review against tools/p2-soak/CHECKLIST.md. Screencap blank/zero/partial verdicts are human reviews."
} | tee "$EVIDENCE_DIR/run-summary.txt"

HARD_COUNT="$(grep -hE "$HARD_MARKERS" "$EVIDENCE_DIR"/*-logcat.txt 2>/dev/null | wc -l | tr -d ' ')" || true
log "DONE — evidence in $EVIDENCE_DIR (hard-marker lines: $HARD_COUNT)"
[[ "$HARD_COUNT" == "0" ]] || exit 1
[[ "$SDK_OK" == "1" ]] || exit 2