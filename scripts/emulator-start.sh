#!/usr/bin/env bash
# emulator-start.sh — start the "rw" Android emulator headless and wait (at most 8 minutes) until it has booted.
# On any problem it prints what the emulator said, so a hung CI job tells us WHY instead of waiting for a timeout.
set -uo pipefail
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"

diag() {
  echo "----- diagnostics -----"
  ls -l /dev/kvm 2>&1; id; echo "emulator processes:"; pgrep -a emulator || true
  echo "adb devices:"; adb devices -l 2>&1 || true
  echo "----- emulator.log (last 80 lines) -----"; tail -80 emulator.log 2>/dev/null || true
}

[ -e /dev/kvm ] || { echo "::error::/dev/kvm is missing: this runner can't hardware-accelerate the emulator"; diag; exit 1; }
adb start-server
nohup emulator -avd rw -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader_indirect -accel on \
  -camera-back none -camera-front none > emulator.log 2>&1 &
EMU=$!

for i in $(seq 1 96); do   # 96 x 5 s = 8 minutes
  if ! kill -0 "$EMU" 2>/dev/null; then echo "::error::The emulator process exited early"; diag; exit 1; fi
  state="$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
  [ "$state" = "1" ] && break
  sleep 5
done
if [ "${state:-}" != "1" ]; then echo "::error::The emulator did not finish booting in 8 minutes"; diag; exit 1; fi

adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard || true
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
echo "Booted: Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
