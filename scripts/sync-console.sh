#!/usr/bin/env bash
# Copies the console files into the running gateway (see docker-compose.dev.yml).
set -euo pipefail
cd "$(dirname "$0")/.."
container=$(docker compose ps -q gateway)
[ -n "$container" ] || { echo "The gateway is not running." >&2; exit 1; }
docker cp services/gateway/src/main/resources/static/. "$container:/tmp/console"
echo "Console synced to $(docker compose port gateway 4004 2>/dev/null || echo 'the gateway')"
