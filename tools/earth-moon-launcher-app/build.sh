#!/usr/bin/env bash
# Builds the Earth/Moon launcher app APK for an aarch64 Android device or
# emulator. Everything the app needs at runtime is bundled: the jolt Android
# release, its Termux-built libraries, the jolt-wgpu cdylib, the two relay
# halves, and the portable program (sources, the driver, textures).
#
#   bash tools/earth-moon-launcher-app/build.sh            build the APK
#   bash tools/earth-moon-launcher-app/build.sh install    ... and adb install it
#   bash tools/earth-moon-launcher-app/build.sh run        ... install, then launch
#
# Inputs (all optional overrides):
#   ANDROID_JOLT         jolt aarch64-android release executable (v0.8.32)
#   ANDROID_JOLT_LIBS    directory with the Termux-built libraries jolt needs:
#                        libncursesw.so.6(.5), libuuid.so, libiconv.so,
#                        libandroid-posix-semaphore.so
#   EARTHMOON_CDYLIB     a prebuilt legacy-abi,test-readback libjolt_wgpu.so;
#                        by default one is built from this tree
#   EARTHMOON_ASSETS     directory with earth_1024.rgba and moon_512.rgba
#                        (bb assets:earth-moon-rgba); procedural textures
#                        are used when they are absent
#   ANDROID_NDK_HOME     NDK 27 (default: the mise-managed SDK's)
#   ANDROID_HOME         Android SDK with build-tools and platforms;android-36
#   JAVA_HOME            a JDK 17+ (default: Android Studio's JBR)
#   GRADLE               a Gradle 8.14 executable
#
# Do not run under `mise exec`: the repository's pinned Rust lacks the
# aarch64-linux-android target the cdylib build needs; the script puts rustup's
# stable toolchain first on PATH instead.
set -euo pipefail

TOOL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$TOOL_DIR/../.." && pwd)"
OUT="$ROOT/build/android-launcher"
ABI=arm64-v8a
JNI="$OUT/jniLibs/$ABI"
ASSETS="$OUT/assets"
PROGRAM="$OUT/program"

ANDROID_JOLT="${ANDROID_JOLT:-/tmp/w5e-e1/jolt-v0.8.32-aarch64-android/jolt}"
ANDROID_JOLT_LIBS="${ANDROID_JOLT_LIBS:-/tmp/w5e-e1/lib}"
EARTHMOON_CDYLIB="${EARTHMOON_CDYLIB:-}"
EARTHMOON_ASSETS="${EARTHMOON_ASSETS:-$ROOT/build/assets}"
MISE_SDK="$HOME/.local/share/mise/installs/android-sdk/1.0"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$MISE_SDK/ndk/27.0.12077973}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export PATH="$HOME/.cargo/bin:$PATH"

say() { printf '\n== %s\n' "$*"; }
die() { printf 'build.sh: %s\n' "$*" >&2; exit 1; }

need() { [[ -e "$1" ]] || die "missing: $1 (see the header for how to provide it)"; }

[[ "$(uname -s)" == Darwin ]] || die "this script was written for the macOS build host"
need "$ANDROID_JOLT"
need "$ANDROID_JOLT_LIBS/libncursesw.so.6.5"
need "$ANDROID_JOLT_LIBS/libuuid.so"
need "$ANDROID_JOLT_LIBS/libiconv.so"
need "$ANDROID_JOLT_LIBS/libandroid-posix-semaphore.so"
need "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android28-clang"
need "$ANDROID_HOME/build-tools"
need "$ANDROID_HOME/platforms/android-36"
need "$JAVA_HOME/bin/java"
if [[ -z "${GRADLE:-}" ]]; then
    GRADLE="$(ls -d "$HOME"/.gradle/wrapper/dists/gradle-8.14-all/*/gradle-8.14/bin/gradle 2>/dev/null | head -n 1)"
fi
[[ -n "$GRADLE" && -x "$GRADLE" ]] || die "no Gradle 8.14 found; set GRADLE=/path/to/gradle-8.14/bin/gradle"

CC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android28-clang"
CFLAGS=(-shared -fPIC -O2 -std=c11 -Wall -Wextra -Werror -fvisibility=hidden
        -Wl,-z,max-page-size=16384 -I"$TOOL_DIR/native")

sha() { shasum -a 256 "$1" | awk '{print $1}'; }

command="${1:-build}"
case "$command" in
    build|install|run) ;;
    *) die "unknown command: $command (use build, install or run)" ;;
esac
if [[ "$command" == run ]]; then command=install; launch=1; fi

# ---------------------------------------------------------------- cdylib -----
say "jolt-wgpu cdylib (legacy-abi,test-readback: 23 exports)"
if [[ -z "$EARTHMOON_CDYLIB" ]]; then
    # 16 KB load alignment, for devices with 16 KB pages; rustc's default for
    # this target is still 4 KB. Every other library here is already 16 KB.
    export RUSTFLAGS="${RUSTFLAGS:+$RUSTFLAGS }-C link-arg=-Wl,-z,max-page-size=16384"
    (cd "$ROOT" && CARGO_TARGET_DIR="$OUT/cargo-target" \
        bash native/jolt-wgpu/probes/android/build.sh --features legacy-abi,test-readback)
    EARTHMOON_CDYLIB="$OUT/cargo-target/aarch64-linux-android/release/libjolt_wgpu.so"
fi
need "$EARTHMOON_CDYLIB"
exports="$("$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-nm" -D --defined-only \
    "$EARTHMOON_CDYLIB" | grep -c ' T jolt_wgpu_')"
[[ "$exports" == 23 ]] || die "$EARTHMOON_CDYLIB exports $exports jolt_wgpu_* symbols, expected 23"
align="$("$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf" -l -W "$EARTHMOON_CDYLIB" \
    | awk '/ LOAD /{print $NF}' | sort -u | tr '\n' ' ')"
[[ "$align" == "0x4000 " ]] || die "$EARTHMOON_CDYLIB LOAD alignment is ${align:-none}, expected 0x4000 (16 KB)"
echo "cdylib: $EARTHMOON_CDYLIB ($(sha "$EARTHMOON_CDYLIB"))"

# --------------------------------------------------------------- jniLibs -----
say "native libraries -> $JNI"
rm -rf "$OUT/jniLibs" "$ASSETS" "$PROGRAM"
mkdir -p "$JNI" "$ASSETS" "$PROGRAM"

# The installer only extracts files named lib*.so, so jolt ships as libjolt.so
# and libncursesw.so.6 as libncursesw_6.so. jolt's DT_NEEDED entry must follow:
# a same-length rename of the soname, applied to every copy of the string in
# the binary (the loader's .dynstr entry and an embedded duplicate).
python3 - "$ANDROID_JOLT" "$JNI/libjolt.so" <<'PYTHON'
import hashlib, sys
src, dst = sys.argv[1], sys.argv[2]
old, new = b"libncursesw.so.6", b"libncursesw_6.so"
assert len(old) == len(new)
data = open(src, "rb").read()
count = data.count(old)
assert count >= 1, "jolt does not reference libncursesw.so.6; nothing to rename"
patched = data.replace(old, new)
assert len(patched) == len(data)
open(dst, "wb").write(patched)
print(f"jolt: renamed {count} occurrence(s) of the ncurses soname")
print(f"  before sha256 {hashlib.sha256(data).hexdigest()}")
print(f"  after  sha256 {hashlib.sha256(patched).hexdigest()}")
PYTHON
chmod 755 "$JNI/libjolt.so"
cp "$ANDROID_JOLT_LIBS/libncursesw.so.6.5" "$JNI/libncursesw_6.so"
cp "$ANDROID_JOLT_LIBS/libuuid.so" "$JNI/libuuid.so"
cp "$ANDROID_JOLT_LIBS/libiconv.so" "$JNI/libiconv.so"
cp "$ANDROID_JOLT_LIBS/libandroid-posix-semaphore.so" "$JNI/libandroid-posix-semaphore.so"
cp "$EARTHMOON_CDYLIB" "$JNI/libjolt_wgpu.so"

"$CC" "${CFLAGS[@]}" -o "$JNI/libjolt_wgpu_relay.so" "$TOOL_DIR/native/relay_stub.c"
# The host shim links the real cdylib by file name from the same directory.
"$CC" "${CFLAGS[@]}" -o "$JNI/libearthmoon_host.so" "$TOOL_DIR/native/host_shim.c" \
    -L"$JNI" -ljolt_wgpu -landroid -llog

# ---------------------------------------------------------------- program ----
say "program archive -> $ASSETS/program.zip"
# A source tree that jolt can load as-is: the driver mirrors the repository
# layout under its home directory.
printf '{:paths ["src/jolt" "src/cljc" "src/clj"]}\n' > "$PROGRAM/deps.edn"
mkdir -p "$PROGRAM/demo" "$PROGRAM/native/jolt-wgpu/src"
cp "$ROOT/demo/earth_moon_android.jolt" "$PROGRAM/demo/"
cp "$ROOT/native/jolt-wgpu/src/mesh.wgsl" "$PROGRAM/native/jolt-wgpu/src/"
for tree in jolt cljc clj; do
    # The whole tree, as the on-device demo stages it; docs ride along.
    mkdir -p "$PROGRAM/src/$tree"
    rsync -a "$ROOT/src/$tree/" "$PROGRAM/src/$tree/"
done
if [[ -f "$EARTHMOON_ASSETS/earth_1024.rgba" && -f "$EARTHMOON_ASSETS/moon_512.rgba" ]]; then
    mkdir -p "$PROGRAM/build/assets"
    cp "$EARTHMOON_ASSETS/earth_1024.rgba" "$EARTHMOON_ASSETS/moon_512.rgba" "$PROGRAM/build/assets/"
    echo "textures: converted real textures from $EARTHMOON_ASSETS"
else
    echo "textures: $EARTHMOON_ASSETS has no converted textures; the program uses procedural ones"
    echo "          (run: bb assets:earth-moon-rgba)"
fi
(cd "$PROGRAM" && zip -qr -X "$ASSETS/program.zip" .)
sha "$ASSETS/program.zip" | awk '{print $1}' > "$ASSETS/program.version"
echo "program: $(find "$PROGRAM" -type f | wc -l | tr -d ' ') files, $(du -h "$ASSETS/program.zip" | awk '{print $1}') zip"

# ------------------------------------------------------------------- APK -----
say "Gradle assembleDebug"
printf 'sdk.dir=%s\n' "$(printf '%s' "$ANDROID_HOME" | sed 's/\ /\\ /g')" > "$TOOL_DIR/local.properties"
(cd "$TOOL_DIR" && "$GRADLE" --no-daemon -q assembleDebug)
APK="$TOOL_DIR/app/build/outputs/apk/debug/app-debug.apk"
need "$APK"
cp "$APK" "$OUT/earth-moon-launcher-app-debug.apk"
echo "APK: $OUT/earth-moon-launcher-app-debug.apk ($(du -h "$OUT/earth-moon-launcher-app-debug.apk" | awk '{print $1}'))"
echo "native libraries in the APK:"
unzip -l "$OUT/earth-moon-launcher-app-debug.apk" | awk '$4 ~ /^lib\// {printf "  %10s  %s\n", $1, $4}'

ADB="$ANDROID_HOME/platform-tools/adb"
if [[ "$command" == install ]]; then
    say "adb install"
    "$ADB" install -r "$OUT/earth-moon-launcher-app-debug.apk"
fi
if [[ "${launch:-0}" == 1 ]]; then
    say "launch"
    "$ADB" shell am start -n world.datom.earthmoon/.MainActivity
fi
