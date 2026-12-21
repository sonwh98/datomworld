#!/usr/bin/env bash
# Linux Earth/Moon demo run: the shared portable program on a real Vulkan GPU
# through a SURF_HEADLESS offscreen surface. dao.sdl3 is macOS/Win32-only, so
# there is no Linux window shim; this is the mac driver's offscreen oracle
# variant with the tools/earth-moon-android encode -> attach -> submit ->
# readback shape, run locally (no device, no adb). Evidence: readback tick
# lines, hemisphere/texture-tint PASS, RGBA + PNG captures and their sha256.
set -euo pipefail
cd "$(dirname "$0")/../.."
fail() { echo "EARTH_MOON_LINUX ERROR: $2" >&2; exit "$1"; }
tick=0 frames=1 orbit=no
while (($#)); do
  case "$1" in
    --tick|--frames) (($# >= 2)) || fail 2 "Missing value for $1"
      [[ "$2" =~ ^[0-9]+$ && ${#2} -le 7 ]] || fail 2 "Expected nonnegative integer for $1"
      if [[ "$1" == --tick ]]; then tick=$((10#$2)); else frames=$((10#$2)); fi; shift 2 ;;
    --orbit) orbit=yes; shift ;;
    --help) echo 'Usage: bb demo:earth-moon-linux [--tick N] [--frames N] [--orbit]'; exit 0 ;;
    *) fail 2 "Unknown argument: $1" ;;
  esac
done
((frames > 0)) || fail 2 '--frames must be positive'
[[ $(uname -s) == Linux ]] || fail 2 'earth-moon-linux runs on Linux; macOS uses bb demo:earth-moon-mac'
if [[ -f build/tools/jolt-env.sh ]]; then . build/tools/jolt-env.sh; fi
: "${JOLT_HOME:?Run bb bootstrap:jolt or set JOLT_HOME}"
export JOLT_WGPU_LIBRARY="${JOLT_WGPU_LIBRARY:-$PWD/build/native/linux/jolt-wgpu/lib/demo/libjolt_wgpu.so}"
[[ -f "$JOLT_WGPU_LIBRARY" ]] || fail 3 "Missing $JOLT_WGPU_LIBRARY; run bb build:jolt-wgpu"
[[ -x "$JOLT_HOME/bin/jolt" ]] || fail 3 "jolt missing: $JOLT_HOME/bin/jolt; run bb bootstrap:jolt"
command -v python3 >/dev/null || fail 3 'python3 is required for the PNG conversion'
# Honest windowed-vs-offscreen statement: shiva is a headless server, and even
# with a display there is no Linux SDL shim in this repo. The surface is the
# offscreen SURF_HEADLESS attach (kind 2, empty handle), read back over the
# test-readback ABI.
echo "DISPLAY=${DISPLAY:-unset} WAYLAND_DISPLAY=${WAYLAND_DISPLAY:-unset}"
echo "SURFACE SURF_HEADLESS offscreen-attach kind=2 readback=test-readback library=$JOLT_WGPU_LIBRARY"
stage=build/demo/earth-moon-linux
mkdir -p "$stage/out"
textures=procedural
if [[ -f build/assets/earth_1024.rgba && -f build/assets/moon_512.rgba ]]; then textures=real; fi
jolt="$JOLT_HOME/bin/jolt"
run_phase() {
  local mode=$1 current=$2
  echo "PHASE $mode tick=$current"
  "$jolt" -Srepro -M:jolt tools/earth-moon-linux/render.clj "$mode" "$current" "$textures" "$PWD/$stage/out" "$PWD/build/assets" || fail 5 "$mode failure at tick=$current"
}
for ((frame=0;frame<frames;frame++)); do
  current=$((tick+frame))
  run_phase encode "$current"
  run_phase render "$current"
  sha256sum "$stage/out/earth-moon-gpu-tick$current.rgba"
done
if [[ "$orbit" == yes ]]; then
  run_phase orbit "$tick"
  sha256sum "$stage/out/earth-moon-gpu-orbit-tick$tick.rgba"
  base_sha=$(sha256sum "$stage/out/earth-moon-gpu-tick$tick.rgba" | awk '{print $1}')
  orbit_sha=$(sha256sum "$stage/out/earth-moon-gpu-orbit-tick$tick.rgba" | awk '{print $1}')
  [[ "$base_sha" != "$orbit_sha" ]] || fail 6 'orbit frame identical to the base frame; the drag did not turn the camera'
  echo "EARTH_MOON_ORBIT_PIXELS base=$base_sha orbit=$orbit_sha distinct=PASS"
fi
echo "EARTH_MOON_LINUX frames=$frames tick=$tick textures=$textures readback=PASS surface=SURF_HEADLESS orbit=$orbit"
# Visual output: convert the 800x600 RGBA frames to PNG (the Android run's
# converter, without the macOS `open`). sha256 of every PNG is the frame evidence.
python3 - "$stage/out" "$tick" "$frames" "$orbit" << 'PYEOF' || fail 7 "Frame PNG conversion failed"
import os, struct, sys, zlib
out, tick, frames, orbit = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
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
names = [f'earth-moon-gpu-tick{tick+i}.rgba' for i in range(frames)]
if orbit == 'yes':
    names.append(f'earth-moon-gpu-orbit-tick{tick}.rgba')
for name in names:
    src = f'{out}/{name}'
    dst = src[:-5] + '.png'
    if os.path.exists(src) and os.path.getsize(src) == W*H*4:
        png(dst, W, H, open(src, 'rb').read())
        print(f'PNG {dst}')
    else:
        sys.exit(f'missing or short RGBA frame: {src}')
PYEOF
sha256sum "$stage/out"/*.png
