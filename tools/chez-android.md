# Chez Scheme and live Jolt on Android — cross-build and deployment guide

This document records how Chez Scheme 10.4.1 was cross-built for Android
arm64 (`tarm64le`, API 21), deployed to an emulator, and used to evaluate a
Jolt/Clojure expression live on the device. All three steps below were
verified end-to-end. The remaining step — encoding a full earth_moon frame
on-device — is described at the end but has not been done yet.

## Step 1: cross-build Chez Scheme for Android arm64

The original spike script uses a Linux NDK host path. On this macOS arm64 host,
NDK 27 is installed through mise at
`~/.local/share/mise/installs/android-sdk/1.0/ndk/27.0.12077973`, with host
binaries under `toolchains/llvm/prebuilt/darwin-x86_64/bin`. Chez's
`--toolprefix` expects `aarch64-linux-android21-gcc`, while the NDK supplies
`aarch64-linux-android21-clang`; create a temporary compatibility shim outside
the repository. The NDK also supplies `llvm-ar` and `llvm-ranlib` instead of the
prefixed GNU names.

From a clean Chez v10.4.1 checkout:

```sh
export NDK="$HOME/.local/share/mise/installs/android-sdk/1.0/ndk/27.0.12077973"
export TC="$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin"
mkdir -p /tmp/chez-ndk-shims
cat > /tmp/chez-ndk-shims/aarch64-linux-android21-gcc <<'SH'
#!/bin/sh
exec "$HOME/.local/share/mise/installs/android-sdk/1.0/ndk/27.0.12077973/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android21-clang" "$@"
SH
chmod +x /tmp/chez-ndk-shims/aarch64-linux-android21-gcc
ln -sf "$TC/llvm-ar" /tmp/chez-ndk-shims/aarch64-linux-android21-ar
ln -sf "$TC/llvm-ranlib" /tmp/chez-ndk-shims/aarch64-linux-android21-ranlib
export PATH="/tmp/chez-ndk-shims:$TC:$PATH"
export CC_FOR_BUILD=cc
cd /tmp/chez-android
./configure --machine=tarm64le \
  --toolprefix=aarch64-linux-android21- \
  --cross --disable-curses --disable-x11 --disable-auto-flags \
  CFLAGS="-DDISABLE_EXPEDITOR -DDISABLE_ICONV -DDISABLE_CURL -O2" \
  LIBS="-lm -ldl -lz" ZLIB=-lz
rm -f bin/zuo
make
```

The load-bearing flags are the configure switches: `--disable-curses` defines
`DISABLE_CURSES`, which compiles `expeditor.c` against the bundled `nocurses.h`
stub instead of requiring terminal headers (reviewer-verified in the generated
`tarm64le/c/config.h`), and `--disable-x11` defines `DISABLE_X11`, removing the
X11 clipboard include. The `-DDISABLE_EXPEDITOR/-DDISABLE_ICONV/-DDISABLE_CURL`
CFLAGS are INERT for this build — config.h carries only `DISABLE_CURSES`,
`DISABLE_X11`, and `DEFAULT_HEAP_PATH` — and are kept in the command only for
provenance with earlier attempts; do not rely on them, and do not remove
`--disable-curses`/`--disable-x11` thinking the macros handle it (verified
2026-11-30: the build breaks without the configure switches). `--disable-auto-flags` avoids Linux
link defaults `-lrt -lpthread`, which Android does not provide as separate
libraries; the Android link uses `-lm -ldl -lz`. `ZLIB=-lz` links Android's
system zlib and avoids Chez's bundled zlib build selecting macOS `libtool` for
Android objects. `--cross` keeps `zuo` host-runnable; `CC_FOR_BUILD=cc` selects
the host compiler. Remove `bin/zuo` after configuring so it is recreated for
the host rather than reused from an earlier target configuration.

The successful `file` output was:

```
/tmp/chez-android/tarm64le/bin/tarm64le/scheme: ELF 64-bit LSB pie executable, ARM aarch64, version 1 (SYSV), dynamically linked, interpreter /system/bin/linker64, not stripped
```

The executable's `DT_NEEDED` entries were `libm.so`, `libdl.so`, `libz.so`,
and `libc.so`.

## Step 2: run it on the emulator

Push the executable and generated target heaps while preserving Chez's machine
heap directory:

```sh
adb -s emulator-5554 shell 'mkdir -p /data/local/tmp/chez-android/boot/tarm64le'
adb -s emulator-5554 push /tmp/chez-android/tarm64le/bin/tarm64le/scheme /data/local/tmp/chez-android/scheme
adb -s emulator-5554 push /tmp/chez-android/boot/tarm64le/petite.boot /tmp/chez-android/boot/tarm64le/scheme.boot /data/local/tmp/chez-android/boot/tarm64le/
adb -s emulator-5554 push /tmp/chez-hello.ss /data/local/tmp/chez-android/hello.ss
adb -s emulator-5554 shell 'cd /data/local/tmp/chez-android && SCHEMEHEAPDIRS=/data/local/tmp/chez-android/boot/tarm64le ./scheme -q hello.ss'
```

The hello script contains `(display "hello")` and `(newline)`. Exact adb output:

```
hello
```

No extra shared libraries were pushed. Android supplied the executable's
`libm.so`, `libdl.so`, `libz.so`, and `libc.so`; a workaround that bundles
replacement bionic .so files was considered but proved unnecessary for this
Chez build.

## Step 3: evaluate a Jolt expression on the device

The Jolt bootstrap was run with mise (`zsh -ic 'bb bootstrap:jolt'`) from a
fresh checkout of the repository. It verified the pinned Jolt fork `25c3a8b7fd4b833412bd708a664e57b6ad67153f`
and reported `jolt smoke (+ 1 2) => 3`. The source paths needed by the Jolt
Chez launcher were pushed from that pinned repository checkout to
`/data/local/tmp/chez-android/jolt`: `host/`, `jolt-core/`, `stdlib/`,
`compatibility/`, `vendor/irregex/`, and the `vendor/{fs,process,cli,grenadine,grenadine-generated}/` directories.

Command run on the emulator:

```sh
cd /data/local/tmp/chez-android/jolt && \
  SCHEMEHEAPDIRS=/data/local/tmp/chez-android/boot/tarm64le \
  ../scheme --script host/chez/cli.ss -e "(+ 1 2)"
```

Exact output:

```
3
```

This executes Jolt's Clojure expression through its Chez `cli.ss` runtime on
the emulator, not through the prebuilt Android Jolt executable and not through
the recorded-frame replay.

## Remaining step: encode an earth_moon frame on-device

Not done yet. Live Jolt evaluation on the device works (step 3); encoding a
full earth_moon frame through the on-device scheme is the follow-up.
No APK integration was made.
