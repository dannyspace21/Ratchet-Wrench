"""report_metrics.py — the figures on the report's "Costs & metrics" page (issue #86).

The phone computes the same figures (ReportMetrics.kt); the shared cases are
catalog/report_metrics_tests.json.  Rules (catalog.json -> report.metrics):
- A record's cost is its total (cost_cents).  Parts listed on a record are part of
  that total and are never added on top.  A missing cost is unknown, never $0.00.
- Service spending = maintenance + repair + inspection.  Ownership expenses
  (registration, insurance ...) are kept separate.
- Cost per mile and average per year are shown only when the records support
  them; otherwise the reason is given instead of a number.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date

SERVICE = ("maintenance", "repair", "inspection")


@dataclass
class Rec:
    kind: str
    type_key: str
    day: date
    mileage: int | None
    cost: int | None  # cents; None = not recorded


@dataclass
class Tally:
    count: int = 0
    with_cost: int = 0
    total: int = 0

    def add(self, cost: int | None) -> None:
        self.count += 1
        if cost is not None:
            self.with_cost += 1
            self.total += cost

    def row(self) -> list[int]:
        return [self.count, self.with_cost, self.total]


@dataclass
class Metrics:
    by_kind: dict[str, Tally]
    service: Tally
    expense: Tally
    by_group: list[tuple[str, str, Tally]]  # (key, label, tally) in the catalog's group order
    by_year: list[tuple[int, Tally]]
    miles: tuple[int, int, int] | None  # (lowest, highest, readings)
    per_mile_tenths_cent: int | None
    per_mile_reason: str | None  # none | miles | costs
    per_year_cents: int | None
    per_year_reason: str | None  # none | days | costs
    first: date | None
    last: date | None
    repeats: list[tuple[str, int, list[date]]] = field(default_factory=list)


def _round(x: float) -> int:
    """Half up, the same on the phone."""
    import math

    return math.floor(x + 0.5)


def group_of(type_key: str, catalog: dict) -> str:
    """Same rule as the Metrics tab (web/js/metrics.js groupOf, Metrics.kt)."""
    groups = catalog["metric_groups"]
    for g in groups:
        if type_key in g.get("types", []):
            return g["key"]
    t = next((x for x in catalog["types"] if x["key"] == type_key), None)
    for g in groups:
        if t and t["category"] in g["categories"]:
            return g["key"]
    return next((g["key"] for g in groups if g["key"] == "other"), groups[-1]["key"])


def compute(records: list[Rec], catalog: dict) -> Metrics:
    rules = catalog["report"]["metrics"]
    by_kind: dict[str, Tally] = {}
    service, expense = Tally(), Tally()
    groups = {g["key"]: Tally() for g in catalog["metric_groups"]}
    years: dict[int, Tally] = {}
    for r in sorted(records, key=lambda r: (r.day, r.mileage or 0)):
        by_kind.setdefault(r.kind, Tally()).add(r.cost)
        if r.kind in SERVICE:
            service.add(r.cost)
            groups[group_of(r.type_key, catalog)].add(r.cost)
            years.setdefault(r.day.year, Tally()).add(r.cost)
        elif r.kind == "expense":
            expense.add(r.cost)
    svc = [r for r in records if r.kind in SERVICE]
    readings = [r.mileage for r in svc if r.mileage is not None]
    miles = (min(readings), max(readings), len(readings)) if readings else None
    share_ok = service.count > 0 and service.with_cost >= rules["min_cost_share"] * service.count
    per_mile = per_mile_reason = None
    if not svc:
        per_mile_reason = "none"
    elif not miles or miles[2] < 2 or miles[1] - miles[0] < rules["min_miles"]:
        per_mile_reason = "miles"
    elif not share_ok:
        per_mile_reason = "costs"
    else:
        per_mile = _round(service.total * 10 / (miles[1] - miles[0]))
    first = min((r.day for r in svc), default=None)
    last = max((r.day for r in svc), default=None)
    per_year = per_year_reason = None
    if not svc:
        per_year_reason = "none"
    elif (last - first).days < rules["min_days"]:
        per_year_reason = "days"
    elif not share_ok:
        per_year_reason = "costs"
    else:
        per_year = _round(service.total * 365.25 / (last - first).days)
    rep: dict[str, list[date]] = {}
    for r in sorted(records, key=lambda r: r.day):
        if r.kind == "repair":
            rep.setdefault(r.type_key, []).append(r.day)
    repeats = sorted(((k, len(v), v) for k, v in rep.items() if len(v) >= 2), key=lambda x: (-x[1], x[0]))
    labels = {g["key"]: g["label"] for g in catalog["metric_groups"]}
    return Metrics(
        by_kind=by_kind, service=service, expense=expense,
        by_group=[(k, labels[k], t) for k, t in groups.items() if t.count],
        by_year=sorted(years.items()), miles=miles,
        per_mile_tenths_cent=per_mile, per_mile_reason=per_mile_reason,
        per_year_cents=per_year, per_year_reason=per_year_reason, first=first, last=last, repeats=repeats,
    )


def as_json(m: Metrics) -> dict:
    """The shape the shared test cases use."""
    return {
        "by_kind": {k: t.row() for k, t in sorted(m.by_kind.items())},
        "service": m.service.row(),
        "expense": m.expense.row(),
        "by_group": [[k, *t.row()] for k, _, t in m.by_group],
        "by_year": [[y, *t.row()] for y, t in m.by_year],
        "miles": list(m.miles) if m.miles else None,
        "per_mile": {"tenths_cent": m.per_mile_tenths_cent} if m.per_mile_tenths_cent is not None else {"reason": m.per_mile_reason},
        "per_year": {"cents": m.per_year_cents} if m.per_year_cents is not None else {"reason": m.per_year_reason},
        "repeats": [[k, n, [d.isoformat() for d in ds]] for k, n, ds in m.repeats],
    }
