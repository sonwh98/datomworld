#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
fail() { echo "EARTH_MOON_ANDROID ERROR: $2" >&2; exit "$1"; }
tick=0 frames=1 pull=yes probe=no
while (($#)); do
  case "$1" in
    --tick|--frames) (($# >= 2)) || fail 2 "Missing value for $1"
      [[ "$2" =~ ^[0-9]+$ && ${#2} -le 7 ]] || fail 2 "Expected nonnegative integer for $1"
      if [[ "$1" == --tick ]]; then tick=$((10#$2)); else frames=$((10#$2)); fi; shift 2 ;;
    --hash-probe) probe=yes; shift ;;
    --no-pull) pull=no; shift ;;
    --auto-close) echo 'EMULATOR shared resource; --auto-close leaves it running'; shift ;;
    --help) echo 'Usage: bb demo:earth-moon-android [--tick N] [--frames N] [--no-pull] [--auto-close] [--hash-probe]'; exit 0 ;;
    *) fail 2 "Unknown argument: $1" ;;
  esac
done
((frames > 0)) || fail 2 '--frames must be positive'
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}
[[ -x "$sdk/platform-tools/adb" ]] || sdk=$HOME/Library/Android/sdk
adb=${ADB:-$sdk/platform-tools/adb}
[[ -x "$adb" ]] || fail 3 "adb missing: $adb"
get_devices() { "$adb" devices || fail 3 'adb connection unavailable; check the adb server'; }
devices=$(get_devices)
serial=${ANDROID_SERIAL:-$(echo "$devices" | awk '/^emulator-.*[[:space:]]device$/ {print $1; exit}')}
if [[ -z "$serial" ]]; then
  echo 'EMULATOR unavailable; auto-start attempt: emulator -avd myandroid -gpu host'
  [[ -x "$sdk/emulator/emulator" ]] || fail 3 "emulator executable missing: $sdk/emulator/emulator"
  mkdir -p build/demo/earth-moon-android
  nohup "$sdk/emulator/emulator" -avd myandroid -gpu host > build/demo/earth-moon-android/emulator.log 2>&1 &
  for ((i=0;i<120;i++)); do
    devices=$(get_devices)
    serial=$(echo "$devices" | awk '/^emulator-.*[[:space:]]device$/ {print $1; exit}')
    [[ -z "$serial" ]] || break
    sleep 2
  done
fi
[[ "$serial" == emulator-* ]] || fail 3 'No connected emulator after auto-start; see emulator.log'
a() { "$adb" -s "$serial" "$@"; }
a get-state >/dev/null || fail 3 "adb connection missing for $serial"
booted=no
for ((i=0;i<120;i++)); do
  if [[ $(a shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; then booted=yes; break; fi
  sleep 2
done
[[ "$booted" == yes ]] || fail 3 'Emulator boot timed out'
echo "EMULATOR ready device=$serial"
# Fresh classpath per run. A removed Jolt override on a reused emulator can
# otherwise shadow its portable replacement (e.g. dao.nao.wgpu after U7).
remote=$(a shell mktemp -d /data/local/tmp/earth-moon.XXXXXXXX | tr -d '\r')
[[ "$remote" =~ ^/data/local/tmp/earth-moon\.[a-zA-Z0-9]{8}$ ]] || fail 4 "Bad staging directory"
if [[ $pull == yes ]]; then
  trap 'a shell "rm -rf -- $remote"' EXIT
else
  echo "DEVICE output=$remote/out"
fi
# W5-E artifacts may already be provisioned. Local overrides make fresh devices reproducible.
sync_file() {
  local source=$1 dest=$2 local_sha remote_sha
  if [[ ! -f "$source" ]]; then
    a shell "test -s '$dest'" || fail 4 "Missing artifact $dest; supply local $source"
    echo "ARTIFACT existing $dest (no local source)"; return
  fi
  local_sha=$(shasum -a 256 "$source" | awk '{print $1}')
  remote_sha=$(a shell "sha256sum '$dest' 2>/dev/null" | tr -d '\r' | awk '{print $1}' || true)
  if [[ "$local_sha" != "$remote_sha" ]]; then
    echo "PUSH $source -> $dest"
    a shell "mkdir -p '$(dirname "$dest")'" || fail 4 "Cannot create artifact directory"
    a push "$source" "$dest" || fail 4 "Push failed: $source"
  fi
}
sync_file "${ANDROID_JOLT:-/tmp/w5e-e1/jolt-v0.8.32-aarch64-android/jolt}" /data/local/tmp/w5e-jolt
libs=${ANDROID_JOLT_LIBS:-/tmp/w5e-e1/lib}
if [[ -d "$libs" ]]; then
  for lib in "$libs"/*; do sync_file "$lib" "/data/local/tmp/w5e-lib/$(basename "$lib")"; done
fi
a shell 'test -s /data/local/tmp/w5e-lib/libncursesw.so.6.5 && test -s /data/local/tmp/w5e-lib/libuuid.so && test -s /data/local/tmp/w5e-lib/libiconv.so && test -s /data/local/tmp/w5e-lib/libandroid-posix-semaphore.so && ln -sf libncursesw.so.6.5 /data/local/tmp/w5e-lib/libncursesw.so.6 && chmod 755 /data/local/tmp/w5e-jolt' || fail 4 'Missing bundled Android Jolt libraries; set ANDROID_JOLT_LIBS'
bash tools/earth-moon-mobile/build.sh android
sync_file "${ANDROID_WGPU_LIBRARY:-native/jolt-wgpu/target/aarch64-linux-android/release/libjolt_wgpu.so}" "$remote/libjolt_wgpu.so"
sync_file build/earth-moon-mobile/android/libearth_moon_hash.so "$remote/libearth_moon_hash.so"
sync_file tools/earth-moon-mobile/dao/host/hash.jolt "$remote/mobile/dao/host/hash.jolt"
COPYFILE_DISABLE=1 tar -cf - src/jolt src/cljc src/clj | a shell -T "cd '$remote' && tar -xf -" || fail 4 'Source staging failed'
sync_file demo/earth_moon_headless.jolt "$remote/render.clj"
stage=build/demo/earth-moon-android
mkdir -p "$stage"
printf '{:paths ["mobile" "src/jolt" "src/cljc" "src/clj"]}\n' > "$stage/classpath.edn"
sync_file "$stage/classpath.edn" "$remote/deps.edn"
run_jolt() {
  a shell "cd '$remote' && HOME=/data/local/tmp EARTH_MOON_HASH_LIBRARY='$remote/libearth_moon_hash.so' LD_LIBRARY_PATH=/data/local/tmp/w5e-lib JOLT_WGPU_LIBRARY='$remote/libjolt_wgpu.so' /data/local/tmp/w5e-jolt $1"
}
if [[ $probe == yes ]]; then
  sync_file tools/earth-moon-mobile/probe.jolt "$remote/probe.clj"
  run_jolt probe.clj
  exit 0
fi
textures=procedural
if [[ -f build/assets/earth_1024.rgba && -f build/assets/moon_512.rgba ]]; then
  textures=real
  for asset in build/assets/*.rgba; do sync_file "$asset" "$remote/assets/$(basename "$asset")"; done
fi
a shell "mkdir -p '$remote/out'" || fail 4 'Cannot create output directory'
run_phase() {
  local mode=$1 current=$2
  echo "PHASE $mode tick=$current"
  run_jolt "render.clj $mode $current $textures out assets" || fail 5 "$mode failure at tick=$current"
}
for ((frame=0;frame<frames;frame++)); do
  current=$((tick+frame))
  run_phase render "$current"
  if [[ "$pull" == yes ]]; then
    a pull "$remote/out/earth-moon-gpu-tick$current.rgba" "$stage/earth-moon-gpu-tick$current.rgba" || fail 6 "Frame pull failed at tick=$current"
    shasum -a 256 "$stage/earth-moon-gpu-tick$current.rgba"
  fi
done
pull_status=skipped
[[ "$pull" == no ]] || pull_status=ok
echo "EARTH_MOON_ANDROID frames=$frames tick=$tick textures=$textures readback=PASS device-pull=$pull_status"
# Visual output: convert the pulled 800x600 RGBA frames to PNG and open the first
# one, so a run ends with the actual pixels WGPU rendered on Android on screen.
if [[ "$pull" == yes ]]; then
  python3 - "$stage" "$tick" "$frames" << 'PYEOF' || fail 7 "Frame PNG conversion failed"
import os, struct, sys, zlib
stage, tick, frames = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
W, H = 800, 600
def png(path, w, h, rgba):
    def chunk(tag, data):
        c = tag + data
        return struct.pack('>I', len(data)) + c + struct.pack('>I', zlib.crc32(c) & 0xffffffff)
    raw = b''.join(b'\x00' + rgba[y*w*4:(y+1)*w*4] for y in range(h))
    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n'
                + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0))
                + chunk(b'IDAT', zlib.compress(raw, 6))
                + chunk(b'IEND', b''))
first = None
for i in range(frames):
    src = f'{stage}/earth-moon-gpu-tick{tick+i}.rgba'
    dst = f'{stage}/earth-moon-gpu-tick{tick+i}.png'
    if os.path.exists(src) and os.path.getsize(src) == W*H*4:
        png(dst, W, H, open(src, 'rb').read())
        first = first or dst
        print(f'PNG {dst}')
if first and sys.platform == 'darwin':
    os.system(f'open {first!r}')
PYEOF
fi
