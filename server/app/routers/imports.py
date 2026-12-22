"""
routers/imports.py — read a document in the background (issues #115, #116, #117).

  POST   /api/vehicles/{id}/read/{kind}   kind = manual | schedule | warranty.  The same choices as before
                                          (a saved PDF, a new PDF, links or pasted text).  Answers at once
                                          with a job; the reading goes on in the background.
  GET    /api/read-jobs/{job}             progress: {state, stage, done, total}, then the result or the error
  DELETE /api/read-jobs/{job}             Cancel

The results are the same as /manual/scan (specs to review), /schedule/read (the
schedule's lines, saved as pending) and, for a warranty booklet, the coverages
found (nothing is saved until the owner saves them as warranty_items).
"""

from __future__ import annotations

import asyncio

from fastapi import APIRouter, Depends, File, Form, HTTPException, UploadFile, status
from sqlalchemy.orm import Session

from .. import read_jobs
from ..config import get_settings
from ..database import get_db, session_scope
from ..models import User, Vehicle
from ..records import get_owned, serialize
from ..security import current_user
from ..uploads import read_limited

router = APIRouter(prefix="/api", tags=["documents"])
LABELS = {"manual": "Owner's manual", "schedule": "Service schedule", "warranty": "Warranty booklet"}


@router.post("/vehicles/{vehicle_id}/read/{kind}", status_code=202)
async def start_read(vehicle_id: str, kind: str, attachment_id: str | None = Form(None), file: UploadFile | None = File(None),
                     urls: str | None = Form(None, max_length=8000), text: list[str] | None = Form(None),
                     user: User = Depends(current_user), db: Session = Depends(get_db)) -> dict:
    if kind not in LABELS:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found.")
    get_owned(db, Vehicle, vehicle_id, user)
    if read_jobs.running(user.id) >= read_jobs.MAX_RUNNING_PER_OWNER:
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, "Three documents are already being read. Wait for one to finish.")
    if not (file is not None or attachment_id or (urls and urls.strip()) or (text and any(t.strip() for t in text))):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "Choose the document: a PDF, links to it, or pasted text.")
    data = await read_limited(file, None) if file is not None else None
    owner_id = user.id

    async def work(job: read_jobs.ReadJob) -> dict:
        from .schedule import schedule_result
        from .vehicles import also_found, manual_result, read_manual_pages

        db2 = session_scope()
        try:
            owner = db2.get(User, owner_id)
            vehicle = get_owned(db2, Vehicle, vehicle_id, owner)
            pages, where, titles, saved = await read_manual_pages(db2, owner, vehicle, attachment_id, None, urls, text,
                                                                  label=LABELS[kind], data=data, job=job)
            job.finding()
            if kind == "manual":
                result = manual_result(db2, owner, vehicle, pages, where, titles, saved)
            elif kind == "schedule":
                result = await schedule_result(db2, owner, vehicle, pages, saved, urls)
            else:
                result = await warranty_result(pages, where, saved)
            return {**result, "also": await also_found(vehicle, pages, kind)}
        finally:
            db2.close()

    job = read_jobs.start(read_jobs.ReadJob(owner_id=owner_id, vehicle_id=vehicle_id, kind=kind), work)
    return job.public()


async def warranty_result(pages: list, where: list, saved: list) -> dict:
    from ..schedules import require_pages
    from ..warranty import find_warranty

    require_pages(pages)
    items = await asyncio.to_thread(find_warranty, pages)
    for it in items:
        n = int(it["page"])
        it["where"] = where[n - 1] if 0 < n <= len(where) else f"page {n}"
    return {"pages": len(pages), "readable_pages": sum(1 for t in pages if (t or "").strip()),
            "attachment": serialize(saved[0]) if saved else None, "items": items}


@router.get("/read-jobs/{job_id}")
def job_status(job_id: str, user: User = Depends(current_user)) -> dict:
    job = read_jobs.get(job_id, user.id)
    if job is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "That reading has finished or was never started.")
    return job.public()


@router.delete("/read-jobs/{job_id}")
def job_cancel(job_id: str, user: User = Depends(current_user)) -> dict:
    job = read_jobs.get(job_id, user.id)
    if job is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "That reading has finished or was never started.")
    job.cancel()
    if job.state == "running":
        job.state = "cancelled"
    return job.public()
