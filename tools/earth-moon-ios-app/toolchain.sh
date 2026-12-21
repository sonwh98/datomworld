#!/usr/bin/env bash
# iOS-simulator toolchain stage for the earth-moon launcher app.
#
# Rebuilds, idempotently, the three prerequisites recorded in tools/chez-ios.md
# (its 2026-12-01 simulator gates), using that document's exact corrected recipe:
#
#   libffi  libffi 3.4.7 static, arm64 iOS Simulator      -> $PREFIX/lib/libffi.a
#   chez    Chez 10.4.1 threaded portable bytecode tpb64l -> $CHEZ (os tarm64ios)
#   rust    jolt-wgpu static archive, aarch64-apple-ios-sim, layout 1
#           (legacy-abi + test-readback, the 23-symbol superset wgpu.jolt binds)
#
# Each stage is skipped when its artifact already exists, so a second run is a
# no-op check. Nothing here touches the repository tree except cargo's output,
# which is routed under build/ (gitignored).
#
# Usage: tools/earth-moon-ios-app/toolchain.sh [libffi] [chez] [rust] [all]
# Env:   CHEZ_IOS_ROOT   (default /tmp/chez-ios-src)       Chez checkout/build
#        CHEZ_IOS_PREFIX (default /tmp/chez-ios-prefix)    libffi install prefix
#        LIBFFI_IOS_ROOT (default /tmp/libffi-ios-src)     libffi checkout/build
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
CHEZ=${CHEZ_IOS_ROOT:-/tmp/chez-ios-src}
PREFIX=${CHEZ_IOS_PREFIX:-/tmp/chez-ios-prefix}
LIBFFI=${LIBFFI_IOS_ROOT:-/tmp/libffi-ios-src}
LOGS="$ROOT/build/ios-app-toolchain"
CARGO_TARGET="$LOGS/cargo"
MIN_IOS=15.0
LIBFFI_TAG=v3.4.7
CHEZ_TAG=v10.4.1
RUST_FEATURES=legacy-abi,test-readback
mkdir -p "$LOGS"
export PATH="$HOME/.cargo/bin:$PATH"
SDK=$(xcrun --sdk iphonesimulator --show-sdk-path)

stages=${*:-all}
wants() { [[ " $stages " == *" all "* ]] || [[ " $stages " == *" $1 "* ]]; }
sha() { shasum -a 256 "$1" | awk '{print $1}'; }
note() { printf 'IOS_TOOLCHAIN %s\n' "$*"; }

if wants libffi; then
  if [[ -f "$PREFIX/lib/libffi.a" && -f "$PREFIX/include/ffi.h" && -f "$PREFIX/include/ffitarget.h" ]]; then
    note "libffi SKIP existing $PREFIX/lib/libffi.a sha256=$(sha "$PREFIX/lib/libffi.a")"
  else
    [[ -d "$LIBFFI/.git" ]] || timeout 300s git clone --depth 1 --branch "$LIBFFI_TAG" https://github.com/libffi/libffi.git "$LIBFFI"
    note "libffi source $(git -C "$LIBFFI" rev-parse HEAD) tag=$LIBFFI_TAG"
    ( cd "$LIBFFI" && timeout 300s ./autogen.sh ) > "$LOGS/libffi-autogen.log" 2>&1 || { echo "libffi autogen failed; see $LOGS/libffi-autogen.log" >&2; exit 1; }
    ( cd "$LIBFFI" && timeout 300s ./configure --host=aarch64-apple-darwin --enable-static --disable-shared --prefix="$PREFIX" \
        CC="xcrun --sdk iphonesimulator clang -isysroot $SDK -target arm64-apple-ios-simulator" \
        CFLAGS="-O2 -arch arm64 -miphoneos-version-min=$MIN_IOS" ) > "$LOGS/libffi-configure.log" 2>&1 || { echo "libffi configure failed; see $LOGS/libffi-configure.log" >&2; exit 1; }
    ( cd "$LIBFFI" && timeout 600s make -C aarch64-apple-darwin libffi.la ) > "$LOGS/libffi-make.log" 2>&1 || { echo "libffi make failed; see $LOGS/libffi-make.log" >&2; exit 1; }
    mkdir -p "$PREFIX/lib" "$PREFIX/include"
    cp "$LIBFFI/aarch64-apple-darwin/.libs/libffi.a" "$PREFIX/lib/libffi.a"
    cp "$LIBFFI/aarch64-apple-darwin/include/ffi.h" "$LIBFFI/aarch64-apple-darwin/include/ffitarget.h" "$PREFIX/include/"
    note "libffi BUILT $PREFIX/lib/libffi.a sha256=$(sha "$PREFIX/lib/libffi.a")"
    note "libffi platform: $(xcrun vtool -show-build "$PREFIX/lib/libffi.a" 2>/dev/null | grep -m1 -E 'platform|minos' | tr -s ' ' || true)"
  fi
fi

if wants chez; then
  KERNEL="$CHEZ/tpb64l/boot/tpb64l/libkernel.a"
  BOOT="$CHEZ/tpb64l/boot/tpb64l"
  if [[ -f "$KERNEL" && -f "$BOOT/petite.boot" && -f "$BOOT/scheme.boot" ]]; then
    note "chez SKIP existing $KERNEL sha256=$(sha "$KERNEL")"
  else
    [[ -d "$CHEZ/.git" ]] || timeout 300s git clone --depth 1 --branch "$CHEZ_TAG" https://github.com/cisco/ChezScheme.git "$CHEZ"
    note "chez source $(git -C "$CHEZ" rev-parse HEAD) tag=$CHEZ_TAG"
    ( cd "$CHEZ" && timeout 300s git submodule update --init --depth 1 ) > "$LOGS/chez-submodules.log" 2>&1
    # The corrected target configuration from chez-ios.md: --disable-iconv plus
    # -DDISABLE_ICONV (prim5.c still references iconv otherwise), -miphoneos-version-min.
    #
    # Two things chez-ios.md does not spell out, both learned the hard way here:
    # 1. Deliberately WITHOUT --force on a fresh tree. chez-ios.md added --force
    #    only when REconfiguring after its first make had already produced the
    #    target boot files; configure defines --force as "disable use of pb to
    #    (re)build boot files", so a fresh tree configured with it fails at once
    #    with `missing input file: "boot/tpb64l/petite.boot"`.
    # 2. The cross compiler settings go to configure as ARGUMENTS, never as
    #    exported environment. The cross build re-runs `./configure --nomakefile
    #    --pb` to make a HOST-runnable pb bootstrap and then executes it on the
    #    build host to compile the target boot files (build.zuo "checking boot
    #    files for tpb64l against pb"). An exported simulator-targeting CC builds
    #    that bootstrap for the simulator, and dyld refuses to run it on macOS:
    #    "DYLD_ROOT_PATH not set for simulator program". As arguments they land
    #    only in the target's tpb64l/Mf-config. CC/CFLAGS are unset first so a
    #    caller's environment cannot leak into the nested configure either.
    (
      cd "$CHEZ"
      unset CC CFLAGS LDFLAGS CPPFLAGS
      timeout 300s ./configure --cross --as-is --machine=tpb64l --os=tarm64ios \
        --disable-curses --disable-x11 --disable-iconv --enable-libffi --prefix="$PREFIX" \
        CC="xcrun --sdk iphonesimulator clang" \
        CFLAGS="-arch arm64 -isysroot $SDK -target arm64-apple-ios-simulator -miphoneos-version-min=$MIN_IOS -DTARGET_OS_IPHONE=1 -DDISABLE_ICONV" \
        LDFLAGS="-arch arm64 -isysroot $SDK -target arm64-apple-ios-simulator -miphoneos-version-min=$MIN_IOS -L$PREFIX/lib" \
        CPPFLAGS="-I$PREFIX/include" CC_FOR_BUILD=clang
      timeout 1800s make
    ) > "$LOGS/chez-make.log" 2>&1 || { echo "chez build failed; see $LOGS/chez-make.log" >&2; exit 1; }
    note "chez BUILT $KERNEL sha256=$(sha "$KERNEL")"
  fi
  # Dereference: in the build tree the boot files and scheme.h are symlinks into
  # the source tree's boot/tpb64l, whose own sizes are just the link text.
  note "chez boot files: $(stat -L -f '%z %N' "$BOOT/petite.boot" "$BOOT/scheme.boot" | tr '\n' ';')"
  note "chez kernel platform: $(xcrun vtool -arch arm64 -show-build "$CHEZ/tpb64l/bin/tpb64l/scheme" 2>/dev/null | grep -E 'platform|minos|sdk' | tr -s ' ' | tr '\n' ' ' || true)"
fi

if wants rust; then
  ARCHIVE="$CARGO_TARGET/aarch64-apple-ios-sim/release/libjolt_wgpu.a"
  if [[ -f "$ARCHIVE" ]]; then
    note "rust SKIP existing $ARCHIVE sha256=$(sha "$ARCHIVE")"
  else
    ( cd "$ROOT/native/jolt-wgpu" && CARGO_TARGET_DIR="$CARGO_TARGET" timeout 1200s \
        cargo rustc --lib --crate-type staticlib --release --locked \
        --target aarch64-apple-ios-sim --features "$RUST_FEATURES" ) > "$LOGS/rust-build.log" 2>&1 \
      || { echo "rust archive build failed; see $LOGS/rust-build.log" >&2; exit 1; }
    note "rust BUILT $ARCHIVE sha256=$(sha "$ARCHIVE")"
  fi
  # ABI audit: the exported jolt_wgpu_* set must equal exports-legacy.darwin + test_readback.
  LLVM_BIN="$HOME/.rustup/toolchains/stable-aarch64-apple-darwin/lib/rustlib/aarch64-apple-darwin/bin"
  "$LLVM_BIN/llvm-nm" --extern-only --defined-only --format=posix "$ARCHIVE" > "$LOGS/rust-archive.nm" 2>/dev/null
  # Archive member headers ("name.o:") also start with jolt_wgpu_ for the codec
  # crate's objects; they are not symbols, so lines ending in ':' are skipped.
  awk '$1 ~ /^_?jolt_wgpu_/ && $1 !~ /:$/ {sub(/^_/, "", $1); print $1}' "$LOGS/rust-archive.nm" | LC_ALL=C sort > "$LOGS/rust-archive.symbols"
  { sed 's/^_//' "$ROOT/native/jolt-wgpu/exports-legacy.darwin"; echo jolt_wgpu_test_readback; } | LC_ALL=C sort > "$LOGS/rust-archive.expected"
  if diff -u "$LOGS/rust-archive.expected" "$LOGS/rust-archive.symbols" > "$LOGS/rust-audit.diff"; then
    note "rust ABI_AUDIT PASS symbols=$(wc -l < "$LOGS/rust-archive.symbols" | tr -d ' ') (exports-legacy.darwin + jolt_wgpu_test_readback)"
  else
    echo "rust ABI audit FAILED; see $LOGS/rust-audit.diff" >&2; exit 1
  fi
  note "rust platform: $(lipo -info "$ARCHIVE" 2>&1 | sed 's/.*are //')"
fi
note "DONE stages=$stages"
