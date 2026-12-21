#!/usr/bin/env bash
# =============================================================================
# P2 device census — which physical Android devices are attached, and which
# soak class (packet P2.1) each one can represent.
#
# Dispatch: collab/dao-postgraphics/1797736400000-engineer-p2-canvas-soak.prompt.md
# Read-only: getprop / dumpsys SurfaceFlinger / pm list features. Changes nothing.
#
# Class heuristics (confirm against CHECKLIST.md row 1 before trusting a run):
#   emulator-excluded : ro.kernel.qemu=1 (cannot represent any P2 class)
#   powervr           : GLES renderer string contains PowerVR / IMG
#   mali-gles         : ro.vendor.build.version.sdk <= 31 AND (MediaTek platform
#                       OR Mali GLES renderer)  -> Impeller OpenGLES fallback
#   vulkan            : android.hardware.vulkan.* feature present (modern path)
#   unknown           : none of the above matched -> human classification needed
#
# Usage: bash tools/p2-soak/enumerate-devices.sh [output-file]
#        default output: ./device-census.txt
# =============================================================================
set -euo pipefail

ADB="${ADB:-adb}"
command -v "$ADB" >/dev/null 2>&1 || ADB="$HOME/.local/share/mise/installs/android-sdk/1.0/platform-tools/adb"
command -v "$ADB" >/dev/null 2>&1 || { echo "adb not found (set ADB=...)"; exit 1; }
OUT="${1:-device-census.txt}"

prop() { "$ADB" -s "$1" shell getprop "$2" | tr -d '\r'; }

{
  printf 'serial\tmodel\tplatform\thardware\tvendor_sdk\tapi_sdk\tqemu\tgles_renderer\tvulkan_feature\tclass\n'
  for serial in $("$ADB" devices | awk 'NR>1 && $2=="device"{print $1}'); do
    model="$(prop "$serial" ro.product.model)"
    platform="$(prop "$serial" ro.board.platform)"
    hardware="$(prop "$serial" ro.hardware)"
    vendor_sdk="$(prop "$serial" ro.vendor.build.version.sdk)"
    api_sdk="$(prop "$serial" ro.build.version.sdk)"
    qemu="$(prop "$serial" ro.kernel.qemu)"
    gles="$("$ADB" -s "$serial" shell dumpsys SurfaceFlinger 2>/dev/null | grep -m1 -i 'GLES:' | tr -d '\r' | sed 's/^[[:space:]]*//')" || true
    vulkan="$("$ADB" -s "$serial" shell pm list features 2>/dev/null | grep -m1 'android.hardware.vulkan' | tr -d '\r')" || true
    class=unknown
    if [[ "$qemu" == "1" ]]; then
      class=emulator-excluded
    elif echo "$gles" | grep -qi 'powervr\|img'; then
      class=powervr
    elif [[ "$vendor_sdk" =~ ^[0-9]+$ ]] && (( vendor_sdk <= 31 )) \
         && { echo "$platform" | grep -qi 'mt\|mediatek' || echo "$gles" | grep -qi 'mali'; }; then
      class=mali-gles
    elif [[ -n "$vulkan" ]]; then
      class=vulkan
    fi
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
      "$serial" "$model" "$platform" "$hardware" "$vendor_sdk" "$api_sdk" "$qemu" "$gles" "$vulkan" "$class"
  done
} | tee "$OUT"

echo
echo "Census written to $OUT. Classes with no row = EXECUTION-PENDING-HARDWARE."
echo "Emulator rows are excluded from P2 by packet P2.3 (qemu forces :software)."