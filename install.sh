#!/usr/bin/env bash
# Ratchet Wrench — one-command install for Docker (Linux, Mac, home server).
#
#   curl -fsSL https://raw.githubusercontent.com/dannyspace21/Ratchet-Wrench/main/install.sh | bash
#
# Downloads the one settings file into ~/ratchet-wrench, starts the server, waits until it answers,
# and prints the link to open.  Safe to run again: it updates the app and keeps your data.
set -euo pipefail

DIR="${RW_INSTALL_DIR:-$HOME/ratchet-wrench}"
PORT="${RW_PORT:-8000}"
RAW="https://raw.githubusercontent.com/dannyspace21/Ratchet-Wrench/main"

say()  { printf '\n\033[1m%s\033[0m\n' "$*"; }
fail() { printf '\n\033[31mProblem: %s\033[0m\n' "$*" >&2; exit 1; }

command -v docker >/dev/null 2>&1 || fail "Docker is not installed. Install it first (Linux: https://docs.docker.com/engine/install/ · Mac/Windows: Docker Desktop), then run this command again."
# Docker must be running and usable by this user.  Fix what can be fixed without asking.
SUDO=""
err="$(docker info 2>&1 >/dev/null || true)"
if [ -n "$err" ]; then
  case "$err" in
    *"permission denied"*)
      command -v sudo >/dev/null 2>&1 || fail "This user isn't allowed to use Docker. Run the command as root, or add yourself to the 'docker' group."
      say "This user can't use Docker directly; using sudo (you may be asked for your password)."
      SUDO="sudo" ;;
    *)
      say "Docker isn't running. Trying to start it…"
      case "$(uname -s)" in
        Darwin) open -a Docker >/dev/null 2>&1 || true ;;
        Linux)  (sudo systemctl start docker || systemctl start docker) >/dev/null 2>&1 || true ;;
      esac
      for _ in $(seq 1 60); do docker info >/dev/null 2>&1 && break; printf '.'; sleep 2; done; echo
      docker info >/dev/null 2>&1 || fail "Docker still isn't running. Open Docker Desktop and wait until it says it is running (or on Linux: sudo systemctl start docker), then paste the command again." ;;
  esac
fi
if [ -n "$SUDO" ] && ! $SUDO docker info >/dev/null 2>&1; then fail "Docker isn't usable even with sudo. Check that Docker is installed and running."; fi
if $SUDO docker compose version >/dev/null 2>&1; then DC="$SUDO docker compose"
elif command -v docker-compose >/dev/null 2>&1; then DC="$SUDO docker-compose"
else fail "Docker Compose is missing. Install the 'docker-compose-plugin' package (or update Docker Desktop), then run this command again."; fi

say "1/3  Downloading Ratchet Wrench's settings file into $DIR"
mkdir -p "$DIR"; cd "$DIR"
curl -fsSL "$RAW/docker-compose.yml" -o docker-compose.yml || fail "Couldn't download docker-compose.yml. Check the internet connection and try again."

say "2/3  Downloading and starting the server (the first time takes a minute or two)"
$DC pull
$DC up -d

say "3/3  Waiting for it to start"
ok=""
for _ in $(seq 1 60); do
  if curl -fsS "http://127.0.0.1:$PORT/api/health" >/dev/null 2>&1; then ok=1; break; fi
  sleep 2
done
[ -n "$ok" ] || { $DC logs --tail 30 ratchet-wrench || true; fail "It started but isn't answering on port $PORT. The last log lines are above."; }

code="$($DC logs ratchet-wrench 2>&1 | sed -n 's/.*enter the setup code: \([A-Za-z0-9]*\).*/\1/p' | tail -1)"
ip="$( (hostname -I 2>/dev/null | awk '{print $1}') || true )"
[ -n "$ip" ] || ip="$(ipconfig getifaddr en0 2>/dev/null || true)"
[ -n "$ip" ] || ip="localhost"

say "Ratchet Wrench is running."
if [ -n "$code" ]; then
  echo "Open this link to create your account (the setup code is filled in for you):"
  echo "    http://$ip:$PORT/#/setup?code=$code"
  echo "On this computer you can also use:  http://localhost:$PORT/#/setup?code=$code"
else
  echo "Open:  http://$ip:$PORT   (on this computer: http://localhost:$PORT)"
  echo "Your account already exists: sign in with your username and password."
fi
echo
echo "Update later:  Settings > Updates > Check for updates (or run the same install command again).   Stop:  cd $DIR && $DC down"
echo "Your data is kept in a Docker volume. Never run '$DC down -v' (that deletes it)."
