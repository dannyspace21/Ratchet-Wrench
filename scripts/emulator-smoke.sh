#!/usr/bin/env bash
# emulator-smoke.sh — run the REAL release APK on a REAL Android (emulator) and fail on any crash.
#
# Why: the unit tests run on the desktop JVM, whose regex engine, class loading and R8-free code differ from
# Android's.  A pattern that Android's regex engine rejects ("(?U)") passed every test and crashed 1.0.47 as soon as
# Settings opened.  This script installs the signed, shrunk (R8) release build, opens the screens people use, then
# lets the Android "monkey" tap randomly, and fails if the app ever logs a fatal exception.
#
# Needs an emulator/phone already booted and visible to adb.  Usage: scripts/emulator-smoke.sh path/to/app.apk
set -euo pipefail
APK="${1:?usage: emulator-smoke.sh app.apk}"
source "$(dirname "$0")/emulator-lib.sh"

adb logcat -c
adb install -r -g "$APK"
adb shell pm clear "$PKG" >/dev/null
adb logcat -c

echo "== Open the app and use it on this phone =="
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
wait_text "Start on This Phone" 40
tap_text "Start on This Phone"
wait_text "A quick look around" 20
tap_text "Skip"
wait_text "No vehicles yet" 20
check_no_crash "after start"

echo "== Hold text to copy it (D202) =="
xy="$(find_text "No vehicles yet")"; set -- $xy
adb shell input swipe "$1" "$2" "$1" "$2" 1000; sleep 1.5
check_no_crash "holding text"
# the Copy button floats in a window of its own, so look through every window
adb shell uiautomator dump --windows /sdcard/w.xml >/dev/null 2>&1; adb pull /sdcard/w.xml /tmp/w.xml >/dev/null 2>&1
grep -q 'text="Copy"' /tmp/w.xml || { echo "::error::Holding text didn't offer Copy"; grep -o 'text="[^"]\+"' /tmp/w.xml | sort -u | head -40; fail_with_log; }
echo "Copy is offered."
adb shell input tap 540 1500; sleep 1            # an empty spot: nothing selected any more

echo "== Settings (the 1.0.47 crash) =="
tap_text "Settings"
wait_text "Appearance" 20
tap_text "Feedback & Support"
check_no_crash "Settings"
tap_text "Suggest a Feature"
wait_text "Problem or improvement" 15
check_no_crash "Suggest a Feature"
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_text "Report a Bug"
wait_text "What happened" 15
check_no_crash "Report a Bug"
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_text "Smart Shopping"; sleep 1
check_no_crash "Smart Shopping settings"

echo "== Random taps (monkey), two seeds =="
for seed in 11 42; do
  adb shell monkey -p "$PKG" -s "$seed" --throttle 250 --pct-syskeys 0 --pct-appswitch 0 --pct-anyevent 0 \
    --ignore-security-exceptions -v 700 > /tmp/monkey-$seed.txt 2>&1 || true
  grep -E "CRASH|ANR" /tmp/monkey-$seed.txt | head -3 || true
  check_no_crash "monkey seed $seed"
  adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
done
echo "Android smoke test passed: no crash."
