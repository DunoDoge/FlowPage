#!/usr/bin/env bash
# Release-like device measurement for the 1000-row / 1000-block acceptance suite (§12.2–§12.4).
#
# It drives an already-built APK on a real device or emulator through the Android SDK platform tools
# (adb) and records EVERY run separately — never an average, never the fastest run. Cold start is read
# from `am start -W`; frame metrics from `dumpsys gfxinfo`; an optional Perfetto capture is pulled; the
# instrumented query suite is invoked for data-layer timings. All raw output lands under --out so the
# numbers can be audited and pasted into android/docs/verification/performance.md.
#
# Usage (run from the android/ directory):
#   scripts/perf_release_measure.sh --serial emulator-5554 --runs 5 --apk <apk> \
#       [--out <dir>] [--label <tag>] [--perfetto] [--perfetto-secs 8]
#
# Nothing here requires the network or a signed release to *run*; a signed/release-like APK simply
# makes the numbers representative. Unmeasured scenarios stay "not run" in the report.
set -uo pipefail

ANDROID_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ANDROID_DIR"

PKG="com.dunodoge.flowpage"
ACTIVITY="$PKG/.app.MainActivity"
SERIAL="${ANDROID_SERIAL:-}"
RUNS=5
APK="app/build/outputs/apk/release/app-release.apk"
OUT=""
LABEL="manual"
PERFETTO=0
PERFETTO_SECS=8

usage() {
  sed -n '2,20p' "${BASH_SOURCE[0]}"
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --serial) SERIAL="$2"; shift 2 ;;
    --runs) RUNS="$2"; shift 2 ;;
    --apk) APK="$2"; shift 2 ;;
    --out) OUT="$2"; shift 2 ;;
    --label) LABEL="$2"; shift 2 ;;
    --perfetto) PERFETTO=1; shift ;;
    --perfetto-secs) PERFETTO_SECS="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown argument: $1" >&2; usage; exit 2 ;;
  esac
done

if [ -z "$SERIAL" ]; then
  SERIAL="$(adb devices | awk 'NR>1 && $2=="device"{print $1; exit}')"
fi
if [ -z "$SERIAL" ]; then
  echo "ERROR: no device/emulator online. Boot one or pass --serial <id>." >&2
  adb devices >&2
  exit 1
fi
ADB="adb -s $SERIAL"

if [ ! -f "$APK" ]; then
  echo "ERROR: APK not found: $APK (build it first, e.g. ./gradlew :app:assembleRelease)" >&2
  exit 1
fi
[ -n "$OUT" ] || OUT="build/verify/perf/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT"

read_prop() { $ADB shell getprop "$1" 2>/dev/null | tr -d '\r'; }
hash_of() { (sha256sum "$1" 2>/dev/null || shasum -a 256 "$1") | awk '{print $1}'; }

MODEL="$(read_prop ro.product.model)"
RELEASE="$(read_prop ro.build.version.release)"
SDK="$(read_prop ro.build.version.sdk)"
ABI="$(read_prop ro.product.cpu.abi)"
BUILD_HASH="$(hash_of "$APK")"

{
  echo "# perf run: $LABEL"
  echo "device=$MODEL"
  echo "android_release=$RELEASE"
  echo "api_level=$SDK"
  echo "abi=$ABI"
  echo "apk=$APK"
  echo "apk_sha256=$BUILD_HASH"
  echo "runs=$RUNS"
  echo "perfetto=$PERFETTO perfetto_secs=$PERFETTO_SECS"
  echo "utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
} | tee "$OUT/environment.txt"

echo "== install $APK =="
$ADB install -r "$APK" 2>&1 | tail -1

# ---------------------------------------------------------------------------------------------
# 1) External cold start, one row per run (no averaging).
# ---------------------------------------------------------------------------------------------
CSV="$OUT/coldstart.csv"
echo "run,status,launch_state,total_time_ms,wait_time_ms" > "$CSV"
echo "== cold start x$RUNS (am start -W) =="
for i in $(seq 1 "$RUNS"); do
  $ADB shell am force-stop "$PKG" >/dev/null 2>&1
  sleep 1
  RAW="$($ADB shell am start -W -S -n "$ACTIVITY" 2>&1 | tr -d '\r')"
  STATUS="$(printf '%s\n' "$RAW" | awk -F': ' '/Status/{print $2; exit}')"
  LSTATE="$(printf '%s\n' "$RAW" | awk -F': ' '/LaunchState/{print $2; exit}')"
  TOTAL="$(printf '%s\n' "$RAW" | awk -F': ' '/TotalTime/{print $2; exit}')"
  WAIT="$(printf '%s\n' "$RAW" | awk -F': ' '/WaitTime/{print $2; exit}')"
  echo "$i,${STATUS:-},${LSTATE:-},${TOTAL:-},${WAIT:-}" >> "$CSV"
done
cat "$CSV"

# ---------------------------------------------------------------------------------------------
# 2) Frame metrics for the first screen + a scripted scroll (best-effort; coordinates are device
#    specific, so reviewers may also drive the scroll by hand before dumping).
# ---------------------------------------------------------------------------------------------
echo "== frame metrics =="
$ADB shell am force-stop "$PKG" >/dev/null 2>&1
$ADB shell am start -n "$ACTIVITY" >/dev/null 2>&1
sleep 4
$ADB shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1
# Three swipe-up scrolls across the vertical centre; tuned for phones/tablets in portrait.
for _ in 1 2 3; do
  $ADB shell input swipe 540 1800 540 400 300 >/dev/null 2>&1
  sleep 1
done
$ADB shell dumpsys gfxinfo "$PKG" framestats > "$OUT/framestats.txt" 2>&1
$ADB shell dumpsys gfxinfo "$PKG" > "$OUT/gfxinfo.txt" 2>&1

# ---------------------------------------------------------------------------------------------
# 3) Optional Perfetto capture (skipped when the platform does not ship it).
# ---------------------------------------------------------------------------------------------
if [ "$PERFETTO" = "1" ]; then
  echo "== perfetto x${PERFETTO_SECS}s =="
  if $ADB shell command -v perfetto >/dev/null 2>&1; then
    TRACE_DEV="/data/misc/perfetto-traces/flowpage-$LABEL.perfetto-trace"
    $ADB shell am force-stop "$PKG" >/dev/null 2>&1
    $ADB shell perfetto -o "$TRACE_DEV" -t "${PERFETTO_SECS}s" \
      sched freq idle am wm gfx view binder_driver dalvik input res memory \
      > "$OUT/perfetto.log" 2>&1 &
    PERFETTO_PID=$!
    sleep 1
    $ADB shell am start -W -n "$ACTIVITY" >/dev/null 2>&1
    wait "$PERFETTO_PID" 2>/dev/null || true
    $ADB pull "$TRACE_DEV" "$OUT/flowpage-$LABEL.perfetto-trace" >/dev/null 2>&1 || true
  else
    echo "perfetto not available on this device" > "$OUT/perfetto.log"
  fi
fi

# ---------------------------------------------------------------------------------------------
# 4) Data-layer query/plan timing via the instrumented suite (requires the test APK installed:
#    ./gradlew :app:assembleAndroidTest && adb install -r <test-apk>).
# ---------------------------------------------------------------------------------------------
echo "== instrumented query timing =="
$ADB logcat -c >/dev/null 2>&1
$ADB shell am instrument -w -e class com.dunodoge.flowpage.perf.PerformanceQueriesInstrumentedTest \
  com.dunodoge.flowpage.test/androidx.test.runner.AndroidJUnitRunner \
  > "$OUT/query_instrumented.txt" 2>&1
$ADB logcat -d -s PERF_QUERY:I PERF_PLAN:I > "$OUT/query_logcat.txt" 2>&1

# ---------------------------------------------------------------------------------------------
# 5) Import/export timing (T29) is measured by the transfer perf instrumented suite added in §12.4.
#    Record the intent explicitly rather than faking a number.
# ---------------------------------------------------------------------------------------------
cat > "$OUT/transfer_perf_note.txt" <<'NOTE'
Transfer import/export timing (T29: import preview <= 3s per run, HTML/JSON export <= 5s per run) is
measured by the transfer performance instrumented suite (TRANSFER-PERF, added in §12.4). Run it on the
same device and paste each run's value here. If it was not run, the scenario stays "not run = not
accepted"; do not use an average or an estimate.
NOTE

# ---------------------------------------------------------------------------------------------
# 6) Assemble a per-run summary (no averages recorded).
# ---------------------------------------------------------------------------------------------
SUMMARY="$OUT/summary.md"
{
  echo "# Perf run summary: $LABEL"
  echo
  echo "Device: $MODEL / Android $RELEASE (API $SDK) / $ABI"
  echo "APK sha256: $BUILD_HASH"
  echo
  echo "## Cold start (per run, ms)"
  echo
  echo "| run# | status | launch_state | TotalTime | WaitTime |"
  echo "|---|---|---|---|---|"
  tail -n +2 "$CSV" | while IFS=, read -r r s ls t w; do
    echo "| $r | $s | $ls | $t | $w |"
  done
  echo
  echo "## Frame metrics"
  echo
  echo "Raw: framestats.txt / gfxinfo.txt (janky frames, percentiles). No averaged value is recorded."
} > "$SUMMARY"

echo "done. raw output: $OUT"
echo "paste per-run numbers into android/docs/verification/performance.md"