#!/usr/bin/env bash
# Builds the command-line harness into <run dir>: a directory laid out like the
# app bundle (stage.sh) plus a `scheme` executable whose entry point is the
# app's own dao_ios_run. It is the app without UIKit. Spawned on the simulator
# as:  <run>/scheme -Srepro -M:jolt <script in project/> [args]
#
# Used by probe.sh (does the runtime boot and bind the ABI?) and warm.sh (warm
# the loader's AOT cache with the driver's require closure).
#
# Usage: tools/earth-moon-ios-app/harness.sh <run dir>
# Env:   CHEZ_IOS_ROOT / CHEZ_IOS_PREFIX / JOLT_HOME / JOLT_WGPU_ARCHIVE
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
bash "$ROOT/tools/earth-moon-mobile/build.sh" ios-sim
TOOLS="$ROOT/tools/earth-moon-ios-app"
RUN=${1:?usage: harness.sh <run dir>}
CHEZ=${CHEZ_IOS_ROOT:-/tmp/chez-ios-src}
PREFIX=${CHEZ_IOS_PREFIX:-/tmp/chez-ios-prefix}
ARCHIVE=${JOLT_WGPU_ARCHIVE:-$ROOT/build/ios-app-toolchain/cargo/aarch64-apple-ios-sim/release/libjolt_wgpu.a}
SDK=$(xcrun --sdk iphonesimulator --show-sdk-path)
MIN_IOS=15.0
for f in "$CHEZ/tpb64l/boot/tpb64l/libkernel.a" "$PREFIX/lib/libffi.a" "$ARCHIVE"; do
  [[ -f "$f" ]] || { echo "IOS_HARNESS missing $f (run toolchain.sh)" >&2; exit 2; }
done
rm -rf "$RUN"
"$TOOLS/stage.sh" "$RUN" > "$RUN.stage.log"
rm -f "$RUN.stage.log"

CLANG=(xcrun --sdk iphonesimulator clang -target arm64-apple-ios-simulator -isysroot "$SDK"
       -arch arm64 -miphoneos-version-min=$MIN_IOS)
INC=(-I"$CHEZ/tpb64l/boot/tpb64l" -I"$CHEZ/tpb64l/c" -I"$CHEZ/c" -I"$ROOT/ios/Native")

echo "IOS_HARNESS linking the app's native files"
"${CLANG[@]}" "${INC[@]}" -Wall -Wextra -Werror -c "$TOOLS/probe_main.c" -o "$RUN/probe-main.o"
"${CLANG[@]}" "${INC[@]}" -Wall -Wextra -Werror -c "$ROOT/ios/Native/dao_chez.c" -o "$RUN/dao-chez.o"
"${CLANG[@]}" "${INC[@]}" -Wall -Wextra -Werror -c "$ROOT/ios/Native/dao_ios.c" -o "$RUN/dao-ios.o"
"${CLANG[@]}" "${INC[@]}" -Wall -Wextra -Werror -c "$ROOT/ios/Native/dao_ios_runtime.m" -o "$RUN/dao-ios-runtime.o"
"${CLANG[@]}" "$RUN/probe-main.o" "$RUN/dao-chez.o" "$RUN/dao-ios.o" "$RUN/dao-ios-runtime.o" \
  "$ROOT/build/earth-moon-mobile/ios-sim/libearth_moon_hash.a" "$ARCHIVE" "$CHEZ/tpb64l/boot/tpb64l/libkernel.a" "$CHEZ/tpb64l/zlib/libz.a" \
  "$CHEZ/tpb64l/lz4/lib/liblz4.a" "$PREFIX/lib/libffi.a" \
  -framework UIKit -framework Foundation -framework Metal -framework QuartzCore \
  -framework CoreGraphics -framework CoreFoundation -framework CoreVideo -framework IOSurface \
  -framework IOKit -lobjc -lm -o "$RUN/scheme"
rm -f "$RUN"/*.o
echo "IOS_HARNESS PASS exe=$RUN/scheme"
