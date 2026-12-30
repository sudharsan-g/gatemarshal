#!/usr/bin/env bash
# Starts GateMarshal without Docker (T45): the backend, the dashboard and the webhook relay in one
# terminal, their logs prefixed. Ctrl+C stops all three.
#   scripts/start.sh            backend + dashboard + relay
#   scripts/start.sh --no-relay without the smee.io relay (no webhooks)
set -euo pipefail
cd "$(dirname "$0")/.."
root=$(pwd)

if [ ! -f .env ]; then
  echo "No .env yet: cp .env.example .env and fill it in (docs/setup.md)." >&2
  exit 1
fi
for tool in java node npm; do
  command -v "$tool" >/dev/null || { echo "$tool is not on the PATH. GateMarshal needs Java 17+ and Node 22+ (docs/setup.md)." >&2; exit 1; }
done

pids=()
stop() { kill "${pids[@]}" 2>/dev/null || true; }
trap stop EXIT INT TERM

part() { # name dir command...
  local name=$1 dir=$2; shift 2
  (cd "$dir" && "$@" 2>&1 | sed -u "s/^/[$name] /") &
  pids+=($!)
}

part backend "$root/backend" ./mvnw spring-boot:run
[ -d dashboard/node_modules ] || (cd dashboard && npm install)
part dashboard "$root/dashboard" npm run dev
if [ "${1:-}" != "--no-relay" ]; then
  if grep -qE '^SMEE_URL=.+' .env || [ -n "${SMEE_URL:-}" ]; then
    part webhooks "$root" scripts/webhook-relay.sh
  else
    echo "SMEE_URL is not set in .env, so no webhooks will arrive. Create a channel at https://smee.io/new." >&2
  fi
fi
echo "Starting. Backend http://localhost:8080, dashboard http://localhost:5173. Ctrl+C stops all."
wait
