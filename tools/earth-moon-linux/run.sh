#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
fail() { echo "EARTH_MOON_LINUX ERROR: $2" >&2; exit "$1"; }
tick=0 frames=1 orbit=no headless=no capture_options=no window_options=no
window_args=()
while (($#)); do
  case "$1" in
    --tick|--frames) (($# >= 2)) || fail 2 "Missing value for $1"
      [[ "$2" =~ ^[0-9]+$ && ${#2} -le 7 ]] || fail 2 "Expected nonnegative integer for $1"
      if [[ "$1" == --tick ]]; then
        tick=$((10#$2)); capture_options=yes
      else
        frames=$((10#$2)); window_args+=(--frames "$frames")
      fi; shift 2 ;;
    --orbit) orbit=yes; capture_options=yes; shift ;;
    --headless) headless=yes; shift ;;
    --auto-close) window_options=yes; window_args+=("$1"); shift ;;
    --resize-at) (($# >= 4)) || fail 2 'Expected --resize-at N W H'
      for value in "$2" "$3" "$4"; do
        [[ "$value" =~ ^[0-9]+$ && ${#value} -le 7 ]] || fail 2 'Expected --resize-at N W H'
      done
      ((10#$3 >= 1 && 10#$3 <= 65535 && 10#$4 >= 1 && 10#$4 <= 65535)) ||
        fail 2 'X11 resize dimensions must be between 1 and 65535'
      window_options=yes; window_args+=("$1" "$2" "$3" "$4"); shift 4 ;;
    --help) echo 'Usage: bb demo:earth-moon-linux [--frames N] [--auto-close] [--resize-at N W H] | [--headless] [--tick N] [--frames N] [--orbit]'; exit 0 ;;
    *) fail 2 "Unknown argument: $1" ;;
  esac
done
[[ "$headless" == no || "$window_options" == no ]] || fail 2 '--headless conflicts with --auto-close and --resize-at'
((frames > 0)) || fail 2 '--frames must be positive'
[[ $(uname -s) == Linux ]] || fail 2 'earth-moon-linux runs on Linux; macOS uses bb demo:earth-moon-mac'
if [[ -f build/tools/jolt-env.sh ]]; then . build/tools/jolt-env.sh; fi
: "${JOLT_HOME:?Run bb bootstrap:jolt or set JOLT_HOME}"
export JOLT_WGPU_LIBRARY="${JOLT_WGPU_LIBRARY:-$PWD/build/native/linux/jolt-wgpu/lib/demo/libjolt_wgpu.so}"
[[ -f "$JOLT_WGPU_LIBRARY" ]] || fail 3 "Missing $JOLT_WGPU_LIBRARY; run bb build:jolt-wgpu"
[[ -x "$JOLT_HOME/bin/jolt" ]] || fail 3 "jolt missing: $JOLT_HOME/bin/jolt; run bb bootstrap:jolt"
echo "DISPLAY=${DISPLAY:-unset} WAYLAND_DISPLAY=${WAYLAND_DISPLAY:-unset}"
if [[ "$headless" == no && -n "${DISPLAY:-}" ]]; then
  [[ "$capture_options" == no ]] || fail 2 '--tick and --orbit require headless capture'
  export JOLT_SDL3_LIBRARY="${JOLT_SDL3_LIBRARY:-$PWD/build/native/linux/jolt-x11/libjolt_x11.so}"
  [[ -f "$JOLT_SDL3_LIBRARY" ]] || fail 3 "Missing $JOLT_SDL3_LIBRARY; run bb build:jolt-wgpu with X11 development files"
  echo "SURFACE SURF_WINDOW X11 library=$JOLT_WGPU_LIBRARY shim=$JOLT_SDL3_LIBRARY"
  exec "$JOLT_HOME/bin/jolt" -Srepro -M:jolt demo/earth_moon_linux.jolt ${window_args[@]+"${window_args[@]}"}
fi
[[ "$headless" == yes || "$window_options" == no ]] || fail 2 '--auto-close and --resize-at require an X11 display'
command -v python3 >/dev/null || fail 3 'python3 is required for the PNG conversion'
echo "SURFACE SURF_HEADLESS offscreen batch readback library=$JOLT_WGPU_LIBRARY"
stage=build/demo/earth-moon-linux
mkdir -p "$stage/out"
textures=procedural
if [[ -f build/assets/earth_1024.rgba && -f build/assets/moon_512.rgba ]]; then textures=real; fi
jolt="$JOLT_HOME/bin/jolt"
run_phase() {
  local mode=$1 current=$2
  echo "PHASE $mode tick=$current"
  "$jolt" -Srepro -M:jolt demo/earth_moon_headless.jolt "$mode" "$current" "$textures" "$PWD/$stage/out" "$PWD/build/assets" || fail 5 "$mode failure at tick=$current"
}
for ((frame=0;frame<frames;frame++)); do
  current=$((tick+frame))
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
