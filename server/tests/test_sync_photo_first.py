"""D178: a phone's vehicle with a photo reaches a new server even though the photo is sent after the vehicle."""

import io
import uuid

from PIL import Image

from conftest import login_android, make_user


def _png() -> bytes:
    buf = io.BytesIO()
    Image.new("RGB", (8, 8), "red").save(buf, "PNG")
    return buf.getvalue()


def test_vehicle_with_photo_not_yet_uploaded_is_accepted(client):
    phone = login_android(client)
    vid, pid, eid = (str(uuid.uuid4()) for _ in range(3))
    car = {"id": vid, "kind": "car", "make": "Honda", "model": "Civic", "photo_attachment_id": pid,
           "updated_at": "2026-12-01T10:00:00Z"}
    oil = {"id": eid, "vehicle_id": vid, "kind": "maintenance", "type_key": "oil_change", "date": "2026-11-01",
           "updated_at": "2026-12-01T10:00:00Z"}
    r = client.post("/api/sync", json={"vehicles": [car], "entries": [oil]}, headers=phone)
    assert r.status_code == 200, r.text
    res = r.json()["results"]
    assert [x["status"] for x in res["vehicles"]] == ["applied"], res
    assert [x["status"] for x in res["entries"]] == ["applied"], res
    assert res["vehicles"][0]["record"]["photo_attachment_id"] == pid

    # Then the photo goes up with the id the phone chose, and the link works.
    r = client.post("/api/attachments", headers=phone, data={"vehicle_id": vid, "category": "vehicle_photo", "id": pid},
                    files={"file": ("car.png", _png(), "image/png")})
    assert r.status_code == 201, r.text
    assert client.get(f"/api/vehicles/{vid}", headers=phone).json()["photo_attachment_id"] == pid
    assert client.get(f"/api/attachments/{pid}/thumb", headers=phone).status_code == 200


def test_someone_elses_photo_is_still_refused(client):
    admin = login_android(client)
    other = make_user(client, admin, "second")
    vid = str(uuid.uuid4())
    client.post("/api/sync", json={"vehicles": [{"id": vid, "kind": "car", "make": "Ford", "updated_at": "2026-12-01T10:00:00Z"}]},
                headers=admin)
    pid = str(uuid.uuid4())
    r = client.post("/api/attachments", headers=admin, data={"vehicle_id": vid, "category": "vehicle_photo", "id": pid},
                    files={"file": ("car.png", _png(), "image/png")})
    assert r.status_code == 201, r.text
    theirs = {"id": str(uuid.uuid4()), "kind": "car", "make": "Kia", "photo_attachment_id": pid, "updated_at": "2026-12-01T10:00:00Z"}
    r = client.post("/api/sync", json={"vehicles": [theirs]}, headers=other)
    assert r.json()["results"]["vehicles"][0]["status"] == "rejected"


def test_api_answers_say_which_web_app_runs(client):
    """D180: every API answer names the server's web app, so an open page knows when it runs old scripts."""
    tag = client.get("/api/health").headers.get("X-RW-Web")
    assert tag and len(tag) == 12
    assert f'/w/{tag}/js/' in client.get("/").text
