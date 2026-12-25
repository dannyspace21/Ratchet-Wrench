#!/usr/bin/env python3
"""
check_play_build.py — proves the Google Play build has no self-updater (issue #120), run by the
release workflow on every build.

Google Play does not allow an app to install its own updates (REQUEST_INSTALL_PACKAGES may not be
used for that), so the Play build must leave out the permission, the receiver and the updater code,
and use its own app ID.  The direct (GitHub) build keeps all three.  This script checks both, so a
change that breaks either side fails the build instead of reaching Play review or the owner's phone.

Usage: python3 android/check_play_build.py <play.apk> <play.aab> <direct.apk> <android-build-tools-dir>
"""

import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

PLAY_ID = "com.dsmlabs.ratchetwrench"
DIRECT_ID = "com.ratchetwrench.app"
PERMISSION = "android.permission.REQUEST_INSTALL_PACKAGES"
RECEIVER = "com.ratchetwrench.app.update.InstallResultReceiver"
UPDATER = "Lcom/ratchetwrench/app/update/Updater;"
# Crash reports (D156): Play sends them through Google's "cct" channel, off until the user agrees;
# the direct build keeps that channel closed and has no Crashlytics.
CCT = "backend:com.google.android.datatransport.cct.CctBackendFactory"
CRASHLYTICS_OFF = "firebase_crashlytics_collection_enabled"
CRASHLYTICS = "Lcom/google/firebase/crashlytics/CrashlyticsRegistrar;"  # kept by name; R8 renames the rest
# Buying Pro (D165): Play Billing is in the Play build only.  The billing library brings play-services-location along,
# which must not add a location permission.
BILLING = "com.android.vending.BILLING"
# Recording Pulse with the app closed (D191): the direct build only, while Pulse is "coming soon" on Play.
PULSE = ("android.permission.FOREGROUND_SERVICE", "com.ratchetwrench.app.data.PulseService", "com.ratchetwrench.app.data.PulseWidget")
LOCATION = re.compile(r"android\.permission\.ACCESS_\w*LOCATION")


def manifest(apk: Path, tools: Path) -> str:
    # Reviewed: build-machine tool; fixed SDK program + file path as a list, no shell.
    return subprocess.run([str(tools / "aapt2"), "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)],  # nosemgrep
                          capture_output=True, text=True, check=True).stdout


def package(text: str) -> str:
    m = re.search(r'A: package="([^"]+)"', text)
    return m.group(1) if m else ""


def class_names(apk: Path, tools: Path) -> str:
    out = []
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if re.fullmatch(r"classes\d*\.dex", name):
                path = z.extract(name, tmp)
                # Reviewed: fixed SDK program + extracted file path, no shell.
                out.append(subprocess.run([str(tools / "dexdump"), path], capture_output=True, text=True, errors="replace").stdout)  # nosemgrep
    return "\n".join(line for text in out for line in text.splitlines() if "Class descriptor" in line)


def main() -> int:
    play_apk, play_aab, direct_apk, tools = (Path(a) for a in sys.argv[1:5])
    failures = []

    play = manifest(play_apk, tools)
    if package(play) != PLAY_ID:
        failures.append(f"Play build app ID is {package(play)!r}, expected {PLAY_ID}")
    if PERMISSION in play:
        failures.append(f"Play build asks for {PERMISSION}")
    if RECEIVER in play:
        failures.append(f"Play build declares {RECEIVER}")
    play_classes = class_names(play_apk, tools)
    if UPDATER in play_classes:
        failures.append("Play build still contains the updater code (Updater)")
    if CRASHLYTICS not in play_classes or CCT not in play:
        failures.append("Play build has no working crash reporting (Crashlytics class or cct channel missing)")
    if not re.search(CRASHLYTICS_OFF + r'".*\n.*value\(0x01010024\)=(false|\(type 0x12\)0x0)', play):
        failures.append("Play build does not start with crash reports off")
    if BILLING not in play:
        failures.append(f"Play build cannot sell Pro ({BILLING} missing)")
    if LOCATION.search(play):
        failures.append("Play build asks for a location permission")
    failures += [f"Play build declares {x}" for x in PULSE if x in play]
    if re.search(r'debuggable\(0x0101000f\)=(true|\(type 0x12\)0xffffffff)', play):
        failures.append("Play build is debuggable")

    # The bundle uploaded to Play must hold the same manifest.
    with zipfile.ZipFile(play_aab) as z:
        if "base/manifest/AndroidManifest.xml" not in z.namelist():
            failures.append("Play bundle has no base manifest")
        else:
            data = z.read("base/manifest/AndroidManifest.xml")  # protobuf; the strings are plain bytes
            if PLAY_ID.encode() not in data:
                failures.append(f"Play bundle is not {PLAY_ID}")
            if PERMISSION.encode() in data:
                failures.append(f"Play bundle asks for {PERMISSION}")

    direct = manifest(direct_apk, tools)
    if package(direct) != DIRECT_ID:
        failures.append(f"Direct build app ID is {package(direct)!r}, expected {DIRECT_ID}")
    if PERMISSION not in direct or RECEIVER not in direct:
        failures.append("Direct build lost its self-updater (permission or receiver missing)")
    failures += [f"Direct build lost {x}" for x in PULSE if x not in direct]
    if BILLING in direct:
        failures.append("Direct build has Play Billing (it always has Pro)")
    if CCT in direct or CRASHLYTICS in class_names(direct_apk, tools):
        failures.append("Direct build can send data to Google (cct channel or Crashlytics present)")

    for f in failures:
        print(f"FAIL {f}")
    if not failures:
        print(f"ok  Play build {PLAY_ID}: no install permission, no updater; crash reports present and off until agreed; Play Billing in; bundle matches")
        print(f"ok  Direct build {DIRECT_ID}: self-updater present; no Crashlytics, cct channel closed, no Play Billing")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
