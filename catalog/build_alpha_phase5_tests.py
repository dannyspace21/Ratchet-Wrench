#!/usr/bin/env python3
"""
build_alpha_phase5_tests.py — INDEPENDENT reference for the Ownership Cost Analysis (issue #17), and the generator of
catalog/alpha_phase5_tests.json that the web app (web/js/alpha/calc5.js) and the phone (AlphaCalc5.kt) must match exactly.

Rules (all money in cents, all dates ISO yyyy-mm-dd; "not entered" is None, never zero):
  * Records counted: if the purchase date is known, only records dated ON or AFTER it (earlier ones belong to a previous owner,
    e.g. from a Carfax import) and `before_purchase` says how many were left out; with no purchase date, every record.
  * maintenance = kinds maintenance + repair + inspection; expenses = kind expense.  A record with no cost enters the count
    (`n_total`) but not the sum (`n_costed`) — never as zero.
  * recorded_spend = maintenance + expenses (always computable).
  * total = purchase price + recorded_spend; None when the price is not entered (a price of 0, e.g. a gift, is entered).
  * ratio_bp = maintenance / price in basis points (1/100 of a percent), half-up; None when there is no price or it is 0.
  * days_owned = today - purchase date (needs a date not in the future).
  * annual = total per 365.25 days, half-up cents; needs the total and at least 30 days of ownership.
  * miles_since = current mileage - purchase mileage (needs both and a positive difference).
  * per_1000 = maintenance cents per 1,000 miles (or km), half-up; needs miles_since.
  * trend: spending per OWNERSHIP year (year 1 starts on the purchase date, year 2 on its first anniversary, ...) when the date is
    known, otherwise per calendar year; from the first to the last year that has a counted record, quiet years shown as 0.
"""
import json
from datetime import date
from pathlib import Path

MAINT = {"maintenance", "repair", "inspection"}


def half_up(num: int, den: int) -> int:
    return (2 * num + den) // (2 * den)


def d(s):
    return date.fromisoformat(s)


def ownership(vehicle: dict, entries: list, today: str) -> dict:
    price = vehicle.get("purchase_price_cents")
    pdate = vehicle.get("purchase_date")
    pmiles = vehicle.get("purchase_mileage")
    cur = vehicle.get("current_mileage")
    counted, before = [], 0
    for e in entries:
        if pdate and e["date"] < pdate:
            before += 1
        else:
            counted.append(e)

    def block(kinds):
        rows = [e for e in counted if e["kind"] in kinds]
        costed = [e for e in rows if e.get("cost_cents") is not None]
        return {"cents": sum(e["cost_cents"] for e in costed), "n_costed": len(costed), "n_total": len(rows)}

    maint, exp = block(MAINT), block({"expense"})
    recorded = maint["cents"] + exp["cents"]
    total = None if price is None else price + recorded
    ratio, ratio_reason = None, None
    if price is None:
        ratio_reason = "no_price"
    elif price == 0:
        ratio_reason = "price_zero"
    else:
        ratio = half_up(maint["cents"] * 10000, price)
    days, days_reason = None, None
    if not pdate:
        days_reason = "no_date"
    elif d(pdate) > d(today):
        days_reason = "date_in_future"
    else:
        days = (d(today) - d(pdate)).days
    annual, annual_reason = None, None
    if total is None:
        annual_reason = "no_price"
    elif days is None:
        annual_reason = days_reason
    elif days < 30:
        annual_reason = "too_new"
    else:
        annual = half_up(total * 36525, days * 100)
    miles, miles_reason = None, None
    if pmiles is None or cur is None:
        miles_reason = "no_mileage"
    elif cur - pmiles <= 0:
        miles_reason = "no_miles_driven"
    else:
        miles = cur - pmiles
    per1000 = None if miles is None else half_up(maint["cents"] * 1000, miles)

    def year_of(e):
        if not pdate:
            return int(e["date"][:4])
        p, x = d(pdate), d(e["date"])
        return (x.year - p.year) - (1 if (x.month, x.day) < (p.month, p.day) else 0) + 1

    by_year = {}
    for e in counted:
        y = year_of(e)
        row = by_year.setdefault(y, {"maintenance_cents": 0, "expense_cents": 0})
        c = e.get("cost_cents")
        if c is not None:
            row["maintenance_cents" if e["kind"] in MAINT else "expense_cents"] += c
    trend = []
    if by_year:
        for y in range(min(by_year), max(by_year) + 1):
            r = by_year.get(y, {"maintenance_cents": 0, "expense_cents": 0})
            trend.append({"year": y, "maintenance_cents": r["maintenance_cents"], "expense_cents": r["expense_cents"],
                          "cents": r["maintenance_cents"] + r["expense_cents"]})
    return {"price": price, "purchase_date": pdate, "before_purchase": before, "maintenance": maint, "expenses": exp, "recorded_spend": recorded,
            "total": total, "ratio_bp": ratio, "ratio_reason": ratio_reason, "days_owned": days, "days_reason": days_reason,
            "annual": annual, "annual_reason": annual_reason, "miles_since": miles, "miles_reason": miles_reason, "per_1000": per1000,
            "trend": trend, "by_calendar_year": not pdate}


def e(i, day, kind, cost):
    return {"id": f"e{i}", "date": day, "kind": kind, "cost_cents": cost}


TODAY = "2026-12-01"
BASE = [e(1, "2021-03-10", "maintenance", 6000), e(2, "2021-09-15", "repair", 45000), e(3, "2022-04-01", "inspection", 3500),
        e(4, "2022-06-20", "expense", 120000), e(5, "2023-01-05", "maintenance", None), e(6, "2024-11-02", "repair", 80000),
        e(7, "2026-05-30", "maintenance", 7000)]
CASES = [
    ("everything entered", {"purchase_price_cents": 2_150_000, "purchase_date": "2021-03-05", "purchase_mileage": 41_000, "current_mileage": 91_000}, BASE),
    ("no purchase information at all", {"current_mileage": 91_000}, BASE),
    ("price only", {"purchase_price_cents": 1_800_000}, BASE),
    ("date only (no price)", {"purchase_date": "2021-03-05", "current_mileage": 91_000}, BASE),
    ("price and date, no mileage", {"purchase_price_cents": 1_800_000, "purchase_date": "2021-03-05"}, BASE),
    ("records before the purchase date are not counted", {"purchase_price_cents": 900_000, "purchase_date": "2022-05-01", "purchase_mileage": 60_000, "current_mileage": 91_000}, BASE),
    ("a gift: price entered as zero", {"purchase_price_cents": 0, "purchase_date": "2021-03-05", "purchase_mileage": 41_000, "current_mileage": 91_000}, BASE),
    ("bought a few days ago: no annual figure yet", {"purchase_price_cents": 3_000_000, "purchase_date": "2026-11-20", "purchase_mileage": 90_000, "current_mileage": 90_400},
     [e(1, "2026-11-25", "maintenance", 5000)]),
    ("purchase date in the future", {"purchase_price_cents": 3_000_000, "purchase_date": "2027-01-01"}, BASE),
    ("mileage did not move", {"purchase_price_cents": 1_000_000, "purchase_date": "2021-03-05", "purchase_mileage": 91_000, "current_mileage": 91_000}, BASE),
    ("no records yet", {"purchase_price_cents": 1_000_000, "purchase_date": "2021-03-05", "purchase_mileage": 1_000, "current_mileage": 5_000}, []),
    ("only records with no cost", {"purchase_price_cents": 1_000_000, "purchase_date": "2021-03-05"}, [e(1, "2022-01-01", "maintenance", None), e(2, "2022-02-01", "expense", None)]),
    ("anniversary boundaries (the day before, the day, the day after)", {"purchase_price_cents": 500_000, "purchase_date": "2022-02-28"},
     [e(1, "2023-02-27", "maintenance", 100), e(2, "2023-02-28", "maintenance", 200), e(3, "2023-03-01", "maintenance", 400), e(4, "2022-02-28", "repair", 800)]),
    ("a quiet year in between shows as zero", {"purchase_price_cents": 500_000, "purchase_date": "2020-06-01"},
     [e(1, "2020-07-01", "maintenance", 1000), e(2, "2023-07-01", "repair", 2000)]),
]


def main():
    out = {"today": TODAY, "cases": [{"name": n, "vehicle": v, "entries": ent, "expect": ownership(v, ent, TODAY)} for n, v, ent in CASES]}
    path = Path(__file__).with_name("alpha_phase5_tests.json")
    path.write_text(json.dumps(out, indent=1) + "\n", encoding="utf-8")
    print(f"wrote {path} ({len(CASES)} cases)")


if __name__ == "__main__":
    main()
