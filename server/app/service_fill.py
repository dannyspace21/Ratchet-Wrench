"""
service_fill.py — what a "55,000 mile service" included, from the vehicle's own service schedule (2.5.3).

A Carfax report (or any record) often says only "55,000 mile service performed".  Once the vehicle has BOTH such a
record and an accepted service schedule, in either order, the record is filled in from the schedule's lines due at
that mileage, with the record's own date, mileage and shop:

  * every line due at that milestone is listed in the record's notes ("Inspect ball joints and dust covers",
    "Inspect exhaust pipes and mountings", "Rotate tires" ...), under FILL_MARK;
  * real work with its own item type (oil change, cabin air filter, tire rotation, brake fluid, a visual brake
    inspection ...) also becomes its own history entry, so the reminders count from that visit.  These entries
    have fixed ids (from the record and the type), so a phone and the computer never make two.

The list follows the schedule (written again when its lines change); what the owner wrote above it stays.  Lines for special driving conditions are left out: a report can't say how the car was
driven.  Runs after any record or schedule line is saved (records.upsert), on the computer.
"""

from __future__ import annotations

import re

from sqlalchemy import select
from sqlalchemy.orm import Session

from .models import Entry, ScheduleDoc, ScheduleItem, ScheduleSetting, User, Vehicle, utcnow
from .spec_parts import name_uuid

FILL_MARK = "Included in this service, from the service schedule"
MILESTONE = re.compile(r"\b(\d{1,3}(?:,\d{3})+|\d{4,6})[- ]?(?:mile|mi\.?|km|kilometer|kilometre)s?\s+service\b", re.I)
# Lines with their own item type become their own entries (an inspection of something else stays in the list).
OWN_ENTRY_ACTIONS = {"replace", "rotate", "add"}


def milestones(text: str) -> list[int]:
    return sorted({int(m.group(1).replace(",", "")) for m in MILESTONE.finditer(text or "")})


def _type_for(item: ScheduleItem) -> str | None:
    if item.type_key == "brake_pads" and item.action == "inspect":
        return "brake_inspection"
    if item.type_key and item.action in OWN_ENTRY_ACTIONS:
        return item.type_key
    return None


def fill_service_details(db: Session, user: User, vehicle: Vehicle) -> int:
    """Fill in the milestone services of one vehicle.  Returns how many records were filled.  The caller commits."""
    from .carfax import _kind
    from .reminders import mark_done_from_entry
    from .routers.schedule import settings_id
    from .schedule_grid import _distances, _occurrences, shown_items

    entries = db.scalars(select(Entry).where(Entry.owner_id == user.id, Entry.vehicle_id == vehicle.id,
                                             Entry.deleted_at.is_(None))).all()
    todo = [e for e in entries if milestones(e.description) and not (e.notes or "").startswith(FILL_MARK + ":")]
    if not todo:
        return 0
    docs = {d.id for d in db.scalars(select(ScheduleDoc).where(ScheduleDoc.owner_id == user.id, ScheduleDoc.vehicle_id == vehicle.id,
                                                                  ScheduleDoc.deleted_at.is_(None), ScheduleDoc.in_use.is_(True))).all()}
    items = [i for i in db.scalars(select(ScheduleItem).where(ScheduleItem.owner_id == user.id, ScheduleItem.vehicle_id == vehicle.id,
                                                                ScheduleItem.deleted_at.is_(None))).all() if i.doc_id in docs]
    items.sort(key=lambda i: i.sort)
    items = [i for i in shown_items(items, db.get(ScheduleSetting, settings_id(vehicle.id))) if not i.duty]
    if not items:
        return 0
    unit = vehicle.mileage_unit or "mi"
    have = {(e.date, e.type_key) for e in entries}
    now = utcnow()
    filled = 0
    for e in todo:
        due: list[ScheduleItem] = []
        ms = milestones(e.description)
        for m in ms:
            for it in items:
                if it not in due and m in _occurrences(_distances(it.rule, unit), m):
                    due.append(it)
        if not due:
            continue
        at = " + ".join(f"{m:,}" for m in ms)
        # The list is written again when the schedule changes; what the owner wrote above it stays.
        base = (e.notes or "").split(f"\n\n{FILL_MARK}")[0].split(FILL_MARK)[0].rstrip()
        notes = (base + f"\n\n{FILL_MARK} ({at} {unit}):\n" + "\n".join(f"• {it.name}" for it in due)).strip()
        if notes != e.notes:
            e.notes = notes
            e.updated_at = e.server_modified_at = now
        for it in due:
            t = _type_for(it)
            if not t or (e.date, t) in have:
                continue
            eid = name_uuid(f"ratchet-wrench:service-fill:{e.id}:{t}")
            values = dict(owner_id=user.id, vehicle_id=vehicle.id, kind=_kind(t, []), type_key=t, date=e.date, mileage=e.mileage,
                          description=f"{it.name} (part of the {at} {unit} service)"[:500],
                          performed_by=e.performed_by, shop_name=e.shop_name, source=e.source or "manual",
                          notes=f"{FILL_MARK}: the {at} {unit} service.", deleted_at=None, updated_at=now, server_modified_at=now)
            old = db.get(Entry, eid)
            if old is not None:      # filled before, then deleted with its record (a Carfax import redone): back again
                for k, v in values.items():
                    setattr(old, k, v)
            else:
                db.add(Entry(id=eid, created_at=now, **values))
            have.add((e.date, t))
            db.flush()
            mark_done_from_entry(db, user.id, vehicle.id, t, e.date, e.mileage)
        filled += 1
    return filled
