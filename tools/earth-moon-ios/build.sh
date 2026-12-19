#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
ROOT=$PWD
STAGE="$ROOT/build/ios-app"
SDL="$STAGE/SDL3-3.2.28"
ARCHIVE="$STAGE/SDL3-3.2.28.tar.gz"
SDK=$(xcrun --sdk iphonesimulator --show-sdk-path)
CHEZ=${CHEZ_IOS_ROOT:-/tmp/chez-ios-src}
PREFIX=${CHEZ_IOS_PREFIX:-/tmp/chez-ios-prefix}
mkdir -p "$STAGE"
if [[ ! -f "$ARCHIVE" ]]; then curl -fL --max-time 120 https://www.libsdl.org/release/SDL3-3.2.28.tar.gz -o "$ARCHIVE"; fi
echo '1330671214d146f8aeb1ed399fc3e081873cdb38b5189d1f8bb6ab15bbc04211  '"$ARCHIVE" | shasum -a 256 -c -
[[ -d "$SDL" ]] || tar -xzf "$ARCHIVE" -C "$STAGE"
if [[ ! -f "$STAGE/sdl-build/CMakeCache.txt" ]]; then
cmake -S "$SDL" -B "$STAGE/sdl-build" -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT=iphonesimulator -DCMAKE_OSX_ARCHITECTURES=arm64 -DCMAKE_OSX_DEPLOYMENT_TARGET=15.0 -DSDL_SHARED=OFF -DSDL_STATIC=ON -DSDL_TESTS=OFF -DSDL_AUDIO=OFF -DSDL_CAMERA=OFF -DSDL_HAPTIC=OFF -DSDL_HIDAPI=OFF -DSDL_JOYSTICK=OFF -DSDL_SENSOR=OFF -DSDL_RENDER=OFF -DSDL_OPENGLES=OFF -DCMAKE_BUILD_TYPE=Release > "$STAGE/sdl-configure.log" 2>&1
fi
timeout 300s cmake --build "$STAGE/sdl-build" -j6 > "$STAGE/sdl-build.log" 2>&1
(cd native/jolt-wgpu && timeout 600s cargo +1.100.1 rustc --lib --crate-type staticlib --features legacy-abi,test-readback --release --locked --target aarch64-apple-ios-sim) > "$STAGE/rust-build.log" 2>&1
LIB="$ROOT/native/jolt-wgpu/target/aarch64-apple-ios-sim/release/libjolt_wgpu.a"
file "$LIB" | tee "$STAGE/staticlib-file.txt"
lipo -info "$LIB" | tee "$STAGE/staticlib-lipo.txt"
mkdir -p "$STAGE/app/Payload/DatomWorld.app" "$STAGE/assets"
APP="$STAGE/app/Payload/DatomWorld.app"
clojure -M tools/earth-moon-ios/encode.clj "$STAGE/assets" | tee "$STAGE/encode.log"
xcrun --sdk iphonesimulator clang -target arm64-apple-ios-simulator -isysroot "$SDK" -arch arm64 -miphoneos-version-min=15.0 -I"$CHEZ/tpb64l/boot/tpb64l" -I"$CHEZ/tpb64l/c" -c tools/earth-moon-ios/chez_entry.c -o "$STAGE/chez-entry.o"
xcrun --sdk iphonesimulator clang -target arm64-apple-ios-simulator -isysroot "$SDK" -arch arm64 -miphoneos-version-min=15.0 -std=c11 -I"$CHEZ/tpb64l/boot/tpb64l" -c tools/chez-ios-sim/registration.c -o "$STAGE/registration.o"
xcrun --sdk iphonesimulator clang -target arm64-apple-ios-simulator -isysroot "$SDK" -arch arm64 -miphoneos-version-min=15.0 -O2 -Wall -Wextra -Werror=tautological-compare -Werror=type-limits -DSDL_PLATFORM_IOS=1 -DSDL_PLATFORM_UIKIT=1 -I"$SDL/include" -c tools/earth-moon-ios/main.c -o "$STAGE/main.o"
xcrun --sdk iphonesimulator clang -target arm64-apple-ios-simulator -isysroot "$SDK" -arch arm64 -miphoneos-version-min=15.0 "$STAGE/chez-entry.o" "$STAGE/registration.o" "$STAGE/main.o" "$LIB" "$CHEZ/tpb64l/boot/tpb64l/libkernel.a" "$CHEZ/tpb64l/zlib/libz.a" "$CHEZ/tpb64l/lz4/lib/liblz4.a" "$PREFIX/lib/libffi.a" "$STAGE/sdl-build/libSDL3.a" -framework UIKit -framework Foundation -framework CoreHaptics -framework CoreMotion -framework OpenGLES -framework AVFoundation -framework AudioToolbox -framework GameController -framework CoreMedia -framework CoreVideo -framework CoreBluetooth -framework Metal -framework QuartzCore -framework CoreGraphics -framework CoreFoundation -framework CoreVideo -framework IOSurface -framework IOKit -lobjc -lm -o "$APP/DatomWorld"
cp tools/earth-moon-ios/Info.plist "$APP/Info.plist"
cp tools/earth-moon-ios/AppIcon120.png tools/earth-moon-ios/AppIcon180.png "$APP/"
cp -R "$STAGE/assets/." "$APP/"
cp "$CHEZ/tpb64l/boot/tpb64l/scheme.boot" "$APP/scheme.boot"
cp "$CHEZ/tpb64l/boot/tpb64l/petite.boot" "$APP/petite.boot"
printf 'APPL????' > "$APP/PkgInfo"
codesign --force --sign - "$APP"
echo "IOS_APP_BUILD PASS app=$APP"
file "$APP/DatomWorld"
