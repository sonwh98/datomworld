#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
ADB=${ADB:-"$HOME/Library/Android/sdk/platform-tools/adb"}
SERIAL=${ANDROID_SERIAL:-emulator-5554}
OUT=${PACK_OUT:-build/pack-report}
mkdir -p "$OUT/assets" "$OUT/host" "$OUT/device"
# Device is the only required Android leg; use exact active serial and bounded calls.
timeout 20 "$ADB" -s "$SERIAL" pull /data/local/tmp/chez-android/assets/earth_1024.rgba "$OUT/assets/earth_1024.rgba" >/dev/null
timeout 20 "$ADB" -s "$SERIAL" pull /data/local/tmp/chez-android/assets/moon_512.rgba "$OUT/assets/moon_512.rgba" >/dev/null
export PACK_OUT_ABS="$PWD/$OUT"
printf 'PACK INPUT earth-sha256=%s\n' "$(shasum -a 256 "$OUT/assets/earth_1024.rgba" | awk '{print $1}')"
printf 'PACK INPUT moon-sha256=%s\n' "$(shasum -a 256 "$OUT/assets/moon_512.rgba" | awk '{print $1}')"
zsh -ic 'source build/tools/jolt-env.sh; export JOLT_PWD="$PWD" JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/demo/libjolt_wgpu.dylib" EARTH_MOON_ASSETS="$PACK_OUT_ABS/assets" EARTH_MOON_OUT="$PACK_OUT_ABS/host/"; for i in 1 2 3 4 5; do timeout 300 "$JOLT_HOME/bin/jolt" -Srepro -M:jolt tools/chez-android/live-encode.clj report-pack 0 real; done' | tee "$OUT/host-runs.log"
# Prepare source tree and execute the existing tick-0 live encoder three times on device.
timeout 20 "$ADB" -s "$SERIAL" shell 'mkdir -p /data/local/tmp/chez-live-encode/project/src /data/local/tmp/chez-live-encode/project/assets /data/local/tmp/chez-live-encode/project/out'
timeout 30 "$ADB" -s "$SERIAL" push src/cljc /data/local/tmp/chez-live-encode/project/src/ >/dev/null
timeout 30 "$ADB" -s "$SERIAL" push src/jolt /data/local/tmp/chez-live-encode/project/src/ >/dev/null
timeout 30 "$ADB" -s "$SERIAL" push src/clj /data/local/tmp/chez-live-encode/project/src/ >/dev/null
timeout 30 "$ADB" -s "$SERIAL" push tools/chez-android/live-encode.clj /data/local/tmp/chez-live-encode/project/live-encode.clj >/dev/null
timeout 30 "$ADB" -s "$SERIAL" push "$OUT/assets/earth_1024.rgba" "$OUT/assets/moon_512.rgba" /data/local/tmp/chez-live-encode/project/assets/ >/dev/null
timeout 20 "$ADB" -s "$SERIAL" shell 'printf "{:paths [\"src/jolt\" \"src/cljc\" \"src/clj\"] :aliases {:jolt {}}}\n" > /data/local/tmp/chez-live-encode/project/deps.edn'
: > "$OUT/device-runs.log"
for i in 1 2 3; do
  timeout 300 "$ADB" -s "$SERIAL" shell 'cd /data/local/tmp/chez-android/jolt && SCHEMEHEAPDIRS=/data/local/tmp/chez-android/boot/tarm64le JOLT_PWD=/data/local/tmp/chez-live-encode/project JOLT_WGPU_LIBRARY=/data/local/tmp/chez-android/cdylib/libjolt_wgpu.so EARTH_MOON_ASSETS=/data/local/tmp/chez-live-encode/project/assets EARTH_MOON_OUT=/data/local/tmp/chez-live-encode/project/out/ ../scheme --script host/chez/cli.ss -Srepro -M:jolt /data/local/tmp/chez-live-encode/project/live-encode.clj wire 0 real' | tee -a "$OUT/device-runs.log"
done
python3 - "$OUT" <<'PY'
import re,statistics,sys
from pathlib import Path
out=Path(sys.argv[1])
def values(path, pattern):
    rows=[]
    for line in Path(path).read_text().splitlines():
        m=re.search(pattern,line)
        if m: rows.append(tuple(map(float,m.groups())))
    return rows
h=values(out/'host-runs.log',r'PACK_COMPONENT lower_ms=\s*([0-9.]+)\s+pack_ms=\s*([0-9.]+)\s+encode_ms=\s*([0-9.]+)\s+total_ms=\s*([0-9.]+)\s+records_bytes=\s*([0-9]+)\s+real_textures=\s*true')
d=[]
for line in (out/'device-runs.log').read_text().splitlines():
    m=re.search(r'EARTH_MOON_ENCODE_WALL tick=0 wall_ms=\s*([0-9.]+)',line)
    if m:d.append(float(m.group(1)))
device_sizes=[int(m.group(1)) for line in (out/'device-runs.log').read_text().splitlines()
              if (m:=re.search(r'EARTH_MOON_ENCODE tick=0 records-bytes=\s*([0-9]+)',line))]
expected_bytes=3407822
if len(h)!=5 or len(d)!=3: raise SystemExit(f'expected 5 host + 3 device samples, got {len(h)} + {len(d)}')
if any(int(row[4])!=expected_bytes for row in h) or device_sizes != [expected_bytes]*3:
    raise SystemExit(f'texture workload mismatch: expected {expected_bytes} bytes; host={[int(row[4]) for row in h]}, device={device_sizes}')
hm=[statistics.median(r[i] for r in h) for i in range(4)]; dm=statistics.median(d)
print(f'PACK REPORT host=mac-jolt-interpreter textures=real records_bytes={expected_bytes} runs=5 median_lower_ms={hm[0]:.3f} median_pack_ms={hm[1]:.3f} median_encode_ms={hm[2]:.3f} median_total_ms={hm[3]:.3f}')
print(f'PACK REPORT device=android-jolt-interpreter textures=real records_bytes={expected_bytes} tick=0 runs=3 median_encode_wall_ms={dm:.3f}')
print(f'PACK REPORT interpreter_multiple={dm/hm[3]:.2f}x device_vs_host_full_scene_pack')
print(f'PACK REPORT device_vs_2ms_reference={dm/2.0:.2f}x full_scene_tick0_encode_wall_not_steady_state')
PY
