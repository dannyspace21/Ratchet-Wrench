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
PKG=com.ratchetwrench.app
export MSYS_NO_PATHCONV=1

dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1; }

# Prints "x y" of the centre of the first node whose text or content-description contains $1 (case-insensitive).
find_text() {
  dump
  python3 - "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
want = sys.argv[1].lower()
for n in ET.parse("/tmp/ui.xml").iter("node"):
    label = ((n.get("text") or "") + " " + (n.get("content-desc") or "")).lower()
    if want in label:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
        print((x1 + x2) // 2, (y1 + y2) // 2); break
PY
}

wait_text() {   # wait_text "text" [seconds]
  for _ in $(seq 1 "${2:-20}"); do [ -n "$(find_text "$1")" ] && return 0; sleep 1; done
  echo "::error::Never saw \"$1\" on screen"; adb exec-out screencap -p > /tmp/claude-failed-screen.png 2>/dev/null || true; fail_with_log
}

tap_text() {    # tap_text "text" — scrolls down a little if it isn't visible yet
  for attempt in 1 2 3 4 5 6; do
    local xy; xy="$(find_text "$1")"
    if [ -n "$xy" ]; then adb shell input tap $xy; sleep 1.5; return 0; fi
    adb shell input swipe 540 1700 540 700 300; sleep 1
  done
  echo "::error::Couldn't find \"$1\" to tap"; fail_with_log
}

crashes() { adb logcat -d -b crash 2>/dev/null | grep -E "FATAL EXCEPTION|AndroidRuntime" | head -1 || true; }

fail_with_log() {
  echo "----- crash log -----"; adb logcat -d -b crash -b main 2>/dev/null | grep -B2 -A40 "FATAL EXCEPTION" | head -120
  exit 1
}

check_no_crash() {
  if [ -n "$(crashes)" ]; then echo "::error::The app crashed ($1)"; fail_with_log; fi
}

adb logcat -c
adb install -r -g "$APK"
adb shell pm clear "$PKG" >/dev/null
adb logcat -c

echo "== Open the app and use it on this phone =="
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
wait_text "Start on this phone" 40
tap_text "Start on this phone"
wait_text "No vehicles yet" 20
check_no_crash "after start"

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
