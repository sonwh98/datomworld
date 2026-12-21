#!/usr/bin/env bash
# Installs the built app on the simulator, shows the launcher, launches the app,
# waits for real presented frames, and captures screencaps with
# `xcrun simctl io <udid> screenshot`:
#
#   01-home-screen-launcher-icon.png   the icon on the home screen, before launch
#   02-launch-boot.png                 shortly after launch, while the portable
#                                      program is still booting
#   03-live-first-frames.png           as soon as frames are presenting
#   04-live-later.png                  a later moment: the animation has advanced
#
# A pixel oracle rejects an empty capture (portrait, and more than 0.5% colored
# pixels). Touch-driven evidence is the UI test's (build.sh test): simctl cannot
# inject touches.
#
# Usage: tools/earth-moon-ios-app/run.sh [--keep-running]
# Env:   IOS_SIMULATOR (UDID; default first iPhone 17 Pro)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
STAGE="$ROOT/build/demo/earth-moon-ios-app"
APP="$ROOT/build/ios-app/DerivedData/Build/Products/Debug-iphonesimulator/DatomWorld.app"
BUNDLE=world.datom.earthmoon.ios
SIM=${IOS_SIMULATOR:-$(xcrun simctl list devices available | awk -F '[()]' '/iPhone 17 Pro \(/ {print $2; exit}')}
[[ -n "$SIM" ]] || { echo 'IOS_RUN no available iPhone 17 Pro simulator' >&2; exit 2; }
[[ -d "$APP" ]] || { echo "IOS_RUN no app at $APP (run build.sh build)" >&2; exit 2; }
mkdir -p "$STAGE"
STATE=$(xcrun simctl list devices | awk -v id="$SIM" 'index($0,id){if($0~/Booted/) print "Booted"; else print "Shutdown"}')
if [[ "$STATE" != Booted ]]; then timeout 120s xcrun simctl boot "$SIM"; fi
timeout 180s xcrun simctl bootstatus "$SIM" -b >/dev/null
echo "IOS_RUN simulator=$SIM runtime=$(xcrun simctl list runtimes 2>/dev/null | grep -m1 "$SIM" | sed 's/.*(\(.*\)) .*/\1/' || true)"

timeout 120s xcrun simctl install "$SIM" "$APP"
xcrun simctl terminate "$SIM" "$BUNDLE" >/dev/null 2>&1 || true
echo "IOS_RUN installed=$(xcrun simctl listapps "$SIM" 2>/dev/null | grep -c "$BUNDLE") app=$APP"
sleep 2
# 1. The launcher, before anything is started.
xcrun simctl io "$SIM" screenshot "$STAGE/01-home-screen-launcher-icon.png" >/dev/null
echo "SHOT 01-home-screen-launcher-icon.png"

# 2. Launch, with the console: the driver's heartbeat carries its counters.
T0=$(python3 -c 'import time; print(time.time())')
xcrun simctl launch --console-pty "$SIM" "$BUNDLE" > "$STAGE/launch.log" 2>&1 &
LAUNCH_PID=$!
sleep 4
xcrun simctl io "$SIM" screenshot "$STAGE/02-launch-boot.png" >/dev/null
echo "SHOT 02-launch-boot.png (+4s)"

# 3. Wait for the heartbeat: real presented frames. Cold boot is slow (the
# portable program is compiled by an interpreter); the bound is generous.
READY=no
for ((i = 0; i < 900; i++)); do
  if grep -q 'EARTH_MOON_IOS_FRAME frames=30 ' "$STAGE/launch.log" 2>/dev/null; then READY=yes; break; fi
  kill -0 "$LAUNCH_PID" 2>/dev/null || break
  sleep 1
done
T_READY=$(python3 -c 'import time; print(time.time())')
if [[ "$READY" != yes ]]; then
  xcrun simctl io "$SIM" screenshot "$STAGE/03-no-frames.png" >/dev/null
  echo "IOS_RUN FAIL no presented frames; last console lines:" >&2
  tail -15 "$STAGE/launch.log" >&2 || true
  exit 3
fi
sleep 1
xcrun simctl io "$SIM" screenshot "$STAGE/03-live-first-frames.png" >/dev/null
echo "SHOT 03-live-first-frames.png"
S3=$(grep 'EARTH_MOON_IOS_FRAME frames=30 ' "$STAGE/launch.log" | tail -1)
sleep 4
xcrun simctl io "$SIM" screenshot "$STAGE/04-live-later.png" >/dev/null
echo "SHOT 04-live-later.png (+4s)"
S4=$(grep 'EARTH_MOON_IOS_FRAME' "$STAGE/launch.log" | tail -1)

python3 - "$STAGE/03-live-first-frames.png" "$STAGE/04-live-later.png" <<'PY' || exit 4
import struct, sys, zlib
# Pixel oracle (the same rule tools/earth-moon-ios/run.sh applies to its capture):
# portrait, and more than 0.5% colored pixels; a black or empty frame fails.
for p in sys.argv[1:]:
    data = open(p, 'rb').read()
    assert data[:8] == b'\x89PNG\r\n\x1a\n', p
    o, w, h, compressed = 8, None, None, b''
    while o < len(data):
        n = struct.unpack('>I', data[o:o+4])[0]; typ = data[o+4:o+8]; chunk = data[o+8:o+8+n]; o += 12 + n
        if typ == b'IHDR': w, h, depth, color, _, _, _ = struct.unpack('>IIBBBBB', chunk)
        if typ == b'IDAT': compressed += chunk
    assert h > w, f'{p}: expected portrait, got {w}x{h}'
    raw = zlib.decompress(compressed); bpp = 4 if color == 6 else 3; stride = w * bpp
    prev = bytearray(stride); i = 0; colored = 0; stamp = b''; prevrow = None; changed = 0
    rows = []
    for y in range(h):
        f = raw[i]; i += 1; row = bytearray(raw[i:i+stride]); i += stride
        for x in range(stride):
            a = row[x-bpp] if x >= bpp else 0; b = prev[x]; c = prev[x-bpp] if x >= bpp else 0
            if f == 1: row[x] = (row[x] + a) & 255
            elif f == 2: row[x] = (row[x] + b) & 255
            elif f == 3: row[x] = (row[x] + ((a + b) // 2)) & 255
            elif f == 4:
                q = a + b - c; pa = abs(q - a); pb = abs(q - b); pc = abs(q - c)
                row[x] = (row[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        prev = row
        colored += sum(1 for x in range(0, stride, bpp) if max(row[x:x+3]) > 36 and max(row[x:x+3]) - min(row[x:x+3]) > 12)
        if y % 97 == 0: stamp += bytes(row[::7])
    ratio = colored / (w * h)
    assert ratio > 0.005, f'{p}: colored pixels too sparse: {ratio:.4%}'
    print(f'IOS_SCREEN_ORACLE PASS {p.split("/")[-1]} extent={w}x{h} colored={colored}/{w*h} ({ratio:.2%}) portrait=upright stamp={zlib.crc32(stamp):08x}')
PY

echo "HEARTBEAT first: $S3"
echo "HEARTBEAT later: $S4"
grep -m1 'EARTH_MOON_IOS_MACHINE' "$STAGE/launch.log" || true
grep -m1 'EARTH_MOON_IOS_READY' "$STAGE/launch.log" || true
grep -m1 '^SURFACE UIKit' "$STAGE/launch.log" || true
python3 -c "import sys; print('IOS_RUN seconds_to_30_frames=%.1f' % (float('$T_READY') - float('$T0')))"
echo "IOS_RUN PASS simulator=$SIM screenshots=$STAGE"
