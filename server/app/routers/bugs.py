"""
routers/bugs.py — Settings → "Feedback & Support" from inside the app (web / desktop):
"Report a Bug" and "Suggest a Feature".

  GET  /api/bug-report        can reports be sent from here? (is the relay set up)
  POST /api/bug-report        file a bug report as an issue on the project's GitHub
                              (labels: bug, user-report; title "[Bug] …")
  POST /api/feature-request   file a feature suggestion the same way
                              (label: user-report; title "[Feature] …")

The person fills in a short form; the server sends it to the project's relay
(a Cloudflare Worker, relay/worker.js), which files the GitHub issue with a key
that only the Worker holds.  No GitHub key is in this server or any build.
Both kinds use the same 1-a-minute / 10-a-day limit and the same "@" defusing;
the relay checks the same limits again and picks the labels.
Nothing is sent unless the person presses Submit, and the form shows exactly
what will be sent.

Safety:
  * signed-in users only; at most 1 report a minute and 10 a day per user;
  * length limits on every field; "@" is defused so a report can't ping
    GitHub users; nothing about the user's vehicles or account is added.
"""

from __future__ import annotations

import hashlib
import json
import threading
import time
import urllib.error
import urllib.request
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import Field

from ..config import get_settings
from ..models import User
from ..schemas import Strict
from ..security import current_user

router = APIRouter(prefix="/api/bug-report", tags=["bug reports"])
feature_router = APIRouter(prefix="/api/feature-request", tags=["bug reports"])


_lock = threading.Lock()
_sent: dict[str, list[float]] = {}  # user id -> times of recent reports


class BugReportIn(Strict):
    summary: Annotated[str, Field(min_length=5, max_length=200)]
    what_happened: Annotated[str, Field(max_length=4000)] = ""
    steps: Annotated[str, Field(max_length=4000)] = ""
    expected: Annotated[str, Field(max_length=2000)] = ""
    details: Annotated[str, Field(max_length=4000)] = ""  # app/browser info the form showed


class FeatureRequestIn(Strict):
    title: Annotated[str, Field(min_length=5, max_length=200)]
    description: Annotated[str, Field(max_length=4000)] = ""
    problem: Annotated[str, Field(max_length=4000)] = ""   # optional: what problem it solves / what it would improve


def defuse(text: str) -> str:
    """No @mentions (they'd notify GitHub users) and no stray HTML comments."""
    return text.replace("@", "@​").replace("<!--", "&lt;!--")


def issue_body(r: BugReportIn, source: str) -> str:
    parts = [f"**Sent from:** {source}", "", "## What happened", defuse(r.what_happened or r.summary)]
    if r.steps:
        parts += ["", "## Steps to reproduce", defuse(r.steps)]
    if r.expected:
        parts += ["", "## What was expected", defuse(r.expected)]
    if r.details:
        parts += ["", "## Details (added by the app)", "```", r.details.replace("```", "'''"), "```"]
    parts += ["", "_Reported from inside Ratchet Wrench._"]
    return "\n".join(parts)


def feature_body(r: FeatureRequestIn, source: str) -> str:
    parts = [f"**Sent from:** {source}", "", "## Suggestion", defuse(r.description or r.title)]
    if r.problem:
        parts += ["", "## The problem or improvement it addresses", defuse(r.problem)]
    parts += ["", "_Suggested from inside Ratchet Wrench._"]
    return "\n".join(parts)


class RelayRefused(Exception):
    """The relay said no (e.g. its own rate limit); the message is for the person."""


def client_id(user_id: str) -> str:
    """A stable id for this user on this server, for the relay's per-person limit.
    It is a one-way hash: the relay never sees the account id."""
    return hashlib.sha256(f"ratchet-wrench-report:{get_settings().data_dir}:{user_id}".encode()).hexdigest()[:32]


def send_issue(relay: str, title: str, body: str, kind: str, client: str, timeout: float = 15.0) -> dict:
    """Send the report to the relay; returns {"number", "url"}.  Raises on failure."""
    if not relay.startswith("https://"):
        raise ValueError("The report relay must be an https address.")
    data = json.dumps({"title": title, "body": body, "kind": kind, "client": client}).encode()
    req = urllib.request.Request(relay, data=data, method="POST", headers={
        "Content-Type": "application/json", "Accept": "application/json", "User-Agent": "RatchetWrench-bug-report"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:  # noqa: S310  # nosemgrep  (https only, checked above)
            out = json.loads(resp.read().decode())
    except urllib.error.HTTPError as exc:
        if exc.code == 429:
            try:
                msg = json.loads(exc.read().decode()).get("error")
            except (ValueError, AttributeError):
                msg = None
            raise RelayRefused(msg or "Please wait a minute before sending another report.") from exc
        raise
    return {"number": out.get("number"), "url": out.get("url")}


def _allow(user_id: str) -> bool:
    now = time.time()
    with _lock:
        recent = [t for t in _sent.get(user_id, []) if now - t < 86400]
        if (recent and now - recent[-1] < 60) or len(recent) >= 10:
            _sent[user_id] = recent
            return False
        recent.append(now)
        _sent[user_id] = recent
        return True


@router.get("")
def status_(_: User = Depends(current_user)) -> dict:
    s = get_settings()
    return {"enabled": bool(s.report_relay_url), "repo": s.issue_repo}


@router.post("")
def report(body: BugReportIn, user: User = Depends(current_user)) -> dict:
    s = get_settings()
    if not s.report_relay_url:
        raise HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "Bug reports can't be sent from here yet.")
    if not _allow(user.id):
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, "Please wait a minute before sending another report.")
    title = "[Bug] " + body.summary.replace("\n", " ")[:120]
    try:
        return send_issue(s.report_relay_url, defuse(title), issue_body(body, "web / desktop app"), "bug", client_id(user.id))
    except RelayRefused as exc:
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, str(exc)) from exc
    except (urllib.error.URLError, TimeoutError, ValueError) as exc:
        raise HTTPException(status.HTTP_502_BAD_GATEWAY, "Couldn't send it right now. Please try again later.") from exc


@feature_router.post("")
def suggest(body: FeatureRequestIn, user: User = Depends(current_user)) -> dict:
    s = get_settings()
    if not s.report_relay_url:
        raise HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "Suggestions can't be sent from here yet.")
    if not _allow(user.id):
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, "Please wait a minute before sending another one.")
    title = "[Feature] " + body.title.replace("\n", " ")[:120]
    try:
        return send_issue(s.report_relay_url, defuse(title), feature_body(body, "web / desktop app"), "feature", client_id(user.id))
    except RelayRefused as exc:
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, str(exc)) from exc
    except (urllib.error.URLError, TimeoutError, ValueError) as exc:
        raise HTTPException(status.HTTP_502_BAD_GATEWAY, "Couldn't send it right now. Please try again later.") from exc
