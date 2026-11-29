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

wait_text() {   # wait_text "text" [seconds] — looks down the screen for the first half of the time, then back up (Settings is long,
                #   and coming back from another screen can leave it scrolled anywhere)
  local i n="${2:-20}"
  for i in $(seq 1 "$n"); do
    [ -n "$(find_text "$1")" ] && return 0
    # every third second without it on screen, scroll a screen: down in the first half, up in the second
    if [ $((i % 3)) -eq 0 ]; then
      if [ "$i" -le $((n / 2)) ]; then adb shell input swipe 540 1700 540 700 300; else adb shell input swipe 540 700 540 1700 300; fi
    fi
    sleep 1
  done
  echo "::error::Never saw \"$1\" on screen (scrolled down, then up, to look)"; adb exec-out screencap -p > "$SHOTS/failed.png" 2>/dev/null || true; cp /tmp/ui.xml "$SHOTS/failed.xml" 2>/dev/null || true; fail_with_log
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

tap_text() {    # tap_text "text" — looks down the screen, then back up: the label may be above where an earlier step scrolled to
  local attempt xy
  for attempt in 1 2 3 4 5 6; do
    xy="$(find_text "$1")"
    if [ -n "$xy" ]; then adb shell input tap $xy; sleep 1.5; return 0; fi
    adb shell input swipe 540 1700 540 700 300; sleep 1     # scroll down
  done
  for attempt in 1 2 3 4 5 6 7 8 9 10; do
    xy="$(find_text "$1")"
    if [ -n "$xy" ]; then adb shell input tap $xy; sleep 1.5; return 0; fi
    adb shell input swipe 540 700 540 1700 300; sleep 1     # scroll back up
  done
  echo "::error::Couldn't find \"$1\" to tap (looked down, then up)"; adb exec-out screencap -p > "$SHOTS/failed-tap.png" 2>/dev/null || true; cp /tmp/ui.xml "$SHOTS/failed-tap.xml" 2>/dev/null || true; fail_with_log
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
