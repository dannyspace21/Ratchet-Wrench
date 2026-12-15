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
    if UPDATER in class_names(play_apk, tools):
        failures.append("Play build still contains the updater code (Updater)")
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

    for f in failures:
        print(f"FAIL {f}")
    if not failures:
        print(f"ok  Play build {PLAY_ID}: no install permission, no updater; bundle matches")
        print(f"ok  Direct build {DIRECT_ID}: self-updater present")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
