# Ratchet Wrench with Docker (Mac, Linux, home server)

Docker is how Ratchet Wrench runs on **Linux, Mac and a home server**. (There is
no Mac or Linux desktop app any more — Docker does the same job and updates with
one command. Windows still has the desktop app, see [DESKTOP.md](DESKTOP.md).)

Every release publishes the server as a ready-made image, so you never build
anything: `ghcr.io/dannyspace21/ratchet-wrench` (tags `2.0.N` — `1.0.N` before 2.0 — and `latest`).
It is built from the same commit as the Android app and the Windows download,
and the release only publishes if the image starts and answers `/api/health`.

## Install

1. Install Docker and Docker Compose (Linux: <https://docs.docker.com/engine/install/>;
   Mac: Docker Desktop).
2. Paste this one command in a terminal:
   ```bash
   curl -fsSL https://raw.githubusercontent.com/dannyspace21/Ratchet-Wrench/main/install.sh | bash
   ```
   It downloads and starts Ratchet Wrench in `~/ratchet-wrench`, waits until it
   answers, and prints a link with your one-time setup code filled in. If Docker
   isn't running it starts it, and it uses `sudo` itself when your user needs it
   (you may be asked for your password).
3. Open that link, choose your username and password, and you're in. (Run the
   same command again any time to update; your data is kept.)

Doing it by hand instead: download `docker-compose.yml` from the repository, run
`docker compose up -d`, then `docker compose logs ratchet-wrench` shows the
setup code to type on `http://SERVER-IP:8000`.

If it doesn't start, run `docker compose ps` and `docker compose logs ratchet-wrench`.
A "denied" message on pull means the image is not public yet (see below).

## Update (your data is kept)

**One click:** sign in as an administrator, open **Settings → Updates** and press
**Check for updates**. If there is a new version it downloads and installs it
straight away; the page shows the wrench while it works and reloads itself on the
new version (about a minute). If the new version doesn't start, the previous one
is put back and the page says so.

This is done by a small helper container, `ratchet-wrench-updater`, that comes
with `docker-compose.yml`. It is the only part allowed to use Docker, publishes no
port, and only answers the app (with a key kept in the `updater-key` volume).
Installed before this was added? Run the install command once more (or download
the newest `docker-compose.yml` and run `docker compose up -d`) to get it.
Rootless Docker or Podman: set `RW_DOCKER_SOCK` in `.env` to your Docker socket's
path. Don't want it? Delete the `updater:` block and the `updater-key` lines.

**By hand** (always works, also on a NAS that uses `docker-compose.nas.yml`):

```bash
docker compose pull
docker compose up -d
```

Your database and photos live in the Docker **volume** `ratchet-wrench_ratchet-data`,
not inside the container, so replacing the container with a newer version leaves
them alone. Two things *do* delete the volume — avoid them unless you mean it:

* `docker compose down -v` (the `-v` removes volumes)
* `docker volume rm ratchet-wrench_ratchet-data`

Back up first if you like:
`docker run --rm -v ratchet-wrench_ratchet-data:/data -v "$PWD":/backup alpine tar czf /backup/ratchet-backup.tgz /data`

Want a specific version, or to stay put for a while? Set `RW_IMAGE` in `.env`,
e.g. `RW_IMAGE=ghcr.io/dannyspace21/ratchet-wrench:1.0.48`.

## Forgot a password

- **Someone else's account:** an administrator opens Settings > Account > Users and presses **Reset password** next to the account. That person is signed out everywhere and signs in with the new password.
- **Your own administrator account:** on the NAS or computer that runs Ratchet Wrench, run

  ```bash
  sudo docker exec -it ratchet-wrench python -m app.reset_password <username>
  ```

  It prints a new password, unlocks the account and signs it out everywhere. Leave out `<username>` to list the accounts. Then sign in and change the password in Settings > Account. A connected phone has to connect again (scan the QR code).

## One-time setup for the project owner: make the image public

GitHub creates a container package **private** the first time it is pushed.
After the first release that includes it:

1. GitHub → your profile → **Packages** → `ratchet-wrench` → **Package settings**.
2. **Danger Zone → Change visibility → Public.**
3. Check **Manage Actions access** lists this repository with **Write** (it does
   by default, because the image is labelled with its source repository).

Until that is done, `docker compose pull` says "denied" for everyone but you.

## Notes

* The published image runs on **x86-64 (amd64)** and **ARM (arm64)** machines:
  PCs, mini PCs, Intel/AMD and ARM NAS boxes (UGREEN, Synology, QNAP),
  Raspberry Pi 4/5 with a 64-bit OS and Apple-silicon Macs. Docker picks the
  right one by itself; the same `docker compose pull` works everywhere.
  (32-bit ARM, such as a Pi on a 32-bit OS, is not supported.)
* Building from source still works (`git pull && docker compose up -d --build`).
* Nothing is sent anywhere by pulling the image except the standard download from
  GitHub's container registry.
