#!/usr/bin/env bash
# Forwards GitHub App webhooks from your smee.io channel to the local backend.
# Usage: scripts/webhook-relay.sh   (reads SMEE_URL from .env; backend must be running on :8080)
set -euo pipefail
cd "$(dirname "$0")/.."

if [ -f .env ]; then
  SMEE_URL="${SMEE_URL:-$(grep -E '^SMEE_URL=' .env | cut -d= -f2-)}"
fi
if [ -z "${SMEE_URL:-}" ]; then
  echo "SMEE_URL is not set. Create a channel at https://smee.io/new and put it in .env" >&2
  exit 1
fi

TARGET="${WEBHOOK_TARGET:-http://localhost:8080/api/github/webhook}"
echo "Relaying $SMEE_URL -> $TARGET"
exec npx --yes smee-client@latest --url "$SMEE_URL" --target "$TARGET"
