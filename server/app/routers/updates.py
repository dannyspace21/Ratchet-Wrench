"""
routers/updates.py — Settings → Updates on the Docker version (administrators only).

  GET  /api/updates   this server's version, whether one-click updates work here, and how the last update went
  POST /api/updates   check for a new version and, if there is one, install it

The work is done by the small updater container next to this one (app/updater.py): it is the only part that can
reach Docker, so this container keeps all its hardening.  This router only passes the request on, with the shared
key the updater left in a read-only volume.  While the update runs this server restarts; the web page keeps asking
GET /api/updates and reloads itself when the new version answers.
"""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request

from fastapi import APIRouter, Depends, HTTPException, status

from .._version import VERSION
from ..config import get_settings
from ..models import User
from ..security import admin_user

router = APIRouter(prefix="/api/updates", tags=["updates"])

# Never route the private Docker-network call through a proxy set for the internet.
_opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def _key() -> str:
    try:
        return get_settings().updater_key_file.read_text(encoding="ascii").strip()
    except OSError:
        return ""


def _in_docker() -> bool:
    return os.path.exists("/.dockerenv")


def _call(method: str, path: str, key: str) -> dict:
    req = urllib.request.Request(get_settings().updater_url + path, method=method,
                                 headers={"Authorization": f"Bearer {key}"}, data=b"" if method == "POST" else None)
    with _opener.open(req, timeout=5) as r:
        return json.loads(r.read())


@router.get("")
def update_status(_admin: User = Depends(admin_user)) -> dict:
    key = _key()
    out = {"version": VERSION, "docker": _in_docker(), "available": bool(key)}
    if not key:
        return out
    try:
        out.update(_call("GET", "/status", key))
        out["reachable"] = True
    except (OSError, ValueError):
        out["reachable"] = False
    return out


@router.post("")
def start_update(_admin: User = Depends(admin_user)) -> dict:
    key = _key()
    if not key:
        raise HTTPException(status.HTTP_409_CONFLICT,
                            "One-click updates aren't set up here. Update with: docker compose pull, then docker compose up -d.")
    try:
        result = _call("POST", "/update", key)
    except urllib.error.HTTPError as exc:
        raise HTTPException(status.HTTP_502_BAD_GATEWAY, f"The updater refused the request ({exc.code}).") from None
    except (OSError, ValueError):
        raise HTTPException(status.HTTP_502_BAD_GATEWAY,
                            "The updater isn't running. Start it with: docker compose up -d") from None
    return {"version": VERSION, "docker": True, "available": True, "reachable": True, **result}
