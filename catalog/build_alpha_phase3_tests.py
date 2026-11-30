#!/usr/bin/env python3
"""
build_alpha_phase3_tests.py — writes catalog/alpha_phase3_tests.json, the hand-checked cases for Alpha Metrics phase 3a (issue #16):
Parts intelligence, in four levels of certainty.

This is the INDEPENDENT REFERENCE, written from the rules in docs/PROPOSAL-16-ALPHA-METRICS.md (phase 3); it shares no code with
web/js/alpha/calc3.js or AlphaCalc3.kt, which must give exactly these answers.

Phase 3b adds a SUMMARY of the confirmed installed parts (level 1 only): OEM vs aftermarket vs not sure, and brands.
  * Spend = unit cost x quantity, only for parts that have a unit cost; a part with no unit cost is counted ("uncosted"), never as $0.
  * Brands are merged by spelling: the key is the brand with everything that is not a letter or digit removed, lower case ("Wix", "WIX" and
    "W.I.X." are one brand).  The name shown prefers a spelling with mixed capitals ("Toyota", "AcDelco"), then ALL CAPS ("BMW"), then
    lower case; within the same style, the spelling used most often, then the one on the newest record (then the larger part id).
    The other spellings are listed.  A part with no brand is counted apart ("brand not entered").  Brands order: spend, then parts, then key.

Rules:
  * Component = the same as phase 2: a record's type, or its exact custom name ("custom:" + trimmed name, case kept, never merged).
    A saved part belongs to its own type (a "custom" saved part is its own exact name); a spec belongs to the type the catalog links it to.
  * Level 1, confirmed installed: every undeleted part (entry_parts) on a record that is in view, newest record first.
  * Level 2, mentioned: a record's free-text "Parts used", verbatim (trimmed), for records in view, only when not blank.  Never parsed.
  * Level 3, compatible or reference: saved part numbers (parts) and part-number specs (vehicle_specs linked by the catalog's spec_parts),
    each with its source.  NEVER reported as installed.  Not tied to the records in view (they are not history), but the system filter applies.
    A saved part whose number equals a spec's number in the same component is dropped (the app saves a part for every part-number spec);
    the spec stays, because it carries the source.
    A reference is flagged "matches installed" only when its number equals an installed part's number after removing everything that is not
    a letter or digit and ignoring case (at least 4 characters).
  * Level 4, unknown: the component has records in view and no level 1, 2 or 3 information.
  * A component's level is the highest it has.  Order: level, then records in view (most first), then key.
"""
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
catalog = json.loads((HERE / "catalog.json").read_text(encoding="utf-8"))
LABEL = {t["key"]: t["label"] for t in catalog["types"]}
CATEGORY = {t["key"]: t["category"] for t in catalog["types"]}
SPEC_LABEL = {s["key"]: s["label"] for s in catalog["specs"]}
SPEC_TYPE = {sp["spec"]: sp["type_key"] for sp in catalog["spec_parts"]}
KINDS = ["maintenance", "repair", "inspection", "expense"]
TODAY = "2025-06-30"


def norm(s):
    return "".join(ch for ch in (s or "").upper() if ch.isascii() and ch.isalnum())


def kind_of(e):
    return e["kind"] if e["kind"] in KINDS else "maintenance"


def ckey(e):
    return "custom:" + (e.get("custom_type") or "").strip() if e["type_key"] == "custom" else e["type_key"]


def clabel_entry(e):
    if e["type_key"] == "custom":
        return (e.get("custom_type") or "").strip() or "Custom / other"
    return LABEL.get(e["type_key"], e["type_key"])


def add_months(iso, m):
    import calendar
    y, mo, d = int(iso[:4]), int(iso[5:7]), int(iso[8:10])
    t = (y * 12 + mo - 1) + m
    y2, mo2 = divmod(t, 12)
    mo2 += 1
    return f"{y2:04d}-{mo2:02d}-{min(d, calendar.monthrange(y2, mo2)[1]):02d}"


def range_start(rng):
    years = {"1y": 1, "2y": 2, "5y": 5}.get(rng)
    if not years:
        return None
    from datetime import date, timedelta
    return (date.fromisoformat(add_months(TODAY, -12 * years)) + timedelta(days=1)).isoformat()


def filter_records(entries, f):
    from_ = range_start(f["range"])
    out = []
    for e in entries:
        if e.get("deleted_at"):
            continue
        if from_ and e["date"] < from_:
            continue
        if not f["kinds"].get(kind_of(e)):
            continue
        if f.get("system") and CATEGORY.get(e["type_key"], "Other") != f["system"]:
            continue
        out.append(e)
    return out


def system_of_key(key):
    return "Other" if key.startswith("custom:") else CATEGORY.get(key, "Other")


def parts_view(lst, entry_parts, saved, specs, system):
    comps = {}

    def comp(key, label):
        c = comps.get(key)
        if c is None:
            c = comps[key] = {"key": key, "label": label, "system": system_of_key(key), "n": 0, "installed": [], "mentioned": [], "reference": []}
        return c

    in_view = {e["id"]: e for e in lst}
    for e in lst:
        c = comp(ckey(e), clabel_entry(e))
        c["n"] += 1
        text = (e.get("parts_used") or "").strip()
        if text:
            c["mentioned"].append({"entryId": e["id"], "date": e["date"], "text": text})
    with_parts = set()
    for p in entry_parts:
        if p.get("deleted_at") or p["entry_id"] not in in_view:
            continue
        e = in_view[p["entry_id"]]
        with_parts.add(e["id"])
        comp(ckey(e), clabel_entry(e))["installed"].append({
            "id": p["id"], "entryId": e["id"], "date": e["date"], "mileage": e.get("mileage"), "name": p.get("name") or "",
            "brand": p.get("brand") or "", "partNumber": p.get("part_number") or "", "origin": p.get("origin") or "unknown",
            "quantity": p.get("quantity") or 1, "unitCents": p.get("unit_cost_cents")})
    for p in saved:
        if p.get("deleted_at"):
            continue
        if p["type_key"] == "custom":
            nm = (p.get("name") or "").strip()
            c = comp("custom:" + nm, nm or "Custom / other")
        else:
            c = comp(p["type_key"], LABEL.get(p["type_key"], p["type_key"]))
        c["reference"].append({"kind": "saved", "id": p["id"], "label": (p.get("name") or "").strip() or LABEL.get(p["type_key"], p["type_key"]),
                               "value": p.get("part_number") or "", "brand": p.get("brand") or "", "source": "saved", "matchesInstalled": None})
    for s in specs:
        if s.get("deleted_at") or s["key"] not in SPEC_TYPE or not (s.get("value") or "").strip():
            continue
        tk = SPEC_TYPE[s["key"]]
        c = comp(tk, LABEL.get(tk, tk))
        c["reference"].append({"kind": "spec", "id": s["id"], "label": SPEC_LABEL.get(s["key"], s["key"]), "value": s["value"].strip(),
                               "brand": "", "source": s["source"], "matchesInstalled": None})
    rows = []
    for c in comps.values():
        if system and c["system"] != system:
            continue
        # The app saves a part for every part-number spec, so a saved part with the same number as a spec in the same component is the same
        # fact shown twice: keep the spec (it carries the source).
        spec_numbers = {norm(r["value"]) for r in c["reference"] if r["kind"] == "spec" and len(norm(r["value"])) >= 4}
        c["reference"] = [r for r in c["reference"] if not (r["kind"] == "saved" and len(norm(r["value"])) >= 4 and norm(r["value"]) in spec_numbers)]
        c["installed"].sort(key=lambda x: (x["date"], x["id"]), reverse=True)
        c["mentioned"].sort(key=lambda x: (x["date"], x["entryId"]), reverse=True)
        c["reference"].sort(key=lambda x: (0 if x["kind"] == "saved" else 1, x["label"], x["id"]))
        for r in c["reference"]:
            n = norm(r["value"])
            if len(n) >= 4:
                for ip in c["installed"]:
                    if norm(ip["partNumber"]) == n:
                        r["matchesInstalled"] = ip["id"]
                        break
        if c["installed"]:
            c["level"] = 1
        elif c["mentioned"]:
            c["level"] = 2
        elif c["reference"]:
            c["level"] = 3
        elif c["n"]:
            c["level"] = 4
        else:
            continue
        rows.append(c)
    rows.sort(key=lambda c: (c["level"], -c["n"], c["key"]))
    return {"coverage": {"records": len(lst), "withParts": len(with_parts)}, "rows": rows}


def parts_doc(lst, entry_parts, saved, specs, system):
    v = parts_view(lst, entry_parts, saved, specs, system)
    v["summary"] = summary(v["rows"])
    return v


def summary(rows):
    parts = [p for r in rows for p in r["installed"]]

    def bucket(ps):
        return {"parts": len(ps), "units": sum(p["quantity"] for p in ps),
                "cents": sum(p["unitCents"] * p["quantity"] for p in ps if p["unitCents"] is not None),
                "uncosted": sum(1 for p in ps if p["unitCents"] is None)}

    def origins(ps):
        return {o: sum(1 for p in ps if (p["origin"] if p["origin"] in ("oem", "aftermarket") else "unknown") == o) for o in ("oem", "aftermarket", "unknown")}

    def okey(p):
        return p["origin"] if p["origin"] in ("oem", "aftermarket") else "unknown"
    by_origin = {o: bucket([p for p in parts if okey(p) == o]) for o in ("oem", "aftermarket", "unknown")}
    groups, blank = {}, []
    for p in parts:
        k = "".join(ch for ch in p["brand"].lower() if ch.isascii() and ch.isalnum())
        if not k:
            blank.append(p)
        else:
            groups.setdefault(k, []).append(p)
    brands = []
    for k, ps in groups.items():
        spell = {}
        for p in ps:
            sp = p["brand"].strip()
            e_ = spell.setdefault(sp, {"count": 0, "newest": ("", "")})
            e_["count"] += 1
            e_["newest"] = max(e_["newest"], (p["date"], p["id"]))
        def style(sp):
            has_u, has_l = any(ch.isupper() for ch in sp), any(ch.islower() for ch in sp)
            return 2 if has_u and has_l else 1 if has_u else 0     # mixed capitals, then ALL CAPS, then anything else
        best = max(spell.items(), key=lambda kv: (style(kv[0]), kv[1]["count"], kv[1]["newest"]))[0]
        b = bucket(ps)
        b.update({"key": k, "name": best, "variants": sorted(x for x in spell if x != best), "origins": origins(ps)})
        brands.append(b)
    brands.sort(key=lambda b: (-b["cents"], -b["parts"], b["key"]))
    nb = None
    if blank:
        nb = bucket(blank)
        nb["origins"] = origins(blank)
    return {"total": bucket(parts), "origin": by_origin, "brands": brands, "noBrand": nb}


def e(i, date, t, kind, mileage, cost, **kw):
    d = {"id": i, "date": date, "type_key": t, "kind": kind, "mileage": mileage, "cost_cents": cost, "performed_by": "diy", "shop_name": ""}
    d.update(kw)
    return d


ENTRIES = [
    e("e1", "2023-03-01", "air_filter", "maintenance", 31000, 2000, parts_used="Air filter, Fram CA10467"),
    e("e2", "2024-01-20", "air_filter", "maintenance", 41100, 5000),
    e("e3", "2025-02-15", "air_filter", "maintenance", 52600, 3000, parts_used="Wix 49000"),
    e("e4", "2024-05-01", "cabin_filter", "maintenance", 44000, 1800),
    e("e5", "2025-04-01", "cabin_filter", "maintenance", 50000, 1900),
    e("e6", "2024-03-01", "brake_pads", "repair", 42000, 30000),
    e("e7", "2024-04-01", "alternator", "repair", 43000, 40000, deleted_at="2024-04-02T00:00:00Z"),
    e("e8", "2024-06-01", "custom", "repair", None, None, custom_type="Dent repair"),
    e("e9", "2024-09-12", "tire_replacement", "maintenance", 58500, 62000),
    e("e10", "2025-05-01", "oil_change", "maintenance", 77000, 6000, parts_used="   "),
    e("e11", "2022-06-01", "battery", "maintenance", 25000, 14000),
    e("e12", "2025-05-20", "insurance", "expense", None, 130000, parts_used="Policy renewal"),
    e("e13", "2024-07-10", "spark_plugs", "maintenance", 45000, 5000),
    e("e14", "2024-08-01", "wipers", "maintenance", None, None),
]
ENTRY_PARTS = [
    {"id": "ep1", "entry_id": "e2", "name": "Engine air filter", "brand": "Toyota", "part_number": "17801-31120", "origin": "oem", "quantity": 1, "unit_cost_cents": 2700},
    {"id": "ep2", "entry_id": "e3", "name": "Air filter", "brand": "Wix", "part_number": "49000", "origin": "aftermarket", "quantity": 1, "unit_cost_cents": 1850},
    {"id": "ep3", "entry_id": "e6", "name": "Front pads", "brand": "", "part_number": "", "origin": "unknown", "quantity": 2, "unit_cost_cents": None},
    {"id": "ep4", "entry_id": "e6", "name": "Old pads (deleted)", "brand": "X", "part_number": "ZZZ-9999", "origin": "oem", "quantity": 1, "unit_cost_cents": 100, "deleted_at": "2024-03-02T00:00:00Z"},
    {"id": "ep5", "entry_id": "e7", "name": "Alternator on a deleted record", "brand": "", "part_number": "ALT-1234", "origin": "oem", "quantity": 1, "unit_cost_cents": None},
    {"id": "ep6", "entry_id": "e9", "name": "Tires", "brand": "Michelin", "part_number": "MX4-205", "origin": "aftermarket", "quantity": 4, "unit_cost_cents": 15000},
    {"id": "ep7", "entry_id": "e11", "name": "Battery", "brand": "Interstate", "part_number": "H6-AGM", "origin": "oem", "quantity": 1, "unit_cost_cents": 14000},
    {"id": "ep8", "entry_id": "e12", "name": "A part on an expense record", "brand": "", "part_number": "", "origin": "unknown", "quantity": 1, "unit_cost_cents": None},
    {"id": "ep9", "entry_id": "e13", "name": "Spark plug", "brand": "WIX", "part_number": "SP-100", "origin": "aftermarket", "quantity": 1, "unit_cost_cents": 900},
    {"id": "ep10", "entry_id": "e13", "name": "Spark plug", "brand": "toyota ", "part_number": "SP-200", "origin": "oem", "quantity": 4, "unit_cost_cents": 1200},
    {"id": "ep11", "entry_id": "e14", "name": "Wipers", "brand": "W.I.X.", "part_number": "", "origin": "aftermarket", "quantity": 2, "unit_cost_cents": None},
    {"id": "ep12", "entry_id": "e14", "name": "Rear wiper", "brand": "Bosch", "part_number": "", "origin": "bogus", "quantity": 1, "unit_cost_cents": 700},
    {"id": "ep13", "entry_id": "e13", "name": "Spark plug gasket", "brand": "TOYOTA", "part_number": "", "origin": "oem", "quantity": 1, "unit_cost_cents": 500},
    # a brand written three ways: the mixed-capitals spelling is the name even though it is used least often
    {"id": "ep14", "entry_id": "e13", "name": "Plug wire", "brand": "ACDelco", "part_number": "", "origin": "aftermarket", "quantity": 1, "unit_cost_cents": 800},
    {"id": "ep15", "entry_id": "e13", "name": "Plug wire 2", "brand": "ACDELCO", "part_number": "", "origin": "aftermarket", "quantity": 1, "unit_cost_cents": 300},
    {"id": "ep16", "entry_id": "e14", "name": "Plug wire 3", "brand": "acdelco", "part_number": "", "origin": "aftermarket", "quantity": 1, "unit_cost_cents": 400},
    # no mixed spelling: ALL CAPS beats lower case, even on an older record
    {"id": "ep17", "entry_id": "e13", "name": "Sensor", "brand": "BMW", "part_number": "", "origin": "oem", "quantity": 1, "unit_cost_cents": 2000},
    {"id": "ep18", "entry_id": "e14", "name": "Sensor 2", "brand": "bmw", "part_number": "", "origin": "oem", "quantity": 1, "unit_cost_cents": 2500},
]
SAVED = [
    {"id": "p1", "type_key": "air_filter", "name": "Engine air filter", "part_number": "17801-31120", "brand": "Toyota"},
    {"id": "p2", "type_key": "custom", "name": "Widget", "part_number": "W-1", "brand": ""},
    {"id": "p3", "type_key": "oil_filter", "name": "Oil filter", "part_number": "04152-YZZA1", "brand": ""},
    {"id": "p4", "type_key": "oil_filter", "name": "Deleted saved part", "part_number": "DEL-0001", "brand": "", "deleted_at": "2025-01-01T00:00:00Z"},
    {"id": "p5", "type_key": "battery", "name": "H6 AGM", "part_number": "h6 agm", "brand": "Interstate"},
    {"id": "p6", "type_key": "oil_change", "name": "", "part_number": "", "brand": ""},
]
SPECS = [
    {"id": "s1", "key": "air_filter_part", "value": "17801-31120", "source": "manual"},
    {"id": "s2", "key": "oil_filter_part", "value": "04152-YZZA1", "source": "vin"},
    {"id": "s3", "key": "oil_type", "value": "0W-20 full synthetic", "source": "user"},
    {"id": "s4", "key": "tire_size_front", "value": "205/55R16", "source": "sticker"},
    {"id": "s5", "key": "tire_size_rear", "value": "   ", "source": "user"},
    {"id": "s6", "key": "paint_color", "value": "Soul Red", "source": "user"},
    {"id": "s7", "key": "battery_group", "value": "H6", "source": "deleted-spec", "deleted_at": "2025-01-01T00:00:00Z"},
]

DEFAULT_KINDS = {"maintenance": True, "repair": True, "inspection": True, "expense": False}
CASES = [
    ("default filters, all time", {"range": "all", "kinds": DEFAULT_KINDS, "system": ""}),
    ("only the Brakes system", {"range": "all", "kinds": DEFAULT_KINDS, "system": "Brakes"}),
    ("last 12 months only", {"range": "1y", "kinds": DEFAULT_KINDS, "system": ""}),
    ("repairs only", {"range": "all", "kinds": {"maintenance": False, "repair": True, "inspection": False, "expense": False}, "system": ""}),
    ("ownership expenses turned on", {"range": "all", "kinds": {**DEFAULT_KINDS, "expense": True}, "system": ""}),
    ("nothing matches (saved parts and specs still show)", {"range": "all", "kinds": {"maintenance": False, "repair": False, "inspection": False, "expense": False}, "system": ""}),
]


def main():
    cases = []
    for name, f in CASES:
        lst = filter_records(ENTRIES, f)
        cases.append({"name": name, "filter": f, "expect": {"ids": sorted(x["id"] for x in lst), "parts": parts_doc(lst, ENTRY_PARTS, SAVED, SPECS, f["system"])}})
    doc = {
        "_comment": "Generated by catalog/build_alpha_phase3_tests.py (an independent reference). Do not edit by hand.",
        "today": TODAY, "entries": ENTRIES, "entry_parts": ENTRY_PARTS, "saved_parts": SAVED, "specs": SPECS, "cases": cases,
    }
    out = HERE / "alpha_phase3_tests.json"
    out.write_text(json.dumps(doc, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {out} ({len(cases)} cases)")


if __name__ == "__main__":
    main()
