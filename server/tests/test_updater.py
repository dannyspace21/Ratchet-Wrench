"""
One-click Docker updates (D152): the updater container's logic against a pretend Docker, and the app's
/api/updates passing requests on to it.
"""

from __future__ import annotations

import json
import threading
from http.server import ThreadingHTTPServer

import pytest

from app import updater as U

OLD_IMG = "sha256:old"
NEW_IMG = "sha256:new"
REF = "ghcr.io/dannyspace21/ratchet-wrench:latest"


def image(iid, version):
    return {"Id": iid, "Config": {"Env": ["PATH=/usr/bin", "RW_DATA_DIR=/data"], "User": "10001:10001",
                                  "Cmd": ["uvicorn", "app.main:app"], "Labels": {U.VERSION_LABEL: version}}}


def app_container():
    return {
        "Id": "abc123def4567890", "Name": "/ratchet-wrench", "Image": OLD_IMG,
        "Config": {"Image": REF, "Hostname": "abc123def456", "User": "10001:10001", "Cmd": ["uvicorn", "app.main:app"],
                   "Env": ["PATH=/usr/bin", "RW_DATA_DIR=/data", "RW_COOKIE_SECURE=false"],
                   "Labels": {U.VERSION_LABEL: "2.5.4", "com.docker.compose.service": "ratchet-wrench"}},
        "HostConfig": {"NetworkMode": "ratchet-wrench_default", "ReadonlyRootfs": True, "CapDrop": ["ALL"],
                       "PortBindings": {"8000/tcp": [{"HostPort": "8000"}]},
                       "Mounts": [{"Type": "volume", "Source": "ratchet-wrench_ratchet-data", "Target": "/data"}]},
        "NetworkSettings": {"Networks": {"ratchet-wrench_default": {"Aliases": ["ratchet-wrench", "abc123def456"]},
                                         "extra": {"Aliases": None}}},
        "State": {"Status": "running", "Running": True},
    }


class FakeDocker:
    def __init__(self, newest=NEW_IMG, new_starts=True, pull_error=None):
        self.containers = {"ratchet-wrench": app_container()}
        self.images = {OLD_IMG: image(OLD_IMG, "2.5.4"), REF: image(OLD_IMG, "2.5.4")}
        self.newest, self.new_starts, self.pull_error = newest, new_starts, pull_error
        self.calls: list[tuple] = []
        self.created: list[dict] = []

    def _find(self, key):
        for name, c in self.containers.items():
            if key in (name, c["Id"]):
                return name, c
        return None, None

    def container(self, key):
        return self._find(key)[1]

    def image(self, ref):
        return self.images.get(ref)

    def pull(self, ref):
        self.calls.append(("pull", ref))
        if self.pull_error:
            raise U.DockerError(self.pull_error, 404)
        if self.newest == NEW_IMG:
            self.images[NEW_IMG] = self.images[REF] = image(NEW_IMG, "2.5.5")

    def post(self, path, body=None, query=None, timeout=60):
        self.calls.append(("post", path, query))
        if path == "/containers/create":
            cid = f"new{len(self.created)}"
            self.created.append(body)
            self.containers[query["name"]] = {"Id": cid, "Image": self.images[body["Image"]]["Id"], "Config": body,
                                              "State": {"Status": "created"}}
            return {"Id": cid}
        cid = path.split("/")[2]
        name, c = self._find(cid)
        if path.endswith("/rename"):
            self.containers[query["name"]] = self.containers.pop(name)
        elif path.endswith("/stop"):
            c["State"] = {"Status": "exited", "ExitCode": 0}
        elif path.endswith("/start"):
            ok = c["Image"] == OLD_IMG or self.new_starts
            c["State"] = {"Status": "running", "Running": True, "Health": {"Status": "healthy"}} if ok \
                else {"Status": "exited", "ExitCode": 3}
        return {}

    def remove_container(self, cid):
        self.calls.append(("rm", cid))
        name, _ = self._find(cid)
        if name:
            del self.containers[name]

    def remove_image(self, iid):
        self.calls.append(("rmi", iid))


def run(fake):
    u = U.Updater(docker=fake, health=lambda: False, sleep=lambda s: None)
    u.update()
    return u


def test_split_ref():
    assert U.split_ref("ghcr.io/a/b:2.5.4") == ("ghcr.io/a/b", "2.5.4")
    assert U.split_ref("ghcr.io/a/b") == ("ghcr.io/a/b", "latest")
    assert U.split_ref("localhost:5000/rw") == ("localhost:5000/rw", "latest")
    with pytest.raises(ValueError):
        U.split_ref("ghcr.io/a/b@sha256:1234")


def test_same_image_is_up_to_date():
    fake = FakeDocker(newest=OLD_IMG)
    u = run(fake)
    assert u.status["state"] == "up_to_date"
    assert u.status["message"] == "You have the latest version (2.5.4)."
    assert not fake.created and fake.containers["ratchet-wrench"]["Id"] == "abc123def4567890"


def test_new_image_replaces_the_app_and_keeps_its_settings():
    fake = FakeDocker()
    u = run(fake)
    assert u.status["state"] == "done", u.status
    assert u.status["message"] == "Updated to version 2.5.5."
    body = fake.created[0]
    assert body["Image"] == REF
    # compose settings kept, the old image's own defaults dropped
    assert body["Env"] == ["RW_COOKIE_SECURE=false"]
    assert body["Labels"] == {"com.docker.compose.service": "ratchet-wrench"}
    assert "Cmd" not in body and "User" not in body and "Hostname" not in body
    assert body["HostConfig"]["Mounts"][0]["Source"] == "ratchet-wrench_ratchet-data"
    assert body["HostConfig"]["PortBindings"] == {"8000/tcp": [{"HostPort": "8000"}]}
    assert body["NetworkingConfig"] == {"EndpointsConfig": {"ratchet-wrench_default": {"Aliases": ["ratchet-wrench"]}}}
    assert ("post", "/networks/extra/connect", None) in fake.calls
    # the new container has the app's name; the old one is gone
    assert fake.containers["ratchet-wrench"]["Id"] == "new0"
    assert "ratchet-wrench-previous" not in fake.containers
    assert ("rm", "abc123def4567890") in fake.calls


def test_a_new_version_that_doesnt_start_is_rolled_back():
    fake = FakeDocker(new_starts=False)
    u = run(fake)
    assert u.status["state"] == "error"
    assert "previous version is running again" in u.status["message"]
    assert "exit code 3" in u.status["message"]
    app = fake.containers["ratchet-wrench"]
    assert app["Id"] == "abc123def4567890" and app["State"]["Running"]
    assert ("rm", "new0") in fake.calls


def test_download_failure_says_what_to_do():
    fake = FakeDocker(pull_error="manifest unknown")
    u = run(fake)
    assert u.status["state"] == "error"
    assert "Couldn't download" in u.status["message"]
    assert not fake.created


def test_pinned_digest_cant_update_itself():
    fake = FakeDocker()
    fake.containers["ratchet-wrench"]["Config"]["Image"] = "ghcr.io/x/y@sha256:abcd"
    u = run(fake)
    assert u.status["state"] == "error" and "pinned" in u.status["message"]
    assert not [c for c in fake.calls if c[0] == "pull"]


def test_updater_moves_itself_to_the_new_image():
    fake = FakeDocker()
    me = app_container()
    me.update(Id="upd111222333", Name="/ratchet-wrench-updater")
    me["Config"] = {**me["Config"], "Env": me["Config"]["Env"] + [f"{U.REPLACE_ENV}=gone"], "User": "0:0"}
    fake.containers["ratchet-wrench-updater"] = me
    u = U.Updater(docker=fake, health=lambda: False, sleep=lambda s: None)
    u.replace_self(image(NEW_IMG, "2.5.5"), OLD_IMG)
    nxt = fake.containers["ratchet-wrench-updater-next"]
    assert f"{U.REPLACE_ENV}=upd111222333" in nxt["Config"]["Env"]
    assert f"{U.REPLACE_ENV}=gone" not in nxt["Config"]["Env"]
    assert nxt["Config"]["User"] == "0:0"


def test_start_runs_once_at_a_time():
    fake = FakeDocker()
    u = U.Updater(docker=fake, health=lambda: False, sleep=lambda s: None)
    u.status = {"state": "downloading", "message": "Downloading…"}
    assert u.start()["state"] == "downloading"


# --- the updater's private web service and the app's /api/updates ---------------------------------------------

@pytest.fixture()
def updater_service(tmp_path):
    key = U.new_key(str(tmp_path / "updater.key"))
    assert (tmp_path / "updater.key").read_text() == key
    assert (tmp_path / "updater.key").stat().st_mode & 0o777 == 0o600
    u = U.Updater(docker=FakeDocker(newest=OLD_IMG), health=lambda: False, sleep=lambda s: None)
    srv = ThreadingHTTPServer(("127.0.0.1", 0), U.make_handler(u, key))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{srv.server_address[1]}", tmp_path / "updater.key", u
    srv.shutdown()


def test_updater_service_needs_the_key(updater_service):
    import urllib.error
    import urllib.request
    url, _, _ = updater_service
    assert json.loads(urllib.request.urlopen(url + "/health").read()) == {"ok": True}
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(urllib.request.Request(url + "/update", data=b"", headers={"Authorization": "Bearer wrong"}))
    assert e.value.code == 401


def test_api_updates_without_updater(client, admin):
    r = client.get("/api/updates", headers=admin)
    assert r.status_code == 200
    assert r.json()["available"] is False
    assert client.post("/api/updates", headers=admin).status_code == 409


def test_api_updates_is_for_administrators(client, admin):
    from conftest import make_user
    user = make_user(client, admin, "someone")
    assert client.get("/api/updates", headers=user).status_code == 403
    assert client.post("/api/updates", headers=user).status_code == 403


def test_api_updates_through_the_updater(client, admin, updater_service, monkeypatch):
    from app import config
    url, key_file, _ = updater_service
    monkeypatch.setenv("RW_UPDATER_URL", url)
    monkeypatch.setenv("RW_UPDATER_KEY_FILE", str(key_file))
    config.get_settings.cache_clear()
    r = client.get("/api/updates", headers=admin)
    assert r.json()["available"] is True and r.json()["reachable"] is True and r.json()["state"] == "idle"
    r = client.post("/api/updates", headers=admin)
    assert r.status_code == 200, r.text
    assert r.json()["state"] in ("checking", "downloading", "up_to_date")
    for _ in range(50):
        s = client.get("/api/updates", headers=admin).json()
        if s["state"] == "up_to_date":
            break
        threading.Event().wait(0.05)
    assert s["state"] == "up_to_date"
    assert s["message"] == "You have the latest version (2.5.4)."


def test_api_updates_when_updater_is_down(client, admin, tmp_path, monkeypatch):
    from app import config
    (tmp_path / "k").write_text("x" * 43)
    monkeypatch.setenv("RW_UPDATER_URL", "http://127.0.0.1:9")
    monkeypatch.setenv("RW_UPDATER_KEY_FILE", str(tmp_path / "k"))
    config.get_settings.cache_clear()
    assert client.get("/api/updates", headers=admin).json()["reachable"] is False
    r = client.post("/api/updates", headers=admin)
    assert r.status_code == 502 and "isn't running" in r.json()["detail"]


def test_no_new_job_while_the_updater_hands_over():
    fake = FakeDocker()
    u = U.Updater(docker=fake, health=lambda: False, sleep=lambda s: None)
    u.status = {"state": "done", "message": "Updated to version 2.5.5."}
    u.handing_off = True
    r = u.start()
    assert r["state"] == "error" and "Try again in a few seconds" in r["message"]
    # nothing to hand over (no updater container found): it accepts work again
    u.replace_self(image(NEW_IMG, "2.5.5"), OLD_IMG)
    assert u.handing_off is False
