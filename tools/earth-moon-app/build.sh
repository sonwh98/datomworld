#!/usr/bin/env bash
# Manual APK assembly; no Gradle, Maven Android plugin or runtime image decoder.
set -euo pipefail
cd "$(dirname "$0")/../.."
sdk=${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}
[[ -f "$sdk/platforms/android-36/android.jar" ]] || sdk=$HOME/Library/Android/sdk
ndk=${ANDROID_NDK_HOME:-$HOME/.local/share/mise/installs/android-sdk/1.0/ndk/28.2.13676358}
bt="$sdk/build-tools/36.1.0"
stage="$PWD/build/android-app"
sdl="$stage/SDL3-3.2.28"
archive="$stage/SDL3-3.2.28.tar.gz"
mkdir -p "$stage"
if [[ ! -f "$archive" ]]; then curl -fL https://www.libsdl.org/release/SDL3-3.2.28.tar.gz -o "$archive"; fi
echo '1330671214d146f8aeb1ed399fc3e081873cdb38b5189d1f8bb6ab15bbc04211  '"$archive" | shasum -a 256 -c -
[[ -d "$sdl" ]] || tar -xzf "$archive" -C "$stage"
cmake -S "$sdl" -B "$stage/sdl-build" \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 \
  -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TESTS=OFF -DCMAKE_BUILD_TYPE=Release > "$stage/sdl-configure.log" 2>&1
cmake --build "$stage/sdl-build" -j6 > "$stage/sdl-build.log" 2>&1
ANDROID_NDK_HOME="$ndk" bash native/jolt-wgpu/probes/android/build.sh --features legacy-abi > "$stage/gpu-build.log" 2>&1
mode=${1:-scene}
flags=()
if [[ "$mode" == smoke ]]; then flags+=(-DAPP_SMOKE); elif [[ "$mode" != scene ]]; then echo 'usage: build.sh [smoke|scene]' >&2;exit 2; fi
if [[ "$mode" == scene ]]; then
  if [[ ! -s build/assets/earth_1024.rgba || ! -s build/assets/moon_512.rgba ]]; then
    if command -v sips >/dev/null 2>&1; then
      bash tools/convert-earth-moon-assets.sh
    else
      echo 'RGBA source assets unavailable; encoder will use procedural Earth/Moon textures'
    fi
  else
    echo 'RGBA source assets reused from build/assets'
  fi
  clojure -M tools/earth-moon-app/encode.clj "$stage/assets"
fi
mkdir -p "$stage/apk/lib/arm64-v8a" "$stage/classes" "$stage/dex"
cp "$stage/sdl-build/libSDL3.so" native/jolt-wgpu/target/aarch64-linux-android/release/libjolt_wgpu.so "$stage/apk/lib/arm64-v8a/"
"$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android28-clang" \
  -shared -fPIC -O2 -Wall -Wextra -Werror=tautological-compare -Werror=type-limits ${flags[@]+"${flags[@]}"} -I"$sdl/include" \
  tools/earth-moon-app/main.c -L"$stage/apk/lib/arm64-v8a" -lSDL3 -ljolt_wgpu -llog -lm \
  -Wl,--no-undefined -Wl,-z,max-page-size=16384 -o "$stage/apk/lib/arm64-v8a/libmain.so"
find "$sdl/android-project/app/src/main/java" tools/earth-moon-app/java -name '*.java' > "$stage/java-sources.txt"
javac --release 8 -classpath "$sdk/platforms/android-36/android.jar" -d "$stage/classes" @"$stage/java-sources.txt"
find "$stage/classes" -name '*.class' > "$stage/class-files.txt"
"$bt/d8" --min-api 28 --lib "$sdk/platforms/android-36/android.jar" --output "$stage/dex" @"$stage/class-files.txt"
"$bt/aapt2" compile --dir tools/earth-moon-app/res -o "$stage/resources.zip"
assets=(); [[ "$mode" == smoke ]] || assets=(-A "$stage/assets")
manifest=tools/earth-moon-app/AndroidManifest.xml
if [[ -n ${APP_ID:-} && "$APP_ID" != world.datom ]]; then
  manifest="$stage/AndroidManifest-$APP_ID.xml"
  sed -e "s/package=\"world.datom\"/package=\"$APP_ID\"/" -e 's/android:name=\".MainActivity\"/android:name=\"world.datom.MainActivity\"/' tools/earth-moon-app/AndroidManifest.xml > "$manifest"
fi
"$bt/aapt2" link -o "$stage/base.apk" --manifest "$manifest" \
  -I "$sdk/platforms/android-36/android.jar" ${assets[@]+"${assets[@]}"} "$stage/resources.zip"
cp "$stage/base.apk" "$stage/unsigned.apk"
cp "$stage/dex/classes.dex" "$stage/apk/"
(cd "$stage/apk" && zip -q -r "$stage/unsigned.apk" classes.dex lib)
"$bt/zipalign" -f -p 4 "$stage/unsigned.apk" "$stage/aligned.apk"
# Keystore is local build state; generated once and reused, never checked in.
if [[ ! -f "$stage/debug.keystore" ]]; then
  keytool -genkeypair -keystore "$stage/debug.keystore" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname 'CN=Android Debug,O=datom.world,C=VN'
fi
"$bt/apksigner" sign --ks "$stage/debug.keystore" --ks-pass pass:android \
  --out "$stage/datomworld.apk" "$stage/aligned.apk"
"$bt/apksigner" verify --verbose "$stage/datomworld.apk"
echo "APP_BUILD PASS mode=$mode apk=$stage/datomworld.apk"
