#!/usr/bin/env python3
"""
build_alpha_phase2_tests.py — writes catalog/alpha_phase2_tests.json, the hand-checked cases for Alpha Metrics phase 2 (issue #16):
maintenance intelligence, component analytics and recurring repairs.

This is the INDEPENDENT REFERENCE: it is written from the rules in docs/PROPOSAL-16-ALPHA-METRICS.md (§4a-phase 2 rules), uses exact
fractions and integers, and shares no code with web/js/alpha/calc2.js or AlphaCalc2.kt.  Both of those must give exactly these answers.

Rules (all whole numbers; months are in tenths, so 6.5 months is 65):
  * Component: the record's type; a "custom" record is its own exact typed name (trimmed, case kept, never merged).
  * Records of one component are ordered by date, then mileage (none = 0), then id.
  * A gap is between two consecutive records.  Miles need both mileages; a gap that goes DOWN is a typo: kept in the list, flagged,
    and left out of every figure.  Months = days * 16 / 487 (30.4375 days a month), rounded to a tenth, half up.
  * Median of the gaps; with an even count, the middle two averaged, half up.
  * Reminder compare: only when the component has exactly one enabled reminder with an interval.  Miles and months are compared
    separately: more than 10% over the interval = "long", more than 10% under = "early", otherwise "on".
  * Lifetime: only for wear items (catalog wear_items), the same medians.
  * Frequency: records per year and per 10,000 miles over the whole filtered history (first to last record; lowest to highest mileage).
  * Recurring repair: Repair-kind records only; a component repaired again within the window - calendar months OR miles, inclusive,
    whichever comes first.  Miles need both mileages and must not go down.
"""
import json
from fractions import Fraction
from pathlib import Path

HERE = Path(__file__).resolve().parent
catalog = json.loads((HERE / "catalog.json").read_text(encoding="utf-8"))
LABEL = {t["key"]: t["label"] for t in catalog["types"]}
CATEGORY = {t["key"]: t["category"] for t in catalog["types"]}
WEAR = set(catalog["wear_items"])
KINDS = ["maintenance", "repair", "inspection", "expense"]

TODAY = "2025-06-30"


def half_up(x: Fraction) -> int:
    """Round half up for non-negative values; half away from zero for negatives."""
    s = -1 if x < 0 else 1
    x = abs(x)
    return s * int((x * 2 + 1) // 2)


def days_between(a: str, b: str) -> int:
    from datetime import date
    return (date.fromisoformat(b) - date.fromisoformat(a)).days


def months_tenths(a: str, b: str) -> int:
    return half_up(Fraction(days_between(a, b) * 160, 487))


def median(vals):
    v = sorted(vals)
    n = len(v)
    if not n:
        return None
    return v[n // 2] if n % 2 else half_up(Fraction(v[n // 2 - 1] + v[n // 2], 2))


def add_months(iso: str, m: int) -> str:
    import calendar
    y, mo, d = int(iso[:4]), int(iso[5:7]), int(iso[8:10])
    t = (y * 12 + mo - 1) + m
    y2, mo2 = divmod(t, 12)
    mo2 += 1
    d2 = min(d, calendar.monthrange(y2, mo2)[1])
    return f"{y2:04d}-{mo2:02d}-{d2:02d}"


def ckey(e):
    return "custom:" + (e.get("custom_type") or "").strip() if e["type_key"] == "custom" else e["type_key"]


def clabel(e):
    if e["type_key"] == "custom":
        return (e.get("custom_type") or "").strip() or "Custom / other"
    return LABEL.get(e["type_key"], e["type_key"])


def order(e):
    return (e["date"], e.get("mileage") or 0, e["id"])


def kind_of(e):
    return e["kind"] if e["kind"] in KINDS else "maintenance"


def range_start(rng: str):
    """First day a time range includes: the day AFTER (today minus N years), the same rule as the Metrics tab ("the last 12 months")."""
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
        out.append(e)
    return out


def components(lst, reminders):
    span_days = None
    if lst:
        span_days = days_between(min(e["date"] for e in lst), max(e["date"] for e in lst))
    miles = [e["mileage"] for e in lst if e.get("mileage") is not None]
    span_miles = (max(miles) - min(miles)) if len(miles) >= 2 else None
    groups = {}
    for e in lst:
        groups.setdefault(ckey(e), []).append(e)
    rows = []
    for key, recs in groups.items():
        recs = sorted(recs, key=order)
        gaps = []
        for a, b in zip(recs, recs[1:]):
            mi = (b["mileage"] - a["mileage"]) if a.get("mileage") is not None and b.get("mileage") is not None else None
            gaps.append({"from": a["id"], "to": b["id"], "miles": mi, "months": months_tenths(a["date"], b["date"]), "typo": mi is not None and mi < 0})
        valid = [g["miles"] for g in gaps if g["miles"] is not None and not g["typo"]]
        mths = [g["months"] for g in gaps]
        row = {
            "key": key, "label": clabel(recs[0]), "n": len(recs),
            "cents": sum(e.get("cost_cents") or 0 for e in recs),
            "withCost": sum(1 for e in recs if (e.get("cost_cents") or 0) > 0),
            "ids": [r["id"] for r in recs],
            "gaps": gaps,
            "miles": {"median": median(valid), "min": min(valid) if valid else None, "max": max(valid) if valid else None, "of": len(valid)},
            "months": {"median": median(mths), "min": min(mths) if mths else None, "max": max(mths) if mths else None, "of": len(mths)},
            "wear": key in WEAR,
            "perYear": half_up(Fraction(len(recs) * 36525 * 10, 100 * span_days)) if span_days else None,
            "per10k": half_up(Fraction(len(recs) * 10000 * 10, span_miles)) if span_miles else None,
        }
        row["lifetime"] = {"miles": row["miles"]["median"], "months": row["months"]["median"]} if row["wear"] else None
        # reminder
        rem = [r for r in reminders if r["type_key"] == key and r.get("enabled", True) and not r.get("deleted_at")
               and (r.get("interval_miles") or r.get("interval_months"))] if not key.startswith("custom:") else []
        if not rem:
            row["reminder"] = {"state": "none"}
        elif len(rem) > 1:
            row["reminder"] = {"state": "several"}
        else:
            im, imo = rem[0].get("interval_miles"), rem[0].get("interval_months")
            rr = {"state": "set", "intervalMiles": im, "intervalMonths": imo}

            def cmp(median_v, base):
                diff = median_v - base
                pct = half_up(Fraction(diff * 100, base))
                st = "long" if diff * 10 > base else "early" if diff * 10 < -base else "on"
                return {"status": st, "pct": pct}
            if im and row["miles"]["median"] is not None:
                rr["milesCompare"] = cmp(row["miles"]["median"], im)
                rr["milesLonger"] = {"longer": sum(1 for v in valid if v > im), "of": len(valid)}
            if imo and row["months"]["median"] is not None:
                rr["monthsCompare"] = cmp(row["months"]["median"], imo * 10)
                rr["monthsLonger"] = {"longer": sum(1 for v in mths if v > imo * 10), "of": len(mths)}
            row["reminder"] = rr
        rows.append(row)
    rows.sort(key=lambda r: (-r["n"], r["key"]))
    return {"spanDays": span_days, "spanMiles": span_miles, "rows": rows}


def recurring(lst, window):
    groups = {}
    for e in lst:
        if kind_of(e) == "repair":
            groups.setdefault(ckey(e), []).append(e)
    out = []
    for key, recs in groups.items():
        recs = sorted(recs, key=order)
        pairs = []
        for a, b in zip(recs, recs[1:]):
            by_months = b["date"] <= add_months(a["date"], window["months"])
            mi = (b["mileage"] - a["mileage"]) if a.get("mileage") is not None and b.get("mileage") is not None else None
            by_miles = mi is not None and 0 <= mi <= window["miles"]
            if by_months or by_miles:
                pairs.append({"from": a["id"], "to": b["id"], "days": days_between(a["date"], b["date"]),
                              "months": months_tenths(a["date"], b["date"]), "miles": mi, "byMonths": by_months, "byMiles": by_miles})
        if pairs:
            ids = []
            for p in pairs:
                for i in (p["from"], p["to"]):
                    if i not in ids:
                        ids.append(i)
            out.append({"key": key, "label": clabel(recs[0]), "pairs": pairs, "ids": ids})
    out.sort(key=lambda r: (-len(r["pairs"]), r["key"]))
    return out


def timeline(lst, f):
    """One lane per system that has records (most records first, then name); dots oldest first.  The axis runs from the start of the
    range (or the first record) to today (or the last record, if later)."""
    if not lst:
        return {"start": None, "end": None, "lanes": []}
    from_ = range_start(f["range"])
    dates = [x["date"] for x in lst]
    start = from_ or min(dates)
    end = max(TODAY, max(dates))
    lanes = {}
    for x in lst:
        lanes.setdefault(CATEGORY.get(x["type_key"], "Other"), []).append(x)
    out = []
    for system, recs in lanes.items():
        recs = sorted(recs, key=lambda r: (r["date"], r["id"]))
        out.append({"system": system, "count": len(recs), "points": [
            {"id": r["id"], "date": r["date"], "kind": kind_of(r), "mileage": r.get("mileage"), "cents": r.get("cost_cents") or 0} for r in recs]})
    out.sort(key=lambda l: (-l["count"], l["system"]))
    return {"start": start, "end": end, "lanes": out}


def e(i, date, t, kind, mileage, cost, **kw):
    d = {"id": i, "date": date, "type_key": t, "kind": kind, "mileage": mileage, "cost_cents": cost, "performed_by": kw.pop("by", "diy"), "shop_name": ""}
    d.update(kw)
    return d


ENTRIES = [
    # Oil changes: five, a steady rhythm; one more is deleted and must never count.
    e("o1", "2023-01-10", "oil_change", "maintenance", 30000, 6000),
    e("o2", "2023-07-05", "oil_change", "maintenance", 35200, 6500),
    e("o3", "2024-01-20", "oil_change", "maintenance", 41100, 7000),
    e("o4", "2024-08-02", "oil_change", "maintenance", 47300, None),
    e("o5", "2025-02-15", "oil_change", "maintenance", 52600, 8000),
    e("o6", "2024-03-01", "oil_change", "maintenance", 42000, 9999, deleted_at="2024-03-02T00:00:00Z"),
    # One tire rotation only.
    e("t1", "2024-05-01", "tire_rotation", "maintenance", 44000, 2500),
    # Wear items: tires (two), battery (three), wipers (one, no cost).
    e("tr1", "2021-05-03", "tire_replacement", "maintenance", 22000, 60000),
    e("tr2", "2024-09-12", "tire_replacement", "maintenance", 58500, 58000),
    e("b1", "2019-03-01", "battery", "maintenance", 8000, 12000),
    e("b2", "2022-04-20", "battery", "maintenance", 47000, 14000),
    e("b3", "2025-06-02", "battery", "maintenance", 79500, 15200),
    e("w1", "2025-04-10", "wipers", "maintenance", None, None),
    # Brake pads repaired twice, six months apart.
    e("p1", "2024-03-01", "brake_pads", "repair", 42000, 15000, by="shop"),
    e("p2", "2024-09-20", "brake_pads", "repair", 47000, 15000, by="shop"),
    # A mileage typo (goes down) and a missing mileage.
    e("a1", "2023-03-01", "air_filter", "maintenance", 31000, 2000),
    e("a2", "2023-09-01", "air_filter", "maintenance", 30500, 2100),
    e("a3", "2024-03-01", "air_filter", "maintenance", 41000, 2200),
    e("c1", "2022-05-01", "cabin_filter", "maintenance", None, 1800),
    e("c2", "2023-05-01", "cabin_filter", "maintenance", 35000, 1900),
    # Boundaries: alternator is repaired again after EXACTLY 12 months and 12,000 mi; the starter just misses both.
    e("al1", "2023-02-15", "alternator", "repair", 33000, 40000, by="shop"),
    e("al2", "2024-02-15", "alternator", "repair", 45000, 42000, by="shop"),
    e("s1", "2022-01-01", "starter", "repair", 20000, 30000, by="shop"),
    e("s2", "2023-01-02", "starter", "repair", 32001, 32000, by="shop"),
    # Custom names are exact: "Dent repair" twice (recurring), "dent repair" once (never merged).
    e("d1", "2023-06-01", "custom", "repair", 36000, 20000, custom_type="Dent repair"),
    e("d2", "2023-12-01", "custom", "repair", 38000, 21000, custom_type=" Dent repair "),
    e("d3", "2024-01-01", "custom", "repair", 39000, 15000, custom_type="dent repair"),
    # Belts with TWO enabled reminders (no comparison), spark plugs with a disabled reminder only.
    e("sb1", "2022-02-01", "serpentine_belt", "maintenance", 25000, 9000),
    e("sb2", "2024-02-01", "serpentine_belt", "maintenance", 41000, 9500),
    e("sp1", "2022-03-01", "spark_plugs", "maintenance", 26000, 8000),
    e("sp2", "2024-03-15", "spark_plugs", "maintenance", 43000, 8200),
    # Range boundary: "the last 12 months" from 2025-06-30 starts on 2024-07-01, so the day before is out and the day itself is in.
    e("bd1", "2024-06-30", "lights_bulbs", "maintenance", None, 500),
    e("bd2", "2024-07-01", "lights_bulbs", "maintenance", None, 500),
    # Not work on the vehicle: insurance (expense) counts only when asked for.
    e("i1", "2024-01-05", "insurance", "expense", None, 120000),
    e("i2", "2025-01-05", "insurance", "expense", None, 130000),
    # Same-day pair, an inspection, and a record whose kind this app doesn't know (shown as maintenance).
    e("n1", "2025-05-01", "inspection", "inspection", 77000, 3000),
    e("u1", "2025-05-20", "coolant", "from-the-future", 78500, 12000),
]

REMINDERS = [
    {"id": "r1", "type_key": "oil_change", "interval_miles": 5000, "interval_months": 6, "enabled": True},
    {"id": "r2", "type_key": "air_filter", "interval_miles": 15000, "interval_months": None, "enabled": True},
    {"id": "r3", "type_key": "serpentine_belt", "interval_miles": 60000, "interval_months": 48, "enabled": True},
    {"id": "r4", "type_key": "serpentine_belt", "interval_miles": 50000, "interval_months": None, "enabled": True},
    {"id": "r5", "type_key": "spark_plugs", "interval_miles": 30000, "interval_months": 36, "enabled": False},
    {"id": "r6", "type_key": "battery", "interval_miles": 36000, "interval_months": 36, "enabled": True, "deleted_at": "2025-01-01T00:00:00Z"},
    {"id": "r7", "type_key": "cabin_filter", "interval_miles": None, "interval_months": 12, "enabled": True},
    {"id": "r8", "type_key": "tire_replacement", "interval_miles": 40000, "interval_months": 48, "enabled": True},
]

DEFAULT_KINDS = {"maintenance": True, "repair": True, "inspection": True, "expense": False}
CASES = [
    ("default filters, all time, window 12 months / 12,000 mi", {"range": "all", "kinds": DEFAULT_KINDS}, {"months": 12, "miles": 12000}),
    ("a tighter window: 6 months / 5,000 mi", {"range": "all", "kinds": DEFAULT_KINDS}, {"months": 6, "miles": 5000}),
    ("last 12 months only", {"range": "1y", "kinds": DEFAULT_KINDS}, {"months": 12, "miles": 12000}),
    ("ownership expenses turned on", {"range": "all", "kinds": {**DEFAULT_KINDS, "expense": True}}, {"months": 12, "miles": 12000}),
    ("repairs only", {"range": "all", "kinds": {"maintenance": False, "repair": True, "inspection": False, "expense": False}}, {"months": 12, "miles": 12000}),
    ("last 2 years only", {"range": "2y", "kinds": DEFAULT_KINDS}, {"months": 12, "miles": 12000}),
    ("nothing matches", {"range": "all", "kinds": {"maintenance": False, "repair": False, "inspection": False, "expense": False}}, {"months": 12, "miles": 12000}),
]


def main():
    cases = []
    for name, f, window in CASES:
        lst = filter_records(ENTRIES, f)
        comp = components(lst, REMINDERS)
        cases.append({
            "name": name, "filter": f, "window": window,
            "expect": {"ids": sorted(x["id"] for x in lst), "components": comp, "recurring": recurring(lst, window), "timeline": timeline(lst, f)},
        })
    doc = {
        "_comment": "Generated by catalog/build_alpha_phase2_tests.py (an independent reference). Months are tenths (65 = 6.5). Do not edit by hand.",
        "today": TODAY, "entries": ENTRIES, "reminders": REMINDERS, "cases": cases,
    }
    out = HERE / "alpha_phase2_tests.json"
    out.write_text(json.dumps(doc, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {out} ({len(cases)} cases, {len(ENTRIES)} entries)")


if __name__ == "__main__":
    main()
