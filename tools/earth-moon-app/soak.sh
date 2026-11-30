#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
ADB=${ADB:-"$HOME/Library/Android/sdk/platform-tools/adb"}
SERIAL=${ANDROID_SERIAL:-emulator-5554}
PKG=${SOAK_PACKAGE:-world.datom}
OUT=${SOAK_OUT:-build/android-soak}
CYCLES=${SOAK_CYCLES:-30}
TRIMS=${SOAK_TRIMS:-5}
mkdir -p "$OUT/cycles"
: > "$OUT/campaign.log"
exec > >(tee -a "$OUT/campaign.log") 2>&1
adb_cmd() { timeout 20 "$ADB" -s "$SERIAL" "$@"; }
failures=0; max_latency=0; foregrounds=0; attaches=0; epochs=0; trim_count=0
mem_first=0; mem_last=0
: > "$OUT/meminfo.tsv"
logmark() { wc -l < "$OUT/logcat.raw"; }
fetch_logs() { adb_cmd logcat -d -s DaoApp:I -v epoch > "$OUT/logcat.raw"; }
mem_kb() { adb_cmd shell dumpsys meminfo "$PKG" | awk '/TOTAL PSS:/ {print $3; exit}'; }
launch() { adb_cmd shell am start -n "$PKG/world.datom.MainActivity" >/dev/null; }
await_event() {
  local before=$1 pattern=$2 deadline=$((SECONDS+8))
  while (( SECONDS < deadline )); do
    fetch_logs
    if tail -n +$((before+1)) "$OUT/logcat.raw" | grep -E "$pattern" >/dev/null; then return 0; fi
    sleep 0.2
  done
  return 1
}
adb_cmd shell settings put system accelerometer_rotation 0
adb_cmd shell settings put system user_rotation 0
adb_cmd logcat -c
launch
sleep 2
fetch_logs
printf 'CAMPAIGN START serial=%s cycles=%s trims=%s\n' "$SERIAL" "$CYCLES" "$TRIMS"
for ((i=1;i<=CYCLES;i++)); do
  adb_cmd logcat -c
  cycle_start=$(date +%s)
  # HOME -> Settings (other app) -> explicitly resume Datom.
  adb_cmd shell input keyevent 3
  sleep 0.25
  adb_cmd shell am start -a android.settings.SETTINGS >/dev/null
  sleep 0.25
  adb_cmd shell input keyevent 187
  sleep 0.25
  # Explicitly verify task return from Overview before the screen cycle; Android
  # can deliver start intents while Settings/Overview is still top-resumed.
  top=0
  for attempt in 1 2 3 4 5; do
    adb_cmd shell am start -n "$PKG/world.datom.MainActivity" >/dev/null
    sleep 0.3
    if adb_cmd shell dumpsys activity activities | grep -F "topResumedActivity=" | grep -F "$PKG/" >/dev/null; then top=1; break; fi
  done
  if (( ! top )); then echo "FAIL cycle=$i Datom did not become top-resumed"; failures=$((failures+1)); fi
  # Screen off/on while Datom owns the foreground task.
  adb_cmd shell input keyevent 26
  sleep 0.25
  adb_cmd shell input keyevent 26
  deadline=$((SECONDS+8)); ok=0
  while (( SECONDS < deadline )); do
    fetch_logs
    if grep -q 'SURFACE attach .*result=OK' "$OUT/logcat.raw" && grep -q 'LIFECYCLE foreground' "$OUT/logcat.raw" && grep -q 'APP_FRAME PASS' "$OUT/logcat.raw"; then ok=1; break; fi
    sleep 0.2
  done
  if (( ! ok )); then echo "FAIL cycle=$i missing attach or resumed frame within 8s"; failures=$((failures+1));
  else
    attaches=$((attaches+$(grep -Ec 'SURFACE attach .*result=OK' "$OUT/logcat.raw" || true)))
    foregrounds=$((foregrounds+$(grep -Ec 'LIFECYCLE foreground' "$OUT/logcat.raw" || true)))
    latency=$(awk '/LIFECYCLE foreground/{fg=$1; next} fg && /APP_FRAME PASS/{d=($1-fg)*1000; if(d<0)d=0; printf "%d",d; exit}' "$OUT/logcat.raw")
    if [[ -z ${latency:-} ]]; then echo "FAIL cycle=$i missing foreground-to-frame timestamp"; failures=$((failures+1)); latency=0; fi
    (( latency > max_latency )) && max_latency=$latency
    (( latency <= 5000 )) || { echo "FAIL cycle=$i resume_ms=$latency"; failures=$((failures+1)); }
  fi
  cycle_mem=$(mem_kb)
  printf '%s\t%s\n' "$i" "$cycle_mem" >> "$OUT/meminfo.tsv"
  if (( i == 1 )); then mem_first=$cycle_mem; fi
  mem_last=$cycle_mem
  fetch_logs
  cp "$OUT/logcat.raw" "$OUT/cycles/cycle-$(printf '%02d' "$i").log"
  bad=$(grep -Ec 'APP_EXIT FAIL|GPU ERROR' "$OUT/logcat.raw" || true)
  if (( bad > 0 )); then echo "FAIL cycle=$i gpu_or_exit_failures=$bad"; failures=$((failures+bad)); fi
  epoch_count=$(grep -Ec 'SURFACE reconfigured epoch=' "$OUT/logcat.raw" || true)
  epochs=$((epochs+epoch_count))
  if (( ok && epoch_count == 0 )); then echo "FAIL cycle=$i missing surface epoch transition"; failures=$((failures+1)); fi
  echo "CYCLE $i/$CYCLES attach_frame=$ok latency_ms=${latency:-NA} epochs=$epoch_count"
done
# Android's documented trim-memory command; use progressively stronger levels.
# The emulator accepts one increasing trim level per process. Use five
# independent process launches, background each, and send HIDDEN.
for ((n=1;n<=TRIMS;n++)); do
  adb_cmd shell am force-stop "$PKG"
  adb_cmd shell am start -n "$PKG/world.datom.MainActivity" >/dev/null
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
fetch_logs
mem_after_trim=$(mem_kb)
# Assertions over campaign-wide log evidence.
exit_fails=$(grep -Ec 'APP_EXIT FAIL' "$OUT/logcat.raw" || true)
gpu_fails=$(grep -Ec 'GPU ERROR' "$OUT/logcat.raw" || true)
if (( exit_fails + gpu_fails > 0 )); then failures=$((failures+exit_fails+gpu_fails)); fi
attach_total=$attaches
foreground_total=$foregrounds
if (( attach_total != foreground_total )); then echo "FAIL attach_foreground_mismatch attach=$attach_total foreground=$foreground_total"; failures=$((failures+1)); fi
mem_delta=$(awk -v a="$mem_first" -v b="$mem_last" 'BEGIN{if(a>0)printf "%.2f",(b-a)*100/a; else print "0.00"}')
awk -v d="$mem_delta" 'BEGIN{exit !(d<=15)}' || { echo "FAIL meminfo_delta_pct=$mem_delta"; failures=$((failures+1)); }
printf 'MEMINFO first-vs-last cycle | cycle=1 total-pss-kb=%s | cycle=%s total-pss-kb=%s delta=%s%% post-trim-kb=%s\n' "$mem_first" "$CYCLES" "$mem_last" "$mem_delta" "$mem_after_trim"
printf 'SOAK SUMMARY cycles=%s failures=%s max-resume-latency-ms=%s meminfo-delta=%s%% attach=%s foreground=%s epochs=%s mem-first-kb=%s mem-last-kb=%s\n' "$CYCLES" "$failures" "$max_latency" "$mem_delta" "$attach_total" "$foreground_total" "$epochs" "$mem_first" "$mem_last"
printf 'FAILURE COUNT %s\n' "$failures"
(( failures == 0 ))
