"""Settings → Backup and restore: Back up and Restore the whole server (D177)."""

from __future__ import annotations

import io
import json
import time
import zipfile

from conftest import ADMIN_PASSWORD, login_android, make_user, make_vehicle

def _jpeg() -> bytes:
    from PIL import Image

    buf = io.BytesIO()
    Image.new("RGB", (40, 30), (200, 50, 50)).save(buf, "JPEG")
    return buf.getvalue()


def _make_backup(c, h) -> bytes:
    r = c.post("/api/backup/jobs", headers=h)
    assert r.status_code == 202, r.text
    job = r.json()
    for _ in range(200):
        job = c.get(f"/api/backup/jobs/{job['id']}", headers=h).json()
        if job["state"] != "working":
            break
        time.sleep(0.05)
    assert job["state"] == "done", job
    r = c.get(f"/api/backup/jobs/{job['id']}/file", headers=h)
    assert r.status_code == 200
    assert "ratchet-wrench-backup-" in r.headers["content-disposition"] and ".rwbackup" in r.headers["content-disposition"]
    return r.content


def _restore(c, h, data: bytes):
    return c.post("/api/backup/restore", content=data, headers={**h, "Content-Type": "application/octet-stream"})


def test_backup_holds_database_and_files(client):
    h = login_android(client)
    v = make_vehicle(client, h, nickname="Daily")
    r = client.post("/api/attachments", headers=h, data={"vehicle_id": v["id"], "category": "photo"},
                    files={"file": ("p.jpg", _jpeg(), "image/jpeg")})
    assert r.status_code in (200, 201), r.text
    assert client.get("/api/backup", headers=h).json()["vehicles"] == 1
    data = _make_backup(client, h)
    z = zipfile.ZipFile(io.BytesIO(data))
    m = json.loads(z.read("manifest.json"))
    assert m["source"] == "server" and m["vehicles"] == 1 and m["users"] == 1 and m["files"] >= 1
    assert "db/ratchet-wrench.db" in z.namelist()
    assert any(n.startswith("files/") for n in z.namelist())


def test_restore_replaces_everything_and_keeps_old_data_aside(client, app_env):
    h = login_android(client)
    make_vehicle(client, h, nickname="Kept")
    data = _make_backup(client, h)
    make_vehicle(client, h, nickname="Added after the backup")
    assert len(client.get("/api/vehicles", headers=h).json()) == 2

    r = _restore(client, h, data)
    assert r.status_code == 200, r.text
    checked = r.json()
    assert checked["vehicles"] == 1 and checked["users"] == 1
    assert len(client.get("/api/vehicles", headers=h).json()) == 2   # checking changes nothing

    r = client.post(f"/api/backup/restore/{checked['id']}/apply", headers=h)
    assert r.status_code == 200, r.text
    # the backup's sign-ins came back with it; this phone's token was made before the backup, so it still works
    names = [v["nickname"] for v in client.get("/api/vehicles", headers=h).json()]
    assert names == ["Kept"]
    assert (app_env / "data" / "before-restore" / "ratchet-wrench.db").exists()
    # the admin can still sign in with the backup's password
    login_android(client, "admin", ADMIN_PASSWORD)


def test_restore_is_admin_only(client):
    h = login_android(client)
    other = make_user(client, h, "pat")
    assert client.get("/api/backup", headers=other).status_code == 403
    assert client.post("/api/backup/jobs", headers=other).status_code == 403
    assert _restore(client, other, b"x").status_code == 403


def test_phone_backup_is_refused_with_a_message(client):
    h = login_android(client)
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("manifest.json", json.dumps({"format": 1, "app": "Ratchet Wrench", "package": "com.ratchetwrench.app"}))
        z.writestr("db/ratchet-wrench.db", b"")
    r = _restore(client, h, buf.getvalue())
    assert r.status_code == 400 and "phone" in r.json()["detail"]


def test_bad_files_change_nothing(client):
    h = login_android(client)
    make_vehicle(client, h)
    assert _restore(client, h, b"not a zip").status_code == 400
    # a file that tries to write outside the data folder
    data = _make_backup(client, h)
    src = zipfile.ZipFile(io.BytesIO(data))
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        for n in src.namelist():
            z.writestr(n, src.read(n))
        z.writestr("files/../../evil.txt", b"x")
    r = _restore(client, h, buf.getvalue())
    assert r.status_code == 400 and "damaged" in r.json()["detail"]
    # a damaged database
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("manifest.json", src.read("manifest.json"))
        z.writestr("db/ratchet-wrench.db", b"SQLite format 3\x00" + b"\x00" * 100)
    assert _restore(client, h, buf.getvalue()).status_code == 400
    assert len(client.get("/api/vehicles", headers=h).json()) == 1


def test_cancel_and_discard(client):
    h = login_android(client)
    job = client.post("/api/backup/jobs", headers=h).json()
    assert client.delete(f"/api/backup/jobs/{job['id']}", headers=h).status_code == 200
    for _ in range(200):   # cancelled, or it had already finished
        if client.get(f"/api/backup/jobs/{job['id']}", headers=h).json().get("state", "gone") != "working":
            break
        time.sleep(0.05)
    data = _make_backup(client, h)
    checked = _restore(client, h, data).json()
    assert client.delete(f"/api/backup/restore/{checked['id']}", headers=h).status_code == 200
    assert client.post(f"/api/backup/restore/{checked['id']}/apply", headers=h).status_code == 404
