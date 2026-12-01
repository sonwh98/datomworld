#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
ADB=${ADB:-"$HOME/Library/Android/sdk/platform-tools/adb"}
SERIAL=${ANDROID_SERIAL:-emulator-5554}
PKG=${SOAK_PACKAGE:-world.datom}
# A SOAK_PACKAGE other than the installed app means a side-by-side campaign build:
# it is throwaway tooling and is uninstalled at the end of the run (launcher-icon hygiene).
SIDE_BY_SIDE=no
[[ "$PKG" != world.datom ]] && SIDE_BY_SIDE=yes
OUT=${SOAK_OUT:-build/android-soak}
CYCLES=${SOAK_CYCLES:-30}
TRIMS=${SOAK_TRIMS:-5}
if (( CYCLES < 30 || TRIMS < 5 )); then
  echo "soak requires at least 30 cycles and 5 trim simulations" >&2
  exit 2
fi
mkdir -p "$OUT/cycles"
rm -f "$OUT/cycles"/cycle-*.log "$OUT/logcat.raw"
: > "$OUT/campaign.log"
: > "$OUT/meminfo.tsv"
exec > >(tee -a "$OUT/campaign.log") 2>&1
adb_cmd() { timeout 20 "$ADB" -s "$SERIAL" "$@"; }
failures=0; max_latency=0; foregrounds=0; attaches=0; epochs=0
mem_first=""; mem_last=""
fetch_logs() { adb_cmd logcat -d -s DaoApp:I -v epoch > "$OUT/logcat.raw"; }
mem_kb() { adb_cmd shell dumpsys meminfo "$PKG" | awk '/TOTAL PSS:/ {print $3; exit}'; }
launch() { adb_cmd shell am start -n "$PKG/world.datom.MainActivity" >/dev/null; }
resume_latency_ms() {
  awk '
    /LIFECYCLE foreground/ {
      if (pending && !resumed) bad=1
      pending=1; resumed=0; start=$1
      next
    }
    pending && /APP_FRAME PASS/ {
      d=($1-start)*1000
      if (d<0) d=0
      if (d>max) max=d
      resumed=1; pending=0
    }
    END {
      if ((pending && !resumed) || bad) exit 2
      if (max<0) max=0
      printf "%d", max
    }
  ' "$1"
}
cycle_counts() {
  awk '
    /SURFACE attach .*result=OK/ {a++}
    /LIFECYCLE foreground/ {f++}
    /SURFACE reconfigured epoch=/ {e++}
    END {printf "%d %d %d",a,f,e}
  ' "$1"
}
valid_pss() { [[ "$1" =~ ^[0-9]+$ ]] && (( $1 > 0 )); }

adb_cmd shell settings put system accelerometer_rotation 0
adb_cmd shell settings put system user_rotation 0
adb_cmd logcat -c
launch
sleep 2
fetch_logs
printf 'CAMPAIGN START serial=%s package=%s cycles=%s trims=%s\n' "$SERIAL" "$PKG" "$CYCLES" "$TRIMS"

for ((i=1;i<=CYCLES;i++)); do
  adb_cmd logcat -c
  # HOME -> Settings -> Overview -> return to Datom.
  adb_cmd shell input keyevent 3
  sleep 0.25
  adb_cmd shell am start -a android.settings.SETTINGS >/dev/null
  sleep 0.25
  adb_cmd shell input keyevent 187
  sleep 0.25
  top=0
  for attempt in 1 2 3 4 5; do
    launch
    sleep 0.3
    if adb_cmd shell dumpsys activity activities | grep -F 'topResumedActivity=' | grep -F "$PKG/" >/dev/null; then
      top=1; break
    fi
  done
  if (( ! top )); then echo "FAIL cycle=$i Datom did not become top-resumed"; failures=$((failures+1)); fi

  # Keep the display off long enough to force the Android surface lifecycle path.
  adb_cmd shell input keyevent 26
  sleep 0.75
  adb_cmd shell input keyevent 26

  deadline=$((SECONDS+8)); stable=0; previous=""
  while (( SECONDS < deadline )); do
    fetch_logs
    counts=$(cycle_counts "$OUT/logcat.raw")
    latency_check=1
    latency=$(resume_latency_ms "$OUT/logcat.raw") || latency_check=0
    if (( latency_check )) && [[ "$counts" == "$previous" ]] && [[ "$counts" != "0 0 0" ]]; then
      stable=$((stable+1))
    else
      stable=0
    fi
    previous=$counts
    if (( stable >= 1 )); then break; fi
    sleep 0.2
  done

  # One final post-fetch snapshot is the source for the log, all event counts,
  # frame ordering, and error assertions in this cycle.
  fetch_logs
  snapshot="$OUT/logcat.raw"
  cp "$snapshot" "$OUT/cycles/cycle-$(printf '%02d' "$i").log"
  read -r cycle_attach cycle_foreground cycle_epochs <<< "$(cycle_counts "$snapshot")"
  latency_check=1
  latency=$(resume_latency_ms "$snapshot") || latency_check=0
  if (( ! top )); then :; fi
  if (( cycle_attach == 0 || cycle_foreground == 0 || cycle_epochs == 0 )); then
    echo "FAIL cycle=$i missing lifecycle/attach/epoch attach=$cycle_attach foreground=$cycle_foreground epochs=$cycle_epochs"
    failures=$((failures+1))
  fi
  if (( cycle_attach != cycle_foreground || cycle_epochs != cycle_attach )); then
    echo "FAIL cycle=$i count_mismatch attach=$cycle_attach foreground=$cycle_foreground epochs=$cycle_epochs"
    failures=$((failures+1))
  fi
  if (( ! latency_check )); then
    echo "FAIL cycle=$i APP_FRAME PASS missing after LIFECYCLE foreground"
    failures=$((failures+1)); latency=0
  elif (( latency > 5000 )); then
    echo "FAIL cycle=$i resume_ms=$latency"
    failures=$((failures+1))
  fi
  if (( cycle_attach == 0 )) || ! grep -q 'SURFACE attach .*result=OK' "$snapshot"; then
    echo "FAIL cycle=$i no successful surface attach"
    failures=$((failures+1))
  fi
  bad=$(grep -Ec 'APP_EXIT FAIL|GPU ERROR' "$snapshot" || true)
  if (( bad > 0 )); then echo "FAIL cycle=$i gpu_or_exit_failures=$bad"; failures=$((failures+bad)); fi

  attaches=$((attaches+cycle_attach))
  foregrounds=$((foregrounds+cycle_foreground))
  epochs=$((epochs+cycle_epochs))
  (( latency > max_latency )) && max_latency=$latency

  cycle_mem=$(mem_kb)
  if ! valid_pss "$cycle_mem"; then
    echo "FAIL cycle=$i invalid TOTAL PSS value: ${cycle_mem:-<empty>}"
    failures=$((failures+1))
  else
    printf '%s\t%s\n' "$i" "$cycle_mem" >> "$OUT/meminfo.tsv"
    if (( i == 1 )); then mem_first=$cycle_mem; fi
    mem_last=$cycle_mem
  fi
  echo "CYCLE $i/$CYCLES attach=$cycle_attach foreground=$cycle_foreground epochs=$cycle_epochs latency_ms=$latency"
done

# Android accepts one HIDDEN trim notification per fresh process on this emulator.
for ((n=1;n<=TRIMS;n++)); do
  adb_cmd shell am force-stop "$PKG"
  launch
  sleep 1
  adb_cmd shell input keyevent 3
  sleep 3
  sent=0
  for attempt in 1 2 3; do
    if adb_cmd shell am send-trim-memory "$PKG" HIDDEN >/dev/null 2>&1; then sent=1; break; fi
    sleep 2
  done
  if (( sent )); then echo "TRIM simulation=$n level=HIDDEN result=sent attempts=$attempt"
  else echo "TRIM simulation=$n level=HIDDEN result=unsupported attempts=3"; failures=$((failures+1)); fi
done
mem_after_trim=$(mem_kb)

if ! valid_pss "$mem_first"; then
  echo "FAIL mem_first must be a positive TOTAL PSS value: ${mem_first:-<empty>}"
  failures=$((failures+1))
fi
if ! valid_pss "$mem_last"; then
  echo "FAIL mem_last must be a positive TOTAL PSS value: ${mem_last:-<empty>}"
  failures=$((failures+1))
fi
if valid_pss "$mem_first" && valid_pss "$mem_last"; then
  mem_delta=$(awk -v a="$mem_first" -v b="$mem_last" 'BEGIN{printf "%.2f",(b-a)*100/a}')
  awk -v d="$mem_delta" 'BEGIN{exit !(d<=15)}' || { echo "FAIL meminfo_delta_pct=$mem_delta"; failures=$((failures+1)); }
else mem_delta=NA
fi
if (( attaches != foregrounds || epochs != attaches )); then
  echo "FAIL aggregate_count_mismatch attach=$attaches foreground=$foregrounds epochs=$epochs"
  failures=$((failures+1))
fi
printf 'MEMINFO first-vs-last cycle | cycle=1 total-pss-kb=%s | cycle=%s total-pss-kb=%s delta=%s%% post-trim-kb=%s\n' "${mem_first:-NA}" "$CYCLES" "${mem_last:-NA}" "$mem_delta" "${mem_after_trim:-NA}"
printf 'SOAK SUMMARY cycles=%s failures=%s max-resume-latency-ms=%s meminfo-delta=%s%% attach=%s foreground=%s epochs=%s mem-first-kb=%s mem-last-kb=%s\n' "$CYCLES" "$failures" "$max_latency" "$mem_delta" "$attaches" "$foregrounds" "$epochs" "${mem_first:-NA}" "${mem_last:-NA}"
printf 'FAILURE COUNT %s\n' "$failures"
if [[ "$SIDE_BY_SIDE" == yes ]]; then
  "$ADB" -s "$SERIAL" uninstall "$PKG" >/dev/null 2>&1 || true
  echo "SOAK_CLEANUP uninstalled side-by-side campaign package $PKG"
fi
(( failures == 0 ))
