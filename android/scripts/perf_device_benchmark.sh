#!/usr/bin/env bash
# Reproducible device performance benchmark for the Android app (tasks 14.3 / 14.4).
# Measures external cold start (am start -W) and drives the primary navigation, then samples
# dumpsys gfxinfo. Debug build on an emulator is used as the baseline while release split (15.1)
# is not yet available; the report states this caliber explicitly.
#
# Usage:  ./scripts/perf_device_benchmark.sh [AVD_NAME] [RUNS]
#   AVD_NAME default Pixel_10 ; RUNS default 3
# Run from the `android/` directory. Boot/teardown are handled here so a single invocation owns the
# emulator lifecycle (the CI/session shell reclaims child processes when a command ends).
set -u
AVD="${1:-Pixel_10}"
RUNS="${2:-3}"
PKG="com.dunodoge.flowpage"
ACT="$PKG/.app.MainActivity"
SDK="${ANDROID_HOME:-$HOME/AppData/Local/Android/Sdk}"
EMU="$SDK/emulator/emulator.exe"
[ -x "$EMU" ] || EMU="$SDK/emulator/emulator"

"$EMU" -avd "$AVD" -wipe-data -no-window -no-snapshot -no-audio -no-boot-anim \
  -gpu swiftshader_indirect > "/tmp/emu_${AVD}.log" 2>&1 &
EMUPID=$!
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 4; done
adb shell settings put global window_animation_scale 0 >/dev/null 2>&1
adb shell settings put global transition_animation_scale 0 >/dev/null 2>&1
adb shell settings put global animator_duration_scale 0 >/dev/null 2>&1
echo "API=$(adb shell getprop ro.build.version.sdk | tr -d '\r') release=$(adb shell getprop ro.build.version.release | tr -d '\r') avd=$AVD"
adb install -r app/build/outputs/apk/debug/app-debug.apk | tail -1

echo "== external cold start x$RUNS (ms) =="
for i in $(seq 1 "$RUNS"); do
  adb shell am force-stop "$PKG" >/dev/null 2>&1
  sleep 1
  echo "--- run $i ---"
  adb shell am start -W -S -n "$ACT" 2>&1 | tr -d '\r' | grep -E "Status|LaunchState|TotalTime|WaitTime"
done

echo "== primary navigation: 收藏 / 同步 / 设置 / back =="
adb shell am force-stop "$PKG" >/dev/null 2>&1
adb shell am start -n "$ACT" >/dev/null 2>&1
sleep 3
# Bottom tab centers on a 1080x2424 phone window.
adb shell input tap 180 2300 >/dev/null 2>&1; sleep 1
adb shell input tap 540 2300 >/dev/null 2>&1; sleep 1
adb shell input tap 900 2300 >/dev/null 2>&1; sleep 1
adb shell input tap 180 2300 >/dev/null 2>&1; sleep 1
adb shell input keyevent 4 >/dev/null 2>&1  # system back from root exits to launcher

echo "== gfxinfo frame stats (post navigation) =="
adb shell dumpsys gfxinfo "$PKG" | grep -E "Total frames|Janky frames|50th percentile|90th percentile|95th percentile|99th percentile"

adb emu kill >/dev/null 2>&1
sleep 2
kill "$EMUPID" 2>/dev/null
echo "done"