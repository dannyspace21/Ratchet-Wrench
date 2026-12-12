"""
routers/schedule.py — the Service Schedule (issue #82).

  POST /api/vehicles/{id}/schedule/read          read a document (saved PDF, new PDF, links or text):
                                                 what it is, whether the schedule is in it, its lines
  POST /api/schedule_docs/{id}/move              keep a document for another vehicle (after a fit check)

Documents, lines and the vehicle's answers are ordinary synced records
(schedule_docs, schedule_items, schedule_settings): the owner's review,
links and "doesn't apply" are saved through /api/<kind> and /api/sync.
"""

from __future__ import annotations

import asyncio
import hashlib
import json
from datetime import UTC, datetime

from fastapi import APIRouter, Depends, File, Form, HTTPException, UploadFile, status
from sqlalchemy import select
from sqlalchemy.orm import Session

from ..database import get_db
from ..models import ScheduleDoc, ScheduleItem, ScheduleSetting, User, Vehicle, utcnow
from ..records import get_owned, serialize
from ..schedules import fit_check, read_document, require_pages
from ..security import current_user
from ..spec_parts import name_uuid
from .vehicles import read_manual_pages

router = APIRouter(prefix="/api", tags=["service schedule"])
EPOCH = datetime(1970, 1, 1, tzinfo=UTC)


def settings_id(vehicle_id: str) -> str:
    """One answers row per vehicle; the same id on the phone (UUID.nameUUIDFromBytes)."""
    return name_uuid(f"ratchet-wrench:schedule-settings:{vehicle_id}")


def _fit(doc: ScheduleDoc, info: dict, vehicle: Vehicle) -> None:
    verdict, rows = fit_check(info, vehicle.year, vehicle.model)
    doc.fit = verdict
    doc.fit_note = json.dumps(rows)
    doc.in_use = verdict != "mismatch"


def _result(db: Session, doc: ScheduleDoc, user: User) -> dict:
    items = db.scalars(select(ScheduleItem).where(ScheduleItem.owner_id == user.id, ScheduleItem.doc_id == doc.id,
                                                  ScheduleItem.deleted_at.is_(None))).all()
    st = db.get(ScheduleSetting, settings_id(doc.vehicle_id))
    return {"doc": serialize(doc), "items": [serialize(i) for i in sorted(items, key=lambda i: i.sort)],
            "settings": serialize(st) if st else None}


@router.post("/vehicles/{vehicle_id}/schedule/read")
async def schedule_read(vehicle_id: str, attachment_id: str | None = Form(None), file: UploadFile | None = File(None),
                        urls: str | None = Form(None, max_length=8000), text: list[str] | None = Form(None),
                        user: User = Depends(current_user), db: Session = Depends(get_db)) -> dict:
    """Read a document for the vehicle's Service Schedule.  The lines found are
    saved as "pending": none counts until the owner accepts it."""
    vehicle = get_owned(db, Vehicle, vehicle_id, user)
    pages, _where, _titles, saved = await read_manual_pages(db, user, vehicle, attachment_id, file, urls, text,
                                                            label="Maintenance document")
    return await schedule_result(db, user, vehicle, pages, saved, urls)


async def schedule_result(db: Session, user: User, vehicle: Vehicle, pages: list, saved: list, urls: str | None) -> dict:
    """Save what a document says about the schedule: its lines wait ("pending") for the owner's review."""
    require_pages(pages)
    info = await asyncio.to_thread(read_document, pages)
    att = saved[0] if saved else None
    sha = att.sha256 if att is not None and att.sha256 else hashlib.sha256("\f".join(pages).encode()).hexdigest()
    now = utcnow()
    doc = db.scalar(select(ScheduleDoc).where(ScheduleDoc.owner_id == user.id, ScheduleDoc.vehicle_id == vehicle.id,
                                              ScheduleDoc.sha256 == sha, ScheduleDoc.deleted_at.is_(None)))
    if doc is None:
        doc = ScheduleDoc(owner_id=user.id, vehicle_id=vehicle.id, created_at=now)
        db.add(doc)
    url = (urls or "").strip().splitlines()[0][:1000] if urls and urls.strip() else ""
    for k in ("title", "doc_type", "models", "years", "market", "edition", "state", "state_page", "state_quote",
              "points_to", "conditions", "markets", "pages"):
        setattr(doc, k, info[k])
    doc.sha256, doc.url = sha, url or doc.url or ""
    doc.attachment_id = att.id if att is not None else doc.attachment_id
    _fit(doc, info, vehicle)
    doc.updated_at = doc.server_modified_at = now
    db.flush()
    if att is not None and att.caption in ("Maintenance document", "") and info["title"]:
        att.caption = info["title"][:255]
        att.updated_at = att.server_modified_at = now
    # Reading the same document again replaces the lines still waiting for review; reviewed ones stay.
    old = db.scalars(select(ScheduleItem).where(ScheduleItem.owner_id == user.id, ScheduleItem.doc_id == doc.id,
                                                ScheduleItem.deleted_at.is_(None))).all()
    kept = {(i.name, i.duty, i.applies) for i in old if i.review != "pending"}
    for i in old:
        if i.review == "pending":
            i.deleted_at = i.updated_at = i.server_modified_at = now
    for it in info["items"]:
        if (it["name"], it["duty"], it["applies"]) in kept:
            continue
        db.add(ScheduleItem(owner_id=user.id, vehicle_id=vehicle.id, doc_id=doc.id, name=it["name"], action=it["action"],
                            rule=json.dumps(it["rule"], separators=(",", ":")), duty=it["duty"], applies=it["applies"],
                            page=it["page"], quote=it["quote"], confidence=it["confidence"], review="pending",
                            type_key=it["type_key"], sort=it["sort"], notes=it["notes"][:5000],
                            created_at=now, updated_at=now, server_modified_at=now))
    sid = settings_id(vehicle.id)
    if db.get(ScheduleSetting, sid) is None:
        # Created with the 1970 time so any answer the owner gives (phone or web) always wins.
        db.add(ScheduleSetting(id=sid, owner_id=user.id, vehicle_id=vehicle.id, created_at=now, updated_at=EPOCH,
                               server_modified_at=now))
    db.commit()
    db.refresh(doc)
    return _result(db, doc, user)


@router.post("/schedule_docs/{doc_id}/move")
def schedule_move(doc_id: str, vehicle_id: str = Form(...), user: User = Depends(current_user),
                  db: Session = Depends(get_db)) -> dict:
    """Keep a document (and its lines) for another of the owner's vehicles, checked against that one."""
    doc = get_owned(db, ScheduleDoc, doc_id, user)
    target = get_owned(db, Vehicle, vehicle_id, user)
    if doc.vehicle_id == target.id:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "The document is already on that vehicle.")
    now = utcnow()
    # Synced rows can't change vehicle: the old ones are deleted and new ones made for the target.
    new = ScheduleDoc(owner_id=user.id, vehicle_id=target.id, created_at=now, updated_at=now, server_modified_at=now)
    for k in ("attachment_id", "url", "title", "doc_type", "models", "years", "market", "edition", "sha256", "pages",
              "state", "state_page", "state_quote", "points_to", "conditions", "markets"):
        setattr(new, k, getattr(doc, k))
    info = {"models": doc.models, "years": doc.years, "identity": doc.models}
    _fit(new, info, target)
    db.add(new)
    db.flush()
    for i in db.scalars(select(ScheduleItem).where(ScheduleItem.owner_id == user.id, ScheduleItem.doc_id == doc.id,
                                                   ScheduleItem.deleted_at.is_(None))).all():
        db.add(ScheduleItem(owner_id=user.id, vehicle_id=target.id, doc_id=new.id, name=i.name, action=i.action, rule=i.rule,
                            duty=i.duty, applies=i.applies, page=i.page, quote=i.quote, confidence=i.confidence,
                            review="pending", type_key=i.type_key, sort=i.sort, notes=i.notes,
                            created_at=now, updated_at=now, server_modified_at=now))
        i.deleted_at = i.updated_at = i.server_modified_at = now
    doc.deleted_at = doc.updated_at = doc.server_modified_at = now
    sid = settings_id(target.id)
    if db.get(ScheduleSetting, sid) is None:
        db.add(ScheduleSetting(id=sid, owner_id=user.id, vehicle_id=target.id, created_at=now, updated_at=EPOCH,
                               server_modified_at=now))
    db.commit()
    db.refresh(new)
    return _result(db, new, user)
