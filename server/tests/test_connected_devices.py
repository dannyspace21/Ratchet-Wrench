"""Settings > Connected devices (D171): list, rename and disconnect this account's phones and browsers."""

from conftest import login_android, login_web, make_user

PHONE = {"X-RW-Device": "Google Pixel 9 Pro", "X-RW-OS": "Android 16", "X-RW-App": "2.5.17"}


def test_phone_and_browser_are_listed_with_make_model_and_this_browser_first(client):
    phone = login_android(client)
    assert client.get("/api/sync", headers={**phone, **PHONE}).status_code == 200
    login_web(client)
    client.headers["User-Agent"] = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/140.0 Safari/537.36 Edg/140.0"
    devices = client.get("/api/auth/devices").json()
    assert [d["kind"] for d in devices] == ["browser", "phone"]
    me, pixel = devices
    assert me["current"] and me["name"] == "Edge on Windows"
    assert pixel["name"] == "Google Pixel 9 Pro" and pixel["os"] == "Android 16" and pixel["app_version"] == "2.5.17"
    assert pixel["last_ip"] and pixel["last_used_at"] and not pixel["current"]


def test_rename_and_back_to_make_and_model(client):
    phone = login_android(client)
    client.get("/api/sync", headers={**phone, **PHONE})
    login_web(client)
    pid = next(d["id"] for d in client.get("/api/auth/devices").json() if d["kind"] == "phone")
    r = client.patch(f"/api/auth/devices/{pid}", json={"name": "  Daniel's   Pixel "})
    assert r.status_code == 200 and r.json()["name"] == "Daniel's Pixel" and r.json()["renamed"]
    # The phone's own details don't overwrite the name.
    client.get("/api/sync", headers={**phone, **PHONE})
    assert client.patch(f"/api/auth/devices/{pid}", json={"name": ""}).json()["name"] == "Google Pixel 9 Pro"
    assert client.patch(f"/api/auth/devices/{pid}", json={"name": "x" * 41}).status_code == 422


def test_disconnect_signs_the_phone_out_but_not_this_browser(client):
    phone = login_android(client)
    client.get("/api/sync", headers={**phone, **PHONE})
    login_web(client)
    devices = client.get("/api/auth/devices").json()
    me = next(d for d in devices if d["current"])
    pid = next(d["id"] for d in devices if d["kind"] == "phone")
    assert client.delete(f"/api/auth/devices/{me['id']}").status_code == 400
    assert client.delete(f"/api/auth/devices/{pid}").status_code == 200
    assert client.get("/api/sync", headers=phone).status_code == 401
    assert [d["id"] for d in client.get("/api/auth/devices").json()] == [me["id"]]


def test_someone_elses_device_looks_missing(client):
    admin = login_android(client)
    other = make_user(client, admin, "second")
    theirs = client.get("/api/auth/devices", headers=other).json()[0]["id"]
    assert client.patch(f"/api/auth/devices/{theirs}", json={"name": "mine"}, headers=admin).status_code == 404
    assert client.delete(f"/api/auth/devices/{theirs}", headers=admin).status_code == 404


def test_device_text_is_kept_plain_and_short(client):
    phone = login_android(client)
    client.get("/api/sync", headers={**phone, "X-RW-Device": "<b>Evil</b>" + "y" * 200, "X-RW-OS": "Android 16"})
    d = client.get("/api/auth/devices", headers=phone).json()[0]
    assert "<" not in d["model"] and len(d["model"]) <= 96
