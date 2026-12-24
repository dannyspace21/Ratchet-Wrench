"""Builds Pulse's list of manufacturer sensors from OBDb (https://github.com/OBDb), for every make it has.

  python3 -I tools/make_obd_makers.py <folder of OBDb clones> <this repository>

The folder holds one clone per OBDb repository (Toyota, Ford-F-150, ...).  Writes, all under OBDb's own licence (CC BY-SA 4.0):
  android/app/src/main/resources/obd/makers.tsv   which computer to ask for what on each model, and how to read the answers
  android/app/src/main/resources/obd/names.tsv    each sensor's name, unit and heading
  web/obd/names.tsv                               the same names, for readings that were synced to the computer

Only requests that read are taken (services 21 and 22), and none that need a diagnostic session.  Left out: identifiers and serial
numbers, GPS positions, and values OBDb has no unit for.
"""
import collections
import glob
import hashlib
import json
import math
import os
import re
import sys

FIRST, LAST = 1980, 2035
CREDIT = ("# Vehicle signal definitions adapted from the OBDb (https://github.com/OBDb), by OBDb contributors, licensed under CC BY-SA 4.0\n"
          "# (https://creativecommons.org/licenses/by-sa/4.0/).  Changes: a selection, units made metric, repeated definitions joined.\n"
          "# This file is under the same licence.  Made by tools/make_obd_makers.py; don't edit it by hand.\n")

# OBDb unit -> (shown unit, factor, offset, measure, most decimals)
UNITS = {
    "scalar": ("", 1, 0, "", 2), "percent": ("%", 1, 0, "", 1), "volts": ("V", 1, 0, "", 3), "millivolts": ("V", .001, 0, "", 3),
    "celsius": ("°C", 1, 0, "temp", 0), "fahrenheit": ("°C", 5 / 9, -160 / 9, "temp", 0), "kelvin": ("°C", 1, -273.15, "temp", 0),
    "degrees": ("°", 1, 0, "", 1), "radians": ("°", 180 / math.pi, 0, "", 1), "newtonMeters": ("Nm", 1, 0, "torque", 0),
    "bars": ("kPa", 100, 0, "press", 0), "kilopascal": ("kPa", 1, 0, "press", 0), "psi": ("kPa", 6.894757, 0, "press", 0),
    "kilometers": ("km", 1, 0, "dist", 0), "miles": ("km", 1.609344, 0, "dist", 0), "meters": ("m", 1, 0, "", 1),
    "centimeters": ("mm", 10, 0, "", 0), "millimeters": ("mm", 1, 0, "", 1), "feet": ("m", .3048, 0, "", 1), "inches": ("mm", 25.4, 0, "", 1),
    "milliseconds": ("ms", 1, 0, "", 2), "seconds": ("s", 1, 0, "", 1), "minutes": ("min", 1, 0, "", 0), "hours": ("h", 1, 0, "", 0),
    "rpm": ("rpm", 1, 0, "", 0), "amps": ("A", 1, 0, "", 2), "milliamps": ("mA", 1, 0, "", 1), "hertz": ("Hz", 1, 0, "", 1),
    "kilometersPerHour": ("km/h", 1, 0, "speed", 0), "milesPerHour": ("km/h", 1.609344, 0, "speed", 0),
    "liters": ("L", 1, 0, "vol", 1), "litersPerHour": ("L/h", 1, 0, "flow", 2), "gallons": ("L", 3.785412, 0, "vol", 1),
    "kilowattHours": ("kWh", 1, 0, "", 2), "wattHours": ("kWh", .001, 0, "", 2), "ampereHours": ("Ah", 1, 0, "", 1),
    "watts": ("W", 1, 0, "", 0), "kilowatts": ("kW", 1, 0, "", 1), "kiloohms": ("kΩ", 1, 0, "", 1), "milliohms": ("mΩ", 1, 0, "", 1),
    "ohms": ("Ω", 1, 0, "", 2), "metersPerSecondSquared": ("m/s²", 1, 0, "", 2), "gravity": ("m/s²", 9.80665, 0, "", 2),
    "kilogramsPerHour": ("kg/h", 1, 0, "", 1), "gramsPerSecond": ("g/s", 1, 0, "", 1), "milligramsPerStroke": ("mg/stroke", 1, 0, "", 1),
    "grams": ("g", 1, 0, "", 1), "kilograms": ("kg", 1, 0, "", 1),
    "kilowattHoursPer100Kilometers": ("kWh/100 km", 1, 0, "", 1), "kilowattHoursPer100Miles": ("kWh/100 km", 1 / 1.609344, 0, "", 1),
    "offon": ("", 1, 0, "pick:0=Off|1=On", 0), "onoff": ("", 1, 0, "pick:0=On|1=Off", 0),
    "noyes": ("", 1, 0, "pick:0=No|1=Yes", 0), "yesno": ("", 1, 0, "pick:0=Yes|1=No", 0),
}
# OBDb's standard metric -> the app's own reading, so the same thing isn't shown twice.
SAME = {
    "engineCoolantTemperature": "coolant", "engineOilTemperature": "oil", "transmissionFluidTemperature": "atf_pan", "speed": "speed",
    "engineSpeed": "rpm", "starterBatteryVoltage": "voltage", "intakeAirTemperature": "intake", "throttlePosition": "throttle",
    "engineLoad": "load", "massAirFlow": "maf", "fuelTankLevel": "fuel", "barometricPressure": "baro", "odometer": "odometer",
    "fuelRate": "fuel_rate", "distanceSinceDTCsCleared": "clr_dist", "ambientAirTemperature": "ambient",
}
SAME_UNIT = {"coolant": "°C", "oil": "°C", "atf_pan": "°C", "speed": "km/h", "rpm": "rpm", "voltage": "V", "intake": "°C", "throttle": "%",
             "load": "%", "maf": "g/s", "fuel": "%", "baro": "kPa", "odometer": "km", "fuel_rate": "L/h", "clr_dist": "km", "ambient": "°C"}
# The same, for sensors OBDb didn't tie to a metric: by name, when the unit fits too.
SAME_NAME = {
    "engine speed": "rpm", "engine rpm": "rpm", "vehicle speed": "speed", "engine coolant temperature": "coolant", "coolant temperature": "coolant",
    "intake air temperature": "intake", "intake air": "intake", "mass air flow": "maf", "calculated load": "load", "engine load": "load",
    "manifold absolute pressure": "map", "atmosphere pressure": "baro", "atmospheric pressure": "baro", "barometric pressure": "baro",
    "battery voltage": "voltage", "fuel level": "fuel", "engine run time": "runtime", "engine oil temperature": "oil", "ambient temperature": "ambient",
    "ambient air temperature": "ambient", "outside temperature": "ambient", "outside air temperature": "ambient", "throttle position": "throttle",
    "odometer": "odometer", "transmission fluid temperature": "atf_pan", "timing advance": "timing", "ignition timing advance": "timing",
    "short term fuel trim, bank 1": "stft1", "long term fuel trim, bank 1": "ltft1", "short term fuel trim, bank 2": "stft2", "long term fuel trim, bank 2": "ltft2",
    "short term fuel trim bank 1 sensor 1": "stft1", "long term fuel trim bank 1 sensor 1": "ltft1",
    "catalyst temperature bank 1 sensor 1": "cat_b1s1", "catalyst temperature bank 1 sensor 2": "cat_b1s2",
}
SAME_UNIT.update({"map": "kPa", "runtime": "s", "timing": "°", "stft1": "%", "ltft1": "%", "stft2": "%", "ltft2": "%", "cat_b1s1": "°C", "cat_b1s2": "°C"})
SKIP_NAME = re.compile(r"\b(serial|vin|part number|sensor id|identifier|latitude|longitude|injector code)\b", re.I)


def years(f):
    """The model years an OBDb filter covers.  "to" before "from" means up to one and again from the other."""
    if f is None:
        return set(range(FIRST, LAST + 1))
    lo, hi = f.get("from"), f.get("to")
    out = set(f.get("years", []))
    for y in range(FIRST, LAST + 1):
        if lo is not None and hi is not None:
            ok = lo <= y <= hi if lo <= hi else y <= hi or y >= lo
        else:
            ok = lo is not None and y >= lo or hi is not None and y <= hi
        if ok:
            out.add(y)
    return out & set(range(FIRST, LAST + 1))


def ranges(ys):
    """{2014, 2015, 2018} -> "14-15.18" ("" for every year)."""
    if len(ys) == LAST - FIRST + 1:
        return ""
    out, run = [], []
    for y in sorted(ys) + [None]:
        if run and y != run[-1] + 1 if y is not None else run:
            out.append(str(run[0]) if len(run) == 1 else f"{run[0]}-{run[-1]}")
            run = []
        if y is not None:
            run.append(y)
    return ".".join(out)


def num(x):
    return f"{x:.10g}"


def b36(n):
    s = ""
    while True:
        n, r = divmod(n, 36)
        s = "0123456789abcdefghijklmnopqrstuvwxyz"[r] + s
        if n == 0:
            return s


def address(c):
    """(send, receive, extended address, extended address of the answer), 3 hex digits for 11-bit CAN and 8 for 29-bit; None if unclear."""
    hdr, rax, eax, tst = c["hdr"].upper(), c.get("rax", "").upper(), c.get("eax", "").upper(), c.get("tst", "").upper()
    if len(hdr) == 3:
        if eax and hdr != "6F1" and not (rax and int(rax, 16) == int(hdr, 16) + 8):
            return None
        back = "" if not eax else tst or ("F1" if hdr == "6F1" else eax)
        if not rax and hdr == "6F1" and eax:
            rax = "6" + eax
        if not rax and not eax and hdr[0] == "7":
            rax = f"{int(hdr, 16) + 8:X}"      # the usual pairing, when OBDb doesn't say
        if not rax or len(rax) == 3:
            return hdr, rax, eax, back
        return None
    if len(hdr) == 4 and not eax:
        pri = c.get("pri", "18").upper().zfill(2)
        send = pri + hdr + (tst or "F1")
        if len(rax) == 8:
            return send, rax, "", ""
        if len(rax) == 6:
            return send, pri + rax, "", ""
        if hdr[:2] == "DA" and (not rax or rax == hdr[2:]):
            return send, pri + "DAF1" + hdr[2:], "", ""
    return None


def group(path, unit, name):
    top = path.split(".")[0]
    low = name.lower()
    if top == "Battery":
        return "batt"
    if top in ("Transmission", "Drivetrain"):
        return "trans"
    if top == "Tires":
        return "tires"
    if top == "Climate":
        return "cabin"
    if "transmission" in low or "clutch" in low or "torque converter" in low:
        return "trans"
    if unit == "°C":
        return "temp"
    if unit == "V":
        return "volt"
    if top in ("Brakes", "Movement", "Orientation", "Control") or "brake" in low or "steering" in low:
        return "chassis"
    return {"Fuel": "fuel", "Engine": "engine", "Trips": "trip", "Emissions": "emis"}.get(top, "other")


names = {}     # (name in small letters, unit, measure) -> [key, decimals, headings, same, spellings]
def reading(s):
    """One OBDb signal as (key, "bit:length:flags:scale:offset:min:max..."), or None when it is left out."""
    f = s["fmt"]
    label = re.sub(r"[\t\n]+", " ", s["name"]).strip()
    label = re.sub(r",? variant \w+$", "", label)     # several readings of one thing: the app shows it only when there is just one, or OBDb confirmed it
    top = s.get("path", "").split(".")[0]
    if s.get("hidden") or f["len"] > 32 or top == "GPS" or SKIP_NAME.search(label):
        return None
    words = f.get("map")
    if words:
        unit, k, add0, measure, most = "", 1, 0, "pick:" + "|".join(
            f"{int(n)}={re.sub(r'[|=\t]', ' ', w['description'])}" for n, w in sorted(words.items(), key=lambda x: int(x[0]))), 0
    elif f.get("unit") in UNITS:
        unit, k, add0, measure, most = UNITS[f["unit"]]
    else:
        return None
    scale = f.get("mul", 1) / f.get("div", 1) * k
    if scale == 0:
        return None
    add = f.get("add", 0) * k + add0
    lab = label[0].upper() + label[1:]
    n = names.get((lab.lower(), unit, measure))
    if n is None:
        h = int(hashlib.sha1(f"{lab.lower()}|{unit}|{measure}".encode()).hexdigest(), 16)
        n = names[(lab.lower(), unit, measure)] = ["m" + b36(h)[-8:], 0, collections.Counter(), collections.Counter(), collections.Counter()]
    n[1] = max(n[1], min(most, max(0, math.ceil(-math.log10(abs(scale)) - 1e-9))))
    n[4][lab] += 1
    n[2][group(s.get("path", ""), unit, label)] += 1
    same = SAME.get(s.get("suggestedMetric")) or SAME_NAME.get(lab.lower())
    n[3][same if same and SAME_UNIT[same] == unit else ""] += 1
    limits = [] if words else [num(min(f.get("min", 0) * k, f["max"] * k) + add0), num(f["max"] * k + add0)]
    empty = [num(f[e] * k + add0) if e in f else "" for e in ("nullmin", "nullmax")] if ("nullmin" in f or "nullmax" in f) and not words else []
    if limits and float(limits[0]) >= float(limits[1]):
        limits = ["", ""]
    flags = ("s" if f.get("sign") else "") + ("l" if f.get("blsb") else "")
    return n[0], ":".join([str(f.get("bix", 0)), str(f["len"]), flags, num(scale), num(add)] + limits + empty).rstrip(":")


def main():
    src, repo = sys.argv[1], sys.argv[2]
    ecus, asks, models = {}, {}, []
    left = collections.Counter()
    for folder in sorted(os.listdir(src), key=str.lower):
        if folder.startswith("."):
            continue
        files = sorted(glob.glob(os.path.join(glob.escape(os.path.join(src, folder)), "signalsets", "v3", "*.json")))
        for path in files:
            with open(path, encoding="utf-8") as fh:
                data = json.load(fh)
            stem = os.path.basename(path)[:-5]
            m = re.fullmatch(r"(\d{4})-(\d{4})", stem)
            if stem != "default" and not m:
                raise SystemExit(f"Unknown file name: {path}")
            mine = {}
            for c in data.get("commands", []):
                (service, pid), = c["cmd"].items()
                if service not in ("21", "22"):
                    left["standard or other service"] += 1; continue
                if c.get("din") or c.get("proto") or c.get("init"):
                    left["needs a session or an older protocol"] += 1; continue
                where = address(c)
                if where is None:
                    left["address not clear"] += 1; continue
                if not re.fullmatch(r"[0-9A-Fa-f]{%d}" % (2 if service == "21" else 4), pid):
                    left["request not clear"] += 1; continue
                got = list(dict.fromkeys(r for r in map(reading, c["signals"]) if r))
                if not got:
                    left["nothing to show"] += 1; continue
                valid = years(c.get("filter"))
                sure = set() if c.get("dbg") else valid - years(c["dbgfilter"]) if "dbgfilter" in c else valid
                e = ecus.setdefault(where, len(ecus))
                text = f"{b36(e)}\t{service}{pid.upper()}\t" + ",".join(f"{k}:{r}" for k, r in got)
                i = asks.setdefault(text, len(asks))
                if valid:
                    mine[i] = (ranges(valid), ranges(sure) if sure else None)
            if mine or m:
                models.append((folder, m.groups() if m else ("", ""), mine))
    keys = collections.Counter(n[0] for n in names.values())
    twice = [k for k, n in keys.items() if n > 1]
    if twice:
        raise SystemExit(f"Two sensors share a key: {twice}")

    lines = [CREDIT + "# E: send to, answer from, extended address, extended address of the answer.  C: E's number, request, sensors.\n"
             "# M: OBDb's name, from year, to year, then C numbers (each counted from the one before); !years = only those; @years = confirmed on those."]
    lines += ["E\t" + "\t".join(e) for e in ecus]
    lines += ["C\t" + t for t in asks]
    for folder, (a, b), mine in models:
        last, out = 0, []
        for i, (valid, sure) in sorted(mine.items()):
            out.append(b36(i - last) + ("!" + valid if valid else "") + ("@" + sure if sure is not None else ""))
            last = i
        lines.append(f"M\t{folder}\t{a}\t{b}\t" + ",".join(out))
    book = [CREDIT + "# key, name, metric unit, decimals, measure, heading, the standard reading it repeats"]
    for (_, unit, measure), (key, decimals, groups, same, spelled) in sorted(names.items()):
        real = [s for s in same if s]
        book.append("\t".join([key, spelled.most_common(1)[0][0], unit, str(decimals), measure, groups.most_common(1)[0][0], real[0] if real else ""]))
    os.makedirs(os.path.join(repo, "android/app/src/main/resources/obd"), exist_ok=True)
    os.makedirs(os.path.join(repo, "web/obd"), exist_ok=True)
    for name, text in (("android/app/src/main/resources/obd/makers.tsv", lines), ("android/app/src/main/resources/obd/names.tsv", book), ("web/obd/names.tsv", book)):
        with open(os.path.join(repo, name), "w", encoding="utf-8", newline="\n") as fh:
            fh.write("\n".join(text) + "\n")
    print(f"{len(models)} models, {len(ecus)} computers, {len(asks)} requests, {len(names)} sensors; left out {dict(left)}")


if __name__ == "__main__":
    main()
