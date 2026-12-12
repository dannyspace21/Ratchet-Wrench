"""
read_jobs.py — reading a manual, schedule or warranty booklet in the
background (issue #115).

A 600-page manual from a maker's website can take minutes to download and
read, far longer than one web request should be held open (a browser, a
reverse proxy or a phone network gives up first).  So the request only starts
a job and answers at once with its id; the page then asks for its progress
("Downloading 12.4 of 38.6 MB", "Reading page 210 of 612") until it is done,
and Cancel stops it straight away, the download or the PDF reader included.

Jobs live in this process's memory only: they are short-lived, belong to one
signed-in owner, and are forgotten an hour after they finish.
"""

from __future__ import annotations

import asyncio
import secrets
import threading
import time
from dataclasses import dataclass, field

from .manual_fetch import Progress

KEEP_S = 3600
MAX_RUNNING_PER_OWNER = 3


@dataclass(eq=False)
class ReadJob(Progress):
    owner_id: str
    vehicle_id: str
    kind: str                       # manual | schedule | warranty
    id: str = field(default_factory=lambda: secrets.token_urlsafe(16))
    state: str = "running"          # running | done | error | cancelled
    stage: str = "start"            # start | download | read | find
    done: int = 0
    total: int | None = None
    result: dict | None = None
    error: str | None = None
    finished: float | None = None
    _cancel: threading.Event = field(default_factory=threading.Event)
    task: asyncio.Task | None = None

    # manual_fetch.Progress
    def bytes(self, done: int, total: int | None) -> None:
        self.stage, self.done, self.total = "download", done, total

    def cancelled(self) -> bool:
        return self._cancel.is_set()

    def reading(self, done: int, total: int | None) -> None:
        self.stage, self.done, self.total = "read", done, total

    def finding(self) -> None:
        self.stage, self.done, self.total = "find", 0, None

    def cancel(self) -> None:
        self._cancel.set()

    def public(self) -> dict:
        out = {"id": self.id, "kind": self.kind, "vehicle_id": self.vehicle_id, "state": self.state, "stage": self.stage,
               "done": self.done, "total": self.total}
        if self.state == "done":
            out["result"] = self.result
        if self.state == "error":
            out["error"] = self.error
        return out


JOBS: dict[str, ReadJob] = {}


def _forget_old() -> None:
    now = time.monotonic()
    for k in [k for k, j in JOBS.items() if j.finished is not None and now - j.finished > KEEP_S]:
        del JOBS[k]


def get(job_id: str, owner_id: str) -> ReadJob | None:
    _forget_old()
    job = JOBS.get(job_id)
    return job if job is not None and job.owner_id == owner_id else None


def running(owner_id: str) -> int:
    return sum(1 for j in JOBS.values() if j.owner_id == owner_id and j.state == "running")


def start(job: ReadJob, work) -> ReadJob:
    """Run `work(job)` (a coroutine function returning the result dict) in the background."""
    _forget_old()
    JOBS[job.id] = job

    async def run() -> None:
        from fastapi import HTTPException

        from .manual_fetch import Cancelled
        from .uploads import PdfCancelled

        try:
            job.result = await work(job)
            job.state = "cancelled" if job.cancelled() else "done"
        except (Cancelled, PdfCancelled):
            job.state = "cancelled"
        except HTTPException as e:
            job.state, job.error = ("cancelled", None) if job.cancelled() else ("error", str(e.detail))
        except Exception:  # never leave a job "running" forever; the owner sees a plain message
            import logging

            logging.getLogger("ratchet.read_jobs").exception("read job failed")
            job.state, job.error = "error", "Something went wrong while reading. Please try again."
        finally:
            job.finished = time.monotonic()

    job.task = asyncio.get_running_loop().create_task(run())
    return job
