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
docker info >/dev/null 2>&1 || fail "Docker is installed but not running, or this user may not use it. Start Docker Desktop (or 'sudo systemctl start docker'), or run the same command with sudo in front of 'bash'."
if docker compose version >/dev/null 2>&1; then DC="docker compose"
elif command -v docker-compose >/dev/null 2>&1; then DC="docker-compose"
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
echo "Update later:  run the same install command again.   Stop:  cd $DIR && $DC down"
echo "Your data is kept in a Docker volume. Never run '$DC down -v' (that deletes it)."
