#!/usr/bin/env bash
# emulator-system-test.sh — a FULL pass through the phone app on a real Android (emulator), release APK.
#
# Use it like a person would, with real-world data: start phone-only, add a real vehicle (2015 Lexus RC 350) and a real
# maintenance entry, look at every Settings card, open both Feedback & Support forms, change theme and units, check
# for updates, share a link into the app, rotate the screen, leave and come back, then random taps.  After EVERY
# step the crash log is checked; any fatal exception fails the run and prints the stack trace.
# Screenshots of each step go to $SHOTS (uploaded by the workflow).
#
# Usage: scripts/emulator-system-test.sh path/to/app.apk
set -euo pipefail
APK="${1:?usage: emulator-system-test.sh app.apk}"
source "$(dirname "$0")/emulator-lib.sh"

step() { echo "== $1 =="; }
ok()   { check_no_crash "$1"; shot "$(echo "$1" | tr ' /' '__')"; pass "$1"; }

adb install -r -g "$APK"
adb shell pm clear "$PKG" >/dev/null
adb logcat -c

step "First launch: use it on this phone"
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
wait_text "Start on this phone" 40; ok "welcome screen"
tap_text "Start on this phone"
wait_text "A quick look around" 20; ok "walkthrough first card"
tap_text "Skip"
wait_text "No vehicles yet" 20; ok "empty garage"

step "Add a real vehicle (2015 Lexus RC 350)"
# (The Save button is below the fold and not in a screen dump, so wait for a field; tap_text scrolls to the button later.)
tap_text "Add vehicle"; wait_text "Current mileage" 15
type_into "Make" "Lexus"
type_into "Model" "RC 350"
type_into "Current mileage" "42000"
tap_text "Save vehicle"
wait_text "Step 1 of 8" 20; ok "vehicle tour"
tap_text "Next"; wait_text "Step 2 of 8" 10
tap_text "Skip"
wait_text "of 11 done" 15; ok "setup list"
adb shell input keyevent KEYCODE_BACK   # Back is "I'll do it later": the vehicle, with a note where the list lives
wait_text "Add entry" 20; ok "vehicle saved and opened"

step "Record real maintenance"
tap_text "Add entry"
type_into "Description" "Oil change 0W-20"
tap_text "Save entry"
wait_text "Oil change" 20; ok "entry saved and listed"

step "Vehicle tabs"
for tab in "Reminders" "Parts" "History" "Metrics" "Specs" "Docs"; do
  xy="$(find_text "$tab")"; if [ -n "$xy" ]; then adb shell input tap $xy; sleep 1.5; check_no_crash "tab $tab"; pass "tab $tab"; fi
done
go_garage; ok "back to the garage"

step "Settings: every card"
tap_text "Settings"; wait_text "Appearance" 20
for t in Dark Light System Kilometers Miles; do tap_text "$t"; check_no_crash "setting $t"; done; pass "theme and units"
tap_text "Check for updates now"; sleep 4; check_no_crash "update check"; pass "check for updates (network)"
wait_text "Smart Shopping" 10; tap_text "RockAuto"; sleep 1; check_no_crash "RockAuto toggle off"; tap_text "RockAuto"; sleep 1; ok "RockAuto toggled off and on"
wait_text "Feedback & Support" 10; wait_text "Something isn't working as expected? Let us know." 5
wait_text "Have an idea for a new feature or improvement?" 5; ok "Feedback & Support rows"
tap_text "Release notes"; sleep 2; check_no_crash "release notes"; pass "release notes"
wait_text "About Ratchet Wrench" 10; ok "about card"

step "Suggest a Feature form"
tap_text "Suggest a Feature"; wait_text "Problem or improvement" 15; ok "suggest form opens"
# Empty form: the app refuses before sending anything (nothing reaches GitHub).
tap_first "Send suggestion" "Continue on GitHub"; wait_text "Please give your idea a short title." 10; ok "suggest form validates"
adb shell input keyevent KEYCODE_BACK; sleep 1
step "Report a Bug form"
tap_text "Report a Bug"; wait_text "What happened" 15; ok "bug form opens"
tap_first "Send report" "Continue on GitHub"; wait_text "Please describe the problem in a few words." 10; ok "bug form validates"
adb shell input keyevent KEYCODE_BACK; sleep 1

step "Shopping cart"
go_garage
tap_text "Shopping Cart"; wait_text "Shopping Cart" 10; ok "shopping cart opens"
go_garage

step "Rotate the screen on Settings and rotate back"
tap_text "Settings"; wait_text "Appearance" 15
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1; sleep 3; ok "landscape"
adb shell settings put system user_rotation 0; sleep 3; ok "portrait again"

step "Leave the app and come back (state restore)"
adb shell input keyevent KEYCODE_HOME; sleep 2
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null; sleep 3; ok "returned from the background"

step "Share a link into the app (owner's manual)"
adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "https://owners.ford.com/manual" \
  -n "$PKG/.ShareActivity" >/dev/null; sleep 4; ok "share target opens"
adb shell input keyevent KEYCODE_BACK; sleep 1

step "Kill the app and restart: data is still there"
adb shell am force-stop "$PKG"; sleep 1
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
wait_text "RC 350" 30; ok "vehicle survived a restart"

step "Random taps (monkey), three seeds"
for seed in 7 11 42; do
  adb shell monkey -p "$PKG" -s "$seed" --throttle 200 --pct-syskeys 0 --pct-appswitch 0 --pct-anyevent 0 \
    --ignore-security-exceptions -v 900 > "$SHOTS/monkey-$seed.txt" 2>&1 || true
  check_no_crash "monkey seed $seed"
  adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
done
pass "monkey, three seeds"
echo "Full Android system test passed."
