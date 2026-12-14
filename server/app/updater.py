"""
updater.py — the one-click updater for the Docker version (Settings → Updates).

Runs as its own small container next to the app ("ratchet-wrench-updater" in docker-compose.yml), started from the
same image with `python -m app.updater`.  It is the only part that can reach Docker, so the app container itself keeps
all of its hardening (no Docker access, read-only, not root).

When an administrator presses "Check for updates", the app asks this service to:
  1. download the newest image for the tag the app runs (normally ...:latest),
  2. stop there if it's the same image ("You have the latest version"),
  3. otherwise replace the app container with one from the new image, keeping every setting, volume, port and
     network it had, and wait until the new version answers /api/health,
  4. if the new version doesn't start, put the previous container back and say so,
  5. finally replace itself with the new image too, and delete the old images so they don't fill the disk.

This is exactly what `docker compose pull && docker compose up -d` does by hand; your data volume is never touched.

Safety:
  * listens only on the private Docker network between the two containers (no port is published);
  * every request but /health needs a random key, made at every start, that this service writes to a volume
    where only the app's user can read it;
  * only ever touches the two containers it is named for (RW_UPDATE_TARGET and its own).

Standard library only, so it can't break when the app's own packages change.
"""

from __future__ import annotations

import http.client
import json
import logging
import os
import secrets
import signal
import socket
import sys
import threading
import time
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

log = logging.getLogger("rw.updater")

SOCKET = os.environ.get("RW_DOCKER_SOCKET", "/var/run/docker.sock")
TARGET = os.environ.get("RW_UPDATE_TARGET", "ratchet-wrench")              # the app container's name
SELF_NAME = os.environ.get("RW_UPDATER_NAME", "ratchet-wrench-updater")   # this container's name
KEY_FILE = os.environ.get("RW_UPDATER_KEY_FILE", "/key/updater.key")
PORT = int(os.environ.get("RW_UPDATER_PORT", "8100"))
APP_UID = int(os.environ.get("RW_APP_UID", "10001"))                     # the app container's user (owns the key)
APP_PORT = 8000
START_WAIT_SECONDS = int(os.environ.get("RW_UPDATE_START_WAIT", "180"))
REPLACE_ENV = "RW_UPDATER_REPLACE"      # set only on a freshly made copy of the updater: the old copy to remove
VERSION_LABEL = "org.opencontainers.image.version"


class DockerError(Exception):
    def __init__(self, message: str, status: int = 0):
        super().__init__(message)
        self.status = status


class _UnixConnection(http.client.HTTPConnection):
    def __init__(self, path: str, timeout: float):
        super().__init__("localhost", timeout=timeout)
        self._path = path

    def connect(self) -> None:
        s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        s.settimeout(self.timeout)
        s.connect(self._path)
        self.sock = s


class Docker:
    """The few Docker Engine API calls the updater needs, over the local socket."""

    def __init__(self, path: str = SOCKET):
        self.path = path

    def call(self, method: str, path: str, body: dict | None = None, query: dict | None = None,
             timeout: float = 60) -> bytes:
        if query:
            path += "?" + urllib.parse.urlencode(query)
        conn = _UnixConnection(self.path, timeout)
        try:
            data = json.dumps(body).encode() if body is not None else None
            conn.request(method, path, body=data, headers={"Content-Type": "application/json"} if data else {})
            resp = conn.getresponse()
            raw = resp.read()
        except OSError as exc:
            raise DockerError(f"Couldn't talk to Docker ({exc}).") from None
        finally:
            conn.close()
        if resp.status >= 400:
            try:
                msg = json.loads(raw).get("message") or raw.decode(errors="replace")
            except ValueError:
                msg = raw.decode(errors="replace")
            raise DockerError(msg.strip(), resp.status)
        return raw

    def get(self, path: str) -> dict:
        return json.loads(self.call("GET", path))

    def post(self, path: str, body: dict | None = None, query: dict | None = None, timeout: float = 60) -> dict:
        raw = self.call("POST", path, body, query, timeout)
        return json.loads(raw) if raw.strip() else {}

    def container(self, name: str) -> dict | None:
        try:
            return self.get(f"/containers/{urllib.parse.quote(name)}/json")
        except DockerError as exc:
            if exc.status == 404:
                return None
            raise

    def image(self, ref: str) -> dict | None:
        try:
            return self.get(f"/images/{urllib.parse.quote(ref, safe='')}/json")
        except DockerError as exc:
            if exc.status == 404:
                return None
            raise

    def pull(self, ref: str) -> None:
        repo, tag = split_ref(ref)
        # The answer is a stream of progress lines; a failure arrives as a line with "error" in it.
        raw = self.call("POST", "/images/create", query={"fromImage": repo, "tag": tag}, timeout=900)
        for line in raw.decode(errors="replace").splitlines():
            try:
                item = json.loads(line)
            except ValueError:
                continue
            if isinstance(item, dict) and item.get("error"):
                raise DockerError(str(item["error"]).strip())

    def remove_container(self, cid: str) -> None:
        try:
            self.call("DELETE", f"/containers/{cid}", query={"force": "1"})
        except DockerError as exc:
            if exc.status != 404:
                raise

    def remove_image(self, image_id: str) -> None:
        """Delete an image nobody uses any more; quietly keep it if something still does."""
        try:
            self.call("DELETE", f"/images/{image_id}")
        except DockerError as exc:
            log.info("Kept old image %s (%s)", image_id[:19], exc)


def split_ref(ref: str) -> tuple[str, str]:
    """"ghcr.io/x/y:2.5.4" -> ("ghcr.io/x/y", "2.5.4"); no tag means latest.  A registry port is not a tag."""
    if "@" in ref:
        raise ValueError("pinned to a digest")
    last = ref.rsplit("/", 1)[-1]
    if ":" in last:
        repo, tag = ref.rsplit(":", 1)
        return repo, tag
    return ref, "latest"


def image_version(image: dict | None) -> str:
    return (((image or {}).get("Config") or {}).get("Labels") or {}).get(VERSION_LABEL) or ""


def create_body(container: dict, old_image: dict | None, new_ref: str, extra_env: list[str] | None = None) -> dict:
    """The settings for a copy of `container` on the new image.

    Anything the container only had because the OLD image said so (its environment defaults, labels such as the
    version, start command, health check) is left out, so the new image's own values apply — exactly as if Docker
    Compose had created it.  Everything set in docker-compose.yml is kept."""
    cfg = dict(container.get("Config") or {})
    image_cfg = (old_image or {}).get("Config") or {}
    cfg["Image"] = new_ref
    image_env = set(image_cfg.get("Env") or [])
    env = [e for e in cfg.get("Env") or [] if e not in image_env and not e.startswith(REPLACE_ENV + "=")]
    cfg["Env"] = env + list(extra_env or [])
    image_labels = image_cfg.get("Labels") or {}
    cfg["Labels"] = {k: v for k, v in (cfg.get("Labels") or {}).items() if image_labels.get(k) != v}
    for key in ("Cmd", "Entrypoint", "Healthcheck", "WorkingDir", "User", "ExposedPorts", "Volumes", "StopSignal", "Shell"):
        if key in cfg and cfg.get(key) == image_cfg.get(key):
            cfg.pop(key)
    if cfg.get("Hostname") and container.get("Id", "").startswith(cfg["Hostname"]):
        cfg.pop("Hostname")      # Docker's automatic hostname (the old container's id)
    cfg.pop("MacAddress", None)  # old, unsupported spelling of a network setting
    host = dict(container.get("HostConfig") or {})
    networks = ((container.get("NetworkSettings") or {}).get("Networks") or {})
    primary = host.get("NetworkMode") if host.get("NetworkMode") in networks else next(iter(networks), None)
    body = dict(cfg)
    body["HostConfig"] = host
    if primary:
        body["NetworkingConfig"] = {"EndpointsConfig": {primary: endpoint(container, networks[primary])}}
    return body


def endpoint(container: dict, net: dict) -> dict:
    cid = container.get("Id", "")
    aliases = [a for a in (net.get("Aliases") or []) if not cid.startswith(a)]
    out: dict = {}
    if aliases:
        out["Aliases"] = aliases
    for key in ("IPAMConfig", "Links", "DriverOpts"):
        if net.get(key):
            out[key] = net[key]
    return out


def other_networks(container: dict, body: dict) -> dict:
    networks = ((container.get("NetworkSettings") or {}).get("Networks") or {})
    first = set((body.get("NetworkingConfig") or {}).get("EndpointsConfig") or {})
    return {name: endpoint(container, net) for name, net in networks.items() if name not in first}


def create_copy(docker: Docker, container: dict, old_image: dict | None, new_ref: str, name: str,
                extra_env: list[str] | None = None) -> str:
    body = create_body(container, old_image, new_ref, extra_env)
    new_id = docker.post("/containers/create", body, {"name": name})["Id"]
    try:
        for net, ep in other_networks(container, body).items():
            docker.post(f"/networks/{urllib.parse.quote(net)}/connect", {"Container": new_id, "EndpointConfig": ep})
    except DockerError:
        docker.remove_container(new_id)
        raise
    return new_id


# ---------------------------------------------------------------------------
# The update itself
# ---------------------------------------------------------------------------

class Updater:
    def __init__(self, docker: Docker | None = None, health=None, sleep=time.sleep):
        self.docker = docker or Docker()
        self.health = health or app_answers
        self.sleep = sleep
        self.lock = threading.Lock()
        self.status: dict = {"state": "idle", "message": ""}
        self.handing_off = False   # this copy is being replaced by one on the new image

    def _set(self, state: str, message: str, **extra) -> None:
        with self.lock:
            self.status = {**self.status, "state": state, "message": message, **extra}
        log.info("%s: %s", state, message)

    def snapshot(self) -> dict:
        with self.lock:
            return dict(self.status)

    def start(self) -> dict:
        """Begin a check-and-update in the background (once at a time)."""
        with self.lock:
            if self.status["state"] in ("checking", "downloading", "installing", "restarting"):
                return dict(self.status)
            if self.handing_off:
                return {**self.status, "state": "error",
                        "message": "The updater is finishing the last update. Try again in a few seconds."}
            self.status = {"state": "checking", "message": "Checking for a new version…", "started_at": time.time()}
        threading.Thread(target=self.run, name="update", daemon=True).start()
        return self.snapshot()

    def run(self) -> None:
        try:
            self.update()
        except Exception as exc:  # every failure must reach the person as a message
            log.exception("Update failed")
            self._set("error", f"The update didn't finish: {exc}")

    def update(self) -> None:
        d = self.docker
        app = d.container(TARGET)
        if app is None:
            self._set("error", f"Couldn't find the app's container ({TARGET}).")
            return
        ref = app["Config"]["Image"]
        old_image = d.image(app["Image"])
        current = image_version(old_image)
        self._set("checking", "Checking for a new version…", current_version=current)
        try:
            split_ref(ref)
        except ValueError:
            self._set("error", "This copy is pinned to one exact image, so it can't update itself. "
                               "Remove RW_IMAGE from the .env file to follow new releases.")
            return
        self._set("downloading", "Downloading the newest version…")
        try:
            d.pull(ref)
        except DockerError as exc:
            if "/" not in ref.split(":")[0] or exc.status == 404 or "not found" in str(exc).lower() \
                    or "denied" in str(exc).lower() or "does not exist" in str(exc).lower():
                self._set("error", "Couldn't download a new version. If you built Ratchet Wrench from its source code, "
                                   "update with: git pull, then docker compose up -d --build. "
                                   f"(Docker said: {exc})")
            else:
                self._set("error", f"Couldn't download the new version. Check this computer's internet connection "
                                   f"and try again. (Docker said: {exc})")
            return
        new_image = d.image(ref)
        if new_image is None or new_image["Id"] == app["Image"]:
            self._set("up_to_date", f"You have the latest version{(' (' + current + ')') if current else ''}.",
                      new_version=current, finished_at=time.time())
            return
        new_version = image_version(new_image)
        self._set("installing", f"Installing version {new_version or 'update'}…", new_version=new_version)
        self.replace_app(app, old_image, ref, new_version)
        if self.status["state"] != "done":
            return
        # The app runs the new version.  Now this updater moves to the new image too (a second or two later, so the
        # page sees "done" first), and the old images are removed.
        with self.lock:
            self.handing_off = True
        threading.Thread(target=self.replace_self, args=(new_image, app["Image"]), daemon=True).start()

    def replace_app(self, app: dict, old_image: dict | None, ref: str, new_version: str) -> None:
        d = self.docker
        old_id = app["Id"]
        backup = f"{TARGET}-previous"
        leftover = d.container(backup)
        if leftover is not None and leftover["Id"] != old_id:
            d.remove_container(leftover["Id"])
        d.post(f"/containers/{old_id}/rename", query={"name": backup})
        try:
            new_id = create_copy(d, app, old_image, ref, TARGET)
        except DockerError:
            d.post(f"/containers/{old_id}/rename", query={"name": TARGET})
            raise
        self._set("restarting", "Restarting Ratchet Wrench with the new version…")
        try:
            d.post(f"/containers/{old_id}/stop", query={"t": "30"}, timeout=90)
        except DockerError:
            d.remove_container(new_id)
            d.post(f"/containers/{old_id}/rename", query={"name": TARGET})
            raise
        ok, why = False, "it didn't start"
        try:
            d.post(f"/containers/{new_id}/start")
            ok, why = self.wait_started(new_id)
        except DockerError as exc:
            why = str(exc)
        if ok:
            d.remove_container(old_id)
            self._set("done", f"Updated to version {new_version}." if new_version else "Updated.", finished_at=time.time())
            return
        # Put the previous version back exactly as it was.
        log.error("New version failed (%s); restoring the previous one", why)
        d.remove_container(new_id)
        d.post(f"/containers/{old_id}/rename", query={"name": TARGET})
        d.post(f"/containers/{old_id}/start")
        self._set("error", f"The new version didn't start ({why}), so the previous version is running again. "
                           "Nothing was lost. Please report this with Settings → Report a Bug.", finished_at=time.time())

    def wait_started(self, cid: str) -> tuple[bool, str]:
        deadline = time.monotonic() + START_WAIT_SECONDS
        while time.monotonic() < deadline:
            c = self.docker.container(cid) or {}
            state = c.get("State") or {}
            if state.get("Status") in ("exited", "dead", "restarting") or state.get("Restarting"):
                return False, f"it stopped with exit code {state.get('ExitCode')}"
            if (state.get("Health") or {}).get("Status") == "unhealthy":
                return False, "Docker reports it unhealthy"
            if (state.get("Health") or {}).get("Status") == "healthy" or self.health():
                return True, ""
            self.sleep(2)
        return False, f"it didn't answer within {START_WAIT_SECONDS} seconds"

    def replace_self(self, new_image: dict, old_app_image: str) -> None:
        d = self.docker
        handed_over = False
        self.sleep(3)
        try:
            me = d.container(SELF_NAME)
            if me is None or me["Image"] == new_image["Id"]:
                d.remove_image(old_app_image)
                return
            ref = me["Config"]["Image"]
            nxt = d.container(SELF_NAME + "-next")
            if nxt is not None:
                d.remove_container(nxt["Id"])
            new_id = create_copy(d, me, d.image(me["Image"]), ref, SELF_NAME + "-next",
                                 extra_env=[f"{REPLACE_ENV}={me['Id']}"])
            d.post(f"/containers/{new_id}/start")
            handed_over = True
            log.info("Started the new updater; it will take over and remove this one")
        except Exception:  # the app is already updated; the updater just stays on its old image
            log.exception("Couldn't move the updater to the new version")
        finally:
            if not handed_over:
                with self.lock:
                    self.handing_off = False


def take_over(docker: Docker) -> None:
    """A new copy of the updater: remove the copy that started us, take its name, and delete old images."""
    old_id = os.environ.get(REPLACE_ENV, "")
    if not old_id:
        return
    try:
        old = docker.container(old_id)
        if old is not None:
            docker.post(f"/containers/{old_id}/stop", query={"t": "10"}, timeout=60)
            docker.remove_container(old_id)
            docker.remove_image(old["Image"])
        me = docker.container(SELF_NAME + "-next")
        if me is not None and docker.container(SELF_NAME) is None:
            docker.post(f"/containers/{me['Id']}/rename", query={"name": SELF_NAME})
        log.info("Took over as %s", SELF_NAME)
    except Exception:
        log.exception("Couldn't take over from the previous updater")


def app_answers() -> bool:
    """Does the (new) app answer /api/health on the private network?"""
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(f"http://{TARGET}:{APP_PORT}/api/health", timeout=3) as r:
            return r.status == 200
    except OSError:
        return False


# ---------------------------------------------------------------------------
# The small private web service the app talks to
# ---------------------------------------------------------------------------

def new_key(path: str = KEY_FILE) -> str:
    """A fresh shared key at every start, written into the volume both containers mount (the app's copy is
    read-only and the app reads the file on every request).  The file belongs to the app's user and only it can
    read it (0600); the updater never reads it back, it keeps its copy in memory."""
    key = secrets.token_urlsafe(32)
    tmp = path + ".tmp"
    if os.path.lexists(tmp):
        os.unlink(tmp)
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        if APP_UID >= 0 and os.geteuid() == 0:
            os.fchown(fd, APP_UID, -1)   # needs only CAP_CHOWN (docker-compose.yml)
        os.write(fd, key.encode("ascii"))
    finally:
        os.close(fd)
    os.replace(tmp, path)
    return key


def make_handler(updater: Updater, key: str):
    class Handler(BaseHTTPRequestHandler):
        server_version = "rw-updater"
        sys_version = ""

        def log_message(self, fmt, *args):  # quieter than the default
            log.debug(fmt, *args)

        def _send(self, code: int, body: dict) -> None:
            data = json.dumps(body).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _authorized(self) -> bool:
            given = self.headers.get("Authorization", "")
            return secrets.compare_digest(given.encode(), f"Bearer {key}".encode())

        def do_GET(self):
            if self.path == "/health":
                return self._send(200, {"ok": True})
            if not self._authorized():
                return self._send(401, {"detail": "Not allowed."})
            if self.path == "/status":
                return self._send(200, updater.snapshot())
            return self._send(404, {"detail": "Not found."})

        def do_POST(self):
            if not self._authorized():
                return self._send(401, {"detail": "Not allowed."})
            if self.path == "/update":
                return self._send(202, updater.start())
            return self._send(404, {"detail": "Not found."})

    return Handler


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s updater %(levelname)s %(message)s")
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))   # stop at once when Docker asks (we run as process 1)
    docker = Docker()
    take_over(docker)
    key = new_key()
    updater = Updater(docker)
    server = ThreadingHTTPServer(("0.0.0.0", PORT), make_handler(updater, key))  # private Docker network only
    log.info("Ready on port %s; updates %s", PORT, TARGET)
    server.serve_forever()


if __name__ == "__main__":
    main()
