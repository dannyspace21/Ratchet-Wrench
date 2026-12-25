"""
make_vehicle_models.py — builds catalog/vehicle_models.json, the list of models (with their years) that is built into the phone and the
server, so "Add vehicle" has models to pick with no internet (D193).

The data is NHTSA's vPIC database (US government, public domain), asked make by make and year by year for the makes in
catalog/build_catalog.py.  Run it in GitHub (.github/workflows/vehicle-list.yml), which can reach NHTSA:

    python tools/make_vehicle_models.py fetch             asks NHTSA (about 20 minutes) and prints the file, packed, to the log
    python tools/make_vehicle_models.py unpack LOG        writes catalog/vehicle_models.json from that log, and the Android copy

The file: {"asof": "YYYY-MM-DD", "nhtsa": {make: NHTSA's name}, "car": {make: {model: years}}, "motorcycle": {...}}, years like
"1996-2004,2010".
A run stops, and writes nothing, when NHTSA doesn't answer a request after several tries: a hole would look like a missing model.
"""

from __future__ import annotations

import base64
from concurrent.futures import ThreadPoolExecutor
from datetime import UTC, datetime
import json
import lzma
from pathlib import Path
import re
import sys
import threading
import time
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "catalog"))
BASE = "https://vpic.nhtsa.dot.gov/api/vehicles/GetModelsForMakeYear/make/"
FIRST_YEAR = 1981   # the first year of today's 17-character VINs; NHTSA has nothing before
TYPES = {"car": ("car", "mpv", "truck"), "motorcycle": ("motorcycle",)}
MARK = "VEHICLE-LIST "
# NHTSA's name for a make, when it isn't the one the app shows.  Goes in the file, so the apps ask for it by that name too.
NHTSA_NAMES = {"Indian": "Indian Motorcycle", "MV Agusta": "MV Agusta Motor", "Zero": "Zero Motorcycles"}
# Makes NHTSA files under another one: {make: (that make, what its models start with)}
FILED_UNDER = {"Scion": ("Toyota", "Scion ")}

_lock = threading.Lock()
_next = 0.0


def plain(name: str) -> str:
    """'GAS GAS' and 'GasGas' are the same make."""
    return re.sub(r"[^a-z0-9]", "", name.lower())


def ask(path: str) -> list[dict]:
    """One request, at most five a second in all; tries again when NHTSA is busy."""
    global _next
    for attempt in range(7):
        with _lock:
            wait = max(0.0, _next - time.monotonic())
            _next = max(_next, time.monotonic()) + 0.2
        time.sleep(wait)
        try:
            req = urllib.request.Request(BASE + path + "?format=json", headers={"User-Agent": "RatchetWrench/1.0", "Accept": "application/json"})
            with urllib.request.urlopen(req, timeout=60) as r:  # noqa: S310 - fixed https address
                return json.loads(r.read().decode("utf-8"))["Results"] or []
        except (OSError, ValueError, KeyError) as e:
            print(f"  {path}: {e}; trying again", flush=True)
            time.sleep(5 * 2 ** attempt)
    raise SystemExit(f"NHTSA did not answer {path}")


def spans(years: list[int]) -> str:
    """[1996, 1997, 2003] -> '1996-1997,2003'"""
    out: list[list[int]] = []
    for y in sorted(years):
        if out and y == out[-1][1] + 1:
            out[-1][1] = y
        else:
            out.append([y, y])
    return ",".join(str(a) if a == b else f"{a}-{b}" for a, b in out)


def one_make(kind: str, make: str, last_year: int) -> dict[str, str]:
    name = NHTSA_NAMES.get(make, make)
    q = urllib.parse.quote(name)
    mine = lambda rows: [r for r in rows if plain(str(r.get("Make_Name"))) == plain(name)]  # noqa: E731
    others: set[str] = set()
    ids: dict[int, str] = {}
    for t in TYPES[kind]:
        rows = ask(f"{q}/vehicletype/{t}")
        others |= {str(r.get("Make_Name")) for r in rows} - {str(r.get("Make_Name")) for r in mine(rows)}
        ids |= {r["Model_ID"]: str(r["Model_Name"]).strip() for r in mine(rows)}
    years: dict[str, set[int]] = {}
    for y in range(FIRST_YEAR, last_year + 1):
        for r in mine(ask(f"{q}/modelyear/{y}")):
            if r["Model_ID"] in ids:
                years.setdefault(ids[r["Model_ID"]], set()).add(y)
    never = sorted(set(ids.values()) - set(years))
    print(f"{kind} {make}: {len(ids)} models, {len(never)} without a year {never[:6]}; also answered for {sorted(others)[:6]}", flush=True)
    return {m: spans(sorted(years.get(m, ()))) for m in sorted(set(ids.values()), key=str.lower) if m}


def fetch() -> None:
    from build_catalog import MAKE_NAMES

    now = datetime.now(UTC)
    jobs = [(kind, make) for kind, makes in MAKE_NAMES.items() for make in makes if make not in FILED_UNDER]
    with ThreadPoolExecutor(8) as pool:
        got = list(pool.map(lambda j: one_make(*j, now.year + 1), jobs))
    out: dict = {"asof": now.date().isoformat(), "nhtsa": NHTSA_NAMES, "car": {}, "motorcycle": {}}
    for (kind, make), models in zip(jobs, got, strict=True):
        out[kind][make] = models
    for make, (under, start) in FILED_UNDER.items():
        out["car"][make] = {m.removeprefix(start): years for m, years in out["car"][under].items() if m.startswith(start)}
    text = base64.b64encode(lzma.compress(json.dumps(out, ensure_ascii=False).encode("utf-8"))).decode("ascii")
    for i in range(0, len(text), 1000):
        print(MARK + text[i:i + 1000])
    print("VEHICLE-LIST-END")


def unpack(log: str) -> None:
    lines = [line.split(MARK, 1)[1].strip() for line in Path(log).read_text(encoding="utf-8").splitlines() if MARK in line]
    data = json.loads(lzma.decompress(base64.b64decode("".join(lines))))
    text = json.dumps(data, ensure_ascii=False, separators=(",", ":")) + "\n"
    for out in (ROOT / "catalog" / "vehicle_models.json", ROOT / "android" / "app" / "src" / "main" / "assets" / "vehicle_models.json"):
        out.write_text(text, encoding="utf-8")
    print({k: (len(data[k]), sum(map(len, data[k].values()))) for k in ("car", "motorcycle")}, len(text), "bytes, as of", data["asof"])


if __name__ == "__main__":
    if sys.argv[1:] == ["fetch"]:
        fetch()
    elif len(sys.argv) == 3 and sys.argv[1] == "unpack":
        unpack(sys.argv[2])
    else:
        raise SystemExit(__doc__)
