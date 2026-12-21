"""
routers/backup.py — Settings → Your data: Back up and Restore the whole server (administrators only, D174).

  GET    /api/backup                       what is on the server now (counts)
  POST   /api/backup/jobs                  start making a backup in the background
  GET    /api/backup/jobs/{id}             how far it got
  DELETE /api/backup/jobs/{id}             cancel it, or throw the finished file away
  GET    /api/backup/jobs/{id}/file        download the finished .rwbackup
  POST   /api/backup/restore               upload a .rwbackup (raw body); it is unpacked and checked, nothing changes yet
  POST   /api/backup/restore/{id}/apply    replace everything on the server with it
  DELETE /api/backup/restore/{id}          throw the checked backup away

The work itself is in app/backup.py.  Only one backup or restore runs at a time.
"""

from __future__ import annotations

import secrets
import shutil
import threading
import time
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import FileResponse
from starlette.concurrency import run_in_threadpool

from .. import backup
from ..models import User
from ..security import admin_user

router = APIRouter(prefix="/api/backup", tags=["backup"])

_lock = threading.Lock()   # one backup or restore at a time
_jobs: dict[str, dict] = {}
_checked: dict[str, backup.Checked] = {}
_KEEP_SECONDS = 6 * 3600   # a finished backup can be downloaded again for this long


def _job_dir(job_id: str) -> Path:
    return backup.work_dir() / f"job-{job_id}"


def _clean_old() -> None:
    now = time.time()
    for job_id, job in list(_jobs.items()):
        if job["state"] != "working" and now - job["ended"] > _KEEP_SECONDS:
            shutil.rmtree(_job_dir(job_id), ignore_errors=True)
            _jobs.pop(job_id, None)
    known = {f"job-{j}" for j in _jobs} | {f"restore-{r}" for r in _checked} | {"upload"}
    for p in backup.work_dir().iterdir():   # left over from before a restart
        if p.name not in known and now - p.stat().st_mtime > 3600:
            shutil.rmtree(p, ignore_errors=True) if p.is_dir() else p.unlink(missing_ok=True)


def _public(job_id: str, job: dict) -> dict:
    return {k: v for k, v in {"id": job_id, **job}.items() if k not in ("cancel", "path", "ended")}


@router.get("")
def current(_admin: User = Depends(admin_user)) -> dict:
    return backup.summary()


# ---------------------------------------------------------------------------------------------------------- back up

def _run(job_id: str) -> None:
    job = _jobs[job_id]

    def progress(line: str, fraction: float) -> None:
        job["message"], job["progress"] = line, round(fraction, 3)

    try:
        manifest = backup.build(job["path"], progress, lambda: job["cancel"])
        job.update(state="done", message="Your backup is ready.", progress=1.0, summary=manifest,
                   bytes=job["path"].stat().st_size)
    except backup.BackupCancelled:
        shutil.rmtree(_job_dir(job_id), ignore_errors=True)
        job.update(state="cancelled", message="Cancelled. No backup was made.")
    except Exception as exc:  # noqa: BLE001  (reported on the screen, never crashes the server)
        shutil.rmtree(_job_dir(job_id), ignore_errors=True)
        job.update(state="error", message=f"The backup didn't finish: {exc}")
    finally:
        job["ended"] = time.time()
        _lock.release()


@router.post("/jobs", status_code=status.HTTP_202_ACCEPTED)
def start_backup(_admin: User = Depends(admin_user)) -> dict:
    if not _lock.acquire(blocking=False):
        raise HTTPException(status.HTTP_409_CONFLICT, "A backup or restore is already running. Wait for it to finish.")
    try:
        _clean_old()
        job_id = secrets.token_hex(8)
        d = _job_dir(job_id)
        d.mkdir(parents=True, mode=0o700)
        _jobs[job_id] = {"state": "working", "message": "Starting…", "progress": 0.0, "name": backup.file_name(),
                         "path": d / backup.file_name(), "cancel": False, "ended": 0.0}
        threading.Thread(target=_run, args=(job_id,), name=f"backup-{job_id}", daemon=True).start()
    except BaseException:
        _lock.release()
        raise
    return _public(job_id, _jobs[job_id])


def _job(job_id: str) -> dict:
    job = _jobs.get(job_id)
    if job is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "That backup is gone. Make a new one.")
    return job


@router.get("/jobs/{job_id}")
def backup_status(job_id: str, _admin: User = Depends(admin_user)) -> dict:
    return _public(job_id, _job(job_id))


@router.delete("/jobs/{job_id}")
def cancel_backup(job_id: str, _admin: User = Depends(admin_user)) -> dict:
    job = _job(job_id)
    if job["state"] == "working":
        job["cancel"] = True
    else:
        shutil.rmtree(_job_dir(job_id), ignore_errors=True)
        _jobs.pop(job_id, None)
    return {"ok": True}


@router.get("/jobs/{job_id}/file")
def download_backup(job_id: str, _admin: User = Depends(admin_user)) -> FileResponse:
    job = _job(job_id)
    if job["state"] != "done" or not job["path"].exists():
        raise HTTPException(status.HTTP_409_CONFLICT, "The backup isn't ready yet.")
    return FileResponse(job["path"], media_type="application/octet-stream", filename=job["name"])


# ---------------------------------------------------------------------------------------------------------- restore

def _public_checked(rid: str, c: backup.Checked) -> dict:
    keys = ("app_version", "created", "users", "vehicles", "records", "photos", "documents", "reminders", "files", "bytes")
    return {"id": rid, **{k: c.manifest.get(k) for k in keys}}


@router.post("/restore")
async def upload_restore(request: Request, _admin: User = Depends(admin_user)) -> dict:
    """The body is the .rwbackup file itself (no form wrapping), so a backup of any size streams straight to disk."""
    if not _lock.acquire(blocking=False):
        raise HTTPException(status.HTTP_409_CONFLICT, "A backup or restore is already running. Wait for it to finish.")
    upload = backup.work_dir() / "upload"
    try:
        for old in list(_checked):   # one restore at a time: an earlier checked backup that was never applied goes
            shutil.rmtree(_checked.pop(old).staging, ignore_errors=True)
        await run_in_threadpool(_clean_old)
        with open(upload, "wb") as f:
            async for chunk in request.stream():
                f.write(chunk)
        if upload.stat().st_size == 0:
            raise HTTPException(status.HTTP_400_BAD_REQUEST, "Choose a backup file (.rwbackup) to restore.")
        rid = secrets.token_hex(8)
        try:
            checked = await run_in_threadpool(backup.check, upload, backup.work_dir() / f"restore-{rid}")
        except backup.BackupError as exc:
            raise HTTPException(status.HTTP_400_BAD_REQUEST, str(exc)) from None
        _checked[rid] = checked
        return _public_checked(rid, checked)
    finally:
        upload.unlink(missing_ok=True)
        _lock.release()


@router.post("/restore/{rid}/apply")
def apply_restore(rid: str, _admin: User = Depends(admin_user)) -> dict:
    if not _lock.acquire(blocking=False):
        raise HTTPException(status.HTTP_409_CONFLICT, "A backup or restore is already running. Wait for it to finish.")
    try:
        checked = _checked.pop(rid, None)
        if checked is None or not checked.staging.exists():
            raise HTTPException(status.HTTP_404_NOT_FOUND, "That backup is gone. Choose the file again.")
        try:
            backup.apply(checked)
        except Exception as exc:  # noqa: BLE001
            raise HTTPException(status.HTTP_500_INTERNAL_SERVER_ERROR,
                                f"Restore didn't finish, so your data was put back as it was ({exc}).") from None
        return {"ok": True, **_public_checked(rid, checked)}
    finally:
        _lock.release()


@router.delete("/restore/{rid}")
def discard_restore(rid: str, _admin: User = Depends(admin_user)) -> dict:
    checked = _checked.pop(rid, None)
    if checked is not None:
        shutil.rmtree(checked.staging, ignore_errors=True)
    return {"ok": True}
