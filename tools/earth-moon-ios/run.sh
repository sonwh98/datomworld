#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
STAGE="$PWD/build/demo/earth-moon-ios"
mkdir -p "$STAGE"
AUTO_CLOSE=no
FRAMES=0
GATE=no
while (($#)); do
  case "$1" in
    --auto-close) AUTO_CLOSE=yes; shift ;;
    --gate) GATE=yes; FRAMES=120 ;;
    --frames) FRAMES="${2:-0}"; shift 2 ;;
    --help) echo 'Usage: bb demo:earth-moon-ios [--auto-close] [--frames N] [--gate]
  default: runs interactively until you close it
  --gate: bounded 120-frame run with the PASS/FAIL oracle (for CI/nightly)'; exit 0 ;;
    *) echo "Unknown argument: $1" >&2; exit 2 ;;
  esac
done
# FRAMES=0 runs interactively until you close the window from the simulator.
SIM=$(xcrun simctl list devices available | awk -F '[()]' '/iPhone 17 Pro \(/ {print $2; exit}')
[[ -n "$SIM" ]] || { echo 'IOS_SIMULATOR no available iPhone' >&2; exit 3; }
STATE=$(xcrun simctl list devices | awk -v id="$SIM" 'index($0,id){if($0~/Booted/) print "Booted"; else print "Shutdown"}')
BOOTED_BY_TASK=no
if [[ "$STATE" != Booted ]]; then timeout 120s xcrun simctl boot "$SIM"; BOOTED_BY_TASK=yes; fi
cleanup() { if [[ "$AUTO_CLOSE" == yes && "$BOOTED_BY_TASK" == yes ]]; then xcrun simctl shutdown "$SIM"; fi; }
trap cleanup EXIT
timeout 180s xcrun simctl bootstatus "$SIM" -b
timeout 300s bash tools/earth-moon-ios/build.sh | tee "$STAGE/build.log"
APP="$PWD/build/ios-app/app/Payload/DatomWorld.app"
timeout 120s xcrun simctl install "$SIM" "$APP"
timeout 120s xcrun simctl launch --console-pty "$SIM" world.datom.earthmoon --frames "$FRAMES" > "$STAGE/launch.log" 2>&1 &
LAUNCH_PID=$!
for ((i=0;i<90;i++)); do
  if [[ "$FRAMES" == 0 ]]; then
    [[ $(grep -c "APP_FRAME PASS presented=" "$STAGE/launch.log" 2>/dev/null || true) -ge 10 ]] && break
  else
    [[ $(grep -c "APP_FRAME PASS presented=" "$STAGE/launch.log" 2>/dev/null || true) -ge 100 ]] && break
  fi
  kill -0 "$LAUNCH_PID" 2>/dev/null || break
  sleep 1
done
[[ -n "${LAUNCH_PID:-}" ]] || { echo "IOS_APP_LAUNCH FAIL"; exit 4; }
for ((i=0;i<30;i++)); do
  (( $(grep -c "APP_FRAME PASS presented=" "$STAGE/launch.log" 2>/dev/null || true) >= 1 )) && break
  sleep 1
done
PRESENTS=$(awk '/APP_FRAME PASS presented=/{n=$0; sub(/^.*presented=/,"",n); sub(/ .*/,"",n); if(n+0>max)max=n+0} END{print max+0}' "$STAGE/launch.log")
if [[ "$FRAMES" == 0 ]]; then
  [[ "$PRESENTS" -ge 10 ]] || { echo "IOS_APP_ORACLE FAIL presented=$PRESENTS (<10)"; exit 5; }
  mkdir -p "$STAGE/scrub"
  timeout 60s xcrun simctl io "$SIM" screenshot "$STAGE/scrub/start.png"
  echo "IOS_INTERACTIVE leaving the app running for touch interaction; baseline=$STAGE/scrub/start.png"
  echo "IOS_DEMO INTERACTIVE simulator=$SIM presented=$PRESENTS"
  exit 0
else
  [[ "$PRESENTS" -ge 100 ]] || { echo "IOS_APP_ORACLE FAIL presented=$PRESENTS (<100)"; exit 5; }
fi
timeout 60s xcrun simctl io "$SIM" screenshot "$STAGE/screen.png"
if [[ "$FRAMES" != 0 ]]; then kill "$LAUNCH_PID" 2>/dev/null || true; fi
wait "$LAUNCH_PID" 2>/dev/null || true
timeout 15s xcrun simctl terminate "$SIM" world.datom.earthmoon >/dev/null 2>&1 || true
python3 - "$STAGE/screen.png" <<'PY'
import struct,sys,zlib
p=sys.argv[1]; data=open(p,'rb').read(); assert data[:8]==b'\x89PNG\r\n\x1a\n'
o=8; w=h=None; compressed=b''
while o<len(data):
 n=struct.unpack('>I',data[o:o+4])[0]; typ=data[o+4:o+8]; chunk=data[o+8:o+8+n]; o+=12+n
 if typ==b'IHDR': w,h,depth,color,_,_,interlace=struct.unpack('>IIBBBBB',chunk)
 if typ==b'IDAT': compressed+=chunk
assert h>w, f'expected upright portrait screenshot, got {w}x{h}'
raw=zlib.decompress(compressed); bpp=4 if color==6 else 3; stride=w*bpp; prev=bytearray(stride); colored=0; i=0
for y in range(h):
 f=raw[i]; i+=1; row=bytearray(raw[i:i+stride]); i+=stride
 for x in range(stride):
  a=row[x-bpp] if x>=bpp else 0; b=prev[x]; c=prev[x-bpp] if x>=bpp else 0
  if f==1: row[x]=(row[x]+a)&255
  elif f==2: row[x]=(row[x]+b)&255
  elif f==3: row[x]=(row[x]+((a+b)//2))&255
  elif f==4:
   q=a+b-c; pa=abs(q-a); pb=abs(q-b); pc=abs(q-c); row[x]=(row[x]+(a if pa<=pb and pa<=pc else b if pb<=pc else c))&255
 prev=row
 colored+=sum(1 for x in range(0,stride,bpp) if max(row[x:x+3])>36 and max(row[x:x+3])-min(row[x:x+3])>12)
ratio=colored/(w*h); assert ratio>0.005, f'colored rendered pixels too sparse: {ratio:.4%}'
print(f'IOS_SCREEN_ORACLE PASS extent={w}x{h} colored={colored}/{w*h} ({ratio:.2%}) portrait=upright')
PY
grep 'APP_TEXTURES' "$STAGE/launch.log" | tail -1
echo "IOS_DEMO PASS simulator=$SIM presented=$PRESENTS screenshot=$STAGE/screen.png"
