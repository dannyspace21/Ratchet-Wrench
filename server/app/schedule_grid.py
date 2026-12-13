"""
schedule_grid.py — the Service Schedule's mileage grid and the reminders it
adds (issue #118).

The grid has one column per milestone a service is due at (as the book
lists them, carried on past its last page for a high-mileage vehicle) and a
dot where each service is due.  From
LEAD (3,000 mi / 5,000 km) before the next milestone, the services due at it
are added to Reminders, so they show on the Service Board under Coming up.

The SAME rules as web/js/schedule.js grid() and Android domain/Schedule.kt;
all three are checked against catalog/schedule_grid_tests.json.  Which lines
apply (accepted, driving conditions, answers) follows schedule.js applies().
"""

from __future__ import annotations

import json
import math

from sqlalchemy import select
from sqlalchemy.orm import Session

from .models import Reminder, ScheduleDoc, ScheduleItem, ScheduleSetting, User, Vehicle, utcnow
from .spec_parts import name_uuid

KM_PER_MI = 1.609344
LEAD = {"mi": 3000, "km": 5000}
# Only a safety net for a schedule with a very short interval on a very high-mileage vehicle: the latest columns are kept.
MAX_COLS = 400
# Reminders the schedule adds say so in their notes (the Service Board shows them under Coming up).
NOTE = "From the Service Schedule"


def _rule(raw) -> dict:
    if isinstance(raw, dict):
        return raw
    try:
        r = json.loads(raw or "{}")
        return r if isinstance(r, dict) else {"t": "note"}
    except ValueError:
        return {"t": "note"}


def _js_round(x: float) -> int:
    """Math.round (halves go up), as the web app and the phone round."""
    return math.floor(x + 0.5)


def _distances(raw, unit: str) -> dict:
    r = _rule(raw)
    u = r.get("u") or unit
    f = 1 if u == unit else (KM_PER_MI if unit == "km" else 1 / KM_PER_MI)

    def c(x):
        return None if not x else _js_round(x * f)

    d = r.get("d")
    if isinstance(d, list):
        d = [y for y in (c(x) for x in d) if y]
    else:
        d = c(d)
    return {"t": r.get("t"), "d": d, "fd": c(r.get("fd"))}


def points_period(ds: list[int]) -> int | None:
    """How a "points" line repeats past the book's last point (D148): the most common gap between its points (a tie goes
    to the later gap); one point repeats at that distance.  The same on the web (schedule.js) and phone (ScheduleGrid.kt)."""
    pts = sorted(set(ds))
    if not pts:
        return None
    if len(pts) == 1:
        return pts[0]
    count: dict[int, int] = {}
    best, best_n = None, 0
    for a, b in zip(pts, pts[1:]):
        g = b - a
        count[g] = count.get(g, 0) + 1
        if count[g] >= best_n:
            best, best_n = g, count[g]
    return best


def points_after(ds: list[int], ok) -> int | None:
    """The first point (the book's, then the pattern carried on) for which ok(point) is true."""
    pts = sorted(set(ds))
    for p in pts:
        if ok(p):
            return p
    step = points_period(pts)
    if not step:
        return None
    p = pts[-1] + step
    while not ok(p):
        p += step
    return p


def _occurrences(r: dict | None, end: int) -> list[int]:
    """Every milestone a line is due at, up to `end`: an interval from its first time, or the book's points carried on
    in the same pattern past the last one (a car past the end of the book keeps its schedule, D148)."""
    if not r:
        return []
    if r["t"] in ("every", "monitor") and r["d"]:
        start = r["fd"] or r["d"]
        return list(range(start, end + 1, r["d"]))
    if r["t"] == "points" and r["d"]:
        pts = sorted(set(r["d"]))
        out = [p for p in pts if p <= end]
        step = points_period(pts)
        p = pts[-1] + step
        while p <= end:
            out.append(p)
            p += step
        return out
    return []


def _next_after(r: dict | None, m: int) -> int | None:
    if not r:
        return None
    if r["t"] in ("every", "monitor") and r["d"]:
        start = r["fd"] or r["d"]
        return start if m < start else start + ((m - start) // r["d"] + 1) * r["d"]
    if r["t"] == "points" and r["d"]:
        return points_after(r["d"], lambda p: p > m)
    return None


def grid(items: list[dict], unit: str, mileage: int | None) -> dict:
    """{step, cols, next, hits: {item id: [col, ...]}} for the lines shown, in order.

    The columns are every milestone a service is actually due at (5k, 10k, 15k, 20k… as the book lists them, not a fixed
    step), from the first up to the book's last and on past the vehicle's mileage until every service's next time is
    shown (D148)."""
    unit = "km" if unit == "km" else "mi"
    ds = [(it, _distances(it.get("rule"), unit)) for it in items]
    steps = [r["d"] for _, r in ds if r["t"] in ("every", "monitor") and r["d"]]
    step = min(steps) if steps else 0
    if not step:
        pts = [p for _, r in ds if r["t"] == "points" for p in r["d"]]
        step = min(pts) if pts else 0
    if not step:
        step = 10000 if unit == "km" else 5000
    oil = next((r for it, r in ds if it.get("type_key") == "oil_change" and r["t"] == "every" and r["d"]), None)
    uses = [(it, oil if r["t"] == "with" else r) for it, r in ds]
    end = 8 * step
    for _, r in ds:
        if r["t"] == "points" and r["d"]:
            end = max(end, *r["d"])
        if r["fd"]:
            end = max(end, r["fd"])
    if mileage is not None:
        for _, r in uses:
            n = _next_after(r, mileage)
            if n is not None:
                end = max(end, n)
    # Milestones within 1% of each other are one column (a miles schedule on a km vehicle: 16,094 and 16,000 km).
    lim = end + end // 100
    occ = {it["id"]: _occurrences(r, lim) for it, r in uses}
    cols: list[int] = []
    snap: dict[int, int] = {}
    for p in sorted({p for ps in occ.values() for p in ps}):
        if cols and p - cols[-1] <= cols[-1] // 100:
            snap[p] = cols[-1]
        else:
            cols.append(p)
            snap[p] = p
    if not cols:
        end = max(end, math.ceil((mileage or 0) / step) * step + 4 * step)
        cols = list(range(step, end + 1, step))
    cols = cols[-MAX_COLS:]
    keep = set(cols)
    hits = {it["id"]: sorted({snap[p] for p in occ[it["id"]] if snap[p] in keep}) for it, _ in uses}
    nxt = next((p for p in cols if p > (mileage if mileage is not None else -1)), None)
    return {"step": step, "cols": cols, "next": nxt, "hits": hits}


def remind_now(g: dict, unit: str, mileage: int | None) -> list[str]:
    """The lines due at the next milestone once the vehicle is within LEAD of it."""
    if g["next"] is None or mileage is None or g["next"] - mileage > LEAD["km" if unit == "km" else "mi"]:
        return []
    return [i for i, cols in g["hits"].items() if g["next"] in cols]


def _pairs(s: str | None) -> dict:
    out = {}
    for kv in (s or "").split(";"):
        k, sep, v = kv.partition("=")
        if sep and k:
            out[k] = v
    return out


def shown_items(items: list, settings: ScheduleSetting | None) -> list:
    """The accepted lines that apply to the vehicle (schedule.js applies() and view())."""
    on = {c for c in (settings.conditions if settings else "").split(",") if c}
    answers = _pairs(settings.answers if settings else "")
    shown = []
    for it in items:
        if it.review != "accepted" or it.deleted_at is not None:
            continue
        d = it.duty or ""
        if (not any(c != "severe" for c in on)) if d == "special" else (d and d not in on):
            continue
        if any(answers.get(k) not in (None, "", "unsure") and answers.get(k) != v for k, v in _pairs(it.applies).items()):
            continue
        shown.append(it)
    severe = {(x.name, x.applies) for x in shown if x.duty == "severe"}
    return [x for x in shown if x.duty or (x.name, x.applies) not in severe]


def reminder_id(item_id: str) -> str:
    """The reminder a schedule line adds: the same id on the phone (UUID.nameUUIDFromBytes)."""
    return name_uuid(f"ratchet-wrench:schedule-reminder:{item_id}")


def add_due_reminders(db: Session, user: User, vehicle: Vehicle) -> list[Reminder]:
    """Add the reminders for the services due at the next milestone, once the vehicle is within LEAD of it.
    A reminder the owner already has for that service, or deleted, is left alone.  The caller commits."""
    if vehicle.current_mileage is None:
        return []
    docs = {d.id for d in db.scalars(select(ScheduleDoc).where(ScheduleDoc.owner_id == user.id, ScheduleDoc.vehicle_id == vehicle.id,
                                                                  ScheduleDoc.deleted_at.is_(None), ScheduleDoc.in_use.is_(True))).all()}
    items = [i for i in db.scalars(select(ScheduleItem).where(ScheduleItem.owner_id == user.id, ScheduleItem.vehicle_id == vehicle.id,
                                                                ScheduleItem.deleted_at.is_(None))).all() if i.doc_id in docs]
    if not items:
        return []
    from .routers.schedule import settings_id

    items.sort(key=lambda i: i.sort)
    shown = shown_items(items, db.get(ScheduleSetting, settings_id(vehicle.id)))
    unit = vehicle.mileage_unit or "mi"
    g = grid([{"id": i.id, "rule": i.rule, "type_key": i.type_key} for i in shown], unit, vehicle.current_mileage)
    due = remind_now(g, unit, vehicle.current_mileage)
    if not due:
        return []
    existing = db.scalars(select(Reminder).where(Reminder.owner_id == user.id, Reminder.vehicle_id == vehicle.id)).all()
    have_types = {r.type_key for r in existing if r.deleted_at is None and r.type_key and r.type_key != "custom"}
    ids = {r.id for r in existing}
    by_id = {i.id: i for i in shown}
    now = utcnow()
    added = []
    for item_id in due:
        it = by_id[item_id]
        rid = reminder_id(it.id)
        if rid in ids or (it.type_key and it.type_key in have_types):
            continue
        r = _distances(it.rule, unit)
        rule = _rule(it.rule)
        every = r["d"] if r["t"] in ("every", "monitor") and isinstance(r["d"], int) else None
        interval = every or g["next"]
        rem = Reminder(id=rid, owner_id=user.id, vehicle_id=vehicle.id, type_key=it.type_key or "custom", title=it.name[:128],
                       interval_miles=interval, interval_months=rule.get("m") if isinstance(rule.get("m"), int) else None,
                       last_done_mileage=g["next"] - interval, enabled=True,
                       notes=f"{NOTE}: due at {g['next']:,} {unit}.",
                       created_at=now, updated_at=now, server_modified_at=now)
        db.add(rem)
        added.append(rem)
    return added
