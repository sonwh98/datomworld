# Chez Scheme and live Jolt on Android — cross-build and deployment guide

This document records how Chez Scheme 10.4.1 was cross-built for Android
arm64 (`tarm64le`, API 21), deployed to an emulator, and used to evaluate a
Jolt/Clojure expression live on the device. All three steps below were
verified end-to-end. The final step encodes and renders one live earth_moon
frame on-device.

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

## Step 4: encode and render one live earth_moon frame

`tools/chez-android/live-encode.clj` uses the same scene, lowering, packing,
resource IDs, texture data, pipeline descriptors, and layout-1 command encoder
as the existing offscreen Earth/Moon renderer. It emits the complete record
stream with 20-byte headers, writes it to disk, reads that file back, and
replays the parsed records into the production `libjolt_wgpu.so`. The final
submit record is rendered and read back through the test readback symbol. This
helper encodes one frame; it is not APK integration.

The following commands use the running `emulator-5554`, the Chez installation
from steps 2–3, and the readback-enabled library already on the emulator at
`/data/local/tmp/chez-android/cdylib/libjolt_wgpu.so`. If the host Jolt checkout or
native libraries are not yet materialized, prepare them first:

```sh
zsh -ic 'bb bootstrap:jolt'
zsh -ic 'bb build:jolt-wgpu'
```

Create a shared asset directory and pull the real Earth and Moon textures used
by the emulator render. The host and device encode use the same texture bytes:

```sh
mkdir -p /tmp/chez-live-encode/assets /tmp/chez-live-encode/host/out /tmp/chez-live-encode/device/out
adb -s emulator-5554 pull /data/local/tmp/chez-android/assets/earth_1024.rgba /tmp/chez-live-encode/assets/earth_1024.rgba
adb -s emulator-5554 pull /data/local/tmp/chez-android/assets/moon_512.rgba /tmp/chez-live-encode/assets/moon_512.rgba
```

Generate the host reference with the same helper and tick 0:

```sh
zsh -ic '
  source build/tools/jolt-env.sh
  export JOLT_PWD="$PWD"
  export JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/demo/libjolt_wgpu.dylib"
  export EARTH_MOON_ASSETS=/tmp/chez-live-encode/assets
  export EARTH_MOON_OUT=/tmp/chez-live-encode/host/out/
  timeout 300 "$JOLT_HOME/bin/jolt" -Srepro -M:jolt \
    tools/chez-android/live-encode.clj wire 0 real
'
```

Arrange the worktree's Jolt and CLJC source files under the device project. The
Jolt Chez source root from step 3 stays at `/data/local/tmp/chez-android/jolt`:

```sh
adb -s emulator-5554 shell 'mkdir -p /data/local/tmp/chez-live-encode/project/src /data/local/tmp/chez-live-encode/project/assets /data/local/tmp/chez-live-encode/project/out'
adb -s emulator-5554 push src/cljc /data/local/tmp/chez-live-encode/project/src/
adb -s emulator-5554 push src/jolt /data/local/tmp/chez-live-encode/project/src/
adb -s emulator-5554 push src/clj /data/local/tmp/chez-live-encode/project/src/
adb -s emulator-5554 push tools/chez-android/live-encode.clj /data/local/tmp/chez-live-encode/project/live-encode.clj
adb -s emulator-5554 push /tmp/chez-live-encode/assets/earth_1024.rgba /tmp/chez-live-encode/assets/moon_512.rgba /data/local/tmp/chez-live-encode/project/assets/
adb -s emulator-5554 shell 'printf "{:paths [\"src/jolt\" \"src/cljc\" \"src/clj\"] :aliases {:jolt {}}}\n" > /data/local/tmp/chez-live-encode/project/deps.edn'
```

Run the live encode and GPU replay through the on-device Scheme and Jolt source
runtime:

```sh
timeout 300 adb -s emulator-5554 shell 'cd /data/local/tmp/chez-android/jolt && \
  SCHEMEHEAPDIRS=/data/local/tmp/chez-android/boot/tarm64le \
  JOLT_PWD=/data/local/tmp/chez-live-encode/project \
  JOLT_WGPU_LIBRARY=/data/local/tmp/chez-android/cdylib/libjolt_wgpu.so \
  EARTH_MOON_ASSETS=/data/local/tmp/chez-live-encode/project/assets \
  EARTH_MOON_OUT=/data/local/tmp/chez-live-encode/project/out/ \
  ../scheme --script host/chez/cli.ss -Srepro -M:jolt \
  /data/local/tmp/chez-live-encode/project/live-encode.clj wire-render 0 real'
```

The device printed:

```
EARTH_MOON_ENCODE tick=0 records-bytes= 3407822  records-chk= 589639125  draws= 3  kinds= [:earth :moon :ring]
EARTH_MOON_READBACK tick= 0  lit= [17.648106904231625 27.97327394209354 49.363028953229396]  shadow= [1.5217391304347827 6.978260869565218 19.934782608695652]  hemisphere= PASS  texture-tint= PASS
EARTH_MOON_RECORD_REPLAY records= 30  readback-bytes= 1920000  chk= 3484880798
```

The host and device record files were each 3,407,822 bytes. Their SHA-256
digests are identical, and `cmp` reported no difference:

```
7fb987372387be0fc421adac7738e6b0919e2aaf7ef224dae0efca6c81161d5d  host/earth-moon-tick0.records
7fb987372387be0fc421adac7738e6b0919e2aaf7ef224dae0efca6c81161d5d  device/earth-moon-tick0.records
```

Pull the device files and compare them with the host output:

```sh
adb -s emulator-5554 pull /data/local/tmp/chez-live-encode/project/out/earth-moon-tick0.records /tmp/chez-live-encode/device/out/earth-moon-tick0.records
adb -s emulator-5554 pull /data/local/tmp/chez-live-encode/project/out/earth-moon-gpu-tick0.rgba /tmp/chez-live-encode/device/out/earth-moon-gpu-tick0.rgba
cmp /tmp/chez-live-encode/host/out/earth-moon-tick0.records /tmp/chez-live-encode/device/out/earth-moon-tick0.records
shasum -a 256 /tmp/chez-live-encode/host/out/earth-moon-tick0.records /tmp/chez-live-encode/device/out/earth-moon-tick0.records
```

The pulled readback was 1,920,000 bytes with SHA-256
`2f5e77000e4302a94324e5f6febac64632bad95d2a268a0f732dfff6cea0751e`.
No C ABI or shared CLJC source changes were needed. No APK integration or
multi-frame animation was attempted.

## W5 Android lifecycle soak and interpreter packing report

The full-app soak defaults to the attached `emulator-5554`, runs 30
HOME → Settings → Android Overview → Datom and screen-off/on cycles, locks
portrait, verifies Datom is top-resumed before each screen toggle, records a
per-cycle `DaoApp` log and PSS sample, and performs five independent
`am send-trim-memory ... HIDDEN` requests on freshly launched/backgrounded
processes. Override `ANDROID_SERIAL`, `SOAK_CYCLES`, `SOAK_TRIMS`, and
`SOAK_PACKAGE` as needed. Example:

```sh
SOAK_PACKAGE=world.datom.soak tools/earth-moon-app/soak.sh
```

The run in `tools/earth-moon-app/soak-evidence/` used a side-by-side package
because the preinstalled `world.datom` was signed by a different key. Build
that variant without replacing the existing app or its data:

```sh
zsh -ic 'APP_ID=world.datom.soak bash tools/earth-moon-app/build.sh scene'
adb -s emulator-5554 install -r build/android-app/datomworld.apk
```

`tools/earth-moon-app/pack-report.sh` reports five host Jolt interpreter
medians for lower, resource/mesh packing, and binary record encoding, plus
three device tick-0 live-encode medians. It expects the Android Chez/Jolt
runtime and the real Earth/Moon texture assets prepared by steps 2–4.
The output includes the device-to-host full-scene pack ratio and the
measurement's ratio to the 2 ms steady-state reference; the full-scene
one-time encode is reported for visibility and is not a steady-state threshold.

The W5 evidence records a 30-cycle green run, five accepted low-memory trim
simulations, individual cycle logs, and first/last cycle PSS values. A transient
Android surface loss/invalid-surface race observed in the initial run was
handled in the app shell by retrying acquisition without reporting an expected
lifecycle race as a GPU operation failure; unrelated GPU errors remain fatal.
