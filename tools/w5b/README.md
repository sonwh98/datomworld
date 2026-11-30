# W5-B: Chez Scheme on Android (status)

Worktree: W5-B, Chez Scheme v10.4.1, target `tarm64le` (AArch64 Android, API 21).

## Outcome

The Chez portable bootstrap completed and generated target boot heaps at
`/tmp/chez-android/tarm64le/boot/tarm64le/{petite.boot,scheme.boot}`. The
Android kernel executable did **not** finish building, so there is no runnable
`scheme` binary, no adb hello-world probe, and no live Jolt evaluation. The
failure is that Chez's `expeditor.c` enables curses support but the Android NDK
has no `curses.h`:

```
c/expeditor.c:752:11: fatal error: 'curses.h' file not found
  752 | # include <curses.h>
```

Do not treat the generated `.boot` files as proof of an on-device Scheme
runtime. Build gates 2–4 remain open.

## Cross-build environment and commands tried

The supplied `/tmp/w5b-run.sh` assumes a Linux NDK host directory. This machine
is macOS arm64; use mise's NDK 27 Darwin toolchain. The NDK exposes
`aarch64-linux-android21-clang`, whereas Chez's `--toolprefix` asks for
`aarch64-linux-android21-gcc`, so the following temporary shim was used outside
the repository:

```sh
export NDK="$HOME/.local/share/mise/installs/android-sdk/1.0/ndk/27.0.12077973"
export TC="$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin"
mkdir -p /tmp/w5b-ndk-shims
cat > /tmp/w5b-ndk-shims/aarch64-linux-android21-gcc <<'SH'
#!/bin/sh
exec "$HOME/.local/share/mise/installs/android-sdk/1.0/ndk/27.0.12077973/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android21-clang" "$@"
SH
chmod +x /tmp/w5b-ndk-shims/aarch64-linux-android21-gcc
ln -sf "$TC/llvm-ar" /tmp/w5b-ndk-shims/aarch64-linux-android21-ar
ln -sf "$TC/llvm-ranlib" /tmp/w5b-ndk-shims/aarch64-linux-android21-ranlib
export PATH="/tmp/w5b-ndk-shims:$TC:$PATH"
export CC_FOR_BUILD=cc
cd /tmp/chez-android
./configure --machine=tarm64le --toolprefix=aarch64-linux-android21- \
  --cross --disable-iconv --disable-curses ZLIB=-lz
rm -f bin/zuo
make
```

Important observed configure/build details:

- `--cross` is required so `zuo` runs on the host, while target objects use
  Android clang. Remove an old `bin/zuo` after changing from non-cross config.
- `ZLIB=-lz` avoids Chez's bundled zlib configure selecting macOS `libtool`
  for Android objects.
- `--disable-iconv` writes `DISABLE_ICONV` in generated config; the `Mf-config`
  used for this attempt was manually given `-DDISABLE_ICONV` in `CFLAGS` because
  `prim5.c` otherwise still compiled Android-incompatible iconv calls.
- `--disable-curses` did not prevent the `expeditor.c` curses include in this
  cross configuration. The configure option plus the later CFLAGS workaround
  are not a complete/validated recipe.

The boot generation phase succeeded (including compiling the target core), but
`make` ended at the curses header error above. No claim of a reproducible full
cross-build is made. A follow-up should either properly configure Chez's
expeditor to be disabled for this target, or provide a compatible curses
implementation, then verify that the result is AArch64 ELF and run it under adb.

## W5-E context

The worktree contains `.w5e/frame-commands.hex` and the existing
`tools/earth-moon-app/encode.clj` host encoder. No W5-B files were added to those
paths and no APK integration was attempted. A live Chez encode still requires
finishing the runtime and running the Scheme/Jolt gates first.
