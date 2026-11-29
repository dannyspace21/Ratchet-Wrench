#!/usr/bin/env bash
# emulator-lib.sh — helpers shared by emulator-smoke.sh and emulator-system-test.sh (source this file).
# Drives the app through adb + uiautomator: find a label on screen, tap it, type into a field, fail on any crash.
PKG=com.ratchetwrench.app
export MSYS_NO_PATHCONV=1
SHOTS="${SHOTS:-/tmp/rw-shots}"; mkdir -p "$SHOTS"

dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1; }

# Android's first-run permission prompt ("Allow Ratchet Wrench to send you notifications?") covers the app: answer it like a
# person would (Allow), then continue.  Works from the screen dump already on disk.
answer_permission_prompt() {
  grep -q "send you notifications" /tmp/ui.xml 2>/dev/null || return 0
  local xy
  xy="$(python3 - <<'PY'
import re, xml.etree.ElementTree as ET
for n in ET.parse("/tmp/ui.xml").iter("node"):
    if (n.get("text") or "").strip().lower() == "allow":
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
        print((x1 + x2) // 2, (y1 + y2) // 2); break
PY
)"
  [ -n "$xy" ] && { adb shell input tap $xy; sleep 2; dump; }
  return 0
}

# Prints "x y" of the centre of the node labelled $1.  An EXACT label wins over a partial one: tapping "Add vehicle" must hit the
# button, not the sentence “Tap "Add vehicle" — you can scan the VIN barcode.” that happens to contain the same words.
find_text() {
  dump
  answer_permission_prompt
  python3 - "$1" "${EXACT:-0}" <<'PY'
import re, sys, xml.etree.ElementTree as ET
want = sys.argv[1].lower().strip()
exact_only = sys.argv[2] == "1"   # EXACT=1 find_text "x": only a label that IS "x" counts
exact = partial = None
for n in ET.parse("/tmp/ui.xml").iter("node"):
    labels = [(n.get("text") or "").strip().lower(), (n.get("content-desc") or "").strip().lower()]
    labels = [l for l in labels if l]
    if not labels:
        continue
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    centre = ((x1 + x2) // 2, (y1 + y2) // 2)
    if exact is None and any(l == want for l in labels):
        exact = centre
    elif partial is None and any(want in l for l in labels):
        partial = centre
hit = exact if exact_only else (exact or partial)
if hit:
    print(*hit)
PY
}

# What's on screen, as one line (to tell whether a swipe still moved anything).
screen_sig() { python3 -c 'import sys,xml.etree.ElementTree as ET; print("|".join((n.get("text") or "")+"/"+(n.get("bounds") or "") for n in ET.parse("/tmp/ui.xml").iter("node")))' 2>/dev/null | md5sum; }

# seek_text "text" — prints "x y" of the label, scrolling to find it: down until the screen stops moving (the bottom), then up
# until it stops moving (the top).  Sweeps the WHOLE screen whatever its length and wherever an earlier step left it scrolled,
# so no step depends on how far to scroll or how long to wait.  Prints nothing if the label is nowhere on the screen.
seek_text() {
  local xy dir before swipe i
  xy="$(find_text "$1")"; [ -n "$xy" ] && { echo "$xy"; return 0; }
  for dir in down up; do
    if [ "$dir" = down ]; then swipe="540 1700 540 700"; else swipe="540 700 540 1700"; fi
    for i in $(seq 1 15); do
      before="$(screen_sig)"
      adb shell input swipe $swipe 300 >/dev/null 2>&1; sleep 1
      xy="$(find_text "$1")"; [ -n "$xy" ] && { echo "$xy"; return 0; }
      [ "$(screen_sig)" = "$before" ] && break      # didn't move: this end reached
    done
  done
  return 0
}

wait_text() {   # wait_text "text" [seconds] — waits for the label (a screen may still be loading), sweeping the whole screen each try
  local end=$((SECONDS + ${2:-20}))
  while :; do
    [ -n "$(seek_text "$1")" ] && return 0
    [ "$SECONDS" -ge "$end" ] && break
    sleep 1
  done
  echo "::error::Never saw \"$1\" on screen (looked over the whole screen, down and up)"; adb exec-out screencap -p > "$SHOTS/failed.png" 2>/dev/null || true; cp /tmp/ui.xml "$SHOTS/failed.xml" 2>/dev/null || true; fail_with_log
}

# Back to the garage (the start screen with the Shopping Cart and Settings buttons) from wherever the app is, like a person
# pressing Back; if Back left the app, open it again.  Steps that tap "Settings" start from here, so they never depend on
# where an earlier step happened to end up.
go_garage() {
  local i
  for i in 1 2 3 4 5; do
    if [ -n "$(EXACT=1 find_text "Garage")" ]; then return 0; fi   # the garage's own title (exact: other screens mention "garage")
    if ! adb shell dumpsys window 2>/dev/null | grep -E "mCurrentFocus|mFocusedApp" | grep -q "$PKG"; then
      adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true; sleep 2
    else
      adb shell input keyevent KEYCODE_BACK; sleep 1
    fi
  done
  [ -n "$(EXACT=1 find_text "Garage")" ] || { echo "::error::Couldn't get back to the garage"; screen_texts; fail_with_log; }
}

tap_text() {    # tap_text "text" — finds the label anywhere on the screen (see seek_text) and taps it
  local xy
  xy="$(seek_text "$1")"
  if [ -n "$xy" ]; then adb shell input tap $xy; sleep 1.5; return 0; fi
  echo "::error::Couldn't find \"$1\" to tap (looked over the whole screen, down and up)"; adb exec-out screencap -p > "$SHOTS/failed-tap.png" 2>/dev/null || true; cp /tmp/ui.xml "$SHOTS/failed-tap.xml" 2>/dev/null || true; fail_with_log
}

# tap_first "A" "B" … — taps the first of these labels that is on screen (a button reads differently in different builds:
# a release that can send reports from the app shows "Send suggestion", one that can't shows "Continue on GitHub").
tap_first() {
  local l xy
  for l in "$@"; do xy="$(seek_text "$l")"; [ -n "$xy" ] && { adb shell input tap $xy; sleep 1.5; return 0; }; done
  echo "::error::None of these was on screen to tap: $*"; screen_texts; fail_with_log
}

crashes() { adb logcat -d -b crash 2>/dev/null | grep -E "FATAL EXCEPTION|AndroidRuntime" | head -1 || true; }

# Print every label currently on screen (so a CI log shows WHAT was there when an expected text was missing).
screen_texts() {
  echo "----- on screen now -----"
  dump
  python3 - <<'PY'
import xml.etree.ElementTree as ET
seen = []
for n in ET.parse("/tmp/ui.xml").iter("node"):
    for v in (n.get("text"), n.get("content-desc")):
        if v and v.strip() and v not in seen: seen.append(v)
for v in seen[:80]: print("  |", v.replace("\n", " ")[:140])
PY
}

fail_with_log() {
  screen_texts
  echo "----- crash log -----"; adb logcat -d -b crash -b main 2>/dev/null | grep -B2 -A40 "FATAL EXCEPTION" | head -120
  exit 1
}

check_no_crash() {
  if [ -n "$(crashes)" ]; then echo "::error::The app crashed ($1)"; fail_with_log; fi
}


type_into() {   # type_into "Field label" "text" — taps the field by its label, types (spaces become %s)
  tap_text "$1"; sleep 0.5
  adb shell input text "$(printf '%s' "$2" | sed 's/ /%s/g')"; sleep 0.5
  adb shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true   # close the keyboard
  sleep 0.5
}

shot() { adb exec-out screencap -p > "$SHOTS/$1.png" 2>/dev/null || true; }

pass() { echo "PASS $1"; }
